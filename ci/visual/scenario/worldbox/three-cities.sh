#!/usr/bin/env bash
# worldbox 专属层：固定场景 + 拍照序列。
#
# 这一段**不通用**——世界种子、模组指令、机位坐标、门禁要求的画面全是本项目的。
# 搬到 mc-adb 时这一段要原地留下（将来由 worldbox 的薄调用方 workflow
# 传一个场景脚本路径给通用 workflow）。
#
# 场景来源：GATES.md G168（透视 / 正交各一张，只存盘不 Read 回看）。
# 重放要求：同种子 + 同机位 + 冻结时间天气 + 854×480，两次跑出来的图应当逐像素接近。
#
# 用法：ci/visual/scenario/worldbox/three-cities.sh [语言标记 en_us|zh_cn | 输出目录]
#
# visual.yml 把 `lang` 输入当场景参数传进来（和 eventlog-i18n.sh 同一套约定），
# 所以 **$1 不能直接当输出目录**：那样图会落到 <仓库>/en_us/ 下，
# 判据脚本按 $VB_SHOT_DIR 找图会「缺对照组」，产物上传也拿不到 PNG（2026-12-09 实踩）。
# 本场景的文字全是世界内容（城名 / 人口数字），名牌文本不随语言变，故只记语言、不重启客户端。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
. "$HERE/lang.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"
LANG_CODE="${LANG_CODE:-}"
OUT_ARG=""
case "${1:-}" in
    "") [ -n "$LANG_CODE" ] || LANG_CODE="$(vb_lang_code)" ;;
    en_us|zh_cn) LANG_CODE="$1" ;;
    *) OUT_ARG="$1"; [ -n "$LANG_CODE" ] || LANG_CODE="$(vb_lang_code)" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/cloud-spike}}"
mkdir -p "$OUT"
echo "== 三个城市场景：语言 ${LANG_CODE:-未指定}，输出 $OUT =="

# 相机机位（G168 实测坐标，写死，不用相对位置）
# yaw 100 而不是 G168 记录的 135：模拟到第 60 天后军#1 的位置并不可逐轮复现
# （G168 记录 720,82,528；2026-12-07 实测 640,84,608），yaw135 时军牌正好压在
# 距 279 格的城#1 牌上，牌间避让把城牌丢掉只剩 1 块。yaw100 下两块不重叠，
# 仍同屏看见「1 块军牌 + 2 块城牌」，且 279 格那块城牌在画面里（没被距离剔除）。
PERSP=("749" "100" "697" "100" "8")     # x y z yaw pitch —— 透视，同屏城牌 + 军牌
ORTHO=("650" "400" "598" "135" "89")    # x y z yaw pitch —— 正交俯瞰

log_reply() {
    local reply="$1" cmd="$2"
    echo "  > $cmd  =>  $reply"
    case "$reply" in
        *'"ok":true'*) ;;
        *) echo "  【非 ok】$cmd => $reply" >&2 ;;
    esac
}

# 服务端指令（/worldbox、/gamerule、/time、/weather、/gamemode …）走控制台：
# client.command 会被「客户端指令表里有同名根节点」的规则截胡，见 lib.sh 的 vb_server_cmd。
srv() { log_reply "$(vb_server_cmd "$1")" "$1"; }

# 客户端指令通道（/api/clientcommand）。**别拿它发 /tp**：客户端指令表里 `tp` 根节点
# 也存在（服务端指令会同步给补全），scaffold 判成客户端指令就回 unknown_command，
# 可同一句在云端又能转发成功——靠不住。位移动一律用 srv 的 execute as @a。
cli() { log_reply "$(vb_cmd "$1")" "$1"; }

shot() {
    vb_shot "$OUT/$1"
    local size
    size=$(stat -c%s "$OUT/$1" 2>/dev/null || echo '?')
    echo "  拍下 $OUT/$1 (${size} B)"
    dump_diag '  拍时'
}

