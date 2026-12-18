#!/usr/bin/env bash
# Item 384 Phase A 场景共用的捏地形 / 读数 helper。
# 使用前需先 source three-cities.sh，并已设置 OUT / LOG。

SEA_LEVEL=66
TAN_HALF=0.7954
BOARD=1024

sculpt_raise() { # x z radius amount
    local reply
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 raise $3 $4")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
        *'"error":"timeout"'*)
            # 第一笔 / 服务端主线程忙时 mc.runCommand 30s 会判 timeout，命令已在服务端排队稍后执行；
            # 不能当失败退出，交给 wait_sculpt_seq 等它真的铺完。
            echo "  sculpt raise at $1 $2 r=$3 a=$4 已入队（RPC timeout，等服务端执行）"
            return 2 ;;
    esac
    echo "  【捏地形失败】raise at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

sculpt_lower() { # x z radius amount
    local reply
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 lower $3 $4")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
        *'"error":"timeout"'*)
            echo "  sculpt lower at $1 $2 r=$3 a=$4 已入队（RPC timeout，等服务端执行）"
            return 2 ;;
    esac
    echo "  【捏地形失败】lower at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

sculpt_flatten() { # x z radius amount
    local reply
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 flatten $3 $4")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
        *'"error":"timeout"'*)
            echo "  sculpt flatten at $1 $2 r=$3 a=$4 已入队（RPC timeout，等服务端执行）"
            return 2 ;;
    esac
    echo "  【捏地形失败】flatten at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

# 服务端「重发高度图 seq=N」日志的最大序号：finishForward 只在队列排空时触发。
sculpt_seq() {
    grep -a '重发高度图 seq=' "$LOG" 2>/dev/null |
        grep -ao 'seq=[0-9]*' | tail -1 | cut -d= -f2
}

wait_sculpt_seq() { # 起始序号 超时秒
    local base="${1:-0}" limit="${2:-240}" i now
    for ((i = 0; i < limit; i += 5)); do
        now=$(sculpt_seq)
        if [ -n "$now" ] && [ "$now" -gt "$base" ]; then
            echo "  heightmapSeq ${base} -> ${now}"
            return 0
        fi
        sleep 5
    done
    echo "  【警告】等 heightmapSeq 超过 ${base} 超时（${limit}s）" >&2
    return 1
}

# 发一笔 sculpt 并等高度图重发序号前进（服务端队列排空）后再发下一笔。
# rc=2 表示 RPC 已超时入队，必须等到 seq 前进；rc=0 只等 15s，
# 没前进说明该笔没有列被改动（例如已经压到高度下限）＝ no-op，不能死等 300s。
sculpt_after_wait() { # base rc
    local base="$1" rc="$2"
    if [ "$rc" -eq 0 ]; then
        wait_sculpt_seq "$base" 15 || echo "  该笔 sculpt 没有重发高度图（无列改变，按 no-op 继续）"
        return 0
    fi
    [ "$rc" -eq 2 ] || return 1
    wait_sculpt_seq "$base" 300 || return 1
}
sculpt_raise_wait() {
    local base rc
    base=$(sculpt_seq)
    sculpt_raise "$@"; rc=$?
    sculpt_after_wait "${base:-0}" "$rc"
}
sculpt_lower_wait() {
    local base rc
    base=$(sculpt_seq)
    sculpt_lower "$@"; rc=$?
    sculpt_after_wait "${base:-0}" "$rc"
}
sculpt_flatten_wait() {
    local base rc
    base=$(sculpt_seq)
    sculpt_flatten "$@"; rc=$?
    sculpt_after_wait "${base:-0}" "$rc"
}

# 把 vhh 变成相机 y：y = 海平面 + vhh / tan(fov/2)
vhh_to_y() { awk -v v="$1" -v s="$SEA_LEVEL" -v t="$TAN_HALF" 'BEGIN{printf "%d", s + v / t}'; }

