#!/usr/bin/env bash
# G-WBOV-07 取证场景：两组窗口、每组三态，只取几何（RECT 块 + 预算接线行），不拍照。
#
#   组 g1：默认窗口 854×480 + guiScale 自动(=2) → GUI 视口 427×240 → 预算 rail-narrow 140×44
#   组 g2：options 改成 1536×864 + guiScale 3      → GUI 视口 512×288 → 预算 rail-compact 176×73
#
# 云端换窗口尺寸只有一个口子：启动时读 run/options.txt 的 overrideWidth/overrideHeight
# （MDG 的 runClient 吃不起 --width/--height，见 ci/visual/client.sh 注释）。所以第二个窗口组
# 必须换 options 再重启客户端——这就是本文件和 options-1536x864.txt 存在的理由，
# G-WBOV-08 的白名单已把这两个文件写进去并注明缘由。
#
# 每组三态（态的语义与 tools/overlay_audit/wbov_overlay_gate.py 的判据一一对应）：
#   a 事件日志开 + 有选中   → #eventlog 与 #selpanel 都可见，宽度 = 预算形态宽
#   b 事件日志开 + 无选中   → #eventlog 可见、#selpanel 不占位
#   c 事件日志关 + 无选中   → 三块浮层全不占位，且客户端不再写预算
#
# 每态取证前先 `hud off`→`hud on` 强制重建文档：预算去抖键是「文档实例」不是路径
# （AuiHud.overlayAppliedKey 的注释），重建后必然重新下发一次，切片里才有 form/size 接线行；
# 顺带把「重建后仍按预算落位」这条也验了。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 srv/cli/log_reply/wait_in_sandbox/check_in_sandbox（VB_SCENE_LIB_ONLY=1 只加载不跑主流程）
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
OUT="${VB_OUT_DIR:-build}/wbov"
RUN_DIR="${VB_RUN_DIR:-run}"
LIB="${VB_LIB_DIR:-}"
mkdir -p "$OUT"

echo "== G-WBOV-07：两组窗口 × 三态（只取几何，不拍照） =="
echo "  客户端日志：$LOG"
echo "  产物目录：$OUT"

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
    local key="$1" state="$2" out="$OUT/$1-$2.txt" i found=0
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
    sleep 3
    srv '/worldbox sim attack 1 2'
    srv '/worldbox sim tick 40'
    sleep 3
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
}

# 一组三态。hud/panel 开关全开（默认就是开，这里显式钉一遍），labels 关掉省 llvmpipe 的活。
run_group() {
    local key="$1"
    echo
    echo "== 组 $key：三态取证 =="
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    srv '/worldbox ui labels off'
    sleep 2
    srv '/worldbox ui select "city:16"'
    sleep 3
    state_begin
    force_rebuild
    state_probe "$key" a
    srv '/worldbox ui select none'
    sleep 3
    state_begin
    force_rebuild
    state_probe "$key" b
    state_begin
    srv '/worldbox ui hud off'
    state_probe "$key" c
    # 收尾：把开关恢复成默认，别把状态漏给下一组
    srv '/worldbox ui hud on'
    srv '/worldbox ui select none'
}

echo
echo "########## 组 g1：854×480 + guiScale 自动 ##########"
bootstrap_world wbov-g1
run_group g1
cp "$LOG" "$OUT/g1-client.log" 2>/dev/null || true
echo "  组 1 客户端日志另存 $OUT/g1-client.log"

echo
echo "########## 组 g2：1536×864 + guiScale 3（重启客户端） ##########"
# 关键：client.sh stop 会在 VB_XVFB_PID 非空时把 Xvfb 一起杀掉（headless.sh 把它写进
# GITHUB_ENV），那样第二组就没显示器了 → 重启前必须先 unset。
unset VB_XVFB_PID
bash "$LIB/client.sh" stop || true
sleep 2
cp "$HERE/options-1536x864.txt" "$RUN_DIR/options.txt"
echo "  已写入 $RUN_DIR/options.txt："
grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" | sed 's/^/    /'
bash "$LIB/client.sh" start || echo "  【警告】第二组客户端启动失败" >&2
sleep 3
bootstrap_world wbov-g2
run_group g2
cp "$LOG" "$OUT/g2-client.log" 2>/dev/null || true
echo "  组 2 客户端日志另存 $OUT/g2-client.log"

echo
echo "== 产物 =="
ls -l "$OUT" | sed 's/^/  /'
echo "== 接线行（每组最后 3 条） =="
for key in g1 g2; do
    echo "  [$key]"
    grep -ah 'form=form-' "$OUT/$key-client.log" 2>/dev/null | tail -n 3 | sed 's/^/    /'
done
echo "== 窗口行 =="
grep -ah 'RECT-BEGIN' "$OUT"/g1-*.txt "$OUT"/g2-*.txt 2>/dev/null | sed 's/^/  /'
echo "场景完成（判据在 gate_script 里，两个入口的结论以 verdict= 为准）"
exit 0