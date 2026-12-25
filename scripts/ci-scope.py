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

GameTest 定向过滤（Item 686）：
  headless 的 runGameTestServer 走 net.minecraft.server.Main，它直接
  GameTestRegistry.getAllTestFunctions() 把整个命名空间的用例全量交给
  GameTestServer.create(...)，原生没有按 batch/类名裁剪的口子。项目用一条 mixin
  （GameTestRegistryMixin，注入 getAllTestFunctions 的 RETURN）补上这个口子：
  传 -Dgametest.filter=<正则/hash%N==i> 才裁剪，不传时原样返回、全量不变。
  所以 scoped 态现在能把「改动文件 -> 相关 GameTest 类」映射成正则，只跑相关性用例；
  映射用 import 反向依赖闭包（偏宽：传递依赖也算），映射为空 / 改到 gametest 自身 /
  改到公共基础层时退回全量，绝不漏跑导致假绿。unit test（src/test，JUnit）仍走
  Gradle --tests 的包/类过滤，选择子只喂给 unit test。

GameTest 分片提速（Item 686）：
  默认（最快路径）= 没有定向过滤（即全量集）时，按 batchName 把全量切成 N 片并行跑，
  每片传 -Dgametest.filter=batch%N==i，各片并集恒等于全量，不撕裂任何批次、不弱化
  任何 @GameTest，判据与门禁一字不改。显式传 --gametest-shards 1（或 0）才是单 job
  全量串行（旧行为）。有定向过滤（scoped 相关性 / 显式正则）时只跑少量用例，不再切分，
  避免徒增每 job 的固定开销。N 由 --gametest-shards 控制，默认 1（单 job；8 分片另开后续项）。

用法：
  python3 scripts/ci-scope.py --base origin/main --head HEAD
  python3 scripts/ci-scope.py --base origin/main --head HEAD --github-output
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

# Item 686：GameTest 类的 FQN 前缀，用来把反向依赖闭包里命中的类筛成「要跑的 GameTest 类」。
GAMETEST_FQN_PREFIX = "com.yumo233.worldbox.gametest."

# Item 686：scoped 定向过滤是默认路径（GameTestFilter 只跑相关用例），全量兜底走单 job；
# 8 分片提速另开后续项，本 PR 不带。
DEFAULT_GAMETEST_SHARDS = 1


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
            # GameTest 自身改动由 map_scoped_gametest 统一处理（按全量跑），这里不重复出说明。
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


# ---- Item 686：改动文件 -> 相关 GameTest 类的映射 ----

# 只认本项目的 import（普通 import 与 static import 都算），用于建反向依赖图。
IMPORT_RE = re.compile(r"^import\s+(?:static\s+)?(com\.yumo233\.worldbox\.[A-Za-z0-9_$.]+)\s*;")


def _fqn_of(rel):
    """相对 MAIN_SRC 的路径 -> FQN：gametest/Foo.java -> com.yumo233.worldbox.gametest.Foo。"""
    return "com.yumo233.worldbox." + rel[:-5].replace(os.sep, ".").replace("/", ".")


