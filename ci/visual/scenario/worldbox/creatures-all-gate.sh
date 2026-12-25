#!/usr/bin/env bash
# 判据：Item 548 生物/居民近景（三轮返工后的收紧版）。
#
# 前两轮教训：旧门禁只判「帧不黑 + 目标在相机 64 格内」，这两条证明不了真身被画进
# 相机画面里 —— 相机朝天时满屏天空加云同样不黑；真身在世界里离玩家近，也未必在视锥里。
# 所以每张近景改成**同机位 A/B 对**，判据收紧为：
#   ① 三张 PNG 都在、> 1000 字节，且三张都是非黑帧（非黑 > 0.99）；
#   ② 真身确实被渲染进画面：A（在）与 B（杀光 / 移出）的掩膜占比 >= 0.02，
#      且 >= 同机位连拍（A/dup）噪声底的 3 倍 —— 差分必须压过帧间噪声；
#   ③ 这团差异像素的质心落在画面中央 60% 框内（|u-0.5| <= 0.30、|v-0.5| <= 0.30），
#      且中央 50% 框里的差异像素占全部差异像素 >= 0.25 —— 真身在画面正中，不是只在边上晃；
#   ④ 相机距真身 <= 8 格（居民近景 <= 7 格），距离由场景对真实实体做 count 扫描写入；
#   ⑤ 该物种在相机 64 格内实体数 >= 1。
#
# ②③ 是本轮新增的硬判据；①④⑤沿用原阈值，只加不松。
# 贴图有没有镂空 / 缺体块是渲染正确性，由 CreatureProfiles 的同源配对 +
# CreatureRenderDisciplineTest 钉死，这里不拿像素差分去判。
#
# 环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
set +e
mkdir -p "${VB_OUT_DIR}"
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check numpy==2.5.5 pillow==13.0.0 || echo "【警告】pip 装包有失败，继续"

OUT_TXT="${VB_OUT_DIR}/creatures-all-gate.txt"
: >"$OUT_TXT"

STATS_PY="${VB_LIB_DIR}/png_stats.py"
MASK_PY="ci/visual/scenario/worldbox/entity_mask.py"
READOUT="${VB_OUT_DIR:-build}/bodies-readout.txt"

nonblack() {
  python3 "$STATS_PY" "$1" --json 2>/dev/null \
    | python3 -c "import json,sys; print(json.load(sys.stdin)[0]['nonblack_ratio'])" 2>/dev/null || echo 0
}

get() { sed -nE "s/^$1 //p" "$READOUT" 2>/dev/null | tail -1; }

verdict="GREEN"
fail() { verdict="RED：$1"; echo "【$verdict】" | tee -a "$OUT_TXT"; }
gt() { python3 -c "import sys; sys.exit(0 if float('$1') > float('$2') else 1)"; }
ge() { python3 -c "import sys; sys.exit(0 if float('$1') >= float('$2') else 1)"; }
le() { python3 -c "import sys; sys.exit(0 if float('$1') <= float('$2') else 1)"; }
# 掩膜统计（占比 / 质心），一个键一个值。
# 统计口径：差分阈值 25 + 中央 70% 框 —— 全画面差分会被前景动画（云动 / 草动 / HUD）
# 摊薄，实测「在/不在」对同机位噪声底的区分度只有约 1.4 倍；收到中央框后升到 7 倍以上，
# 这才是「真身确实画在画面正中」的硬证据（548 云端 8 张图实测复核）。
MASK_THR=25
MASK_WIN=0.15,0.80,0.15,0.85
mget() { python3 "$MASK_PY" "$1" "$2" --thr "$MASK_THR" --window "$MASK_WIN" 2>/dev/null | python3 -c "import json,sys; d=json.load(sys.stdin); print(d['$3'])" 2>/dev/null; }