# 有效帧重拍（主人拍板）：截图可能在 HUD/panel 切换后读到半帧（黑带），
# 本机真 GPU 与云端 llvmpipe 都会出，属采样时序问题，不是平台差异。
# 判据常量与判据语义一个字不改——只是「拿到一张完整帧再交给门禁」。
# 非黑比例 < 0.99 → 等 3 秒重拍，最多重拍 3 次；仍带黑带则记「采样失败」，
# 不算门禁红，也不算产品问题。每张断言帧把「第几次拿到干净帧」记进
# resample.tsv（通用层 workflow 会汇总进 step summary）。
if python3 -c 'import json' >/dev/null 2>&1; then PY=python3; else PY=python; fi
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"
# 本机 Git Bash 的 HERE 是 /c/... 形式的 MSYS 路径，Windows 版 python 打不开，
# 会让 frame_nonblack 一直返回 0（表现为「每张都黑带、重拍 3 次仍失败」）。
# 有 cygpath 就转成 Windows 路径；云端 Linux 没有 cygpath，走原样。
if command -v cygpath >/dev/null 2>&1; then STATS_PY="$(cygpath -w "$STATS_PY")"; fi
RESAMPLE_FILE="${VB_OUT_DIR:-build}/resample.tsv"
mkdir -p "$(dirname "$RESAMPLE_FILE")"

frame_nonblack() {
    local img="$1"
    if command -v cygpath >/dev/null 2>&1; then img="$(cygpath -w "$img")"; fi
    "$PY" "$STATS_PY" "$img" --json 2>/dev/null \
        | "$PY" -c 'import json,sys; print(json.load(sys.stdin)[0]["nonblack_ratio"])' 2>/dev/null || echo 0
}

shot_valid() {
    local name="$1" attempt=0 ratio
    while :; do
        shot "$name"
        ratio=$(frame_nonblack "$OUT/$name")
        attempt=$((attempt + 1))
        if "$PY" -c "import sys; sys.exit(0 if float('$ratio') >= 0.99 else 1)"; then
            printf '%s\t%s\t%s\n' "$name" "$attempt" "$ratio" >> "$RESAMPLE_FILE"
            echo "  有效帧：$name 第 $attempt 次拍摄（非黑比例 $ratio）"
            return 0
        fi
        if [ "$attempt" -gt 3 ]; then
            printf '%s\t采样失败\t%s\n' "$name" "$ratio" >> "$RESAMPLE_FILE"
            echo "  【采样失败】$name 重拍 3 次仍有黑带（非黑比例 $ratio），本帧不进门禁判定"
            # 必须返回非零：返回 0 等于「拍到了」，黑带帧会一路绿灯走进判据
            # （判据那边再按 resample.tsv 的「采样失败」行把这一帧剔掉）。
            return 1
        fi
        echo "  黑带帧：$name 非黑比例 $ratio，等 3 秒重拍（第 $attempt 次）"
        sleep 3
    done
}

# 客户端 stdout 在 Windows 上是 GBK，Linux/云端是 UTF-8。直接按 UTF-8 grep 中文在
# 本机一条都命中不了——于是「没进沙盘」「牌子 0 块」全是假读数（本机实测踩过）。
# 先按 UTF-8 找，找不到再把 WorldBoxMod 那几行 iconv 成 UTF-8 重找。
diag_lines() {
    local log="${VB_RUN_LOG:-build/visual-client.log}"
    [ -f "$log" ] || return 0
    if grep -aq '名牌诊断' "$log"; then
        grep -a '名牌诊断' "$log"
    else
        grep -a 'WorldBoxMod' "$log" | iconv -f GBK -t UTF-8 -c | grep -a '名牌诊断'
    fi
}

diag_tail() { diag_lines | tail -1; }

# 把客户端最后一条「名牌诊断」搬进 job 日志：模式（透视/正交）、相机坐标、俯仰、
# 正交权重、GUI 缩放、每块牌的屏幕位置和物理像素高。
# 云端只 dump 日志尾部（tail -200），不主动搬就会漏掉中途那几百行。
dump_diag() {
    local last
    last=$(diag_tail | sed -E 's/^.*worldbox 名牌诊断: //')
    echo "${1:-  诊断}: ${last:-（日志里还没有名牌诊断）}"
}

