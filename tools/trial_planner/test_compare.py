import hashlib
import io
import json
from contextlib import contextmanager, redirect_stderr
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from urllib.error import URLError

import compare


class CompareTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent)
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.model = self.root / "synthetic.gguf"
        self.engine = self.root / "synthetic-engine.exe"
        self.lora = self.root / "synthetic-lora.gguf"
        for path in (self.model, self.engine, self.lora):
            path.touch()
        self.cases = self.root / "synthetic-cases.json"
        self.cases.write_text(json.dumps([{
            "id": "synthetic-case-id", "group": "facts", "player": "synthetic-player",
            "queries": {"work": "synthetic-query"}, "targets": ["current"],
            "facts": {"city": "synthetic-fact"}, "replies": {"work/current": "synthetic-read"},
            "required_reads": ["work/current"], "acceptable": ["advice"],
            "must": ["synthetic-answer"], "forbidden": ["synthetic-forbidden"],
        }]), encoding="utf-8")
        self.digest = hashlib.sha256(self.cases.read_bytes()).hexdigest()

    def args(self, mode, output, digest=None):
        return ["--cases", str(self.cases), "--sha256", digest or self.digest,
                "--model", str(self.model), "--engine", str(self.engine),
                "--mode", mode, "--output", str(output)]

    def test_two_independent_runs_match_sampling_and_only_save_aggregates(self):
        launches = []
        requests = []

        @contextmanager
        def fake_server(engine, model, port, context, timeout, options):
            self.assertEqual((engine, model, port), (self.engine, self.model, 0))
            self.assertEqual(context, compare.QWEN_CONTEXT)
            self.assertGreater(timeout, 0)
            launches.append(("start", options))
            try:
                yield "http://127.0.0.1:9399", "synthetic-api-key", {}
            finally:
                launches.append(("end", options))

        def fake_messages(endpoint, payload, timeout, key):
            self.assertEqual(endpoint, "http://127.0.0.1:9399/v1/messages")
            self.assertEqual(key, "synthetic-api-key")
            self.assertEqual(timeout, 90)
            self.assertEqual({k: v for k, v in payload.items() if k not in {"messages", "system"}}, {
                "model": "qwen", "max_tokens": 768, "temperature": 0.1, "top_p": 0.8, "top_k": 20,
                "extra_params": {"chat_template_kwargs": {"enable_thinking": False},
                                 "reasoning_budget": 0, "min_p": 0.0},
            })
            message, = payload["messages"]
            self.assertEqual(message["role"], "user")
            request = json.loads(message["content"])
            requests.append((payload["system"], request))
            if payload["system"] == compare.LEGACY_ROLE:
                self.assertEqual(set(request), {"player", "facts"})
                reply = "synthetic-answer"
            elif request["remaining"] == 2:
                self.assertEqual(request["queries"], {"work": "synthetic-query"})
                reply = json.dumps(dict(kind="query", query="work", target="current", evidence=[], text=""))
            else:
                self.assertIn("synthetic-read", request["facts"]["f1"])
                reply = json.dumps(dict(kind="advice", query="", target="", evidence=["f1"], text="synthetic-answer"))
            return {"type": "message", "content": [{"type": "text", "text": reply}]}

        with patch.object(compare, "server", fake_server), patch.object(compare, "post_json", fake_messages):
            for mode in ("legacy", "planner"):
                out = self.root / mode
                lora = ["--lora", str(self.lora)] if mode == "planner" else []
                self.assertEqual(compare.main(self.args(mode, out, self.digest.upper()) + lora), 0)
                self.assertEqual([file.name for file in out.iterdir()], ["summary.json"])
                summary = (out / "summary.json").read_text(encoding="utf-8")
                self.assertNotIn("synthetic-", summary)
                report = json.loads(summary)
                self.assertEqual(report["mode"], mode)
                self.assertEqual(report["total"]["success"], 1)
                self.assertEqual(report["cases_sha256"], self.digest)
        self.assertEqual([event for event, _ in launches], ["start", "end", "start", "end"])
        self.assertEqual(launches[0][1], compare.QWEN_OPTIONS)
        self.assertEqual(launches[2][1], (*compare.QWEN_OPTIONS, "--lora", str(self.lora)))
        self.assertEqual([system for system, _ in requests],
                         [compare.LEGACY_ROLE, compare.examples.SYSTEM, compare.examples.SYSTEM])

    def test_invalid_inputs_do_not_launch_or_reserve_an_output(self):
        out = self.root / "result"
        with patch.object(compare, "server") as server:
            for data, digest, message in (
                (b"{}", "0" * 64, "SHA-256 mismatch"),
                (b"{}", None, "non-empty JSON array"),
                (b'[{"synthetic-field":1,"synthetic-field":2}]', None, "not valid JSON"),
                (b"[{}]", None, "Invalid blind case"),
            ):
                with self.subTest(message=message):
                    self.cases.write_bytes(data)
                    stderr = io.StringIO()
                    with redirect_stderr(stderr), self.assertRaises(SystemExit) as failure:
                        compare.main(self.args("legacy", out, digest or hashlib.sha256(data).hexdigest()))
                    self.assertEqual(failure.exception.code, 1)
                    self.assertIn(message, stderr.getvalue())
                    self.assertNotIn("synthetic-field", stderr.getvalue())
                    self.assertFalse(out.exists())
            server.assert_not_called()

    def test_failed_launch_keeps_directory_reserved(self):
        out = self.root / "result"
        arguments = self.args("legacy", out)
        with patch.object(compare, "server", side_effect=OSError) as server:
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                compare.main(arguments)
            self.assertEqual(list(out.iterdir()), [])
            self.cases.unlink()
            stderr = io.StringIO()
            with redirect_stderr(stderr), self.assertRaises(SystemExit):
                compare.main(arguments)
            self.assertIn("must be a new directory", stderr.getvalue())
            server.assert_called_once()

    def test_wrapped_connection_timeout_is_counted_as_timeout(self):
        with patch.object(compare, "post_json", side_effect=URLError(TimeoutError())), self.assertRaises(TimeoutError):
            compare.request_text("http://127.0.0.1:9399/v1/messages", "key", "system", "request")


if __name__ == "__main__":
    unittest.main()
