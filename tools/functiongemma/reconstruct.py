"""Reconstruct or verify a CPU training checkpoint from a FunctionGemma BF16 GGUF."""

import argparse
import json
from pathlib import Path
import tempfile

import numpy as np
import torch
from gguf import GGMLQuantizationType, GGUFReader, MODEL_ARCH, dequantize, get_tensor_name_map
from safetensors import safe_open
from safetensors.torch import save_file
from sentencepiece import sentencepiece_model_pb2 as sp
from tokenizers import AddedToken, Tokenizer
from tokenizers.decoders import ByteFallback, Fuse, Replace as ReplaceDecoder, Sequence
from tokenizers.models import BPE
from tokenizers.normalizers import Replace
from transformers import AutoTokenizer, Gemma3ForCausalLM, Gemma3TextConfig, GemmaTokenizerFast
from transformers import GenerationConfig

from export import CONTROL_TOKENS, functiongemma_token_ids


def read_source(path):
    source = GGUFReader(path, mode="r")

    def field(name):
        item = source.get_field(name)
        if item is None:
            raise ValueError(f"missing GGUF field: {name}")
        return item.contents()

    if (field("general.architecture"), field("tokenizer.ggml.model"), field("tokenizer.ggml.pre")) != (
        "gemma3", "llama", "default",
    ) or field("tokenizer.ggml.add_space_prefix"):
        raise ValueError("expected a Gemma 3 GGUF with the FunctionGemma SentencePiece vocabulary")
    types = {tensor.tensor_type for tensor in source.tensors}
    if types != {GGMLQuantizationType.BF16, GGMLQuantizationType.F32}:
        raise ValueError("expected BF16 matrices and F32 norms in the source GGUF")
    return source, field


def build_tokenizer(field):
    pieces, scores, kinds = (field(f"tokenizer.ggml.{key}") for key in ("tokens", "scores", "token_type"))
    vocab = {piece: index for index, piece in enumerate(pieces)}
    if len(vocab) != len(pieces):
        raise ValueError("duplicate pieces in source GGUF")
    special_ids = {name: field(f"tokenizer.ggml.{key}_token_id") for name, key in (
        ("bos", "bos"), ("eos", "eos"), ("pad", "padding"), ("unk", "unknown"),
    )}
    special = {name: pieces[index] for name, index in special_ids.items()}
    template = field("tokenizer.chat_template")
    if not template or any(token not in vocab or token not in template for token in CONTROL_TOKENS):
        raise ValueError("missing FunctionGemma control pieces or chat template")

    # llama.cpp ranks a merge by its resulting piece score. Keep the source
    # order for ties, and preserve byte pieces such as <0x09> as separate IDs.
    merges = []
    for piece, _ in sorted(zip(pieces, scores, strict=True), key=lambda entry: -entry[1]):
        for index in range(1, len(piece)):
            left, right = piece[:index], piece[index:]
            if left in vocab and right in vocab:
                merges.append((left, right))
    backend = Tokenizer(BPE(vocab=vocab, merges=merges, unk_token=special["unk"], byte_fallback=True))
    backend.normalizer = Replace(" ", "▁")
    backend.decoder = Sequence([ReplaceDecoder("▁", " "), ByteFallback(), Fuse()])
    special_pieces = list(special.values()) + list(CONTROL_TOKENS)
    backend.add_tokens([
        AddedToken(piece, normalized=False)
        for piece, kind in zip(pieces, kinds, strict=True) if kind == 4 and piece not in special_pieces
    ])
    backend.add_special_tokens([AddedToken(piece, normalized=False, special=True) for piece in special_pieces])
    tokenizer = GemmaTokenizerFast(
        tokenizer_object=backend, chat_template=template, add_prefix_space=False,
        additional_special_tokens=list(CONTROL_TOKENS),
        **{f"{name}_token": piece for name, piece in special.items()},
    )

    # The converter consumes tokenizer.model. llama.cpp inference retains the
    # original GGUF tokenizer metadata when export.py receives --base-gguf.
    proto = sp.ModelProto()
    proto.trainer_spec.model_type = sp.TrainerSpec.UNIGRAM
    proto.trainer_spec.vocab_size = len(vocab)
    proto.trainer_spec.byte_fallback = True
    for name, index in special_ids.items():
        setattr(proto.trainer_spec, f"{name}_id", index)
        setattr(proto.trainer_spec, f"{name}_piece", pieces[index])
    proto.normalizer_spec.name = "identity"
    proto.normalizer_spec.add_dummy_prefix = False
    proto.normalizer_spec.remove_extra_whitespaces = False
    proto.normalizer_spec.escape_whitespaces = True
    for index, (piece, score, kind) in enumerate(zip(pieces, scores, kinds, strict=True)):
        if index == special_ids["unk"]:
            kind = sp.ModelProto.SentencePiece.UNKNOWN
        proto.pieces.add(piece=piece, score=score, type=kind)
    return tokenizer, proto, vocab, special_ids


def build_config(field, vocab, specials):
    if field("gemma3.attention.key_length") != field("gemma3.attention.value_length"):
        raise ValueError("Gemma 3 requires equal key and value head dimensions")
    # Gemma 3 uses local RoPE at 10,000 and full attention every sixth layer.
    # The source supplies the window size and global RoPE base.
    return Gemma3TextConfig(
        vocab_size=len(vocab), num_hidden_layers=field("gemma3.block_count"),
        hidden_size=field("gemma3.embedding_length"), intermediate_size=field("gemma3.feed_forward_length"),
        num_attention_heads=field("gemma3.attention.head_count"),
        num_key_value_heads=field("gemma3.attention.head_count_kv"),
        head_dim=field("gemma3.attention.key_length"),
        query_pre_attn_scalar=field("gemma3.attention.key_length"),
        max_position_embeddings=field("gemma3.context_length"), rope_theta=field("gemma3.rope.freq_base"),
        rope_local_base_freq=10000.0, sliding_window=field("gemma3.attention.sliding_window"),
        layer_types=[
            "sliding_attention" if layer % 6 else "full_attention"
            for layer in range(1, field("gemma3.block_count") + 1)
        ],
        rms_norm_eps=field("gemma3.attention.layer_norm_rms_epsilon"),
        bos_token_id=specials["bos"], eos_token_id=specials["eos"], pad_token_id=specials["pad"],
        tie_word_embeddings=True, dtype="float32", architectures=["Gemma3ForCausalLM"],
    )


