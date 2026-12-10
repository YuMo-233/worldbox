#!/usr/bin/env bash
# Item 188「同盟拼图」云端场景的 prep。
#
# 「一台专用服 + 两台 runClient」这一整套（三个运行目录、工具层 jar 各铺一份、
# skipMultiplayerWarning、eula / server.properties 模板、两份独立 project cache 预热）
# 都由 prep-two-player.sh 提供（Item 122 已进主线），这里不复制第二份。
# 为什么必须两个真人玩家：名牌的盟友小格只在「盟友政体的 playerUuid 非空」时才画得出来
# （NameplateRenderer.allyUuids 跳过空/空白 playerUuid），AI 王国恒为空 ⇒ 拼图一格格都是 0。
#
# 本脚本在 prep-two-player.sh 之上只补三件本场景特有的事：
#   1) 窗口 1536x864 且 guiScale=1。通用 options.txt 是 overrideWidth:0（窗口会退成 854x480），
#      而 guiScale=1 让设备像素与 GUI 像素一比一，诊断行里的牌面矩形即设备像素，
#      判据里「1 牌面像素 = 牌高/20 设备像素」的换算不带 GUI 取整误差。
#   2) 专用服 level-seed 钉成 20261206：沙盘地形与其它场景同一份，画面基线才可复现。
#   3) 给 4 核 runner 减负：B 端只当「登录着的第二个玩家」，画面没人看 ⇒ 窗口缩到 480x270、
#      视距 2；专用服关掉 MC watchdog（max-tick-time=-1）。watchdog 会在软渲染三开把单 tick
#      拖过 60 秒时**强杀服**（run 48564211183 就是死在 14:14:06 这一条），之后所有指令回执变空。
#      这不是放宽判据：判据看的是 A 端截图与诊断行，服端只是执行器。
#
# 本脚本由 visual-shot.yml 在「工具层 jar 铺进 $VB_RUN_DIR/mods/ 之后、./gradlew build 之前」调用，
# cwd = 仓库根。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

RUN_DIR="${VB_RUN_DIR:-$REPO/run}"
B_DIR="$REPO/run-client2"
SRV_DIR="$REPO/run-server"
say() { printf '== [item188-ally] %s\n' "$*"; }

say "1/2 复用 Item 122 的 prep-two-player.sh（三个运行目录 + jar + 模板 + cache 预热）"
bash "$HERE/prep-two-player.sh"

# 1b) 两台「小号」客户端的运行目录（run-client3 / run-client4）。
# 它们和 B 端一样只当「登录着的第三个/第四个玩家」，画面不进任何证据图：
# 窗口 480x270、视距 2、跳过多人警告。jar 从 run/ 抄一份（工具层）。
for d in run-client3 run-client4; do
    mkdir -p "$d/mods"
    cp -f "$RUN_DIR/options.txt" "$d/options.txt" 2>/dev/null || true
    for j in "$RUN_DIR"/mods/*.jar; do
        [ -e "$j" ] || { echo "缺 $RUN_DIR/mods/*.jar（工具层没拷进来）" >&2; exit 1; }
        cp -f "$j" "$d/mods/"
    done
done
say "两台小号的运行目录已就位：run-client3 / run-client4"

say "2/2 本场景专属：窗口 1536x864 + guiScale 1 + 小号减负 + 专用服种子"
BASE="$HERE/options-1536x864-scale2.txt"
[ -f "$BASE" ] || { echo "缺 $BASE（窗口尺寸模板）" >&2; exit 1; }
sed -e 's/^guiScale:.*/guiScale:1/' \
    -e 's/^skipMultiplayerWarning:.*/skipMultiplayerWarning:true/' "$BASE" > "$RUN_DIR/options.txt"
grep -q '^skipMultiplayerWarning:' "$RUN_DIR/options.txt" || echo 'skipMultiplayerWarning:true' >> "$RUN_DIR/options.txt"
cp -f "$RUN_DIR/options.txt" "$B_DIR/options.txt"
# B 端只当「登录着的第二个玩家」用：画面不进任何一张证据图，砍到最小换 CPU。
sed -i -e 's/^renderDistance:.*/renderDistance:2/' -e 's/^simulationDistance:.*/simulationDistance:2/' "$B_DIR/options.txt"
grep -E '^(guiScale|renderDistance|overrideWidth|overrideHeight|skipMultiplayerWarning|lang):' "$RUN_DIR/options.txt" || true
grep -E '^(guiScale|renderDistance):' "$B_DIR/options.txt" || true

