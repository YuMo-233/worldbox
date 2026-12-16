#!/bin/bash
# 视角状态机门禁 G42/G43/G44/G45/G47/G48 的一键取证脚本。
#
# 前提：客户端已经用 ./gradlew runClient 起好、mcadb 能连上。
# 用法：ADB="D:/app/mc-adb/bin/mcadb.cmd -s Dev" tools/view_shots.sh [overview|near|transition|seam|city|redcircle|g42|g44|g48|all]
# 截图一律落在 docs/debug_shots/（已 gitignore），脚本只打印路径与日志读数，不打开图。
set -u

ADB=${ADB:-"D:/app/mc-adb/bin/mcadb.cmd -s Dev"}

# adbc 一定要写成函数：把 "mb -s Dev" 整个字符串再加引号调用，
# 会被当成一个程序名，静默失败。
adbc() { D:/app/mc-adb/bin/mcadb.cmd -s Dev "$@"; }
SHOTS=docs/debug_shots
LOG=run/logs/latest.log
PLAYER=${PLAYER:-Dev}

mkdir -p "$SHOTS"

# 客户端指令（/worldbox view ...）走 client.command；服务端指令（/worldbox far|pixel|sim、/tp）走 mc.runCommand
ccmd() { adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
scmd() { adbc call mc.runCommand "{\"command\":\"$1\"}" >/dev/null 2>&1; }
# tp 必须走客户端指令 /tp @s：控制台执行 /tp 会把玩家送出沙盘维度。
tp() { ccmd "/tp @s $1 $2 $3 ${4:-0} ${5:-0}"; }
shot() { adbc shot -o "$SHOTS/$1" >/dev/null 2>&1 && echo "  shot $SHOTS/$1"; }
info() { ccmd "/worldbox view info"; }

# 收尾兜底（Item 88）：不管脚本怎么退出——正常跑完、某个函数 return 1、Ctrl-C——
# 都把视角强制档退回 auto。主路径上每个函数的末步本来就发 force auto（见各函数结尾），
# trap 只管「中途挂掉」这种半路退出：否则 forced 会跟着客户端留在那儿，
# 下一次换个维度/换个高度就按旧档跑（本次「近处巨大像素房子」就是这么来的）。
# 用 timeout 包一层：客户端已经没了也不至于把脚本卡死。
force_auto_on_exit() {
    timeout 10 adbc call client.command '{"command":"/worldbox view force auto"}' >/dev/null 2>&1 || true
}
trap force_auto_on_exit EXIT
# 日志是 GBK 编码：直接 grep 中文命中不了，必须先 iconv（-c 丢掉非法字节）。
logu() { iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null; }
view_line() { logu | grep -a "视角状态：" | tail -1; }
lod_line() { logu | grep -a "远景 LOD" | tail -1; }

# 每次动作前都确认还在沙盘里：控制台 tp 会把玩家送出维度，掉出去就重进。
ensure_sandbox() {
    for i in $(seq 1 15); do
        if adbc status 2>/dev/null | tr -d '\r' | grep -q "worldbox:sandbox"; then
            return 0
        fi
        ccmd "/worldbox enter"
        sleep 4
    done
    echo "  进不去沙盘，跳过" >&2
    return 1
}

wait_world() {
    for i in $(seq 1 90); do
        st=$(adbc status 2>/dev/null)
        if printf '%s' "$st" | tr -d '\r' | grep -q "worldbox:sandbox"; then
            info
            line=$(view_line)
            if printf '%s' "$line" | grep -q "目标格宽 V="; then
                echo "世界就绪（${i}×2s）"
                return 0
            fi
        fi
        sleep 2
    done
    echo "世界 180 秒没就绪，不继续" >&2
    return 1
}

create_world() {
    adbc call client.createWorld '{"name":"viewstate","gamemode":"creative"}' >/dev/null 2>&1
    echo "  建世界请求已发"
}

# 控制台跑 /worldbox enter 时 source.getPlayer() 为 null（这条指令要玩家执行），
# 所以用 execute as 把执行者换成玩家自己。
enter() {
    scmd "/execute as $PLAYER at $PLAYER run worldbox enter"
    wait_world || exit 1
}

# G42：读「真方块层 cancel」累计计数，俯瞰段静止 1 秒 >0，近景段 ==0
g42() {
    echo "== G42 真方块层 cancel 计数"
    local a b
    # 等状态真的切过去（渐变 300ms 走完），拿 progress 和状态名一起核对
    wait_phase() {
        local want=$1 i st line
        for i in $(seq 1 8); do
            info; sleep 1
            line=$(view_line)
            st=$(printf '%s' "$line" | sed -n 's/.*视角状态：\([A-Z]*\).*/\1/p')
            if [ "$st" = "$want" ] && printf '%s' "$line" | grep -q "progress=1.000\|progress=0.000"; then
                return 0
            fi
        done
        echo "  $want 没到位：$(view_line)" >&2
        return 1
    }
    ccmd "/worldbox view force overview"
    sleep 1
    wait_phase OVERVIEW || return 1
    info; sleep 1
    a=$(view_line | sed -n 's/.*cancel \([0-9]*\) 次.*/\1/p')
    sleep 1
    info; sleep 0.6
    b=$(view_line | sed -n 's/.*cancel \([0-9]*\) 次.*/\1/p')
    echo "  overview: t0=$a t1=$b delta=$(( ${b:-0} - ${a:-0} ))"
    ccmd "/worldbox view force near"
    sleep 1
    wait_phase NEAR || return 1
    info; sleep 1
    a=$(view_line | sed -n 's/.*cancel \([0-9]*\) 次.*/\1/p')
    sleep 1
    info; sleep 0.6
    b=$(view_line | sed -n 's/.*cancel \([0-9]*\) 次.*/\1/p')
    echo "  near:     t0=$a t1=$b delta=$(( ${b:-0} - ${a:-0} ))"
    ccmd "/worldbox view force auto"
}

overview() {
    echo "== 俯瞰段"
    tp 512.5 300 512.5 0 90
    sleep 4
    ccmd "/worldbox view force overview"
    scmd "/worldbox debug pixel on"
    sleep 2
    info; sleep 1; info
    view_line | sed 's/^/  /'
    lod_line | sed 's/^/  /'
    shot view-overview-1.png
    # 同机位对照：关掉 mixin 就把真方块画回来，两张的差异就是「俯瞰段藏真方块」的效果
    ccmd "/worldbox view mixin off"
    sleep 2
    info
    view_line | sed 's/^/  /'
    shot view-overview-2.png
    ccmd "/worldbox view mixin on"
    sleep 1
    ccmd "/worldbox view force auto"
    sleep 2
    echo "  机位 512.5 300 512.5"
}

near() {
    echo "== 近景段"
    tp 512.5 92 470 0 0
    sleep 4
    ccmd "/worldbox view force near"
    scmd "/worldbox debug pixel off"
    sleep 2
    info; sleep 1; info
    view_line | sed 's/^/  /'
    lod_line | sed 's/^/  /'
    shot view-near-1.png
    # G43：真方块、实体、方块实体都要在
    adbc call mc.getBlock '{"x":512,"y":70,"z":470}' 2>&1 | tr -d '\n' | head -c 200; echo
    adbc call mc.getEntities '{"x":512,"y":70,"z":470,"radius":64}' 2>&1 | tr -d '\n' | head -c 300; echo
    ccmd "/worldbox view force auto"
    sleep 2
}

transitions() {
    echo "== 渐变（往下飞：俯瞰 → 近景）"
    tp 512.5 260 512.5 0 60
    sleep 3
    ccmd "/worldbox view force near"
    sleep 0.15
    shot view-transition-down-1.png
    info
    sleep 2
    echo "== 渐变（往上飞：近景 → 俯瞰）"
    ccmd "/worldbox view force near"
    sleep 2
    ccmd "/worldbox view force overview"
    sleep 0.15
    shot view-transition-up-1.png
    info
    sleep 3
    ccmd "/worldbox view force auto"
}

seam() {
    echo "== 近景接缝"
    tp 512.5 92 470 0 0
    sleep 3
    ccmd "/worldbox view force near"
    scmd "/worldbox debug pixel off"
    sleep 2
    info
    view_line | sed 's/^/  /'
    shot view-seam-1.png
    ccmd "/worldbox view force auto"
    sleep 2
}

city() {
    echo "== 俯瞰段城市"
    # 沙盘模拟指令是服务端命令树：客户端那棵 worldbox 只带 view 子树，会把子命令吃掉，
    # 所以模拟指令只能走控制台 mc.runCommand。
    scmd "/worldbox sim city found 600 600"
    sleep 3
    tp 700.5 300 700.5 0 45
    sleep 3
    ccmd "/worldbox view force overview"
    scmd "/worldbox debug pixel on"
    sleep 2
    info
    view_line | sed 's/^/  /'
    shot view-city-far-1.png
    ccmd "/worldbox view force auto"
    sleep 2
}

redcircle() {
    echo "== G47 红圈机位：mixin 关（before）→ 开（after）"
    tp 512.5 240 512.5 0 55
    sleep 3
    ccmd "/worldbox view force overview"
    scmd "/worldbox debug pixel on"
    sleep 2
    ccmd "/worldbox view mixin off"
    sleep 2
    info
    view_line | sed 's/^/  /'
    shot view-redcircle-before.png
    ccmd "/worldbox view mixin on"
    sleep 2
    info
    view_line | sed 's/^/  /'
    shot view-redcircle-1.png
    ccmd "/worldbox view force auto"
    sleep 2
}

# G44：LOD 状态驱动
g44() {
    echo "== G44 LOD 档位"
    ccmd "/worldbox view force overview"
    sleep 2
    scmd "/worldbox far lod"
    sleep 1
    lod_line | sed 's/^/  overview /'
    view_line | sed 's/^/  overview /'
    ccmd "/worldbox view force near"
    sleep 2
    scmd "/worldbox far lod"
    sleep 1
    lod_line | sed 's/^/  near     /'
    view_line | sed 's/^/  near     /'
    # force 之后 400 ms 内目标就得变：force 完只等 0.4 s 就读一次
    ccmd "/worldbox view force overview"
    sleep 0.4
    scmd "/worldbox far lod"
    sleep 0.6
    echo -n "  +400ms " ; view_line
    lod_line | sed 's/^/  +400ms /'
    ccmd "/worldbox view force auto"
}

# G48：升降序列（250 → 60 → 250，约 10 秒），录像帧全落 .tmp-g48/，由 tools/g48_check.py 判像素占比
g48() {
    echo "== G48 升降序列"
    local dir=.tmp-g48
    rm -rf "$dir"; mkdir -p "$dir"
    ccmd "/worldbox view force auto"
    tp 512.5 250 512.5 0 60
    sleep 2
    for i in $(seq -w 1 8); do adbc shot -o "$dir/f$i.png" >/dev/null 2>&1; sleep 0.3; done
    tp 512.5 60 512.5 0 10
    for i in $(seq -w 9 24); do adbc shot -o "$dir/f$i.png" >/dev/null 2>&1; sleep 0.3; done
    tp 512.5 250 512.5 0 60
    for i in $(seq -w 25 32); do adbc shot -o "$dir/f$i.png" >/dev/null 2>&1; sleep 0.3; done
    echo "  $dir 下 $(ls "$dir" | wc -l) 帧"
}

screen_now() { timeout 15 adbc ui 2>/dev/null | grep -o '"screen":  "[^"]*"' | head -1 | sed 's/.*"\(net[^"]*\)"/\1/'; }

# 客户端可能停在第一次启动的无障碍向导，或读取存档时的实验性功能确认框
dismiss_screens() {
    local s
    for i in $(seq 1 20); do
        s=$(screen_now)
        case "$s" in
            *AccessibilityOnboardingScreen*) timeout 20 adbc call client.tap '{"x":213,"y":224}' >/dev/null 2>&1 ;;
            *BackupConfirmScreen*)           timeout 20 adbc call client.tap '{"x":293,"y":155}' >/dev/null 2>&1 ;;
            *) return 0 ;;
        esac
        sleep 2
    done
}

