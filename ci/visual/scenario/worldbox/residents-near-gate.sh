#!/usr/bin/env bash
# 门禁：Item 526 居民近景场景。硬判据：近景拍摄时实体数>0（证明近景拍在实体存在时）、
# 中/远档纸片>0（纸片档正常出图）。
# 不校验像素（模型朝向 / 村民外形由人眼看图确认，见 PR 描述）。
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

# 中/远档必须真画出纸片居民（纸片=N，N > 0），证明快照层纸片档在正常出图。
PAPER=$(grep -a "档位-中景" "$STRUCT" | grep -oaE "纸片=[0-9]+" | head -1 | cut -d= -f2 || true)
if [ -z "${PAPER:-}" ] || [ "${PAPER:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 中景档纸片人数为 0：纸片渲染没出图" >&2
    fail=1
else
    echo "[526] ✓ 中景档纸片人数=$PAPER（>0，纸片档正常）"
fi

if [ "$fail" -ne 0 ]; then
    echo "[526] 判据未通过" >&2
    exit 1
fi
echo "[526] 判据通过（像素层面的人工验收见 PR 描述）"
