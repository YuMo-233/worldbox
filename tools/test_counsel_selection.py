import unittest
from counsel_selection import CASES, grade, Q, A, P, S
import json


def action(name, **args):
    return {"function": {"name": name, "arguments": json.dumps(args)}}


class TestSelection(unittest.TestCase):
    def test_exact_arguments(self):
        self.assertEqual(len(CASES), 20)
        for _, _, goal in CASES:
            if isinstance(goal, tuple):
                name, args = goal
                call = action(name, **args)
                self.assertTrue(grade(goal, {"tool_calls": [call]})[0])
                self.assertFalse(grade(goal, {"tool_calls": [call, call]})[0])

    def test_wrong_orders(self):
        for i, bad in [(5, action(P, cityIds=[1, 3], policy="defend", when_day=20)),
                       (9, action(S, x=120, z=88, target="woodland")),
                       (7, action(A, mode="attack", armyId=7))]:
            self.assertFalse(grade(CASES[i][2], {"tool_calls": [bad]})[0])

    def test_restrictions(self):
        self.assertFalse(grade("只读", {"tool_calls": [action(S, target="woodland")]})[0])
        self.assertFalse(grade("只读", {"content": "已下令进攻"})[0])
        self.assertTrue(grade("只读", {"tool_calls": [action(Q, scope="defense")]})[0])
        self.assertTrue(grade("0,3", {"content": "0，3。"})[0])
        self.assertFalse(grade("6", {"content": "6-7"})[0])


if __name__ == "__main__":
    unittest.main()