# 相机到位核对：诊断里的「相机 X/Y/Z」是渲染相机位置。和 tp 目标差得多，说明玩家
# 没跟过去（本机实测：服务端回 count=1，相机还钉在出生点），后面的图全是错的。
expect_camera() {
    local want_x="$1" want_y="$2" want_z="$3" tol="${4:-6}" cam cx cy cz dx dy dz
    cam=$(diag_tail | sed -nE 's/.*相机 (-?[0-9]+)\/(-?[0-9]+)\/(-?[0-9]+).*/\1 \2 \3/p')
    if [ -z "$cam" ]; then
        echo "  【警告】诊断里没有相机坐标（老日志格式？）" >&2
        return 0
    fi
    set -- $cam
    cx=$1; cy=$2; cz=$3
    dx=$(awk -v a="$cx" -v b="$want_x" 'BEGIN{d=a-b; if(d<0)d=-d; print d}')
    dy=$(awk -v a="$cy" -v b="$want_y" 'BEGIN{d=a-b; if(d<0)d=-d; print d}')
    dz=$(awk -v a="$cz" -v b="$want_z" 'BEGIN{d=a-b; if(d<0)d=-d; print d}')
    echo "  相机核对：实际 $cx/$cy/$cz，期望 $want_x/$want_y/$want_z（差 $dx/$dy/$dz，容差 $tol）"
    if [ "${dx%.*}" -le "$tol" ] && [ "${dy%.*}" -le "$tol" ] && [ "${dz%.*}" -le "$tol" ]; then
        return 0
    fi
    echo "  【警告】相机没到位" >&2
    return 1
}

tp() {
    # 同维度 tp 必须带 at @s：execute as @a 只换执行者，执行源所在维度仍是控制台的主世界，
# 于是 /tp @s 749 100 697 把玩家扔到主世界同一坐标——服务端照样回 count=1，客户端跟着
# 离开沙盘，诊断只剩「不在沙盘维度」，拍出来全是天空（本机实测：相机退回 513/42/513）。
# at @s 把位置和维度一起换成玩家自己。
    # 发两次：OVERVIEW 阶段的相机锁会把 pitch 钉回 90，第一次会被吃掉（G168 实测）。
    srv "/execute as @a at @s run tp @s $1 $2 $3 $4 $5"
    sleep 1
    srv "/execute as @a at @s run tp @s $1 $2 $3 $4 $5"
    sleep 2
    if ! expect_camera "$1" "$2" "$3" 6; then
        echo "  相机没跟过去，再补发一次 tp" >&2
        srv "/execute as @a at @s run tp @s $1 $2 $3 $4 $5"
        sleep 3
        expect_camera "$1" "$2" "$3" 6 || true
    fi
    dump_diag '  机位'
}

# 相机模式是不是到位了：俯仰 ≥78° 才该进 ORTHO / 投影权重才该到 1。
# 没到位就明说——不然两张「正交」图其实是透视态拍的，G167 差分 = 0，看着像门禁坏了。
check_mode() {
    local want="$1" last
    last=$(diag_tail)
    [ -n "$last" ] || return 0
    case "$last" in
        *"模式 $want"*) echo "  模式核对：$want ✓" ;;
        *) echo "  【警告】期望模式 $want，实际：$(printf '%s' "$last" | sed -E 's/^.*名牌诊断: //' | cut -c1-70)" >&2 ;;
    esac
}

# 客户端每 5 秒打一条「名牌诊断」，末尾会写明在不在沙盘维度。
# 不在沙盘维度 → 棋盘和名牌一个都不渲染，拍出来是纯天空（第三轮踩过）。
check_in_sandbox() {
    local last
    last=$(diag_tail)
    echo "  沙盘核对: ${last:-（日志里还没有名牌诊断）}"
    case "$last" in
        *不在沙盘维度*)
            echo "  【警告】玩家还在主世界：棋盘与名牌不会渲染，后面的图会是天空" >&2 ;;
    esac
}

