#!/usr/bin/env bash
# 门禁：Item 526 居民近景场景。硬判据：近景 / 特写拍摄时实体数>0（拍在实体存在时）、
# 特写档近景人数>0（相机落进近景半径，画面里的人由真实体渲染器画）、
# 四档纸片读数全为 0（手搓纸片人形层已删，本层不再画任何人形）、
# 中 / 远档图标点>0（人形删了以后靠点层接棒）、特写图手臂上下段语义对（肩=袖色、前臂=肉色）。
# 像素判据只做语义分类（见 residents-arm-gate.py），不校验 UV 数值 / 几何（调研报告明令不许动 UV）。
set -euo pipefail
OUT_DIR="${VB_OUT_DIR:-build}"
STRUCT="$OUT_DIR/residents-near-struct.txt"

if [ ! -s "$STRUCT" ]; then
    echo "[526] ✗ 找不到档位读数：$STRUCT" >&2
    exit 1
fi
echo "[526] 档位读数：$STRUCT"

fail=0
check() { # <标签> <grep 正则>
    if ! grep -qaE "$2" "$STRUCT"; then
        echo "[526] ✗ 读数缺失：$1" >&2
        fail=1
    else
        echo "[526] ✓ $1"
    fi
}
check "近景档读数" "档位-近景.*居民 活跃=[0-9]+"
check "中景档读数" "档位-中景.*居民 活跃=[0-9]+"
check "远景档读数" "档位-远景.*居民 活跃=[0-9]+"
check "特写档读数" "档位-特写.*居民 活跃=[0-9]+"
check "名册读数" "名册.*实体 [0-9]+ · 上限 [0-9]+ · 半径 [0-9]+格 · 名册 [0-9]+ 人"

