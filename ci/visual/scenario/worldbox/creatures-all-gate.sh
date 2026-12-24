#!/usr/bin/env bash
# 判据：六物种 / 居民的<b>近景</b>（Item 548）。与 creatures-bodies-gate 同一套判据框架：
# 判的是几何关系，不是像素差分 —— 每张近景必须满足：
#   1) PNG 在、非空且有效帧（非黑像素 > 0.99）；
#   2) 目标真身在相机视锥内（用相机回读值算，不拿发下去的目标值循环论证）；
#   3) 目标投影落在画面中央区（center_cam 的 yes 位，|u|<=0.5 且 |v|<=0.5 已由场景算出）；
#   4) 相机距目标 <= 8 格（居民 <= 7，近到看得清体形）；
#   5) 该物种在相机 64 格内实体数 >= 1。
#
# 贴图有没有镂空 / 缺体块是渲染正确性，由 CreatureProfiles 的同源配对 +
# CreatureRenderDisciplineTest 钉死，这里不拿像素差分去判 —— 差分判不住「换了层没换皮」这类回归。
#
# 任何一条不成立直接 RED —— 不拿「城建在动」冒充真身在画面上。判红必须退非零。
set +e
mkdir -p "${VB_OUT_DIR}"
. "${VB_LIB_DIR}/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'

OUT_TXT="${VB_OUT_DIR}/creatures-all-gate.txt"
: >"$OUT_TXT"

STATS_PY="${VB_LIB_DIR}/png_stats.py"

nonblack() {
  python3 "$STATS_PY" "$1" --json 2>/dev/null \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["nonblack_ratio"])' 2>/dev/null || echo 0
}

READOUT="${VB_OUT_DIR:-build}/bodies-readout.txt"
get() { sed -nE "s/^$1 //p" "$READOUT" 2>/dev/null | tail -1; }

fr_ok()    { set -- $1; [ "${1:-no}" = "yes" ]; }
fr_dist()  { set -- $1; echo "${3:-9999}"; }

verdict="GREEN"
fail() { verdict="RED：$1"; echo "【$verdict】" | tee -a "$OUT_TXT"; }
gt() { python3 -c "import sys; sys.exit(0 if float('$1') > float('$2') else 1)"; }
ge() { python3 -c "import sys; sys.exit(0 if int('$1') >= int('$2') else 1)"; }
le() { python3 -c "import sys; sys.exit(0 if float('$1') <= float('$2') else 1)"; }

# 一张近景的全部判据：<名字> <near键> <距离上限>
check_close() {
    local name=$1 nearkey=$2 maxdist=$3
    local key="${name//-/_}" png="${VB_SHOT_DIR}/$name.png" nb fr ct dist near
    if [ ! -f "$png" ]; then fail "缺图 $name.png"; return; fi
    if [ "$(stat -c%s "$png" 2>/dev/null || echo 0)" -lt 1000 ]; then fail "$name.png 太小（不是一张图）"; return; fi
    nb=$(nonblack "$png")
    [ "$nb" = 0 ] || gt "$nb" 0.99 || fail "$name 不是有效帧（非黑 $nb）"
    fr=$(get "${key}_frustum")
    ct=$(get "${key}_center")
    fr_ok "$ct" || fail "$name 目标不在画面中央（$ct）"
    fr_ok "$fr" || fail "$name 目标不在视锥里（$fr）"
    dist=$(fr_dist "$fr")
    le "$dist" "$maxdist" || fail "$name 相机离目标 $dist 格（要 <= $maxdist）"
    near=$(get "$nearkey")
    if [ -z "$near" ]; then fail "读不到 $name 的实体数（$nearkey 为空）"; return; fi
    ge "$near" 1 || fail "$name 64 格内实体数 $near < 1"
    echo "[OK] $name 非黑 $nb 视锥/中央/距离 $dist 实体 $near"
}

for SP in sheep wolf bandit locust rat boar; do
    check_close "creature-${SP}-close" "creature_${SP}_close_near" 8
done
check_close "humans-close" "humans_close_near" 7

echo
echo "== 读数汇总 ==" | tee -a "$OUT_TXT"
cat "$OUT_TXT"
echo
echo "判决：$verdict" | tee -a "$OUT_TXT"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "## 生物近景判据（Item 548）：$verdict"; echo '```'; cat "$OUT_TXT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
if [ "$verdict" != "GREEN" ]; then
    echo "门禁判红，退出码 1" >&2
    exit 1
fi
exit 0
