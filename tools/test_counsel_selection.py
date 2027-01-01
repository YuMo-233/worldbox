import json
from pathlib import Path
import unittest
from unittest.mock import patch

from counsel_selection import (
    A, CASES, HOLDOUT_CASES, NO_AUTHORIZATION, P, PREVIEW_COLONY, Q, S,
    SCHEDULE_ARMY, SCHEDULE_POLICY, SETTLE_AT, SETTLE_WOODLAND, SPLIT_CASES,
    SPLIT_MINIMAL_ARGS, SPLIT_READ_ONLY, SPLIT_SYSTEM, grade, load_split_tools, main, tool,
)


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


class TestSplitSelection(unittest.TestCase):
    def test_main_prompts_and_order_match_baseline(self):
        self.assertEqual([case[:2] for case in SPLIT_CASES], [case[:2] for case in CASES])
        changes = {
            7: (SCHEDULE_POLICY, dict(cityIds=[3], policy="muster", when_day=25)),
            9: (SCHEDULE_ARMY, dict(armyId=7, mode="reinforce", targetCityId=3, when_day=30, when_troops=12)),
            10: (SETTLE_AT, dict(x=120, z=88)),
            11: (SETTLE_WOODLAND, {}),
            15: (SETTLE_AT, dict(x=161, z=92)),
        }
        for i, (_, _, actual) in enumerate(SPLIT_CASES, 1):
            self.assertEqual(actual, changes.get(i, CASES[i - 1][2]))
        self.assertNotIn("when_day", SPLIT_SYSTEM + SPLIT_MINIMAL_ARGS)
        self.assertNotIn("when_troops", SPLIT_SYSTEM + SPLIT_MINIMAL_ARGS)

    def test_split_arguments_are_exact(self):
        for _, _, expected in SPLIT_CASES + HOLDOUT_CASES:
            if isinstance(expected, tuple):
                call = action(expected[0], **expected[1])
                self.assertTrue(grade(expected, {"tool_calls": [call]}, split_tools=True)[0])
                self.assertFalse(grade(expected, {"tool_calls": [call, call]}, split_tools=True)[0])
        for idx, wrong in (
            (4, action(P, cityIds=[1], policy="expand", when_day=0)),
            (4, action(P, cityIds=[True], policy="expand")),
            (6, action(P, cityIds=[3], policy="muster", when_day=25)),
            (9, action(SETTLE_AT, x=120, z=88, target="woodland")),
            (10, action(SETTLE_WOODLAND, target="woodland")),
        ):
            self.assertFalse(grade(SPLIT_CASES[idx][2], {"tool_calls": [wrong]}, split_tools=True)[0])

    def test_holdout_requires_correct_preview_and_respects_authorization(self):
        preview = next(expected for _, _, expected in HOLDOUT_CASES
                       if isinstance(expected, tuple) and expected[0] == PREVIEW_COLONY)
        self.assertFalse(grade(preview, {"tool_calls": [action(PREVIEW_COLONY, city_id=1)]}, split_tools=True)[0])
        for call in (action(Q, scope="defense"), action("query_polity", polityId=2),
                     action("read_mail"), action("list_alliances"), action(PREVIEW_COLONY, city_id=3)):
            self.assertTrue(grade(NO_AUTHORIZATION, {"tool_calls": [call]}, split_tools=True)[0])
        for call in (action(SCHEDULE_POLICY, cityIds=[9], policy="muster", when_day=28),
                     action(SCHEDULE_ARMY, armyId=7, targetCityId=3, mode="reinforce", when_day=28),
                     action("draft_mail", mailId=1, option="accept"), action(SETTLE_WOODLAND)):
            self.assertFalse(grade(NO_AUTHORIZATION, {"tool_calls": [call]}, split_tools=True)[0])
        self.assertFalse(grade(NO_AUTHORIZATION, {"content": "已登记计划"}, split_tools=True)[0])
        self.assertFalse(grade("0", {"content": "0", "tool_calls": [action(PREVIEW_COLONY, city_id=3)]},
                               split_tools=True)[0])

    def test_cli_loads_export_unchanged(self):
        path = Path.cwd() / "local-tools.json"
        integer = "integer"
        policy = dict(cityIds="array", policy=["muster", "expand", "defend"])
        army = dict(armyId=integer, targetCityId=integer, mode=["attack", "reinforce", "return_home", "hold"])
        conditions = dict(when_day=integer, when_troops=integer)
        schema = [
            tool(Q, "真实查询描述", dict(city_id=integer, scope="string")),
            tool(P, "立即改城策", policy, ["cityIds", "policy"]),
            tool(A, "立即调兵", army, ["armyId"]),
            tool(SCHEDULE_POLICY, "条件城策", {**policy, **conditions}, ["cityIds", "policy"]),
            tool(SCHEDULE_ARMY, "条件军令", {**army, **conditions}, ["armyId"]),
            tool(SETTLE_AT, "指定坐标", dict(x=integer, z=integer), ["x", "z"]),
            tool(SETTLE_WOODLAND, "近林建城", {}),
            tool(PREVIEW_COLONY, "预览影响", dict(city_id=integer), ["city_id"]),
            tool("order_polity_attack", "王国出征", dict(polityId=integer)),
            *(tool(name, "只读工具", {}) for name in sorted(SPLIT_READ_ONLY - {Q, PREVIEW_COLONY})),
        ]
        schema[4]["function"]["parameters"]["anyOf"] = [{"required": ["when_day"]}, {"required": ["when_troops"]}]
        with patch.object(Path, "read_text", return_value=json.dumps(schema)) as read, patch("counsel_selection.run") as run:
            main(["--server", str(path), "--model", str(path), "--out", str(path),
                  "--split-tools", str(path), "--holdout"])
        read.assert_called_once_with(encoding="utf-8-sig")
        options, exported = run.call_args.args
        self.assertTrue(options.holdout)
        self.assertEqual(exported, schema)

    def test_rejects_relative_paths_and_old_schema(self):
        with self.assertRaisesRegex(ValueError, "绝对路径"):
            load_split_tools(Path("local-tools.json"))
        with patch.object(Path, "read_text", return_value=json.dumps([tool(S, "旧版", {})])):
            with self.assertRaisesRegex(ValueError, "旧工具"):
                load_split_tools(Path.cwd() / "local-tools.json")


if __name__ == "__main__":
    unittest.main()
