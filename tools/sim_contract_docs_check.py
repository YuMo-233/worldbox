# -*- coding: utf-8 -*-
"""G4 门禁：校验 ADR 0027 与 CONTEXT.md 里的数字全部来自
tools/sim_surface_report.py 的原始输出，没有手算/编造的数字。

用法：
    python -X utf8 tools/sim_contract_docs_check.py
可选：把已捕获的脚本输出喂进来（省一次重跑）
    python -X utf8 tools/sim_surface_report.py > raw.txt
    python -X utf8 tools/sim_contract_docs_check.py raw.txt

退出码 0 = 全部 OK；1 = 有不一致，逐条打印 FAIL。
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ADR = os.path.join(ROOT, "docs", "adr", "0027-sim-external-contract.md")
SCRIPT = os.path.join(ROOT, "tools", "sim_surface_report.py")


def load_raw():
    if len(sys.argv) > 1:
        with open(sys.argv[1], encoding="utf-8") as fh:
            return fh.read()
    proc = subprocess.run(
        [sys.executable, "-X", "utf8", SCRIPT],
        capture_output=True, text=True, encoding="utf-8", cwd=ROOT,
    )
    if proc.returncode != 0:
        sys.stderr.write(proc.stderr)
        raise SystemExit("sim_surface_report.py failed")
    return proc.stdout


adr = open(ADR, encoding="utf-8").read()
raw = load_raw()
fail = []


def script_val(key):
    m = re.search(r"^" + re.escape(key) + r": (-?\d+)\s*$", raw, re.M)
    return int(m.group(1)) if m else None


def adr_vals(key):
    return [int(x) for x in re.findall(re.escape(key) + r"`?:?\s*\*{0,2}(\d+)", adr)]


metrics = [
    "scanned_java_files", "sim_type_count", "sim_production_type_count",
    "sim_production_public_method_count", "sim_public_type_count", "sim_public_method_count",
    "external_package_count", "reverse_edge_count", "reverse_edge_count_test_only",
    "gametest_class_count", "gametest_sim_import_count", "sim_production_outbound_file_count",
]
print("== G4.1 头部计数：ADR 值 vs 脚本值 ==")
for k in metrics:
    sv = script_val(k)
    av = adr_vals(k)
    ok = sv is not None and av and all(a == sv for a in av)
    if not ok:
        fail.append(k)
    print(("OK  " if ok else "FAIL") + f"  {k}: script={sv} adr={av}")

print("== G4.2 反向边调用文件数：ADR 正文 vs 脚本明细 ==")
pat = (r"advisor（(\d+) 文件）、far（(\d+)）、game（(\d+)）、god（(\d+)）、"
       r"net（(\d+)）、sandbox（(\d+)）、根目录（(\d+)）")
m = re.search(pat, adr)
if not m:
    fail.append("reverse-edge-prose")
    print("FAIL  ADR 正文未找到反向边文件数列表")
else:
    claim = dict(zip(["advisor", "far", "game", "god", "net", "sandbox", "根目录"],
                     [int(x) for x in m.groups()]))
    sec = re.search(
        r"-- 反向边明细：包外调用文件（全部反向边，含仅测试诱导） --\n(.*?)(?=\n--\s)",
        raw, re.S)
    actual = {}
    if sec:
        for blk in re.findall(r"^\[([^\]]+)\]\n((?:  .*(?:\n|$))*)", sec.group(1), re.M):
            actual[blk[0]] = len([l for l in blk[1].splitlines() if l.startswith("  ")])
    for pkg, n in claim.items():
        a = actual.get(pkg)
        ok = a == n
        if not ok:
            fail.append("edge:" + pkg)
        print(("OK  " if ok else "FAIL") + f"  {pkg}: adr={n} script={a}")

print("== G4.3 reverse_edge_count_test_only 必须为 0（7 条全是生产诱导） ==")
t = script_val("reverse_edge_count_test_only")
ok = t == 0
if not ok:
    fail.append("test_only")
print(("OK  " if ok else "FAIL") + f"  reverse_edge_count_test_only={t}")

print("== G4.4 生产带出边文件恰为 SimHost.java + SimSyncService.java ==")
of = re.search(r"sim_production_outbound_file_count: (\d+)", raw)
files = re.findall(r"^  (src/main/java/com/yumo233/worldbox/sim/\w+\.java)$", raw, re.M)
ok = (of and int(of.group(1)) == 2 and sorted(set(files)) == [
    "src/main/java/com/yumo233/worldbox/sim/SimHost.java",
    "src/main/java/com/yumo233/worldbox/sim/SimSyncService.java"])
if not ok:
    fail.append("outbound-files")
print(("OK  " if ok else "FAIL") + f"  count={of.group(1) if of else None} files={sorted(set(files))}")

print()
print("G4_RESULT=" + ("PASS" if not fail else "FAIL:" + ",".join(fail)))
sys.exit(0 if not fail else 1)
