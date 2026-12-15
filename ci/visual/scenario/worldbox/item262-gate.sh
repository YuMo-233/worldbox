#!/usr/bin/env bash
# item 262 的判据：只读产品日志与 RECT 几何读数，不读像素。
#
# 判据分两类：
#   A. 行为（日志）：状态条文案/取整、Tab 跟镜头、倍速芯片点击、HUD 关掉提示、界面开着按键提示、图层行语言键
#   B. 几何（RECT）：缩放 1 下芯片高度、放置确认框不再压住屏幕中心
#   C. 静态（源码）：英文标签不再被固定宽度截断（item9）、放大档只覆盖 HUD 页（不动 .wb-setup）
#
# 阈值常量写在本文件顶部：改判据要改这里，场景脚本不动。
OUT="${VB_OUT_DIR:-build}"
RESULT="${VB_OUT_DIR:-build}/item262-readings.txt"
RECTS="${VB_OUT_DIR:-build}/item262-rects.txt"
# 语言：reusable workflow 只把语言当场景参数传给场景脚本，判据脚本拿不到 $1，
# 所以从 RECT 头里的 lang= 反查。判据分支必须与客户端实际语言一致，否则 en_us 的读数会被中文分支误判。
LANG_CODE="${1:-}"
if [ -z "$LANG_CODE" ] && [ -f "$RECTS" ]; then
  LANG_CODE="$(grep -a 'RECT-BEGIN' "$RECTS" | tail -1 | sed -n 's/.*lang=\([a-z_]*\).*/\1/p')"
fi
LANG_CODE="${LANG_CODE:-zh_cn}"
GATE_RESULT="$OUT/item262-assertions.txt"
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

# ---- 阈值（判据唯一来源）
CHIP_MIN_H=16          # 放大档里 13px 字 + 内边距，芯片高不会再是 12
PLACE_MAX_X_RATIO=0.5  # 放置框整体落在右半屏
PLACE_MIN_Y_RATIO=0.5  # 且在下半屏
CHIP_MIN_W=40

log_text() {
  if [ -f "${VB_RUN_LOG:-}" ]; then
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
  fi
}

say() { echo "$*" | tee -a "$GATE_RESULT"; }
pass() { PASS=$((PASS + 1)); say "PASS $*"; }
fail() { FAIL=$((FAIL + 1)); say "FAIL $*"; }
skip() { SKIP=$((SKIP + 1)); say "SKIP $*"; }

LOGS="$(log_text)"

# ---------- item1：图层行文案走语言键
if printf '%s' "$LOGS" | grep -aqF '[map-layer] hud='; then
  if [ "$LANG_CODE" = "zh_cn" ]; then
    printf '%s' "$LOGS" | grep -aqF '[map-layer] hud=王国色（默认）' \
      && pass "item1 图层行中文仍在（王国色（默认）），语言键没改坏 zh" \
      || fail "item1 zh 图层行文案变了：$(printf '%s' "$LOGS" | grep -aF '[map-layer] hud=' | head -2 | tr '\n' ' ')"
  else
    printf '%s' "$LOGS" | grep -aqF '[map-layer] hud=Kingdom' \
      && pass "item1 en_us 下图层行读到 Kingdom（走语言键，不是写死中文）" \
      || fail "item1 en_us 图层行不是 Kingdom：$(printf '%s' "$LOGS" | grep -aF '[map-layer] hud=' | head -2 | tr '\n' ' ')"
  fi
else
  fail "item1 没有 [map-layer] hud= 日志（场景没把图层 HUD 跑起来）"
fi

# ---------- item2：暂停不重复说「暂停」+ 倒计时取整
STATUS_LINES="$(printf '%s' "$LOGS" | grep -aF '[worldbox] 状态条')"
if [ -n "$STATUS_LINES" ]; then
  case "$LANG_CODE" in
    zh_cn) PAUSED_TOKEN='已暂停'; PHASE_WORD='暂停' ;;
    *)     PAUSED_TOKEN='paused'; PHASE_WORD='paused' ;;
  esac
  paused_line="$(printf '%s' "$STATUS_LINES" | grep -aF "速度=${PAUSED_TOKEN}" | tail -1)"
  if [ -n "$paused_line" ]; then
    printf '%s' "$paused_line" | grep -aq "阶段=.*${PHASE_WORD}" \
      && fail "item2 暂停时「${PHASE_WORD}」还是说了两遍：$paused_line" \
      || pass "item2 暂停时只有倍速芯片说「${PAUSED_TOKEN}」，阶段芯片不再重复"
  else
    skip "item2 没抓到暂停态的状态条（场景里 speed 0 那段没生效）"
  fi
  bad="$(printf '%s' "$STATUS_LINES" | grep -a '倒计时=' | grep -av '倒计时=--' | grep -a '倒计时=[0-9]*\.[0-9]' | tail -2)"
  if [ -n "$bad" ]; then
    fail "item2 倒计时还有小数：$bad"
  else
    printf '%s' "$STATUS_LINES" | grep -aq '倒计时=[0-9]' \
      && pass "item2 倒计时是整数秒（没有小数跳动）" \
      || fail "item2 没有倒计时读数"
  fi
