#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 476 第二步：CI 测试范围判定（三态 exempt / full / scoped）。

郁酱四口径（原话，逐条对应到本脚本）：
  1. 按模块/包/测试类划范围，改哪个模块只跑那个模块的套件，不做全量依赖图探索。
     -> scoped：按改动文件所属包映射出要跑的 unit test 选择子（--tests 选择器）。
  2. 公共基础层（全局配置/常量/工具库/公共数据模型/协议/构建脚本）改动，
     无条件连跑依赖它的所有套件。
     -> full：命中 BASE_LAYER_* 里任一路径就无条件 full。
  3. 只改版本号 + 上一轮同提交 CI 绿 -> 本轮不跑任何测试，只出包可用。
     -> exempt：diff 只碰 version/mod_version/versionCode，且同提交最近一次
        build.yml run conclusion=success；两个条件缺一就降级，绝不蒙混。
  4. 时间优先，稳定性兜底。
     -> 判不准、查不到、gh 不可用，一律往保守方向降（能多跑就多跑）。

GameTest 能不能按批次/类名过滤（已核 NeoForge 21.1 字节码，别假装支持）：
  headless 的 runGameTestServer 走 net.minecraft.server.Main，
  它直接 GameTestRegistry.getAllTestFunctions() 把整个命名空间的用例全量
  交给 GameTestServer.create(...)，中途没有任何按 batch/类名裁剪的口子；
  唯一的过滤是 GameTestHooks 读的 neoforge.enabledGameTestNamespaces
  （命名空间级，worldbox 全部用例同在一个命名空间，切不动）。
  所以 scoped 态对 GameTest 无法跑「映射子集」，只能降级：砍掉更重的 1024 档、
  只跑 512 档，并在 note 里明说是降级。unit test（src/test，JUnit）才支持
  Gradle --tests 的包/类过滤，选择子只喂给 unit test，不喂给 GameTest。

用法：
  python3 scripts/ci-scope.py --base origin/master --head HEAD
  python3 scripts/ci-scope.py --base origin/master --head HEAD --github-output
