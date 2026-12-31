#!/usr/bin/env bash
# G165 (./gradlew build = compile + test) 与 G166 (runGameTestServer) 的取证脚本。
set -u
cd -- "$(dirname -- "$0")/.." || exit 1

LOG="docs/debug_shots/nameplate-shape/gates-run.log"
mkdir -p docs/debug_shots/nameplate-shape
: > "$LOG"

say() { echo "$@" | tee -a "$LOG"; }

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

say "[gates] $(date +%H:%M:%S) done"
