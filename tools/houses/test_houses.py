"""仅校验住宅资源，不启动 MC。直接运行或用 unittest discover。"""

import copy
import json
from pathlib import Path
import tempfile
import unittest

from bake import decode, prepare
from recipes import DESIGNS, HIDE, STYLES, blueprint

ROOT = Path(__file__).resolve().parents[2]
RESOURCES = ROOT / "src/main/resources/data/worldbox/house-templates"
BASE = {"oak_planks", "oak_log", "oak_stairs", "oak_door"}
ALLOWED = {
    "timber": BASE | {"stripped_oak_log", "red_wool", "bone_block"},
    "default": BASE | {"stripped_oak_log", "glass_pane", "cobblestone", "white_wool"},
    "brick": BASE | {"stone_bricks", "stone_brick_stairs", "cobblestone", "chiseled_stone_bricks", "glass", "smooth_stone"},
    "azalea": BASE | {"stone_bricks", "stone_brick_stairs", "quartz_block", "quartz_pillar", "glass", "smooth_stone"},
}


def properties(name):
    if name.endswith("_stairs"):
        return {"facing", "shape", "half", "waterlogged"}
    if name.endswith("_log") or name in ("hay_block", "quartz_pillar", "bone_block"):
        return {"axis"}
    if name == "glass_pane":
        return {"waterlogged", "east", "west", "south", "north"}
    if name == "oak_door":
        return {"facing", "half", "open", "powered", "hinge"}
    return set()


