#!/usr/bin/env bash
set -uo pipefail
OUT="${VB_SHOT_DIR:-docs/debug_shots/residents-near}"
STRUCT="${VB_OUT_DIR:-build}/g526-struct.txt"
fail=0
echo "== Item 526 门禁 =="
for f in 01-near-player-city 02-near-ai-city 03-mid 04-far; do
    p="$OUT/$f.png"
    if [ -s "$p" ]; then
        echo "  有 $f.png"
    else
        echo "  【缺】$f.png" >&2
        fail=1
    fi
done
if [ -s "$STRUCT" ]; then
    echo "  档位读数："
    grep -a -E '居民 活跃|实体' "$STRUCT" || true
else
    echo "  【缺】读数 $STRUCT" >&2
    fail=1
fi
exit "$fail"