def map_tensors(source, config):
    # A meta model provides the expected tensor names and shapes without allocating weights.
    with torch.device("meta"):
        parameters = Gemma3ForCausalLM(config).state_dict()
    del parameters["lm_head.weight"]  # The head is tied to the embedding matrix.
    names = get_tensor_name_map(MODEL_ARCH.GEMMA3, config.num_hidden_layers)
    mapped = {}
    for name, weight in parameters.items():
        source_name = names.get_name(name, try_suffixes=(".weight",))
        if source_name is None or source_name in mapped:
            raise ValueError(f"cannot uniquely map HF tensor: {name}")
        mapped[source_name] = (name, tuple(weight.shape))
    if len(mapped) != len(source.tensors) or set(mapped) != {item.name for item in source.tensors}:
        raise ValueError("GGUF and HF tensor inventories differ")
    return mapped


def weights(source, mapped):
    for tensor in source.tensors:
        name, shape = mapped[tensor.name]
        values = dequantize(tensor.data, tensor.tensor_type)
        # GGUF stores the full RMS scale. Gemma3RMSNorm adds one in its forward pass.
        if name.endswith("norm.weight"):
            values = values - 1
        if values.shape != shape:
            raise ValueError(f"unexpected shape for {name}: {values.shape} != {shape}")
        yield name, values


def verify_checkpoint(path, tokenizer, proto, vocab, config, stops, source, mapped):
    actual = AutoTokenizer.from_pretrained(path, local_files_only=True)
    expected_backend = json.loads(tokenizer.backend_tokenizer.to_str())
    actual_backend = json.loads(actual.backend_tokenizer.to_str())
    if (actual.get_vocab() != vocab or actual.chat_template != tokenizer.chat_template
        or functiongemma_token_ids(actual) != functiongemma_token_ids(tokenizer)
        or actual_backend != expected_backend):
        raise ValueError("checkpoint tokenizer differs from the GGUF reconstruction")
    if sp.ModelProto.FromString((path / "tokenizer.model").read_bytes()) != proto:
        raise ValueError("checkpoint SentencePiece metadata differs from the GGUF reconstruction")
    stored = Gemma3TextConfig.from_pretrained(path, local_files_only=True)
    expected_config = config.to_dict()
    actual_config = stored.to_dict()
    expected_config.pop("_name_or_path", None)
    actual_config.pop("_name_or_path", None)
    changed = sorted(key for key in actual_config.keys() | expected_config.keys()
                     if actual_config.get(key) != expected_config.get(key))
    if changed:
        raise ValueError(f"checkpoint model configuration differs from the GGUF reconstruction: {changed}")
    generation = GenerationConfig.from_pretrained(path, local_files_only=True)
    if generation.eos_token_id != stops:
        raise ValueError("checkpoint generation stop IDs differ from the GGUF reconstruction")
    with safe_open(path / "model.safetensors", framework="numpy") as stored_weights:
        if set(stored_weights.keys()) != {name for name, _ in mapped.values()}:
            raise ValueError("checkpoint tensor inventory differs from the GGUF reconstruction")
        for name, values in weights(source, mapped):
            actual_weight = stored_weights.get_tensor(name)
            if actual_weight.dtype != values.dtype or not np.array_equal(actual_weight, values):
                raise ValueError(f"checkpoint tensor differs from the GGUF reconstruction: {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gguf", type=Path, required=True, help="Source FunctionGemma BF16 GGUF")
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--output", type=Path, help="Create a new local HF checkpoint directory")
    action.add_argument("--verify", type=Path, help="Verify an existing checkpoint without writing files")
    args = parser.parse_args()

    source, field = read_source(args.gguf)
    tokenizer, proto, vocab, specials = build_tokenizer(field)
    config = build_config(field, vocab, specials)
    stops = [specials["eos"], vocab["<end_of_turn>"], vocab["<start_function_response>"]]
    mapped = map_tensors(source, config)
    if args.verify is not None:
        verify_checkpoint(args.verify, tokenizer, proto, vocab, config, stops, source, mapped)
        print(f"Verified {len(vocab)} tokenizer IDs and {len(mapped)} weight tensors: {args.verify}")
        return

    output = args.output.resolve()
    if output.exists():
        parser.error(f"output already exists: {output}")
    with tempfile.TemporaryDirectory(prefix=".reconstruct-", dir=output.parent) as temp:
        staged = Path(temp) / "checkpoint"
        tokenizer.save_pretrained(staged)
        (staged / "tokenizer.model").write_bytes(proto.SerializeToString())
        config.save_pretrained(staged)
        generation = GenerationConfig.from_model_config(config)
        generation.eos_token_id = stops
        generation.save_pretrained(staged)
        tensors = {name: torch.tensor(values, device="cpu") for name, values in weights(source, mapped)}
        save_file(tensors, staged / "model.safetensors", metadata={"format": "pt"})
        staged.rename(output)
    print(f"Reconstructed {len(vocab)} tokenizer IDs and {len(mapped)} weight tensors: {output}")


if __name__ == "__main__":
    main()
