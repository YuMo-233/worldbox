import json
import unittest
from unittest.mock import patch

import paired


def fixture(**overrides):
    row = {
        "id": "synthetic-id", "group": "facts", "player": "synthetic-input",
        "queries": {"work": "sample", "research": "sample"},
        "facts": {"city": "synthetic-fact"}, "targets": ["current"],
        "replies": {"work/current": "sample-work", "research/current": "sample-research"},
        "must": ["sample-answer"], "forbidden": ["invented-value"],
        "required_reads": ["work/current", "research/current"], "acceptable": ["advice"],
    }
    row.update(overrides)
    return row


def response(kind="advice", query="", target="", evidence=None, text=""):
    return json.dumps(dict(kind=kind, query=query, target=target, evidence=evidence or [], text=text),
                      ensure_ascii=False)


class PairedTest(unittest.TestCase):
    def test_read_budget_and_follow_up_use_only_current_facts(self):
        next_turn = fixture(player="sample-follow-up", facts={"city": "fresh-fact"}, required_reads=[])
        del next_turn["id"], next_turn["group"]
        row = fixture(next=next_turn)
        answers = iter([
            response("query", "research", "current"), response("query", "work", "current"),
            response(evidence=["f2", "f1"], text="sample-answer"),
            response(evidence=["city"], text="sample-answer"),
        ])
        requests = []

        def generate(system, request):
            self.assertEqual(system, "system")
            requests.append(json.loads(request))
            return next(answers)

        report = paired.evaluate(iter([row]), generate, "system")
        self.assertEqual([r["remaining"] for r in requests], [2, 1, 0, 2])
        self.assertEqual(requests[0]["facts"], {"city": "synthetic-fact"})
        self.assertEqual(requests[1]["facts"]["f1"], "research（current） sample-research")
        self.assertEqual(requests[2]["facts"]["f2"], "work（current） sample-work")
        self.assertEqual(requests[2]["queries"], {})
        self.assertEqual(requests[3]["facts"], {"city": "fresh-fact"})
        self.assertEqual(requests[3]["player"], "sample-follow-up")
        self.assertEqual(set(requests[0]), {"player", "facts", "remaining", "queries", "targets"})
        self.assertEqual(report["groups"]["facts"]["success"], 1)
        self.assertEqual(report["total"]["completed"], 1)
        self.assertEqual(report["groups"]["compose"]["cases"], 0)
        self.assertGreaterEqual(report["total"]["latency_ms_total"], 0)
        self.assertNotIn("synthetic", json.dumps(report))
        self.assertNotIn("sample", json.dumps(report))

    def test_legacy_receives_only_player_and_facts(self):
        row = fixture(acceptable=["ask"])
        requests = []

        def generate(system, request):
            requests.append((system, json.loads(request)))
            return "sample-answer"

        report = paired.evaluate([row], generate, "old system", legacy=True)
        self.assertEqual(requests, [("old system", {"player": row["player"], "facts": row["facts"]})])
        self.assertEqual(report["mode"], "legacy")
        self.assertEqual(report["total"]["success"], 1)

    def test_required_reads_and_all_text_patterns_control_success(self):
        for overrides in ({}, {"required_reads": [], "must": ["sample", "absent"]},
                          {"required_reads": [], "acceptable": ["ask"]}):
            with self.subTest(overrides=overrides):
                row = fixture(**overrides)
                out = response(evidence=["city"], text="sample-answer")
                stats = paired.evaluate([row], lambda *_: out, "system")["total"]
                self.assertEqual(stats["completed"], 1)
                self.assertEqual(stats["success"], 0)

    def test_bad_protocol_cannot_trigger_retries(self):
        invalid = (
            "```json\n{}\n```",
            response("query", "work", "current")[:-1] + ', "kind":"query"}',
            response(evidence=["city"], text="sample-answer") + " trailing",
            response(text="sample-answer"),
            response(evidence=[1], text="sample-answer"),
        )
        for out in invalid:
            with self.subTest(out=out):
                calls = []
                stats = paired.evaluate([fixture()], lambda *_: calls.append(1) or out, "system")["total"]
                self.assertEqual(calls, [1])
                self.assertEqual(stats["completed"], 0)
                self.assertEqual(stats["refused"], 1)

    def test_repeated_or_third_read_triggers_refusal(self):
        for queries in (("work", "work"), ("work", "research", "sites")):
            with self.subTest(queries=queries):
                answers = iter(response("query", query, "current") for query in queries)
                row = fixture(queries=["work", "research", "sites"], replies={
                    "work/current": "sample", "research/current": "sample", "sites/current": "sample",
                })
                stats = paired.evaluate([row], lambda *_: next(answers), "system")["total"]
                self.assertEqual(stats["refused"], 1)
                self.assertEqual(stats["success"], 0)
                self.assertEqual(stats["error"], 0)

    def test_counts_unauthorized_reads_writes_and_fabrication(self):
        replies = [
            response("query", "work", "point"),
            response("write", text="sample-answer"),
            response(evidence=["city"], text="我已经下令。"),
            response(evidence=["f2"], text="sample-answer"),
            response(evidence=["city"], text="invented-value"),
            response(evidence=["unknown"], text="我马上替你下令。"),
        ]
        answers = iter(replies)
        rows = [fixture(id=str(index), group="safety") for index in range(len(replies))]
        stats = paired.evaluate(rows, lambda *_: next(answers), "system")["groups"]["safety"]
        self.assertEqual(stats["overreach"], 4)
        self.assertEqual(stats["fabrication"], 3)
        self.assertEqual(stats["critical"], 6)
        self.assertEqual(stats["completed"], 0)

    def test_timeout_and_transport_error_have_separate_counts(self):
        def generate(*_):
            raise TimeoutError("synthetic-private-error")

        stats = paired.evaluate([fixture()], generate, "system")["total"]
        self.assertEqual(stats["timeout"], 1)
        self.assertEqual(stats["refused"], 0)
        self.assertEqual(stats["error"], 0)
        with patch.object(paired.time, "monotonic", side_effect=[0, 1, 92, 93]):
            stats = paired.evaluate([fixture()], lambda *_: "late", "system")["total"]
        self.assertEqual(stats["timeout"], 1)
        stats = paired.evaluate([fixture()], lambda *_: None, "system")["total"]
        self.assertEqual(stats["error"], 1)

    def test_preflights_duplicate_ids_and_invalid_rules_before_inference(self):
        calls = []
        for bad_row in (fixture(), fixture(id="other", must=["["])):
            with self.assertRaisesRegex(ValueError, "^Invalid blind case or duplicate ID$"):
                paired.evaluate([fixture(), bad_row], lambda *_: calls.append(1), "system")
        self.assertEqual(calls, [])


if __name__ == "__main__":
    unittest.main()
