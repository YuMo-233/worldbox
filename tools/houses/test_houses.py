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

    def test_batch_includes_every_width_once(self):
        with tempfile.TemporaryDirectory() as work:
            prepare(Path(work))
            rows = json.loads((Path(work)/"batch.json").read_text(encoding="utf-8"))["exports"]
            self.assertEqual(len(rows), 24)
            self.assertEqual({r["name"] for r in rows},
                             {f"{key}-{role}" for key in DESIGNS for role in DESIGNS[key]}
                             | {"timber-hide3", "timber-hide4", "timber-hide5"})


if __name__ == "__main__":
    unittest.main()
