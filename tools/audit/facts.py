#!/usr/bin/env python3
"""worldbox 代码审查：报告正文引用的其它聚合数字（可复跑）。

用法：python tools/audit/facts.py [输出文件]
在仓库根目录运行。只读，不修改任何源码。
所有输出都是脚本算出来的，报告正文直接粘贴。
"""
import os
import re
import sys

SRC = "src/main/java"
TEST = "src/test/java"


def read(path):
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        return fh.readlines()


def java_files(root):
    out = []
    if not os.path.isdir(root):
        return out
    for dirpath, _d, names in os.walk(root):
        for n in names:
            if n.endswith(".java"):
                out.append(os.path.join(dirpath, n))
    return sorted(out)


def count_in(path, pattern, flags=0):
    """返回 [(lineno, line)] 匹配。"""
    rx = re.compile(pattern, flags)
    hits = []
    for i, ln in enumerate(read(path), 1):
        if rx.search(ln):
            hits.append((i, ln.rstrip()))
    return hits


def rel(p, base=SRC):
    return os.path.relpath(p, base).replace(os.sep, "/")


def main():
    p = lambda s="": sys.stdout.write(s + "\n")
    p("# 由 python tools/audit/facts.py 生成，可复跑")
    p()

    # --- A. SimSnapshot 手写序列化 ---
    ss = os.path.join(SRC, "com/yumo233/worldbox/net/SimSnapshot.java")
    ss_lines = len(read(ss))
    p("## A. `net/SimSnapshot.java` 手写序列化")
    p()
    p(f"- 文件总行数（含空行）：{ss_lines}")
    p(f"- `writeVarInt` 出现次数：{len(count_in(ss, r'writeVarInt'))}")
    p(f"- `readVarInt` 出现次数：{len(count_in(ss, r'readVarInt'))}")
    p(f"- `StreamCodec` 出现次数：{len(count_in(ss, r'StreamCodec'))}")
    p(f"- `CompoundTag` 出现次数：{len(count_in(ss, r'CompoundTag'))}")
    p()
    p("关键锚点行号：")
    for label, pat in [
        ("MAGIC 常量", r'public static final int MAGIC'),
        ("VERSION 常量", r'public static final int VERSION '),
        ("record 声明", r'^\s*public record '),
        ("encode() 定义", r'^\s*public\s+.*encode\('),
        ("writeInt(MAGIC)", r'out\.writeInt\(MAGIC\)'),
        ("writeVarInt(VERSION)", r'writeVarInt\(out, VERSION\)'),
        ("readInt(MAGIC)", r'in\.readInt\(\)'),
        ("mix 定义", r'private static long mix\('),
    ]:
        hits = count_in(ss, pat)
        if hits:
            locs = ", ".join(f":{i}" for i, _ in hits)
            p(f"- {label}: {locs}")
        else:
            p(f"- {label}: 未找到")
    p()

    # --- B. 具名文件行数 ---
    p("## B. 具名文件行数（含空行 / 非空行）")
    p()
    named = [
        "com/yumo233/worldbox/sim/SandboxSim.java",
        "com/yumo233/worldbox/client/ui/NameplateRenderer.java",
        "com/yumo233/worldbox/client/ui/NameplateLayout.java",
        "com/yumo233/worldbox/client/ui/NameplateTextLayout.java",
        "com/yumo233/worldbox/build/CityLayout.java",
        "com/yumo233/worldbox/net/SimSnapshot.java",
        "com/yumo233/worldbox/gametest/M5GameTest.java",
        "com/yumo233/worldbox/gametest/M6GameTest.java",
        "com/yumo233/worldbox/gametest/CityBuildGameTest.java",
    ]
    p("| 文件 | 含空行 | 非空行 |")
    p("|---|---:|---:|")
    for n in named:
        path = os.path.join(SRC, n)
        if os.path.exists(path):
            ls = read(path)
            nb = sum(1 for x in ls if x.strip())
            p(f"| `{n}` | {len(ls)} | {nb} |")
        else:
            p(f"| `{n}` | 不存在 | – |")
    p()

    # --- C. 测试源集 ---
    p("## C. `src/test/java` 测试文件统计")
    p()
    tests = java_files(TEST)
    p(f"- 测试文件总数：{len(tests)}")
    per = {}
    for t in tests:
        r = rel(t, TEST)
        seg = r.rsplit("/", 1)[0] if "/" in r else "(root)"
        pkg = seg.split("/")[-1] if seg != "(root)" else "(root)"
        per.setdefault(pkg, []).append(t)
    for pkg in sorted(per, key=lambda k: (-len(per[k]), k)):
        p(f"  - `{pkg}`: {len(per[pkg])} 个文件")
    p()
    p("具名测试文件行数：")
    p()
    p("| 测试文件 | 行数 |")
    p("|---|---:|")
    for t in tests:
        r = rel(t, TEST)
        base = r.rsplit("/", 1)[-1]
        if base in ("SandboxSimTest.java", "ResidentLedgerTest.java", "CityPolicyTest.java",
                    "ColonySiteTest.java", "NameplateLayoutTest.java",
                    "NameplateTextLayoutTest.java", "TerritoryShaderColorRestoreTest.java",
                    "SpriteMathTest.java", "SimSnapshotTest.java", "PlanCardBodyTest.java",
                    "PlanCardChainTest.java", "EventLogDeterminismTest.java"):
            p(f"| `{r}` | {len(read(t))} |")
    p()

    # --- D. 哈希小工具家族 ---
    p("## D. 手写哈希小工具家族（函数定义点）")
    p()
    rx = re.compile(r'(public|private)\s+static\s+long\s+(mix|mix64)\s*\(')
    p("| 文件 | 行号 | 签名 |")
    p("|---|---:|---|")
    fam = []
    for f in java_files(SRC):
        for i, ln in enumerate(read(f), 1):
            if rx.search(ln):
                fam.append((rel(f), i, ln.strip()))
    for r, i, sig in fam:
        p(f"| `{r}` | {i} | `{sig}` |")
    p()
    p(f"共 {len(fam)} 处 `mix` / `mix64` 定义。")
    p()
    boost = [(r, i) for r, i, s in fam if re.search(r'long mix\(long h, long (value|v)\)', s)]
    p(f"其中 boost 风格 `mix(long h, long value)` 组合函数：{len(boost)} 处。")
    for r, i in boost:
        p(f"  - `{r}:{i}`")
    p()
    p(f"`Mth.murmurHash3Mixer` 全仓出现次数："
      f"{sum(len(count_in(f, r'murmurHash3Mixer')) for f in java_files(SRC))}")
    p()

    # --- E. yumoai 依赖 ---
    p("## E. 对 `com.yumo233.yumoai` 的依赖（按类型）")
    p()
    rx_y = re.compile(r'com\.yumo233\.yumoai\.([\w.]+)')
    types = {}
    for f in java_files(SRC):
        for i, ln in enumerate(read(f), 1):
            stripped = ln.strip()
            if stripped.startswith("//") or stripped.startswith("*") or stripped.startswith("/*"):
                continue  # 跳过纯注释行
            for m in rx_y.finditer(ln):
                sym = m.group(1)
                # 归并到类型：遇到大写开头的段就截断（含嵌套类则保留）
                types.setdefault(sym, []).append((rel(f), i))
    p(f"非注释行里出现的 yumoai 符号共 {len(types)} 个：")
    p()
    p("| 符号 | 引用处 |")
    p("|---|---|")
    for sym in sorted(types):
        locs = ", ".join(f"`{r}:{i}`" for r, i in sorted(set(types[sym])))
        p(f"| `com.yumo233.yumoai.{sym}` | {locs} |")
    p()
    p("只出现在注释里的（不算依赖）：")
    for f in java_files(SRC):
        for i, ln in enumerate(read(f), 1):
            st = ln.strip()
            if (st.startswith("//") or st.startswith("*")) and "com.yumo233.yumoai" in ln:
                p(f"  - `{rel(f)}:{i}`")
    p()

    # --- F. 杂项计数 ---
    p("## F. 杂项计数")
    p()
    sqrt_hits = []
    for f in java_files(SRC):
        for i, ln in enumerate(read(f), 1):
            if "Math.sqrt" in ln and not ln.strip().startswith("*"):
                sqrt_hits.append((rel(f), i, ln.strip()))
    p(f"- `Math.sqrt` 调用点（代码行，排除 javadoc 行）：{len(sqrt_hits)} 处")
    for r, i, s in sqrt_hits:
        p(f"  - `{r}:{i}`  `{s}`")
    p()
    # 课本式二维 x*x + y*y 形状（两个乘积相加）
    two_d = re.compile(r'Math\.sqrt\(\s*\w+\s*\*\s*\w+\s*\+\s*\w+\s*\*\s*\w+\s*\)')
    d2 = [(r, i, s) for r, i, s in sqrt_hits if two_d.search(s)]
    p(f"- 其中课本式二维 `x*x + y*y` 形状：{len(d2)} 处")
    for r, i, s in d2:
        p(f"  - `{r}:{i}`  `{s}`")
    p()
    shader = []
    for f in java_files(SRC):
        for i, ln in enumerate(read(f), 1):
            if "setShaderColor" in ln and "1.0f, 1.0f, 1.0f, 1.0f" not in ln and "1f, 1f, 1f, 1f" not in ln:
                shader.append((rel(f), i, ln.strip()))
    p(f"- `setShaderColor` 非全白（非平凡）调用：{len(shader)} 处")
    for r, i, s in shader:
        p(f"  - `{r}:{i}`  `{s}`")
    p()
    dist_hits = 0
    for f in java_files(SRC):
        dist_hits += len(count_in(f, r'value\s*=\s*Dist\.CLIENT'))
    p(f"- `Dist.CLIENT` 出现次数：{dist_hits}")
    p()

    # --- G. mixins.json ---
    p("## G. `worldbox.mixins.json`")
    mixjson = "src/main/resources/worldbox.mixins.json"
    if os.path.exists(mixjson):
        import json
        with open(mixjson, "r", encoding="utf-8") as fh:
            data = json.load(fh)
        for key in ("mixins", "client", "server"):
            v = data.get(key, [])
            p(f"- `{key}`: {len(v)} 项 {v if v else ''}")
    else:
        p("- 文件不存在")
    p()


if __name__ == "__main__":
    if len(sys.argv) > 1:
        with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as fh:
            sys.stdout = fh
            main()
    else:
        if hasattr(sys.stdout, "reconfigure"):
            sys.stdout.reconfigure(encoding="utf-8")
        main()
