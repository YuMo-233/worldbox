"""离线验证试玩工单步骤与回执，所有游戏接口用假对象。"""

from contextlib import nullcontext, redirect_stderr
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, call, patch

from trial_orders_playcheck import (
    DriveError, OrdersDriver, client_traces, export_steps, main, matching_turn, read_steps, replay, validate_steps,
)


class ExportStepsTests(unittest.TestCase):
    def test_original_round_trips_to_replay_without_constructing_driver(self):
        words = ["镜头移开了也别让它自己跑出去打", "好。", "好。"]
        with TemporaryDirectory() as directory, patch("trial_orders_playcheck.OrdersDriver") as driver:
            output = Path(directory) / "steps.json"
            args = ["--export-steps", "original", "--output", str(output), "--allow-silent-turn", "3"]
            for word in words:
                args.extend(("--say", word))
            self.assertEqual(main(args), 0)
            expected = [{"city": None}, {"say": words[0]}, {"say": words[1]},
                        {"say": words[2], "allow_silent": True}, {"city": None}]
            self.assertEqual(read_steps(output), expected)
            with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
                main(args)
            driver.assert_not_called()

    def test_point_scenarios_require_coordinates_and_open_plan_for_review(self):
        for scenario in ("mine", "settle"):
            with self.subTest(scenario=scenario):
                with self.assertRaisesRegex(DriveError, "实测"):
                    export_steps(scenario, [], None)
                point = [116, 93, -42, 15]
                steps = export_steps(scenario, [], point)
                self.assertEqual(steps[1], {"point": point})
                self.assertEqual(steps[-1], {"click": "#ya-plan"})
        for point in ([1, 2, False, 4], [-1, 2, 3, 4], [1, 2, 3]):
            with self.subTest(point=point), self.assertRaises(DriveError):
                validate_steps([{"point": point}])

    def test_hold_keeps_two_adjacent_replay_turns_and_city_readings(self):
        steps = export_steps("hold", [], None)
        self.assertEqual(steps[-4:], [{"say": "好。"}, {"city": None},
                                      {"say": "好。", "allow_silent": True}, {"city": None}])
        self.assertIn({"say": "撤回"}, export_steps("withdraw", [], None))
        self.assertEqual(export_steps("research", [], None)[-1], {"click": "#ya-plan"})

    def test_smoke_scenarios_export_without_constructing_driver(self):
        with TemporaryDirectory() as directory, patch("trial_orders_playcheck.OrdersDriver") as driver:
            for scenario in ("ordinary", "no-model", "integration"):
                with self.subTest(scenario=scenario):
                    output = Path(directory) / f"{scenario}.json"
                    self.assertEqual(main(["--export-steps", scenario, "--output", str(output)]), 0)
                    self.assertEqual(read_steps(output), export_steps(scenario, [], None))
            driver.assert_not_called()
        ordinary = export_steps("ordinary", [], None)
        self.assertFalse(ordinary[1]["check"]["trial_open_visible"])
        no_model = export_steps("no-model", [], None)
        self.assertEqual(no_model[1]["check"]["model"], "missing")
        self.assertIn({"click": "#wb-do-research", "reveal": True, "check": {"plan_visible": True}}, no_model)
        self.assertIn({"click": "#ya-detail-close", "expect": "已取消", "check": {"plan_visible": True}}, no_model)
        integration = export_steps("integration", [], None)
        self.assertEqual(integration[2]["trace"], {"FunctionGemma": "query", "Qwen": "answer"})

    def test_invalid_assertions_are_rejected_before_replay(self):
        for step in ({"click": "#wb-next", "check": {"office_city": True}},
                     {"observe": True, "check": {"model": "ready"}},
                     {"click": "#ya-plan", "reveal": True},
                     {"click": "#wb-do-research", "reveal": 1},
                     {"say": "查粮", "reveal": True},
                     {"click": "#ya-plan", "trace": {"game": "ACCEPTED"}},
                     {"say": "查粮", "trace": {"Qwen": "any result"}},
                     {"city": None, "policy": "守城"}):
            with self.subTest(step=step), self.assertRaises(DriveError):
                validate_steps([step])


