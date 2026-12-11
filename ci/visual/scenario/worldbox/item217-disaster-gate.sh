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
echo "== 1/5 噪声基线：每组灾前两帧（同状态连拍，整幅） ==" | tee -a "$OUT"
judge "火-基线"   "01-fire-before.png"   "01-fire-before-dup.png"   "0,0,100,100" --expect-control
judge "瘟疫-基线" "02-plague-before.png" "02-plague-before-dup.png" "0,0,100,100" --expect-control
judge "地震-基线" "03-quake-before.png"  "03-quake-before-dup.png"  "0,0,100,100" --expect-control

echo >>"$OUT"
echo "== 2/5 受灾区：灾前 → 灾后（火 / 瘟疫 / 地震各一组） ==" | tee -a "$OUT"
judge "火-受灾区"   "01-fire-before.png"   "01-fire-after.png"   "$AFFECTED_BOX" --expect-affected
judge "瘟疫-受灾区" "02-plague-before.png" "02-plague-after.png" "$AFFECTED_BOX" --expect-affected
judge "地震-受灾区" "03-quake-before.png"  "03-quake-after.png"  "$AFFECTED_BOX" --expect-affected

echo >>"$OUT"
echo "== 3/5 局部对照：同一对帧里画面左缘的未受灾地面 ==" | tee -a "$OUT"
judge "火-左缘"   "01-fire-before.png"   "01-fire-after.png"   "$CONTROL_BOX" --expect-control
judge "瘟疫-左缘" "02-plague-before.png" "02-plague-after.png" "$CONTROL_BOX" --expect-control
judge "地震-左缘" "03-quake-before.png"  "03-quake-after.png"  "$CONTROL_BOX" --expect-control

echo >>"$OUT"
echo "== 4/4 时间对照：不放灾，只等同样长的时间与加载 ==" | tee -a "$OUT"
judge "时间对照" "04-control-before.png" "04-control-after.png" "$AFFECTED_BOX" --expect-control

# ---------------------------------------------------------------- 五、改写读数（读日志，不读像素）
# 纯像素差不分辨「地震的建筑移除」和「地震的地形升降」——原版地震抬压地形本身就会动掉三四成像素
# （改前对照实测 0.4267，也过 0.35）。所以补一条**读数**：服务端回执里写明了这次到底换了多少格。
# 改前的实现没有这几句，日志里一条都 grep 不到 → 这一组必红。
echo >>"$OUT"
echo "== 5/5 改写读数（读服务端回执，不读像素） ==" | tee -a "$OUT"
LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

# 阈值：一次半径 40 的灾至少要在受影响区域改掉这么多格，否则算不上「成片」
MIN_BURNT_CELLS=1000
MIN_BLIGHT_CELLS=1000
MIN_REMOVED_BUILDINGS=100

# reading <标签> <正则> <下限>
reading() {
    local label="$1" pattern="$2" floor="$3" value
    value=$(grep -aoE -- "$pattern" "$LOG" 2>/dev/null | tail -1 | grep -oE '[0-9]+' | head -1)
    if [ -z "$value" ]; then
        echo "label=$label 读数=缺（日志里没有这句：改前的实现没有这段读数） 下限=$floor verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    local verdict=PASS
    if [ "$value" -lt "$floor" ]; then
        verdict=FAIL
        code=1
    fi
    echo "label=$label 读数=$value 下限=$floor verdict=$verdict" >>"$OUT"
}

reading "火-焦黑格"       '地表焦黑 [0-9]+ 格'      "$MIN_BURNT_CELLS"
reading "瘟疫-病斑格"     '地表病斑 [0-9]+ 格'      "$MIN_BLIGHT_CELLS"
reading "瘟疫-枯死格"     '植被枯死 [0-9]+ 格'      0
reading "地震-移除建筑格" '建筑移除 [0-9]+ 格'      "$MIN_REMOVED_BUILDINGS"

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
