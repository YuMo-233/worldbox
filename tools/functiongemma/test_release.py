"""Exercise the release gate without loading the sealed evaluation corpus."""

import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from dataset import player_message
from release import (ASSETS, accuracy_gate, sha256_file, verify_assets, verify_holdout,
                     verify_export_manifest, verify_runtime_template, verify_split_independence,
                     verify_training_metrics)


def row(words, family, **facts):
    return {"family": family, "messages": [{}, {"content": player_message(words, **facts)}]}


def summary(correct, *, total=216, endpoint_errors=0):
    return {"total": total, "counts": {"exact": correct, "endpoint_error": endpoint_errors}}


class ReleaseTest(unittest.TestCase):
    def test_requires_threshold_strict_improvement_and_complete_same_size_runs(self):
        self.assertTrue(accuracy_gate(summary(206), summary(205)))
        self.assertFalse(accuracy_gate(summary(205), summary(0)))
        self.assertFalse(accuracy_gate(summary(206), summary(206)))
        self.assertFalse(accuracy_gate(summary(199, total=199), summary(0, total=199)))
        self.assertFalse(accuracy_gate(summary(206), summary(0, total=215)))
        self.assertFalse(accuracy_gate(summary(206), summary(0, endpoint_errors=1)))
        self.assertTrue(accuracy_gate(summary(190, total=200), summary(189, total=200)))

    def test_wording_is_checked_independently_of_world_state_and_family(self):
        train = [row("看仓库 ７", "train")]
        dev = [row("聊聊收成", "dev")]
        holdout = [row("查王国", "blind")]
        verify_split_independence(train, dev, holdout)
        with self.assertRaisesRegex(ValueError, "train/holdout"):
            verify_split_independence(train, dev, [row("看仓库 7", "blind", day=50)])
        with self.assertRaisesRegex(ValueError, "dev/holdout"):
            verify_split_independence(train, dev, [row("聊聊收成", "blind", selection="city")])
        with self.assertRaisesRegex(ValueError, "train/dev"):
            verify_split_independence(train, [row("看仓库 7", "dev", day=50)], holdout)
        with self.assertRaisesRegex(ValueError, "phrase families"):
            verify_split_independence(train, [row("聊聊收成", "train")], holdout)

    def test_git_object_check_accepts_crlf_checkout_and_rejects_altered_bytes(self):
        sample = b"sample\nrows\n"
        git_blob = subprocess.check_output(["git", "hash-object", "--stdin"], input=sample).decode().strip()
        with tempfile.TemporaryDirectory() as directory, patch("release.HOLDOUT_BLOB", git_blob):
            path = Path(directory) / "sample.jsonl"
            path.write_bytes(sample.replace(b"\n", b"\r\n"))
            verify_holdout(path)
            path.write_bytes(sample + b"changed")
            with self.assertRaisesRegex(ValueError, "sealed holdout Git object"):
                verify_holdout(path)

    def test_runtime_template_may_only_change_newlines(self):
        verify_runtime_template("jinja\nline", "jinja\r\nline\r\n", "llama-server")
        with self.assertRaisesRegex(ValueError, "locked original"):
            verify_runtime_template("changed\nline", "jinja\r\nline", "llama-server")

    def test_export_manifest_must_link_the_tested_model_to_training(self):
        hashes = {"adapter_weights": "adapter", "training_metrics": "training", "base_gemma": "base",
                  "gemma_model": "output"}
        manifest = {"adapter_weights_sha256": "adapter", "training_metrics_sha256": "training",
                    "base_gguf_sha256": "base", "output_gguf_sha256": "output"}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "manifest.json"
            path.write_text(json.dumps(manifest), encoding="utf-8")
            verify_export_manifest(path, hashes)
            with self.assertRaisesRegex(ValueError, "does not link"):
                verify_export_manifest(path, {**hashes, "gemma_model": "replacement"})

    def test_training_metrics_must_match_locked_corpora_and_base(self):
        hashes = {"train": "train", "dev": "dev", "base_gemma": "base"}
        with tempfile.TemporaryDirectory() as directory:
            metrics = Path(directory) / "metrics.json"
            record = {"train_sha256": "train", "dev_sha256": "dev", "base_gguf_sha256": "base"}
            metrics.write_text(json.dumps(record), encoding="utf-8")
            verify_training_metrics(metrics, hashes)
            with self.assertRaisesRegex(ValueError, "locked corpora"):
                verify_training_metrics(metrics, {**hashes, "dev": "replacement"})
            with self.assertRaisesRegex(ValueError, "source GGUF"):
                verify_training_metrics(metrics, {**hashes, "base_gemma": "replacement"})

    def test_release_pin_rejects_replaced_or_untrained_model(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            paths = {name: root / name for name in ASSETS}
            for name, path in paths.items():
                path.write_text(name, encoding="utf-8")
            hashes = {name: sha256_file(path) for name, path in paths.items()}
            lock = root / "lock.json"
            lock.write_text(json.dumps(hashes), encoding="utf-8")
            with (patch("release.BASE_GEMMA_SHA256", hashes["base_gemma"]),
                  patch("release.QWEN_BASELINE_SHA256", hashes["qwen_model"])):
                self.assertEqual(verify_assets(lock, paths), hashes)
                paths["gemma_model"].write_text("base_gemma", encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "locked SHA-256 for gemma_model"):
                    verify_assets(lock, paths)
                hashes["gemma_model"] = hashes["base_gemma"]
                lock.write_text(json.dumps(hashes), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "differ from the base model"):
                    verify_assets(lock, paths)


if __name__ == "__main__":
    unittest.main()
