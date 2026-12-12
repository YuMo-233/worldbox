#!/usr/bin/env bash
# 判据：真身（人 / 兽）的体态与朝向（Item 211）。
#
# 判的是**几何关系**，不是像素差分 —— 理由写在 creatures-bodies.sh 头部：
# 主人不许回看图，那就必须让「画面里真的有这个身体、而且朝着该朝的方向」可被读数证明。
# 场景脚本每拍一张就把「相机在哪、目标在哪、目标在不在视锥里」写进 bodies-readout.txt，
# 本脚本只认这几行 + 帧有效性：
#
#   1) 四张 PNG 都要在，且非黑比例 >= 0.99（有效帧）
#   2) 四张图的主体都要落在画面**中间一半**（投到屏幕 |u|<=0.5 且 |v|<=0.5）
#   3) 野兽宽景：真身 >= 3，且最近一只羊落在视锥内
#   4) 野兽近景：目标在视锥内，且相机距目标 <= 8 格（近到看得清体形）
#   5) 居民宽景/近景：实体数 >= 1，目标落在视锥内；近景距离 <= 7 格
#
# 任何一条不成立直接 RED —— 不拿「城建在动」冒充真身在画面上。
#
# 判红必须退非零：本脚本是要真拦的门禁，不跟 g167-gate.sh 学 spike 期「只出数字、恒 exit 0」
# —— 那种写法下判据全红、job 还是绿的，属于假绿。
set +e
mkdir -p "${VB_OUT_DIR}"
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'

OUT_TXT="${VB_OUT_DIR}/creatures-bodies-gate.txt"
: >"$OUT_TXT"

STATS_PY="${VB_LIB_DIR}/png_stats.py"

nonblack() {
  python3 "$STATS_PY" "$1" --json 2>/dev/null \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["nonblack_ratio"])' 2>/dev/null || echo 0
}

READOUT="${VB_OUT_DIR}/bodies-readout.txt"
get() { sed -nE "s/^$1 //p" "$READOUT" 2>/dev/null | tail -1; }

# 视锥 / 中央区行格式都是 "yes|no 第一指标 第二指标 距离"（第一段 yes/no 共用）。
# 中央区的第一指标是 u/v 归一化坐标：|u|<=0.5 且 |v|<=0.5 才算在画面中间。
fr_ok()    { set -- $1; [ "${1:-no}" = "yes" ]; }
fr_dist()  { set -- $1; echo "${3:-9999}"; }
# 真身 / 实体数：从整段回包里抠「真身 N」「实体 N」。
cnt() { printf '%s' "$1" | sed -nE "s/.*$2 ([0-9]+).*/\1/p" | tail -1; }

beast_wide_count_raw=$(get beasts_wide_count)
beast_wide_n=$(cnt "$beast_wide_count_raw" 真身)
human_wide_count_raw=$(get humans_wide_count)
human_wide_n=$(cnt "$human_wide_count_raw" 实体)

bw_fr=$(get beasts_wide_frustum)
bc_fr=$(get beasts_close_frustum)
hw_fr=$(get humans_wide_frustum)
hc_fr=$(get humans_close_frustum)
bw_ct=$(get beasts_wide_center)
bc_ct=$(get beasts_close_center)
hw_ct=$(get humans_wide_center)
hc_ct=$(get humans_close_center)

nb_bw=$(nonblack "$VB_SHOT_DIR/beasts-wide.png")
nb_bc=$(nonblack "$VB_SHOT_DIR/beasts-close.png")
nb_hw=$(nonblack "$VB_SHOT_DIR/humans-wide.png")
nb_hc=$(nonblack "$VB_SHOT_DIR/humans-close.png")

{
    echo "== 读数 =="
    echo "beasts_wide_count_raw  ${beast_wide_count_raw:-（无）}"
    echo "  => 真身 $beast_wide_n"
    echo "humans_wide_count_raw  ${human_wide_count_raw:-（无）}"
    echo "  => 实体 $human_wide_n"
    echo
    echo "== 视锥 =="
    echo "beasts_wide   ${bw_fr:-（无）}"
    echo "beasts_close  ${bc_fr:-（无）}"
    echo "humans_wide   ${hw_fr:-（无）}"
    echo "humans_close  ${hc_fr:-（无）}"
    echo
    echo "== 中央区（主体投到屏幕，|u|<=0.5 且 |v|<=0.5 才算在画面中间） =="
    echo "beasts_wide   ${bw_ct:-（无）}"
    echo "beasts_close  ${bc_ct:-（无）}"
    echo "humans_wide   ${hw_ct:-（无）}"
    echo "humans_close  ${hc_ct:-（无）}"
    echo
    echo "== 非黑比例（>= 0.99 才算有效帧） =="
    echo "beasts-wide   $nb_bw"
    echo "beasts-close  $nb_bc"
    echo "humans-wide   $nb_hw"
    echo "humans-close  $nb_hc"
} | tee -a "$OUT_TXT"

