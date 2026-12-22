#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 447 P3：模板库一致性门禁（静态，无 JVM，build job 跑）。

三件事：
1. worldbox 打包进 src/main/resources/data/worldbox/archigenx-templates/ 的模板库必须
   **包含**锁件 jar（libs/archigenx-1.7.0-release-mc1.21.1-neoforge.jar，fetch-archigenx.sh 已
   SHA-256 锁）里 data/archigenx/templates/ 的全部模板 id，且这 5 份与锁件逐字节一致、
   相对顺序保持为打包 index 的子序列（Item 447 P3 的既有判据，一条不放宽）；
2. 打包 index 允许在锁件 id 之外**新增**模板（Item 528：birch/jungle），新增模板必须不在
   锁件 id 列表里，且必须过 Template schema 校验（docs/archigenx-template-schema.md）；
3. 打包副本（含新增）都必须过 Template schema 校验。

用法：先跑 bash scripts/fetch-archigenx.sh，再 python3 tools/check_archigenx_templates.py。
任一不符 exit 1（CI 当场红）。jar 不在 libs/ 时报错退出——本门禁只在 CI 或本地已 fetch
后有意义，不自己下载（下载与哈希校验归 fetch-archigenx.sh 管）。
"""
import hashlib
import json
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACKAGED_DIR = os.path.join(ROOT, "src", "main", "resources", "data", "worldbox", "archigenx-templates")
JAR = os.path.join(ROOT, "libs", "archigenx-1.7.0-release-mc1.21.1-neoforge.jar")
JAR_TPL_PREFIX = "data/archigenx/templates/"

REQUIRED_KEYS = ["formatVersion", "name", "width", "height", "roof", "eaves", "gable",
                 "roofStyle", "floor", "ceiling", "parts"]
PART_ROLES = ["pillar", "wall", "door", "facade"]


def fail(msg):
    print("FAIL " + msg)
    sys.exit(1)


def ok(msg):
    print("PASS " + msg)


def sha256_bytes(b):
    return hashlib.sha256(b).hexdigest()


def validate_schema(tid, doc):
    for key in REQUIRED_KEYS:
        if key not in doc or doc[key] is None:
            fail("模板 %s 缺必填键：%s" % (tid, key))
    if not isinstance(doc["width"], int) or not isinstance(doc["height"], int):
        fail("模板 %s width/height 必须是整数" % tid)
    if doc["width"] < 1 or doc["height"] < 1:
        fail("模板 %s 尺寸非法：width=%s height=%s" % (tid, doc["width"], doc["height"]))
    parts = doc["parts"]
    if not isinstance(parts, dict):
        fail("模板 %s parts 必须是对象" % tid)
    for role in PART_ROLES:
        cells = parts.get(role)
        if not isinstance(cells, list) or len(cells) == 0:
            fail("模板 %s parts.%s 缺失或为空" % (tid, role))
        for cell in cells:
            if not isinstance(cell, list) or len(cell) != 5:
                fail("模板 %s parts.%s 里有非五元组格：%r" % (tid, role, cell))
            block_id = cell[3]
            if not isinstance(block_id, str) or not block_id:
                fail("模板 %s parts.%s 里 blockId 非法：%r" % (tid, role, cell))
    ok("schema %s（width=%s height=%s parts=%s）" % (
        tid, doc["width"], doc["height"], {r: len(parts[r]) for r in PART_ROLES}))


def main():
    if not os.path.isfile(JAR):
        fail("锁件 jar 不在：%s（先跑 bash scripts/fetch-archigenx.sh）" % JAR)
    if not os.path.isdir(PACKAGED_DIR):
        fail("打包模板目录不存在：%s" % PACKAGED_DIR)

    with zipfile.ZipFile(JAR) as zf:
        names = set(zf.namelist())
        # 锁件 index 在 data/archigenx/template-index.json
        if "data/archigenx/template-index.json" not in names:
            fail("锁件 jar 缺 data/archigenx/template-index.json")
        jar_index_bytes = zf.read("data/archigenx/template-index.json")
        jar_index = json.loads(jar_index_bytes.decode("utf-8"))

        packaged_index_path = os.path.join(PACKAGED_DIR, "template-index.json")
        if not os.path.isfile(packaged_index_path):
            fail("打包 template-index.json 缺失")
        packaged_index_bytes = open(packaged_index_path, "rb").read()
        packaged_index = json.loads(packaged_index_bytes.decode("utf-8"))

        jar_set = set(jar_index)
        extras = [tid for tid in packaged_index if tid not in jar_set]
        missing = [tid for tid in jar_index if tid not in set(packaged_index)]

        # 判据 1：锁件 id 必须全部出现在打包 index 里（一条都不许少）
        if missing:
            fail("template-index.json 缺锁件 id：%s（packaged=%s jar=%s）" % (missing, packaged_index, jar_index))
        # 判据 2：锁件 id 在打包 index 里的相对顺序必须保持（子序列），不允许重排
        seen = [tid for tid in packaged_index if tid in jar_set]
        if seen != jar_index:
            fail("锁件 id 相对顺序被打乱：packaged 子序列=%s 锁件=%s" % (seen, jar_index))
        # 判据 3：新增模板天然不在锁件 id 列表里（extras 就是这么定义的），文件层面再核一遍撞名（判据 6）
        # 判据 4：打包 index 整体按字母序排（可读 + 稳定 diff）
        if packaged_index != sorted(packaged_index):
            fail("template-index.json 不是按字母序：%s" % packaged_index)
        ok("template-index.json 合法：%s（新增 %s）" % (json.dumps(jar_index), json.dumps(extras)))

        # 判据 5：锁件 5 份逐字节一致 + schema 合法（与 Item 447 P3 完全一致，没放宽）
        for tid in jar_index:
            jar_entry = JAR_TPL_PREFIX + tid + ".json"
            packaged_path = os.path.join(PACKAGED_DIR, tid + ".json")
            if jar_entry not in names:
                fail("锁件 jar 缺模板条目：%s" % jar_entry)
            if not os.path.isfile(packaged_path):
                fail("打包模板缺失：%s.json" % tid)
            jar_bytes = zf.read(jar_entry)
            packaged_bytes = open(packaged_path, "rb").read()
            if sha256_bytes(jar_bytes) != sha256_bytes(packaged_bytes):
                fail("模板 %s 与锁件不一致：jar sha256=%s packaged sha256=%s"
                     % (tid, sha256_bytes(jar_bytes), sha256_bytes(packaged_bytes)))
            ok("字节一致 %s.json sha256=%s size=%d"
               % (tid, sha256_bytes(packaged_bytes), len(packaged_bytes)))
            validate_schema(tid, json.loads(packaged_bytes.decode("utf-8")))

        # 判据 6：新增模板只过 schema（不进 jar 字节比对）
        for tid in extras:
            packaged_path = os.path.join(PACKAGED_DIR, tid + ".json")
            if not os.path.isfile(packaged_path):
                fail("新增模板缺失文件：%s.json" % tid)
            if (JAR_TPL_PREFIX + tid + ".json") in names:
                fail("新增模板与锁件撞名：%s" % tid)
            validate_schema(tid, json.loads(open(packaged_path, "rb").read().decode("utf-8")))
            ok("新增模板 schema %s（不入锁件字节比对）" % tid)

        print("模板库一致性门禁全过：锁件 %d 份逐字节一致、新增 %d 份（%s）schema 合法且不在锁件列表"
              % (len(jar_index), len(extras), ",".join(extras)))


if __name__ == "__main__":
    main()
