#!/usr/bin/env bash
# 薄壳：判据正本在同名目录里（visual.yml 的 gate_script 直接指向本文件）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec bash "$HERE/item372-parchment/gate.sh" "$@"