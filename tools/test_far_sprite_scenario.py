import contextlib
import csv
import io
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

from PIL import Image

import far_sprite_scenario as scene


COMMIT = "a" * 40
OTHER_COMMIT = "b" * 40


def rows():
    # 先有房，再到静止、近景、返回远景，最后按原缓存键重建。
    states = [(100, 0, 1000), (200, 0, 1000), (300, 1, 1000), (1000, 2, 1000),
              (4100, 2, 1000), (4200, 3, 1000), (4300, 3, 0), (4400, 3, 1000), (4500, 4, 1000)]
    data = []
    for frame, (elapsed_ms, phase, progress) in enumerate(states, start=1):
        row = dict.fromkeys(scene.COLUMNS, 0)
        row.update(frame=frame, elapsed_ns=elapsed_ms * 1_000_000, phase=phase, path=1, passes=1,
                   ready=int(frame > 1), g58_ns=500_000, pass_ns=600_000, view_progress=progress,
                   trees=388 if frame >= 3 else 0, houses=11 if frame > 1 else 0)
        data.append(row)
    data[-1].update(tree_rebuilds=1, house_rebuilds=1)
    return data


def csv_sample(data, commit=COMMIT, dropped=0):
    source = io.StringIO()
    writer = csv.writer(source)
    writer.writerow(["commit", commit])
    writer.writerow(["dropped", dropped])
    values = csv.DictWriter(source, sorted(scene.COLUMNS))
    values.writeheader()
    values.writerows(data)
    source.seek(0)
    return source


def pose(name, commit=COMMIT):
    wide = name != "near"
    identity = json.dumps([1 if index % 5 == 0 else 0 for index in range(16)])
    return {"commit": commit, "path": "classic", "time": 6000, "ortho_density": 1 if wide else 0,
            "camera": f"512.5,{211.62 if wide else 119.62},512.5", "yaw": 180, "pitch": 89,
            "projection": identity, "view": identity, "framebuffer": "4x4",
            "tree": "[514.5,72.03,512.5,5,72]", "house": "[520.5,73.03,512.5,22,73]",
            "city": "[512.5,72.03,512.5,1,72]", "city_dot": "null"}


class FakeGame:
    def __init__(self):
        self.actions = []
        self.stopped = False
        with io.BytesIO() as data:
            image = Image.new("RGB", (4, 4), (30, 60, 90))
            image.putpixel((1, 1), (200, 100, 30))
            image.save(data, format="PNG")
            self.png = data.getvalue()

    def create(self, seed):
        self.actions.append(("create", seed))

    def server(self, command):
        self.actions.append(("server", command))

    def local(self, command):
        self.actions.append(("local", command))
        if command == "/worldbox_sprite_profile stop":
            self.stopped = True

    def shot(self):
        if not self.stopped:
            raise AssertionError("采样中调用截图")
        self.actions.append(("shot", None))
        return self.png


