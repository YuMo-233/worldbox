#!/usr/bin/env bash
# Item 225 云端判据：远景（沙盒俯视）能不能看出灾害痕迹（焦黑 / 病斑）。
#
# 读数全部来自 tools/item225_far.py（两张同机位 PNG 的 changed_ratio / mean_abs），**不看图**。
# 阈值写死在那支工具里（受灾区 0.35 / 8.0，对照区 0.10），本脚本只负责把几组配对喂进去、
# 汇总成 verdict，绝不按结果放宽阈值。
#
# **采样区不写死坐标**：客户端每帧把灾害圆盘投影成屏幕矩形打一行
#   [worldbox] [disaster-region] kind=fire center=wx,wz radius=r screen_rect=x,y,w,h 屏=WxH 模式=远景|近景
# 本脚本从 client log 抓每种灾最后一条的 screen_rect 当采样区。抓不到 → 判红（不许回退到猜的坐标）。
# 同一行还带「模式=远景|近景」，判据断言远景那张必须是「模式=远景」，防拿近景帧冒充。
#
# 读数分五类，缺一类判红：
#   零、远景模式 + 采样区：抓 [disaster-region] 行，断言 模式=远景，取 screen_rect 当采样区
#   一、噪声基线：每组灾前两帧（同状态连拍）
#   二、受灾区：火 / 瘟疫 的灾前 → 灾后（用程序给的 screen_rect）
#   三、对照：<br>
#       (a) 同一对帧里画面左上角那条没受灾的地面（局部对照）
#       (b) 一场**不放灾**、但等同样长的时间与加载的配对（时间对照）
#   四、改写读数：服务端回执里的「地表焦黑 / 地表病斑 / 植被枯死」格数（证明方块层真换了料）
set +e

mkdir -p "${VB_OUT_DIR}"
OUT="${VB_OUT_DIR}/item225-far-gate.txt"
: >"$OUT"
code=0
TOOL=tools/item225_far.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

# 对照区固定取画面左上角（世界锁死画布下抖动锚世界坐标、稳定；离画面中央的灾害圆盘 100+ 像素）。
CONTROL_BOX="2,2,14,14"

echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    python3 -m pip install --quiet --disable-pip-version-check 'numpy==2.5.5' 'pillow==13.0.0' >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

# 从场景当场落盘的 region-<kind>.txt 抓 [disaster-region] 行；没有才回退读日志 tail -1。
# 输出两行：BOX=<x,y,w,h> 和 MODE=<远景|近景>；抓不到输出空。
region_of() {  # region_of <kind>
    local kind="$1" line
    # 首选：场景在「相机已就位、区域刚设好」那一刻抓的 sidecar，矩形必然对应当前这一对。
    if [ -f "$SHOTS/region-${kind}.txt" ]; then
        line=$(cat "$SHOTS/region-${kind}.txt" 2>/dev/null | tail -1)
    fi
    # 回退：直接读日志（老场景没落盘 sidecar 时）。注意 tail -1 可能被下一对灾的错位投影污染。
    [ -n "$line" ] || line=$(grep -aoE "\[disaster-region\] kind=${kind} [^\"]*模式=[^ ]+" "$LOG" 2>/dev/null | tail -1)
    [ -n "$line" ] || { echo "BOX="; echo "MODE="; return 0; }
    local rect mode
    rect=$(printf '%s' "$line" | grep -oE 'screen_rect=[0-9]+,[0-9]+,[0-9]+,[0-9]+' | head -1 | cut -d= -f2)
    mode=$(printf '%s' "$line" | grep -oE '模式=[^ ]+' | head -1 | cut -d= -f2)
    echo "BOX=$rect"
    echo "MODE=$mode"
}

