#!/usr/bin/env bash
# Item 188「同盟拼图」云端判据。判据常量一律不放宽（像素判定全在 tools/item188_ally_band.py）。
#
# 判什么：
#   ① 同盟帧的诊断行里，首都那块牌的盟友格数 ≥ 1（同盟确实成了、且盟友是真人玩家）；
#   ② 对照帧（结盟前，同一机位）同一块牌的盟友格数 = 0；
#   ③ 渲染器报出来的**拼图格矩形**（诊断行「盟友格矩形 #i=x,y,w,h」，设备像素）必须
#      (a) 存在、(b) 整块落在那块牌的牌身矩形里（不允许再画到牌外）、(c) 与该牌几何反推的位置一致；
#   ④ 同盟帧 vs 对照帧，围着那条矩形量：变化像素占比 ≥ 0.35、平均绝对差 ≥ 8.0，
#      且远高于「同一帧连拍两张」的噪声基线（tools/item188_ally_band.py）；
#   ⑤ 两张帧的相机读数一致、牌身中心一致（不然「同一机位」不成立，差分没有意义）。
# 截图窗口必须是 1536×864（小窗口下格子只有几像素，量不动）。
#
# 旧产物（画在飘带下沿之外、诊断只报格数不报矩形）在这份判据下**必须判红**：
# 没有矩形读数 ⇒ ①b 红；退回量整块牌身 ⇒ 牌身内零差异 ⇒ ④ 红。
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

