"""离线验证试玩驱动。测试中的 mcadb 请求全部由假对象接收。"""

from pathlib import Path
import unittest
from unittest.mock import Mock

from counsel_playcheck import Document, DriveError, Driver, PHASE, decode_log, parse_cities


CAPITAL = "#1 青石镇 国2 @-11,30 人口45 等级2 粮100 幸福65 科技2 兵4 墙1 策默认"


class StatusTests(unittest.TestCase):
    def test_status_reads_simulated_population_from_current_city_batch(self):
        driver = Driver(1, Path("."), None, 1, "auto")
        driver.debug_state = Mock(return_value={"world": {"name": "_debug_trial"}, "player": {}})
        answers = {
            "worldbox game status": "[Render thread/INFO] [worldbox] game status：阶段：RUNNING（进行中）",
            "worldbox sim residents": "[worldbox] sim residents: 第3天 · 居民45人 · 城1座",
            "worldbox sim city list": "[worldbox] sim city list · 第3天 · 共1座\n"
                                       f"[worldbox] sim city: {CAPITAL}\n",
        }
        driver.probe_log = Mock(side_effect=lambda command, parse: parse(answers[command]))

        result = driver.status()

        self.assertEqual(result["phase"], "RUNNING")
        self.assertEqual(result["city_count"], 1)
        self.assertEqual(result["cities"][0]["population"], 45)
        self.assertEqual(result["cities"][0]["x"], -11)

    def test_partial_new_city_batch_does_not_reuse_old_rows(self):
        log = ("[worldbox] sim city list · 第2天 · 共1座\n"
               f"[worldbox] sim city: {CAPITAL}\n"
               "[worldbox] sim city list · 第3天 · 共1座\n")
        self.assertIsNone(parse_cities(log))

    def test_phase_and_city_output_support_both_log_encodings(self):
        status = "阶段：IDLE（没有进行中的局）"
        for encoding in ("utf-8", "gbk"):
            with self.subTest(encoding=encoding):
                self.assertEqual(PHASE.search(decode_log(status.encode(encoding), "auto"))[1], "IDLE")


class WorldTests(unittest.TestCase):
    def setUp(self):
        self.driver = Driver(1, Path(__file__).resolve().parent, None, 1, "auto")
        self.driver.request = Mock(side_effect=AssertionError("意外 mcadb 请求"))

    def test_create_never_leaves_current_world(self):
        self.driver.read_state = Mock(return_value={"world": {"name": "主存档"}, "screen": {"name": None}})
        with self.assertRaisesRegex(DriveError, "标题界面"):
            self.driver.create("_debug_trial")
        self.driver.request.assert_not_called()

    def test_other_steps_reject_non_debug_world(self):
        self.driver.read_state = Mock(return_value={"world": {"name": "主存档"}, "player": {"name": "test"}})
        with self.assertRaisesRegex(DriveError, "_debug_"):
            self.driver.start()
        self.driver.request.assert_not_called()

    def test_title_controls_take_precedence_over_create_endpoint(self):
        title = {"world": None, "screen": {"name": "net.minecraft.client.gui.screens.TitleScreen"}}
        created = {"world": {"name": "_debug_trial"}, "player": {"name": "test"}, "screen": {"inputReady": True}}
        self.driver.read_state = Mock(side_effect=[title, created])
        self.driver.button = Mock(side_effect=[{"text": "单人游戏"}, {"text": "创建新的世界"}])
        self.driver.create_screen = Mock(return_value="SelectWorldScreen")
        self.driver.tap = Mock()
        self.driver.configure_create = Mock()

        self.assertEqual(self.driver.create("_debug_trial"), created)
        self.assertEqual(self.driver.tap.call_count, 2)
        self.driver.configure_create.assert_called_once_with("_debug_trial")
        self.driver.request.assert_not_called()

    def test_landing_uses_lobby_controls_and_requires_a_running_city(self):
        lobby = {"screen": {"name": "TrialHallScreen"}}
        landed = {"screen": {"name": None, "inputReady": True}, "player": {"dimension": "worldbox:sandbox"}}
        self.driver.debug_state = Mock(side_effect=[lobby, landed])
        self.driver.button = Mock(side_effect=[
            {"text": "参战"}, {"text": "国家资料"}, None, None, None,
            {"text": "下一处"}, {"text": "确认首都"}, {"text": "本国首都已确认"}, None, {"text": "准备"},
        ])
        self.driver.tap = Mock()
        self.driver.status = Mock(return_value={"phase": "RUNNING", "cities": [{"population": 45}]})

        self.assertEqual(self.driver.land()["cities"][0]["population"], 45)
        self.assertEqual([args[0]["text"] for args, _ in self.driver.tap.call_args_list],
                         ["参战", "下一处", "确认首都", "准备"])
        self.driver.request.assert_not_called()


class CounselTests(unittest.TestCase):
    def test_snapshot_does_not_take_previous_answer_for_the_pending_question(self):
        ws = Mock()
        nodes = {"#ya-status": 1}
        classes = {10: "ya-row ya-self", 11: "ya-row ya-other", 12: "ya-row ya-self"}
        texts = {1: "AI 正在想…", 10: "上轮", 11: "上轮结果", 12: "这轮"}

        def call(method, params):
            if method == "DOM.query":
                return {"nodeId": nodes.get(params["selector"])}
            if method == "DOM.queryAll":
                return {"nodeIds": list(classes)}
            if method == "DOM.getAttributes":
                return {"attributes": {"class": classes[params["nodeId"]]}}
            if method == "DOM.getText":
                return {"text": texts[params["nodeId"]]}
            raise AssertionError(method)

        ws.call.side_effect = call
        doc = Document(ws, "test-session")
        self.assertEqual(doc.turn()["prompt"], "这轮")
        self.assertEqual(doc.turn()["reply"], "")
        self.assertTrue(doc.turn()["busy"])

        classes[13] = "ya-row ya-other"
        texts.update({1: "输入问题", 13: "这轮结果"})
        self.assertEqual(doc.turn()["reply"], "这轮结果")
        self.assertFalse(doc.turn()["busy"])


if __name__ == "__main__":
    unittest.main()