# judge <标签> <基准帧> <对照帧> <box> <expect>
judge() {
    local label="$1" before="$2" after="$3" box="$4" expect="$5"
    echo "--- $label ---" >>"$OUT"
    if [ -z "$box" ]; then
        echo "【红】$label 没量到采样区（缺 [disaster-region] 读数）" >>"$OUT"
        code=1
        return 0
    fi
    if [ ! -f "$SHOTS/$before" ] || [ ! -f "$SHOTS/$after" ]; then
        echo "【红】缺帧：$SHOTS/$before 或 $SHOTS/$after" >>"$OUT"
        code=1
        return 0
    fi
    python3 "$TOOL" "$SHOTS/$before" "$SHOTS/$after" \
        --label "$label" --box "$box" "$expect" >>"$OUT" 2>&1
    local rc=$?
    echo "  退出码 $rc" >>"$OUT"
    [ "$rc" -ne 0 ] && code=1
    return 0
}

# ---------------------------------------------------------------- 零、远景模式 + 采样区
echo "== 0/6 远景模式与采样区：读 [disaster-region] 行 ==" | tee -a "$OUT"
FIRE_REGION=$(region_of fire)
FIRE_BOX=$(printf '%s\n' "$FIRE_REGION" | sed -n 's/^BOX=//p')
FIRE_MODE=$(printf '%s\n' "$FIRE_REGION" | sed -n 's/^MODE=//p')
PLAGUE_REGION=$(region_of plague)
PLAGUE_BOX=$(printf '%s\n' "$PLAGUE_REGION" | sed -n 's/^BOX=//p')
PLAGUE_MODE=$(printf '%s\n' "$PLAGUE_REGION" | sed -n 's/^MODE=//p')

check_region() {  # check_region <标签> <box> <mode>
    local label="$1" box="$2" mode="$3"
    if [ -z "$box" ]; then
        echo "label=$label 采样区=缺（日志里没有 [disaster-region] 行） verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    echo "label=$label 采样区=$box 模式=$mode" >>"$OUT"
    if [ "$mode" != "远景" ]; then
        echo "  → 不是远景帧（模式=$mode，要求远景） verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    echo "  → 确认是远景帧、采样区由程序投影给出 verdict=PASS" >>"$OUT"
}
check_region "火-远景模式" "$FIRE_BOX" "$FIRE_MODE"
check_region "瘟疫-远景模式" "$PLAGUE_BOX" "$PLAGUE_MODE"

# 兼容：老场景没设 disaster-region 时（不该发生），受灾区框为空 → judge 会判红。
echo >>"$OUT"
echo "== 1/6 噪声基线：每组灾前两帧（同状态连拍，整幅） ==" | tee -a "$OUT"
judge "火-基线"   "01-fire-before.png"   "01-fire-before-dup.png"   "0,0,100,100" --expect-control
judge "瘟疫-基线" "02-plague-before.png" "02-plague-before-dup.png" "0,0,100,100" --expect-control

echo >>"$OUT"
echo "== 2/6 受灾区：灾前 → 灾后（火 / 瘟疫各一组，采样区=程序投影的 screen_rect） ==" | tee -a "$OUT"
judge "火-受灾区"   "01-fire-before.png"   "01-fire-after.png"   "$FIRE_BOX"   --expect-affected
judge "瘟疫-受灾区" "02-plague-before.png" "02-plague-after.png" "$PLAGUE_BOX" --expect-affected

echo >>"$OUT"
echo "== 3/6 局部对照：同一对帧里画面左上角的未受灾地面 ==" | tee -a "$OUT"
judge "火-左缘"   "01-fire-before.png"   "01-fire-after.png"   "$CONTROL_BOX" --expect-control
judge "瘟疫-左缘" "02-plague-before.png" "02-plague-after.png" "$CONTROL_BOX" --expect-control

echo >>"$OUT"
echo "== 4/6 时间对照：不放灾，只等同样长的时间与加载 ==" | tee -a "$OUT"
judge "时间对照" "04-control-before.png" "04-control-after.png" "$CONTROL_BOX" --expect-control

