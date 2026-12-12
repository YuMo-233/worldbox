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
#   ③ 面板矩形里那两栏被面板底边裁在屏幕外（数据读数全对也没用）→ 可见性判据必须判红；
#   ④ 上一版的全部产物：没有 `[diplo-label]` 标签几何、没有 `[diplo-col]` 空栏读数、
#      也没有 `附庸文本=` —— 这次新加的三条断言都得判红（读数缺失即红）；
#   ⑤ 上一版的列宽按真实值喂：写死 40px、`label-inbox` 实测要 101.0px → `截断=yes`，
#      其余全部合规 —— 这一例只该被标签完整性判红；
#   ⑥ 其余全对，只把 `附庸文本` 喂成空 —— 只该被「附庸行真的有字」判红。
#   ⑦ 其余全对，只把 `[diplo-hint]` / `[diplo-alliance]` 喂成改前的 `.wb-hint` 形态
#      （`nowrap` + `ellipsis` + `flex:0 0 auto`）：长提示按内容宽撑开、右缘顶出面板右缘
#      （越界=yes），联盟行一行装不下却只渲染 1 行（截断=yes）—— 只该被新加的那两条判红。
#      这条是「新断言不是空转」的正经对照：同一份判据喂改前形态必须红。
#   ⑧ 其余全对，只把附庸行喂成改前形态（`距下次上缴 - 天` / 未替换占位）——
#      只该被「附庸行参数都填上了」那条判红。
#
# 断言：上面这些输入各自跑一遍 `item216-diplo-gate.sh`，都必须 verdict=RED / 退出码 1。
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

# 基帧：`closed` 是纯底色；`panel` 在面板矩形里填一块面板色，并在「左栏空栏占位」那个盒里
# 画一排浅色点当字。这样像素判据（面板开/关差分）与占位墨水判据都能过，
# 「④/⑤」这两例的红就只可能出在标签完整性那条上 —— 才证明得了判据不是靠别的 red 蒙对的。
python3 - "$WORK/shots/item216-diplo-closed.png" "$WORK/shots/item216-diplo-panel.png" <<'PY'
import sys
from PIL import Image, ImageDraw

closed, panel = sys.argv[1], sys.argv[2]
bg, panel_color, ink = (10, 12, 16), (30, 34, 44), (159, 176, 196)
size = (854, 480)

Image.new("RGB", size, bg).save(closed)

