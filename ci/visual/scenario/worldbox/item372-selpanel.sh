#!/usr/bin/env bash
# 薄壳：visual.yml 按 ci/visual/scenario/<scene>.sh 派发，场景正本在同名目录里。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec bash "$HERE/item372-selpanel/scenario.sh" "$@"
