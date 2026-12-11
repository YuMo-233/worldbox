#!/usr/bin/env bash
# Item 217 云端判据：三灾放完之后，受影响区域在画面上有没有「大面积变化」。
#
# 读数全部来自 tools/item217_disaster.py（两张同机位 PNG 的 changed_ratio / mean_abs），
# **不看图**。阈值写死在那支工具里（受影响区域 0.35 / 8.0，对照 0.05），本脚本只负责把几组
# 配对喂进去、汇总成 verdict，绝不按结果放宽阈值。
#
# 读数分三类，缺一类判红：
#   一、噪声基线：每组的灾前两帧（同状态连拍）—— 云端画面自己在飘多少
#   二、受灾区：每组的灾前 → 灾后 —— 本条要证明的东西
#   三、对照：<br>
#       (a) 同一对帧里画面左缘那条没受灾的地面（局部对照：证明变化只发生在受影响区域）
#       (b) 一场**不放灾**、但等同样长的时间与加载的配对（时间对照：证明不是「时间过去画面就会动」）
#
# 区域怎么定的（不是拍脑袋）：相机永远在目标城正南 50 格、离地 136 俯拍 55°，城的半径 40 格
# 受灾圆盘落在画面中央，横向约占 25%~75%、纵向约占 25%~80%。所以
#   受灾区 --frac 25,25,50,55
#   左缘   --frac  2,35,10,30   （离城心 90 格开外，肯定在圆盘外）
set +e

mkdir -p "${VB_OUT_DIR}"
OUT="${VB_OUT_DIR}/item217-gate.txt"
: >"$OUT"
code=0
TOOL=tools/item217_disaster.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"

AFFECTED_BOX="25,25,50,55"
CONTROL_BOX="2,35,10,30"

echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    python3 -m pip install --quiet --disable-pip-version-check 'numpy==2.5.5' 'pillow==13.0.0' >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

# judge <标签> <基准帧> <对照帧> <box> <expect>
judge() {
    local label="$1" before="$2" after="$3" box="$4" expect="$5"
    echo "--- $label ---" >>"$OUT"
    if [ ! -f "$SHOTS/$before" ] || [ ! -f "$SHOTS/$after" ]; then
        echo "【红】缺帧：$SHOTS/$before 或 $SHOTS/$after" >>"$OUT"
        code=1
        return 0
    fi
    python3 "$TOOL" "$SHOTS/$before" "$SHOTS/$after" \
        --label "$label" --frac "$box" "$expect" >>"$OUT" 2>&1
    local rc=$?
    echo "  退出码 $rc" >>"$OUT"
    [ "$rc" -ne 0 ] && code=1
    return 0
}

echo >>"$OUT"
echo "== 1/4 噪声基线：每组灾前两帧（同状态连拍，整幅） ==" | tee -a "$OUT"
judge "火-基线"   "01-fire-before.png"   "01-fire-before-dup.png"   "0,0,100,100" --expect-control
judge "瘟疫-基线" "02-plague-before.png" "02-plague-before-dup.png" "0,0,100,100" --expect-control
judge "地震-基线" "03-quake-before.png"  "03-quake-before-dup.png"  "0,0,100,100" --expect-control

echo >>"$OUT"
echo "== 2/4 受灾区：灾前 → 灾后（火 / 瘟疫 / 地震各一组） ==" | tee -a "$OUT"
judge "火-受灾区"   "01-fire-before.png"   "01-fire-after.png"   "$AFFECTED_BOX" --expect-affected
judge "瘟疫-受灾区" "02-plague-before.png" "02-plague-after.png" "$AFFECTED_BOX" --expect-affected
judge "地震-受灾区" "03-quake-before.png"  "03-quake-after.png"  "$AFFECTED_BOX" --expect-affected

echo >>"$OUT"
echo "== 3/4 局部对照：同一对帧里画面左缘的未受灾地面 ==" | tee -a "$OUT"
judge "火-左缘"   "01-fire-before.png"   "01-fire-after.png"   "$CONTROL_BOX" --expect-control
judge "瘟疫-左缘" "02-plague-before.png" "02-plague-after.png" "$CONTROL_BOX" --expect-control
judge "地震-左缘" "03-quake-before.png"  "03-quake-after.png"  "$CONTROL_BOX" --expect-control

echo >>"$OUT"
echo "== 4/4 时间对照：不放灾，只等同样长的时间与加载 ==" | tee -a "$OUT"
judge "时间对照" "04-control-before.png" "04-control-after.png" "$AFFECTED_BOX" --expect-control

# ---------------------------------------------------------------- 汇总
verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 217 灾害画面判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
