#!/usr/bin/env bash
# Item 218 云端判据：地图图层（王国色 / 联盟 / 战争）。
#
# 两条腿，缺一不可：
#   一、**日志对账**（tools/item218_layers.py 的判据 0）：渲染器重建疆域几何时打的
#       `[map-layer] mode=… groups=… colors=… wars=…` 诊断行。判联盟同色、异盟异色、
#       交战两侧不同色、战争色不借用联盟色。
#   二、**像素读数**（判据 1~5）：同机位三帧，在 A/B/C/D 各自疆域区域上采样平均色
#       （区域由场景脚本用 `/worldbox view picktest` 标定的屏幕↔世界仿射算出来）。
#       判据 6 是**对照**：把默认帧（= 改前产物，只有王国色）当联盟图层喂进去，必须判红。
#
# 阈值写死在工具里（SAME_MAX / DIFF_MIN），本脚本一个字不改、不放宽。
# 环境：VB_OUT_DIR（本次输出根）、VB_SHOT_DIR（截图落地目录，场景脚本的 $OUT）。
# 注意：截图的基准目录是 **VB_SHOT_DIR**，不是 VB_OUT_DIR（跟 item188 门禁同一个坑）。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item218-gate.txt"
: >"$OUT"
code=0
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
CALIB="$SHOTS/item218-calib.txt"
LOG_FILE="${VB_RUN_LOG:-build/visual-client.log}"

echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    python3 -m pip install --quiet --disable-pip-version-check numpy pillow >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

echo >>"$OUT"
echo "== 输入检查 ==" | tee -a "$OUT"
for file in 01-default.png 02-alliance.png 03-war.png; do
    if [ ! -f "$SHOTS/$file" ]; then
        echo "【红】缺 $SHOTS/$file" | tee -a "$OUT"
        code=1
    fi
done
# 校准文件是场景脚本落在同一个目录里的（$SHOTS/item218-calib.txt），路径别拼两遍。
if [ ! -f "$CALIB" ]; then
    echo "【红】缺 $CALIB（场景脚本没跑成，或 picktest 标定那一步没落文件）" | tee -a "$OUT"
    code=1
fi
if [ ! -f "$LOG_FILE" ]; then
    echo "【提示】没有客户端日志 $LOG_FILE —— 日志判据那一条会判红（缺读数不算通过）" | tee -a "$OUT"
    code=1
fi

echo >>"$OUT"
echo "== 判据：日志对账 + 像素采样 ==" | tee -a "$OUT"
python3 tools/item218_layers.py \
    --shots "$SHOTS" \
    --calib "$CALIB" \
    --log "$LOG_FILE" \
    --json "${VB_OUT_DIR}/item218-readings.json" \
    | tee -a "$OUT"
rc=${PIPESTATUS[0]}
echo >>"$OUT"
echo "  工具退出码 $rc" >>"$OUT"
if [ "$rc" -ne 0 ]; then
    code=1
fi

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 218 地图图层判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"