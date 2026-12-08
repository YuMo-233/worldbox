#!/bin/bash
# 覆盖层审计门禁 G-AUDIT-01..05：逐条打印命令与实测输出，末尾汇总。
# 用法：bash tools/overlay_audit_gate.sh            # 01/02/03/04/05 全跑
#       bash tools/overlay_audit_gate.sh 03 04      # 只跑指定条目（快速复跑）
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
JAVAC="C:/Program Files/Java/jdk-21.0.11/bin/javac"
PROBE=build/overlay-audit
SHOTS=docs/debug_shots/overlay-audit
REPORT=docs/reports/wb-overlay-audit.md
WANT=("$@")
[ ${#WANT[@]} -eq 0 ] && WANT=(01 02 03 04 05)
fail=0

sec() { echo; echo "===== G-AUDIT-$1 ====="; }
run() { if [ "${WANT[*]}" = "01 02 03 04 05" ] || printf '%s\n' "${WANT[@]}" | grep -qx "$1"; then return 0; else return 1; fi; }
ok() { echo "G-AUDIT-$1 PASS: $2"; }
bad() { echo "G-AUDIT-$1 FAIL: $2"; fail=1; }

# ---- 01 build ----
if run 01; then
    sec 01
    echo '$ ./gradlew build --console=plain'
    ./gradlew build --console=plain 2>&1 | tee build/overlay-audit-build.log | tail -5
    if grep -q "BUILD SUCCESSFUL" build/overlay-audit-build.log; then ok 01 "BUILD SUCCESSFUL"; else bad 01 "构建未成功"; fi
fi

# ---- 02 test ----
if run 02; then
    sec 02
    echo '$ ./gradlew test --rerun-tasks --console=plain'
    ./gradlew test --rerun-tasks --console=plain 2>&1 | tee build/overlay-audit-test.log | tail -5
    python - <<'PY'
import glob, xml.etree.ElementTree as ET
files=tests=fails=errors=skipped=0
for p in glob.glob("build/test-results/test/TEST-*.xml"):
    r=ET.parse(p).getroot()
    files+=1; tests+=int(r.get("tests",0)); fails+=int(r.get("failures",0))
    errors+=int(r.get("errors",0)); skipped+=int(r.get("skipped",0))
print(f"files={files} tests={tests} failures={fails} errors={errors} skipped={skipped}")
PY
    python - <<'PY' > build/overlay-audit-test-count.txt
import glob, xml.etree.ElementTree as ET
files=tests=fails=errors=skipped=0
for p in glob.glob("build/test-results/test/TEST-*.xml"):
    r=ET.parse(p).getroot()
    files+=1; tests+=int(r.get("tests",0)); fails+=int(r.get("failures",0))
    errors+=int(r.get("errors",0)); skipped+=int(r.get("skipped",0))
print(f"files={files} tests={tests} failures={fails} errors={errors} skipped={skipped}")
PY
    read -r f t fa er sk < build/overlay-audit-test-count.txt
    fa=${fa#failures=}; er=${er#errors=}; t=${t#tests=}
    if [ "$fa" = "0" ] && [ "$er" = "0" ] && [ "$t" -ge 451 ]; then ok 02 "tests=$t failures=0 errors=0（基线 451）"; else bad 02 "tests=$t failures=$fa errors=$er（基线 451）"; fi
fi

# ---- 03 尺寸表 ----
if run 03; then
    sec 03
    echo '$ java -cp build/overlay-audit com.yumo233.worldbox.audit.OverlayAuditProbe docs/debug_shots/overlay-audit'
    if [ ! -d "$PROBE" ]; then
        mkdir -p "$PROBE"
        "$JAVAC" -encoding UTF-8 -d "$PROBE" \
            src/main/java/com/yumo233/worldbox/client/ui/OverlayBudget.java \
            tools/overlay_audit/OverlayAuditProbe.java || exit 1
    fi
    java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$PROBE" com.yumo233.worldbox.audit.OverlayAuditProbe "$SHOTS" | tee build/overlay-audit-probe.txt
    rows=$(grep -c '^| s[0-9]' build/overlay-audit-probe.txt || true)
    empty=$(grep '^| s[0-9]' build/overlay-audit-probe.txt | grep -c '—' || true)
    if [ "$rows" -ge 3 ] && [ "$empty" = "0" ]; then ok 03 "尺寸表 $rows 行、无缺格"; else bad 03 "尺寸表 $rows 行、缺格 $empty"; fi
    if grep -q '#eventlog.*#panel.*#selpanel' build/overlay-audit-probe.txt; then ok 03 "报告表头齐全（eventlog/panel/selpanel）"; else bad 03 "表头不全"; fi
fi

# ---- 04 预算对照 ----
if run 04; then
    sec 04
    echo '$ grep -E "budget=|WITHIN|EXCEEDS" build/overlay-audit-probe.txt'
    grep -E "budget=|WITHIN|EXCEEDS" build/overlay-audit-probe.txt || true
    cells=$(grep -cE '^   #[a-z]+ .*(WITHIN|EXCEEDS)$' build/overlay-audit-probe.txt || true)
    if [ "$cells" -ge 9 ]; then ok 04 "9 格均有 现状 vs 规则 与判定"; else bad 04 "只有 $cells 格"; fi
    if grep -q 'budget=RAIL/' build/overlay-audit-probe.txt; then ok 04 "预算形态来自 OverlayBudget.budget(RAIL,vw,vh)"; else bad 04 "无预算输出"; fi
fi

# ---- 05 改动范围 ----
if run 05; then
    sec 05
    BASE=${BASE:-a5115992b2f2ca045ee859bfae03a3a334159954}
    echo "$ git diff --stat $BASE...HEAD; git diff --name-only $BASE...HEAD"
    git diff --stat "$BASE...HEAD" || true
    changed=$(git diff --name-only "$BASE...HEAD"; git diff --name-only)
    echo "$changed"
    bad_paths=$(printf '%s\n' "$changed" | grep -vE '^(src/main/java/com/yumo233/worldbox/client/ui/OverlayBudget\.java|tools/overlay_audit[^ ]*\.(sh|java)|docs/reports/wb-overlay-audit\.md)$' | grep -v '^$' || true)
    if [ -z "$bad_paths" ]; then ok 05 "改动只在 OverlayBudget 拷贝 / 审计脚本 / 报告"; else bad 05 "越界改动：$bad_paths"; fi
    if printf '%s\n' "$changed" | grep -q 'hud\.css'; then bad 05 "hud.css 被改"; else ok 05 "hud.css 未改"; fi
fi

echo
if [ "$fail" = "0" ]; then echo "ALL G-AUDIT PASS"; else echo "G-AUDIT FAIL"; exit 1; fi