class DriverTests(unittest.TestCase):
    def setUp(self):
        self.driver = OrdersDriver.__new__(OrdersDriver)
        self.driver.aui = Mock(return_value=nullcontext(object()))
        self.driver.debug_state = Mock()

    def test_repeat_waits_for_new_player_row_even_when_reply_is_empty(self):
        doc = Mock()
        doc.query.return_value = None
        self.driver.chat_doc = Mock(return_value=doc)
        previous = {"prompt": "好。", "reply": "旧回执", "status": "", "busy": False, "sent_count": 3, "error": ""}
        waiting = {**previous, "sent_count": 4, "status": "已确认，等待处理结果。"}
        new = {**previous, "sent_count": 4, "reply": ""}
        self.driver.latest = Mock(side_effect=[previous, previous, waiting, new])

        def wait_for_observations(_, observe):
            self.assertIsNone(observe())
            self.assertIsNone(observe())
            return observe()

        self.driver.wait = wait_for_observations
        self.assertEqual(self.driver.send_order("好。", True), new)
        doc.fill.assert_called_once_with("#ya-input", "好。")
        doc.click.assert_called_once_with("#ya-send")

    def test_aim_must_be_explicitly_off_before_checking_placement(self):
        self.driver.close = Mock()
        self.driver.gui_point = Mock(return_value={"mouseGrabbed": False})
        self.driver.status = Mock(return_value={"phase": "RUNNING"})
        for value in ("off", "false", "on", "true", "unknown"):
            with self.subTest(value=value):
                self.driver.client_probe = Mock(side_effect=[f"active={value} 能力=-", "选点=是 预览=否"])
                expected = "请先退出放置" if value in ("off", "false") else "请先退出上帝能力"
                with self.assertRaisesRegex(DriveError, expected):
                    self.driver.point(116, 93, 42, 15)
                self.driver.aui.assert_not_called()

    def test_point_checks_visible_game_scope_after_real_click(self):
        self.driver.point = Mock(return_value={"gui": [116, 93], "world": [-42, 15]})
        actual = {"panel": "chat", "scope": "选地 -42, 15"}
        self.driver.read_ui = Mock(side_effect=[{"panel": "chat", "scope": "选地 -41, 15"}, actual])

        def wait_for_point(_, observe):
            self.assertIsNone(observe())
            return observe()

        self.driver.wait = wait_for_point
        result = self.driver.replay_step({"point": [116, 93, -42, 15]})
        self.driver.point.assert_called_once_with(116, 93, -42, 15)
        self.assertEqual(result["ui"], actual)

    def test_city_navigation_waits_for_expected_new_city(self):
        before = {"panel": "manual", "office_city": 1, "status": {}}
        self.driver.read_ui = Mock(side_effect=[before, {**before, "office_city": 3}, {**before, "office_city": 2}])
        check = {"office_city": 2}
        self.assertIsNone(self.driver.read_click(None, "#wb-next", before, None, check))
        self.assertIsNone(self.driver.read_click(None, "#wb-next", before, None, check))
        self.assertEqual(self.driver.read_click(None, "#wb-next", before, None, check)["office_city"], 2)

    def office_click_harness(self, button_y, tabs):
        selector = "#wb-do-research"
        panel = "#wb-trial-orders"
        state = {"focus": None, "button_y": button_y}
        doc = Mock()
        doc.require.side_effect = {panel: "panel", selector: "research"}.__getitem__
        doc.query.side_effect = lambda value: state["focus"] if value == f"{panel} button:focus" else None
        doc.attributes.side_effect = lambda node: {"id": node}

        def action(method, *, nodeId):
            if method == "click":
                self.assertEqual(nodeId, "research")
                self.assertLess(12, state["button_y"] + 14)
                self.assertLess(state["button_y"] + 14, 228)
                return {}
            self.assertEqual(method, "getBoxModel")
            if nodeId == "panel":
                return {"padding": {"x": 9, "y": 12, "width": 409, "height": 216}}
            self.assertEqual(nodeId, "research")
            return {"border": {"x": 200, "y": state["button_y"], "width": 80, "height": 28}}

        def tab(key):
            self.assertEqual(key, "TAB")
            state["focus"], state["button_y"] = next(tabs)

        def wait(description, read):
            observation = read()
            if observation is None:
                raise DriveError(description)
            return observation

        doc.call.side_effect = action
        before = {"panel": "manual", "office_city": 1, "status": {}}
        self.driver.read_ui = Mock(return_value=before)
        self.driver.document = Mock(return_value=doc)
        self.driver.debug_state.return_value = {"screen": {"name": "TrialOfficeScreen"}}
        self.driver.office_baseline = (0, "")
        self.driver.key = Mock(side_effect=tab)
        self.driver.wait = wait
        return selector, doc, state

    def test_clipped_button_remeasures_after_each_tab_and_clicks_once(self):
        selector, doc, state = self.office_click_harness(300, iter((("wb-do-work", 300),
                                                                    ("wb-do-research", 241))))
        wait = self.driver.wait

        def animate(description, probe):
            if description == "目标按钮滚入办事面板":
                self.assertIsNone(probe())
                state["button_y"] = 194
            return wait(description, probe)

        self.driver.wait = animate
        before = self.driver.click_order(None, selector, reveal=True)
        self.assertEqual(self.driver.key.call_count, 2)
        self.assertEqual([entry for entry in doc.call.call_args_list if entry.args == ("click",)],
                         [call("click", nodeId="research")])
        self.assertEqual([item.get("focus") for item in before["office_click"]],
                         [None, None, "wb-do-work", "wb-do-research", "wb-do-research"])
        self.assertTrue(before["office_click"][-1]["center_visible"])

    def test_visible_button_clicks_without_tab_even_with_reveal_enabled(self):
        selector, doc, _ = self.office_click_harness(180, iter(()))
        self.driver.click_order(None, selector, reveal=True)
        self.driver.key.assert_not_called()
        doc.call.assert_called_with("click", nodeId="research")

    def test_disabled_reveal_and_stalled_focus_never_click_clipped_button(self):
        selector, doc, _ = self.office_click_harness(300, iter(((None, 300),)))
        with self.assertRaisesRegex(DriveError, "裁切"):
            self.driver.click_order(None, selector)
        self.driver.key.assert_not_called()
        with self.assertRaisesRegex(DriveError, "TAB 改变焦点"):
            self.driver.click_order(None, selector, reveal=True)
        self.driver.key.assert_called_once_with("TAB")
        self.assertFalse(self.driver.last_click_measurements[-1]["center_visible"])
        self.assertTrue(all(entry.args != ("click",) for entry in doc.call.call_args_list))

    def test_focus_cycle_stops_before_repeating_the_same_navigation(self):
        selector, doc, _ = self.office_click_harness(300, iter((("wb-do-work", 300), (None, 300))))
        with self.assertRaisesRegex(DriveError, "回到先前焦点"):
            self.driver.click_order(None, selector, reveal=True)
        self.assertEqual(self.driver.key.call_count, 2)
        self.assertTrue(all(entry.args != ("click",) for entry in doc.call.call_args_list))

    def test_manual_action_waits_for_new_receipt_after_return_to_chat(self):
        receipt = "【实况】手动办事 · 东城\n打猎工单 #5"
        stale = {"panel": "chat", "status": {}, "last_assistant": receipt, "assistant_count": 1}
        fresh = {**stale, "assistant_count": 2}
        self.driver.office_baseline = (1, receipt)
        wrong_city = {**fresh, "last_assistant": receipt.replace("东城", "西城")}
        same_prefix = {**fresh, "last_assistant": receipt.replace("东城\n", "东城外 · ")}
        fresh["last_assistant"] = receipt.replace("\n", " · ")
        self.driver.read_ui = Mock(side_effect=[stale, wrong_city, same_prefix, fresh])
        before = {"panel": "manual", "status": {}, "office_city": 2, "office_city_name": "东城"}
        self.assertIsNone(self.driver.read_click(None, "#wb-do-hunt", before, "工单 #5"))
        self.assertIsNone(self.driver.read_click(None, "#wb-do-hunt", before, "工单 #5"))
        self.assertIsNone(self.driver.read_click(None, "#wb-do-hunt", before, "工单 #5"))
        self.assertEqual(self.driver.read_click(None, "#wb-do-hunt", before, "工单 #5"), fresh)

    def test_confirmation_waits_for_server_status_and_cancel_stays_in_detail(self):
        pending = {"panel": "detail", "status": {"#ya-detail-status": "当前状态：待确认"}}
        confirming = {"panel": "chat", "status": {"#ya-plan-state": "已确认"}}
        waiting = {"panel": "chat", "status": {"#ya-plan-state": "等待回执"}}
        accepted = {"panel": "chat", "status": {"#ya-plan-state": "命令已受理"}}
        cancelled = {"panel": "detail", "status": {"#ya-detail-status": "已撤回，未执行。"},
                     "detail_can_confirm": False, "detail_can_cancel": False}
        self.driver.read_ui = Mock(side_effect=[confirming, waiting, accepted, cancelled])
        self.assertIsNone(self.driver.read_click(None, "#ya-detail-exec", pending, None))
        self.assertIsNone(self.driver.read_click(None, "#ya-detail-exec", pending, None))
        self.assertEqual(self.driver.read_click(None, "#ya-detail-exec", pending, "命令已受理"), accepted)
        self.assertEqual(self.driver.read_click(None, "#ya-detail-cancel", pending, "已撤回",
                                               {"detail_can_confirm": False}), cancelled)

    def test_city_policy_is_read_from_server_and_missing_city_fails(self):
        self.driver.status = Mock(return_value={
            "phase": "RUNNING", "cities": [{"id": 2, "summary": "城 粮10 幸福2 科技3 兵4 墙0 策守城"}],
        })
        self.assertEqual(self.driver.read_cities(2, "守城")["cities"][0]["troops"], 4)
        with self.assertRaisesRegex(DriveError, "预期 扩张"):
            self.driver.read_cities(2, "扩张")
        with self.assertRaisesRegex(DriveError, "没有城市 #3"):
            self.driver.read_cities(3)


