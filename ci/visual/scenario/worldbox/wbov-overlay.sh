#!/usr/bin/env bash
# G-WBOV-07 取证场景：三组窗口、每组三+一态，取几何（RECT 块 + 预算接线行）并给每态拍一张。
#
#   组 g1：默认窗口 854×480 + guiScale 自动(=2) → GUI 视口 427×240 → 预算 rail-small 152×63
#   组 g2：options 改成 1536×864 + guiScale 3      → GUI 视口 512×288 → 预算 rail-compact 176×73
#   组 g3：options 改成 1536×864 + guiScale 2      → GUI 视口 768×432 → 预算 rail-full 176×106
#          （g3 是「事件日志锚点」那条工单加的主档实测：主档宽高走 rail-full 176×106，
#            日志顶边 = 26 + 本档高 + 4，所以主档 136、紧凑档 103、小视口档 93，三档都要实测）
#
# 每组拍 PNG（$VB_SHOT_DIR/wbov-<组>-<态>.png），文件名与判据态一一对应：
#   wbov-g1-a.png / wbov-g1-b.png / wbov-g2-a.png / wbov-g2-b.png  ← G-WBOV-07 要的两组实拍
#   wbov-g1-c.png / wbov-g2-c.png  ← HUD 全关的对照帧：判据拿它跟 b 比「框下方那一带」是否逐像素
#     一致，用来回答「日志行有没有画到框外」（布局上行矩形会超出框底，是否被裁剪得看像素）。
#   wbov-g3-{a,b,c}.png  ← 主档（GUI 768×432）三态，G-EA-03 的 vh>=400 实拍
#   wbov-g{1,2,3}-d.png  ← 旧左信息面板在场（读 #panel 顶边用），只给锚点判据
# 拍照走 three-cities.sh 的 shot_valid（非黑比例 < 0.99 重拍），所以 OUT 让给截图目录，
# RECT 切片另用 RECT_DIR（见下）。
#
# 云端换窗口尺寸要动两个口子，缺一个都可能不生效（run 48167928907 实测：只写 options 没换成功）
#   1) run/options.txt 的 guiScale + overrideWidth/overrideHeight（MC 侧读；MDG 的 runClient
#      吃不起 --width/--height，见 ci/visual/client.sh 注释）
#   2) run/config/fml.toml 的 earlyWindowWidth/earlyWindowHeight（NeoForge 侧读）
# 实测证据：NeoForge 的早期显示窗（fml_earlydisplay DisplayWindow）在 MC 主类之前就按
# FMLConfig 的 earlyWindowWidth/Height（默认 854×480）建了 GLFW 窗，MC 的 Window 接管这个窗，
# options 里的 overrideWidth/Height 实测没改到它（run 48167928907 组 2 仍是 854×480、guiScale 2）。
# 所以第二个窗口组必须换 options **和** fml.toml 再重启客户端——这就是本文件、
# options-1536x864.txt 存在的理由，G-WBOV-08 白名单已把这两个文件写进去并注明缘由。
#
# 每组四态（a/b/c 的语义与 tools/overlay_audit/wbov_overlay_gate.py 的判据一一对应；
# d 是「事件日志锚点」工单额外要的读数，只进 eventlog_anchor_gate.py，wbov 判据不认它）：
#   a 事件日志开 + 有选中   → #eventlog 与 #selpanel 都可见，宽度 = 预算形态宽
#   b 事件日志开 + 无选中   → #eventlog 可见、#selpanel 不占位
#   c 事件日志关 + 无选中   → 三块浮层全不占位，且客户端不再写预算
#   d 事件日志开 + 有选中 + 旧左信息面板在场（关掉右面板开关）
#                            → #panel 可见、#selpanel 让位：这是全流程里唯一能读到 #panel
#                              的态（a/b 态下 AuiHud.setSelectionPanelHidden 把 #panel 整块
#                              display:none 了，RECT 拿回来是 0×0，验不了「#panel 顶边 26、
#                              日志顺延到它下面 +4」——2026-12-09 主人拍板的上下对换口径）
#
# 每态取证前先 `hud off`→`hud on` 强制重建文档：预算去抖键是「文档实例」不是路径
# （AuiHud.overlayAppliedKey 的注释），重建后必然重新下发一次，切片里才有 form/size 接线行；
# 顺带把「重建后仍按预算落位」这条也验了。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_set_options_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 srv/cli/log_reply/wait_in_sandbox/check_in_sandbox（VB_SCENE_LIB_ONLY=1 只加载不跑主流程）
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
RECT_DIR="${VB_OUT_DIR:-build}/wbov"
# 截图落在通用层上传的 shots 目录（visual-shot.yml 的 VB_SHOT_DIR，工作流末尾会跑
# png_stats.py 并随 artifact 上传）；本机没设 VB_SHOT_DIR 时落到 $RECT_DIR/shots。
SHOT_DIR="${VB_SHOT_DIR:-$RECT_DIR/shots}"
# 关键：three-cities.sh 的 shot()/shot_valid()/frame_nonblack() 全按 $OUT 定位图片，
# 所以这里把 OUT 指向截图目录（不是切片目录），别自己另写一套 shot()，否则 shot_valid
# 会去 $OUT 找图、找不到 → 非黑比例恒 0 → 每张都判「采样失败」。
OUT="$SHOT_DIR"
RUN_DIR="${VB_RUN_DIR:-run}"
LIB="${VB_LIB_DIR:-}"
mkdir -p "$RECT_DIR" "$SHOT_DIR"

