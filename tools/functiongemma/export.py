"""Merge a locally trained FunctionGemma LoRA adapter and export GGUF."""

import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


CONTROL_TOKENS = (
    "<start_of_turn>", "<end_of_turn>", "<start_function_declaration>",
    "<end_function_declaration>", "<start_function_call>", "<end_function_call>",
    "<start_function_response>", "<end_function_response>", "<escape>",
)


def functiongemma_token_ids(tokenizer):
    result = {}
    for token in CONTROL_TOKENS:
        ids = tokenizer.encode(token, add_special_tokens=False)
        if len(ids) != 1 or tokenizer.convert_ids_to_tokens(ids[0]) != token:
            raise ValueError(f"tokenizer does not preserve FunctionGemma control token {token}")
        result[token] = ids[0]
    return result


def verify_gguf(path, converter, expected_tokens, expected_special_ids, expected_template):
    # Use the GGUF reader shipped with the selected converter.
    sys.path.insert(0, str(converter.parent / "gguf-py"))
    from gguf import GGUFReader

    def validation_error(fields):
        vocabulary = fields.get("tokenizer.ggml.tokens")
        if vocabulary is None:
            return "GGUF omitted its tokenizer vocabulary"
        for token, index in expected_tokens.items():
            if index >= len(vocabulary.data) or vocabulary.contents(index) != token:
                return f"GGUF changed FunctionGemma token {token} at ID {index}"
        for name, index in expected_special_ids.items():
            field = fields.get(f"tokenizer.ggml.{name}_token_id")
            if index is not None and (field is None or field.contents() != index):
                return f"GGUF changed or omitted its {name} token ID"
        template = fields.get("tokenizer.chat_template")
        if template is None or template.contents() != expected_template:
            return "GGUF changed or omitted the FunctionGemma chat template"
        return None

    error = validation_error(GGUFReader(path).fields)
    if error is not None:
        raise ValueError(error)


def tokenizer_fields(reader):
    return {name: field for name, field in reader.fields.items() if name.startswith("tokenizer.")}


def restore_native_tokenizer(path, base_path, output):
    from gguf import GGUFReader, GGUFValueType, GGUFWriter

    base = GGUFReader(base_path)
    converted = GGUFReader(path)
    base_fields = tokenizer_fields(base)
    if base.fields["general.architecture"].contents() != converted.fields["general.architecture"].contents():
        raise ValueError("the reference GGUF has a different architecture")
    base_tokens = base_fields["tokenizer.ggml.tokens"].contents()
    if converted.fields["tokenizer.ggml.tokens"].contents() != base_tokens:
        raise ValueError("the converted GGUF vocabulary IDs differ from the reference GGUF")

    architecture = converted.fields["general.architecture"].contents()
    writer = GGUFWriter(output, architecture, endianess=converted.endianess)
    try:
        retained = [
            field for name, field in converted.fields.items()
            if not name.startswith(("GGUF.", "tokenizer.")) and name != "general.architecture"
        ]
        for field in [*retained, *base_fields.values()]:
            field_type = field.types[0]
            subtype = field.types[-1] if field_type == GGUFValueType.ARRAY else None
            writer.add_key_value(field.name, field.contents(), field_type, sub_type=subtype)
        for tensor in converted.tensors:
            writer.add_tensor_info(
                tensor.name, tensor.data.shape, tensor.data.dtype, tensor.data.nbytes, tensor.tensor_type,
            )
        writer.write_header_to_file()
        writer.write_kv_data_to_file()
        writer.write_ti_data_to_file()
        for tensor in converted.tensors:
            writer.write_tensor_data(tensor.data, tensor_endianess=converted.endianess)
    finally:
        writer.close()

    restored_fields = tokenizer_fields(GGUFReader(output))
    if restored_fields.keys() != base_fields.keys():
        raise ValueError("GGUF changed the set of native tokenizer fields")
    for name, field in base_fields.items():
        restored = restored_fields[name]
        if restored.types != field.types or restored.contents() != field.contents():
            raise ValueError(f"GGUF changed native tokenizer metadata {name}")


