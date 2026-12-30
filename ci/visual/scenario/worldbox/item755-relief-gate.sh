#!/usr/bin/env bash
set -euo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
python3 "$HERE/item755-relief-evidence.py" gate "${VB_OUT_DIR:?}/relief" "${VB_SHOT_DIR:?}"
