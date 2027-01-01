"""Checks for v2 order training data and the independent development set."""

import io
import sys
import tempfile
import unittest
from collections import Counter, defaultdict
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import dataset
import orders_corpus as corpus


class OrdersCorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.train, cls.dev = corpus.datasets()

    def test_splits_are_deterministic_balanced_and_disjoint(self):
        self.assertEqual((self.train, self.dev), corpus.datasets())
        self.assertEqual(2400, len(self.train))
        self.assertEqual(100, len(self.dev))
        self.assertEqual(corpus.TRAIN_BUDGET, Counter(corpus.gold(row)["name"] for row in self.train))
        self.assertEqual(dict.fromkeys(corpus.TRAIN_BUDGET, 10), Counter(corpus.gold(row)["name"] for row in self.dev))
        self.assertEqual(50, len({row["family"] for row in self.dev}))
        self.assertTrue({row["family"] for row in self.train}.isdisjoint(row["family"] for row in self.dev))
        self.assertTrue(set(map(corpus.utterance_key, self.train)).isdisjoint(map(corpus.utterance_key, self.dev)))
        self.assertEqual(len(self.train), len({corpus.prompt_key(row) for row in self.train}))
        self.assertEqual(len(self.dev), len({corpus.prompt_key(row) for row in self.dev}))

    def test_v1_specific_labels_are_migrated(self):
        rows = {row["id"]: corpus.gold(row) for row in self.train}
        for row_id, action in corpus.LEGACY_ACTION.items():
            with self.subTest(row_id=row_id):
                self.assertEqual(action, rows[row_id]["arguments"]["action"])
        for topic, ids in (("work", corpus.LEGACY_WORK), ("mine", corpus.LEGACY_MINE)):
            for row_id in ids:
                with self.subTest(row_id=row_id):
                    self.assertEqual(topic, rows[row_id]["arguments"]["topic"])
        generic = rows["condition_pairs-capital-develop-1"]["arguments"]
        self.assertEqual(dict(action="develop", target="capital", when="now"), generic)

    def test_sequences_have_supported_ordered_pairs_and_gates(self):
        targets = {"local", "city", "named_city"}
        train_gates = Counter()
        accepted_choices = set()
        delivered_choices = set()
        for row in self.train + self.dev:
            call = corpus.gold(row)
            if call["name"] != "sequence":
                continue
            args = call["arguments"]
            first, second, target, after = (args[key] for key in ("first", "second", "target", "after"))
            self.assertNotEqual(first, second)
            self.assertIn(target, targets)
            if after == "delivered":
                self.assertEqual("hunt", first)
                self.assertIn(second, {"farm", "harvest"})
            if row["family"].startswith("train-"):
                train_gates[after] += 1
                choices = delivered_choices if after == "delivered" else accepted_choices
                choices.add((first, second, target))
        self.assertEqual({"accepted": 200, "delivered": 60}, train_gates)
        self.assertEqual(90, len(accepted_choices))
        self.assertEqual(6, len(delivered_choices))

    def test_same_development_utterance_changes_only_with_prior_proposal(self):
        groups = defaultdict(list)
        for row in self.dev:
            facts = row["messages"][1]["content"].splitlines()
            groups[tuple(facts[:-1])].append((facts[-1], corpus.gold(row)))
        contrast = [dict(group) for group in groups.values() if len(group) > 1]
        self.assertEqual(2, len(contrast))
        for outputs in contrast:
            self.assertEqual({
                "上轮提议：无": {"name": "clarify", "arguments": {"reason": "ambiguous"}},
                "上轮提议：hunt": {"name": "follow", "arguments": {"action": "proceed"}},
            }, outputs)

    def test_cli_writes_new_readable_dataset_files(self):
        with tempfile.TemporaryDirectory(dir=Path(__file__).parent) as temp:
            output = Path(temp, "trial-v2")
            with patch.object(sys, "argv", ["orders_corpus.py", "--output-dir", str(output)]):
                with redirect_stdout(io.StringIO()) as stdout:
                    corpus.main()
            self.assertEqual({"train": 2400, "dev": 100}, dataset.strict_json(stdout.getvalue()))
            self.assertEqual({"train.jsonl", "dev.jsonl", "tools.json"}, {file.name for file in output.iterdir()})
            schema = output / "tools.json"
            self.assertEqual(dataset.TOOLS, dataset.read_tools(schema))
            self.assertEqual(self.train, dataset.load_rows(output / "train.jsonl", schema))
            self.assertEqual(self.dev, dataset.load_rows(output / "dev.jsonl", schema))
            with patch.object(sys, "argv", ["orders_corpus.py", "--output-dir", str(output)]):
                with self.assertRaises(SystemExit), patch("sys.stderr", new_callable=io.StringIO):
                    corpus.main()


if __name__ == "__main__":
    unittest.main()
