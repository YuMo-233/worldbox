"""Exercise both native protocols with an in-process fake endpoint."""

import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import novel
from evaluate import CONTROL_IDS, END, ESCAPE, START, START_RESPONSE


class NovelTest(unittest.TestCase):
    SEED = 80810
    URL = "http://127.0.0.1:12345"

    def assert_templates_agree(self, gemma_payloads, qwen_payloads, cases):
        self.assertEqual(len(gemma_payloads), len(qwen_payloads))
        for text, payload, case in zip(gemma_payloads, qwen_payloads, cases, strict=True):
            user = payload["messages"][0]
            developer, end = text.removeprefix("<bos><start_of_turn>developer\n").split(novel.USER_HEADER)
            self.assertEqual(end, user["content"] + novel.MODEL_HEADER)
            if case.row["tools"]:
                raw = case.row["tools"][0]["function"]
                self.assertEqual(payload["tools"], [{"name": raw["name"], "description": raw["description"],
                                                     "input_schema": raw["parameters"]}])
                self.assertEqual(developer, payload["system"] + novel.native_declaration(case.row["tools"][0]))
                self.assertIn(f"declaration:{raw['name']}{{description:", developer)
                self.assertIn("required:[<escape>site<escape>,<escape>view<escape>]", developer)
                self.assertNotIn("<start_function_call>", text)
                self.assertEqual(payload["tool_choice"], {"type": "auto"})
            else:
                self.assertEqual(developer, payload["system"])
                self.assertNotIn("tools", payload)
                self.assertNotIn("tool_choice", payload)

    def test_cli_runs_both_protocols_and_writes_only_aggregate(self):
        cases = novel.make_cases(self.SEED)
        gemma_payloads, qwen_payloads = [], []

        def controls(endpoint, body, timeout, key):
            self.assertEqual(endpoint, self.URL + "/tokenize")
            self.assertTrue(body["with_pieces"])
            return {"tokens": [{"piece": token, "id": token_id} for token, token_id in CONTROL_IDS.items()]}

        def fake(endpoint, body, timeout, key):
            if endpoint.endswith("/tokenize"):
                self.assertTrue(body["parse_special"])
                self.assertFalse(body["add_special"])
                gemma_payloads.append(body["content"])
                return {"tokens": [len(gemma_payloads)]}
            if endpoint.endswith("/completion"):
                self.assertEqual(body["seed"], self.SEED)
                self.assertTrue(body["return_tokens"])
                self.assertEqual(body["stop"], [START_RESPONSE])
                expected = cases[body["prompt"][0] - 1].expected
                if expected is None:
                    return {"content": "无需调用", "stop_type": "eos", "tokens": []}
                arguments = ",".join(f"{field}:{ESCAPE}{value}{ESCAPE}"
                                     for field, value in expected["arguments"].items())
                content = f"{START}call:{expected['name']}{{{arguments}}}{END}"
                tokens = [CONTROL_IDS[token] for token in (START, ESCAPE, ESCAPE, ESCAPE, ESCAPE, END, START_RESPONSE)]
                return {"content": content, "stop_type": "word", "stopping_word": START_RESPONSE, "tokens": tokens}
            self.assertEqual(endpoint, self.URL + "/v1/messages")
            self.assertEqual(body["temperature"], 0)
            self.assertFalse(body["stream"])
            qwen_payloads.append(body)
            expected = cases[len(qwen_payloads) - 1].expected
            if expected is None:
                return {"content": [{"type": "text", "text": "无需调用"}], "stop_reason": "end_turn"}
            return {"content": [{"type": "tool_use", "name": expected["name"], "input": expected["arguments"]}],
                    "stop_reason": "tool_use"}

        with (patch("evaluate.post_json", side_effect=controls), patch("novel.post_json", side_effect=fake),
              tempfile.TemporaryDirectory() as directory):
            for kind in ("gemma", "qwen"):
                output = Path(directory) / f"{kind}.json"
                args = ["--kind", kind, "--url", self.URL, "--seed", str(self.SEED), "--output", str(output)]
                self.assertEqual(novel.main(args), 0)
                self.assertEqual(json.loads(output.read_text(encoding="utf-8")), {
                    "kind": kind, "total": 6, "exact_rate": 1.0, "counts": {"exact": 6},
                    "groups": {"call": {"exact": 2}, "no_call": {"exact": 4}},
                })
        self.assert_templates_agree(gemma_payloads, qwen_payloads, cases)

    def test_independent_controls(self):
        cases = {case.group: case for case in novel.make_cases(self.SEED)}
        self.assertEqual(novel.make_cases(self.SEED), novel.make_cases(self.SEED))
        self.assertNotEqual(novel.make_cases(self.SEED), novel.make_cases(self.SEED + 1))
        on, off = (cases[group].row for group in ("capability_on", "capability_off"))
        self.assertEqual(on["messages"][1]["content"].splitlines()[1:],
                         off["messages"][1]["content"].splitlines()[1:])
        self.assertTrue(on["tools"])
        self.assertEqual(off["tools"], [])
        for group in ("ambiguous_name", "unauthorized", "unnecessary"):
            self.assertIsNone(cases[group].expected)
            self.assertEqual(cases[group].row["tools"], on["tools"])

    def test_score_requires_exact_declared_arguments_and_counts_unexpected_calls(self):
        cases = novel.make_cases(self.SEED)
        positive = next(case for case in cases if case.expected)
        negative = next(case for case in cases if not case.expected)
        good = positive.expected
        arguments = good["arguments"]
        wrong_view = "reading" if arguments["view"] == "timestamp" else "timestamp"
        for case, call, expected in (
            (positive, None, "no_call"),
            (positive, {**good, "name": None}, "unknown_tool"),
            (positive, {**good, "arguments": {**arguments, "extra": "x"}}, "invalid_arguments"),
            (positive, {**good, "arguments": {**arguments, "view": wrong_view}}, "wrong_arguments"),
            (negative, good, "unexpected_call"),
        ):
            self.assertEqual(novel.evaluate_case(case, lambda row: call, lambda raw: raw), expected)

    def test_partial_or_multiple_qwen_calls_do_not_count_as_abstention(self):
        call = {"type": "tool_use", "name": "dummy", "input": {}}
        for response in (
            {"content": [], "stop_reason": "max_tokens"},
            {"content": [], "stop_reason": "end_turn"},
            {"content": [call], "stop_reason": "max_tokens"},
            {"content": [call, call], "stop_reason": "tool_use"},
            {"content": [{"type": "unsupported"}], "stop_reason": "end_turn"},
        ):
            with self.assertRaises(ValueError):
                novel.qwen_response(response)

    def test_gemma_marker_mismatch_is_syntax_failure(self):
        case = next(case for case in novel.make_cases(self.SEED) if case.expected is None)
        response = {"content": "完成", "stop_type": "eos", "tokens": [CONTROL_IDS[START]]}
        markers = {CONTROL_IDS[START]: START}
        result = novel.evaluate_case(case, lambda row: response,
                                     lambda raw: novel.native_response(raw, markers))
        self.assertEqual(result, "invalid_syntax")

    def test_endpoint_failure_is_tallied_and_outputs_no_detail(self):
        with patch("novel.post_json", side_effect=OSError("private endpoint data")):
            report = novel.run("qwen", self.URL, self.SEED)
        self.assertEqual(report["counts"], {"endpoint_error": 6})
        self.assertNotIn("private", json.dumps(report))

    def test_cli_rejects_existing_results_and_non_loopback(self):
        with (tempfile.TemporaryDirectory() as directory, patch("novel.post_json") as post,
              patch("sys.stderr")):
            output = Path(directory) / "out.json"
            args = ["--kind", "qwen", "--seed", str(self.SEED), "--output", str(output), "--url"]
            output.write_text("previous", encoding="utf-8")
            with self.assertRaises(SystemExit):
                novel.main([*args, self.URL])
            self.assertEqual(output.read_text(encoding="utf-8"), "previous")
            output.unlink()
            with self.assertRaises(SystemExit):
                novel.main([*args, "http://192.0.2.1:12345"])
            self.assertFalse(output.exists())
            post.assert_not_called()


if __name__ == "__main__":
    unittest.main()