"""

import argparse
import json
import os
import re
import subprocess
import sys

# 强制 stdout/stderr 走 UTF-8：Windows 本地重定向默认 GBK 码页会乱码，CI（ubuntu）
# 本来就是 UTF-8；两边统一，本地取证与云端日志都不踩编码坑。
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")

# ---- 规则常量（对应郁酱口径 2/3 的白名单，改这里就是改判据，动前想清楚）----

# 口径 3：只有这些 key 的变化才算「只改版本号」。minecraft_version / neo_version /
# parchment_* / perf_* 这些是依赖版本，不算本 mod 版本号，碰了就按基础层走 full。
VERSION_KEY_RE = re.compile(r"^[+-]\s*(mod_version|version|versionCode)\s*=")
VERSION_FILES = {"build.gradle", "gradle.properties"}

# 口径 2：公共基础层。命中任意一条无条件 full。
# 目录前缀（当前仓库只有 net/ 真实存在；config/constants/util/protocol 是前瞻占位，
# 目录一旦建出来、里面的东西一动就自动落 full，不用改脚本）。
BASE_LAYER_DIRS = (
    "src/main/java/com/yumo233/worldbox/config/",
    "src/main/java/com/yumo233/worldbox/constants/",
    "src/main/java/com/yumo233/worldbox/util/",
    "src/main/java/com/yumo233/worldbox/protocol/",
    "src/main/java/com/yumo233/worldbox/net/",
)
# 构建脚本/构建配置：build.gradle、settings.gradle、gradle.properties、gradle/ 目录、
# 以及 .github/workflows/ 下所有 workflow。
BASE_LAYER_FILES = {"build.gradle", "settings.gradle", "gradle.properties"}
BASE_LAYER_PREFIXES = ("gradle/", ".github/workflows/")

# 口径 1：主代码包 -> 单测包的映射根。
MAIN_SRC = "src/main/java/com/yumo233/worldbox/"
TEST_SRC = "src/test/java/com/yumo233/worldbox/"

# GameTest 用例所在包：它无法 headless 过滤，命中它只影响说明，不影响可裁剪性。
GAMETEST_PKG = "gametest"


def git(*args):
    """跑 git，返回 stdout 文本；非零退出直接把 stderr 抛出去（判定脚本不许静默吞错）。"""
    proc = subprocess.run(["git", *args], capture_output=True, text=True)
    if proc.returncode != 0:
        raise RuntimeError("git %s 失败：%s" % (" ".join(args), proc.stderr.strip()))
    return proc.stdout


def changed_files(base, head):
    out = git("diff", "--name-only", "%s..%s" % (base, head))
    return [ln.strip() for ln in out.splitlines() if ln.strip()]


def is_version_only(path, base, head):
    """该文件 base..head 的每一个增删行都只动版本号 key，才算 version-only。
    用 -U0 拿零上下文 diff，避免把没改的邻近行误判进来。"""
    out = git("diff", "-U0", "%s" % base, head, "--", path)
    body = [ln for ln in out.splitlines()
            if ln[:1] in "+-" and not ln.startswith("+++") and not ln.startswith("---")]
    if not body:
        return False  # 没有实际增删行，不能算 version-only
    return all(VERSION_KEY_RE.match(ln) for ln in body)


def is_base_layer(path):
    if path in BASE_LAYER_FILES:
        return True
    if any(path.startswith(p) for p in BASE_LAYER_PREFIXES):
        return True
    if any(path.startswith(d) for d in BASE_LAYER_DIRS):
        return True
    return False


def head_sha(head):
    return git("rev-parse", head).strip()


def prev_ci_green(sha):
    """口径 3 的兜底条件：同提交最近一次 build.yml run 是否绿。
    gh 不可用 / 无记录 / 查询出错，一律返回 False（保守，不 exempt）。"""
    try:
        proc = subprocess.run(
            ["gh", "run", "list", "--workflow", "build.yml", "--commit", sha,
             "--limit", "10", "--json", "conclusion"],
            capture_output=True, text=True)
        if proc.returncode != 0:
            return False
        runs = json.loads(proc.stdout or "[]")
        return any(r.get("conclusion") == "success" for r in runs)
    except Exception:
        return False


def module_of(rel):
    """从主代码相对路径取顶层模块包名：sim/foo/Bar.java -> sim；根目录文件 -> 空串。"""
    parts = rel.split("/")
    return parts[0] if len(parts) > 1 else ""


def map_scoped_tests(files):
    """口径 1：把改动文件映射到 unit test 选择子（Gradle --tests 用的包选择器）。
    返回 (selectors, notes)。selectors 形如 com.yumo233.worldbox.sim.*。
    只映射 src/main/java 下的 Java 文件；命中 gametest 包或无对应单测包时给说明。"""
    selectors = []
    notes = []
    seen = set()
    for f in files:
        if not f.startswith(MAIN_SRC) or not f.endswith(".java"):
            continue
        rel = f[len(MAIN_SRC):]
        module = module_of(rel)
        if module == GAMETEST_PKG:
            notes.append("改动命中 gametest 包：GameTest 无 headless 子集过滤，无法裁剪，按降级规则跑 512 档。")
            continue
        # 口径 1 按模块划范围：取顶层模块包（改 sim/foo 就跑整个 sim 的套件），
        # 不按最深包过度收窄；根目录文件没有模块归属，映射成全量单测选择子。
        selector = "com.yumo233.worldbox." + module + ".*" if module else "com.yumo233.worldbox.*"
        pkg = module
        test_dir = TEST_SRC + pkg.replace(".", "/")
        has_tests = os.path.isdir(test_dir) and any(
            n.endswith(".java") for n in os.listdir(test_dir))
        if selector in seen:
            continue
        seen.add(selector)
        if has_tests:
            selectors.append(selector)
        else:
            notes.append("改动包 %s 没有对应单测包（%s 不存在或为空），该模块无可裁剪的 unit test 子集。" % (pkg, test_dir))
    return selectors, notes


def classify(files, base, head, sha):
    """返回 (scope, selectors, sandboxes, note)。scope ∈ {exempt, full, scoped}。
    sandboxes：exempt=[]（game-test 空矩阵跳过）、full=[512,1024]、scoped=[512]（降级）。"""
    if not files:
        return "exempt", [], [], "无改动文件（空 diff），GameTest 跳过，只出包。"

    # 口径 3：version-only 候选，还要核同提交上一轮 CI 绿。
    if all(f in VERSION_FILES for f in files):
        if all(is_version_only(f, base, head) for f in files):
            if prev_ci_green(sha):
                return ("exempt", [], [],
                        "只改版本号且同提交最近一次 build.yml 为绿，本轮不跑测试只出包。")
            return ("full", [], [512, 1024],
                    "只改版本号，但同提交查不到绿的 build.yml run，保守起见降级 full（口径 4 稳定性兜底）。")

    # 口径 2：公共基础层无条件 full。
    base_hits = [f for f in files if is_base_layer(f)]
    if base_hits:
        return ("full", [], [512, 1024],
                "命中公共基础层（%s），无条件连跑依赖它的所有套件。" % "、".join(base_hits[:5]))

    # 口径 1：其余按包映射单测子集；GameTest 无子集过滤，降级只跑 512。
    selectors, notes = map_scoped_tests(files)
    note = "按改动包映射 unit test 子集；GameTest 无 headless 子集过滤，降级只跑 512 档。"
    if notes:
        note += " " + " ".join(notes)
    return "scoped", selectors, [512], note


def main():
    ap = argparse.ArgumentParser(description="Item 476 第二步：CI 测试范围判定")
    ap.add_argument("--base", required=True, help="基线 ref，如 origin/master")
    ap.add_argument("--head", default="HEAD", help="待判定 ref，默认 HEAD")
    ap.add_argument("--github-output", action="store_true",
                    help="把 scope/sandboxes/tests/note 写进 $GITHUB_OUTPUT 供后续 job 用")
    args = ap.parse_args()

    files = changed_files(args.base, args.head)
    sha = head_sha(args.head)
    scope, selectors, sandboxes, note = classify(files, args.base, args.head, sha)

    print("== Item 476 第二步：CI 测试范围判定 ==")
    print("base=%s head=%s sha=%s" % (args.base, args.head, sha))
    print("改动文件数：%d" % len(files))
    for f in files:
        print("  - %s" % f)
    print("scope=%s" % scope)
    print("sandboxes=%s" % json.dumps(sandboxes))
    print("unit-test 选择子：%s" % ("、".join(selectors) if selectors else "（无）"))
    print("note=%s" % note)

    if args.github_output:
        out_path = os.environ.get("GITHUB_OUTPUT")
        if not out_path:
            raise RuntimeError("--github-output 需要 $GITHUB_OUTPUT，但它是空的")
        with open(out_path, "a", encoding="utf-8") as fh:
            fh.write("scope=%s\n" % scope)
            fh.write("sandboxes=%s\n" % json.dumps(sandboxes))
            fh.write("tests=%s\n" % ",".join(selectors))
            fh.write("note=%s\n" % note.replace("\n", " "))
        print("已写入 $GITHUB_OUTPUT：%s" % out_path)


if __name__ == "__main__":
    main()