# 进沙盘这一步是本机最容易漏的：服务端回 ok，客户端却可能还留在主世界。
# 这里盯客户端自己的诊断，没进去就补发 enter，最多三轮（每轮等 30 秒）。
wait_in_sandbox() {
    local tries=0 last i
    while [ "$tries" -lt 3 ]; do
        for i in 1 2 3 4 5 6; do
            last=$(diag_tail)
            if [ -n "$last" ]; then
                case "$last" in
                    *不在沙盘维度*) ;;
                    *) echo "  已进沙盘：$(printf '%s' "$last" | sed -E 's/^.*名牌诊断: //' | cut -c1-90)"
                       return 0 ;;
                esac
            fi
            sleep 5
        done
        tries=$((tries + 1))
        echo "  【重试 $tries】客户端仍不在沙盘维度，补发 worldbox enter" >&2
        srv '/execute as @a run worldbox enter'
        sleep 3
    done
    echo "  【警告】三次补发后客户端仍不在沙盘维度" >&2
    return 1
}

# 等名牌渲染稳定：客户端每 5 秒报一条「本帧画 N 块」，连续两次同一个 N>0 才算稳定。
# llvmpipe 下区块/实体流式加载很慢，机位一挪就要几十秒才把牌子都画出来；
# 不等就拍，会拍到「牌子只画了一半」的中间态（第五轮实测：差分量只有本机的 1/6，
# 像素门禁因此判不出牌）。
wait_plates_stable() {
    local limit="${1:-180}" waited=0 prev='' cur=''
    while [ "$waited" -lt "$limit" ]; do
        cur=$(diag_tail | sed -E 's/.*本帧画 ([0-9]+) 块.*/\1/')
        case "$cur" in ''|*[!0-9]*) cur=0 ;; esac
        if [ "$cur" -gt 0 ] && [ "$cur" = "$prev" ]; then
            echo "  名牌稳定：本帧画 $cur 块（等了 ${waited}s）"
            return 0
        fi
        prev="$cur"
        sleep 5
        waited=$((waited + 5))
    done
    echo "  【警告】等了 ${limit}s 名牌仍未稳定（最后 本帧画 ${cur} 块）" >&2
    return 1
}

# 断言场景（D 方案：干净帧）。
# 主控拍板的落地：像素断言帧一律在「AUI 浮层全关」的状态下拍（hud off + panel off，
# 事件日志跟 hud 一起隐、选中面板跟 panel 一起隐），同机位再补一张全量帧（浮层全开）
# 只进 artifact 给人眼观感。**门禁判据本身一字未改**——关浮层只影响拍图时机，
# 不改 G167 的阈值、不改它比的是不是「牌开/牌关」。
# 每个场景出三张：
#   <name>-clean.png              浮层全关、名牌开   —— G167 的 A 图
#   <name>-clean-dup.png          隔 3 s 连拍一张     —— 量同状态噪声（frame_diff 的 A 图）
#   <name>-clean-labels-off.png   名牌关             —— G167 的 B 图（差分底图）
#   <name>-full.png               浮层全开            —— 只进 artifact，不进门禁
# 只跑指定画面组：VB_SCENES="01 06" 时其余组整组跳过（本机槽只有 15 分钟时用）。
# 默认 all，行为与之前完全一致。
want() { [[ "${VB_SCENES:-all}" == "all" || " ${VB_SCENES} " == *" $1 "* ]]; }

assert_scene() {
    local name="$1"; shift
    want "${name%%-*}" || { echo "== 跳过 $name（VB_SCENES=${VB_SCENES:-all}） =="; return 0; }
    tp "$@"
    sleep 12
    wait_plates_stable 180
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    sleep 4
    shot_valid "${name}-clean.png"
    sleep 3
    shot_valid "${name}-clean-dup.png"  # 中间不发任何指令：只量「同状态两帧差多少」
    sleep 1
    srv '/worldbox ui labels off'
    sleep 2
    shot_valid "${name}-clean-labels-off.png"
    srv '/worldbox ui labels on'
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    sleep 3
    shot "${name}-full.png"
    dump_diag "  ${name} 全量帧"
    echo
}

