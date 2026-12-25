#!/usr/bin/env bash
# Item 552 三档缩放实拍判据：只查读数与出图，不碰既有门禁（item525-gate.sh 单档把关 D1/D2/D3）。
# 三档（tier-2 / tier-3 / tier-auto）每档都要过：
#   ① 默认档=preset KEY（要事）；② #log-tier 文本=要事；③ 档位菜单 4 项有框；
#   ④ 高级浮层打开（class 含 wb-open）；⑤ 分类 chips ≥ 33；⑥ 默认态与浮层两张 PNG 非空。
set -uo pipefail
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item552-scales-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/item552-scales}"
[ -f "$RESULT" ] || { echo "读不到读数文件：$RESULT"; exit 1; }
P=0; F=0; SKIP=0
ok(){ echo "PASS $1 $2"; P=$((P+1)); }
bad(){ echo "FAIL $1 $2"; F=$((F+1)); }
skip(){ echo "SKIP $1 $2"; SKIP=$((SKIP+1)); }
field_of(){ local line="$1" key="$2" rest; rest="${line#*${key}=}"; [ "$rest" = "$line" ] && return 0; printf "%s" "${rest%% *}"; }
probe_line(){ grep -aF "  probe $1 LOG-TIER " "$RESULT" | tail -1; }
dom_text(){ grep -aF "  $1 文本 $2 " "$RESULT" | tail -1 | sed "s/^  $1 文本 $2 //"; }
dom_class(){ grep -aF "  $1 class $2 " "$RESULT" | tail -1 | sed "s/^  $1 class $2 //"; }
dom_count(){ grep -aF "  $1 计数 $2 " "$RESULT" | tail -1 | sed "s/^  $1 计数 $2 //"; }
dom_box(){ grep -aF "  $1 框 $2 " "$RESULT" | tail -1 | sed -E "s/^  $1 框 $2 //"; }
dom_css(){ grep -aF "  $1 样式 $2 $3 " "$RESULT" | tail -1 | sed "s/^  $1 样式 $2 $3 //"; }
num_of(){ printf "%s" "$1" | grep -aoE "[0-9]+" | head -1; }
pad_x(){ local v; v=$(printf "%s" "$1" | grep -aoE "padding: *[^;]+" | sed -E "s/^padding: *//" | tr -s ' ' '\n' | grep -aoE "[0-9]+"); printf "%s" "$v" | awk '{a[NR]=$1} END{ if (NR>=2) print a[2]; else if (NR==1) print a[1]; else print "" }'; }
scale_line(){ grep -aF "  probe $1 LOG-SCALE " "$RESULT" | tail -1; }
view_line(){ grep -aF "  probe $1 LOG-VIEWPORT " "$RESULT" | tail -1; }
clip_line(){ grep -aF "  probe $1 LOG-CLIP " "$RESULT" | tail -1; }
adv_line(){ grep -aF "  probe $1 LOG-ADV " "$RESULT" | tail -1; }
chips_line(){ grep -aF "  probe $1 LOG-ADV-CHIPS " "$RESULT" | tail -1; }
fit_line(){ grep -aF "  probe $1 LOG-FIT " "$RESULT" | tail -1; }
last_chip_line(){ grep -aF "  probe $1 LOG-ADV-LAST " "$RESULT" | tail -1; }
pixel_line(){ grep -aF "  probe $1 LOG-ADV-PIXEL " "$RESULT" | tail -1; }
# 两个 "r,g,b" 串的三通道最大绝对差；解析不出数字时返回空串（判据会因此 FAIL，不放水）
rgb_maxdiff(){
  local a="$1" b="$2" ar ag ab br bg bb d m v
  IFS=, read -r ar ag ab <<<"$a"; IFS=, read -r br bg bb <<<"$b"
  for v in "$ar" "$ag" "$ab" "$br" "$bg" "$bb"; do
    case "$v" in ""|*[!0-9]*) return 0;; esac
  done
  m=0
  for v in "$ar:$br" "$ag:$bg" "$ab:$bb"; do
    d=$(( ${v%%:*} - ${v##*:} )); [ "$d" -lt 0 ] && d=$(( 0 - d )); [ "$d" -gt "$m" ] && m="$d"
  done
  printf "%s" "$m"
}
# 从 "x,y,w,h" 里取第 N 个逗号分量（1..4）
rect_f(){ printf "%s" "$1" | cut -d, -f"$2"; }
# 一位小数取整，便于 bash 整数比较
dec(){ printf "%s" "$1" | cut -d. -f1; }
# 矩形 a(x y w h) 与 b 是否水平/垂直相交：读 LOG-ADV 的 8 个框字段做几何判据
field_num(){ local line="$1" key="$2" rest; rest="${line#*${key}=}"; [ "$rest" = "$line" ] && { printf ''; return; }; printf "%s" "${rest%% *}"; }
has_box(){ grep -aqF "  $1 框 $2 " "$RESULT" && ! grep -aqF "  $1 框 $2 没量到" "$RESULT"; }
shot_bytes(){ grep -aF "  shot $SHOT_DIR/$1 " "$RESULT" | tail -1 | sed -E "s/.*bytes=([0-9]+).*/\1/"; }
for t in tier-2 tier-3 tier-auto; do
  echo "---- $t ----"
  # ① 默认档=preset KEY
  preset=$(field_of "$(probe_line "$t-def")" preset)
  if [ "$preset" = KEY ]; then ok "$t" "默认档=要事（preset=KEY）"; else bad "$t" "默认档应为 KEY，实际=${preset:-无}"; fi
  # ② #log-tier 文本=要事
  txt=$(dom_text "$t-def" "#log-tier")
  if printf "%s" "$txt" | grep -aqF "要事"; then ok "$t" "标题行下拉=要事▾（$txt）"; else bad "$t" "标题行下拉应为要事，实际=${txt:-空}"; fi
  # ③ 档位菜单 + 高级项有框
  if has_box "$t-menu" "#log-tier-menu"; then ok "$t" "档位菜单展开有框"; else bad "$t" "档位菜单没量到框"; fi
  if has_box "$t-menu" "#tier-item-3"; then ok "$t" "高级项有框"; else bad "$t" "高级项没量到框"; fi
  # ④ 高级浮层打开
  cls=$(dom_class "$t-adv" "#log-adv")
  if printf "%s" "$cls" | grep -aqF "wb-open"; then ok "$t" "高级浮层已打开（$cls）"; else bad "$t" "高级浮层未打开（class=${cls:-无}）"; fi
  # ⑤ 分类 chips ≥ 33
  n=$(dom_count "$t-adv" ".wb-log-adv-chip")
  if [ -n "$n" ] && [ "$n" -ge 33 ] 2>/dev/null; then ok "$t" "分类 chips=$n（≥33）"; else bad "$t" "分类 chips=${n:-0}（应≥33）"; fi
  # 还原默认按钮文本不为空（不是原始 key）
  rst=$(dom_text "$t-adv" "#log-adv-restore")
  if printf "%s" "$rst" | grep -aqE "还原默认|Restore" && ! printf "%s" "$rst" | grep -aqF "worldbox."; then ok "$t" "还原默认文案=$rst"; else bad "$t" "还原默认文案异常=${rst:-空}"; fi

  # Item 552 收紧：高级浮层几何 —— 标题/副标题/按钮各占独立行不重叠、按钮不被压变形、
  # 三者横向不越出浮层、浮层可滚、可见 chip 达到下限。
  advln=$(adv_line "$t-adv")
  rect_of(){ local key="$1" rest; rest="${advln#*${key}=}"; [ "$rest" = "$advln" ] && { printf 'n'; return; }; printf "%s" "${rest%% *}"; }
  ax=$(field_of "$advln" "open")
  at=$(rect_of title); ad=$(rect_of desc); ar=$(rect_of restore); av=$(rect_of adv)
  if [ "$ax" = 1 ]; then ok "$t" "高级浮层已打开（open=1）"; else bad "$t" "高级浮层未打开（${advln:-无读数}）"; fi
  if [ "$at" = n ] || [ "$ad" = n ] || [ "$ar" = n ] || [ "$av" = n ]; then
    bad "$t" "浮层内部框读数缺失（标题=$at 副=$ad 钮=$ar 浮=$av）"
  else
    avx=$(dec "$(rect_f "$av" 1)"); avw=$(dec "$(rect_f "$av" 3)"); avh=$(dec "$(rect_f "$av" 4)")
    avx=${avx:-0}; avw=${avw:-0}; avh=${avh:-0}
    lx=$avx; rx=$((avx + avw))
    if [ "$avw" -gt 0 ] && [ "$avh" -gt 0 ] 2>/dev/null; then ok "$t" "浮层有框（${avw}x${avh}）"; else bad "$t" "浮层没框（${av}）"; fi
    # 标题与副标题垂直不重叠：副标题顶 ≥ 标题底
    tbot=$(( $(dec "$(rect_f "$at" 2)") + $(dec "$(rect_f "$at" 4)") )); dtop=$(dec "$(rect_f "$ad" 2)")
    if [ "$dtop" -ge "$tbot" ] 2>/dev/null; then ok "$t" "标题与副标题不叠（底$tbot≤顶$dtop）"; else bad "$t" "标题与副标题可能重叠（标题底=$tbot 副顶=$dtop）"; fi
    # 副标题与还原按钮垂直不重叠：按钮顶 ≥ 副标题底
    dbot=$(( $(dec "$(rect_f "$ad" 2)") + $(dec "$(rect_f "$ad" 4)") )); rtop=$(dec "$(rect_f "$ar" 2)")
    if [ "$rtop" -ge "$dbot" ] 2>/dev/null; then ok "$t" "按钮与副标题不叠（底$dbot≤顶$rtop）"; else bad "$t" "按钮与副标题可能重叠（副底=$dbot 钮顶=$rtop）"; fi
    # 还原按钮不被压变形：宽 ≥48、高 ≤30（四个字竖排会显著变高）
    rw=$(dec "$(rect_f "$ar" 3)"); rh=$(dec "$(rect_f "$ar" 4)")
    if [ "$rw" -ge 48 ] 2>/dev/null; then ok "$t" "还原按钮宽=$rw（≥48，未被压窄）"; else bad "$t" "还原按钮被压窄（宽=${rw:-无}）"; fi
    if [ "$rh" -le 30 ] 2>/dev/null; then ok "$t" "还原按钮高=$rh（≤30，未竖排堆叠）"; else bad "$t" "还原按钮被压成竖排（高=${rh:-无}）"; fi
    # 标题/副标题/按钮横向都不越出浮层可视框
    for pair in "标题:$at" "副标题:$ad" "按钮:$ar"; do
      nm="${pair%%:*}"; r="${pair#*:}"
      ex=$(dec "$(rect_f "$r" 1)"); ew=$(dec "$(rect_f "$r" 3)")
      if [ "$ex" -ge "$((lx - 1))" ] && [ "$((ex + ew))" -le "$((rx + 1))" ] 2>/dev/null; then
        ok "$t" "$nm 横向在浮层内（$ex..$((ex + ew)) / 浮层 $lx..$rx）"
      else
        bad "$t" "$nm 横向越出浮层（$ex..$((ex + ew)) / 浮层 $lx..$rx）"
      fi
    done
  fi
  # 浮层可滚：scrollHeight > clientHeight（33 个 chip 超出部分靠 overflow 滚动，而非被裁）
  asc=$(field_of "$advln" clip); avsc=$(dec "$(printf '%s' "$asc" | cut -d/ -f1)"); avcl=$(dec "$(printf '%s' "$asc" | cut -d/ -f2)")
  if [ -n "$avsc" ] && [ -n "$avcl" ] && [ "$avsc" -gt "$avcl" ] 2>/dev/null; then ok "$t" "浮层内容可滚（scroll$avsc>client$avcl）"; else bad "$t" "浮层内容无滚动量（scroll=$avsc client=$avcl）"; fi
  # 像素判据（D3 返工）：DOM 几何全绿但像素透明的坑。.wb-log 上有 mask-image 渐隐，
  # 浮层是它的子元素，超出 78% 面板高的部分会被淡成 0 alpha——上一版 chips shown=18 是 PASS，
  # 图上却一个都看不见。这里取浮层左侧内边距里两段纯底色竖条（上 20% / 下 88%，都不压字），
  # 底色不该有上下差异；下半截一旦被渐隐，下条会露出背后的游戏画面，均值就拉开。
  pxln=$(pixel_line "$t-adv")
  pxt=$(field_of "$pxln" top); pxb=$(field_of "$pxln" bottom)
  pdm=$(rgb_maxdiff "$pxt" "$pxb")
  pxt_ok=$(printf "%s" "$pxt" | grep -acE "^[0-9]+,[0-9]+,[0-9]+$"); pxb_ok=$(printf "%s" "$pxb" | grep -acE "^[0-9]+,[0-9]+,[0-9]+$")
  if [ "$pxt_ok" -eq 1 ] && [ "$pxb_ok" -eq 1 ] && [ -n "$pdm" ] && [ "$pdm" -le 12 ] 2>/dev/null; then
    ok "$t" "浮层像素未被 mask 渐隐（上段 ${pxt} 下段 ${pxb}，最大通道差 $pdm ≤12）"
  else
    bad "$t" "浮层下半截疑似被 mask 渐隐（上段 ${pxt:-n} 下段 ${pxb:-n}，最大通道差 ${pdm:-无法解析}）"
    note "  ⚠ $t 像素读数解析失败：top=${pxt:-空} bottom=${pxb:-空}（这是工具坏了，不是设计缺陷）"
  fi
  # 阈值取 4 的物理原因：紧凑档浮层 y=129、总高 105px（视口 240 顶死，长不了），
  # 提示语在紧凑档已 display:none 让位，标题 13.8+副标题 12.6+按钮 12.6+组标题 ≈ 占 ~53px，
  # 剩 ~42px 给 chip ≈ 两整行（每行 2 个），滚动容器本来就只露得出这么两行，
  # 阈值 4 对应「至少两行 chip 真的看得到」。33 类的「全可达」由 LOG-ADV-LAST
  # （滚到底末 chip 露出≥8px）单独保证，不靠这个数。
  chln=$(chips_line "$t-adv"); cshown=$(field_of "$chln" shown); ctotal=$(field_of "$chln" total)
  if [ "${cshown:-0}" -ge 4 ] 2>/dev/null; then ok "$t" "浮层可见 chip=$cshown（≥4）"; else bad "$t" "浮层可见 chip 太少（shown=${cshown:-无}）"; fi
  if [ "${ctotal:-0}" -ge 33 ] 2>/dev/null; then ok "$t" "浮层 chip 总数=$ctotal（≥33）"; else bad "$t" "浮层 chip 总数不足（total=${ctotal:-无}）"; fi
  # 滚到底后最后一个 chip 必须露出来（≥8px）——「33 类一一对应且可达」的真判据。
  lastln=$(last_chip_line "$t-adv"); lastvis=$(field_of "$lastln" last); lasttot=$(field_of "$lastln" total)
  if [ -n "$lastvis" ] && [ "$(dec "$lastvis")" -ge 8 ] 2>/dev/null; then ok "$t" "滚到底后末 chip 露出=$lastvis（≥8，33 类全可达）"; else bad "$t" "滚到底后末 chip 够不着（last=${lastvis:-无}）"; fi
  if [ "${lasttot:-0}" -ge 33 ] 2>/dev/null; then ok "$t" "末 chip 所在 chip 数=$lasttot（≥33）"; else bad "$t" "末 chip 所在 chip 数不足（total=${lasttot:-无}）"; fi
  # Item 552 收紧：档位 class、排版读数、面板不溢出、内容不裁切
  cls_ev=$(dom_class "$t-def" "#eventlog")
  if [ "$t" = tier-2 ]; then
    if printf "%s" "$cls_ev" | grep -aqF "wb-log-regular"; then ok "$t" "常规档挂 wb-log-regular（$cls_ev）"; else bad "$t" "常规档应挂 wb-log-regular，实际=${cls_ev:-无}"; fi
  else
    if printf "%s" "$cls_ev" | grep -aqF "wb-log-compact"; then ok "$t" "紧凑档挂 wb-log-compact（$cls_ev）"; else bad "$t" "紧凑档应挂 wb-log-compact，实际=${cls_ev:-无}"; fi
  fi
  tier=$(field_of "$(scale_line "$t-def")" tier)
  if [ "$t" = tier-2 ]; then
    if [ "$tier" = regular ]; then ok "$t" "探针档位=常规"; else bad "$t" "探针档位应为常规，实际=${tier:-无}"; fi
  else
    if [ "$tier" = compact ]; then ok "$t" "探针档位=紧凑"; else bad "$t" "探针档位应为紧凑，实际=${tier:-无}"; fi
  fi
  t_fs=$(dom_css "$t-def" "#log-title-text" "font-size")
  d_fs=$(dom_css "$t-def" "#day-0" "font-size")
  tn=$(num_of "$t_fs"); dn=$(num_of "$d_fs")
  if [ -n "$tn" ] && [ "$tn" -ge 13 ] 2>/dev/null; then ok "$t" "标题字号=$t_fs（≥13）"; else bad "$t" "标题字号应≥13，实际=${t_fs:-无}"; fi
  if [ -n "$dn" ] && [ "$dn" -ge 13 ] 2>/dev/null; then ok "$t" "天数字号=$d_fs（≥13）"; else bad "$t" "天数字号应≥13，实际=${d_fs:-无}"; fi
  if [ "$t" = tier-2 ]; then
    mp=$(dom_css "$t-def" ".wb-log-more" "min-height"); mpn=$(num_of "$mp")
    if [ -n "$mpn" ] && [ "$mpn" -ge 24 ] 2>/dev/null; then ok "$t" "常规胶囊高=$mp（≥24）"; else bad "$t" "常规胶囊高应≥24，实际=${mp:-无}"; fi
    rp=$(dom_css "$t-def" ".wb-log-row" "padding"); rpx=$(pad_x "$rp")
    if [ -n "$rpx" ] && [ "$rpx" -ge 4 ] 2>/dev/null; then ok "$t" "常规行内边距=$rp（横向≥4）"; else bad "$t" "常规行内边距横向应≥4，实际=${rp:-无}"; fi
  else
    mp=$(dom_css "$t-def" ".wb-log-more" "min-height"); mpn=$(num_of "$mp")
    if [ -n "$mpn" ] && [ "$mpn" -le 20 ] 2>/dev/null; then ok "$t" "紧凑胶囊高=$mp（≤20）"; else bad "$t" "紧凑胶囊高应≤20，实际=${mp:-无}"; fi
    rp=$(dom_css "$t-def" ".wb-log-row" "padding"); rpx=$(pad_x "$rp")
    if [ -n "$rpx" ] && [ "$rpx" -le 3 ] 2>/dev/null; then ok "$t" "紧凑行内边距=$rp（横向≤3）"; else bad "$t" "紧凑行内边距横向应≤3，实际=${rp:-无}"; fi
    rd=$(dom_css "$t-def" ".wb-log-row" "border-radius"); rdn=$(num_of "$rd")
    if [ -n "$rdn" ] && [ "$rdn" -le 14 ] 2>/dev/null; then ok "$t" "紧凑圆角=$rd（≤14）"; else bad "$t" "紧凑圆角应≤14，实际=${rd:-无}"; fi
  fi
  box=$(dom_box "$t-def" "#eventlog"); read -r bx by bw bh <<<"$box"
  vw=$(num_of "$(field_of "$(view_line "$t-def")" w)"); vh=$(num_of "$(field_of "$(view_line "$t-def")" h)")
  if [ -n "$bx" ] && [ -n "$bw" ] && [ -n "$vw" ] && [ "$bx" -ge 0 ] && [ "$by" -ge 0 ] && [ "$((bx + bw))" -le "$vw" ] && [ "$((by + bh))" -le "$vh" ] 2>/dev/null; then
    ok "$t" "面板盒在视口内（$box / 视口 ${vw}x${vh}）"
  else
    bad "$t" "面板盒溢出或读数缺失（box=$box 视口=${vw}x${vh}）"
  fi
  clip=$(clip_line "$t-def"); sc=$(field_of "$clip" scroll); cl=$(field_of "$clip" client)
  if [ -n "$sc" ] && [ -n "$cl" ] && [ "$(dec "$sc")" -le "$(dec "$cl")" ] 2>/dev/null; then ok "$t" "内容不溢出不裁切（$clip）"; else bad "$t" "内容可能被裁切（$clip）"; fi
  # 几何口径补一刀：最低可见行底不许越过面板底（直接比真实框，堵掉 scroll/client 的 border+padding 2~3px 口子）
  fitln=$(fit_line "$t-def"); fslack=$(field_of "$fitln" slack); frows=$(field_of "$fitln" rows)
  if [ -n "$fslack" ] && [ "$(dec "$fslack")" -ge 0 ] 2>/dev/null; then ok "$t" "可见行都在面板内（slack=$fslack，行数=$frows）"; else bad "$t" "有可见行越过面板底（slack=${fslack:-无}，行数=${frows:-无}）"; fi
  # ⑥ 两张 PNG 非空
  for png in "$t-default.png" "$t-adv.png"; do
    b=$(shot_bytes "$png")
    if [ -n "$b" ] && [ "$b" -gt 1500 ] 2>/dev/null; then ok "$t" "$png 非空（$b B）"; else bad "$t" "$png 空或过小（${b:-无} B）"; fi
  done
done
echo "判据汇总：PASS $P / FAIL $F / SKIP $SKIP"
if [ "$F" -gt 0 ]; then echo "verdict=FAIL"; exit 1; fi
echo "verdict=PASS"
exit 0
