#!/bin/bash
# 覆盖层审计总控：逐组启动客户端，按窗口和档位取证，结束时关客户端。
#
# 用法：bash tools/overlay_audit_driver.sh [spec ...]
#   spec 形如 "1 1536x864"（默认就是工单要的三组：1536×864@1、1536×864@3、854×480@2）。
set -u

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
source tools/uiscale_client.sh

SPECS=("$@")
if [ ${#SPECS[@]} -eq 0 ]; then
    SPECS=("1 1536x864" "3 1536x864" "2 854x480")
fi

say() { echo "[driver] $*"; }

cleanup() {
    say "== 清理：关客户端"
    stop_client
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

say "== 取证"
for spec in "${SPECS[@]}"; do
    scale=${spec%% *}
    window=${spec#* }
    say "---- guiScale=$scale window=$window"
    if ! bash tools/overlay_audit_matrix.sh "$scale" "$window"; then
        say "该组失败：$scale $window"
        exit 4
    fi
done
say "== 全部完成"
