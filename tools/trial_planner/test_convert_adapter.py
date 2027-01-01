"""Offline checks for the Qwen3.5 text adapter writer."""

import json
from pathlib import Path
import tempfile
import unittest

import gguf
import numpy as np
from safetensors.torch import save_file
import torch

from convert_adapter import convert_adapter, validate_base


def write_base(path, q_width=8192):
    writer = gguf.GGUFWriter(path, "qwen35")
    writer.add_type(gguf.GGUFType.MODEL)
    writer.add_file_type(gguf.LlamaFileType.MOSTLY_Q4_K_M)
    writer.add_block_count(32)
    writer.add_embedding_length(2560)
    writer.add_uint32("qwen35.full_attention_interval", 4)
    quant = gguf.GGMLQuantizationType.Q4_K
    columns = 2560 // 256 * 144
    data_bytes = 0
    try:
        for layer in range(3, 32, 4):
            for projection, width in (("q", q_width), ("v", 1024)):
                size = width * columns
                writer.add_tensor_info(
                    f"blk.{layer}.attn_{projection}.weight", (width, columns), np.dtype(np.uint8), size, quant,
                )
                data_bytes += writer.ggml_pad(size, 32)
        writer.write_header_to_file()
        writer.write_kv_data_to_file()
        writer.write_ti_data_to_file()
    finally:
        writer.close()
    # Give the fixture zero-filled payload space. The verifier only reads the descriptors.
    with path.open("r+b") as handle:
        handle.truncate(writer.ggml_pad(path.stat().st_size, 32) + data_bytes)


def adapter_tensors():
    tensors = {}
    for layer in range(3, 32, 4):
        for projection, width in (("q", 8192), ("v", 1024)):
            prefix = f"base_model.model.model.layers.{layer}.self_attn.{projection}_proj"
            a = torch.zeros((4, 2560), dtype=torch.bfloat16)
            b = torch.zeros((width, 4), dtype=torch.float16)
            a[1, 27] = layer + 0.5
            b[-1, 1] = -0.25
            tensors[f"{prefix}.lora_A.weight"] = a
            tensors[f"{prefix}.lora_B.weight"] = b
    return tensors


class ConvertAdapterTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory()
        cls.addClassCleanup(scratch.cleanup)
        cls.base = Path(scratch.name) / "base.gguf"
        write_base(cls.base)

    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)
        self.output = self.root / "pilot.gguf"

    def save_adapter(self, tensors=None, **overrides):
        config = {
            "r": 4, "lora_alpha": 8, "target_modules": ["q_proj", "v_proj"],
            "task_type": "CAUSAL_LM", "peft_type": "LORA", "bias": "none",
        }
        (self.root / "adapter_config.json").write_text(json.dumps(config | overrides), encoding="utf-8")
        save_file(adapter_tensors() if tensors is None else tensors, self.root / "adapter_model.safetensors")

    def test_round_trip_preserves_gated_query_and_value_layout(self):
        source = adapter_tensors()
        self.save_adapter(source)
        self.assertEqual(convert_adapter(self.root, self.base, self.output), 32)
        self.assertLess(self.output.stat().st_size, 2_000_000)
        adapter = gguf.GGUFReader(self.output)
        for key, value in {
            "general.type": "adapter", "general.architecture": "qwen35",
            "adapter.type": "lora", "adapter.lora.alpha": 8.0,
        }.items():
            self.assertEqual(adapter.get_field(key).contents(), value)
        actual = {tensor.name: tensor for tensor in adapter.tensors}
        expected = set()
        for layer in (3, 7, 11, 15, 19, 23, 27, 31):
            for projection, width in (("q", 8192), ("v", 1024)):
                base_name = f"blk.{layer}.attn_{projection}.weight"
                peft_name = f"base_model.model.model.layers.{layer}.self_attn.{projection}_proj"
                for side, shape in (("A", (2560, 4)), ("B", (4, width))):
                    name = f"{base_name}.lora_{side.lower()}"
                    expected.add(name)
                    tensor = actual[name]
                    self.assertEqual(tuple(tensor.shape), shape)
                    self.assertEqual(tensor.tensor_type, gguf.GGMLQuantizationType.F32)
                    np.testing.assert_array_equal(tensor.data, source[f"{peft_name}.lora_{side}.weight"].float().numpy())
        self.assertEqual(actual.keys(), expected)

    def test_rejects_wrong_base_projection_shape(self):
        wrong_base = self.root / "ungated.gguf"
        write_base(wrong_base, q_width=4096)
        with self.assertRaisesRegex(ValueError, "GGML shape"):
            validate_base(wrong_base)

    def test_rejects_incomplete_or_malformed_adapter_before_publishing(self):
        key = "base_model.model.model.layers.3.self_attn.q_proj.lora_B.weight"
        for bad_tensor, error in ((None, "missing LoRA"), (torch.zeros((4096, 4)), "has shape")):
            with self.subTest(error=error):
                tensors = adapter_tensors()
                if bad_tensor is None:
                    del tensors[key]
                else:
                    tensors[key] = bad_tensor
                self.save_adapter(tensors)
                with self.assertRaisesRegex(ValueError, error):
                    convert_adapter(self.root, self.base, self.output)
                self.assertFalse(self.output.exists())

    def test_rejects_extra_layer_and_altered_lora_scaling(self):
        tensors = adapter_tensors()
        tensors["base_model.model.model.layers.0.self_attn.q_proj.lora_A.weight"] = torch.zeros((4, 2560))
        self.save_adapter(tensors)
        with self.assertRaisesRegex(ValueError, "Unexpected or duplicate pilot projection"):
            convert_adapter(self.root, self.base, self.output)
        self.save_adapter(use_rslora=True)
        with self.assertRaisesRegex(ValueError, "use_rslora"):
            convert_adapter(self.root, self.base, self.output)
        self.assertFalse(self.output.exists())

    def test_does_not_replace_existing_output(self):
        self.output.write_bytes(b"existing")
        with self.assertRaisesRegex(ValueError, "new .gguf"):
            convert_adapter(self.root, self.base, self.output)
        self.assertEqual(self.output.read_bytes(), b"existing")


if __name__ == "__main__":
    unittest.main()
