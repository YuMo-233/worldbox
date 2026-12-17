#!/usr/bin/env bash
# Item 372 P1 云端场景：复用 g104 的「两军交战」搭建与拍摄（setup + battle），
# 新增的只是把「扬尘/血迹」读数一起拍进同机位帧，交给 battle-dust-gate 判。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-battle-dust}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
mkdir -p "$OUT" "$SHOT_DIR"

python3 -m pip install --quiet --disable-pip-version-check numpy pillow
python3 -c 'import numpy, PIL.Image; print("numpy %s / PIL %s" % (numpy.__version__, PIL.__version__))' \
    || { echo "【失败】numpy/PIL 没装上，判据脚本读不了图" >&2; exit 9; }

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
echo "== 1) g104 战斗场景 setup + battle（近景同机位：干净帧 → 破城帧） =="
G104_SHOT_DIR="$SHOT_DIR" \
G104_LOG="${VB_RUN_LOG:-run/client.log}" \
python3 tools/g104_war_gates.py setup battle --port "${VB_PORT:-25599}" 2>&1 | tee "$OUT/g104-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo
echo "g104 setup+battle 耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "g104_exit=$RC"; } >>"$OUT/timing.txt"

echo
echo "== 2) 读数落档 =="
if [ -f "$SHOT_DIR/readings.json" ]; then
    cp "$SHOT_DIR/readings.json" "$OUT/readings.json"
fi
ls -1 "$SHOT_DIR" | head -60
exit 0