def sha256(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, required=True, help="Local base HF model directory")
    parser.add_argument("--adapter", type=Path, required=True, help="Local train.py adapter directory")
    parser.add_argument("--converter", type=Path, required=True,
                        help="Local llama.cpp convert_hf_to_gguf.py, beside its gguf-py directory")
    parser.add_argument("--output", type=Path, required=True, help="New GGUF output file")
    parser.add_argument("--base-gguf", type=Path, help="Original matching GGUF whose tokenizer metadata must be retained")
    parser.add_argument("--manifest", type=Path, help="New JSON file recording the verified export digests")
    parser.add_argument("--outtype", choices=("f16", "bf16", "q8_0"), default="bf16")
    args = parser.parse_args()
    if not args.model.is_dir() or not args.adapter.is_dir():
        parser.error("--model and --adapter must be existing local directories")
    if not args.converter.is_file() or not (args.converter.parent / "gguf-py" / "gguf").is_dir():
        parser.error("--converter must point to a complete local llama.cpp source tree")
    if args.output.exists() or args.output.suffix.lower() != ".gguf":
        parser.error("--output must be a new .gguf file")
    if args.base_gguf is not None and not args.base_gguf.is_file():
        parser.error("--base-gguf must be an existing local file")
    if args.manifest is not None:
        if args.base_gguf is None or not (args.adapter / "metrics.json").is_file():
            parser.error("--manifest requires --base-gguf and training metrics.json")
        if args.manifest.exists() or args.manifest.resolve() == args.output.resolve():
            parser.error("--manifest must be a new path distinct from --output")
    return args


def main():
    args = parse_args()

    import torch
    from peft import PeftModel
    from transformers import AutoModelForCausalLM, AutoTokenizer

    model_path = args.model.resolve()
    adapter_path = args.adapter.resolve()
    converter = args.converter.resolve()
    output = args.output.resolve()
    if args.manifest is not None:
        metrics_path = adapter_path / "metrics.json"
        source_weights = {
            path.name: sha256(path) for path in sorted(model_path.glob("*.safetensors"))
        }
        metrics = json.loads(metrics_path.read_text(encoding="utf-8"))
        if not source_weights or metrics.get("base_weights_sha256") != source_weights:
            raise ValueError("the base HF weights do not match the recorded training digests")
        base_gguf_digest = sha256(args.base_gguf)
        if metrics.get("base_gguf_sha256") != base_gguf_digest:
            raise ValueError("the base GGUF does not match the recorded training digest")
    tokenizer = AutoTokenizer.from_pretrained(model_path, local_files_only=True)
    adapter_tokenizer = AutoTokenizer.from_pretrained(adapter_path, local_files_only=True)
    token_ids = functiongemma_token_ids(tokenizer)
    if (tokenizer.chat_template != adapter_tokenizer.chat_template
            or tokenizer.get_vocab() != adapter_tokenizer.get_vocab()):
        raise ValueError("the adapter tokenizer does not match the base model")
    if not isinstance(tokenizer.chat_template, str) or not tokenizer.chat_template:
        raise ValueError("base tokenizer must contain the FunctionGemma chat template")

    base_model = AutoModelForCausalLM.from_pretrained(
        model_path, local_files_only=True, use_safetensors=True, dtype=torch.float32,
    )
    adapter = PeftModel.from_pretrained(base_model, adapter_path, local_files_only=True)
    merged = adapter.merge_and_unload(safe_merge=True)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".functiongemma-", dir=output.parent) as temp:
        staging = Path(temp)
        merged_path = staging / "merged"
        merged.save_pretrained(merged_path, safe_serialization=True)
        tokenizer.save_pretrained(merged_path)
        gguf_path = staging / "model.gguf"
        subprocess.run([
            sys.executable, "-B", str(converter), "--outfile", str(gguf_path),
            "--outtype", args.outtype, str(merged_path),
        ], check=True)
        if args.base_gguf is not None:
            restored_path = staging / "native-tokenizer.gguf"
            restore_native_tokenizer(gguf_path, args.base_gguf.resolve(), restored_path)
            gguf_path = restored_path
        verify_gguf(gguf_path, converter, token_ids, {
            "bos": tokenizer.bos_token_id, "eos": tokenizer.eos_token_id,
            "padding": tokenizer.pad_token_id, "unknown": tokenizer.unk_token_id,
        }, tokenizer.chat_template)
        if output.exists():
            raise FileExistsError(output)
        if args.manifest is None:
            os.link(gguf_path, output)
        else:
            manifest = {
                "adapter_weights_sha256": sha256(adapter_path / "adapter_model.safetensors"),
                "training_metrics_sha256": sha256(adapter_path / "metrics.json"),
                "base_gguf_sha256": base_gguf_digest,
                "output_gguf_sha256": sha256(gguf_path),
            }
            manifest_path = args.manifest.resolve()
            manifest_path.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(prefix=".functiongemma-", dir=manifest_path.parent) as manifest_temp:
                staged_manifest = Path(manifest_temp) / "manifest.json"
                staged_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
                os.link(gguf_path, output)
                try:
                    os.link(staged_manifest, manifest_path)
                except OSError:
                    output.unlink()
                    raise
    print(output)


if __name__ == "__main__":
    main()
