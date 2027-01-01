"""Exercise the release gate without loading the sealed evaluation corpus."""

import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from dataset import TOOLS, player_message
from evaluate import DEPLOYMENT_PROMPT_SHA256, score
from install_orders import MANIFEST_NAME, MODEL_NAME, install
from release import (ASSETS, ORDERS_PROTOCOL, accuracy_gate, sha256_file, verify_assets, verify_holdout,
                     verify_export_manifest, verify_runtime_template, verify_split_independence,
                     verify_training_metrics)


def row(words, family, **facts):
    return {"family": family, "messages": [{}, {"content": player_message(words, **facts)}]}


def summary(correct, *, total=216, endpoint_errors=0):
    return {"total": total, "counts": {"exact": correct, "endpoint_error": endpoint_errors,
                                      "wrong_arguments": total - correct - endpoint_errors}}


class ReleaseTest(unittest.TestCase):
    def test_delivery_errata_are_scoring_only_and_pinned(self):
        import release
        def sample(after, second):
            call = {"name":"sequence", "arguments":{"first":"hunt", "second":second,
                                                   "after":after, "target":"local"}}
            return {"messages":[{}, {"content":"fixed"}, {"tool_calls":[{"function":call}]}]}
        rows = [sample("delivered", name) for name in ("farm", "wood", "harvest")]
        rows.append(sample("accepted", "wood"))
        data = "\n".join(json.dumps(r) for r in rows).encode()
        lines, count = release.corrected_calls(data)
        self.assertEqual(count, 1)
        corrected = [json.loads(line) for line in lines]
        for i in (0,2,3): self.assertEqual(rows[i],corrected[i])
        self.assertEqual(rows[1]["messages"][:-1],corrected[1]["messages"][:-1])
        gold = corrected[1]["messages"][-1]["tool_calls"][0]["function"]
        self.assertEqual(gold, {"name":"clarify", "arguments":{"reason":"unsupported"}})
        result = release.mark_erratum(corrected[1], {"gold":gold,"status":"wrong_tool"})
        self.assertEqual(result["gold"]["name"], release.ORDERS_ERRATA)
        self.assertEqual(result["status"],"wrong_tool")
        with self.assertRaises(ValueError): release.sealed_rows(data)

    def test_requires_threshold_strict_improvement_and_complete_same_size_runs(self):
        self.assertTrue(accuracy_gate(summary(206), summary(205)))
        self.assertFalse(accuracy_gate(summary(205), summary(0)))
        self.assertFalse(accuracy_gate(summary(206), summary(206)))
        self.assertFalse(accuracy_gate(summary(199, total=199), summary(0, total=199)))
        self.assertFalse(accuracy_gate(summary(206), summary(0, total=215)))
        self.assertFalse(accuracy_gate(summary(206), summary(0, endpoint_errors=1)))
        self.assertFalse(accuracy_gate(summary(190, total=200), summary(189, total=200)))
        self.assertFalse(accuracy_gate(summary(207, total=217), summary(206, total=217)))
        self.assertFalse(accuracy_gate(summary(206), {"total": 216, "counts": {"exact": 205}}))

    def test_same_tool_requires_every_v2_enum_to_match(self):
        gold = {"name": "sequence", "arguments": {"first": "hunt", "second": "farm",
                                                   "target": "local", "after": "delivered"}}
        self.assertEqual(score(gold, gold, TOOLS), "exact")
        for key, alternative in (("first", "wood"), ("second", "relief"), ("target", "city"),
                                 ("after", "accepted")):
            with self.subTest(key=key):
                args = {**gold["arguments"], key: alternative}
                self.assertIn(score(gold, {**gold, "arguments": args}, TOOLS),
                              {"invalid_arguments", "wrong_arguments"})
        for tool, args, change in (
            ("query", {"topic": "research", "target": "city"}, {"topic": "work"}),
            ("policy", {"action": "research", "target": "city", "when": "now"}, {"action": "population"}),
            ("settle", {"target": "auto"}, {"target": "woodland"}),
            ("follow", {"action": "proceed"}, {"action": "status"}),
        ):
            with self.subTest(tool=tool):
                self.assertEqual(score({"name": tool, "arguments": args},
                                       {"name": tool, "arguments": {**args, **change}}, TOOLS), "wrong_arguments")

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
        with tempfile.TemporaryDirectory() as directory, patch("release.ORDERS_HOLDOUT_BLOB", git_blob):
            path = Path(directory) / "sample.jsonl"
            path.write_bytes(sample.replace(b"\n", b"\r\n"))
            self.assertEqual(verify_holdout(path), sample)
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
            record = {"train_sha256": "train", "dev_sha256": "dev", "base_gguf_sha256": "base",
                      "settings": {"max_length": 4096}}
            metrics.write_text(json.dumps(record), encoding="utf-8")
            self.assertEqual(verify_training_metrics(metrics, hashes), 4096)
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


class InstallOrdersTest(unittest.TestCase):
    def test_requires_pinned_matching_passes_and_installs_only_evaluated_bytes(self):
        blob = "7" * 40
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            model = root / "candidate.gguf"
            model.write_bytes(b"GGUF synthetic test bytes")
            model_dir = root / "models"
            digest = sha256_file(model)
            report = {"protocol": ORDERS_PROTOCOL, "holdout_git_blob": blob, "accuracy_gate": True,
                      "java_prompt_sha256": DEPLOYMENT_PROMPT_SHA256, "counts": {"holdout": 216},
                      "artifact_sha256": {"gemma_model": digest},
                      "models": {"functiongemma": summary(206), "qwen": summary(205)}}
            safety = {"protocol": ORDERS_PROTOCOL, "sha256": digest, "holdout_blob": blob, "safe": True}

            with patch("release.ORDERS_HOLDOUT_BLOB", "PENDING"):
                with self.assertRaisesRegex(ValueError, "has not been pinned"):
                    install(model, model_dir, report, safety)
            self.assertFalse(model_dir.exists())

            with patch("release.ORDERS_HOLDOUT_BLOB", blob):
                for field, bad in (("safe", 1), ("holdout_blob", "8" * 40), ("sha256", "8" * 64)):
                    with self.subTest(field=field), self.assertRaisesRegex(ValueError, "independent game safety"):
                        install(model, model_dir, report, {**safety, field: bad})
                self.assertFalse(model_dir.exists())
                tied = {**report, "models": {"functiongemma": summary(206), "qwen": summary(206)}}
                with self.assertRaisesRegex(ValueError, "accuracy gate"):
                    install(model, model_dir, tied, safety)

                manifest_path = install(model, model_dir, report, safety)
                self.assertEqual(manifest_path, model_dir / MANIFEST_NAME)
                manifest = manifest_path.read_bytes()
                self.assertEqual(json.loads(manifest),
                                 {**safety, "exact": 206, "total": 216, "qwen_exact": 205})
                installed_model = model_dir / MODEL_NAME
                self.assertEqual(sha256_file(installed_model), digest)

                model.write_bytes(b"other model bytes")
                with self.assertRaisesRegex(ValueError, "evaluated SHA-256"):
                    install(model, model_dir, report, safety)
                self.assertEqual(sha256_file(installed_model), digest)
                self.assertEqual(manifest_path.read_bytes(), manifest)
                self.assertEqual({path.name for path in model_dir.iterdir()}, {MODEL_NAME, MANIFEST_NAME})


if __name__ == "__main__":
    unittest.main()