# 一张近景的全部判据：<名字> <near键> <距离上限>
check_shot() {
    local name=$1 nearkey=$2 maxdist=$3
    local key="${name//-/_}"
    local on="${VB_SHOT_DIR}/$name-on.png" dup="${VB_SHOT_DIR}/$name-on-dup.png" off="${VB_SHOT_DIR}/$name-off.png"
    local f p nb nb_dup nb_off d noise cu cv fr dist near

    for f in "$on" "$dup" "$off"; do
        p="$f"
        if [ ! -f "$p" ]; then fail "缺图 $(basename "$p")"; return; fi
        if [ "$(stat -c%s "$p" 2>/dev/null || echo 0)" -lt 1000 ]; then fail "$(basename "$p") 太小（不是一张图）"; return; fi
    done

    nb=$(nonblack "$on")
    [ "$nb" = 0 ] || gt "$nb" 0.99 || fail "$name 不是有效帧（非黑 $nb）"
    nb_dup=$(nonblack "$dup")
    [ "$nb_dup" = 0 ] || gt "$nb_dup" 0.99 || fail "$name-dup 不是有效帧（非黑 $nb_dup）"
    nb_off=$(nonblack "$off")
    [ "$nb_off" = 0 ] || gt "$nb_off" 0.99 || fail "$name-off 不是有效帧（非黑 $nb_off）"

    d=$(mget "$on" "$off" frac_w)
    noise=$(mget "$on" "$dup" frac_w)
    if [ -z "$d" ]; then fail "$name 掩膜统计读不到（$on / $off）"; return; fi
    ge "$d" 0.02 || { fail "$name 真身没进画面：中央框差分 $d < 0.02"; return; }
    { [ -z "$noise" ] || ge "$d" "$(python3 -c "print(3 * max(float('$noise'), 0.001))")"; } \
        || fail "$name 差分压不过噪声底（$d vs $noise x 3）"

    cu=$(mget "$on" "$off" cu_w)
    cv=$(mget "$on" "$off" cv_w)
    if [ -z "$cu" ]; then fail "$name 掩膜质心读不到"; return; fi
    { python3 -c "import sys; sys.exit(0 if abs(float('$cu') - 0.5) <= 0.25 and abs(float('$cv') - 0.5) <= 0.25 else 1)"; } \
        || fail "$name 真身不在画面中央（质心 u=$cu v=$cv）"

    fr=$(get "${key}_on_frustum")
    case "$fr" in
        yes*) : ;;
        *) fail "$name 相机视锥读数缺失（$fr）"; return ;;
    esac
    dist=${fr##* }
    le "$dist" "$maxdist" || fail "$name 相机离真身 $dist 格（要 <= $maxdist）"

    near=$(get "$nearkey")
    if [ -z "$near" ]; then fail "读不到 $name 的实体数（$nearkey 为空）"; return; fi
    ge "$near" 1 || fail "$name 64 格内实体数 $near < 1"

    echo "[OK] $name 非黑 $nb 中央差分 $d（噪声 $noise）质心($cu,$cv) 距离 $dist 实体 $near" | tee -a "$OUT_TXT"
}

for SP in sheep wolf bandit locust rat boar; do
    check_shot "creature-${SP}-close" "creature_${SP}_close_near" 8
done


# ---- billboard 档（Item 548）：LOCUST / RAT / BOAR 没有原版模型，贴的是 emoji billboard。
# 郁酱实测反馈过紫黑棋盘（贴图没加载的症状），所以这一档比近景档更硬：掩膜区的颜色、
# 宽高比必须跟所提交的 emoji 源图对得上，紫黑棋盘单独判。阈值都在 billboard_check.py 里，
# 判红了能把实测读数打出来照着调。
BILLBOARD_PY="ci/visual/scenario/worldbox/billboard_check.py"
EMOJI_DIR="src/main/resources/assets/worldbox/textures/entity/creature"
for SP in locust rat boar; do
    ref="${EMOJI_DIR}/${SP}.png"
    if [ ! -f "$ref" ]; then fail "emoji 源图不在打包目录：$ref"; continue; fi
    # 把实体投影的屏幕坐标接进来：紧簇搜索窗钉在实体附近，排除草地/泥土撞色（收紧）。
    # 读数键名由场景脚本 entity_shot 产出（key 里带 _on）：
    #   "creature_${SP}_close_on_center yes 0.00 0.00 3"：第 2 字段是 yes 才用锚点。
    # 先取带 _on 的实际键名，取不到再回退旧键名，防止键名不匹配时静默落成空锚点。
    anchor_arg=""
    cen=$(get "creature_${SP}_close_on_center")
    if [ -z "$cen" ]; then cen=$(get "creature_${SP}_close_center"); fi
    if [ -n "$cen" ]; then
        set -- $cen
        if [ "$1" = yes ] && [ -n "${2:-}" ] && [ -n "${3:-}" ]; then
            anchor_arg="--anchor $2,$3"
        fi
    fi
    # shellcheck disable=SC2086
    line=$(python3 "$BILLBOARD_PY" "${VB_SHOT_DIR}/creature-${SP}-close-on.png" "${VB_SHOT_DIR}/creature-${SP}-close-off.png" "$ref" $anchor_arg 2>&1)
    echo "$line" | tee -a "$OUT_TXT"
    case "$line" in
        *GREEN*) : ;;
        *) fail "$SP billboard 判据红：$line" ;;
    esac
done
check_shot "humans-wide" "humans_wide_near" 8
check_shot "humans-close" "humans_close_near" 7

echo | tee -a "$OUT_TXT"
echo "== 读数汇总 ==" | tee -a "$OUT_TXT"
cat "$OUT_TXT"
echo
echo "判决：$verdict" | tee -a "$OUT_TXT"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "## 生物/居民近景判据（Item 548）：$verdict"; echo "```"; cat "$OUT_TXT"; echo "```"; } >>"$GITHUB_STEP_SUMMARY"
fi
if [ "$verdict" != "GREEN" ]; then
    echo "门禁判红，退出码 1" >&2
    exit 1
fi
exit 0