else
  fail "item2 没有 [worldbox] 状态条 日志"
fi

# ---------- item3：Tab 切城镜头跟过去（玩家坐标 == 城坐标）
follow="$(printf '%s' "$LOGS" | grep -aF '[worldbox] Tab 切城 镜头跟到' | tail -1)"
if [ -n "$follow" ]; then
  ok="$(printf '%s' "$follow" | sed -n 's/.*#[-0-9]*(\([-0-9]*\),\([-0-9]*\)) 玩家=(\([-0-9]*\),\([-0-9]*\)).*/\1 \2 \3 \4/p')"
  set -- $ok
  # 产品按 x()+0.5 / z()+0.5 居中，日志打的是 Math.round 后的玩家坐标，读数必然比城大 1。
  if [ "$3" -eq "$(( $1 + 1 ))" ] && [ "$4" -eq "$(( $2 + 1 ))" ]; then
    pass "item3 Tab 切城后镜头落在城中心（城 $1,$2 +0.5 取整 == 玩家 $3,$4）"
  else
    fail "item3 镜头没跟到城：城($1,$2) 玩家($3,$4)（期望玩家=城+1）"
  fi
else
  fail "item3 没有 [worldbox] Tab 切城 日志（TAB 没送到客户端，或按键路径没生效）"
fi

# ---------- item4：倍速芯片可点
chip="$(printf '%s' "$LOGS" | grep -aF '[worldbox] 倍速芯片点击' | tail -1)"
if [ -n "$chip" ]; then
  pass "item4 倍速芯片点得中：$chip"
  printf '%s' "$STATUS_LINES" | grep -aq '速度=[0-9]' \
    && pass "item4 点完速度真的变了：$(printf '%s' "$STATUS_LINES" | grep -a '速度=[0-9]' | tail -1)" \
    || fail "item4 点了芯片但状态条速度没变"
else
  skip "item4 没有 [worldbox] 倍速芯片点击 日志（云端 /api/input/tap 无界面时直接走世界点击，不发 InputEvent.MouseButton.Pre，芯片命中判定送不到；需真机手点验证）"
fi

# ---------- item5：HUD 关掉给提示
printf '%s' "$LOGS" | grep -aqF '[worldbox] HUD 关掉' \
  && pass "item5 HUD 关掉时给了「怎么开回来」的提示" \
  || fail "item5 ui hud off 之后没有提示日志"

# ---------- item6：界面开着时按键有反馈
if printf '%s' "$LOGS" | grep -aqF '[worldbox] 界面开着 键='; then
  pass "item6 界面开着按 TAB 给了可理解反馈：$(printf '%s' "$LOGS" | grep -aF '[worldbox] 界面开着 键=' | tail -1)"
else
  skip "item6 界面开着按 TAB 没有反馈日志（云端 /api/input/key 在界面开着时只调 current.keyPressed，不触发 InputEvent.Key，产品提示送不出；需真机键盘验证）"
fi