def _collect_import_graph():
    """扫一遍 src/main/java 下的 .java，返回 importer_fqn -> set(imported_fqn)。
    只保留确实存在的 worldbox 类（不存在/内部类的 import 不进图，避免噪声边）。
    这是一张「谁 import 了谁」的有向图；反向走一遍就是「谁传递地依赖我」。"""
    fqn_set = set()
    paths = []
    for dirpath, _dirnames, filenames in os.walk(MAIN_SRC):
        for fn in filenames:
            if not fn.endswith(".java"):
                continue
            full = os.path.join(dirpath, fn)
            fqn = _fqn_of(os.path.relpath(full, MAIN_SRC))
            fqn_set.add(fqn)
            paths.append((full, fqn))
    graph = {}
    for full, fqn in paths:
        imported = set()
        try:
            with open(full, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    m = IMPORT_RE.match(line)
                    if m and m.group(1) in fqn_set:
                        imported.add(m.group(1))
        except OSError:
            continue
        if imported:
            graph[fqn] = imported
    return graph, fqn_set


def map_scoped_gametest(files, graph=None, fqn_set=None):
    """口径 1 的 GameTest 层：把改动文件映射到「可能受影响的 GameTest 类」。
    用 import 反向依赖闭包（偏宽：只要某类传递地 import 了改动类就算受影响），
    映射宁可多带几条也不能漏跑。返回 (class_names, notes)；
    class_names=None 表示无法可靠收窄、按全量跑。"""
    notes = []
    changed_fqns = []
    for f in files:
        f = f.replace(os.sep, "/")
        if not f.startswith(MAIN_SRC) or not f.endswith(".java"):
            continue
        fqn = _fqn_of(f[len(MAIN_SRC):])
        if fqn.startswith(GAMETEST_FQN_PREFIX):
            notes.append("改动命中 gametest 包（%s）：GameTest 自身改动无法可靠收窄，按全量跑。"
                         % fqn.rsplit(".", 1)[1])
            return None, notes
        changed_fqns.append(fqn)
    if not changed_fqns:
        return None, notes
    if graph is None:
        graph, fqn_set = _collect_import_graph()
    # 反向图：imported -> {importers}。
    reverse = {}
    for importer, imported_set in graph.items():
        for imp in imported_set:
            reverse.setdefault(imp, set()).add(importer)
    # 从改动类出发沿反向边 BFS：拿到所有「传递地 import 了改动类」的类。
    reached = set()
    stack = list(changed_fqns)
    while stack:
        cur = stack.pop()
        for dep in reverse.get(cur, ()):
            if dep not in reached:
                reached.add(dep)
                stack.append(dep)
    classes = sorted(
        fqn.rsplit(".", 1)[1]
        for fqn in reached
        if fqn.startswith(GAMETEST_FQN_PREFIX)
    )
    if not classes:
        notes.append("改动类没有 GameTest 传递依赖它，无法证明影响面，按全量跑（避免假绿）。")
        return None, notes
    if fqn_set is not None:
        total = len([fqn for fqn in fqn_set if fqn.startswith(GAMETEST_FQN_PREFIX)])
        if total and len(classes) >= max(1, total // 2):
            notes.append("相关类覆盖 %d/%d（超过半数），收窄收益小且易漏，按全量跑。"
                         % (len(classes), total))
            return None, notes
    return classes, notes


def _gametest_method_names(class_simple):
    """从 GameTest 类简单名提取它的 @GameTest 方法名（即 testName() 的值）。

    worldbox 的 GameTest 全类 @PrefixGameTestTemplate(false)，且 GameTestRegistry 里
    testName() 只取「方法名小写」，不含类名。所以定向过滤必须按方法名匹配，按类名
    拼正则会一条都匹配不到（0 条 → GameTestFilter 直接抛异常防假绿）。"""
    path = os.path.join(MAIN_SRC, "gametest", class_simple + ".java")
    if not os.path.isfile(path):
        return []
    with open(path, encoding="utf-8") as fh:
        src = fh.read()
    names = []
    for m in re.finditer(r"@GameTest\b", src):
        mm = re.search(r"\bvoid\s+(\w+)\s*\(", src[m.end():])
        if mm:
            names.append(mm.group(1).lower())
    return names


def classify(files, base, head, sha):
    """返回 (scope, selectors, sandboxes, note, gametest_filter)。
    scope ∈ {exempt, full, scoped}。
    sandboxes：exempt=[]（game-test 空矩阵跳过）、full=[512,1024]、scoped=[512]。
    gametest_filter：只有 scoped 态才可能非空（相关性 GameTest 的 @GameTest 方法名拼成的正则）；
    其余态为空串 = 不过滤、全量跑。"""
    if not files:
        return "exempt", [], [], "无改动文件（空 diff），GameTest 跳过，只出包。", ""

    # 口径 3：version-only 候选，还要核同提交上一轮 CI 绿。
    if all(f in VERSION_FILES for f in files):
        if all(is_version_only(f, base, head) for f in files):
            if prev_ci_green(sha):
                return ("exempt", [], [],
                        "只改版本号且同提交最近一次 build.yml 为绿，本轮不跑测试只出包。", "")
            return ("full", [], [512, 1024],
                    "只改版本号，但同提交查不到绿的 build.yml run，保守起见降级 full（口径 4 稳定性兜底）。", "")

    # 口径 2：公共基础层无条件 full（全量，不做 GameTest 收窄）。
    base_hits = [f for f in files if is_base_layer(f)]
    if base_hits:
        return ("full", [], [512, 1024],
                "命中公共基础层（%s），无条件连跑依赖它的所有套件。" % "、".join(base_hits[:5]), "")

    # 口径 1：其余按包映射单测子集；GameTest 按 import 反向依赖闭包映射相关性用例。
    selectors, notes = map_scoped_tests(files)
    graph, fqn_set = _collect_import_graph()
    gametest_classes, gt_notes = map_scoped_gametest(files, graph, fqn_set)
    notes.extend(gt_notes)
    if gametest_classes is None:
        gametest_filter = ""
        note = "按改动包映射 unit test 子集；GameTest 无法可靠收窄，按全量跑 512 档。"
    else:
        methods = []
        for cls in gametest_classes:
            methods.extend(_gametest_method_names(cls))
        if not methods:
            # 相关类解析不出用例名（理论上不该发生）：保守按全量跑，绝不空过滤假绿。
            gametest_filter = ""
            note = ("按改动包映射 unit test 子集；GameTest 相关类 %d 个但解析不到用例名，"
                    "按全量跑 512 档（安全兜底）。" % len(gametest_classes))
        else:
            uniq = sorted(set(methods))
            gametest_filter = "|".join(uniq)
            note = ("按改动包映射 unit test 子集；GameTest 定向只跑 %d 个相关类、%d 条用例（%s）。"
                    % (len(gametest_classes), len(uniq), gametest_filter))
    if notes:
        note += " " + " ".join(notes)
    return "scoped", selectors, [512], note, gametest_filter


def plan_gametest_shards(gametest_filter, shards_input):
    """Item 686 提速：决定 GameTest 跑几个分片。

    默认（最快路径）：没有定向过滤（全量集）时按 batch 分片并行，分片并集 = 全量；
    显式输入 shards=1（或 0）才退化为单 job 全量串行。
    有定向过滤（scoped 相关性 / 显式正则）时只跑少量用例，再切分只会徒增每 job 的
    固定开销，固定单 job。返回 (n, ids)，ids = [0..n-1]。"""
    try:
        n = int(shards_input)
    except (TypeError, ValueError):
        n = DEFAULT_GAMETEST_SHARDS
    if gametest_filter or n < 2:
        n = 1
    return n, list(range(n))


def main():
    ap = argparse.ArgumentParser(description="Item 476 第二步：CI 测试范围判定")
    ap.add_argument("--base", required=True, help="基线 ref，如 origin/main")
    ap.add_argument("--head", default="HEAD", help="待判定 ref，默认 HEAD")
    ap.add_argument("--github-output", action="store_true",
                    help="把 scope/sandboxes/tests/note 写进 $GITHUB_OUTPUT 供后续 job 用")
    ap.add_argument("--gametest-shards", default="",
                    help="GameTest 分片数（默认 1=单 job；scoped 定向过滤是默认提速路径）")
    args = ap.parse_args()

    files = changed_files(args.base, args.head)
    sha = head_sha(args.head)
    scope, selectors, sandboxes, note, gametest_filter = classify(files, args.base, args.head, sha)
    shard_n, shard_ids = plan_gametest_shards(gametest_filter, args.gametest_shards)

    print("== Item 476 第二步：CI 测试范围判定 ==")
    print("base=%s head=%s sha=%s" % (args.base, args.head, sha))
    print("改动文件数：%d" % len(files))
    for f in files:
        print("  - %s" % f)
    print("scope=%s" % scope)
    print("sandboxes=%s" % json.dumps(sandboxes))
    print("unit-test 选择子：%s" % ("、".join(selectors) if selectors else "（无）"))
    print("gametest 定向过滤：%s" % (gametest_filter if gametest_filter else "（无，全量）"))
    print("gametest 分片：%d 片 %s" % (shard_n, json.dumps(shard_ids)))
    print("note=%s" % note)

    if args.github_output:
        out_path = os.environ.get("GITHUB_OUTPUT")
        if not out_path:
            raise RuntimeError("--github-output 需要 $GITHUB_OUTPUT，但它是空的")
        with open(out_path, "a", encoding="utf-8") as fh:
            fh.write("scope=%s\n" % scope)
            fh.write("sandboxes=%s\n" % json.dumps(sandboxes))
            fh.write("tests=%s\n" % ",".join(selectors))
            fh.write("gametest_filter=%s\n" % gametest_filter)
            fh.write("gametest_shards=%d\n" % shard_n)
            fh.write("gametest_shard_ids=%s\n" % json.dumps(shard_ids))
            fh.write("note=%s\n" % note.replace("\n", " "))
        print("已写入 $GITHUB_OUTPUT：%s" % out_path)


if __name__ == "__main__":
    main()
