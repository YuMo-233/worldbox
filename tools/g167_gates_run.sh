#!/usr/bin/env bash
# G165 (./gradlew build = compile + test) 与 G166 (runGameTestServer) 的取证脚本。
# 先在 headless 池占一个槽再跑，跑完释放；脚本本身常驻，避免持有者进程提前死掉被判过期。
set -u
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee" || exit 1

GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
HOLDER="nameplate-shape-gates"
LOG="docs/debug_shots/nameplate-shape/gates-run.log"
mkdir -p docs/debug_shots/nameplate-shape
: > "$LOG"

say() { echo "$@" | tee -a "$LOG"; }

say "[gates] $(date +%H:%M:%S) acquire headless"
cmd //c "$GATE acquire --holder $HOLDER --kind headless --hold 60 --timeout 900" 2>&1 | tee -a "$LOG"

say "[gates] $(date +%H:%M:%S) G165: ./gradlew cleanTest test（强制真跑测试）"
./gradlew cleanTest test --console=plain 2>&1 | tail -15 | tee -a "$LOG"
say "[gates] G165 test gradle exit=${PIPESTATUS[0]}"
python - <<'PY' 2>&1 | tee -a "$LOG"
import glob, xml.etree.ElementTree as ET
t=f=e=s=0; files=0
for p in glob.glob('build/test-results/test/*.xml'):
    r=ET.parse(p).getroot(); files+=1
    t+=int(r.get('tests',0)); f+=int(r.get('failures',0)); e+=int(r.get('errors',0)); s+=int(r.get('skipped',0))
print(f"[gates] G165 汇总：{files} 个 XML，tests={t} failures={f} errors={e} skipped={s}")
PY

say "[gates] $(date +%H:%M:%S) G165: ./gradlew build"
./gradlew build --console=plain 2>&1 | tail -12 | tee -a "$LOG"
say "[gates] G165 build gradle exit=${PIPESTATUS[0]}"

say "[gates] $(date +%H:%M:%S) G166: ./gradlew runGameTestServer"
./gradlew runGameTestServer --console=plain 2>&1 | tee -a "$LOG" | grep -ai "required tests\|BUILD SUCCESSFUL\|BUILD FAILED\|GAME TESTS COMPLETE" | tail -10
say "[gates] G166 exit=${PIPESTATUS[0]}"

say "[gates] $(date +%H:%M:%S) release headless"
cmd //c "$GATE release --holder $HOLDER --kind headless" 2>&1 | tee -a "$LOG"
say "[gates] $(date +%H:%M:%S) done"