img = Image.new("RGB", size, bg)
draw = ImageDraw.Draw(img)
draw.rectangle([120, 60, 120 + 460 - 1, 60 + 360 - 1], fill=panel_color)
# 左栏空栏占位的盒（和 ④/⑤ 日志里那个 盒=130,300,200,28 对上）：画成一串浅色点当「暂无」两个字
for i in range(60):
    x = 136 + (i % 20) * 9
    y = 306 + (i // 20) * 4
    draw.rectangle([x, y, x + 4, y + 2], fill=ink)
img.save(panel)
PY
if [ $? -ne 0 ]; then
  note "【红】造不出基线 PNG（PIL 没装？）"
  code=1
fi
printf 'panel\t120,60,460,360\n' >"$WORK/shots/item216-diplo-rect.tsv"

# 改后面板那 11 个栏位标签在旧版 CSS 下长什么样：列宽写死 40px。
# item 216 顶部那块（含 label-suzerain）已让位给 #98，所以截断这一例挂到仍然存在的
# label-inbox 上：它实测要 101.0px，写死 40px 的列必然切掉。
# 其余标签的渲染宽/允许宽照云端实测（run 48772071903）填。
emit_labels() { # <栏位: cut|fit>
  local cut=""
  if [ "$1" = "cut" ]; then
    cut='[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-inbox 渲染宽=101.0 允许宽=40.0 截断=yes 文本=What others did to me'
  else
    cut='[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-inbox 渲染宽=101.0 允许宽=192.5 截断=no 文本=What others did to me'
  fi
  printf '%s\n' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-title 渲染宽=50.6 允许宽=393.0 截断=no 文本=Diplomacy' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-vassals 渲染宽=48.9 允许宽=393.0 截断=no 文本=My vassals' \
    "$cut" \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-outbox 渲染宽=89.4 允许宽=192.5 截断=no 文本=What I did to others' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-alliances 渲染宽=40.1 允许宽=192.5 截断=no 文本=Alliances' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-truces 渲染宽=30.1 允许宽=192.5 截断=no 文本=Truces' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-targets 渲染宽=114.5 允许宽=393.0 截断=no 文本=Polities you can write to' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-compose 渲染宽=86.1 允许宽=393.0 截断=no 文本=Write a new letter' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-target 渲染宽=11.0 允许宽=13.0 截断=no 文本=To' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-kind 渲染宽=33.6 允许宽=35.0 截断=no 文本=Subject' \
    '[Render thread/INFO] [worldbox]: [diplo-label] 栏位=label-note 渲染宽=21.3 允许宽=23.0 截断=no 文本=Note'
}

# 五栏读数：左栏空着、带「空栏=暂无」与盒（和上面 PNG 里画墨的地方对得上）。
emit_cols() {
  printf '%s\n' \
    '[Render thread/INFO] [worldbox]: [diplo-col] 栏=inbox 行数=0 空栏=暂无 y=130 行高=14 屏高=240 盒=130,300,200,28' \
    '[Render thread/INFO] [worldbox]: [diplo-col] 栏=outbox 行数=0 空栏=暂无 y=130 行高=14 屏高=240 盒=340,300,200,28' \
    '[Render thread/INFO] [worldbox]: [diplo-col] 栏=alliance 行数=4' \
    '[Render thread/INFO] [worldbox]: [diplo-col] 栏=truce 行数=4' \
    '[Render thread/INFO] [worldbox]: [diplo-col] 栏=targets 行数=5'
}

# 合规的提示行 / 联盟行读数（改后形态：提示不越界、联盟行折了行没被省略号吃）。
# 只给「只让某一条红」的对照用，免得那些 case 因为缺 hint 行而多红、失去精确性。
emit_hints_ok() {
  printf '%s\n' \
    '[Render thread/INFO] [worldbox]: [diplo-hint] 名=#hint0 渲染宽=120.0 允许宽=192.5 提示右缘=200.5 面板右缘=411.0 越界=no 行右缘=200.5 行越界=no 行数=1 该折行数=1 最宽行=120.0 截断=no 文本=点上面某个国家就能填进输入框' \
    '[Render thread/INFO] [worldbox]: [diplo-hint] 名=#hint1 渲染宽=300.0 允许宽=393.0 提示右缘=401.0 面板右缘=411.0 越界=no 行右缘=401.0 行越界=no 行数=2 该折行数=2 最宽行=190.0 截断=no 文本=按钮会发一封解除附庸信对方接受就和平散伙不打仗不掉声望' \
    '[Render thread/INFO] [worldbox]: [diplo-alliance] 行=alliance-line-0 渲染宽=280.0 允许宽=192.5 行数=2 该折行数=2 最宽行=180.0 截断=no 文本=乙国 Lv3 成员 丙国 丁国'
}

# 改前形态的提示行 / 联盟行读数：.wb-hint 是 nowrap + ellipsis + flex:0 0 auto。
#   - 长提示按内容宽撑开，右缘顶出面板右缘 → 越界=yes；
#   - 联盟行一行装不下却只画 1 行 → 截断=yes（被省略号吃了）。
emit_hints_before() {
  printf '%s\n' \
    '[Render thread/INFO] [worldbox]: [diplo-hint] 名=#hint1 渲染宽=520.0 允许宽=520.0 提示右缘=560.0 面板右缘=411.0 越界=yes 行右缘=560.0 行越界=yes 行数=1 该折行数=3 最宽行=520.0 截断=yes 文本=按钮会发一封解除附庸信对方接受就和平散伙不打仗不掉声望' \
    '[Render thread/INFO] [worldbox]: [diplo-alliance] 行=alliance-line-0 渲染宽=280.0 允许宽=192.5 行数=1 该折行数=2 最宽行=280.0 截断=yes 文本=乙国 Lv3 成员 丙国 丁国'
}

# 一张合规的 [diplo-panel]（附庸块有文本），供「只让某一条红」的对照用。
# 文本里的空格换成下划线：诊断行是空格分隔的，判据按 [^ ]* 抓这个字段。
emit_panel() { # <ok|empty|placeholder>
  local text="【乙国】兵_108_城_1" ph="no"
  case "$1" in
    empty) text="-" ;;
    placeholder) text="【乙国】兵_108_城_1_·_距下次上缴_-_天_·_已上缴兵_0" ph="yes" ;;
  esac
  printf '%s\n' "[Render thread/INFO] [worldbox]: [diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=180 附庸行高=11 宗主行y=160 宗主行高=11 附庸文本=$text 附庸占位=$ph 屏高=240"
}

