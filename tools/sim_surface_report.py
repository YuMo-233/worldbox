#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""sim 对外契约盘点：只读扫描仓库 Java 源码，产出 sim 的公开面与反向依赖统计。

本脚本是 Item 234 设计文档里**所有统计数字的唯一来源**。设计文档、CONTEXT.md
与验收清单里的类数、方法数、反向边数、GameTest import 数一律抄本脚本的原始输出，
不允许手算。

口径（写死，不随改动漂移）：

- sim 包 = `com.yumo233.worldbox.sim` 及其子包（当前为 `.behaviour`）。
- 外部包 = `src/main/java` / `src/test/java` 下除 sim 外的 `com.yumo233.worldbox`
  包；`package com.yumo233.worldbox;` 记作 `根目录`。
- 反向边 = 外部包导入 sim 类型（`import com.yumo233.worldbox.sim.*`）形成的依赖，
  且 sim 侧也导入该外部包，构成双向环。按外部包去重，一条反向边 = 一个外部包。
- FQN 引用 = sim 生产代码正文里直接写 `com.yumo233.worldbox.<pkg>.X`（不经 import，
  含内部类 `X.Y`），按出现次数计；javadoc 的 `{@code ...}` / `{@link ...}` 提及单列，
  不算真耦合。FQN 口径只加统计列，不改变上面任何既有字段。
- GameTest 类 = `gametest` 包内出现 `@GameTest` 注册注解的源文件。
- sim 类型 = sim 源文件里声明的类 / 接口 / 枚举 / record，含嵌套类型。
- 公开方法 = sim 类型里对包外可见的方法：类 / 枚举 / record 里以 `public` 声明的
  方法，以及 `interface` 里声明的方法（Java 接口方法隐式 public）。构造器、字段不计。
- 方法被包外使用 = 该外部文件导入了这个方法所属的 sim 类型，且文件正文里出现
  `方法名(` 调用形态。属文本级判定，用作契约盘点，不替代编译期检查。
- 口径 v2：`sim.internal.*` 与 `src/test` 下的 sim 类型不进「公开面」「候选可收口」两段。
- 口径 v2：`record`/`enum`/`interface` 的声明行不算方法；`@SubscribeEvent` 标注的方法算框架驱动，不算候选。

用法：

    python tools/sim_surface_report.py
    python tools/sim_surface_report.py --repo-root .
