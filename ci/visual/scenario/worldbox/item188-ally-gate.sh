#!/usr/bin/env bash
# Item 188「同盟拼图」云端判据。判据常量一律不放宽（拼图带判定全在 tools/item188_ally_band.py）。
#
# 判什么：
#   ① 同盟帧的诊断行里，首都那块牌的盟友格数 ≥ 1（同盟确实成了、且盟友是真人玩家）；
#   ② 对照帧（结盟前，同一机位）同一块牌的盟友格数 = 0；
#   ③ 同一机位、同一世界时间：同盟帧 vs 对照帧，牌身下沿那排盟友格在设备像素上真的不同，
#      且差分幅度要明显大于「同一帧连拍两张」的噪声基线（tools/item188_ally_band.py）；
#   ④ 两张帧的相机读数必须一致（不然「同一机位」不成立，差分没有意义）。
# 截图窗口必须是 1536×864（否则小窗口下同名区域太小，量不动）。
set +e

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO" || exit 1

OUT="${VB_OUT_DIR:-build/item188-ally}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
DIAG_TSV="$SHOTS/item188-ally-diag.tsv"
REPORT="$OUT/item188-ally-gate.txt"
BAND_JSON="$OUT/item188-ally-band.json"

: >"$REPORT"
say() { printf '%s\n' "$*" | tee -a "$REPORT"; }

say "== Item 188 同盟拼图判据 == （shots=$SHOTS，tsv=$DIAG_TSV）"

# 截图必须都在（缺了就红）
MISS=0
for f in 01-solo-on 01-solo-dup 01-solo-off 02-ally-on 02-ally-dup 02-ally-off; do
    [ -f "$SHOTS/$f.png" ] || { MISS=1; say "【不达标】缺截图 $SHOTS/$f.png"; }
done
[ -f "$DIAG_TSV" ] || { MISS=1; say "【不达标】缺诊断行 $DIAG_TSV"; }
if [ "$MISS" = 1 ]; then
    say "verdict=RED"
    exit 1
fi

if [ "${VB_SKIP_PIP:-0}" != 1 ]; then
    python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' 2>/dev/null \
        || say "【警】装 pillow 没成功，裁图读数可能拿不到"
fi

