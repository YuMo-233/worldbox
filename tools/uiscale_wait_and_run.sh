#!/bin/bash
# 历史脚本：早期版本先 acquire 再长时间等「机器上没有 MC 客户端」，这个流程是错的——
# mcgate 的 Clear-Expired 只要 run/aiscaffold-activity.txt 超过 4 分钟没更新就回收槽
# （`--no-idle-check` 写的 idlecheck 字段它根本不读），等 20 分钟槽早就没了。
# 现在真正的流程在 tools/uiscale_run_each.sh：开跑前 ensure_slot + 全程 keepalive。
set -u
cd "$(dirname "$0")/.." || exit 1
exec bash tools/uiscale_run_each.sh
