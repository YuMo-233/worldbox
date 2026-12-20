#!/usr/bin/env bash
# worldbox 专属判据入口：地形群系俯瞰组（Item 446）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-adb reusable workflow 的 gate_script 输入调用。
# 环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
#
# 判什么（只出数字，阈值写死在这里）：
#   ① 九张俯瞰图都在，且都非黑（非黑比例 >= 0.99）—— 否则拍的是天空/虚空；
#   ② 每张唯一颜色数 >= 50 —— 单色平面/空帧的颜色数远低于此，地形帧有几百；
#   ③ 九张图的 md5 互异数 >= 6 —— 证明相机真的移动了、拍到了不同地形的帧，不是一帧复读。
# 三条任一不成立就 verdict=RED 并 exit 1。
set +e
mkdir -p "${VB_OUT_DIR}"
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'

SHOTS="biome-center biome-ne biome-nw biome-se biome-sw biome-n biome-s biome-e biome-w"
STATS_PY="${VB_LIB_DIR}/png_stats.py"
[ -f "$STATS_PY" ] || STATS_PY="ci/visual/png_stats.py"

OUT_TXT="${VB_OUT_DIR}/terrain-biomes-gate.txt"
: >"$OUT_TXT"
verdict="GREEN"
fail() { verdict="RED：$1"; echo "【$verdict】" | tee -a "$OUT_TXT"; }

declare -a MD5S
for name in $SHOTS; do
    png="${VB_SHOT_DIR}/${name}.png"
    if [ ! -f "$png" ]; then
        fail "缺图：${name}.png"
        continue
    fi
    line=$(python3 "$STATS_PY" "$png" | head -1)
    echo "${name}: ${line}" >>"$OUT_TXT"
    unique=$(echo "$line" | grep -o 'unique=[0-9]*' | cut -d= -f2)
    nonblack=$(echo "$line" | grep -o 'nonblack=[0-9.]*' | cut -d= -f2)
    if [ "${unique:-0}" -lt 50 ]; then
        fail "${name} 唯一颜色数过低（${unique:-?} < 50），疑似单色平面/空帧"
    fi
    if ! python3 -c "import sys; sys.exit(0 if float('${nonblack:-0}') >= 0.99 else 1)"; then
        fail "${name} 非黑比例过低（${nonblack:-?} < 0.99），疑似天空/虚空帧"
    fi
    MD5S+=("$(md5sum "$png" | cut -d' ' -f1)")
done

distinct=$(printf '%s\n' "${MD5S[@]}" | sort -u | grep -c .)
echo "九张图 md5 互异数=${distinct}" >>"$OUT_TXT"
if [ "${distinct}" -lt 6 ]; then
    fail "帧互异数过低（${distinct} < 6），相机疑似没动 / 一帧复读"
fi

echo "【${verdict}】" | tee -a "$OUT_TXT"
[ -f "$OUT_TXT" ] && cat "$OUT_TXT" >>"$GITHUB_STEP_SUMMARY"
case "$verdict" in
    GREEN*) exit 0 ;;
    *) exit 1 ;;
esac