# 硬判据：近景必须拍在实体存在时（近景拍摄时实体=N，N>0）。
# run 50997725732 教训：近景图拍在实体生成之前，画面里一个居民都没有，证据是空的。
# 场景现在先等实体再拍；这里查「是不是拍在实体在的时候」——真实依赖，不是改松。
NEAR_ENT=$(grep -a '近景拍摄时实体=' "$STRUCT" | head -1 | grep -oaE '实体=[0-9]+' | head -1 | cut -d= -f2 || true)
if [ -z "${NEAR_ENT:-}" ] || [ "${NEAR_ENT:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 近景拍摄时实体数为 0 或缺失：近景图里没有居民实体，证据无效" >&2
    fail=1
else
    echo "[526] ✓ 近景拍摄时实体数=$NEAR_ENT（>0，近景拍在实体存在时）"
fi

# 近景档读数（近景=N）是快照层统计，保留作读数、不作判据：近景自绘已删，
# 近景由真实体渲染器画；真实体渲染器这条链由构建门禁（build.yml）与人工看图（PR 描述）核对。
NEAR=$(grep -a "档位-近景" "$STRUCT" | grep -oaE "近景=[0-9]+" | head -1 | cut -d= -f2 || true)
echo "[526] 近景档人数=${NEAR:-?}（读数；绘制由真实体渲染器接管，见 PR 描述）"

# 特写档（近景半径内的机位）是 Item 526 的核心证据：相机推进近景半径后，近景档人数必须 >0，
# 且拍摄时实体数 >0。两个都是硬判据——近景=0 说明相机没落进实体半径，画面里没有真实体的像素，
# 近景改由真实体渲染器这条链路就没有证据，不能算通过。
TE_ENT=$(grep -a '特写拍摄时实体=' "$STRUCT" | head -1 | grep -oaE '实体=[0-9]+' | head -1 | cut -d= -f2 || true)
if [ -z "${TE_ENT:-}" ] || [ "${TE_ENT:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 特写拍摄时实体数为 0 或缺失：特写图里没有居民实体，证据无效" >&2
    fail=1
else
    echo "[526] ✓ 特写拍摄时实体数=$TE_ENT（>0）"
fi
TNEAR=$(grep -a "档位-特写" "$STRUCT" | grep -oaE "近景=[0-9]+" | head -1 | cut -d= -f2 || true)
if [ -z "${TNEAR:-}" ] || [ "${TNEAR:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 特写档近景人数为 0 或缺失：相机没落进近景半径，近景像素不是真实体渲染的" >&2
    fail=1
else
    echo "[526] ✓ 特写档近景人数=$TNEAR（>0，相机已落进近景半径）"
fi

# Item 526：手搓纸片人形层已彻底删除，快照层不再画任何人形（纸片=0 恒成立）。
# 三个透视档的「纸片」读数必须全是 0——非 0 说明还有人形 quad 在画，等于旧渲染器没删干净。
for TIER in 近景 中景 远景 特写; do
    PAPER=$(grep -a "档位-$TIER" "$STRUCT" | grep -oaE "纸片=[0-9]+" | head -1 | cut -d= -f2 || true)
    if [ -z "${PAPER:-}" ]; then
        echo "[526] ✗ $TIER 档缺少纸片读数" >&2
        fail=1
    elif [ "$PAPER" -ne 0 ] 2>/dev/null; then
        echo "[526] ✗ $TIER 档纸片=$PAPER（应为 0）：手搓人形层还在画" >&2
        fail=1
    else
        echo "[526] ✓ $TIER 档纸片=0（本层不画人形，由真实体 / 像素点层接管）"
    fi
done

# 中 / 远档必须有点层图标：人形 quad 删了之后，中远段的人只能靠像素点层的图标点接上，
# 图标=0 说明中远段没人，等于删干净了却没兜住。近景带里的人是真实体，点层按近景半径主动跳过，
# 特写档相机又贴得很近，这两档图标可能为 0，都不作判据。
for TIER in 中景 远景; do
    ICON=$(grep -a "档位-$TIER" "$STRUCT" | grep -oaE "图标=[0-9]+" | head -1 | cut -d= -f2 || true)
    if [ -z "${ICON:-}" ]; then
        echo "[526] ✗ $TIER 档缺少图标读数" >&2
        fail=1
    elif [ "$ICON" -le 0 ] 2>/dev/null; then
        echo "[526] ✗ $TIER 档图标=$ICON（应 >0）：中远段没有人形也没图标点" >&2
        fail=1
    else
        echo "[526] ✓ $TIER 档图标=$ICON（人形已删，图标点接棒）"
    fi
done

# 526 返工：手臂上下段语义判据（肩=袖色、前臂=肉色）。判据是逐像素的语义结果——竖向相邻对里
# 「袖色在上、肉色在下」必须占优，不是「UV 位置」这类几何断言（调研报告明令不许动 UV）。
# 图是 residents-near.sh 特写档拍的；找不到图就判失败，不静默跳过。
SHOT=""
for CAND in "$OUT_DIR/shots/residents-near-特写.png" "$OUT_DIR/residents-near-特写.png"; do
    if [ -f "$CAND" ]; then SHOT="$CAND"; break; fi
done
if [ -z "${SHOT:-}" ]; then
    SHOT=$(find "$OUT_DIR" -name 'residents-near-特写.png' -print 2>/dev/null | head -1 || true)
fi
if [ -z "${SHOT:-}" ]; then
    echo "[526] ✗ 找不到特写图 residents-near-特写.png（$OUT_DIR 下没有），手臂语义判据没法跑" >&2
    fail=1
else
    echo "[526] 手臂语义判据用图：$SHOT"
    if ! python3 "$(dirname "$0")/residents-arm-gate.py" "$SHOT"; then
        fail=1
    fi
fi

if [ "$fail" -ne 0 ]; then
    echo "[526] 判据未通过" >&2
    exit 1
fi
echo "[526] 判据通过（像素层面的人工验收见 PR 描述）"