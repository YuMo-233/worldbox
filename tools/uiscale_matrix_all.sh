#!/bin/bash
# 6 组「窗口 × 档位」一次跑完（Item 117）。每组之间续租窗口槽。
set -u
GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
cd "$(dirname "$0")/.." || exit 1
while read -r scale w h; do
    [ -z "${scale:-}" ] && continue
    $GATE renew --holder aui-scale-wb --hold 30 >/dev/null 2>&1
    echo "===== point guiScale=$scale window=${w}x${h} $(date +%H:%M:%S)"
    bash tools/uiscale_matrix.sh "$scale" "$w" "$h" 2>&1 | sed "s/^/  /"
done <<'POINTS'
1 1536 864
2 1536 864
3 1536 864
2 854 480
2 1024 768
2 1280 548
POINTS
echo "===== all done $(date +%H:%M:%S)"
