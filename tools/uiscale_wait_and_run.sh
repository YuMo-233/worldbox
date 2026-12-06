#!/usr/bin/env bash
# 先拿视觉槽，再等机器上别的 MC 客户端退场，最后跑 6 组取证。
#
# 为什么要等：mcgate 的「空闲回收」按 run 目录里最后一次 aiscaffold 请求计时，
# 别的 worker 刚起客户端还在加载时会被判成空闲、槽被回收，但它的客户端进程还活着。
# 这时直接 launch 会被 mcadb 以「another Minecraft client is already running」拒绝。
# 本脚本先以 --no-idle-check 拿到槽（防止第三方再抢），再等 `mc clients running: 0`，
# 然后交给 tools/uiscale_run_all.sh 跑三档。
#
# 用法：bash tools/uiscale_wait_and_run.sh
#   环境：WAIT_MAX_MIN（默认 60）最多等多少分钟；HOLD_MIN（默认 120）租约时长。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MCGATE="D:/app/mc-ai-scaffold/bin/mcgate.cmd"
HOLDER="aui-scale-wb"
WAIT_MAX_MIN="${WAIT_MAX_MIN:-60}"
HOLD_MIN="${HOLD_MIN:-120}"

say() { echo "[uiscale-wait $(date +%H:%M:%S)] $*"; }

say "=== 拿槽 holder=$HOLDER hold=${HOLD_MIN}min"
"$MCGATE" acquire --holder "$HOLDER" --kind visual --hold "$HOLD_MIN" \
  --run-dir "$ROOT/run" --no-idle-check 2>&1 | tr -d '\r' | tail -2

# 等别的客户端退场
deadline=$(( $(date +%s) + WAIT_MAX_MIN * 60 ))
last_renew=$(date +%s)
while :; do
  cnt=$("$MCGATE" status 2>&1 | tr -d '\r' | sed -n 's/^mc clients running: *//p')
  say "mc clients running=${cnt:-?}"
  [ "${cnt:-1}" = "0" ] && break
  if [ "$(date +%s)" -ge "$deadline" ]; then
    say "等满 ${WAIT_MAX_MIN} 分钟还有客户端在跑，放弃（槽仍在我手上，需要手动 release）"
    exit 1
  fi
  if [ $(( $(date +%s) - last_renew )) -ge 900 ]; then
    "$MCGATE" renew --holder "$HOLDER" --hold "$HOLD_MIN" 2>&1 | tr -d '\r' | tail -1
    last_renew=$(date +%s)
  fi
  sleep 20
done

say "=== 机器干净，开跑三档"
bash "$ROOT/tools/uiscale_run_all.sh"
rc=$?
say "=== run_all 退出码 $rc"
say "记得：mcadb stop + mcgate release --holder $HOLDER --kind visual"
exit $rc
