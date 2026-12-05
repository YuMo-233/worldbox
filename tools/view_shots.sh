#!/bin/bash
# 视角状态机门禁 G42/G43/G44/G45/G47/G48 的一键取证脚本。
#
# 前提：客户端已经用 ./gradlew runClient 起好、mcadb 能连上（默认 127.0.0.1:25599）。
# 用法：tools/view_shots.sh [overview|near|transition|seam|city|redcircle|g48|all]
# 截图一律落在 docs/debug_shots/（已 gitignore），脚本只打印路径与日志读数，不打开图。
set -u

ADB=${ADB:-"D:/app/mc-ai-scaffold/bin/mcadb.cmd"}
SHOTS=docs/debug_shots
LOG=run/logs/latest.log
STEP=${STEP:-1}

mkdir -p "$SHOTS"

cmd() { "$ADB" command "$1" >/dev/null 2>&1; }
tp() { cmd "/tp @s $1 $2 $3 ${4:-0} ${5:-0}"; }
shot() { "$ADB" shot -o "$SHOTS/$1" >/dev/null 2>&1 && echo "  shot $SHOTS/$1"; }
info() { cmd "/worldbox view info"; }
tail_read() { grep -a "视角状态：" "$LOG" | tail -1; }

wait_world() {
    for i in $(seq 1 90); do
        st=$("$ADB" status 2>/dev/null)
        if printf '%s' "$st" | tr -d '\r' | grep -q "sandbox"; then
            info
            line=$(tail_read)
            if printf '%s' "$line" | grep -q "目标格宽 V="; then
                echo "世界就绪（${i}×2s）：$line"
                return 0
            fi
        fi
        sleep 2
    done
    echo "世界 180 秒没就绪，不继续" >&2
    return 1
}

# 沙盘要 cheats 才认 /worldbox：aiscaffold 的 createWorld 只有 CREATIVE 才 allowCommands
create_world() {
    curl -s -X POST http://127.0.0.1:25599/api/game/create \
        -H "Content-Type: application/json" \
        -d '{"name":"viewstate","gamemode":"creative"}'
    echo
}

enter() {
    cmd "/worldbox enter"
    wait_world || exit 1
}

overview() {
    echo "== 俯瞰段"
    cmd "/worldbox view force auto"
    cmd "/worldbox pixel on"
    tp 512.5 300 512.5 0 90
    sleep 3
    info; sleep 1; info
    grep -a "视角状态：" "$LOG" | tail -2 | sed 's/^/  /'
    grep -a "远景 LOD：" "$LOG" | tail -1 | sed 's/^/  /'
    shot view-overview-1.png
    sleep 1
    info
    shot view-overview-2.png
}

near() {
    echo "== 近景段"
    cmd "/worldbox view force auto"
    tp 512.5 92 470 0 0
    sleep 4
    cmd "/worldbox pixel off"
    sleep 1
    info; sleep 1; info
    grep -a "视角状态" "$LOG" | tail -2 | sed 's/^/  /'
    grep -a "远景 LOD：" "$LOG" | tail -1 | sed 's/^/  /'
    shot view-near-1.png
}

transitions() {
    echo "== 渐变（下飞：俯瞰 → 近景）"
    tp 512.5 260 512.5 0 60
    sleep 3
    cmd "/worldbox view force near"
    sleep "0.$((STEP == 1 ? 15 : 25))"
    shot view-transition-down-1.png
    info
    sleep 2
    echo "== 渐变（上飞：近景 → 俯瞰）"
    cmd "/worldbox view force near"
    sleep 1
    cmd "/worldbox view force overview"
    sleep "0.$((STEP == 1 ? 15 : 25))"
    shot view-transition-up-1.png
    info
    cmd "/worldbox view force auto"
}

seam() {
    echo "== 近景接缝"
    tp 512.5 92 470 0 0
    sleep 3
    cmd "/worldbox pixel off"
    sleep 1
    info
    grep -a "视角状态" "$LOG" | tail -1 | sed 's/^/  /'
    shot view-seam-1.png
}

city() {
    echo "== 俯瞰段城市"
    cmd "/worldbox sim city found 600 600"
    sleep 3
    tp 700.5 300 700.5 0 45
    sleep 3
    cmd "/worldbox pixel on"
    sleep 1
    info
    grep -a "视角状态" "$LOG" | tail -1 | sed 's/^/  /'
    shot view-city-far-1.png
}

redcircle() {
    echo "== G47 红圈机位：mixin 关（before）→ 开（after）"
    tp 512.5 240 512.5 0 55
    sleep 3
    cmd "/worldbox pixel on"
    cmd "/worldbox view mixin off"
    sleep 2
    info
    shot view-redcircle-before.png
    cmd "/worldbox view mixin on"
    sleep 2
    info
    grep -a "视角状态" "$LOG" | tail -1 | sed 's/^/  /'
    shot view-redcircle-1.png
}

g48() {
    echo "== G48 升降序列（250 → 60 → 250，10 秒）"
    local dir=.tmp-g48
    mkdir -p "$dir"
    cmd "/worldbox view force auto"
    tp 512.5 250 512.5 0 60
    sleep 2
    for i in $(seq 1 6); do "$ADB" shot -o "$dir/up$i.png" >/dev/null 2>&1; sleep 0.4; done
    tp 512.5 60 512.5 0 10
    for i in $(seq 1 10); do "$ADB" shot -o "$dir/down$i.png" >/dev/null 2>&1; sleep 0.4; done
    tp 512.5 250 512.5 0 60
    for i in $(seq 1 6); do "$ADB" shot -o "$dir/back$i.png" >/dev/null 2>&1; sleep 0.4; done
    echo "  $dir 下 $(ls "$dir" | wc -l) 张"
}

if ! "$ADB" status 2>/dev/null | grep -qE '"player" *: *\{'; then
    echo "== 建世界（creative，才能用 /worldbox）"
    create_world
    for i in $(seq 1 60); do
        "$ADB" status 2>/dev/null | grep -qE '"player" *: *\{' && break
        sleep 2
    done
fi
enter
case "${1:-all}" in
    overview) overview ;;
    near) near ;;
    transition) transitions ;;
    seam) seam ;;
    city) city ;;
    redcircle) redcircle ;;
    g48) g48 ;;
    all) overview; near; transitions; seam; city; redcircle ;;
    *) echo "未知动作：$1" >&2; exit 1 ;;
esac
echo "完成"