# 存档 run/saves/viewstate 已经建好（creative，allowCommands），只用 enterWorld 载入，
# 不要重新 createWorld：新建世界会替换掉现在的存档，也会打断正在跑的沙盘。
join_world() {
    dismiss_screens
    timeout 120 adbc call client.enterWorld '{"world":"viewstate"}' >/dev/null 2>&1
    echo "  载入存档 viewstate"
    for i in $(seq 1 90); do
        dismiss_screens
        adbc status 2>/dev/null | grep -qE '"player" *: *\{' && return 0
        sleep 2
    done
    echo "存档 180 秒没载入" >&2
    return 1
}

in_sandbox() { adbc status 2>/dev/null | tr -d '\r' | grep -q "worldbox:sandbox"; }

if ! adbc status 2>/dev/null | grep -qE '"player" *: *\{'; then
    join_world || exit 1
fi

case "${1:-all}" in
    overview|near|transition|seam|city|redcircle|g42|g44|g48)
        in_sandbox || enter
        "$1" ;;
    all)
        in_sandbox || enter
        g44; ensure_sandbox || exit 1
        overview; ensure_sandbox || exit 1
        g42; ensure_sandbox || exit 1
        near; ensure_sandbox || exit 1
        transitions; ensure_sandbox || exit 1
        seam; ensure_sandbox || exit 1
        city; ensure_sandbox || exit 1
        redcircle; ensure_sandbox || exit 1
        g48 ;;
    *) echo "未知动作：$1" >&2; exit 1 ;;
esac
echo "完成"