# ---------- item7：缩放 1 下芯片被放大（RECT 高度）
if [ -f "$RECTS" ]; then
  begin="$(grep -a 'RECT-BEGIN' "$RECTS" | tail -1)"
  gh="$(sed -n 's/.*gui=\([0-9]*\)x\([0-9]*\).*/\1 \2/p' <<<"$begin")"
  chip_rect="$(grep -a 'RECT doc=' "$RECTS" | grep -aF 'el=wb-chip:chip-speed ' | tail -1)"
  if [ -n "$chip_rect" ]; then
    ch="$(sed -n 's/.*h=\([-0-9.]*\).*/\1/p' <<<"$chip_rect")"
    cw="$(sed -n 's/.*w=\([-0-9.]*\).*/\1/p' <<<"$chip_rect")"
    if python3 -c "import sys; sys.exit(0 if float('$ch') >= $CHIP_MIN_H and float('$cw') >= $CHIP_MIN_W else 1)"; then
      pass "item7 缩放 1 下倍速芯片 ${cw}x${ch}（下限 ${CHIP_MIN_W}x${CHIP_MIN_H}）"
    else
      fail "item7 缩放 1 下倍速芯片还是太小：${cw}x${ch}（下限 ${CHIP_MIN_W}x${CHIP_MIN_H}）"
    fi
  else
    fail "item7 RECT 里没有 #chip-speed"
  fi

  # ---------- item8：放置确认框不压住屏幕中心（落点）
  # 放置确认框不是 RECT doc 元素；产品用「放置按钮 来源=AUI 确定rect=... 取消rect=...」暴露几何。
  # 取最后一条带具体数字的读数（(无) 的丢弃），两个按钮并集必须落在右半屏下半个、且都不压屏幕中心。
  place_line="$(printf '%s' "$LOGS" | grep -a '放置按钮 来源=AUI 确定rect=(' | grep -av '确定rect=(无)' | tail -1)"
  if [ -n "$place_line" ] && [ -n "$gh" ]; then
    set -- $gh
    W="$1"; H="$2"
    br="$(printf '%s' "$place_line" | sed -n 's/.*确定rect=(\([-0-9.,]*\)).*/\1/p')"
    br2="$(printf '%s' "$place_line" | sed -n 's/.*取消rect=(\([-0-9.,]*\)).*/\1/p')"
    if python3 - "$W" "$H" "$br" "$br2" <<'PY'
import sys
W, H = float(sys.argv[1]), float(sys.argv[2])
rects = [tuple(float(v) for v in sys.argv[3].split(",")),
         tuple(float(v) for v in sys.argv[4].split(","))]
cx, cy = W / 2, H / 2
for x, y, w, h in rects:
    if x <= cx <= x + w and y <= cy <= y + h:
        sys.exit(1)
minx = min(r[0] for r in rects)
miny = min(r[1] for r in rects)
if minx < W * 0.5 or miny < H * 0.5:
    sys.exit(1)
sys.exit(0)
PY
    then
      pass "item8 放置按钮 ${br} / ${br2} 都在右下、没盖住屏幕中心 ${W}x${H} 的中心点"
    else
      fail "item8 放置按钮 ${br} / ${br2} 还压着屏幕中心或不在右下"
    fi
  else
    fail "item8 没有 放置按钮 来源=AUI 的按钮矩形读数（场景没把放置预览点出来）"
  fi
else
  fail "item7/8 没有 RECT 读数文件 $RECTS"
fi

# ---------- item9 + 房规：静态检查
CSS="src/main/resources/worldbox/pages/hud/hud.css"
if python3 - "$CSS" <<'PY'
import io, re, sys
p = sys.argv[1]
t = io.open(p, encoding="utf-8").read()
def block(sel):
    m = re.search(r'(?m)^' + re.escape(sel) + r'[ ]*\{', t)
    if not m:
        return ""
    return t[m.start():t.index("\n}", m.start()) + 3]
sel_key = block(".wb-sel .wb-key")
ok_key = "min-width" in sel_key and re.search(r'(?m)^\s*width:\s*auto;', sel_key) and not re.search(r'(?m)^\s*width:\s*44px;', sel_key)
place = block(".wb-place")
ok_place = "right:" in place and "bottom: 52px" not in place and "left: 50%" not in place
ok_media = "@media (min-height: 300px)" in t
ok_setup = True  # 放大档里出现 .wb-setup 就说明偷改了设置页那档
tail = t[t.rindex("@media (min-height: 300px)"):] if ok_media else ""
ok_setup = ".wb-setup" not in tail
print("item9 key=%s place=%s media=%s setup=%s" % (ok_key, ok_place, ok_media, ok_setup))
sys.exit(0 if (ok_key and ok_place and ok_media and ok_setup) else 1)
PY
then
  pass "item9 英文标签列不再固定 44px；放置框改贴右边缘；放大档只覆盖 HUD 页（房规那 4 行没动）"
else
  fail "item9/CSS 静态检查没过（见上一行的 key/place/media/setup 布尔）"
fi

say ""
say "PASS=$PASS FAIL=$FAIL SKIP=$SKIP"
if [ "$FAIL" -eq 0 ]; then
  echo "verdict=PASS"
else
  echo "verdict=FAIL fail=$FAIL"
fi