class TraceTests(unittest.TestCase):
    def test_sources_must_share_one_turn(self):
        expected = {"FunctionGemma": "query", "Qwen": "answer"}
        split = "[trial-talk] turn=ab source=FunctionGemma result=query\n[trial-talk] turn=12 source=Qwen result=answer\n"
        self.assertIsNone(matching_turn(client_traces(split), expected))
        matched = split + "[trial-talk] turn=ab source=Qwen result=answer\n"
        self.assertEqual(matching_turn(client_traces(matched), expected), "ab")

    def test_failed_trace_assertion_keeps_ui_and_partial_trace_without_completion(self):
        driver = Mock()
        driver.replay_step.return_value = {"reply": "城内实况"}
        driver.fresh_log.return_value = nullcontext(lambda: "[trial-talk] turn=ab source=FunctionGemma result=query\n")

        def require_trace(_, probe):
            self.assertIsNone(probe())
            raise DriveError("来源断言超时")

        driver.wait = require_trace
        evidence = Mock()
        with self.assertRaises(DriveError):
            replay(driver, evidence, [{"say": "查粮", "trace": {"FunctionGemma": "query", "Qwen": "answer"}}])
        events = [(entry.args[0], entry.kwargs) for entry in evidence.record.call_args_list]
        self.assertEqual([kind for kind, _ in events], ["start", "step_started", "step_stopped"])
        stopped = events[-1][1]
        self.assertEqual(stopped["observation"], {"reply": "城内实况"})
        self.assertEqual(stopped["client_traces"], [{"turn": "ab", "source": "FunctionGemma", "result": "query"}])


if __name__ == "__main__":
    unittest.main()