echo "== G-WBOV-07：三组窗口 × 四态（几何 + 每组四张实拍） =="
echo "  客户端日志：$LOG"
echo "  产物目录：$RECT_DIR"
echo "  截图目录：$SHOT_DIR"

log_size() { stat -c%s "$LOG" 2>/dev/null || echo 0; }
slice() { tail -c +"$((OFF + 1))" "$LOG" 2>/dev/null; }

# 记录取证起点：必须在状态切换**之前**调，好把切换本身触发的预算接线行一起切进切片。
state_begin() { OFF=$(log_size); }

# 强制重建 HUD 文档，逼客户端重新下发一次预算（见文件头）。
force_rebuild() {
    srv '/worldbox ui hud off'
    sleep 2
    srv '/worldbox ui hud on'
    sleep 2
}

# 探针：/worldbox ui rects 只在客户端指令表里注册 → 先走 cli（/api/clientcommand）；
# 万一客户端 dispatcher 没吃到，再走服务端通道兜底（以日志里有没有 RECT-END 为准，不看回包）。
probe_rects() {
    local key="$1" state="$2" out="$RECT_DIR/$1-$2.txt" i found=0
    # 注意：不要写 `slice | grep -q` —— grep -q 提前退出会把 tail 弄成 SIGPIPE，
    # pipefail 下整条管道非 0，看起来像「没找到」。先落盘再查文件。
    cli '/worldbox ui rects'
    for i in 1 2 3 4 5 6; do
        sleep 2
        slice >"$out"
        if grep -aq 'RECT-END' "$out"; then found=1; break; fi
    done
    if [ "$found" = "0" ]; then
        echo "  【兜底】客户端通道没等到 RECT-END，改走服务端通道" >&2
        srv '/worldbox ui rects'
        for i in 1 2 3 4 5 6; do
            sleep 2
            slice >"$out"
            if grep -aq 'RECT-END' "$out"; then found=1; break; fi
        done
    fi
    echo "  落盘 $out（$(stat -c%s "$out" 2>/dev/null || echo '?') B，RECT 行 $(grep -ac 'RECT doc=' "$out" || true)，预算行 $(grep -ac 'form=form-' "$out" || true)，RECT-END=$found）"
    if [ "$found" = "0" ]; then
        echo "  【警告】$key-$state 没拿到完整 RECT 块，判据会红" >&2
        tail -n 20 "$LOG" >&2 || true
    fi
}

state_probe() {
    local key="$1" state="$2"
    sleep 4   # 给客户端 tick 时间把新形态写进文档
    probe_rects "$key" "$state"
}

# 拍照直接用库里的 shot_valid（写 $OUT = $SHOT_DIR，非黑比例 < 0.99 会重拍）。
# 每组四张 PNG：a/b/c 是 G-WBOV-07 的实拍证据，c 态（HUD 全关）同时是判据里的对照帧：
# 框下方那一带在 b 与 c 之间应当逐像素一致 —— 一致就说明日志行被裁在框内、没画到框外。
# d 态是旧左信息面板在场面（读 #panel 顶边），只给 eventlog_anchor_gate.py 用。
shot_state() { shot_valid "wbov-$1-$2.png"; }

