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
                if relative.startswith("gui/"):
                    self.assertEqual((72, 72), image.size)
                    self.assertIs(True, meta["blur"])
                else:
                    self.assertIs(False, meta["blur"])
                    self.assertIs(True, meta["clamp"])
                    self.assertFalse(meta.get("mipmap"))

    def test_hud_and_slots(self):
        hud = text(JAVA / "client/ui/HudResources.java")
        names = hud.split("ICON_NAMES = List.of(", 1)[1].split(");", 1)[0]
        icons = re.findall(r'"([a-z-]+)"', names)
        self.assertCountEqual(art.UI.keys(), icons)
        self.assertCountEqual(icons, [p.stem for p in (TEXTURES / "gui/icons").glob("*.png")])
        for path in PAGES.glob("*.html"):
            for src in re.findall(r'src="/worldbox/icons/([^"]+)"', text(path)):
                self.assertIn(src, [name + ".png" for name in icons], path)
        god = text(PAGES / "god.html")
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
    parser.add_argument("--jar", type=Path)
    options = parser.parse_args()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(WorldboxIcons)
    if not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful():
        raise SystemExit(1)
    if options.jar:
        check_jar(options.jar)
