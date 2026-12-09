#!/usr/bin/env bash
# item 188 云端判据：名牌头像（皮肤头 + 皇冠角标）/ 军旗 / 距离淡出（近·中·远三档）/ 沙盘不衰减。
#
# 判据分两条腿，缺一不可：
#   一、**诊断行对账**（tools/item188_diag_readings.py）：每帧的「本帧最虚」必须等于
#       按 `worldbox-common.toml` 三项配置 + 正交权重算出来的 alpha。这条证明衰减公式
#       真的进了渲染路径，且沙盘（正交）段恒 1.00 —— 主人口径「沙盘不做透明度衰减」。
#   二、**像素读数**（tools/item188_plate_readings.py）：拿场景脚本落到 tsv 里的
#       `牌面 #i 城|军 左/上 宽x高〔首〕` 矩形当 `--box`，在框内就地量那块牌：
#       头像区眼白像素（皮肤头硬判据）/ 皇冠角金色 / 军旗红与旗杆 / 整牌对比度。
#       用矩形裁是必须的：沙盘俯瞰帧里十几块牌会连成一片，全局连通块分不出谁是谁。
#
# 帧与判据（场景脚本 item188-nameplate.sh 出的图）：
#   01-near     41 格：首都牌 头 + 皇冠 + 单行王国色文字（硬）
#   02-closeup  26 格：首都牌 头 + 皇冠 + 放大特写 PNG（硬；特写图进 artifact）
#   03-mid      139 格：中途档 alpha≈0.40（透明度靠诊断对账，像素只出读数）
#   04-far      265 格：最虚档 alpha=0.25，牌还在（诊断对账 + 对比度旁证）
#   05-ortho    沙盘俯瞰：alpha 恒 1.00（诊断对账）+ 首都头/皇冠、军牌军旗（硬）
#   普通城牌只出读数：`icons/city.png` 自己是多色图标，眼白判据对它不稳，不当判据。
#
# 环境：VB_OUT_DIR（本次运行的输出根）、VB_SHOT_DIR（截图落地目录，场景脚本的 $OUT）、
#       GITHUB_STEP_SUMMARY（可选）。
# 注意：截图的基准目录是 **VB_SHOT_DIR**（云端 = `${VB_OUT_DIR}/shots`），
# 不是 VB_OUT_DIR —— 场景脚本按 `OUT="${VB_SHOT_DIR:-…}"` 落图，判据找错一层就全红（已踩过）。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item188-gate.txt"
: >"$OUT"
code=0
READINGS=tools/item188_plate_readings.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
DIAG_TSV="${SHOTS}/item188-diag.tsv"

echo "== 装判据依赖（numpy / pillow / scipy） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    # 本机冒烟用：跳过装包（判据工具按 VB_LIB_DIR 里的现成依赖跑）。
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    python3 -m pip install --quiet --disable-pip-version-check \
        'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

# ---------------------------------------------------------------- 一、诊断行对账
echo "== 1/4 距离淡出对账（读诊断行，不读像素） ==" | tee -a "$OUT"
if [ ! -f "$DIAG_TSV" ]; then
    echo "【红】没有 $DIAG_TSV（场景脚本没跑？）" | tee -a "$OUT"
    code=1
else
    python3 tools/item188_diag_readings.py --tsv "$DIAG_TSV" \
        --near 60 --far 160 --min-alpha 0.25 --tolerance 0.02 >>"$OUT" 2>&1
    rc=$?
    echo "  对账退出码 $rc" >>"$OUT"
    [ "$rc" -ne 0 ] && code=1
fi