verdict="GREEN"
fail() { verdict="RED：$1"; echo "【$verdict】" | tee -a "$OUT_TXT"; }
gt() { python3 -c "import sys; sys.exit(0 if float('$1') > float('$2') else 1)"; }
ge() { python3 -c "import sys; sys.exit(0 if int('$1') >= int('$2') else 1)"; }
le() { python3 -c "import sys; sys.exit(0 if float('$1') <= float('$2') else 1)"; }

# 1) 四张图必须在，且是有效帧
for f in beasts-wide beasts-close humans-wide humans-close; do
    if [ ! -f "$VB_SHOT_DIR/$f.png" ]; then
        fail "缺图 $f.png"
    elif [ "$(stat -c%s "$VB_SHOT_DIR/$f.png" 2>/dev/null || echo 0)" -lt 1000 ]; then
        fail "$f.png 太小（不是一张图）"
    fi
done
[ "$nb_bw" = 0 ] || gt "$nb_bw" 0.99 || fail "beasts-wide 不是有效帧（非黑 $nb_bw）"
[ "$nb_bc" = 0 ] || gt "$nb_bc" 0.99 || fail "beasts-close 不是有效帧（非黑 $nb_bc）"
[ "$nb_hw" = 0 ] || gt "$nb_hw" 0.99 || fail "humans-wide 不是有效帧（非黑 $nb_hw）"
[ "$nb_hc" = 0 ] || gt "$nb_hc" 0.99 || fail "humans-close 不是有效帧（非黑 $nb_hc）"

# 2) 主体得落在画面**中间一半**：视锥是「在画面里」，中央区是「在画面中间」。
# 四张图逐张卡 —— 只算实体数会把「人贴在画面边角上」也判绿。
fr_ok "$bw_ct" || fail "野兽宽景：主体不在画面中央（$bw_ct）"
fr_ok "$bc_ct" || fail "野兽近景：主体不在画面中央（$bc_ct）"
fr_ok "$hw_ct" || fail "居民宽景：主体不在画面中央（$hw_ct）"
fr_ok "$hc_ct" || fail "居民近景：主体不在画面中央（$hc_ct）"

# 3) 野兽宽景：同屏真身 >= 3，且最近一只在视锥里
[ -n "$beast_wide_n" ] || fail "读不到野兽真身数（beasts_wide_count 为空）"
[ -n "$beast_wide_n" ] && { ge "$beast_wide_n" 3 || fail "野兽宽景同屏真身只有 $beast_wide_n 只（要 >= 3）"; }
fr_ok "$bw_fr" || fail "野兽宽景：最近的羊不在视锥里（$bw_fr）"

# 4) 野兽近景：在视锥里且 <= 8 格
fr_ok "$bc_fr" || fail "野兽近景：目标不在视锥里（$bc_fr）"
le "$(fr_dist "$bc_fr")" 8 || fail "野兽近景：相机离目标 $(fr_dist "$bc_fr") 格（要 <= 8）"

# 5) 居民：实体 >= 1，目标在视锥里；近景 <= 7 格
[ -n "$human_wide_n" ] || fail "读不到居民实体数（humans_wide_count 为空）"
[ -n "$human_wide_n" ] && { ge "$human_wide_n" 1 || fail "居民宽景实体数 0（城#1 附近没生成真身）"; }
fr_ok "$hw_fr" || fail "居民宽景：目标不在视锥里（$hw_fr）"
fr_ok "$hc_fr" || fail "居民近景：目标不在视锥里（$hc_fr）"
le "$(fr_dist "$hc_fr")" 7 || fail "居民近景：相机离目标 $(fr_dist "$hc_fr") 格（要 <= 7）"

echo
echo "判决：$verdict" | tee -a "$OUT_TXT"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "## 真身体态判据：$verdict"; echo '```'; cat "$OUT_TXT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
if [ "$verdict" != "GREEN" ]; then
    echo "门禁判红，退出码 1" >&2
    exit 1
fi
exit 0
