#!/usr/bin/env bash
# Item 104 云端场景：G168–G172 五组 + 遮挡组，一个世界跑完。
#
# 全流程（进世界 → 冻时间 → setup three → setup go → 宣战 → sim tick → 冻速度 → 按机位拍）
# 都在 tools/g104_war_gates.py 里，它走的是和本机一样的 HTTP 口（/api/game/create、/api/screen/shot、
# /api/clientcommand、/api/call），只是客户端由云端 runner 的 gradlew runClient 起好。所以这里不重搭
# 一遍世界，只负责把图/读数指进 CI 输出目录、把跑批全文落档。
#
# 不改任何判据常量（SEA_LEVEL / 机位 / 阈值都在工具里）：只改 SHOT_DIR 与 LOG_PATH 两个落盘位置，
# 以及日志改指云端 runClient 的 console 日志（云端没有 run/logs/latest.log 时）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-war}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
mkdir -p "$OUT" "$SHOT_DIR"

python3 -m pip install --quiet --disable-pip-version-check numpy pillow
python3 -c 'import numpy, PIL.Image; print("numpy %s / PIL %s" % (numpy.__version__, PIL.__version__))' \
    || { echo "【失败】numpy/PIL 没装上，g104 工具读不了图" >&2; exit 9; }

echo "== 0) 客户端就位 =="
ok=0
for i in $(seq 1 90); do
    if vb_get /api/health 2>/dev/null | grep -q '"client":true'; then
        ok=1
        break
    fi
    sleep 5
done
if [ "$ok" != 1 ]; then
    echo "【失败】等不到客户端（/api/health client=true，450s）" >&2
    exit 8
fi
vb_get /api/health

START=$(date -u +%s)
echo
echo "== 1) g104 全量测（G168–G172 + 遮挡组） =="
G104_SHOT_DIR="$SHOT_DIR" \
G104_LOG="${VB_RUN_LOG:-run/client.log}" \
python3 tools/g104_war_gates.py all --port "${VB_PORT:-25599}" 2>&1 | tee "$OUT/g104-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo
echo "g104 全量测耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "g104_exit=$RC"; } >>"$OUT/timing.txt"

echo
echo "== 2) 读数落档 =="
ls -1 "$SHOT_DIR" | head -60
for f in "$SHOT_DIR"/readings.json; do
    [ -f "$f" ] && cp "$f" "$OUT/readings.json" && break
done
echo
echo "== 3) 图清单（判据在 war-gate.sh 读 readings.json 做） =="
find "$SHOT_DIR" -name '*.png' -printf '%p %s bytes\n' 2>/dev/null | head -80
exit 0
