# Item 122 门禁读数（G463 ~ G473）

每条门禁写**真实命令与真实输出**。原始读数的出处：云端 run 的 artifact
`visual-YuMo-233/worldbox-<run_number>`（内含 `client.log`、`client-b.log`、`server.log`、
`two-player-readings.txt`、`two-player-gate.txt`、`png-stats.txt`、`shots/*.png`），
本 PR 的 `Build & GameTest` 运行记录。

| 门禁 | 内容 | 结论 | 读数出处 |
|---|---|---|---|
| G463 | 云端 PR CI `./gradlew build` 退出 0 | PASS | PR #75 运行 48432955471 `build` job |
| G464 | 云端 PR CI 全量单测 0 失败 | PASS | 同 job `> Task :test` 670 PASSED / 0 FAILED + 两组沙盘 GameTest 105/105 |
| G465 | 云端 run 成功 | PASS | visual run 48454710594（probe=0，33 条读数） |
| G466 | 两客户端同局在线（用户名不同、端口不同、目录不同） | PASS | `Setting user: Dev` / `Setting user: Alex` + 两条 `joined the game` |
| G467 | A 端点开始 → IDLE 变 PLACING | PASS | 服务端 `对局阶段 -> PLACING（第 1 局，种子 9117808025048615832，传送 2 人）` |
| G468 | A、B 各自选完 → RUNNING，status 两个王国都在 | PASS | `对局阶段 -> RUNNING` + status `已选 2/2`、两行 `玩家：Dev` / `玩家：Alex` |
| G469 | 五张图齐、nonblack ≥ 0.95 | PASS | `png-stats.txt`：0.9901 / 1.0000 ×4 |
| G470 | A/B 两张局内图互不相同 | PASS | 逐像素差 `differing=378455/409920 ratio=0.9232`（阈值 0.02） |
| G471 | 全程玩家零命令 | PASS | 服务端日志 `issued server command` 0 次 |
| G472 | visual.yml 重复 timeout_minutes 已修 | PASS（默认值 WARN） | 仓库 `origin/master` 的 visual.yml |
| G473 | diff 不碰 game/ 规则语义、sim/、net/ 协议 | PASS | `git diff origin/master...HEAD`：net/ 删除 0 行、非日志新增 0 行 |

## G463 / G464：云端 PR CI（PR #75 运行 48432955471，全部 success）

```
$ gh run view 48432955471 --json status,conclusion,jobs
in_progress success
build: completed/success
game-test: completed/success
```

**G463 PASS** —— `build` job 执行 `./gradlew build --console=plain`：

```
> Task :testClasses
> Task :test
BUILD SUCCESSFUL in 22s
```

**G464 PASS** —— 同一 job 里 `> Task :test` 的单测读数：日志里 `PASSED` 行 **670** 条，`FAILED` **0** 条，
job 整体 success。`game-test` job 的两组沙盘 GameTest 也全绿：

```
sandbox.size=512 : ========= 105 GAME TESTS COMPLETE IN 1.066 min ========
sandbox.size=512 : All 105 required tests passed :)
sandbox.size=1024: ========= 105 GAME TESTS COMPLETE IN 1.997 min ========
sandbox.size=1024: All 105 required tests passed :)
```


## G465 ~ G471：云端 run 48454710594（第 9 次，shot job success，判据脚本「结论：全部通过」）

发车命令（第 9 次，也是第一次全绿）：

```
$ gh workflow run visual.yml --repo YuMo-233/worldbox --ref YuMo-233/two-player-cloud \
    -f scene=worldbox/two-player \
    -f prep_script=ci/visual/scenario/worldbox/prep-two-player.sh \
    -f gate_script=ci/visual/scenario/worldbox/two-player-gate.sh \
    -f timeout_minutes=90 -f seed=20261206
$ gh run view 48454710594 --repo YuMo-233/worldbox --json headSha,status,conclusion
{"headSha":"f56701c1f695511ded8603ffc67421b324d4268e","status":"completed","conclusion":"success"}
```

job 时间：`02:13:20Z → 02:18:14Z`（4 分 54 秒）。场景自记分段：环境准备 27.3s、构建 55.9s、
客户端启动 15.7s、拍图 171.4s、收尾 1.1s，一轮 271.4s。

判据脚本输出的门禁段原文（`two-player-gate.txt`，逐条照抄）：

### G465 PASS —— 场景跑完

```
PASS G465 场景跑完（probe=0，读数文件非空，33 条读数）
```

### G466 PASS —— 两个真客户端同局在线