# ---------------------------------------------------------------- 二、从 tsv 里取牌面矩形
box() {  # box <帧名> <城|军> <首|普通> → 打印 "x,y,w,h"；找不到退出 1
    python3 - "$DIAG_TSV" "$1" "$2" "$3" <<'PY'
import re, sys
path, frame, kind, cap = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
pat = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError:
    sys.exit(1)
best = None
for line in lines:
    name, _, diag = line.partition("\t")
    if name != frame:
        continue
    for m in pat.finditer(diag):
        if m.group(2) != kind:
            continue
        if (cap == "首") != bool(m.group(7)):
            continue
        # 同帧同类型可能出多块（如 02-closeup 里远/近两块首都牌）：取**面积最大**那块，
        # 近的那块才是带可见头像的牌，小块是远景缩放后的同名牌。
        w, h = int(m.group(5)), int(m.group(6))
        if best is None or w * h > best[0]:
            best = (w * h, "%s,%s,%s,%s" % (m.group(3), m.group(4), w, h))
if best is None:
    sys.exit(1)
print(best[1])
PY
}

gui_scale() {  # gui_scale <帧名> → 打印诊断行里的 `GUI×N`；读不到回 1（按 1 倍算）
    python3 - "$DIAG_TSV" "$1" <<'PY'
import re, sys
path, frame = sys.argv[1], sys.argv[2]
pat = re.compile(r"GUI×(\d+)")
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError:
    sys.exit(1)
for line in lines:
    name, _, diag = line.partition("\t")
    if name != frame:
        continue
    m = pat.search(diag)
    # 读不到 GUI×N 就按 1 倍算：回空串会让 --gui-scale "" 撞 argparse 直接判红，
    # 那时丢的是像素读数，而不是这一帧真的有问题。
    print(m.group(1) if m else 1)
    sys.exit(0)
sys.exit(1)
PY
}

judge() {  # judge <标签> <帧名> <box 或 -> [读数工具参数...]
    local label="$1" frame="$2" b="$3"; shift 3
    local on="${SHOTS}/${frame}-on.png" off="${SHOTS}/${frame}-off.png"
    echo "--- $label（$frame）---" >>"$OUT"
    if [ ! -f "$on" ] || [ ! -f "$off" ]; then
        echo "【红】缺对照组 ${frame}-on.png / -off.png" >>"$OUT"
        code=1
        return
    fi
    local args=()
    local gs
    gs=$(gui_scale "$frame")
    if [ -n "$b" ]; then
        args+=(--box "$b")
        args+=(--gui-scale "$gs")
        echo "  牌面矩形（诊断行的 GUI 像素）：$b　GUI×$gs" >>"$OUT"
    else
        # 只有改前分支（item 184 的代码）会走到这里：那版的诊断行没有「首」标记，拿不到首都矩形。
        # 退回全局认牌只出读数，不判红——改前本就该红的是头像/皇冠/军旗那几条，
        # 少一条对账信息不该把整张改前截图的像素读数一起抹掉。
        echo "【警告】诊断行里没有这块牌，退回全局认牌（只出读数，不判红）" >>"$OUT"
    fi
    python3 "$READINGS" "$on" --off "$off" "${args[@]}" "$@" >>"$OUT" 2>&1
    local rc=$?
    echo "  退出码 $rc" >>"$OUT"
    [ "$rc" -ne 0 ] && code=1
    return 0
}

echo >>"$OUT"
echo "== 2/4 近景三档 + 放大特写 ==" | tee -a "$OUT"

CAP1=$(box 01-near 城 首)
judge "首都牌：皮肤头 + 皇冠角标 + 单行王国色文字" 01-near "$CAP1" \
    --require --require-line --require-kingdom --require-avatar --require-crown

CAP2=$(box 02-closeup 城 首)
judge "放大特写：皮肤头 + 皇冠角标" 02-closeup "$CAP2" \
    --require --require-avatar --require-crown \
    --zoom-out "${VB_OUT_DIR}/02-closeup-macro.png" --zoom 6

CAP3=$(box 03-mid 城 首)
judge "中途档（139 格）：只出读数，alpha 由诊断对账" 03-mid "$CAP3"

