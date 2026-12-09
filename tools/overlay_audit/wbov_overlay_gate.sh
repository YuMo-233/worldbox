#!/usr/bin/env bash
# G-WBOV-07 判据入口：visual.yml 的 gate_script 槽是 `bash <脚本>` 跑的，所以判据主体
# 是同目录的 wbov_overlay_gate.py，这里只做 shell 包装（python3 在 workflow 里已装好）。
# 末尾一行 verdict=… 才是判据，非 0 退出 = 本次 visual 跑红。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
exec python3 "$HERE/wbov_overlay_gate.py" "$@"