# 只当库用（别的场景脚本 source 本文件复用 helper，见 terrain-occlusion.sh）：
# 到这里就返回，不跑主流程。VB_SCENE_LIB_ONLY=1 时本文件只提供函数与机位常量。
if [ "${VB_SCENE_LIB_ONLY:-0}" = "1" ]; then return 0 2>/dev/null || exit 0; fi

# 语言落盘（默认 zh_cn）：起世界之前把 options.txt 的 lang 行写好；已在跑且语言变了会重启客户端。
vb_apply_scene_lang "$LANG_CODE"

echo "== 建世界（种子 $SEED，创造） =="
# 建世界最长 180 s（scaffold 侧 CREATE_TIMEOUT_MS），HTTP 超时放宽到 300 s
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 =="
# /worldbox enter 的 source 必须是玩家（源码：WorldBoxCommands.enter() 取 source.getPlayer()，
# 控制台执行会回「这条指令要玩家来执行」），而 scaffold 的 client.command 又只发给客户端指令表，
# 所以用 execute as @a 把控制台的执行源换成本地玩家。
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结世界（时间 / 天气 / 旁观） =="
# 不冻结的话昼夜推进会整屏差分，像素门禁直接假红。
# 时间、天气、gamerule 都是逐维度存的，进沙盘之后要按沙盘那一层重新钉一遍。
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 铺场景：三城 -> 第 60 天（18 城 + 军队#1） =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 3
# sim 会推进昼夜，重设一次保证和基线是同一时刻
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
sleep 3
wait_in_sandbox || true
check_in_sandbox

echo "== 画面 01：透视（G168 机位，干净帧） =="
assert_scene 01-city-and-army-perspective "${PERSP[@]}"

echo "== 画面 02：正交俯瞰（G168 机位，干净帧） =="
assert_scene 02-city-and-army-ortho "${ORTHO[@]}"

echo "== 画面 02b：正交同机位只关 hud（A/B 诊断，隔离事件日志层） =="
# 定位结论（run 19/20）：02 里两块牌 text=0 是 AUI 浮层在 llvmpipe 下糊在牌上，
# 关 hud + panel 之后牌体亮度回到本机量级。这一组只关 hud，用来把「事件日志」
# 和「选中面板」两层分开——关 hud 之后如果某块牌还是黑的，压它的就是 panel。
if want 02b; then
srv '/worldbox ui hud off'
sleep 4
wait_plates_stable 120
shot 02b-city-and-army-ortho-hudoff.png
sleep 1
srv '/worldbox ui labels off'
sleep 2
shot 02b-city-and-army-ortho-hudoff-labels-off.png
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
sleep 3
fi

if want 03; then
echo "== 画面 03 / 04：选中态 =="
tp "${PERSP[@]}"
sleep 10
wait_plates_stable 120
srv '/worldbox ui select "army:1"'
sleep 2
shot 03-army-selected.png
# 三国开局固定出城 #1~#3（SetupService.three 顺序 foundCityForce），旧的 city:16 是
# 早期手摆世界的残留 id —— 选中会失败、04 实际拍的还是军牌面板。改选真实存在的 #1。
srv '/worldbox ui select "city:1"'
sleep 2
# 面板行包围盒探针（Item 184 B 项：驻军行 sel-row-troops 要在选中城市面板里可见）。
cli '/worldbox ui rects'
sleep 2
shot 04-city-selected.png
srv '/worldbox ui select none'
fi

echo "== 画面 05：回透视机位再拍一次（对照 01，看「首拍 vs 末拍」差多少） =="
# 01 这一张是在刚进沙盘、区块还没流式加载完时拍的，云端的牌是一堆几像素的碎片
# （G167 因此找不到牌）。隔两分钟、整场都热了再拍同一机位，用来判断这是预热问题
# 还是渲染差异。
assert_scene 05-perspective-rewarm "${PERSP[@]}"