# 只改 options.txt 不够：窗口是 FML 的 early window 先建出来的，options 里的 overrideWidth 会被它盖掉
# （云端首跑就是 854x480，见 run 48464321511 的 png 尺寸）。要动 run/config/fml.toml 的 earlyWindowWidth /
# earlyWindowHeight，且必须在这里写 —— visual-shot.yml 是先跑 prep、再起客户端。
set_fml_window() { # <run目录> <w> <h>
    local dir="$1" w="$2" h="$3" cfg="$1/config/fml.toml"
    mkdir -p "$dir/config"
    if [ -f "$cfg" ]; then
        sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $w/" "$cfg"
        sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $h/" "$cfg"
        grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = %s\n' "$w" >> "$cfg"
        grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = %s\n' "$h" >> "$cfg"
    else
        printf 'earlyWindowWidth = %s\nearlyWindowHeight = %s\n' "$w" "$h" > "$cfg"
    fi
}
set_fml_window "$RUN_DIR" 1536 864
set_fml_window "$B_DIR" 480 270
for d in run-client3 run-client4; do
    # 小号窗口与视距同理砍到最小：它们只负责落子/结盟，一帧画面都不进证据图
    sed -i -e 's/^renderDistance:.*/renderDistance:2/' -e 's/^simulationDistance:.*/simulationDistance:2/' "$d/options.txt" 2>/dev/null || true
    set_fml_window "$d" 480 270
done
grep -E '^earlyWindow(Width|Height)' "$RUN_DIR/config/fml.toml" || true
grep -E '^earlyWindow(Width|Height)' "$B_DIR/config/fml.toml" || true

# server.properties 已存在就不动（同 prep-two-player 的约定），只在没写种子时补一行。
grep -q '^level-seed:' "$SRV_DIR/server.properties" || echo 'level-seed=20261206' >> "$SRV_DIR/server.properties"
# 关 watchdog：软渲染三开时单 tick 会被拖过 60 秒，watchdog 会直接强杀服（run 48564211183）。
grep -q '^max-tick-time=' "$SRV_DIR/server.properties" || echo 'max-tick-time=-1' >> "$SRV_DIR/server.properties"
grep -E '^(online-mode|level-seed|level-type|view-distance|simulation-distance|max-tick-time):' "$SRV_DIR/server.properties" || true

# 两台小号的 project cache 也要预热（prep-two-player 只预热了 server 与 client2）。
# 理由同 prep-two-player.sh 第 5 节：A 端客户端跑着时再起 gradle 会抢默认 cache 的文件锁，
# 换 --project-cache-dir 后如果没有任务历史就会重编译一遍 build/（可能把 A 端读到的 class 改到一半）。
WARM3=(--no-daemon --console=plain -Dorg.gradle.jvmargs=-Xmx1024m)
for c in client3 client4; do
    say "预热 build/.gpc-$c"
    ./gradlew classes --project-cache-dir="build/.gpc-$c" "${WARM3[@]}"
done

# 四个客户端 run 的「准备」任务必须先串行做一次（downloadAssets 只写一份 assets 属性文件）。
# 并发起多台时，一台的 downloadAssets 正在写、另一台的 prepareXXXRun 正在读，就会炸
# 「Asset properties file does not contain assets_root」（run 48622409195 实测：
# client3 的 :downloadAssets 跑起来时 client2 正在写同一个文件，prepareClient3Run 直接失败）。
# 这里串行预热一遍，场景里那几台起的时候就都是 UP-TO-DATE。
say "串行预热四个客户端 run 的 prepare（assets 属性文件只许写一次）"
./gradlew prepareClientRun prepareClient2Run prepareClient3Run prepareClient4Run "${WARM3[@]}"

say "prep 完成。A=$RUN_DIR(25599) B=$B_DIR(25600) 小号=run-client3(25602)/run-client4(25603) 专用服=$SRV_DIR(25601)，MC 端口 25565"
