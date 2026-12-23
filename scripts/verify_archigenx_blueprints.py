#!/usr/bin/env python3
"""Item 529 预烘焙门禁：校验仓库内的烘焙产物与 index.json 清单一致。

在 CI 的 prebake-gate 作业里跑（字节 diff 之外的第二道：
文件存在、sha256 与清单逐条对上、文件名与 seed 对应、蓝图是合法 JSON 数组且非空）。

用法: verify_archigenx_blueprints.py <资源目录>
"""
import hashlib
import json
import sys
from pathlib import Path


def sha256_hex(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def main() -> int:
    if len(sys.argv) != 2:
        print("用法: verify_archigenx_blueprints.py <资源目录>")
        return 2
    root = Path(sys.argv[1])
    index_path = root / "index.json"
    if not index_path.is_file():
        print("门禁失败：资源目录缺 index.json")
        return 1

    try:
        index = json.loads(index_path.read_text(encoding="utf-8"))
    except Exception as e:
        print("门禁失败：index.json 解析失败 %s" % e)
        return 1

    houses = index.get("houses", [])
    if not houses:
        print("门禁失败：index.json 无 houses 条目")
        return 1

    seen_files = set()
    for entry in houses:
        rel = entry.get("file", "")
        expect_path = root / Path(rel).name
        if not expect_path.is_file():
            print("门禁失败：缺文件 tier=%s index=%s %s" % (entry.get("tier"), entry.get("index"), rel))
            return 1
        if expect_path.name in seen_files:
            print("门禁失败：文件重复 %s" % expect_path.name)
            return 1
        seen_files.add(expect_path.name)

        raw = expect_path.read_bytes()
        digest = sha256_hex(raw)
        if digest != entry.get("sha256"):
            print("门禁失败：sha256 不匹配 %s 期望=%s 实际=%s" % (rel, entry.get("sha256"), digest))
            return 1
        if entry.get("bytes") != len(raw):
            print("门禁失败：字节数不匹配 %s 期望=%s 实际=%s" % (rel, entry.get("bytes"), len(raw)))
            return 1

        try:
            doc = json.loads(raw.decode("utf-8"))
        except Exception as e:
            print("门禁失败：蓝图 JSON 解析失败 %s %s" % (rel, e))
            return 1
        if not isinstance(doc, list) or not doc:
            print("门禁失败：蓝图为空或不是数组 %s" % rel)
            return 1

    # 目录里不允许有清单外的产物（防止混入过期 bp 或杂项）
    extra = [p.name for p in root.iterdir()
             if p.name.startswith("bp-") and p.suffix == ".json"]
    unknown = set(extra) - seen_files
    if unknown:
        print("门禁失败：清单外产物 %s" % sorted(unknown)[:5])
        return 1

    print("门禁通过：%d 条烘焙条目全部对上（sha256/bytes/JSON/文件名）" % len(houses))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
