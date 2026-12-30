"""用 mc-adb 离线烘焙住宅。输入、单件和批次清单只留在指定的工作目录。"""

import argparse
import json
from pathlib import Path
import subprocess

from recipes import DESIGNS, HIDE, STREET, STYLES, blueprint


def save(path, doc):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes((json.dumps(doc, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))


def prepare(work):
    entries = []
    for key in STYLES:
        name = f"{key}.json"
        save(work / name, blueprint(key))
        for role in blueprint(key)["library"]:
            entries.append({"name": f"{key}-{role}", "blueprint": name, "part": role})
    save(work / "batch.json", {"schema": "mcadb-build-batch-v1", "exports": entries})
    (work / "exports").mkdir(exist_ok=True)


def decode(doc, role, width, height):
    if (doc["schema"] != "mcadb-build-blocks-v1" or doc["minecraft"] != "1.21.1"
            or doc["part"] != role or doc["count"] != len(doc["blocks"])
            or doc["orientation"] != {"facing": "north", "turn": 0, "mirror": "none"}):
        raise ValueError(f"{role} 导出版本、数量或朝向错误")
    origin = doc["partOrigins"][role]
    cells = {}
    for block in doc["blocks"]:
        x, y, z = (p - o for p, o in zip(block["pos"], origin))
        namespace, name = block["id"].split(":", 1)
        state = block["properties"]
        if (namespace != "minecraft" or (x, y, z) in cells or not 0 <= x < width
                or not 0 <= y < height or not -5 <= z <= 0 or name.endswith("air")
                or not all(isinstance(v, str) for v in state.values())):
            raise ValueError(f"{role} 非法或重叠的格子 {block}")
        cells[x, y, z] = [x, y, z, name, dict(sorted(state.items()))]
    if role in {f"hide{w}" for w in HIDE}:
        if not cells or {p[2] for p in cells} != {0, -1, -2} or role != f"hide{width}":
            raise ValueError(f"{role} 帐面断片缺失")
        for (x, y, z), (_, _, _, name, props) in cells.items():
            if z >= -1 and y < 2 and x in {(width - 1) // 2, width // 2}:
                raise ValueError(f"{role} 入口受阻")
            if name.endswith("_stairs") and (props.get("half") != "bottom"
                    or props.get("facing") != ("east" if 2*x < width else "west")
                    or props.get("shape") != "straight" or props.get("waterlogged") != "false"):
                raise ValueError(f"{role} 披片高边未向脊线")
        return [cells[k] for k in sorted(cells)]
    if any((x, y, 0) not in cells for x in range(width) for y in range(height)):
        raise ValueError(f"{role} 未闭合")
    if role == "door":
        for y, half in enumerate(("lower", "upper")):
            if cells[0, y, 0][3:] != ["oak_door", {"half": half, "facing": "north",
                    "hinge": "left", "open": "false", "powered": "false"}]:
                raise ValueError(f"门的上下半或状态错误 y={y}")
    return [cells[k] for k in sorted(cells)]


def bake(work, out):
    for index, (key, style) in enumerate(STYLES.items(), 1):
        name, width, shape, roof, eaves, gable, floor, ceiling = style
        height = len(DESIGNS[key]["pillar"])
        doc = dict(formatVersion=1, name=name, order=index * 10, width=width, height=height,
                   roof=roof, eaves=eaves, gable=gable, roofStyle=shape, floor=floor,
                   ceiling=ceiling, parts={}, facadeVariants={})
        for role in DESIGNS[key]:
            data = json.loads((work / "exports" / f"{key}-{role}.json").read_text(encoding="utf-8"))
            variation = role[6:] if role.startswith("facade") else ""
            span = int(variation) if variation else width if role == "facade" else 1
            cells = decode(data, role, span, height)
            if variation:
                doc["facadeVariants"][variation] = cells
            else:
                doc["parts"][role] = cells
        if key == "timber":
            doc["hide"] = {}
            for w in HIDE:
                role = f"hide{w}"
                data = json.loads((work / "exports" / f"{key}-{role}.json").read_text(encoding="utf-8"))
                doc["hide"][str(w)] = decode(data, role, w, height)
        if key == "azalea":
            data = json.loads((work / "exports" / "azalea-street.json").read_text(encoding="utf-8"))
            doc["street"] = decode(data, "street", len(STREET[0]), height)
        out.mkdir(parents=True, exist_ok=True)
        # 一格一行，方便审查状态差异。
        text = json.dumps(doc, ensure_ascii=False, indent=2)
        for array in [*doc["parts"].values(), *doc["facadeVariants"].values(),
                      *doc.get("hide", {}).values(), doc.get("street", [])]:
            for cell in array:
                indent = "    " if array is doc.get("street") else "      "
                verbose = json.dumps(cell, indent=2).replace("\n", "\n" + indent)
                text = text.replace(verbose, json.dumps(cell, ensure_ascii=False))
        (out / f"{key}.json").write_bytes((text + "\n").encode("utf-8"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", required=True, type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--mcadb", type=Path, help="mc-adb 的 bin/mcadb.cmd")
    parser.add_argument("--phase", choices=["prepare", "bake", "all"], default="all")
    args = parser.parse_args()
    work = args.work.resolve()
    if args.phase != "prepare" and not args.out:
        parser.error("烘焙需要 --out")
    if args.phase == "all" and not args.mcadb:
        parser.error("完整导出需要 --mcadb")
    if args.phase != "bake":
        prepare(work)
    if args.phase == "all":
        subprocess.run([str(args.mcadb.resolve()), "build", "export-many", str(work / "batch.json"),
                        "--out", str(work / "exports")], check=True)
    if args.phase != "prepare":
        bake(work, args.out)