run_case() { # <说明> <客户端日志形态: none|three|clipped|old-all|only-label-cut|only-vassal-text|only-hint-before|only-vassal-placeholder>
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
      printf '%s\n' '[Render thread/INFO] [worldbox]: [diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=236 附庸行高=9 宗主行y=228 宗主行高=9 附庸文本=【乙国】兵_108_城_1 屏高=240' \
        >"$WORK/client.log" ;;
    old-all)
      # 上一版的全部产物：只有 [diplo-panel]，既没有标签几何也没有空栏读数，
      # 也没有「附庸文本」（这三样都是这次才加的），左栏整片空白 —— 主人打回时的真实形态。
      printf '%s\n' '[Render thread/INFO] [worldbox]: [diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=86 附庸行高=11 宗主行y=60 宗主行高=11 屏高=240' \
        >"$WORK/client.log" ;;
    only-label-cut)
      # 上一版的列宽按真实值喂进来，其余全部合规 —— 这一例必须**只**被标签完整性那条判红。
      emit_panel ok >"$WORK/client.log"
      emit_labels cut >>"$WORK/client.log"
      emit_cols >>"$WORK/client.log"
      emit_hints_ok >>"$WORK/client.log" ;;
    only-vassal-text)
      # 其余全部合规，只把「附庸文本」喂成空行 —— 必须只被「附庸行真的有字」那条判红。
      emit_panel empty >"$WORK/client.log"
      emit_labels fit >>"$WORK/client.log"
      emit_cols >>"$WORK/client.log"
      emit_hints_ok >>"$WORK/client.log" ;;
    only-hint-before)
      # 其余全部合规，只把提示行/联盟行喂成**改前形态**（nowrap 撑宽 + 省略号吃掉）
      # —— 必须只被新的「提示右缘 <= 面板右缘 / 联盟行不被截断」那两条判红。
      emit_panel ok >"$WORK/client.log"
      emit_labels fit >>"$WORK/client.log"
      emit_cols >>"$WORK/client.log"
      emit_hints_before >>"$WORK/client.log" ;;
    only-vassal-placeholder)
      # 其余全部合规，只把附庸行喂成**改前形态**（距下次上缴 - 天 / 未替换占位）
      # —— 必须只被「附庸行参数都填上了」那条判红。
      emit_panel placeholder >"$WORK/client.log"
      emit_labels fit >>"$WORK/client.log"
      emit_cols >>"$WORK/client.log"
      emit_hints_ok >>"$WORK/client.log" ;;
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
run_case "④ 上一版 b77beb9 全部产物（没有标签几何、没有空栏读数、没有附庸文本）" old-all
run_case "⑤ 上一版真实列宽：40px 切掉 label-inbox 那行标签" only-label-cut
run_case "⑥ 附庸块是空壳：其余全对，只把附庸行喂成空" only-vassal-text
run_case "⑦ 改前 .wb-hint 形态：提示顶出面板右缘 + 联盟行被省略号吃" only-hint-before
run_case "⑧ 附庸行改前形态：距下次上缴 - 天 / 未替换占位" only-vassal-placeholder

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