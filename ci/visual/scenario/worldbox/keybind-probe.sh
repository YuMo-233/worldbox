#!/usr/bin/env bash
# 临时探针：确认 options.txt 里 mod 键位行到底有没有被客户端读进去（跑完删，不入库）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

RESULT="${VB_OUT_DIR:-build}/keybind-probe.txt"
: >"$RESULT"
note() { echo "$*" | tee -a "$RESULT"; }

note "== options.txt 进客户端之前 =="
OPTS="$VB_RUN_DIR/options.txt"
[ -f "$OPTS" ] && { note "存在：$OPTS"; grep -a "key_key" "$OPTS" | tee -a "$RESULT"; } || note "没有 $OPTS"
note "repo 基线里的键位行："; grep -a "key_key" "$HERE/options.txt" | tee -a "$RESULT"

bash "${VB_LIB_DIR:-$HERE/../../}/client.sh" start >/dev/null 2>&1 || note "客户端没起来"
sleep 5
vb_wait_client 60 && note "接口就绪" || note "接口没就绪"

# 外交键的手柄只在有玩家、有世界的时候生效，所以先建个世界
note "== 建世界 =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"keybind-probe\",\"seed\":\"20261206\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 15
vb_server_cmd "gamerule fallDamage false" >/dev/null 2>&1
sleep 5
r=$(vb_server_cmd "/execute as @a at @s run worldbox enter"); note "enter=$r"
sleep 10
note "state 世界=$(vb_get /api/screen/state | head -c 200)"

note "== 按 K，看会不会开外交面板 =="
r=$(vb_post /api/input/key '{"key":"K"}'); note "key K 返回=$r"
sleep 3
note "K 之后 state=$(vb_get /api/screen/state | head -c 220)"

note "== 按 L（产品默认键），对照 =="
r=$(vb_post /api/input/key '{"key":"J"}'); note "key J 返回=$r"
sleep 3
note "J 之后 state=$(vb_get /api/screen/state | head -c 220)"

note "== 按 L（原版成就键，也是产品默认键） ==="
r=$(vb_post /api/input/key '{"key":"L"}'); note "key L 返回=$r"
sleep 3
note "L 之后 state=$(vb_get /api/screen/state | head -c 220)"

note "== 客户端退出后 options.txt 被写成了什么 =="
bash "${VB_LIB_DIR:-$HERE/../../}/client.sh" stop >/dev/null 2>&1
sleep 3
[ -f "$OPTS" ] && grep -a "key_key" "$OPTS" | tee -a "$RESULT" || note "$OPTS 没了"

exit 0
