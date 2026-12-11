#!/usr/bin/env bash
# Item 225 云端判据：远景（沙盒俯视）能不能看出灾害痕迹（焦黑 / 病斑）。
#
# 读数全部来自 tools/item225_far.py（两张同机位 PNG 的 changed_ratio / mean_abs），**不看图**。
# 阈值写死在那支工具里（受灾区 0.35 / 8.0，对照区 0.10），本脚本只负责把几组配对喂进去、
# 汇总成 verdict，绝不按结果放宽阈值。
#
# 读数分五类，缺一类判红：
#   零、远景模式：诊断行必须打出 [far-view] mode=ortho —— 证明这一帧确实是远景/正交，
#       不是拿近景帧冒充（本条要的是「远景能看出灾害」）。
#   一、噪声基线：每组灾前两帧（同状态连拍）—— 云端画面自己在飘多少
#   二、受灾区：火 / 瘟疫 的灾前 → 灾后 —— 本条要证明的东西
#   三、对照：<br>
#       (a) 同一对帧里画面左缘那条没受灾的地面（局部对照：证明变化只发生在受灾区）
#       (b) 一场**不放灾**、但等同样长的时间与加载的配对（时间对照）
#   四、改写读数：服务端回执里的「地表焦黑 / 地表病斑」格数（证明方块层真换了料）
#
# 区域怎么定的：远景相机在目标落点正上方、离地 430（正交视野半高≈255 格，纵向约 510 格），
# 半径 60 的灾变圆盘（直径 120 格 ≈ 113 屏幕像素）居中落在画面里。采样框紧贴圆盘（约 1.15 倍），
# 让圆盘占满采样框，不被框外的城市精灵 / 地形噪声稀释。
#   受灾区 --frac 42,36,16,28
#   左缘   --frac  2,2,14,14     （画面左上角开阔地，离圆盘 100+ 像素，肯定在圆盘外）
set +e

mkdir -p "${VB_OUT_DIR}"
OUT="${VB_OUT_DIR}/item225-far-gate.txt"
: >"$OUT"
code=0
TOOL=tools/item225_far.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

AFFECTED_BOX="42,36,16,28"
CONTROL_BOX="2,2,14,14"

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

# ---------------------------------------------------------------- 零、远景模式
# 判据要证明「这一帧确实是远景/正交」。诊断行由 SandboxPixelRenderer.logFarView 每 5 秒打一条：
#   [worldbox] [far-view] mode=ortho dist=<d> band=<档> vhh=<半高> orthoWeight=<w>
# 至少要有一条 mode=ortho（俯瞰/远景段）。一条都没有 → 判红（拿近景帧冒充远景）。
echo "== 0/5 远景模式：诊断行必须是 mode=ortho ==" | tee -a "$OUT"
far_view_line=$(grep -aoE '\[far-view\] mode=[a-z]+ dist=[-0-9.]+ band=[A-Z]+ vhh=[0-9.]+' "$LOG" 2>/dev/null | tail -1)
if [ -z "$far_view_line" ]; then
    echo "label=远景模式 读数=缺（日志里没有 [far-view] 诊断行） verdict=FAIL" >>"$OUT"
    code=1
else
    echo "label=远景模式 读数=$far_view_line" >>"$OUT"
    case "$far_view_line" in
        *"mode=ortho"*)
            echo "  → 确认是远景/正交帧 verdict=PASS" >>"$OUT" ;;
        *)
            echo "  → 不是正交远景帧（mode 不是 ortho） verdict=FAIL" >>"$OUT"
            code=1 ;;
    esac
fi

echo >>"$OUT"
echo "== 1/5 噪声基线：每组灾前两帧（同状态连拍，整幅） ==" | tee -a "$OUT"
judge "火-基线"   "01-fire-before.png"   "01-fire-before-dup.png"   "0,0,100,100" --expect-control
judge "瘟疫-基线" "02-plague-before.png" "02-plague-before-dup.png" "0,0,100,100" --expect-control

echo >>"$OUT"
echo "== 2/5 受灾区：灾前 → 灾后（火 / 瘟疫各一组） ==" | tee -a "$OUT"
judge "火-受灾区"   "01-fire-before.png"   "01-fire-after.png"   "$AFFECTED_BOX" --expect-affected
judge "瘟疫-受灾区" "02-plague-before.png" "02-plague-after.png" "$AFFECTED_BOX" --expect-affected

echo >>"$OUT"
echo "== 3/5 局部对照：同一对帧里画面左缘的未受灾地面 ==" | tee -a "$OUT"
judge "火-左缘"   "01-fire-before.png"   "01-fire-after.png"   "$CONTROL_BOX" --expect-control
judge "瘟疫-左缘" "02-plague-before.png" "02-plague-after.png" "$CONTROL_BOX" --expect-control

echo >>"$OUT"
echo "== 4/5 时间对照：不放灾，只等同样长的时间与加载 ==" | tee -a "$OUT"
judge "时间对照" "04-control-before.png" "04-control-after.png" "$AFFECTED_BOX" --expect-control

# ---------------------------------------------------------------- 五、改写读数（读日志，不读像素）
# 远景焦黑/病斑来自方块层换料（Item 217 的 coal_block / sculk）。服务端回执写明了换料格数；
# 改前的实现没有远景覆盖色、日志里也没有这几句 → 这一组必红。
echo >>"$OUT"
echo "== 5/5 改写读数（读服务端回执，不读像素） ==" | tee -a "$OUT"

MIN_BURNT_CELLS=1000
MIN_BLIGHT_CELLS=1000

reading() {
    local label="$1" pattern="$2" floor="$3" value
    value=$(grep -aoE -- "$pattern" "$LOG" 2>/dev/null | tail -1 | grep -oE '[0-9]+' | head -1)
    if [ -z "$value" ]; then
        echo "label=$label 读数=缺（日志里没有这句） 下限=$floor verdict=FAIL" >>"$OUT"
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

reading "火-焦黑格"   '地表焦黑 [0-9]+ 格'  "$MIN_BURNT_CELLS"
reading "瘟疫-病斑格" '地表病斑 [0-9]+ 格'  "$MIN_BLIGHT_CELLS"

# ---------------------------------------------------------------- 汇总
verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 225 远景灾害判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