# 改 NeoForge 早期显示窗的尺寸（fml.toml 顶层键，night-config 的 `key = value` 写法）。
# 文件由 FML 首次启动时生成；已存在就就地改两行，键缺了就补。
set_fml_window() {
    local w="$1" h="$2" cfg="$RUN_DIR/config/fml.toml"
    mkdir -p "$RUN_DIR/config"
    if [ -f "$cfg" ]; then
        sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $w/" "$cfg"
        sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $h/" "$cfg"
        grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = %s\n' "$w" >>"$cfg"
        grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = %s\n' "$h" >>"$cfg"
    else
        printf 'earlyWindowWidth = %s\nearlyWindowHeight = %s\n' "$w" "$h" >"$cfg"
    fi
    echo "  $cfg："
    grep -E '^earlyWindow(Width|Height)' "$cfg" | sed 's/^/    /'
}

# 等客户端真的换了窗口：读日志里最后一条 RECT-BEGIN 的 window=。
# 组 2 换 options 重启后窗口若没换成功（Xvfb 屏只有 1280×800，GLFW 未必肯开更大的窗），
# 三态会全白跑 → 先在门口挡住并把最后一条窗口行打清楚，别浪费后面的时间。
wait_client_window() {
    local want="$1" i line
    for i in $(seq 1 15); do
        vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
        sleep 2
        line=$(tail -c 400000 "$LOG" 2>/dev/null | grep -a 'RECT-BEGIN' | tail -n 1)
        case "$line" in
            *"window=$want"*)
                echo "  客户端窗口已是 $want（第 $i 次确认）"
                echo "  生效配置：$(grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" 2>/dev/null | tr '\n' ' ')"
                echo "  fml.toml：$(grep -E '^earlyWindow(Width|Height)' "$RUN_DIR/config/fml.toml" 2>/dev/null | tr '\n' ' ')"
                return 0 ;;
        esac
    done
    echo "  【警告】客户端窗口不是 $want，最后一条窗口行：$line" >&2
    echo "  【警告】options：$(grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" 2>/dev/null | tr '\n' ' ')" >&2
    echo "  【警告】fml.toml：$(grep -E '^earlyWindow(Width|Height)' "$RUN_DIR/config/fml.toml" 2>/dev/null | tr '\n' ' ')" >&2
    return 1
}

# 建局：新世界 → 进沙盘 → 冻结时间天气 → 三城推进到第 60 天。
# 只做 HUD 需要的世界状态，不动相机、不拍图。
bootstrap_world() {
    local name="$1"
    echo "== 建世界 $name（种子 $SEED，创造） =="
    VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
    echo
    sleep 3
    srv '/execute as @a run worldbox enter'
    sleep 5
    wait_in_sandbox || true
    check_in_sandbox || true
    srv '/gamemode spectator Dev'
    srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    srv "/worldbox setup three $SEED"
    # setup 铺三城要 30~40 秒，而 scaffold 的服务端调用有上限（ScaffoldServer 的服务端线程调用
    # 超时 30 s → 回 {"ok":false,"error":"timeout"}），但服务端线程会把铺城跑完（回执后面才打进
    # 服务端日志）。所以**不认回包**，改轮询「能不能选中城 #1」来判三城是否真的到位。
    echo "  等三城铺完（setup 回包可能是 timeout，改轮询 city:1）"
    local i reply ready=0
    for i in $(seq 1 25); do
        reply=$(VB_HTTP_TIMEOUT=90 vb_server_cmd '/worldbox ui select "city:1"')
        case "$reply" in
            *'"ok":true'*'count=1'*) ready=1; break ;;
        esac
        sleep 3
    done
    if [ "$ready" = "1" ]; then
        echo "  三城就绪（第 $i 次轮询选中 city:1）"
    else
        echo "  【警告】等不到 city:1，最后回包：$reply" >&2
    fi
    srv '/worldbox sim attack 1 2'
    srv '/worldbox sim tick 40'
    sleep 3
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
}