# ---------------------------------------------------------------- 五、改写读数（读日志，不读像素）
echo >>"$OUT"
echo "== 5/6 改写读数（读服务端回执，不读像素） ==" | tee -a "$OUT"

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
reading "瘟疫-枯死格" '植被枯死 [0-9]+ 格'  0

# ---------------------------------------------------------------- 六、刷新时序（证明「站在沙盘里实时看到」）
echo >>"$OUT"
echo "== 6/6 刷新时序：远景装饰层重算行必须落在「放灾之后、截图之前」，且期间没重新进沙盘 ==" | tee -a "$OUT"

# 依据：同一本 client.log 的行号单调递增。场景在每张 -after.png 之前把「此刻日志写到第几行」落进
# shot-<tag>.txt；这里要求存在一条 [far-override] 装饰层重算行，其行号 > 放灾命令那行、<= 截图行号，
# 且读数对得上（火看 COAL>0，瘟疫看 BLIGHT>0）。这样才能排除「刷新发生在放灾之前」与「截图之后才刷」
# 两种假绿；同时断言这段窗口里没有第二条 worldbox enter（即没靠退出重进把画面「刷」出来）。
shot_lines() {  # shot_lines <tag> → 截图那一刻日志已写到第几行
    sed -n 's/^lines=//p' "$SHOTS/shot-$1.txt" 2>/dev/null | head -1
}
line_no_of() {  # line_no_of <正则> → 日志里第一条匹配的行号（1 起）
    grep -anE -- "$1" "$LOG" 2>/dev/null | head -1 | cut -d: -f1
}
order_check() {  # order_check <标签> <放灾正则> <刷新正则> <截图tag>
    local label="$1" fire_re="$2" refresh_re="$3" tag="$4"
    local fire_line shot_line refresh_hit reenter
    fire_line=$(line_no_of "$fire_re")
    shot_line=$(shot_lines "$tag")
    if [ -z "$fire_line" ]; then
        echo "label=$label 放灾行=缺（日志里没有「$fire_re」） verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    if [ -z "$shot_line" ]; then
        echo "label=$label 截图行号=缺（缺 shot-$tag.txt） verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    refresh_hit=$(awk -v a="$fire_line" -v b="$shot_line" -v re="$refresh_re" \
        'NR>a && NR<=b && $0 ~ re {print NR; exit}' "$LOG" 2>/dev/null)
    reenter=$(awk -v a="$fire_line" -v b="$shot_line" \
        'NR>a && NR<=b && /worldbox enter/ {print NR; exit}' "$LOG" 2>/dev/null)
    if [ -z "$refresh_hit" ]; then
        echo "label=$label 放灾行=$fire_line 截图行=$shot_line 刷新行=缺" >>"$OUT"
        echo "  → 放灾到截图之间没有一条匹配「$refresh_re」的装饰层重算行 verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    if [ -n "$reenter" ]; then
        echo "label=$label 放灾行=$fire_line 截图行=$shot_line 刷新行=$refresh_hit" >>"$OUT"
        echo "  → 窗口内第 $reenter 行又进了一次沙盘（worldbox enter），不能证明是实时刷新 verdict=FAIL" >>"$OUT"
        code=1
        return 0
    fi
    echo "label=$label 放灾行=$fire_line 刷新行=$refresh_hit 截图行=$shot_line" >>"$OUT"
    echo "  → 刷新发生在放灾之后、截图之前，且未重新进沙盘 verdict=PASS" >>"$OUT"
}

order_check "火-刷新时序" '\[worldbox\] disaster fire:' \
    '装饰层重算：COAL=[1-9][0-9]* 列' "01-fire"
order_check "瘟疫-刷新时序" '\[worldbox\] disaster plague:' \
    '装饰层重算：COAL=[0-9]+ 列，BLIGHT=[1-9][0-9]* 列' "02-plague"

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
