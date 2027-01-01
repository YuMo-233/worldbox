"""Export the Qwen3.5-4B text PEFT pilot as a llama.cpp LoRA GGUF on CPU."""

import argparse
import json
import os
from pathlib import Path
import re
import tempfile

import gguf
import numpy as np
from safetensors import SafetensorError, safe_open


ARCH = "qwen35"
RANK = 4
ALPHA = 8
HIDDEN_SIZE = 2560
BLOCK_COUNT = 32
FULL_ATTENTION_LAYERS = tuple(range(3, BLOCK_COUNT, 4))
# Q includes the output-gate rows (16 heads * 256 * 2). V has 4 KV heads.
PROJECTIONS = {"q": 8192, "v": 1024}
PEFT_KEY = re.compile(
    r"base_model\.model\.model(?:\.language_model)?\.layers\.(\d+)"
    r"\.self_attn\.([qv])_proj\.lora_([AB])\.weight"
)
TARGETS = {
    f"blk.{layer}.attn_{projection}.weight": (HIDDEN_SIZE, width)
    for layer in FULL_ATTENTION_LAYERS
    for projection, width in PROJECTIONS.items()
}
ADAPTER_METADATA = {
    "general.type": gguf.GGUFType.ADAPTER,
    "general.architecture": ARCH,
    gguf.Keys.Adapter.TYPE: "lora",
    gguf.Keys.Adapter.LORA_ALPHA: float(ALPHA),
    "general.file_type": gguf.LlamaFileType.ALL_F32,
}


def gguf_value(reader, name, default=None):
    field = reader.get_field(name)
    return field.contents() if field is not None else default


def validate_base(path):
    # GGUFReader maps the file and reads its descriptors. No base tensors are dequantized.
    base = gguf.GGUFReader(path)
    required = {
        "general.architecture": ARCH,
        "general.file_type": gguf.LlamaFileType.MOSTLY_Q4_K_M,
        f"{ARCH}.block_count": BLOCK_COUNT,
        f"{ARCH}.embedding_length": HIDDEN_SIZE,
    }
    for name, expected in required.items():
        actual = gguf_value(base, name)
        if actual != expected:
            raise ValueError(f"Base GGUF {name} is {actual!r}; expected {expected!r}")
    if gguf_value(base, "general.type", gguf.GGUFType.MODEL) != gguf.GGUFType.MODEL:
        raise ValueError("--base-gguf must be a model GGUF")
    if gguf_value(base, "split.count", 1) != 1:
        raise ValueError("--base-gguf must be a single-file model")

    recurrent = gguf_value(base, f"{ARCH}.attention.recurrent_layers")
    if recurrent is None:
        interval = gguf_value(base, f"{ARCH}.full_attention_interval", 4)
        if interval != 4:
            raise ValueError(f"Base GGUF full attention interval is {interval}; expected 4")
    elif recurrent != [layer not in FULL_ATTENTION_LAYERS for layer in range(BLOCK_COUNT)]:
        raise ValueError("Base GGUF recurrent layers disagree with the pilot full attention layers")

    actual = {
        tensor.name: tuple(tensor.shape)
        for tensor in base.tensors
        if re.fullmatch(r"blk\.\d+\.attn_[qv]\.weight", tensor.name)
    }
    if actual.keys() != TARGETS.keys():
        missing = sorted(TARGETS.keys() - actual.keys())
        extra = sorted(actual.keys() - TARGETS.keys())
        raise ValueError(f"Base GGUF projection names differ; missing={missing}, extra={extra}")
    for name, shape in TARGETS.items():
        if actual[name] != shape:
            raise ValueError(f"Base GGUF {name} has GGML shape {actual[name]}; expected {shape}")


def validate_config(path):
    config = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(config, dict):
        raise ValueError("PEFT adapter config must be a JSON object")
    required = {"peft_type": "LORA", "task_type": "CAUSAL_LM", "r": RANK, "lora_alpha": ALPHA}
    for name, expected in required.items():
        if config.get(name) != expected:
            raise ValueError(f"PEFT config {name} must be {expected!r}")
    modules = config.get("target_modules")
    if modules not in (["q_proj", "v_proj"], ["v_proj", "q_proj"]):
        raise ValueError("PEFT config must target q_proj and v_proj")
    if config.get("bias", "none") != "none":
        raise ValueError("PEFT config must use bias=none")
    for flag in (
        "use_rslora", "use_dora", "use_qalora", "fan_in_fan_out", "lora_bias",
        "rank_pattern", "alpha_pattern", "modules_to_save", "layer_replication",
        "alora_invocation_tokens", "target_parameters", "trainable_token_indices",
    ):
        if config.get(flag):
            raise ValueError(f"Unsupported PEFT config option: {flag}")