```
A 端 [02:14:59] [Render thread/INFO] [minecraft/Minecraft]: Setting user: Dev
B 端 [02:16:05] [Render thread/INFO] [minecraft/Minecraft]: Setting user: Alex
PASS G466 A 端用户名 Dev
PASS G466 B 端用户名 Alex
PASS G466 两台用户名不同（Dev vs Alex）
PASS G466 服务端日志有 Dev 加入（命中「Dev joined the game」）
PASS G466 服务端日志有 Alex 加入（命中「Alex joined the game」）
PASS G466 A 端 aiscaffold 端口 25599
PASS G466 B 端 aiscaffold 端口 25600
PASS G466 服务端 aiscaffold 端口 25601
```

运行目录也不同（来自 `/api/health` 的 `activityFile`）：A `…/worldbox/run/aiscaffold-activity.txt`、
B `…/worldbox/run-client2/aiscaffold-activity.txt`、服务端 `…/worldbox/run-server/aiscaffold-activity.txt`。
进服方式：A 走原版界面（Multiplayer → Direct Connection → 填 `127.0.0.1:25565` → Join Server），
B 走启动参数 `--quickPlayMultiplayer 127.0.0.1:25565`；服务端是专用服 `runServerMp`（路线 A）。

### G467 PASS —— A 端点开始，IDLE → PLACING

```
PASS G467 开局前 IDLE（IDLE）
PASS G467 点开始后 PLACING（PLACING）
PASS G467 服务端日志有阶段切换行（命中「对局阶段 -> PLACING」）
  服务端 UI 回执：NONE
```

A 端的点击链（`/api/input/tap` 的 `mode` 与产品日志对照）：

```
[02:16:22] 设置页点击 (128.0, 52.0) 命中 preset-worldSize-1024 已发=true
[02:16:23] 设置页点击 (386.0, 16.0) 命中 ui-start 已发=true
[02:16:24] [worldbox] 对局阶段 -> PLACING（第 1 局，种子 9117808025048615832，传送 2 人）
[02:16:24] [worldbox] 界面动作 player=Dev action=start ok=true msg=第 1 局开始（时间已暂停），进入选点阶段。已把 2 名玩家送到沙盘俯瞰位，点地图选落点。
```

`服务端 UI 回执：NONE` 是 B 端那一步的信息行：B 不是房主，`GameSetupScreen` 里所有动作按钮被
`setEnabled(canControl)` 置灰（`b.hitbox_dump=1`，点不到 `ui-start`），所以服务端一条 `player=Alex`
都没有 —— 这条只打印、不判负。

### G468 PASS —— 两人各自选点，进 RUNNING，两个王国都在

```
PASS G468 阶段 RUNNING（RUNNING）
PASS G468 服务端日志有 RUNNING 切换行（命中「对局阶段 -> RUNNING」）
PASS G468 A 点完确定后已选 1/2
  RUNNING status：… 阶段：RUNNING（进行中） 第 1 局 · 第 4 天 … 选点进度：已选 2/2（还剩 0 人） 王国：2 个（野生 AI 0 个）   - Dev（玩家：Dev）城 2 / 兵 6   - Alex（玩家：Alex）城 2 / 兵 6 规则：… settleMinDistance=16 …
PASS G468 王国列表里有 A 的城（玩家：Dev）
PASS G468 王国列表里有 B 的城（玩家：Alex）
  选点进度：2/2
PASS G468 全员选完（2/2）
```

两人的选点日志（各自客户端的产品日志）：

```
A [02:16:41] 放置预览 落点=(512,512) 合法=是（只挪预览，未建城，等确定）
A [02:16:48] 放置确认 落点=(512,512) 已发包（单击时城数不变，这一步才建）
B [02:17:22] 放置预览 落点=(512,512) 合法=否（只挪预览，未建城，等确定）
B [02:17:25] 放置预览 落点=(512,530) 合法=是（只挪预览，未建城，等确定）
B [02:17:31] 放置确认 落点=(512,530) 已发包（单击时城数不变，这一步才建）
```

`合法=否` → `合法=是` 这一步就是本次修的东西：两人共用一个俯瞰位，`settleMinDistance` 默认 100 会把
B 能用的点全挤掉，进 PLACING 之后用控制台改成 16（`rule.settle=已改 settleMinDistance = 16`），
A 的落子再触发 `pushGrid`，B 拿到的栅格才变成 16 格间距。

### G469 PASS —— 五张图齐、不是黑屏

```
PASS G469 a-setup.png nonblack=0.9901
PASS G469 a-select.png nonblack=1.0000
PASS G469 b-select.png nonblack=1.0000
PASS G469 a-running.png nonblack=1.0000
PASS G469 b-running.png nonblack=1.0000
```

