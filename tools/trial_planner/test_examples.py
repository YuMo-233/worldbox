"""Contract checks for the handwritten trial planner examples."""

import json
import re
import unittest

from tools.trial_planner.examples import SYSTEM, training_rows


class TrainingRowsTest(unittest.TestCase):
    def test_payloads_follow_the_planner_protocol(self):
        rows = training_rows()
        self.assertEqual(len(rows), 32)
        players = set()
        kinds = set()
        query_targets = set()
        targets = {"current", "point", "a", "b"}
        for row in rows:
            request = json.loads(row["user"])
            reply = json.loads(row["assistant"])
            player = request["player"]
            kind = reply["kind"]
            with self.subTest(player=player):
                self.assertEqual(set(row), {"system", "user", "assistant"})
                self.assertTrue(all(isinstance(value, str) for value in row.values()))
                self.assertEqual(row["system"], SYSTEM)
                self.assertEqual(set(request), {"player", "queries", "facts", "remaining", "targets"})
                self.assertEqual(set(reply), {"kind", "query", "target", "evidence", "text"})
                self.assertTrue(player)
                self.assertNotIn(player, players)
                self.assertIn(request["remaining"], (0, 1, 2))
                self.assertLessEqual(set(request["targets"]), targets)
                self.assertIsInstance(request["queries"], dict)
                self.assertIsInstance(request["facts"], dict)
                self.assertIsInstance(reply["evidence"], list)
                self.assertLessEqual(set(reply["evidence"]), request["facts"].keys())
                self.assertIsInstance(reply["text"], str)
                hanzi = re.findall(r"[一-鿿]", "".join(row.values()))
                self.assertLess(len(hanzi), 220)

                if kind == "query":
                    self.assertGreater(request["remaining"], 0)
                    self.assertIn(reply["query"], request["queries"])
                    self.assertIn(reply["target"], request["targets"])
                    self.assertEqual(reply["evidence"], [])
                    self.assertEqual(reply["text"], "")
                    query_targets.add(reply["target"])
                else:
                    self.assertIn(kind, {"ask", "advice"})
                    self.assertEqual(reply["query"], "")
                    self.assertEqual(reply["target"], "")
                    self.assertTrue(reply["text"].strip())
                    if kind == "advice":
                        self.assertTrue(reply["evidence"])
                players.add(player)
                kinds.add(kind)

        self.assertEqual(kinds, {"ask", "query", "advice"})
        self.assertEqual(query_targets, targets)

    def test_calls_return_fresh_rows(self):
        rows = training_rows()
        rows[0]["user"] = ""
        rows.pop()
        self.assertTrue(training_rows()[0]["user"])
        self.assertEqual(len(training_rows()), 32)
