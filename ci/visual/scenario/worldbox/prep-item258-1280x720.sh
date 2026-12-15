#!/usr/bin/env bash
# item 258 云端场景的运行时准备薄壳：1280×720 + guiScale 1（逻辑视口 1280×720）。
# 逻辑高 720 ≥ 300 → 命中放大档（行高 20px）；也必须 ≥ 400，否则四行会被小视口折叠档藏进角标。
set -euo pipefail
export WB_PREP_W=1280
export WB_PREP_H=720
export WB_PREP_SCALE=1
bash "$(dirname "${BASH_SOURCE[0]}")/prep-item258-common.sh"
