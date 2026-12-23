#!/usr/bin/env bash
# Item 528 判据入口：群系模板生效（白桦城白桦木 / 丛林城丛林木 / 平原对照组走 tier 默认）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/archigenx-biomes-gate.py"
