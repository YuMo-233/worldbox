#!/usr/bin/env python3
"""只检查原创图标、AUI 路径和公告映射。可加 --jar 检查最终构建。"""

import argparse
import json
from pathlib import Path
import re
import unittest
from zipfile import ZipFile

from PIL import Image

import paint_worldbox_icons as art


MAIN = art.ROOT.parents[2]
JAVA = MAIN / "java/com/yumo233/worldbox"
PAGES = MAIN / "resources/worldbox/pages/hud"
TEXTURES = art.ROOT / "textures"
DEFINITION = art.ROOT / "font/diplomacy_icons.json"


def text(path):
    return path.read_text(encoding="utf-8")


class WorldboxIcons(unittest.TestCase):
    def test_pixels_match_originals(self):
        seen = set()
        for relative, expected in art.images():
            with self.subTest(relative=relative), Image.open(TEXTURES / relative) as image:
                self.assertEqual("RGBA", image.mode)
                self.assertEqual(expected.size, image.size)
                self.assertTrue(expected.tobytes() == image.tobytes(), relative)
                self.assertNotIn(image.tobytes(), seen, relative)
                seen.add(image.tobytes())
                if relative == art.FONT:
                    continue
                x, y, end_x, end_y = image.getbbox()
                self.assertGreater(min(x, y, image.width-end_x, image.height-end_y), 0)
                meta = json.loads(text(TEXTURES / (relative + ".mcmeta")))["texture"]
                if relative == "gui/resident_activity/focus.png":
                    self.assertEqual((112 * 8, 120 * 9), image.size)
                    self.assertTrue(meta["blur"] and meta["clamp"])
                    for row in range(9):
                        alpha = image.getchannel("A").crop((0, row * 120, image.width, row * 120 + 120))
                        self.assertEqual(255, alpha.getpixel((18, 60)))
                        self.assertGreater(alpha.getpixel((7 * 112 + 12, 60)), 0)
                        self.assertLess(alpha.getpixel((7 * 112 + 18, 60)), 255)
                elif relative.startswith("gui/"):
                    self.assertEqual((72, 72), image.size)
                    self.assertIs(True, meta["blur"])
                else:
                    self.assertIs(False, meta["blur"])
                    self.assertIs(True, meta["clamp"])
                    self.assertFalse(meta.get("mipmap"))

    def test_activity_uses_hud_art(self):
        source = text(JAVA / "client/ui/ResidentActivityPresentation.java")
        icons = source.split("enum Icon {", 1)[1].split(";", 1)[0]
        self.assertEqual(list(art.ACTIVITY), [s.lower() for s in re.findall(r"([A-Z]+)\(\d+\)", icons)])
        directory = TEXTURES / "gui/resident_activity"
        self.assertEqual({"focus.png"}, {p.name for p in directory.glob("*.png")})
        with Image.open(directory / "focus.png") as atlas:
            for index, (name, rows) in enumerate(art.ACTIVITY.items()):
                with self.subTest(activity=name):
                    icon = art.enamel(rows).resize((64, 64), Image.Resampling.LANCZOS)
                    # 清晰帧的每个实心像素都来自与原 HUD 一致的绘制流程。
                    solid = icon.getchannel("A").point(lambda a: 255 if a == 255 else 0)
                    self.assertIsNotNone(solid.getbbox())
                    y = index * 120 + 24
                    actual = atlas.crop((24, y, 88, y + 64))
                    actual.paste(icon, mask=solid)
                    self.assertTrue(actual.tobytes() == atlas.crop((24, y, 88, y + 64)).tobytes())

    def test_hud_and_slots(self):
        hud = text(JAVA / "client/ui/HudResources.java")
        names = hud.split("ICON_NAMES = List.of(", 1)[1].split(");", 1)[0]
        icons = re.findall(r'"([a-z-]+)"', names)
        controls = {"grip", "caret-down", "caret-up"}
        self.assertCountEqual([*art.UI, *controls], icons)
        for name in controls:
            with Image.open(TEXTURES / f"gui/icons/{name}.png") as image:
                self.assertIsNotNone(image.getbbox())
        self.assertCountEqual(icons, [p.stem for p in (TEXTURES / "gui/icons").glob("*.png")])
        for path in PAGES.glob("*.html"):
            for src in re.findall(r'src="/worldbox/icons/([^"]+)"', text(path)):
                self.assertIn(src, [name + ".png" for name in icons], path)
        god = text(PAGES / "god.html")
        tools = ["food", "gather", "field", "mine", "wood", "expand", "research", "declare", "attack", "ore"]
        self.assertEqual(tools, re.findall(r'id="player\.([a-z]+)"', god))
        source = text(JAVA / "client/ui/PlayerTools.java")
        self.assertEqual(tools, re.findall(r'^        [A-Z_]+\("([a-z]+)",', source, re.M))
        self.assertCountEqual({"player-" + ("war" if k == "declare" else k) for k in tools}
                              | {"player-work", "player-hunt"}, [n for n in icons if n.startswith("player-")])
        for key in tools:
            entry = god.split(f'id="player.{key}"', 1)[1].split("</div>", 1)[0]
            icon = "war" if key == "declare" else key
            self.assertIn(f'src="/worldbox/icons/player-{icon}.png"', entry)
        kinds = text(JAVA / "god/GodActionKind.java")
        actions = re.findall(r'^\s*([A-Z_]+)\("[^"]+", Group\.', kinds, re.M)
        wanted = {"god-" + action.lower().replace("_", "-") for action in actions}
        self.assertEqual(wanted, {name for name in icons if name.startswith("god-")})
        for name in wanted:
            cell = name.replace("god-", "god-cell-", 1)
            block = god.split(f'id="{cell}"', 1)[1].split("</div>", 1)[0]
            self.assertIn(f'id="{cell}-ico"', block)
            self.assertIn(f'src="/worldbox/icons/{name}.png"', block)
        overlay = text(JAVA / "client/ui/NameplateOverlay.java")
        self.assertEqual({"crown", "army", "city"}, set(re.findall(r'icon\("([a-z]+)"\)', overlay)))

    def test_announcement_tiles(self):
        provider, = json.loads(text(DEFINITION))["providers"]
        self.assertEqual("bitmap", provider["type"])
        self.assertEqual("worldbox:" + art.FONT, provider["file"])
        self.assertEqual((7, 8), (provider["ascent"], provider["height"]))
        self.assertEqual([5, 5], list(map(len, provider["chars"])))
        codes = list(map(ord, "".join(provider["chars"])))
        self.assertEqual(list(art.NOTICES), codes)
        source = text(JAVA / "sim/internal/DiplomacyOffice.java")
        prefixes = re.findall(r'announce\("([^ ]+) ', source)
        self.assertEqual(set(map(chr, codes)), set(prefixes))
        self.assertEqual(source.count('announce("'), len(prefixes))
        with Image.open(TEXTURES / art.FONT) as image:
            self.assertEqual((40, 16), image.size)
            seen = set()
            for i in range(len(codes)):
                x, y = i % 5 * 8, i // 5 * 8
                cell = image.crop((x, y, x+8, y+8))
                self.assertIsNotNone(cell.getbbox())
                seen.add(cell.tobytes())
            self.assertEqual(len(codes), len(seen))


