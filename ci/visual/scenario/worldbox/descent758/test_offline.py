"""只验证判据和调度，不启动游戏，不产生可供正式门禁读取的文件。"""
import base64
import math
import struct
import unittest

import check
from drive import leg
from route import LEGS, MODES, aligned, pan


def encoded(block):
    return base64.b64encode(block * 576).decode()


def patch(water=False):
    a, b = encoded(bytes([70, 80, 100, 255])), encoded(bytes([80, 90, 50, 255]))
    depth = encoded(struct.pack("<f", .9))
    return dict(ready=True, hidden=0, pre=a, far=a, final=b if water else a, back=b,
                preZ=depth, farZ=depth, finalZ=encoded(struct.pack("<f", .8)) if water else depth,
                pixel=[12, 12], size=[24, 24], surfaceDepth=.8 if water else .9,
                zBand=[.79, .81] if water else [.89, .91],
                viewProjection=[1] * 16, phase="NEAR", clean=True, clear=True, transition=False,
                day=6000, world="worldbox:sandbox", playerY=130, camera=[1, 130, 1])


def sample(step=1):
    key = "time.dry.first"
    rows = []
    for i in range(4):
        t = (i + 1) * 100
        y = 206 if i <= 1 else 206 - 140 * .08 * step
        row = dict(frame=i, prior=t, swap=t+100, swapBegin=t+90, eye=t+10, stage=t+20,
                   composed=t+30, levelEnd=t+50, input=[], seed=17, revision="unit", hidden=4,
                   camera=[1.5, y, 2.5], playerY=y, setupY=y, clean=True, day=6000, clear=True,
                   world="worldbox:sandbox", sites={"dry": [1, 2]}, lod=1, boardSize=1024,
                   size=[24, 24], sea=66, samples=[{"ns": t+60, "stack": ["render"]}],
                   tag=key + [".start", ".run", ".run", ".end"][i])
        row["range"] = [80, 120, 300]
        rows.append(row)
    rows[1]["input"] = [dict(received=258, begin=260, end=265, delta=step, direction=-step,
                             to=rows[2]["playerY"])]
    rows[1]["input"][0]["from"] = 206
    return rows


