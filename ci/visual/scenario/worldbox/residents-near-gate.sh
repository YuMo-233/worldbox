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

# 近景档必须真的把居民算进近景档：近景=N，N 必须 > 0。
NEAR=$(grep -a "档位-近景" "$STRUCT" | grep -oaE "近景=[0-9]+" | head -1 | cut -d= -f2 || true)
if [ -z "${NEAR:-}" ] || [ "${NEAR:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 近景档人数为 0（相机没贴近居民，或快照层没开）：近景=${NEAR:-?}" >&2
    fail=1
else
    echo "[526] ✓ 近景档人数=$NEAR（>0，真实体渲染器这条链有活干）"
fi

if [ "$fail" -ne 0 ]; then
    echo "[526] 判据未通过" >&2
    exit 1
fi
echo "[526] 判据通过（像素层面的人工验收见 PR 描述）"