def preview():
    """按原始图和小尺寸对照工具、居民行动和整枚气泡的柔焦效果。"""
    from PIL import ImageDraw
    from math import ceil

    reference = ("food", "army", "city", "troops", "tech", "god-order-attack",
                 "god-order-expand", "god-disaster-fire", "god-view-god-on")
    tools = [key for key in art.UI if key.startswith("player-")]
    columns = 9
    groups = [("HUD", reference), ("Tools", tools), ("Actions", list(art.ACTIVITY))]
    height = sum(ceil(len(keys) / columns) for _, keys in groups) * 148
    sheet = Image.new("RGB", (columns * 102 + 90, height + 100), "#F7F1E3")
    draw = ImageDraw.Draw(sheet)
    y = 0
    for group, names in groups:
        draw.text((10, y + 44), group, fill="#2B2419")
        for index, key in enumerate(names):
            if index and index % columns == 0:
                y += 148
            x = 132 + index % columns * 102
            if group == "Actions":
                image = art.enamel(art.ACTIVITY[key])
            else:
                with Image.open(TEXTURES / f"gui/icons/{key}.png") as png:
                    image = png.convert("RGBA")
            sheet.paste(image, (x - 36, y + 10), image)
            for offset, size in ((-22, 16), (12, 32)):
                small = image.resize((size, size), Image.Resampling.LANCZOS)
                sheet.paste(small, (x + offset - size // 2, y + 104 - size // 2), small)
            draw.text((x, y + 132), key.removeprefix("player-"), fill="#2B2419", anchor="mm")
        y += 148
    with Image.open(TEXTURES / "gui/resident_activity/focus.png") as atlas:
        i = list(art.ACTIVITY).index("meal")
        strip = atlas.crop((0, i * 120, atlas.width, (i + 1) * 120)).resize((672, 90), Image.Resampling.LANCZOS)
        sheet.paste(strip, (88, y), strip)
    draw.text((10, y + 44), "Focus", fill="#2B2419")
    output = MAIN.parents[1] / "docs/debug_shots/worldbox-icon-review.png"
    output.parent.mkdir(exist_ok=True, parents=True)
    sheet.save(output)
    print(output)

def check_jar(path):
    paths = [DEFINITION]
    for relative, _ in art.images():
        paths.append(TEXTURES / relative)
        if relative != art.FONT:
            paths.append(TEXTURES / (relative + ".mcmeta"))
    with ZipFile(path) as archive:
        names = archive.namelist()
        for source in paths:
            name = source.relative_to(MAIN / "resources").as_posix()
            if names.count(name) != 1 or archive.read(name) != source.read_bytes():
                raise ValueError(f"缺失、重复或内容不符 {name}")
        host = archive.read("com/yumo233/worldbox/sim/SimHost.class")
        if b"diplomacy_icons" not in host:
            raise ValueError("SimHost 缺少公告字体接线")
    print(f"已匹配 {len(paths)} 份资源和公告字体标识")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--preview", action="store_true", help="生成 HUD、工具和居民气泡的原图与缩小对照")
    parser.add_argument("--jar", type=Path)
    options = parser.parse_args()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(WorldboxIcons)
    if not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful():
        raise SystemExit(1)
    if options.jar:
        check_jar(options.jar)
    if options.preview:
        preview()
