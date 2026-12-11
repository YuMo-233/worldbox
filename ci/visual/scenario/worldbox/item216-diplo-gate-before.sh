#!/usr/bin/env bash
# item 216 对照：把**改前形态**的产物喂给同一套判据，必须判红。
#
# 为什么不是「在改前分支上跑一遍云端场景」：造局靠的是本次新增的
# `/worldbox setup diplo`，改前的代码里没有这条指令，场景跑出来的世界根本摆不出
# 「甲宗主 / 乙丙附庸 / 4 联盟」，那时候判红是因为「世界没造出来」，不是因为它要证明的那两件事。
# 所以对照改成喂「改前形态的产物」——同样是这份判据、同样的常量，只换了输入：
#
#   ① 旧面板**不打印** `[diplo-panel]` 诊断行（这行本身是 item 216 才加的）；
#   ② 旧面板的联盟栏是 3 行硬上限，读数只能是 联盟行数=3；
#   ③ 外交面板那块矩形里没有内容（面板没画进去）→ 像素判据必须判红。
#
# 断言：上面三种输入各自跑一遍 `item216-diplo-gate.sh`，都必须 verdict=RED / 退出码 1。
# 任何一种是 GREEN，就说明判据放水了，本脚本自己也判红。
set +e

OUT_DIR="${VB_OUT_DIR:-build}"
WORK="${OUT_DIR}/item216-before"
GATE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/item216-diplo-gate.sh"
OUT="${OUT_DIR}/item216-diplo-gate-before.txt"
mkdir -p "$OUT_DIR"
rm -rf "$WORK"
mkdir -p "$WORK/shots"
: >"$OUT"
code=0
note() { echo "$*" | tee -a "$OUT"; }

# 判据要 numpy / Pillow 才能裁框算差分，这里也得先装上：不然「造不出基线 PNG」会把对照
# 变成「文件缺失 → 判红」，那就证明不了判据本身拦得住改前形态。
note "== 装判据依赖（numpy / pillow） =="
python3 -m pip install --quiet --disable-pip-version-check \
    'numpy==2.5.5' 'pillow==13.0.0' >>"$OUT" 2>&1 \
  || note "【警告】pip 装包有失败，继续"

# 两帧完全一致的纯色 PNG：模拟「外交面板那块区域什么都没画」。
python3 - "$WORK/shots/item216-diplo-closed.png" "$WORK/shots/item216-diplo-panel.png" <<'PY'
import sys
from PIL import Image
for path in sys.argv[1:]:
    Image.new("RGB", (854, 480), (10, 12, 16)).save(path)
PY
if [ $? -ne 0 ]; then
  note "【红】造不出基线 PNG（PIL 没装？）"
  code=1
fi
printf 'panel\t120,60,460,360\n' >"$WORK/shots/item216-diplo-rect.tsv"

run_case() { # <说明> <客户端日志形态: none|three|clipped>
  local label="$1" kind="$2" rc verdict
  : >"$WORK/client.log"
  case "$kind" in
    three)
      # 改前形态的读数：附庸栏不存在、联盟只有 3 行。
      printf '%s\n' '[Render thread/INFO] [worldbox]: [diplo-panel] 附庸=- 宗主=- 目标行数=5 联盟行数=3' \
        >"$WORK/client.log" ;;
    clipped)
      # 改前的真实形态（2026-12-11 云端假绿）：数据读数全对，但那两栏被面板底边裁在屏幕外。
      # 屏高 240（854×480 GUI 缩放 2），附庸行 y=236 + 行高 9 → 下沿 245 > 240。
      printf '%s\n' '[Render thread/INFO] [worldbox]: [diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=236 附庸行高=9 宗主行y=228 宗主行高=9 屏高=240' \
        >"$WORK/client.log" ;;
  esac
  note "--- 对照 $label ---"
  VB_OUT_DIR="$WORK" VB_SHOT_DIR="$WORK/shots" VB_RUN_LOG="$WORK/client.log" \
    VB_SKIP_PIP=1 bash "$GATE" >>"$OUT" 2>&1
  rc=$?
  verdict=$(grep -a '^verdict=' "$OUT" | tail -1 | cut -d= -f2)
  note "  退出码 $rc，verdict=${verdict:-空}"
  if [ "$rc" -ne 0 ] && [ "${verdict:-}" = "RED" ]; then
    note "  ok 判红（本来就该红）"
  else
    note "  【红】这份改前产物居然没判红 —— 判据放水了"
    code=1
  fi
}

note "== 改前形态对照（同一套判据、同样常量，只换输入） =="
run_case "① 旧面板不打印诊断行" none
run_case "② 联盟只有 3 行 + 面板区域空白" three
run_case "③ 数据都对但附庸栏被裁在屏幕外" clipped

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
  echo "### Item 216 改前形态对照"
  echo '```'
  cat "$OUT"
  echo '```'
  echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"