class FarSpriteScenarioTest(unittest.TestCase):
    def test_java_and_python_agree_on_csv_columns(self):
        source = (Path(__file__).resolve().parents[1] / "src/main/java/com/yumo233/worldbox/client/render"
                  / "FarSpriteProfile.java").read_text(encoding="utf-8")
        metrics = re.search(r"enum Metric {([^}]+)}", source).group(1)
        self.assertEqual(scene.COLUMNS, {name.lower() for name in re.findall(r"[A-Z][A-Z_0-9]+", metrics)})

    def test_limit_is_inclusive_and_max_uses_first_and_rebuild_frames(self):
        data = rows()
        data[1].update(g58_ns=scene.LIMIT_NS, pass_ns=scene.LIMIT_NS)
        summary = scene.summarize(csv_sample(data), COMMIT, "classic")
        self.assertTrue(summary["g58_pass"])
        self.assertTrue(summary["first_house_matches_789_counts"])
        self.assertEqual(summary["slowest"]["frame"], 2)
        for index, nanos in ((1, 16_115_000), (1, 26_579_000), (-1, 33_000_000), (-1, 10_000_000),
                             (4, scene.LIMIT_NS + 1)):
            with self.subTest(frame=index, nanos=nanos):
                samples = rows()
                samples[index].update(g58_ns=nanos, pass_ns=nanos)
                result = scene.summarize(csv_sample(samples), COMMIT, "classic")
                self.assertFalse(result["g58_pass"])
                self.assertEqual(result["slowest"]["g58_ns"], nanos)

    def test_incomplete_or_incomparable_evidence_fails_closed(self):
        bad = (("dropped", 1, "丢帧"), ("commit", OTHER_COMMIT, "提交"))
        for key, value, message in bad:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, message):
                scene.summarize(csv_sample(rows(), **{key: value}), COMMIT, "classic")
        for index, values, message in (
                (3, {"frame": 30}, "断层"), (3, {"ready": 0}, "缺帧"),
                (4, {"elapsed_ns": 3900_000_000}, "不足三秒"),
                (4, {"tree_rebuilds": 1}, "静止三秒期间发生重建"),
                (7, {"view_progress": 0}, "返回俯瞰"),
                (8, {"house_rebuilds": 0}, "一起重建"), (1, {"houses": 0}, "房屋首帧"),
                (1, {"path": 2}, "绘制路径"), (1, {"details": 1}, "分段计时模式")):
            with self.subTest(index=index, values=values), self.assertRaisesRegex(ValueError, message):
                data = rows()
                data[index].update(**values)
                scene.summarize(csv_sample(data), COMMIT, "classic")

    def test_opt_in_spans_and_iris_paths(self):
        data = rows()
        for row in data:
            row.update(path=2, details=1, anchor_clock=1)
        data[1].update(emit_ns=200, iris_buffer_ns=100, texture_ns=120, texture_miss_ns=40, texture_misses=1)
        summary = scene.summarize(csv_sample(data), COMMIT, "iris", "anchors")
        self.assertEqual(summary["phases"]["cold"]["max"]["iris_buffer_ns"], 100)
        self.assertEqual(summary["first_texture_miss"]["frame"], 2)
        data[1].update(iris_buffer_ns=201)
        with self.assertRaisesRegex(ValueError, "超出外层计时"):
            scene.summarize(csv_sample(data), COMMIT, "iris", "anchors")

    def test_synthetic_driver_freezes_world_and_shoots_after_sampling(self):
        game = FakeGame()
        scene.collect(game, scene.SEED, 24, pause=lambda seconds: None)
        self.assertEqual(game.actions[0], ("create", scene.SEED))
        self.assertEqual([cmd.split()[-1] for kind, cmd in game.actions
                          if kind == "local" and cmd.startswith("/worldbox_sprite_profile")],
                         ["setup", "hold", "switch", "rebuild", "stop"])
        self.assertTrue(any("time set 6000" in cmd for kind, cmd in game.actions if kind == "server"))
        self.assertFalse(any(kind == "shot" for kind, _ in game.actions))
        with tempfile.TemporaryDirectory() as work:
            directory = Path(work)
            with patch.object(scene, "load_when_ready", side_effect=lambda file: pose(file.stem.split("-")[0])):
                manifest = scene.capture(game, directory, directory, COMMIT, "classic", pause=lambda seconds: None)
            self.assertEqual(set(manifest), {"wide", "near", "return"})
            self.assertEqual(sum(kind == "shot" for kind, _ in game.actions), 3)
            with Image.open(directory / "wide-4x.png") as crop:
                self.assertEqual(crop.size, (16, 16))
                self.assertEqual(crop.getpixel((4, 4)), (200, 100, 30))
                self.assertEqual(crop.getpixel((7, 7)), (200, 100, 30))
                self.assertEqual(crop.getpixel((8, 8)), (30, 60, 90))

    def test_changed_anchor_or_time_fails_a_pose(self):
        for key, value, message in (("time", 6001, "冻结时间"), ("camera", "512.5,220,512.5", "固定位置"),
                                    ("tree", "[514.5,72.03,512.5,5,75]", "采样顶面"),
                                    ("projection", "[0]", "矩阵不完整")):
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, message):
                modified = pose("wide")
                modified[key] = value
                scene.check_pose(modified, COMMIT, "classic", "wide")

    def test_compare_rejects_mismatched_cold_geometry(self):
        with tempfile.TemporaryDirectory() as work:
            baseline = Path(work) / "baseline"
            candidate = Path(work) / "candidate"
            for commit, directory in ((COMMIT, baseline), (OTHER_COMMIT, candidate)):
                directory.mkdir()
                data = rows()
                if commit == OTHER_COMMIT:
                    data[1]["houses"] = 12
                (directory / "frames.csv").write_text(csv_sample(data, commit=commit).getvalue(),
                                                        encoding="utf-8", newline="")
                report = scene.summarize(csv_sample(data, commit=commit), commit, "classic")
                scene.write_json(directory / "summary.json", dict(report, seed=scene.SEED, settle_seconds=24))
            with contextlib.redirect_stdout(io.StringIO()), self.assertRaisesRegex(ValueError, "负载不同"):
                scene.compare(type("Args", (), {"dirs": (baseline, candidate), "timings_only": True})())


if __name__ == "__main__":
    unittest.main()