export PYTHONUTF8=1 PYTHONIOENCODING=utf-8
PY_OUT=$(python3 - "$DIAG_TSV" "$SHOTS" "$BAND_JSON" "$REPO" <<'PY'
import json, re, subprocess, sys
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

tsv, shots, band_json, repo = map(Path, sys.argv[1:5])
RECT_RE = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
CAM_RE = re.compile(r"相机 (-?\d+)/(-?\d+)/(-?\d+) 俯仰(-?\d+)° 偏航(-?\d+)°")
CAPS_RE = re.compile(r"首都牌面\s+([^，]*)")
# 诊断行末尾两段：「盟友格 #0=0 #1=0」「盟友格矩形 #1=813,501,13,13」。
# 两段都用「取到下一个全角逗号为止」切，别用 `盟友格\s*(.*)$`——那会把后面矩形的
# `#1=813` 也当成格数（旧判据差点踩这个坑）。
ALLY_RE = re.compile(r"盟友格\s+([^，]*)")
ALLY_RECT_RE = re.compile(r"盟友格矩形\s+([^，]*)")

PLATE_H = 20.0     # NameplateLayout.PLATE_HEIGHT_PIXELS（牌高恒定 → 牌面像素 ↔ 设备像素的唯一桥）
ALLY_CELL = 11.0   # NameplateLayout.ALLY_CELL_PIXELS
ALLY_TOP = -5.0    # NameplateLayout.ALLY_STRIP_TOP_PIXELS（格子顶沿，牌面像素、相对牌中心）
ALLY_SIZE = 10.0   # NameplateLayout.ALLY_CELL_SIZE_PIXELS
ALLY_RIGHT_INSET = 12.0  # NameplateTextLayout.ALLY_STRIP_RIGHT_EDGE（TIP + RIGHT_PAD）

def load_frames():
    out = {}
    for raw in tsv.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" not in raw:
            continue
        name, line = raw.split("\t", 1)
        out[name.strip()] = line.strip()
    return out

def seg(regex, line):
    m = regex.search(line or "")
    return m.group(1).strip() if m else ""

def parse_rects(line):
    rec = {}
    for m in RECT_RE.finditer(line or ""):
        rec[m.group(1)] = (m.group(2), int(m.group(3)), int(m.group(4)),
                           int(m.group(5)), int(m.group(6)), bool(m.group(7)))
    return rec

def parse_counts(line):
    return {i: int(v) for i, v in re.findall(r"#(\d+)=(\d+)", seg(ALLY_RE, line))}

def parse_ally_rects(line):
    rec = {}
    for i, x, y, w, h in re.findall(r"#(\d+)=(-?\d+),(-?\d+),(\d+),(\d+)", seg(ALLY_RECT_RE, line)):
        rec[i] = (int(x), int(y), int(w), int(h))
    return rec

def cap_index(rects):
    for i, r in rects.items():
        if r[5]:
            return i
    return ""

def predict(plate, cells):
    """按渲染器那套几何从牌身矩形反推格子矩形（设备像素角点），用于核对诊断读数。"""
    x, y, w, h = plate
    u = h / PLATE_H
    face = w / u
    cx = x + w / 2.0
    cy = y + h / 2.0
    right = face / 2.0 - ALLY_RIGHT_INSET
    return (cx + (right - cells * ALLY_CELL) * u, cy + ALLY_TOP * u,
            cx + (right - 1.0) * u, cy + (ALLY_TOP + ALLY_SIZE) * u)

frames = load_frames()
fails = []
passes = []
notes = []
cell_inside = False
center_ok = False
diff_ok = False

def ok(msg):
    passes.append(msg); print("【达标】" + msg, flush=True)

def bad(msg):
    fails.append(msg); print("【不达标】" + msg, flush=True)

def info(msg):
    notes.append(msg); print(msg, flush=True)

solo_line = frames.get("01-solo")
ally_line = frames.get("02-ally")
if not solo_line:
    bad("缺 01-solo 的诊断行")
if not ally_line:
    bad("缺 02-ally 的诊断行")

solo_rects = parse_rects(solo_line)
ally_rects = parse_rects(ally_line)
solo_n = parse_counts(solo_line)
ally_n = parse_counts(ally_line)
solo_ally_rect = parse_ally_rects(solo_line)
ally_ally_rect = parse_ally_rects(ally_line)

SI = cap_index(solo_rects)
AI = cap_index(ally_rects)
info("solo 诊断行：%s" % (solo_line[:900] if solo_line else "(无)"))
info("ally 诊断行：%s" % (ally_line[:900] if ally_line else "(无)"))
info("solo 首都牌 = 诊断下标 #%s，盟友格读数 = %s，盟友格矩形 = %s"
     % (SI, solo_n.get(SI, "（无）"), solo_ally_rect.get(SI, "（无）")))
info("ally 首都牌 = 诊断下标 #%s，盟友格读数 = %s，盟友格矩形 = %s"
     % (AI, ally_n.get(AI, "（无）"), ally_ally_rect.get(AI, "（无）")))

# ① 同盟帧：首都牌盟友格 ≥ 1
ally_count = ally_n.get(AI)
if isinstance(ally_count, int) and ally_count >= 1:
    ok("① 同盟帧 首都牌盟友格数 = %d ≥ 1" % ally_count)
else:
    bad("① 同盟帧 首都牌盟友格数 = %r（要 ≥ 1）" % ally_count)

# ② 对照帧：首都牌盟友格 = 0
solo_count = solo_n.get(SI)
if isinstance(solo_count, int) and solo_count == 0:
    ok("② 对照帧（结盟前） 首都牌盟友格数 = 0")
else:
    bad("② 对照帧（结盟前） 首都牌盟友格数 = %r（要 0）" % solo_count)

# ④ 同一机位：相机读数必须一致
cs = CAM_RE.search(solo_line or "")
ca = CAM_RE.search(ally_line or "")
if cs and ca and cs.groups() == ca.groups():
    ok("④ 两帧机位一致：相机 %s/%s/%s 俯仰%s° 偏航%s°" % cs.groups())
else:
    bad("④ 两帧机位不一致：solo=%s ally=%s" % (cs.groups() if cs else None, ca.groups() if ca else None))

# ⑤ 牌身中心一致（牌面按拼图带宽对称加宽，中心不许动；动了说明这个矩形在两张图上指的不是同一块地方）
try:
    _, sx, sy, sw, sh, _ = solo_rects[SI]
    _, ax, ay, aw, ah, _ = ally_rects[AI]
    dcx = abs((sx + sw / 2.0) - (ax + aw / 2.0))
    dcy = abs((sy + sh / 2.0) - (ay + ah / 2.0))
    center_ok = dcx <= 2 and dcy <= 1
    if center_ok:
        ok("⑤ 两帧牌身中心一致（Δ中心 %.1f/%.1f px ≤ 2/1；solo %dx%d → ally %dx%d，加宽 %d px）"
           % (dcx, dcy, sw, sh, aw, ah, aw - sw))
    else:
        bad("⑤ 两帧牌身中心不一致：Δ中心 %.1f/%.1f px（solo %d,%d %dx%d → ally %d,%d %dx%d）"
            % (dcx, dcy, sx, sy, sw, sh, ax, ay, aw, ah))
except (KeyError, TypeError):
    bad("⑤ 取不到两帧的牌身矩形（诊断行没给 `首都牌面` 或牌面段）")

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

# ③ 拼图格矩形：必须在、必须落在牌身里、必须与几何反推一致
rect = ally_ally_rect.get(AI)
plate = ally_rects.get(AI)
band_json_written = False
if not plate:
    bad("③ 同盟帧没有首都牌的牌身矩形，量不了")
elif not rect:
    bad("③ 诊断行没有「盟友格矩形 #%s=…」读数（旧产物只报格数）——退回量整块牌身，牌身里必然没变化" % AI)
    rect = (plate[1], plate[2], plate[3], plate[4])
else:
    ok("③a 诊断行给出盟友格矩形 #%s=%d,%d,%d,%d（设备像素）" % ((AI,) + rect))
    inside = (rect[0] >= plate[1] - 1 and rect[1] >= plate[2] - 1
              and rect[0] + rect[2] <= plate[1] + plate[3] + 1
              and rect[1] + rect[3] <= plate[2] + plate[4] + 1)
    cell_inside = inside
    if inside:
        ok("③b 拼图格整块落在牌身里（格 %d,%d,%d,%d ⊂ 牌 %d,%d,%dx%d）"
           % (rect + (plate[1], plate[2], plate[3], plate[4])))
    else:
        bad("③b 拼图格跑到牌身外了（格 %d,%d,%d,%d，牌 %d,%d,%dx%d）"
            % (rect + (plate[1], plate[2], plate[3], plate[4])))

# ④b 像素差分 + 噪声基线（围着③那个矩形量，不靠公式猜位置）
if rect and plate:
    cmd = [sys.executable, str(repo / "tools" / "item188_ally_band.py"),
           "--ally", str(shots / "02-ally-on.png"),
           "--solo", str(shots / "01-solo-on.png"),
           "--dup", str(shots / "02-ally-dup.png"),
           "--rect", "%d,%d,%d,%d" % rect,
           "--plate", "%d,%d,%d,%d" % (plate[1], plate[2], plate[3], plate[4]),
           "--cells", str(ally_count if isinstance(ally_count, int) and ally_count > 0 else 1)]
    if ally_ally_rect.get(AI):
        px0, py0, px1, py1 = predict((plate[1], plate[2], plate[3], plate[4]), ally_count or 1)
        cmd += ["--predicted", "%d,%d,%d,%d" % (round(px0), round(py0), round(px1 - px0), round(py1 - py0))]
    cmd += ["--json", "--require"]
    proc = subprocess.run([str(c) for c in cmd], capture_output=True, text=True)
    info("④b 拼图格差分命令：%s" % " ".join([str(c) for c in cmd[1:]]))
    info(proc.stdout.strip()[:4000])
    if proc.stderr.strip():
        info(proc.stderr.strip()[:2000])
    if proc.returncode == 0:
        diff_ok = True
        ok("④b 同盟帧 vs 对照帧 拼图格差异达标（≥0.35 / ≥8.0），且高于连拍噪声基线（退出码 0）")
    else:
        bad("④b 拼图格差分不达标（tools/item188_ally_band.py 退出码 %d：2=缺图/矩形太小，"
            "3=差异不够，4=噪声基线太高，5=格子画到牌外，6=诊断矩形与几何对不上）" % proc.returncode)
    if proc.stdout.strip().startswith("{"):
        try:
            band_json.write_text(proc.stdout.strip() + "\n", encoding="utf-8")
            band_json_written = True
        except OSError as exc:
            info("写 %s 失败：%s" % (band_json, exc))

# 旁证：labels off 两帧的同一矩形应该几乎一样（没有牌，差分只该剩地形噪声）
if rect and plate:
    cmd = [sys.executable, str(repo / "tools" / "item188_ally_band.py"),
           "--ally", str(shots / "02-ally-off.png"),
           "--solo", str(shots / "01-solo-off.png"),
           "--rect", "%d,%d,%d,%d" % rect,
           "--plate", "%d,%d,%d,%d" % (plate[1], plate[2], plate[3], plate[4]),
           "--cells", "1", "--json"]
    proc = subprocess.run([str(c) for c in cmd], capture_output=True, text=True)
    for line in proc.stdout.splitlines():
        if '"cell_vs_solo"' in line or '"changed_ratio"' in line or '"mean_abs"' in line:
            info("旁证（labels off，只读不算判）：%s" % line.strip())

print("")
flags = {
    "①同盟格数≥1": isinstance(ally_count, int) and ally_count >= 1,
    "②对照格数=0": isinstance(solo_count, int) and solo_count == 0,
    "③a有格矩形读数": bool(ally_ally_rect.get(AI)),
    "③b格在牌身内": bool(cell_inside),
    "④机位一致": bool(cs and ca and cs.groups() == ca.groups()),
    "⑤牌身中心一致": bool(center_ok),
    "④b像素差分": bool(diff_ok),
}
print("断言：" + " ".join("%s=%s" % (k, "✓" if v else "✗") for k, v in flags.items()))
print("verdict=%s" % ("RED" if fails else "GREEN"))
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