class Route(unittest.TestCase):
    def test_pan(self):
        for yaw in (-150, -10, 0, 90, 140):
            row = dict(camera=[512.5, 211, 512.5], yaw=yaw, pitch=75, half=115, height=480)
            dx, dy = pan(row, [57, 544])
            a = math.radians(yaw)
            u, v = dx * 230 / 480, dy * 230 / 480 / math.sin(math.radians(75))
            row["camera"][0] += u * math.cos(a) - v * math.sin(a)
            row["camera"][2] += u * math.sin(a) + v * math.cos(a)
            self.assertTrue(aligned(row, [57, 544]))

    def test_route(self):
        # 仅为调度测试的内存桩。无文件、版本、像素和栈，不能走实测入口。
        class Unit:
            y, count, delta = 211.62, 0, 0
            phase = "OVERVIEW"

            def wheel(self, delta):
                self.delta = delta

            def mark(self, key):
                self.key = key
                return self.wait(lambda r: True)

            def wait(self, predicate, seconds=0):
                self.count += 1
                ev = []
                if self.delta:
                    self.y -= (self.y - 66) * .08 * self.delta
                    if self.y < 146:
                        self.phase = "NEAR"
                    if self.y > 186:
                        self.phase = "OVERVIEW"
                    ev = [{"delta": self.delta, "end": self.count, "to": self.y}]
                    self.delta = 0
                row = dict(eye=self.count+1, input=ev, playerY=self.y, camera=[0, self.y, 0],
                           sea=66, phase=self.phase, world="worldbox:sandbox", day=6000, range=[80, 120, 300],
                           clear=True, clean=True, transition=False)
                if not predicate(row):
                    raise TimeoutError(self.key)
                return row

        arrivals = []
        for mode in MODES:
            unit = Unit()
            for name, steps in LEGS:
                leg(unit, unit, mode + "." + name, steps, arrivals)
                self.assertEqual(unit.phase, "NEAR" if steps[-1] == 1 else "OVERVIEW")
        self.assertEqual(len(arrivals), 192)
        sites = {k: [x, 1] for k, x in zip(check.SITES, [500, 100, 800])}
        manifest = dict(complete=True, seed=17, revision="unit", backend="XTest", arrivals=arrivals,
                        modes=list(MODES), created=list(MODES), sites=dict.fromkeys(MODES, sites))
        check.validate_run(manifest, MODES, "unit", 17)
        for k, v in [("complete", False), ("seed", 0), ("created", ["time"]), ("arrivals", arrivals[:-1])]:
            with self.subTest(k=k), self.assertRaises(ValueError):
                check.validate_run({**manifest, k: v}, MODES, "unit", 17)

    def test_frame_chain(self):
        def verify(rows):
            check.check_chain(rows, "unit", 17, {"dry": [1, 2]}, "time.dry.first")
            return check.correlate(rows, [1])[0]

        self.assertEqual(verify(sample())["presentFrame"], 2)
        for i, k, v in [(1, "input", []), (1, "frame", 5), (1, "revision", "old"), (1, "back", ""),
                        (1, "stage", 0), (1, "clean", False), (2, "camera", [9, 9, 9])]:
            with self.subTest(k=k), self.assertRaises(ValueError):
                rows = sample()
                rows[i][k] = v
                verify(rows)
        with self.assertRaises(ValueError):
            verify(sample(-1))
        rows = sample()
        for row in rows[2:]:
            row["camera"][1] = row["setupY"] = 206
        with self.assertRaises(ValueError):
            verify(rows)
        self.assertTrue(check.stack_at(rows[1]))
        with self.assertRaises(ValueError):
            check.stack_at(dict(rows[1], samples=[]))

    def test_paired_handoff(self):
        for mode in MODES:
            key = mode + ".dry.first"
            rows = sample()
            for i, r in enumerate(rows):
                near = i >= 2
                r.update(phase="NEAR" if near else "OVERVIEW", hidden=0 if near else 5,
                         transition=i == 1, projection=["ORTHO", "BLEND", "PERSPECTIVE", "PERSPECTIVE"][i],
                         weight=[1, .5, 0, 0][i], ready=True, tag=r["tag"].replace("time.", mode + "."))
                if mode == "film":
                    r["source"] = "ground" if near else "far"
            check.check_chain(rows, "unit", 17, rows[0]["sites"], key)
            result = check.summarize(rows, [1], key)
            self.assertEqual(result["pixelHandoff"], 2 if mode == "film" else None)
            self.assertEqual(result["moves"][0]["moved"], 310)
            for i, k, value in [(1, "transition", False), (1, "weight", 0),
                                (3, "ready", False), (2, "hidden", 5)]:
                with self.subTest(k=k), self.assertRaises(ValueError):
                    other = [row.copy() for row in rows]
                    other[i][k] = value
                    check.summarize(other, [1], key)
            if mode == "film":
                rows[-1]["source"] = "far"
                with self.assertRaises(ValueError):
                    check.summarize(rows, [1], key)

    def test_peak(self):
        rows = sample()
        key = "time.dry.first"
        for row in rows:
            row.update(loaded=False, frameNs=1)
        rows[0]["frameNs"] = 300  # 输入前的端点开销
        rows[2]["frameNs"] = 60
        peak = check.evidence(rows, None, key, None, [])
        self.assertEqual(peak["adjacent"], [1, 2, 3])
        self.assertEqual(peak["afterInput"], 1)
        rows[2]["samples"][0]["ns"] = 401
        with self.assertRaises(ValueError):
            check.evidence(rows, None, key, None, [])

    def test_material(self):
        r = dict(loaded=True, compiled=True, block="minecraft:grass_block", fluid=False, solid=True,
                 top=70, sea=66, relief=3)
        self.assertTrue(check.material(r, "slope"))
        self.assertFalse(check.material(r, "dry"))
        self.assertFalse(check.material(dict(r, compiled=False), "slope"))
        self.assertFalse(check.material(dict(r, block="minecraft:stone"), "slope"))
        self.assertTrue(check.material(dict(r, relief=0), "dry"))
        self.assertFalse(check.material(r, "water"))
        self.assertTrue(check.material(dict(r, block="minecraft:water", fluid=True, top=65), "water"))

    def test_depth(self):
        ground = patch()
        self.assertEqual(check.classify(ground, "dry"), "ground")
        water = patch(True)
        self.assertEqual(check.classify(water, "water"), "water")
        off = dict(water, finalZ=encoded(struct.pack("<f", .78)))
        off["source"] = check.classify(off, "water")
        self.assertIn("778", check.diagnose(off, "water"))
        empty = encoded(struct.pack("<f", 1))
        for kind, changed, ref in [("dry", dict(far=ground["back"]), "778"),
                                   ("water", dict(finalZ=ground["farZ"]), "778"),
                                   ("dry", dict(preZ=empty, farZ=empty, finalZ=empty), "784")]:
            r = dict(patch(kind == "water"), **changed)
            r["source"] = check.classify(r, kind)
            self.assertIn(ref, check.diagnose(r, kind))
        with self.assertRaises(ValueError):
            check.classify(dict(ground, back=encoded(bytes(4))), "dry")
        with self.assertRaises(ValueError):
            check.classify(dict(ground, preZ=""), "dry")


if __name__ == "__main__":
    unittest.main()
