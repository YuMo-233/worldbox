"""原创住宅立面。按从上到下的行编辑，朝北，柱、补墙、门各占一列。"""

# 纯图案与材料分开。独立外挑只出现在有上梁承托的位置。
MATERIAL = {
    "B": "bone_block[axis=z]", "I": "bone_block[axis=y]",
    "O": "oak_log[axis=y]", "=": "oak_log[axis=x]", "-": "stripped_oak_log[axis=x]",
    "|": "oak_log[axis=z]", "r": "red_wool", "l": "stripped_oak_log[axis=z]",
    ">": "oak_stairs[half=bottom,facing=east]", "<": "oak_stairs[half=bottom,facing=west]",
    "i": "stripped_oak_log[axis=y]", "w": "oak_planks", "h": "hay_block[axis=x]",
    "u": "oak_stairs[half=top,facing=south]", "v": "oak_stairs[facing=south]",
    "p": "glass_pane[east=true,west=true]", "g": "glass", "a": "white_wool",
    "c": "cobblestone", "b": "stone_bricks", "s": "smooth_stone", "x": "chiseled_stone_bricks",
    "U": "stone_brick_stairs[half=top,facing=south]", "V": "stone_brick_stairs[facing=south]",
    "Q": "quartz_pillar[axis=y]", "q": "quartz_block", "~": "quartz_pillar[axis=x]",
    "d": "oak_door[half=lower,facing=north,hinge=left]",
    "D": "oak_door[half=upper,facing=north,hinge=left]",
}

# ID → 名字、主开间、屋顶样式、屋面、檐、山墙、地面、天花。
STYLES = {
    "timber": ("脊杆皮帐", 4, "gable", "oak", "oak", "oak_planks", "oak_planks", "oak_planks"),
    "default": ("溪市木楼", 3, "gable", "oak", "oak", "white_wool", "oak_planks", "oak_planks"),
    "brick": ("石券匠宅", 5, "hip", "stone_brick", "stone_brick", "stone_bricks", "smooth_stone", "oak_planks"),
    "azalea": ("霜柱高邸", 5, "gable", "stone_brick", "stone_brick", "quartz_block", "smooth_stone", "oak_planks"),
}

# 外层的点为空位。门上倒阶、窗上下檐与梁头均在门洞净空以上或窗下。
DESIGNS = {
    "timber": {
        # 原库保留门锚、角杆、后围与下摆，折起的帐面另见 HIDE。
        "pillar": ("O", "O", "O", "I"), "wall": ("-", "i", "r", "r"),
        "door": ("|", "r", "D", "d"),
        "facade": ("O==O", "OiiO", "OllO", "IrrI"),
        "facade3": ("O=O", "OiO", "OrO", "IrI"),
    },
    "default": {
        "pillar": ("=", "O", "O", "c"), "wall": ("=", "u", "p", "c"),
        "door": ("=", "u", "D", "d"),
        "facade": ("O=O", "uau", "OpO", "ccc"),
        "facade4": ("O==O", "uaau", "OppO", "cccc"),
        "facade5": ("O===O", "uaiau", "OpipO", "ccccc"),
    },
    "brick": {
        "pillar": ("x", "b", "b", "b", "c"), "wall": ("b", "U", "g", "V", "c"),
        "door": ("x", "U", "=", "D", "d"),
        "facade": ("bxxxb", "bUgUb", "bgggb", "bVVVb", "cbbbc"),
        "facade3": ("bxb", "bUb", "bgb", "bVb", "cbc"),
    },
    "azalea": {
        "pillar": ("U", "q", "Q", "Q", "Q", "b"), "wall": ("~", "U", "g", "g", "V", "b"),
        "door": ("~", "g", "=", "U", "D", "d"),
        "facade": ("q~~~q", "QgQgQ", "QgQgQ", "QgQgQ", "qVqVq", "bbbbb"),
        "facade3": ("q~q", "QgQ", "QgQ", "QgQ", "qVq", "bbb"),
    },
}


# 依次为低窗、高窗、宽宅窗间柱。面向北侧，保持六层等高，门柱仍由原库选定。
STREET = ("u~U", "=Uq", "UgQ", "gVQ", "VQQ", "bbb")

# 北向横断面。三段依次在门前、中跨、背面，沿脊复用中跨。点不出块。
# 前披两脚覆盖低围。中段用骨块表现浅皮，烟色木脚承托，四格前披的红边始终叠在非门列。
HIDE = {
    3: (("...", ".B.", ">.<", ">.r"),
        ("...", ".l.", "B.B", "O.O"),
        ("...", ".|.", ">i<", ".-.")),
    4: (("....", ".Br.", ">..<", ">..<"),
        ("....", ".l<.", "B..B", "O..O"),
        ("....", ".|<.", ">ii<", ".--.")),
    5: (("..|..", ".>r<.", ".O.O.", ">...<"),
        ("..l..", ".>.<.", ".i.i.", ">...<"),
        ("..|..", ".>.<.", ".l.l.", ">...<")),
}


def outline(key, role, rows):
    """外缘倒阶不占墙体，收檐时整列舍弃，绝不靠覆盖门窗补齐。"""
    width, height = len(rows[0]), len(rows)
    if key == "timber":
        return []
    if role == "door":
        return [(0, 2, "u" if key in ("timber", "default") else "U")]
    if role.startswith("facade") and key != "timber":
        end = "u" if key == "default" else "U"
        brackets = [(0, height - 1, end), (width - 1, height - 1, end)]
        if key == "azalea":
            brackets += [(x, 1, "V") for x in range(1, width - 1, 2)]
        return brackets
    return []


def blueprint(key):
    parts, library = [], {}
    designs = DESIGNS[key]
    if key == "azalea":
        designs = dict(designs, street=STREET)
    for n, (role, rows) in enumerate(designs.items()):
        height = len(rows)
        if any(len(row) != len(rows[0]) for row in rows):
            raise ValueError(f"{key}/{role} 行宽不一致")
        cells = [{"pos": [x, height - 1 - y, 0], "block": MATERIAL[symbol]}
                 for y, row in enumerate(rows) for x, symbol in enumerate(row)]
        cells.extend({"pos": [x, y, -1], "block": MATERIAL[symbol]}
                     for x, y, symbol in outline(key, role, rows))
        library[role] = {"ops": [{"shape": "blocks", "items": cells}]}
        parts.append({"name": role, "use": role, "at": [2 + 8 * n, 0, 3]})
    if key == "timber":
        for width, sections in HIDE.items():
            role = f"hide{width}"
            cells = [{"pos": [x, 3 - y, -z], "block": MATERIAL[symbol]}
                     for z, rows in enumerate(sections) for y, row in enumerate(rows)
                     for x, symbol in enumerate(row) if symbol != "."]
            library[role] = {"ops": [{"shape": "blocks", "items": cells}]}
            parts.append({"name": role, "use": role, "at": [2 + 8 * len(parts), 0, 3]})
    return {"schema": "mcadb-build-v1", "name": STYLES[key][0], "anchor": [2, 0, 3],
            "library": library, "parts": parts}