PY_OUT=$(python3 - "$DIAG_TSV" "$SHOTS" "$BAND_JSON" "$REPO" <<'PY'
import json, re, subprocess, sys
from pathlib import Path

sys.stdout.reconfigure(errors="replace")
sys.stderr.reconfigure(errors="replace")

tsv, shots, band_json, repo = map(Path, sys.argv[1:5])
RECT_RE = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
MODE_RE = re.compile(r"模式 (\S+)")
CAM_RE = re.compile(r"相机 (-?\d+)/(-?\d+)/(-?\d+) 俯仰(-?\d+)° 偏航(-?\d+)°")
GUI_RE = re.compile(r"GUI×(\d+)")
DRAWN_RE = re.compile(r"本帧画\s*(\d+)\s*块")
CAP_RE = re.compile(r"首都牌面\s*(\S+)")
ALLY_RE = re.compile(r"盟友格\s*(.*)$")

def load_frames():
    out = {}
    for raw in tsv.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" not in raw:
            continue
        name, line = raw.split("\t", 1)
        out[name.strip()] = line.strip()
    return out

frames = load_frames()
fails = []
passes = []
notes = []

def ok(msg):
    passes.append(msg); print("【达标】" + msg, flush=True)

def bad(msg):
    fails.append(msg); print("【不达标】" + msg, flush=True)

def info(msg):
    notes.append(msg); print(msg, flush=True)

def parse(line):
    rec = {"rects": {}, "ally": {}, "cap": ""}
    for m in RECT_RE.finditer(line):
        rec["rects"][m.group(1)] = (m.group(2), int(m.group(3)), int(m.group(4)),
                                    int(m.group(5)), int(m.group(6)), bool(m.group(7)))
    seg = ALLY_RE.search(line)
    if seg:
        for i, v in re.findall(r"#(\d+)=(\d+)", seg.group(1)):
            rec["ally"][i] = int(v)
    m = CAP_RE.search(line)
    if m:
        rec["cap"] = m.group(1)
    return rec

solo_line = frames.get("01-solo")
ally_line = frames.get("02-ally")
if not solo_line:
    bad("缺 01-solo 的诊断行")
if not ally_line:
    bad("缺 02-ally 的诊断行")

solo = parse(solo_line) if solo_line else {"rects": {}, "ally": {}, "cap": ""}
ally = parse(ally_line) if ally_line else {"rects": {}, "ally": {}, "cap": ""}

def cap_index(rec):
    for i, r in rec["rects"].items():
        if r[5]:
            return i
    return ""

SI = cap_index(solo)
AI = cap_index(ally)
info("solo 诊断行：%s" % (solo_line[:700] if solo_line else "(无)"))
info("ally 诊断行：%s" % (ally_line[:700] if ally_line else "(无)"))
info("solo 首都牌 = 诊断下标 #%s，盟友格读数 = %s" % (SI, solo["ally"].get(SI, "（无）")))
info("ally 首都牌 = 诊断下标 #%s，盟友格读数 = %s" % (AI, ally["ally"].get(AI, "（无）")))

# ① 同盟帧：首都牌盟友格 ≥ 1
ally_n = ally["ally"].get(AI)
if isinstance(ally_n, int) and ally_n >= 1:
    ok("① 同盟帧 首都牌盟友格数 = %d ≥ 1" % ally_n)
else:
    bad("① 同盟帧 首都牌盟友格数 = %r（要 ≥ 1）" % ally_n)

# ② 对照帧：首都牌盟友格 = 0
solo_n = solo["ally"].get(SI)
if isinstance(solo_n, int) and solo_n == 0:
    ok("② 对照帧（结盟前） 首都牌盟友格数 = 0")
else:
    bad("② 对照帧（结盟前） 首都牌盟友格数 = %r（要 0）" % solo_n)

# ④ 同一机位：相机读数必须一致
cs = CAM_RE.search(solo_line or "")
ca = CAM_RE.search(ally_line or "")
if cs and ca and cs.groups() == ca.groups():
    ok("④ 两帧机位一致：相机 %s/%s/%s 俯仰%s° 偏航%s°" % cs.groups())
else:
    bad("④ 两帧机位不一致：solo=%s ally=%s" % (cs.groups() if cs else None, ca.groups() if ca else None))

# 截图尺寸必须是 1536×864
try:
    from PIL import Image
    sizes = set()
    for f in ["01-solo-on", "02-ally-on"]:
        with Image.open(shots / (f + ".png")) as im:
            sizes.add(im.size)
    info("截图尺寸：%s" % sorted(sizes))
    if sizes == {(1536, 864)}:
        ok("截图 1536×864（没有退化成小窗口）")
    else:
        bad("截图尺寸 %s ≠ 1536×864" % sorted(sizes))
except Exception as exc:  # 没有 pillow 时至少把异常说清楚
    bad("读截图尺寸失败：%s" % exc)

# ③ 像素差分 + 噪声基线
if AI and AI in ally["rects"]:
    _, bx, by, bw, bh, _ = ally["rects"][AI]
    gui = int((GUI_RE.search(ally_line or "") or [None, 1])[1]) if GUI_RE.search(ally_line or "") else 1
    count = int(ally_n) if isinstance(ally_n, int) and ally_n > 0 else 1
    cmd = [sys.executable, str(Path(repo) / "tools" / "item188_ally_band.py"),
           "--ally", str(shots / "02-ally-on.png"),
           "--solo", str(shots / "01-solo-on.png"),
           "--dup", str(shots / "02-ally-dup.png"),
           "--box", "%d,%d,%d,%d" % (bx, by, bw, bh),
           "--gui-scale", str(gui),
           "--count", str(count),
           "--json", "--require"]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    info("③ 拼图带差分命令：%s" % " ".join(cmd[1:]))
    info(proc.stdout.strip())
    if proc.stderr.strip():
        info(proc.stderr.strip())
    if proc.returncode == 0:
        ok("③ 同盟帧 vs 对照帧 拼图带差异达标，且高于连拍噪声基线（退出码 0）")
    else:
        bad("③ 拼图带差分不达标（tools/item188_ally_band.py 退出码 %d：2=缺图/带子太小，3=差异不够，4=噪声基线太高）"
            % proc.returncode)
    if proc.stdout.strip().startswith("{"):
        try:
            Path(band_json).write_text(proc.stdout.strip() + "\n", encoding="utf-8")
        except OSError as exc:
            info("写 $BAND_JSON 失败：%s" % exc)
else:
    bad("③ 找不到同盟帧的首都牌矩形，无法做像素差分")

# 旁证：labels off 两帧的同一区域应该几乎一样（没有牌，差分只该剩地形噪声）
try:
    from PIL import Image
    at = (int(x) for x in (0, 0, 1, 1))
    cmd = [sys.executable, str(Path(repo) / "tools" / "item188_ally_band.py"),
           "--ally", str(shots / "02-ally-off.png"),
           "--solo", str(shots / "01-solo-off.png"),
           "--box", "%d,%d,%d,%d" % (bx, by, bw, bh),
           "--gui-scale", str(gui),
           "--count", str(count),
           "--json"]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    for line in proc.stdout.splitlines():
        info("旁证（labels off，只读不算判）：%s" % line)
    del at
except Exception as exc:
    info("旁证（labels off）没跑成：%s" % exc)

print("")
if fails:
    print("verdict=RED")
else:
    print("verdict=GREEN")
sys.exit(1 if fails else 0)
PY
)
PY_RC=$?

printf '%s\n' "$PY_OUT" | tee -a "$REPORT"
echo "" | tee -a "$REPORT"
if [ "$PY_RC" = 0 ] && printf '%s' "$PY_OUT" | grep -q '^verdict=GREEN$'; then
    say "verdict=GREEN（判据脚本退出码 $PY_RC）"
    rc=0
else
    say "verdict=RED（判据脚本退出码 $PY_RC）"
    rc=1
fi

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "### Item 188 同盟拼图判据"; echo '```'; cat "$REPORT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
exit "$rc"