"""
from __future__ import annotations

import argparse
import os
import re
import sys
from collections import defaultdict

SIM_PREFIX = "com.yumo233.worldbox.sim"
ROOT_PKG = "com.yumo233.worldbox"
GAMETEST_PKG = "com.yumo233.worldbox.gametest"

# 内部实现包：sim 约定里 sim.internal.* 不属于对外表面（口径 v2）。
INTERNAL_PREFIX = SIM_PREFIX + ".internal"

IMPORT_RE = re.compile(r"^import\s+(?:static\s+)?([\w.]+(?:\.\*)?)\s*;", re.M)
# 全限定名（FQN）引用：正文里直接写 com.yumo233.worldbox.<pkg>.X，不经 import。
# 含内部类（X.Y）与 javadoc 的 X#method；javadoc 里的提及单独统计，不算真耦合。
FQN_REF_RE = re.compile(r"com\.yumo233\.worldbox\.[A-Za-z0-9_.]+")
TYPE_RE = re.compile(r"\b(class|interface|enum|record)\s+([A-Z]\w*)")
# 类 / 枚举 / record 里显式 public 的方法声明。
PUBLIC_METHOD_RE = re.compile(
    r"(?m)^[ \t]*public\s+(?:static\s+|final\s+|abstract\s+|synchronized\s+|native\s+)*"
    r"(?:<[^>]*>\s+)?[\w.$<>[\],?\s]+?\s+([A-Za-z_$][\w$]*)\s*\("
)
# 接口里声明的方法（无可见性修饰符，隐式 public）。排除语句关键字。
INTERFACE_METHOD_RE = re.compile(
    r"(?m)^[ \t]*(?:static\s+|default\s+|final\s+)*"
    r"[A-Za-z_$][\w.$<>[\],?]*(?:\s*<[^>]*>)?(?:\s*\[\s*)*\s+"
    r"([A-Za-z_$][\w$]*)\s*\("
)
KEYWORDS = {"return", "new", "case", "throw", "assert", "if", "for", "while",
            "switch", "catch", "synchronized", "try", "else", "do"}
ANNO_RE = re.compile(r"@GameTest\b")

BLOCK_COMMENT_RE = re.compile(r"/\*.*?\*/", re.S)
LINE_COMMENT_RE = re.compile(r"//[^\n]*")


def strip_comments(text: str) -> str:
    text = BLOCK_COMMENT_RE.sub("", text)
    text = LINE_COMMENT_RE.sub("", text)
    return text


def strip_literals(text: str) -> str:
    """把字符串 / 字符字面量抹成空格，避免它们里面的括号影响括号配对。"""
    out = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch in ('"', "'"):
            i += 1
            while i < n and text[i] != ch:
                if text[i] == "\\":
                    i += 2
                else:
                    i += 1
            i += 1
            out.append(" ")
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def match_brace(text: str, open_index: int) -> int:
    depth = 0
    for i in range(open_index, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return i
    return len(text)


def innermost_containing(types: list, pos: int):
    best = None
    for t in types:
        if t["body_start"] <= pos < t["body_end"]:
            if best is None or (t["body_end"] - t["body_start"]) < (
                best["body_end"] - best["body_start"]):
                best = t
    return best


def is_annotated_subscribe(text: str, pos: int) -> bool:
    """pos 处的声明是否带 @SubscribeEvent（注解与方法之间不得夹杂块/语句终结符）。"""
    idx = text.rfind("@SubscribeEvent", 0, pos)
    if idx == -1:
        return False
    between = text[idx + len("@SubscribeEvent"):pos]
    return "{" not in between and "}" not in between and ";" not in between


def parse_types(src: str, pkg: str, file_rel: str) -> list:
    text = strip_literals(src)
    types = []
    type_decl_spans = []          # (类型简单名, 关键字起点, 声明名终点)，用于识别「声明行误算方法」
    for m in TYPE_RE.finditer(text):
        kind, name = m.group(1), m.group(2)
        type_decl_spans.append((name, m.start(), m.end()))
        body_start = text.find("{", m.end())
        if body_start == -1:
            body_start = body_end = m.end()
        else:
            body_end = match_brace(text, body_start)
        enclosing = innermost_containing(types, m.start())
        qualified = (
            (enclosing["qualified"] + "." + name) if enclosing
            else (pkg + "." + name if pkg else name)
        )
        types.append({
            "kind": kind,
            "simple": name,
            "qualified": qualified,
            "package": pkg,
            "file": file_rel,
            "body_start": body_start,
            "body_end": body_end,
            "methods": set(),
            "subscribe_methods": set(),      # @SubscribeEvent 框架回调，不算候选
            "declaration_members": set(),    # 实为嵌套类型声明、被误算成方法的条目
            "depth": (0 if enclosing is None else enclosing["depth"] + 1),
        })

    def is_type_decl_at(name: str, start: int, end: int) -> bool:
        # 该 (name, 位置) 是否正落在一条 record/enum/interface/class NAME 声明里。
        return any(nm == name and start <= s < end for nm, s, _e in type_decl_spans)

    # 类/枚举/record：显式 public 方法归属最内层类型。
    for m in PUBLIC_METHOD_RE.finditer(text):
        name = m.group(1)
        if name in KEYWORDS:
            continue
        owner = innermost_containing(types, m.start())
        if owner is None:
            continue
        owner["methods"].add(name)
        if is_type_decl_at(name, m.start(), m.end()):
            owner["declaration_members"].add(name)
        if is_annotated_subscribe(text, m.start()):
            owner["subscribe_methods"].add(name)
    # 接口：接口体里声明的方法归属该接口。
    for t in types:
        if t["kind"] != "interface":
            continue
        base = t["body_start"]
        body = text[base:t["body_end"]]
        for m in INTERFACE_METHOD_RE.finditer(body):
            name = m.group(1)
            if name in KEYWORDS:
                continue
            t["methods"].add(name)
            if is_type_decl_at(name, base + m.start(), base + m.end()):
                t["declaration_members"].add(name)
            if is_annotated_subscribe(text, base + m.start()):
                t["subscribe_methods"].add(name)
    return types


def collect_java_files(repo_root: str):
    files = []
    for base in ("src/main/java", "src/test/java"):
        root = os.path.join(repo_root, base)
        if not os.path.isdir(root):
            continue
        for dirpath, _dirnames, filenames in os.walk(root):
            for name in filenames:
                if name.endswith(".java"):
                    files.append(os.path.join(dirpath, name))
    return sorted(files)


def package_of(path: str, repo_root: str) -> str:
    """从文件路径推 Java 包名，避免依赖编译产物。"""
    rel = os.path.relpath(path, repo_root).replace(os.sep, "/")
    if not rel.startswith("src/"):
        return ""
    parts = rel.split("/")
    if parts[1] not in ("main", "test") or parts[2] != "java":
        return ""
    return ".".join(parts[3:-1])


def classify_package(pkg: str) -> str:
    if pkg == ROOT_PKG:
        return "根目录"
    if pkg.startswith(ROOT_PKG + "."):
        return pkg[len(ROOT_PKG) + 1:]
    return pkg or "?"


def is_sim_pkg(pkg: str) -> bool:
    return pkg == SIM_PREFIX or pkg.startswith(SIM_PREFIX + ".")


def is_internal_pkg(pkg: str) -> bool:
    """sim.internal.* 内部实现包，不计入公开面与候选可收口。"""
    return pkg == INTERNAL_PREFIX or pkg.startswith(INTERNAL_PREFIX + ".")


def split_fqn_reference(text: str):
    """把一条 FQN 文本拆成（外部包段, 类型段）。没有大写开头的类型段就返回 None。"""
    rest = text[len(ROOT_PKG) + 1:]
    segs = rest.split(".")
    for i, seg in enumerate(segs):
        if seg and seg[0].isupper():
            return ".".join(segs[:i]), ".".join(segs[i:])
    return None


def fqn_package_key(text: str):
    """FQN 文本所属外部包的统计键；sim 自身或无法解析的返回 None。"""
    parts = split_fqn_reference(text)
    if parts is None:
        return None
    pkg, _type = parts
    full = (ROOT_PKG + "." + pkg) if pkg else ROOT_PKG
    if is_sim_pkg(full):
        return None
    return classify_package(full)


def scan_fqn_references(raw: str, code: str):
    """统计一个 sim 源文件里的 FQN 引用，返回两张 `(文件, 外部包) -> 条数` 表。

    code 是去注释后的正文：先抹掉字符串 / 字符字面量，再剔除 import / package 行，
    剩下的 `com.yumo233.worldbox.<pkg>.X` 才算「真代码引用」。
    javadoc 表只取本文件 `/** ... */` 注释块内的 FQN，是文档提及，不算真耦合。
    """
    code_refs = defaultdict(int)
    doc_refs = defaultdict(int)
    body = strip_literals(code)
    body = "\n".join(
        line for line in body.splitlines()
        if not re.match(r"\s*(?:import|package)\b", line)
    )
    for text in FQN_REF_RE.findall(body):
        key = fqn_package_key(text)
        if key is not None:
            code_refs[key] += 1
    for block in BLOCK_COMMENT_RE.findall(raw):
        if not block.startswith("/**"):
            continue
        for text in FQN_REF_RE.findall(block):
            key = fqn_package_key(text)
            if key is not None:
                doc_refs[key] += 1
    return code_refs, doc_refs


def main() -> int:
    parser = argparse.ArgumentParser(description="sim 对外契约盘点")
    parser.add_argument(
        "--repo-root",
        default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
        help="仓库根目录（默认取脚本上一级目录）",
    )
    args = parser.parse_args()
    repo_root = os.path.abspath(args.repo_root)

    files = collect_java_files(repo_root)

    sim_types: dict[str, dict] = {}          # qualified -> info
    sim_qualified_by_simple: dict[str, list] = defaultdict(list)
    external_edges: dict[str, dict] = {}     # external pkg -> {types, files}
    test_edges: dict[str, dict] = {}
    gametest_classes: list[str] = []
    gametest_sim_imports = 0
    sim_out_edges: dict[str, set] = defaultdict(set)
    sim_out_files: dict[str, set] = defaultdict(set)
    sim_test_out_edges: dict[str, set] = defaultdict(set)
    sim_test_out_files: dict[str, set] = defaultdict(set)
    sim_production_types: set = set()
    fqn_reference_table: dict = defaultdict(int)   # (文件, 外部包) -> 真代码 FQN 引用条数
    fqn_javadoc_table: dict = defaultdict(int)     # (文件, 外部包) -> javadoc FQN 提及条数

    for path in files:
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            raw = handle.read()
        src = strip_comments(raw)
        pkg = package_of(path, repo_root)
        file_rel = os.path.relpath(path, repo_root)
        is_test = file_rel.replace(os.sep, "/").startswith("src/test/")
        imports = [m.group(1) for m in IMPORT_RE.finditer(src)]

        if is_sim_pkg(pkg):
            for t in parse_types(src, pkg, file_rel):
                t["is_test"] = is_test
                sim_types[t["qualified"]] = t
                sim_qualified_by_simple[t["simple"]].append(t["qualified"])
                if not is_test:
                    sim_production_types.add(t["qualified"])
            if not is_test:
                code_refs, doc_refs = scan_fqn_references(raw, src)
                for pkg_key, count in code_refs.items():
                    fqn_reference_table[(file_rel, pkg_key)] += count
                for pkg_key, count in doc_refs.items():
                    fqn_javadoc_table[(file_rel, pkg_key)] += count
            for name in imports:
                if name.startswith(ROOT_PKG) and not is_sim_pkg(name):
                    target = name[:-2] if name.endswith(".*") else name.rsplit(".", 1)[0]
                    key = classify_package(target)
                    if is_test:
                        sim_test_out_edges[key].add(name.rsplit(".", 1)[-1])
                        sim_test_out_files[key].add(file_rel)
                    else:
                        sim_out_edges[key].add(name.rsplit(".", 1)[-1])
                        sim_out_files[key].add(file_rel)
            continue

        sim_imports = [
            name for name in imports
            if name == SIM_PREFIX or name.startswith(SIM_PREFIX + ".")
        ]
        sim_types_used = set()
        for name in sim_imports:
            if name.endswith(".*"):
                sim_types_used.add("(wildcard)")
            else:
                sim_types_used.add(name)

        rel_posix = file_rel.replace(os.sep, "/")
        bucket = test_edges if rel_posix.startswith("src/test/") else external_edges
        if sim_imports:
            key = classify_package(pkg)
            entry = bucket.setdefault(
                key, {"types": set(), "files": set(), "imports": 0}
            )
            entry["types"] |= sim_types_used
            entry["files"].add(file_rel)
            entry["imports"] += len(sim_imports)

        if pkg == GAMETEST_PKG and ANNO_RE.search(src):
            gametest_classes.append(file_rel)
            gametest_sim_imports += len(sim_imports)

    # 反向边：外部包导入 sim，且 sim 也导入该外部包，构成双向环。
    # 生产反向边 = sim 的生产代码（src/main）导入该外部包。
    # 仅测试反向边 = 只有 sim 自身测试代码（src/test/.../sim）导入该外部包。
    def reverse_entry(pkg, entry, induced_by):
        return {
            "types": sorted(entry["types"]),
            "files": sorted(entry["files"]),
            "imports": entry["imports"],
            "induced_by": induced_by,
            "sim_imports_back": sorted(
                sim_out_edges.get(pkg, set()) | sim_test_out_edges.get(pkg, set())),
        }

    reverse_edges = {}             # 生产反向边
    reverse_edges_test_only = {}   # 仅测试代码诱导的反向边
    reverse_edges_all = {}         # 全部反向边（生产 + 仅测试）
    for pkg, entry in sorted(external_edges.items()):
        prod = pkg in sim_out_edges
        test = pkg in sim_test_out_edges
        if prod and test:
            reverse_edges[pkg] = reverse_entry(pkg, entry, "production+test")
            reverse_edges_all[pkg] = reverse_entry(pkg, entry, "production+test")
        elif prod:
            reverse_edges[pkg] = reverse_entry(pkg, entry, "production")
            reverse_edges_all[pkg] = reverse_entry(pkg, entry, "production")
        elif test:
            reverse_edges_test_only[pkg] = reverse_entry(pkg, entry, "test")
            reverse_edges_all[pkg] = reverse_entry(pkg, entry, "test")

    sim_type_count = len(sim_types)
    sim_production_type_count = len(sim_production_types)
    sim_production_public_method_count = sum(
        len(sim_types[q]["methods"]) for q in sim_production_types
    )
    sim_public_method_count = sum(len(info["methods"]) for info in sim_types.values())
    reverse_edge_count = len(reverse_edges)
    reverse_edge_count_test_only = len(reverse_edges_test_only)
    reverse_edge_count_all = len(reverse_edges_all)
    # FQN 口径：把 sim 生产代码里的全限定名引用也当成依赖，再数一次反向边。
    fqn_reference_count = sum(fqn_reference_table.values())
    fqn_javadoc_reference_count = sum(fqn_javadoc_table.values())
    fqn_ref_pkgs = {pkg for _file, pkg in fqn_reference_table}
    fqn_out_pkgs = set(sim_out_edges) | fqn_ref_pkgs
    fqn_only_pkgs = fqn_ref_pkgs - set(sim_out_edges)
    reverse_edges_with_fqn = sorted(
        pkg for pkg in external_edges
        if pkg in fqn_out_pkgs or pkg in sim_test_out_edges
    )
    reverse_edge_count_fqn_inclusive = len(reverse_edges_with_fqn)

    # 公开面：逐个 sim 类型列包外调用方与被触到的方法。
    importer_files_by_type = defaultdict(set)
    importer_pkgs_by_type = defaultdict(set)
    used_methods_by_type = defaultdict(set)

    def resolve_import(full: str):
        if full in sim_types:
            return [sim_types[full]]
        simple = full.rsplit(".", 1)[-1]
        return list(sim_qualified_by_simple.get(simple, []))

    all_importers = set()
    for entry in list(external_edges.values()) + list(test_edges.values()):
        all_importers |= entry["files"]

    # 逐文件归因：文件 import 了哪些 sim 类型，就记到哪些类型名下，并标出被触到的方法。
    for path in files:
        file_rel = os.path.relpath(path, repo_root)
        if file_rel not in all_importers:
            continue
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            body = strip_comments(handle.read())
        pkg = classify_package(package_of(path, repo_root))
        for name in IMPORT_RE.findall(body):
            if name.startswith(SIM_PREFIX) and not name.endswith(".*"):
                for t in resolve_import(name):
                    importer_files_by_type[t["qualified"]].add(file_rel)
                    importer_pkgs_by_type[t["qualified"]].add(pkg)
                    for m in t["methods"]:
                        if re.search(r"\b" + re.escape(m) + r"\s*\(", body):
                            used_methods_by_type[t["qualified"]].add(m)

    sim_public_type_count = sum(
        1 for info in sim_types.values()
        if not info["is_test"]
        and not is_internal_pkg(info["package"])
        and importer_pkgs_by_type.get(info["qualified"])
    )

    out = []

    out.append("== sim 对外表面报告（tools/sim_surface_report.py 原始输出） ==")

    out.append(f"repo_root: {repo_root}")
    out.append(f"scanned_java_files: {len(files)}")
    out.append(f"sim_package: {SIM_PREFIX}")
    out.append(f"sim_type_count: {sim_type_count}")
    out.append(f"sim_production_type_count: {sim_production_type_count}")
    out.append(f"sim_production_public_method_count: {sim_production_public_method_count}")
    out.append(f"sim_public_type_count: {sim_public_type_count}")
    out.append(f"sim_public_method_count: {sim_public_method_count}")
    out.append(f"external_package_count: {len(external_edges)}")
    out.append(f"reverse_edge_count: {reverse_edge_count}")
    out.append(f"reverse_edge_count_all: {reverse_edge_count_all}")
    out.append(f"reverse_edge_count_test_only: {reverse_edge_count_test_only}")
    out.append(f"gametest_class_count: {len(gametest_classes)}")
    out.append(f"gametest_sim_import_count: {gametest_sim_imports}")
    out.append(f"fqn_reference_count: {fqn_reference_count}")
    out.append(f"fqn_javadoc_reference_count: {fqn_javadoc_reference_count}")
    out.append(f"reverse_edge_count_fqn_inclusive: {reverse_edge_count_fqn_inclusive}")
    out.append("")

    out.append("-- 反向边（外部包 -> sim，且 sim -> 该外部包，构成双向环；含仅测试诱导） --")
    out.append("pkg | induced_by | sim_types_imported | sim_import_stmts | files | sim_imports_back")
    for pkg, entry in reverse_edges_all.items():
        out.append(
            f"{pkg} | {entry['induced_by']} | {', '.join(entry['types'])} | "
            f"{entry['imports']} | {len(entry['files'])} | "
            f"{', '.join(entry['sim_imports_back'])}"
        )
    out.append("")
    out.append("-- 生产反向边（sim 的生产代码也导入该外部包） --")
    out.append("pkg | sim_types_imported | sim_import_stmts | files")
    for pkg, entry in reverse_edges.items():
        out.append(
            f"{pkg} | {', '.join(entry['types'])} | {entry['imports']} | "
            f"{len(entry['files'])}"
        )
    out.append("")
    out.append("-- 仅测试代码诱导的反向边（只有 sim 自身测试导入、生产 sim 不导入） --")
    out.append("pkg | sim_types_imported | sim_import_stmts | files")
    for pkg, entry in reverse_edges_test_only.items():
        out.append(
            f"{pkg} | {', '.join(entry['types'])} | {entry['imports']} | "
            f"{len(entry['files'])}"
        )
    out.append("")

    out.append("-- 反向边明细：包外调用文件（全部反向边，含仅测试诱导） --")
    for pkg, entry in sorted(reverse_edges_all.items()):
        out.append(f"[{pkg}]")
        for f in entry["files"]:
            out.append("  " + f.replace(os.sep, "/"))
    out.append("")

    out.append("-- sim 向外导入（生产代码，消解对象：sim -> 外部包，消掉后该反向边即断） --")
    out.append("target_pkg | sim_imports | files")
    for pkg in sorted(sim_out_edges):
        out.append(
            f"{pkg} | {', '.join(sorted(sim_out_edges[pkg]))} | "
            f"{len(sim_out_files[pkg])}"
        )
    out.append("")

    out.append("-- sim 测试代码向外导入（仅测试侧，不计入生产反向边） --")
    out.append("target_pkg | sim_imports | files")
    for pkg in sorted(sim_test_out_edges):
        out.append(
            f"{pkg} | {', '.join(sorted(sim_test_out_edges[pkg]))} | "
            f"{len(sim_test_out_files[pkg])}"
        )
    out.append("")
    out.append("-- sim 生产代码里带出边的源文件（去重） --")
    _prod_out_files = set()
    for _fs in sim_out_files.values():
        _prod_out_files |= _fs
    for _f in sorted(_prod_out_files):
        out.append("  " + _f.replace(os.sep, "/"))
    out.append(f"sim_production_outbound_file_count: {len(_prod_out_files)}")
    out.append("")
    out.append("")


    out.append("-- 外部包 -> sim 调用文件清单（全部外部包，供契约盘点引用） --")
    for pkg, entry in sorted(external_edges.items()):
        out.append(f"[{pkg}]")
        for f in sorted(entry["files"]):
            out.append("  " + f.replace(os.sep, "/"))
    out.append("")

    out.append("-- 外部包对 sim 的直接导入（含未成环的） --")
    out.append("pkg | sim_types_imported | sim_import_stmts | files")
    for pkg, entry in sorted(external_edges.items()):
        out.append(
            f"{pkg} | {', '.join(sorted(entry['types']))} | {entry['imports']} | "
            f"{len(entry['files'])}"
        )
    out.append("")

    out.append("-- test 侧对 sim 的直接导入 --")
    out.append("pkg | sim_types_imported | sim_import_stmts | files")
    for pkg, entry in sorted(test_edges.items()):
        out.append(
            f"{pkg} | {', '.join(sorted(entry['types']))} | {entry['imports']} | "
            f"{len(entry['files'])}"
        )
    out.append("")

    out.append("-- sim 公开面：类型 -> 包外调用方与触到的方法 --")
    out.append("type | kind | public_methods | imported_by_pkgs | importer_files | used_outside")
    for qualified in sorted(sim_types):
        info = sim_types[qualified]
        if info["is_test"] or is_internal_pkg(info["package"]):
            continue
        out.append(
            f"{qualified} | {info['kind']} | {len(info['methods'])} | "
            f"{', '.join(sorted(importer_pkgs_by_type.get(qualified, set()))) or '-'} | "
            f"{len(importer_files_by_type.get(qualified, set()))} | "
            f"{', '.join(sorted(used_methods_by_type.get(qualified, set()))) or '-'}"
        )
    out.append("")

    out.append("-- sim 公开方法里包外没人触到的（候选可收口） --")
    out.append("type.method")
    for qualified in sorted(sim_types):
        info = sim_types[qualified]
        if info["is_test"] or is_internal_pkg(info["package"]):
            continue
        skip = info["declaration_members"] | info["subscribe_methods"]
        for m in sorted(info["methods"] - used_methods_by_type.get(qualified, set())):
            if m in skip:
                continue
            out.append(f"{qualified}.{m}")
    out.append("")

    out.append("-- GameTest 类清单（含 @GameTest 注册注解的源文件） --")
    for rel in sorted(gametest_classes):
        out.append(rel.replace(os.sep, "/"))

    out.append("")
    out.append("-- FQN 引用（sim 生产代码直接写全限定名，不经 import；含内部类 X.Y） --")
    out.append("file / external_pkg / count")
    for (_fqn_file, _fqn_pkg), _fqn_n in sorted(fqn_reference_table.items()):
        out.append(f"{_fqn_file.replace(os.sep, '/')} / {_fqn_pkg} / {_fqn_n}")
    out.append(f"fqn_reference_count: {fqn_reference_count}")
    out.append("")
    out.append("-- FQN 引用（javadoc 里的 {@code ...} / {@link ...}，仅文档提及，不算真耦合） --")
    out.append("file / external_pkg / count")
    for (_doc_file, _doc_pkg), _doc_n in sorted(fqn_javadoc_table.items()):
        out.append(f"{_doc_file.replace(os.sep, '/')} / {_doc_pkg} / {_doc_n}")
    out.append(f"fqn_javadoc_reference_count: {fqn_javadoc_reference_count}")
    out.append("")
    out.append("-- FQN 计入后的反向边（import 与 FQN 任一成立即算 sim 依赖该外部包） --")
    out.append("pkg | induced_by | via_fqn_only")
    for _fqn_edge_pkg in reverse_edges_with_fqn:
        _prod = _fqn_edge_pkg in fqn_out_pkgs
        _test = _fqn_edge_pkg in sim_test_out_edges
        _by = ("production+test" if _prod and _test
               else "production" if _prod else "test")
        out.append(
            f"{_fqn_edge_pkg} | {_by} | "
            f"{'yes' if _fqn_edge_pkg in fqn_only_pkgs else '-'}"
        )
    out.append(f"reverse_edge_count_fqn_inclusive: {reverse_edge_count_fqn_inclusive}")
    out.append("")
    text = "\n".join(out) + "\n"
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