# 一组三态。hud/panel 开关全开（默认就是开，这里显式钉一遍），labels 关掉省 llvmpipe 的活。
run_group() {
    local key="$1" reply
    echo
    echo "== 组 $key：三态取证 =="
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    srv '/worldbox ui labels off'
    sleep 2
    reply=$(VB_HTTP_TIMEOUT=90 vb_server_cmd '/worldbox ui select "city:1"')
    log_reply "$reply" '/worldbox ui select "city:1"'
    case "$reply" in
        *'count=1'*) ;;
        *) echo "  【警告】没选中 city:1（count≠1）→ #selpanel 不会出现，a 态必红" >&2 ;;
    esac
    sleep 3
    state_begin
    force_rebuild
    state_probe "$key" a
    shot_state "$key" a
    srv '/worldbox ui select none'
    sleep 3
    state_begin
    force_rebuild
    state_probe "$key" b
    shot_state "$key" b
    state_begin
    srv '/worldbox ui hud off'
    state_probe "$key" c
    shot_state "$key" c
    # 收尾：把开关恢复成默认，别把状态漏给下一组
    srv '/worldbox ui hud on'
    srv '/worldbox ui select none'
    # d 态：旧左信息面板在场。关掉右面板开关 → AuiHud 把 #selpanel 让位、#panel 显示，
    # 这样 RECT 才能读到 #panel 顶边（a/b 态下它是 display:none，读回来 0×0）。
    srv '/worldbox ui panel off'
    sleep 1
    reply=$(VB_HTTP_TIMEOUT=90 vb_server_cmd '/worldbox ui select "city:1"')
    log_reply "$reply" '/worldbox ui select "city:1"'
    case "$reply" in
        *'count=1'*) ;;
        *) echo "  【警告】d 态没选中 city:1 → #panel 不会出现，锚点判据会红" >&2 ;;
    esac
    sleep 3
    state_begin
    force_rebuild
    state_probe "$key" d
    shot_state "$key" d
    # 恢复默认（右面板开、无选中）
    srv '/worldbox ui panel on'
    srv '/worldbox ui select none'
}

echo
echo "########## 组 g1：854×480 + guiScale 自动 ##########"
bootstrap_world wbov-g1
run_group g1
cp "$LOG" "$RECT_DIR/g1-client.log" 2>/dev/null || true
echo "  组 1 客户端日志另存 $RECT_DIR/g1-client.log"

echo
echo "########## 组 g2：1536×864 + guiScale 3（重启客户端） ##########"
# 关键：client.sh stop 会在 VB_XVFB_PID 非空时把 Xvfb 一起杀掉（headless.sh 把它写进
# GITHUB_ENV），那样第二组就没显示器了 → 重启前必须先 unset。
unset VB_XVFB_PID
bash "$LIB/client.sh" stop || true
sleep 2
cp "$HERE/options-1536x864.txt" "$RUN_DIR/options.txt"
vb_set_options_lang "$LANG_CODE" "$RUN_DIR"
echo "  已写入 $RUN_DIR/options.txt："
grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" | sed 's/^/    /'
set_fml_window 1536 864
bash "$LIB/client.sh" start || echo "  【警告】第二组客户端启动失败" >&2
sleep 3
wait_client_window 1536x864 || true
bootstrap_world wbov-g2
run_group g2
cp "$LOG" "$RECT_DIR/g2-client.log" 2>/dev/null || true
echo "  组 2 客户端日志另存 $RECT_DIR/g2-client.log"

echo
echo "########## 组 g3：1536×864 + guiScale 2（主档 vh=432，重启客户端） ##########"
# 只换 guiScale、窗口像素不变：fml.toml 的 earlyWindow 已经是 1536×864，照样钉一遍防万一。
unset VB_XVFB_PID
bash "$LIB/client.sh" stop || true
sleep 2
cp "$HERE/options-1536x864-scale2.txt" "$RUN_DIR/options.txt"
vb_set_options_lang "$LANG_CODE" "$RUN_DIR"
echo "  已写入 $RUN_DIR/options.txt："
grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" | sed 's/^/    /'
set_fml_window 1536 864
bash "$LIB/client.sh" start || echo "  【警告】第三组客户端启动失败" >&2
sleep 3
wait_client_window 1536x864 || true
bootstrap_world wbov-g3
run_group g3
cp "$LOG" "$RECT_DIR/g3-client.log" 2>/dev/null || true
echo "  组 3 客户端日志另存 $RECT_DIR/g3-client.log"

echo
echo "== 产物 =="
ls -l "$RECT_DIR" | sed 's/^/  /'
echo "== 截图（$SHOT_DIR） =="
ls -l "$SHOT_DIR"/wbov-*.png 2>/dev/null | sed 's/^/  /' || echo "  （没有 PNG，判据会红）"
echo "== 接线行（每组最后 3 条） =="
for key in g1 g2 g3; do
    echo "  [$key]"
    grep -ah 'form=form-' "$RECT_DIR/$key-client.log" 2>/dev/null | tail -n 3 | sed 's/^/    /'
done
echo "== 窗口行 =="
grep -ah 'RECT-BEGIN' "$RECT_DIR"/g1-*.txt "$RECT_DIR"/g2-*.txt "$RECT_DIR"/g3-*.txt 2>/dev/null | sed 's/^/  /'
echo "场景完成（判据在 gate_script 里，两个入口的结论以 verdict= 为准）"
exit 0
