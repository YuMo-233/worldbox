# UI 取证脚本共用的客户端启停与定位。调用方已进入工作树根目录。
MCADB="D:/app/mc-adb/bin/mcadb.cmd"
LAUNCH_RECORD=run/.mcadb-launch.json

stop_client() {
    if [ -f "$LAUNCH_RECORD" ]; then
        "$MCADB" stop --project "$ROOT"
    fi
}

select_client() {
    local devices
    local selector=(--project .)
    if [ ! -f "$LAUNCH_RECORD" ] && [ -n "${1:-}" ]; then
        selector=(--port "$1")
    fi
    devices=$("$MCADB" devices --json "${selector[@]}") || return 1
    read -r CLIENT_PID CLIENT_SERIAL < <(python -c '
import json, sys
items = json.load(sys.stdin.buffer)["data"]["instances"]
if len(items) != 1 or items[0]["side"] not in ("client", "integrated"):
    sys.exit("未找到唯一匹配的客户端，请核对项目或 MCADB_PORT")
item = items[0]
sys.stdout.buffer.write("{} {}\n".format(item["pid"], item["id"]).encode())
' <<< "$devices")
}

launch_client() {
    local port
    # 默认让系统选空闲端口，分开的工作树可以同时启动。
    port=$(python - "${MCADB_PORT:-0}" <<'PY'
import socket
import sys

with socket.socket() as listener:
    listener.bind(("127.0.0.1", int(sys.argv[1])))
    sys.stdout.buffer.write(str(listener.getsockname()[1]).encode())
PY
    ) || return 1
    "$MCADB" launch --project "$ROOT" --port "$port" --show-window || return
    select_client
}

adbc() { "$MCADB" -s "$CLIENT_SERIAL" "$@"; }
