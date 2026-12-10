#!/usr/bin/env bash
# Item 122 云端场景准备：先跑基线准备（yumoai + run/），再把「第二台客户端」和「专用服务端」
# 两个运行目录搭起来。由 visual.yml 的 prep_script 调用，cwd 必须是仓库根。
#
# 为什么需要这份：MDG 的 run 配置各自有 gameDirectory，两个客户端与专用服务端要各用各的目录，
# 否则存档/日志互相踩（而且 run/ 被 workflow 当 A 端目录用）。目录本身被 gitignore，
# 所以配置模板放在 ci/visual/scenario/worldbox/two-player/ 里随仓库走。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

# 1) 基线准备：yumoai 发到 mavenLocal、A 端的 run/ 目录与 options.txt
bash "$HERE/prep-yumoai.sh"

RUN_DIR="${VB_RUN_DIR:-run}"
mkdir -p "$RUN_DIR/mods" run-client2/mods run-server/mods

# 2) 两台客户端都跳过「多人游戏警告」界面（options.txt 是游戏退出时回写的，启动前先改）。
#    基线模板里是 false，云端要连服，改完各自留一份，不改共享模板。
sed -i 's/^skipMultiplayerWarning:.*/skipMultiplayerWarning:true/' "$RUN_DIR/options.txt"
cp -f "$RUN_DIR/options.txt" run-client2/options.txt

# 3) 工具层 jar（aiscaffold）是外部 mod：A 端目录里那份由 reusable workflow 拷进来，
#    第二台客户端与专用服务端都各要一份（否则连不上、也没有控制台指令通道）。
for d in run-client2 run-server; do
    for j in "$RUN_DIR"/mods/*.jar; do
        [ -e "$j" ] || { echo "prep-two-player: $RUN_DIR/mods 里没有 jar，工具层没拷进来" >&2; exit 1; }
        cp -f "$j" "$d/mods/"
    done
done
echo "prep-two-player: 各目录 mod 清单："
ls -1 run-client2/mods run-server/mods

# 4) 服务端配置模板（run-server/ 是新建的，直接拷；已存在就不动，保证重跑不覆盖）
[ -f run-server/eula.txt ] || cp "$HERE/two-player/eula.txt" run-server/eula.txt
[ -f run-server/server.properties ] || cp "$HERE/two-player/server.properties" run-server/server.properties

echo "prep-two-player: 就绪。A=run/(port 25599) B=run-client2/(port 25600) 服务端=run-server/(port 25601)"

# 5) 给场景里那两个额外的 gradle 调用各预热一份 project-cache-dir。
#    为什么：场景跑起来时，A 端那个 runClient 一直活着、占着默认 project cache 的文件锁，
#    同一份 cache 再起 gradle 只会干等（这就是工单要实测的「两个 gradle run 会不会锁死」）；
#    换 --project-cache-dir 能绕开锁，但新 cache 目录没有任务历史 ⇒ 那一跑会把 build/ 重编译一遍，
#    正好在 A 客户端跑着的时候改写 build/classes（JVM 万一半截读到一个 class 就崩）。
#    先在这里各跑一次 classes，把历史和产物都钉死，场景里那两个 run 就只剩「启动游戏」。
#    预热用的 JVM 参数必须和场景里的一致，否则 Gradle 认为是另一套配置、历史不算数。
WARM=(--no-daemon --console=plain -Dorg.gradle.jvmargs=-Xmx1024m)
for c in server client2; do
    echo "prep-two-player: 预热 build/.gpc-$c"
    ./gradlew classes --project-cache-dir="build/.gpc-$c" "${WARM[@]}"
done
echo "prep-two-player: 两份 project cache 已预热"