`png-stats.txt` 全量（854×480）：

```
a-setup.png    854x480 unique=4081 nonblack=0.9901 brightness=68.78  meanRGB=(60.5,71.19,69.3)
a-select.png   854x480 unique=2447 nonblack=1.0000 brightness=106.31 meanRGB=(85.46,114.8,83.58)
b-select.png   854x480 unique=4500 nonblack=1.0000 brightness=106.97 meanRGB=(89.74,114.35,84.6)
a-running.png  854x480 unique=1954 nonblack=1.0000 brightness=40.31  meanRGB=(48.91,38.66,31.36)
b-running.png  854x480 unique=2023 nonblack=1.0000 brightness=75.28  meanRGB=(96.84,69.37,70.31)
```

文件大小：a-setup 157487B、a-select 74815B、b-select 91695B、a-running 43252B、b-running 42752B。

### G470 PASS —— A、B 两张局内图互不相同

```
  差分：sizeA=854x480 sizeB=854x480 compared=409920 differing=378455 ratio=0.9232
PASS G470 两张局内图有 0.9232 的像素不同（阈值 0.02）
```

云端没有 numpy/pillow（`frame_diff.py` 用不了），判据脚本 `sys.path.insert(0, "$LIB")` 复用仓库自带的
`ci/visual/png_stats.py` 的 `_decode_png` 自己逐像素比。

### G471 PASS —— 全程两个玩家一次命令都没发

```
  服务端日志里 'issued server command' 出现 0 次
PASS G471 玩家零命令（控制台指令不进这一行）
  场景脚本里 clientcommand 调用次数：1
  场景脚本里 srv() 调用次数：8
```

`clientcommand` 那 1 次是读屏让 A 走「点 Multiplayer → Direct Connection」用的输入注入，不是命令；
`srv()` 那 8 次全走服务端 25601 的 `mc.runCommand`（控制台 source，等于房主自己的开服操作）。

## G472：`.github/workflows/visual.yml` 的重复 `timeout_minutes`

```
$ MSYS_NO_PATHCONV=1 git show origin/master:.github/workflows/visual.yml | grep -n "timeout_minutes"
38:      timeout_minutes:
70:      # 调用时显式带 -f timeout_minutes=90（见 docs/reports/ai-advisor-cloud.md）。
71:      timeout_minutes: ${{ fromJSON(inputs.timeout_minutes || '45') }}
```

`with:` 块里只剩一个 `timeout_minutes`（重复的那把在 master 提交 `5e1ecc1 修 visual.yml 重复键` 里删掉了，
那是 Item 181 路线合进来的）。**PASS**。
但 `workflow_dispatch.inputs.timeout_minutes.default` 仍是 `'45'` 不是 90 —— **WARN**，
该默认值归 Item 181 路线维护，本分支按协调者指示不动这一行，实跑时一律显式传 `-f timeout_minutes=90`。

## G473 PASS —— diff 不碰 game/ 规则语义、sim/、net/ 协议

云端判据脚本原文：

```
  与 origin/master 的差异文件：
    .gitignore
    build.gradle
    ci/visual/scenario/worldbox/prep-two-player.sh
    ci/visual/scenario/worldbox/two-player-gate.sh
    ci/visual/scenario/worldbox/two-player.sh
    ci/visual/scenario/worldbox/two-player/eula.txt
    ci/visual/scenario/worldbox/two-player/server.properties
    docs/reports/item122-two-player-cloud.md
    docs/reports/item122-two-player-gates.md
    src/main/java/com/yumo233/worldbox/client/ui/DiplomacyScreen.java
    src/main/java/com/yumo233/worldbox/client/ui/GameSetupScreen.java
    src/main/java/com/yumo233/worldbox/net/GameSetupNetwork.java
PASS G473 没动 game/ 包（规则语义未变）
PASS G473 没动 sim/ 包
  net/ 删除行 0 条，非日志新增行 0 条
PASS G473 net/ 只多了日志行，协议未变
```

`net/` 的全部改动就这四行（`git diff origin/master...HEAD -- src/main/java/com/yumo233/worldbox/net/`）：

```
+import com.mojang.logging.LogUtils;
+import org.slf4j.Logger;
+    private static final Logger LOGGER = LogUtils.getLogger();
+            LOGGER.info("[worldbox] 界面动作 player={} action={} ok={} msg={}", player.getGameProfile().getName(), payload.action(), outcome.ok(), outcome.message());
```

协议字段、`dispatch` 的分派逻辑、包里内容全没动。