CAP4=$(box 04-far 城 首)
judge "最虚档（265 格）：牌还在，读数应明显变淡" 04-far "$CAP4"

echo >>"$OUT"
echo "== 3/4 沙盘俯瞰：不衰减 + 军牌军旗 ==" | tee -a "$OUT"

CAP5=$(box 05-ortho 城 首)
judge "沙盘首都牌：皮肤头 + 皇冠（alpha 1.00）" 05-ortho "$CAP5" \
    --require-avatar --require-crown

ARMY5=$(box 05-ortho 军 普通)
judge "沙盘军牌：头右侧军旗" 05-ortho "$ARMY5" --require-flag

NORMAL5=$(box 05-ortho 城 普通)
judge "普通城牌：只出读数（city.png 自身多色，眼白判据不作数）" 05-ortho "$NORMAL5"

# ---------------------------------------------------------------- 三、像素旁证：整块牌一起淡
echo >>"$OUT"
echo "== 4/4 整块牌一起淡：同机位对比度（01 → 03 → 04 应单调下降） ==" | tee -a "$OUT"
FADE_TXT="${VB_OUT_DIR}/item188-fade.txt"
python3 - "$SHOTS" >"$FADE_TXT" 2>&1 <<'PY'
import json, os, re, subprocess, sys
out = sys.argv[1]
pat = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
box_file = os.path.join(out, "item188-diag.tsv")
rows = {}
for frame in ("01-near", "03-mid", "04-far"):
    on = os.path.join(out, f"{frame}-on.png")
    off = os.path.join(out, f"{frame}-off.png")
    if not (os.path.exists(on) and os.path.exists(off)):
        print(f"【红】{frame}：缺对照组")
        rows[frame] = None
        continue
    box = None
    gs = 1
    try:
        for line in open(box_file, encoding="utf-8", errors="replace"):
            name, _, diag = line.rstrip("\n").partition("\t")
            if name != frame:
                continue
            cand = [m for m in pat.finditer(diag) if m.group(2) == "城" and m.group(7)]
            if cand:
                m = max(cand, key=lambda x: int(x.group(5)) * int(x.group(6)))
                box = "%s,%s,%s,%s" % (m.group(3), m.group(4), m.group(5), m.group(6))
            gm = re.search(r"GUI×(\d+)", diag)
            if gm:
                gs = int(gm.group(1))
            break
    except OSError:
        pass
    cmd = [sys.executable, "tools/item188_plate_readings.py", on, "--off", off, "--json"]
    if box:
        cmd += ["--box", box, "--gui-scale", str(gs)]
    res = subprocess.run(cmd, capture_output=True, text=True)
    try:
        data = json.loads(res.stdout.strip().splitlines()[-1])
        top = (data.get("top_plate") or {}).get("fade_mean")
    except Exception:
        top = None
    rows[frame] = top
    print(f"  {frame}: 首都牌平均差分={top}（矩形 {box}）")
near, mid, far = rows.get("01-near"), rows.get("03-mid"), rows.get("04-far")
bad = []
if near is None or mid is None or far is None:
    bad.append("有帧没读出对比度")
else:
    if not (mid <= near * 0.75):
        bad.append(f"中途档没变淡：{mid} 高于 {near} 的 75%（{near * 0.75:.2f}）")
    if not (far <= near * 0.5):
        bad.append(f"远景档没明显变淡：{far} 高于 {near} 的 50%（{near * 0.5:.2f}）")
if bad:
    print("【红】整块牌淡出旁证不成立：" + "；".join(bad))
    sys.exit(1)
print(f"【绿】整块牌一起淡：对比度 {near} → {mid} → {far}")
PY
fade_rc=$?
tee -a "$OUT" <"$FADE_TXT"
echo "  旁证退出码 $fade_rc" >>"$OUT"
[ "$fade_rc" -ne 0 ] && code=1

# ---------------------------------------------------------------- 汇总
verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 188 名牌头像 + 距离淡出判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"