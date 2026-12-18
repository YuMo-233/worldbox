#!/usr/bin/env bash
# Item 409 上帝面板底部收纳条 —— 外层薄壳，正本在 item409-god-dock/scenario.sh
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec bash "$HERE/item409-god-dock/scenario.sh" "$@"
