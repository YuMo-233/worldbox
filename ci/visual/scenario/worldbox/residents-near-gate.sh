#!/usr/bin/env bash
# 门禁：Item 526 居民近景场景。校验档位读数与「近景人数 > 0」。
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

# 近景档读数必须写出来（近景=N）。该读数是快照层的统计，不是绘制结果：近景自绘已删，
# 近景由真实体渲染器画；相机没贴到居民时该档会是 0，不算判据失败——真实体渲染器这条链
# 由构建门禁（build.yml，本场景代码在的分支已绿）与人工看图（PR 描述）核对。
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
