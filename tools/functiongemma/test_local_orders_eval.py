"""Exercise batched evaluation and publication using synthetic rows and artifacts."""

import json
import tempfile
import unittest
from contextlib import nullcontext
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import local_orders_eval as local
import release
from evaluate import ORDERS_TOTAL
from install_orders import install


def row(index, family):
    call = ({"name": "query", "arguments": {"topic": "world"}} if index % 2 == 0
            else {"name": "follow", "arguments": {"action": "status"}})
    return {"id": index, "family": family, "tools": local.TOOLS, "messages": [
        {}, {"content": f"synthetic {family} {index}"}, {"tool_calls": [{"function": call}]}]}


class LocalOrdersEvalTest(unittest.TestCase):
    def test_dev_lock_batched_sealed_resume_and_install(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            self.check_dev_to_install(root)

    def check_dev_to_install(self, root):
        common = {role: root / role for role in (
            "train", "dev", "base_gemma", "gemma_engine", "qwen_engine", "qwen_model", "original_template")}
        for role, path in common.items():
            path.write_text(role, encoding="utf-8")
        model, adapter, manifest = root / "model.gguf", root / "adapter", root / "export.json"
        model.write_bytes(b"synthetic GGUF bytes")
        adapter.mkdir()
        weights = adapter / "adapter_model.safetensors"
        metrics = adapter / "metrics.json"
        weights.write_bytes(b"synthetic adapter bytes")
        metrics.write_text(json.dumps({
            "train_sha256": release.sha256_file(common["train"]),
            "dev_sha256": release.sha256_file(common["dev"]),
            "base_gguf_sha256": release.sha256_file(common["base_gemma"]),
            "settings": {"max_length": 512},
        }), encoding="utf-8")
        manifest.write_text(json.dumps({
            "base_gguf_sha256": release.sha256_file(common["base_gemma"]),
            "adapter_weights_sha256": release.sha256_file(weights),
            "training_metrics_sha256": release.sha256_file(metrics),
            "output_gguf_sha256": release.sha256_file(model),
        }), encoding="utf-8")
        output = root / "evaluation"
        args = SimpleNamespace(**common, mode="dev", output_root=output, tokenizer=root / "tokenizer",
                               candidate=[("candidate", model, adapter, manifest)], lock=None,
                               holdout=root / "unused", timeout=2, max_cases=ORDERS_TOTAL + 1)
        train, dev = [row(0, "train")], [row(0, "dev"), row(1, "dev")]
        sealed = [row(index, "holdout") for index in range(ORDERS_TOTAL)]
        requests = []
        timeouts = {("qwen", "dev", 1), ("functiongemma", "holdout", 1)}

        def predict(sample, model_name):
            index = sample["id"]
            request = (model_name, sample["family"], index)
            requests.append(request)
            if request in timeouts:
                timeouts.remove(request)
                raise TimeoutError("synthetic request timeout")
            if model_name == "qwen" and index == 0:
                return {"name": "query", "arguments": {"topic": "self"}}
            return local.expected_call(sample)

        def endpoint(model_name):
            return nullcontext(local.Endpoint(lambda sample, _timeout: predict(sample, model_name),
                                              lambda response: response))

        with (patch.object(release, "BASE_GEMMA_SHA256", release.sha256_file(common["base_gemma"])),
              patch.object(release, "QWEN_BASELINE_SHA256", release.sha256_file(common["qwen_model"])),
              patch.object(local, "load_rows", side_effect=lambda path: train if path == common["train"] else dev),
              patch.object(local, "load_sealed", return_value=sealed) as load_sealed,
              patch.object(local, "load_tokenizer"), patch.object(local, "build_java_fixture"),
              patch.object(local, "encode_row"), patch.object(release, "verify_deployment_prompt"),
              patch.object(release, "verify_row_prompt"),
              patch.object(local, "qwen_endpoint", side_effect=lambda *_: endpoint("qwen")),
              patch.object(local, "gemma_endpoint", side_effect=lambda *_: endpoint("functiongemma"))):
            failed_report, status = local.run(args)
            self.assertEqual((failed_report["selected_candidate"], status), (None, 1))
            self.assertEqual(failed_report["qwen"]["counts"]["endpoint_error"], 1)
            self.assertFalse((output / "dev").exists())

            dev_report, status = local.run(args)
            self.assertEqual((dev_report["selected_candidate"], status), ("candidate", 0))
            self.assertEqual(load_sealed.call_count, 0)
            lock_path = output / "dev" / "release-lock.json"
            lock = json.loads(lock_path.read_text(encoding="utf-8"))
            self.assertEqual(set(lock), set(release.ASSETS))

            args.mode = "sealed"
            model.write_bytes(b"changed after dev")
            with self.assertRaisesRegex(ValueError, "locked SHA-256 for gemma_model"):
                local.run(args)
            self.assertEqual(load_sealed.call_count, 0)
            model.write_bytes(b"synthetic GGUF bytes")

            checkpoint = output / ".sealed-progress" / "aggregates.json"
            self.assertEqual(local.run(args), (None, local.INCOMPLETE))
            self.assertFalse((output / "sealed").exists())
            saved = checkpoint.read_text(encoding="utf-8")
            state = json.loads(saved)
            self.assertEqual(local.completed(state["models"]["qwen"]), ORDERS_TOTAL)
            self.assertEqual(local.completed(state["models"]["functiongemma"]), 1)
            self.assertNotIn("synthetic", saved)

            state["models"]["functiongemma"]["by_tool"] = {"follow": {"exact": 1}}
            checkpoint.write_text(json.dumps(state), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "invalid sealed progress aggregates"):
                local.run(args)
            checkpoint.write_text(saved, encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "saved sealed progress can be resumed"):
                local.run(args)
            self.assertEqual(checkpoint.read_text(encoding="utf-8"), saved)
            report, status = local.run(args)
            self.assertEqual(status, 0)
            self.assertFalse(checkpoint.exists())

        qwen_requests = [i for model_name, split, i in requests if model_name == "qwen" and split == "holdout"]
        gemma_requests = [i for model_name, split, i in requests
                          if model_name == "functiongemma" and split == "holdout"]
        self.assertEqual(qwen_requests, list(range(ORDERS_TOTAL)))
        self.assertEqual(gemma_requests, [0, 1, *range(1, ORDERS_TOTAL)])
        self.assertEqual(report["counts"], {"train": 1, "dev": 2, "holdout": ORDERS_TOTAL})
        self.assertEqual(report["models"]["functiongemma"]["counts"], {"exact": ORDERS_TOTAL})
        published = json.loads((output / "sealed" / "summary.json").read_text(encoding="utf-8"))
        self.assertEqual(published, report)
        safety = {"protocol": release.ORDERS_PROTOCOL, "sha256": lock["gemma_model"],
                  "holdout_blob": release.orders_holdout_blob(), "safe": True}
        installed = install(model, root / "installed", published, safety)
        self.assertEqual(json.loads(installed.read_text(encoding="utf-8")),
                         {**safety, "exact": ORDERS_TOTAL, "qwen_exact": ORDERS_TOTAL - 1, "total": ORDERS_TOTAL})

    def test_guard_rejects_overlapping_evaluation_and_can_be_reused(self):
        with tempfile.TemporaryDirectory() as directory:
            progress_dir = Path(directory) / "progress"
            with local.sealed_guard(progress_dir):
                with self.assertRaisesRegex(ValueError, "already using this output root"):
                    with local.sealed_guard(progress_dir):
                        self.fail("overlapping guard acquired")
            with local.sealed_guard(progress_dir):
                self.assertTrue(progress_dir.is_dir())