class TestHouseParts(unittest.TestCase):
    def test_all_recipes_and_baked_states_match(self):
        self.assertEqual(set(STYLES), {"timber", "default", "brick", "azalea"})
        for key in STYLES:
            with self.subTest(template=key):
                doc = json.loads((RESOURCES / f"{key}.json").read_text(encoding="utf-8"))
                self.assertEqual(doc["formatVersion"], 1)
                self.assertEqual(tuple(doc[k] for k in ("name", "width", "roofStyle", "roof", "eaves",
                                                       "gable", "floor", "ceiling")), STYLES[key])
                self.assertEqual(set(doc["parts"]), {"pillar", "wall", "door", "facade"})
                self.assertEqual(set(doc["facadeVariants"]), {"4", "5"} if key == "default" else {"3"})
                parts = dict(doc["parts"])
                parts.update({"facade" + w: a for w, a in doc["facadeVariants"].items()})
                self.assertEqual(set(parts), set(DESIGNS[key]))
                for role, cells in parts.items():
                    expected = blueprint(key)["library"][role]["ops"][0]["items"]
                    loc = {tuple(c[:3]): c[3:] for c in cells}
                    self.assertEqual(len(loc), len(cells))
                    self.assertEqual(len(loc), len(expected))
                    for item in expected:
                        name, _, spec = item["block"].partition("[")
                        actual, state = loc[tuple(item["pos"])]
                        self.assertEqual(actual, name)
                        self.assertIn(name, ALLOWED[key])
                        self.assertEqual(set(state), properties(name))
                        for token in spec.rstrip("]").split(",") if spec else []:
                            prop, value = token.split("=")
                            self.assertEqual(state[prop], value)
                        self.assertEqual(state.get("waterlogged", "false"), "false")
                    width = len(DESIGNS[key][role][0])
                    self.assertEqual({(x,y) for x,y,z in loc if z == 0},
                                     {(x,y) for x in range(width) for y in range(doc["height"])})
                    for x, y, z in loc:
                        if z < 0:
                            self.assertIn((x, y, z + 1), loc)
                            self.assertTrue(role != "door" or y >= 2)
                    if role.startswith("facade"):
                        for y in range(doc["height"]):
                            self.assertEqual(loc[0, y, 0], loc[width - 1, y, 0])

    def test_door_halves_and_anchors(self):
        for key in STYLES:
            doc = json.loads((RESOURCES / f"{key}.json").read_text(encoding="utf-8"))
            cells = doc["parts"]["door"]
            sample = dict(schema="mcadb-build-blocks-v1", minecraft="1.21.1", part="door",
                          orientation=dict(facing="north", turn=0, mirror="none"),
                          count=len(cells), partOrigins={"door": [11, 5, -2]},
                          blocks=[dict(pos=[x+11,y+5,z-2], id="minecraft:"+name, properties=props)
                                  for x,y,z,name,props in cells])
            self.assertEqual(decode(sample, "door", 1, doc["height"]), cells)
            broken = copy.deepcopy(sample)
            broken["blocks"][0]["properties"]["half"] = "upper"
            with self.assertRaises(ValueError):
                decode(broken, "door", 1, doc["height"])
            del sample["partOrigins"]["door"]
            with self.assertRaises(KeyError):
                decode(sample, "door", 1, doc["height"])

    def test_tent_profiles(self):
        data = json.loads((RESOURCES / "timber.json").read_text(encoding="utf-8"))
        self.assertEqual(set(data["hide"]), {"3", "4", "5"})
        for width, sections in HIDE.items():
            actual = data["hide"][str(width)]
            coords = {tuple(c[:3]): c[3:] for c in actual}
            expected = blueprint("timber")["library"][f"hide{width}"]["ops"][0]["items"]
            self.assertEqual(len(expected), len(coords))
            self.assertEqual(len(actual), len(coords))
            self.assertEqual(len(sections), 3)
            for piece in expected:
                x, y, z = piece["pos"]
                name, state = coords[x, y, z]
                block, _, props = piece["block"].partition("[")
                self.assertEqual(name, block)
                self.assertIn(name, ALLOWED["timber"])
                self.assertEqual(set(state), properties(name))
                for token in props.rstrip("]").split(",") if props else []:
                    key, value = token.split("=")
                    self.assertEqual(state[key], value)
                self.assertFalse(y < 2 and z >= -1 and x in {(width-1)//2, width//2})
            for z in range(-2, 1):
                for x in (0, width - 1):
                    y = 0 if width == 5 else 1
                    if width < 5 and z == -1:
                        self.assertEqual(coords[x, 0, z], ["oak_log", {"axis": "y"}])
                        self.assertEqual(coords[x, y, z], ["bone_block", {"axis": "z"}])
                        continue
                    self.assertEqual(coords[x, y, z], ["oak_stairs", {"facing": "east" if not x else "west",
                        "shape": "straight", "half": "bottom", "waterlogged": "false"}])
                self.assertEqual(coords[(width-1)//2, 3 if width == 5 else 2, z][1]["axis"], "z")

    def test_street_facing_parts(self):
        data = json.loads((RESOURCES / "timber.json").read_text(encoding="utf-8"))
        for width in (3, 4):
            front = {(x, y): (name, state) for x, y, z, name, state in data["hide"][str(width)] if z == 0}
            self.assertEqual(front[1, 2], ("bone_block", {"axis": "z"}))
            self.assertEqual(front[0, 0][0], "oak_stairs")
            self.assertEqual(front[0, 0][1]["facing"], "east")
            self.assertIn("red_wool", {name for name, state in front.values()})
            self.assertTrue(all(y >= 2 or x in (0, width - 1) for x, y in front))
        self.assertEqual(front[2, 2][0], "red_wool")
        self.assertEqual(front[3, 0][1]["facing"], "west")
        self.assertEqual(DESIGNS["timber"]["wall"][-2:], ("r", "r"))
        self.assertEqual(DESIGNS["azalea"]["wall"], ("~", "U", "g", "g", "V", "b"))
        self.assertEqual(DESIGNS["azalea"]["door"], ("~", "g", "=", "U", "D", "d"))

    def test_street_windows(self):
        tall = json.loads((RESOURCES / "azalea.json").read_text(encoding="utf-8"))
        actual = {(x, y, z): (m, s) for x, y, z, m, s in tall["street"]}
        self.assertEqual(len(tall["street"]), 18)
        self.assertEqual(set(actual), {(x, y, 0) for x in range(3) for y in range(6)})
        for item in blueprint("azalea")["library"]["street"]["ops"][0]["items"]:
            m, s = actual[tuple(item["pos"])]
            block, _, props = item["block"].partition("[")
            self.assertEqual(m, block)
            self.assertIn(m, ALLOWED["azalea"])
            self.assertEqual(set(s), properties(m))
            for token in props.rstrip("]").split(",") if props else []:
                key, value = token.split("=")
                self.assertEqual(s[key], value)
            if m.endswith("_stairs"):
                self.assertEqual((s["shape"], s["waterlogged"]), ("straight", "false"))
        self.assertEqual({p for p, (m, _) in actual.items() if m == "glass"}, {(0, 2, 0), (1, 3, 0)})
        for x, y in ((0, 2), (1, 3)):
            self.assertEqual(actual[x, y-1, 0][1]["half"], "bottom")
            self.assertEqual(actual[x, y+1, 0][1]["half"], "top")

    def test_hide_lining_and_offset(self):
        data = json.loads((RESOURCES / "timber.json").read_text(encoding="utf-8"))
        for n in (3, 4):
            cells = data["hide"][str(n)]
            self.assertFalse(any(m == "red_wool" and z != 0 for x, y, z, m, s in cells))
            for door in {1, n - 2}:
                # 只覆盖原有的中跨下摆与背面低围，前披的开口、帘边均保持原位。
                overlap = {(0, -1), (n-1, -1)} | {(x, -2) for x in range(1, n-1)}
                self.assertEqual({x for x, y, z, m, s in cells if z == -2 and y == 1 and x in (1, n-2)},
                                 {1, n-2})
                self.assertEqual({(x, z) for x, y, z, m, s in cells if z < 0 and y == 0}, overlap)
                for x, y, z, m, s in cells:
                    if n == 4 and y == 2 and z < 0 and x == 2:
                        self.assertEqual((m, s["facing"], s["half"]), ("oak_stairs", "west", "bottom"))
                    inward = s.get("facing")
                    if n == 4 and door == 2 and x in (1, 2):
                        x = 3 - x
                        if m.endswith("_stairs"):
                            inward = {"east": "west", "west": "east"}[inward]
                    if m.endswith("_stairs"):
                        self.assertNotEqual(x, door)
                        self.assertEqual(inward, "east" if x < door else "west")
                    self.assertFalse(x == door and y < 2 and z in (0, -1))
                    if x == door and y == 2 and z == 0:
                        self.assertEqual(m, "bone_block")

    def test_batch_includes_every_width_once(self):
        with tempfile.TemporaryDirectory() as work:
            prepare(Path(work))
            rows = json.loads((Path(work)/"batch.json").read_text(encoding="utf-8"))["exports"]
            self.assertEqual(len(rows), 25)
            self.assertEqual({r["name"] for r in rows},
                             {f"{key}-{role}" for key in DESIGNS for role in DESIGNS[key]}
                             | {"timber-hide3", "timber-hide4", "timber-hide5", "azalea-street"})


if __name__ == "__main__":
    unittest.main()