# 发一批客户端 fx 开关命令，读最后一条 fx status 写进 ${OUT}/fx-readings.txt。
fx_apply() { # 标签 命令...
    local label="$1"
    shift
    local cmd line
    for cmd in "$@"; do
        cli "$cmd"
        sleep 0.5
    done
    sleep 1
    cli '/worldbox view fx status'
    sleep 1
    line=$(grep -a 'fx status' "$LOG" 2>/dev/null | tail -1)
    printf '%s\t%s\n' "$label" "${line:-（无 fx status）}" >>"$OUT/fx-readings.txt"
    echo "  $label：${line:-（无 fx status）}"
}

# 等服务端线程从首轮区块扫描里腾出来：/worldbox sculpt 的 RPC 内部 30s 超时，
# 扫描期间发会被判 timeout（命令其实稍后执行），场景不能把它当捏地形失败。
wait_server_idle() {
    local i reply streak=0
    for ((i = 1; i <= 12; i++)); do
        reply=$(VB_HTTP_TIMEOUT=45 vb_server_cmd '/list' 2>/dev/null || true)
        case "$reply" in
            *'"ok":true'*)
                streak=$((streak + 1))
                if [ "$streak" -ge 2 ]; then
                    echo "  服务端连续 2 次就绪（第 ${i} 次探测）"
                    return 0
                fi
                sleep 1
                ;;
            *)
                streak=0
                echo "  服务端仍忙（第 ${i} 次探测未回），等 10 秒"
                sleep 10
                ;;
        esac
    done
    echo "  【服务端长时间未就绪】" >&2
    return 1
}

# 捏远处的地形前先把相机/玩家挪到该点，让区块加载完再发 sculpt（否则远点区块未加载，
# 服务端线程会在区块加载/树的索引扫描上阻塞，sculpt RPC 30s 超时）。
fx_goto() { # x z [y]
    local wx="$1" wz="$2" wy="${3:-$(vhh_to_y 320)}"
    tp "$wx" "$wy" "$wz" 180 90
    # 区块异步加载/树索引扫描要到传送后十几秒才开始卡主线程，探测到一次就绪不够；
    # 先等过首轮扫描（约 50s），再用连续就绪探测兜底。
    sleep 75
    wait_server_idle || return 1
}

# 进入新世界 + 沙盘维度 + 冻结天气时间。
fx_enter_world() { # 世界名 种子
    local world="$1" seed="$2"
    echo "== 建世界（种子 $seed，创造） =="
    VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$world\",\"seed\":\"$seed\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
    echo
    sleep 3
    echo "== 进沙盘维度 + 冻结 =="
    srv '/execute as @a run worldbox enter'
    sleep 5
    wait_in_sandbox || true
    check_in_sandbox
    # 沙盘模拟默认 1 倍速在跑：不按住的话场景布置这几分钟里城市会长大、把刚捏好的水盆地坪重铺掉，
    # 还会每 5 秒发一次高度图把 sculpt 的 seq 等待搅乱。开场就钉在 0 倍速（暂停）。
    srv '/worldbox sim speed 0'
    srv '/gamemode spectator Dev'
    srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    cli '/yumoai hud off'
    sleep 1
    wait_server_idle || true
}

fx_ui_hide() {
    # 用 execute as Dev 让命令源是实际拍摄的玩家：控制台直接发 ui hud off 只改到空玩家那份设置，
    # 画面上的 HUD/名牌/疆域还留着，门禁取样会被界面文字污染。
    srv '/execute as Dev run worldbox ui hud off'
    srv '/execute as Dev run worldbox ui panel off'
    srv '/execute as Dev run worldbox ui labels off'
    srv '/execute as Dev run worldbox ui territory off'
    srv '/execute as Dev run worldbox ui armies off'
    sleep 12
}

fx_ui_show() {
    srv '/execute as Dev run worldbox ui hud on'
    srv '/execute as Dev run worldbox ui panel on'
    srv '/execute as Dev run worldbox ui labels on'
    srv '/execute as Dev run worldbox ui territory on'
    srv '/execute as Dev run worldbox ui armies on'
    sleep 2
}