def read_adapter(directory):
    validate_config(directory / "adapter_config.json")
    # CPU tensors also support BF16 checkpoints, which NumPy cannot read directly.
    expected = {
        f"{name}.lora_{component}": shape
        for name, (input_width, output_width) in TARGETS.items()
        for component, shape in (("a", (RANK, input_width)), ("b", (output_width, RANK)))
    }
    tensors = {}
    with safe_open(directory / "adapter_model.safetensors", framework="pt", device="cpu") as checkpoint:
        for key in checkpoint.keys():
            match = PEFT_KEY.fullmatch(key)
            if match is None:
                raise ValueError(f"Unexpected PEFT tensor: {key}")
            layer, projection, component = match.groups()
            name = f"blk.{layer}.attn_{projection}.weight.lora_{component.lower()}"
            if name not in expected or name in tensors:
                raise ValueError(f"Unexpected or duplicate pilot projection: {key}")
            view = checkpoint.get_slice(key)
            if tuple(view.get_shape()) != expected[name]:
                raise ValueError(f"PEFT tensor {key} has shape {view.get_shape()}; expected {expected[name]}")
            if view.get_dtype() not in {"F16", "BF16", "F32"}:
                raise ValueError(f"PEFT tensor {key} has unsupported dtype {view.get_dtype()}")
            tensor = checkpoint.get_tensor(key).float().numpy()
            if not np.isfinite(tensor).all():
                raise ValueError(f"PEFT tensor {key} contains nonfinite values")
            tensors[name] = tensor
    missing = sorted(expected.keys() - tensors.keys())
    if missing:
        raise ValueError(f"PEFT checkpoint is missing LoRA tensors: {missing}")
    return tensors


def write_adapter(path, tensors):
    writer = gguf.GGUFWriter(path, ARCH)
    try:
        writer.add_type(gguf.GGUFType.ADAPTER)
        writer.add_string(gguf.Keys.Adapter.TYPE, "lora")
        writer.add_float32(gguf.Keys.Adapter.LORA_ALPHA, ALPHA)
        writer.add_file_type(gguf.LlamaFileType.ALL_F32)
        # Writer reverses NumPy dimensions for GGML. Keep PEFT A[r,in] and B[out,r] unchanged.
        for name, tensor in sorted(tensors.items()):
            writer.add_tensor(name, tensor)
        writer.write_header_to_file()
        writer.write_kv_data_to_file()
        writer.write_tensors_to_file()
    finally:
        writer.close()


def verify_adapter(path, tensors):
    adapter = gguf.GGUFReader(path)
    for name, expected in ADAPTER_METADATA.items():
        if gguf_value(adapter, name) != expected:
            raise ValueError(f"Export GGUF metadata did not round-trip: {name}")
    if {tensor.name for tensor in adapter.tensors} != tensors.keys() or len(adapter.tensors) != len(tensors):
        raise ValueError("Export GGUF tensor names did not round-trip")
    for tensor in adapter.tensors:
        expected = tensors[tensor.name]
        if (tensor.tensor_type != gguf.GGMLQuantizationType.F32
                or tuple(tensor.shape) != expected.shape[::-1]
                or not np.array_equal(tensor.data, expected)):
            raise ValueError(f"Export GGUF tensor did not round-trip: {tensor.name}")


def convert_adapter(adapter, base_gguf, output):
    if output.suffix.lower() != ".gguf" or output.exists():
        raise ValueError("--output must be a new .gguf file")
    validate_base(base_gguf)
    tensors = read_adapter(adapter)
    # Publish only the verified GGUF, without replacing an output from a concurrent export.
    with tempfile.TemporaryDirectory(prefix=".qwen-lora-", dir=output.parent) as scratch:
        temporary = Path(scratch) / "adapter.gguf"
        write_adapter(temporary, tensors)
        verify_adapter(temporary, tensors)
        os.link(temporary, output)
    return len(tensors)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adapter", required=True, type=Path, help="Local PEFT checkpoint directory")
    parser.add_argument("--base-gguf", required=True, type=Path, help="Qwen3.5-4B Q4_K_M model GGUF")
    parser.add_argument("--output", required=True, type=Path, help="New LoRA GGUF in an existing directory")
    args = parser.parse_args()
    try:
        count = convert_adapter(args.adapter, args.base_gguf, args.output)
    except (OSError, ValueError, SafetensorError) as error:
        parser.exit(1, f"LoRA export failed: {error}\n")
    print(f"Verified {count} LoRA tensors: {args.output} ({args.output.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
