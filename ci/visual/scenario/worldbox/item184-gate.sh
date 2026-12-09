#!/usr/bin/env bash
# worldbox 专属判据入口：Item 184 飘带名牌（云端拍图门禁）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
#
# 与 g167-gate.sh 不同：本门禁**要判红绿**——三张透视干净帧任一不成立就 exit 1。
# 判据（照 WorldBox 原作重做后的形状）：
#   1. 认得牌：差分块 w∈[40,400]、h∈[14,80] 设备像素（飘带牌高固定 20 牌面像素，
#      参考距离处 ≈25 设备像素；矩形/胶囊时代的 w≥100、h≥28 口径已经过期）。
#   2. 单行：牌框内饱和像素只有一个行段（城名 + 人口同行；原来「城名 / 兵力」两行已删）。
#   3. 文字色 = 王国色：占比最高的文字色 spread=max(RGB)-min(RGB) >= 50（不是近白/近灰）。
# 02 正交 / 09 贴地只出读数不判红绿（软件渲染 + 俯视遮挡下的形状不可靠，见 GATES G258）。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

OUT="${VB_OUT_DIR}/item184-gate.txt"
: >"$OUT"
code=0
judge() {
    local name="$1" on="$2" off="$3"
    {
        echo "== $name =="
    } >>"$OUT"
    if [ ! -f "$on" ] || [ ! -f "$off" ]; then
        echo "【红】缺对照组：$on / $off" >>"$OUT"
        code=1
        return
    fi
    python3 tools/item184_plate_readings.py "$on" --off "$off" --require >>"$OUT" 2>&1
    local gate=$?
    echo "-> $name 退出码=$gate" >>"$OUT"
    [ "$gate" -eq 0 ] || code=1
}

# 像素级门禁只认透视干净帧（01 / 05 / 06），理由见 GATES G258。
judge "01-透视" "${VB_SHOT_DIR}/01-city-and-army-perspective-clean.png" \
      "${VB_SHOT_DIR}/01-city-and-army-perspective-clean-labels-off.png"
judge "05-透视重拍" "${VB_SHOT_DIR}/05-perspective-rewarm-clean.png" \
      "${VB_SHOT_DIR}/05-perspective-rewarm-clean-labels-off.png"
judge "06-透视关像素风" "${VB_SHOT_DIR}/06-perspective-pixeloff-clean.png" \
      "${VB_SHOT_DIR}/06-perspective-pixeloff-clean-labels-off.png"

# 只出读数，不判红绿。
for frame in 02-city-and-army-ortho-clean 09-perspective-groundlevel-clean; do
    on="${VB_SHOT_DIR}/${frame}.png"
    off="${VB_SHOT_DIR}/${frame}-labels-off.png"
    echo "== ${frame}（只出读数） ==" >>"$OUT"
    if [ -f "$on" ] && [ -f "$off" ]; then
        python3 tools/item184_plate_readings.py "$on" --off "$off" >>"$OUT" 2>&1
    else
        echo "缺图，跳过" >>"$OUT"
    fi
done

{
    echo "### Item 184 飘带名牌判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo
    echo "verdict=$([ "$code" -eq 0 ] && echo GREEN || echo RED)"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"
cat "$OUT"
echo "item184 退出码=$code"
exit "$code"
