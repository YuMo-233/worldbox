#!/usr/bin/env bash
# Item 220「+N 展开看名单」云端场景的 prep。
#
# 「一台专用服 + 两台 runClient」那一整套由 prep-two-player.sh 提供（Item 122 已进主线），
# 这里不复制第二份。本场景只用<b>两个玩家</b>就够，理由见场景脚本文件头：
# 名单要的不是「几个不同的人」，而是「一个政体的盟友表里有 ≥6 个国」——
# 而这张表可以靠服务端的 ``/worldbox sim city found`` 造出一堆<b>没有玩家</b>的 AI 王国，
# 再逐个用 ``/worldbox diplo send ALLIANCE`` + ``respond accept`` 拉进同一个联盟
# （DiplomacyOffice.respond 的权限判定是「执行者玩家自己的国」，op 用 execute as 换执行者即可）。
# 所以两个真人玩家（Dev / Alex）就够：Dev 当名单的主人，Alex 陪跑当对照。
#
# 本脚本在 prep-two-player.sh 之上只补三件本场景特有的事：
#   1) 窗口 1536x864 且 guiScale=1。通用 options.txt 是 overrideWidth:0（窗口会退成 854x480），
#      而 guiScale=1 让设备像素与 GUI 像素一比一，诊断行里的牌面矩形 / 角标矩形 / 名单矩形
#      都是设备像素，判据裁图与「首行y > 0」这类断言不带 GUI 取整误差。
#   2) 专用服 level-seed 钉成 20261206：沙盘地形与其它场景同一份，画面基线才可复现。
#   3) 给 4 核 runner 减负：B 端只当「登录着的第二个玩家」+「应答外交信的执行者」，
#      画面没人看 ⇒ 窗口缩到 480x270、视距 2；专用服关掉 MC watchdog（max-tick-time=-1）。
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
say() { printf '== [item220-allylist] %s\n' "$*"; }

say "1/2 复用 Item 122 的 prep-two-player.sh（客户端 + 专用服的运行目录 + jar + 模板 + cache 预热）"
bash "$HERE/prep-two-player.sh"

say "2/2 本场景专属：窗口 1536x864 + guiScale 1 + B 端减负 + 专用服种子"
BASE="$HERE/options-1536x864-scale2.txt"
[ -f "$BASE" ] || { echo "缺 $BASE（窗口尺寸模板）" >&2; exit 1; }
sed -e 's/^guiScale:.*/guiScale:1/' \
    -e 's/^skipMultiplayerWarning:.*/skipMultiplayerWarning:true/' "$BASE" > "$RUN_DIR/options.txt"
grep -q '^skipMultiplayerWarning:' "$RUN_DIR/options.txt" || echo 'skipMultiplayerWarning:true' >> "$RUN_DIR/options.txt"
cp -f "$RUN_DIR/options.txt" "$B_DIR/options.txt"
# B 端只当「登录着的第二个玩家 + 外交应答执行者」用：画面不进任何一张证据图，砍到最小换 CPU。
sed -i -e 's/^renderDistance:.*/renderDistance:2/' -e 's/^simulationDistance:.*/simulationDistance:2/' "$B_DIR/options.txt"
grep -E '^(guiScale|renderDistance|overrideWidth|overrideHeight|skipMultiplayerWarning|lang):' "$RUN_DIR/options.txt" || true
grep -E '^(guiScale|renderDistance):' "$B_DIR/options.txt" || true

# 只改 options.txt 不够：窗口是 FML 的 early window 先建出来的，options 里的 overrideWidth 会被它盖掉。
# 要动 run/config/fml.toml 的 earlyWindowWidth / earlyWindowHeight，且必须在这里写 ——
# visual-shot.yml 是先跑 prep、再起客户端。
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
grep -E '^earlyWindow(Width|Height)' "$RUN_DIR/config/fml.toml" || true
grep -E '^earlyWindow(Width|Height)' "$B_DIR/config/fml.toml" || true

# server.properties 已存在就不动（同 prep-two-player 的约定），只在没写种子时补一行。
grep -q '^level-seed:' "$SRV_DIR/server.properties" || echo 'level-seed=20261206' >> "$SRV_DIR/server.properties"
# 关 watchdog：软渲染双开 + 一次 tick 60 国落子，单 tick 会被拖过 60 秒，watchdog 会直接强杀服。
grep -q '^max-tick-time=' "$SRV_DIR/server.properties" || echo 'max-tick-time=-1' >> "$SRV_DIR/server.properties"
grep -E '^(online-mode|level-seed|level-type|view-distance|simulation-distance|max-tick-time):' "$SRV_DIR/server.properties" || true

say "prep 完成。A=$RUN_DIR(25599) B=$B_DIR(25600) 专用服=$SRV_DIR(25601)，MC 端口 25565"