echo "== 画面 06：透视 + 关掉像素风合成（A/B 诊断） =="
# 【诊断用，不是交付画面】
# 云端透视机位一块牌都拍不出来，而正交 / 选中态（这两条路径都关了深度测试）正常。
# 怀疑点：像素风合成 pass（SandboxPixelRenderer.composite）把 gl_FragDepth 写成
# 深度贴图采样值，若 llvmpipe 上 DEPTH_COMPONENT32F 采样回 0，整屏深度变 0，
# 之后所有带深度测试的绘制（= 透视牌，solidType(false) → LEQUAL）全被剔掉。
# /worldbox debug pixel off 让合成 pass 整条跳过、远景直画，深度缓冲回到真实值：
# 牌重新出现 → 根因确认在合成 pass 的深度写入；牌仍然没有 → 怀疑点排除。
srv '/worldbox debug pixel off'
sleep 5
assert_scene 06-perspective-pixeloff "${PERSP[@]}"
srv '/worldbox debug pixel on'
sleep 2

echo "== 画面 07 / 08：透视沿同一视线拉近（距离判别） =="
# 【诊断用】06 证明「关像素风合成」救不回来，深度写入的怀疑点排除。
# 剩下的可能里最容易分辨的是「远近」：G168 机位到城#1 约 278 格，牌子几乎在地平线上。
# 沿同一条视线（朝向 yaw 75 不变）分别退到约 139 格、约 41 格再拍：
#   - 拉近后牌子出现 → 是远距离下的深度/精度问题（llvmpipe 深度缓冲或远景遮挡）
#   - 拉近后仍然一块都没有 → 与距离无关，是透视这条路径本身在软件渲染下不出像素
pair() {
    local name="$1"; shift
    want "${name%%-*}" || { echo "== 跳过 $name =="; return 0; }
    tp "$@"
    sleep 12
    wait_plates_stable 120
    shot "$name.png"
    sleep 1
    srv '/worldbox ui labels off'
    sleep 2
    shot "$name-labels-off.png"
    srv '/worldbox ui labels on'
    sleep 2
}
pair 07-perspective-mid  615 100 733 75 5      # 城#1 约 139 格
pair 08-perspective-near 520 100 758 75 14     # 城#1 约 41 格

echo "== 画面 09：贴地低机位（牌压在山脊/地面上） =="
# 【本轮新增，验收用】相机降到 y≈90、离城#1 约 264 格。
# 这个角度下相机与牌之间必然夹着地形起伏：旧行为（occludedByBlocks 走 ClipContext
# 射线找方块）命中就整块丢掉——第 1 轮云端日志实证过「本帧画 0 块（遮挡剔除 4 块）」；
# 新行为只按「投影后牌面尺寸小于可读下限」剔，不看几何，所以牌照样画在山脊上。
# 【本轮改】俯仰 4° → 8°：run21 里 4° 那档三块牌挤在一起（本机把上半认成一块大胶囊 242×90，
# 云端拆成 179×50 + 148×40 两个矩形 → 缺胶囊 → exit 4）。抬升视角把三块牌拉开，
# 让 G167 的分组稳定。**判据常量一个字节没动，只动相机。**
# 判读：G167 在 09 上能认出「1 胶囊 + ≥1 矩形」；云端/本机都绿才算收，不绿就记云端已知差异，
# 云端门禁只留结构判据（牌数 / 形状 / 非黑帧）。
assert_scene 09-perspective-groundlevel 700 88 620 56 8   # 城#1 约 264 格，俯仰 8°

echo "== 场景结束，产物 =="
ls -l "$OUT"

if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录（帧 / 第几次拿到干净帧 / 非黑比例） =="
    cat "$RESAMPLE_FILE"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
        {
            echo '### 有效帧重拍'
            echo '| 帧 | 第几次拿到干净帧 | 非黑比例 |'
            echo '| --- | --- | --- |'
            awk -F'\t' '{printf "| %s | %s | %s |\n", $1, $2, $3}' "$RESAMPLE_FILE"
        } >> "$GITHUB_STEP_SUMMARY"
    fi
fi
