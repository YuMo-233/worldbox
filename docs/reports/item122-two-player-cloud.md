# Item 122 云端两个真客户端开一局

## 结论

<!-- RESULT_LINE -->

## 门禁

读数见 `item122-two-player-gates.md`（G463–G473），判据脚本 `ci/visual/scenario/worldbox/two-player-gate.sh`，
原始读数落 `ci-visual-out/worldbox/two-player/two-player-readings.txt`（云端 artifact `visual-YuMo-233/worldbox-<run>`）。

## 流程图：哪台机器调什么接口

```
GitHub Actions（ubuntu-latest，4 核 16G，Xvfb :99 1280x800）
  .github/workflows/visual.yml（本分支薄壳）
    └─ YuMo-233/mc-ai-scaffold 复用 workflow @visual-v4（visual-shot.yml）
        ├─ prep: prep-two-player.sh
        │    ├─ prep-yumoai.sh：yumoai 发布到 mavenLocal + 起 run/（A 端目录）+ options.txt
        │    ├─ 把 run/mods/*.jar（工具层 aiscaffold）拷给 run-client2/、run-server/
        │    └─ 各跑一次 ./gradlew classes --project-cache-dir=build/.gpc-{server,client2}
        │         （预热两个新 cache，场景里那两个 gradle run 就不带任务历史、不会撞锁/重编译）
        ├─ ./gradlew build
        ├─ client.sh start（VB_GRADLE_TASK=runClient）→ 进程 A
        │    ├─ A：runClient，gameDirectory=run/，aiscaffold 端口 25599，用户名 Dev
        │    └─ A 的 ApricityUI 调试口 25321（本机唯一能读 DOM 的客户端）
        └─ bash ci/visual/scenario/worldbox/two-player.sh   ← 本工单主场景

two-player.sh 内的进程与接口：
  进程                    端口        控制面
  ─────────────────────────────────────────────────────────────────────
  serverMp (专用服务端)    25565 MC   —
                            25601 HTTP scaffold /api/health /api/call mc.runCommand
  runClient（A：Dev）      25565 MC   —
                            25599 HTTP scaffold /api/* （vb_* 全部走这里）
                            25321 AUI DOM（aui_dom.py）
  client2（B：Alex）       25565 MC   —
                            25600 HTTP scaffold /api/* （B 无 AUI DOM，25321 写死被 A 占）

  调用方向：
    serverMp ◄──MC 25565── A、B 联机客户端
    serverMp ◄──HTTP 25601── two-player.sh（op Dev / list / /worldbox game status）
    A        ◄──HTTP 25599── two-player.sh（key / tap / text / screenshot / ui）
    A        ◄──HTTP 25321── two-player.sh（aui_dom.py box，量 #place-confirm 的 DOM 框）
    B        ◄──HTTP 25600── two-player.sh（key / tap / screenshot；B 无 DOM，确定按钮坐标借 A 量到的）

  一局的时序（全部界面驱动，玩家不敲任何 / 命令）：
    1 serverMp 起 → 等日志 Done ( 与 25601 /api/health 的 "world":true
    2 A 用原版界面连服：TitleScreen → Multiplayer → Direct Connection →
       client.text 填 127.0.0.1:25565 → Join Server（A 靠 client.sh 起的 runClient，改不了启动参数，只能走界面）
    3 client2 起 → 带 --quickPlayMultiplayer 127.0.0.1:25565 启动参数直连（B 改得了 programArguments）
    4 25601 发 mc.runCommand op Dev（把 A 端设为第一个 op，即房主判定）
    5 25601 发 /worldbox game status 存档（阶段 IDLE）
    6 A 按 J 开设置页 → 拍 a-setup → 点 worldSize 预设卡 + #ui-start → 服务端进 PLACING
    7 A 按 ESC 关页 → A 点地面（同坐标点两下，hover 下一帧才更新）→ 拍 a-select → 点 #place-confirm 落城
    8 B 按 J 点 #ui-start 验「非房主被拒」（服务端 [worldbox] 界面动作 ok=false）→ B 点地面 → 拍 b-select → 确认落城
    9 25601 发 /worldbox game status（阶段 RUNNING、两个王国）→ 拍 a-running / b-running
    10 trap 收尸：只杀场景启动的 java（TERM→KILL），workflow 起的 A 不动

## 改动清单

<!-- DIFF_LIST -->

## 实测记录

<!-- RUN_LOG -->

## 绕路与风险实测

<!-- DETOURS -->

## 产品 bug 清单

<!-- BUGS -->
