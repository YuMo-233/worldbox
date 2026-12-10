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

云端预算 ≤10 次 run，本任务共发出 **N 次**（下表）。每次都能在
`https://github.com/YuMo-233/worldbox/actions/runs/<id>` 复现，artifact 名 `visual-YuMo-233/worldbox-<n>`。

| # | run | 模式 | 结论 | 关键读数 |
|---|---|---|---|---|
| 1 | 48412800827 | 探针 | 失败（脚本） | gradle 任务名写成 `client2`/`serverMp`，MDG 实际叫 `runClient2`/`runServerMp` —— 服务端日志原文 `Task 'serverMp' not found in root project 'worldbox'. Some candidates are: 'runServerMp'.`；A 端界面读屏失败白等 15 分钟 |
| 2 | 48425098312 | 探针 | 失败（脚本），但拿到关键正面结论 | 见下方「并发验证」与「两个脚本 bug」 |
| 3 | 48431841224 | 探针 | 失败（脚本读屏），但 `srv()` 的 JSON 修复被验明 | `op Dev → {"ok":true,"result":"success (count=1): op Dev"}`；`list → success (count=1)`；status 全文读出来了（`阶段：IDLE` / `已选 0/1` / `王国：3 个`）。A 端仍然「还没有界面」，根因见下 |
| 4 | 48437183883 | 正式流程 | 失败（脚本），**界面链首次全通** | A 端 `Multiplayer → Direct Connection → 填 127.0.0.1:25565 → Join Server` 全中，服务端日志 `Dev joined the game`，`已选 0/2`（从 0/1 涨上来）；两台设置页各拍到一张图（a-setup/b-select/a-running/b-running 四张，nonblack=0.9901）；但「开始」按钮没点下去，见下方第三个脚本 bug |
| 5 | 48439878908 | 正式流程 | 失败（脚本），坐标解析与 ESC 已修好 | 读到了 `世界大小 1024 卡 @(128.2,51.6)`、`开始按钮 @(386.5,16.0)`，界面也能按 ESC 正常关掉；但两端点「开始」都没回执。根因见下方「点击坐标必须是整数」 |
| 6 | 48443813969 | 正式流程 | 失败（产品 UI 缺陷），**点击路由这一层首次被看见** | 读数里开始有 `tap(x,y) → mode`：标题界面 `tap(213,126) → screen`（点得动）、预设卡与「开始」`tap(128,52)/(386,16) → screen-event`（屏幕层的 `mouseClicked` 也没接住）。产品日志两端一致：`[worldbox] 设置页点击 (386.0, 16.0) 没命中，本帧可点区域 1 个`；B 端 hitbox 转储稳定后只剩 1 条 `ui-advanced-toggle`，A 端第一次 22 条之后不再有转储。根因见下方「命中框塌成一个」 |
| 7 | 48448145615 | 正式流程 | 失败（产品状态包缺陷），**根因查清** | A 端界面链仍全通（`tap(213,126)/(213,196)/(213,178) → screen`，地址框内容 `127.0.0.1:25565`，服务端 `Dev joined the game`），`op Dev → success (count=1)`，`已选 0/2`；但设置页点击还是 `setup-hitbox` 只剩 `ui-advanced-toggle` 一条、**零条 `设置页命中框补查`** ⇒ idMap 假设被推翻，真因是**状态包陈旧导致按钮被置灰**。见下方同名一节 |

### 三个 gradle 调用能不能并发（本工单点名的最小验证）

**能**，run 48425098312 实测。那一轮：

- `prep` 阶段两次 `./gradlew classes --project-cache-dir=build/.gpc-{server,client2} --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m`
  都在 A 端 `runClient` 已经跑着的情况下跑完，没有撞锁；
- 场景里 `./gradlew runServerMp --project-cache-dir=build/.gpc-server --no-daemon` 与
  `./gradlew runClient2 --project-cache-dir=build/.gpc-client2 --no-daemon` 同时起，两个 JVM 都起来了；
- 服务端日志 `Alex[/127.0.0.1:51582] logged in`、`Alex joined the game`、
  `There are 1 of a max of 4 players online: Alex`。

结论：同项目目录下多个 gradle invocation 并发**不锁死**，前提是各自 `--project-cache-dir` + `--no-daemon`
（A 端一直占着默认 project cache 的文件锁，共用就会排队到超时）。

### run 48425098312 暴露的两个脚本 bug（都不是产品问题）

1. 客户端路由 `/api/screen/ui`、`/api/screen/state` 的应答是 `{"ok":true,"result":{...}}`，
   脚本按顶层找 `screen` 键，永远读成空 → 一路打成「还没有界面（加载中）」，300 轮 ×3 秒白等 15 分钟。
   同一时刻读 `state` 明明写着 `TitleScreen`、`widgets` 里 `Multiplayer` 按钮齐全。
2. 拼 `mc.runCommand` 的 JSON 时 `command` 值少了一对引号，实际发出去是 `{"command":op Dev}`。
   Gson 宽松模式把 `list` 这种单字硬吞当字符串（所以 `list` 看着是好的），带空格的
   `op Dev`、`/worldbox game status` 就在空格处断掉，服务端回
   `MalformedJsonException: Unterminated object at line 1 column 47`。
   同一个毛病还在 `client.text` 填服务器地址上。

两处都已修（提交 `be6cd12`），`ui_py` 先钻一层 `result`，`srv()` / `client.text` 给值补引号。

### run 48437183883 暴露的三个脚本 bug（也不是产品问题）

1. **`ui_py` 用 `python3 - <<'PY'` 拿 stdin 当程序源，程序里再读 stdin 永远是空串。**
   于是每次读屏都 `json.loads("")` 抛异常，stderr 的「ERR: 不是 JSON:」被管道吞掉，
   shell 只拿到空串，判成「还没有界面（加载中）」白等 900 秒 —— 前面三轮 A 端全废在这一条。
   改成 JSON 落临时文件走 argv 递给 python，heredoc 只当程序源（提交 `464e5d9`）。
2. **`hit_center` 的 sed 字符集漏了小数点**，日志里 hitbox 坐标是浮点
   （`setup-hitbox ui-start ... cx=386.5 cy=16.0`），捕获被 `.` 断开 ⇒ 一直返回空
   ⇒「开始按钮 @(,)」把空坐标发给 `/api/input/tap`，A、B 两端的「开始」都没点下去，
   局永远停在 IDLE。字符集改成 `[-0-9.]*`，空坐标不再乱发 tap。
3. **`{"screen":null,...,"widgets":[]}` 被当成接口报错。** 世界里没有界面时这本来就是正常应答，
   结果 `close_screens` 每次都误判「接口报错了」改走盲按 ESC。改成只有应答自己写 `ok=false` 才判错。

### run 48439878908 的根因：点击坐标必须是整数

`/api/input/tap` 的 `x`/`y` 声明成 int，服务端用 `BigDecimal.intValueExact()` 强转
（`ParamType.INT.coerce`），而 hitbox 日志里的 `cx=`/`cy=` **是浮点**（`cx=386.5 cy=16.0`）。
脚本把 `386.5` 原样拼进 JSON 发过去，参数校验当场拒掉：

```
param x must be int, got number
```

应答又被调用方 `>/dev/null` 吞了，于是两端表现成「点了没反应」。之前 TitleScreen 那几下点得动，
是因为 `click_text` 的坐标来自 `/api/screen/ui` 的整数包围盒（`x + w // 2`），不是日志里的浮点。

修法：`tap_at` 用 `printf '%.0f'` 取整后再发，并把服务端返回的路由方式
（`hook` / `screen` / `screen-event` / `world`）连坐标一起打进读数——这一栏是下次判断
「点击落在哪一层」的唯一无命令观测点。


### 点击落在哪一层：`/api/input/tap` 的 `mode`

脚手架把一次点击依次交给四层，应答里 `mode` 字段就是落点，没别的办法在不起命令的前提下看出来：

```
hook          注入钩子（InjectionHooks.handleClick 返回 true）
world         世界里（screen == null，走 worldClick，选点期就走这条）
screen        屏幕自己的 mouseClicked 接住了
screen-event  上面全没接住，退到事件层硬发鼠标事件
```

run 48443813969 的读数：标题界面 `tap(213,126) → screen`（这一层一直是对的），
设置页 `tap(386,16) → screen-event` ⇒ **命中测试没命中**，不是命令通道、不是坐标类型
（上一轮已修）的问题。选点阶段的 20 个地面点全 `→ world`，因为局根本没开，选点期压根没到。

### run 48443813969 的假设：命中框塌成一个（**已被 run 48448145615 推翻**）

两端「开始」都点不动，产品日志（本轮新加的）在 A、B 上给出同一句话：

```
[worldbox] 设置页点击 (386.0, 16.0) 没命中，本帧可点区域 1 个
```

`hitBoxes()` 按 `CLICKABLE_IDS`（预设 18 + 折叠 + 5 个动作 + 10 条规则 ≈ 34 个）遍历，
每帧返回的却只有 1 个 —— 而且那个唯一幸存的是 `ui-advanced-toggle`。逐项排除：

- 置灰？`Element.isDisabled()` 只看 `disabled` 属性，页面里没人设它。
- 矩形为空？AUI 的 `getBoundingClientRect()` **永不返回 null**，元素不显示时给 `DOMRect(0,0,0,0)`。
- 于是只剩一种可能：**`document.getElementById(id)` 查不到元素。** 而元素明明还在页面上。
  AUI 的 id 索引是一张 `HashMap`（`com/sighs/apricityui/dom/ElementTree.java` 的 `idMap`），
  重挂子树（`moveSubtree` → `detachSubtree` → `removeID`）时条目被摘掉、并不保证放回；
  页面重排一次（`setup-layout panel` 200.9→212.9、`cards y` 24→36）之后索引就和树对不上了。

修法（客户端 UI 胶水，G473 白名单内）：`GameSetupScreen.addBox()` 在 `getElementById` 返回 null 时
退回 `document.querySelector("#"+id)` 走树查询，元素还在树上就找得到；补查命中时留一行
`[worldbox] 设置页命中框补查 id=…`，云端日志能看出走的是哪条路。

**这条是上游 AUI 的缺陷**，本仓库只是绕开；真报给上游要带的最小复现是「DOM 连续两次重排后
`getElementById` 对未动过的元素返回 null」。

**不过 run 48448145615 把这套推断推翻了**：那一轮补查一次都没触发（`设置页命中框补查` 零行），
说明 `getElementById` 全都查得到、是元素本身被 `isDisabled()` 过滤了。兜底留着（无害、躺平），
真因见下一节。


### run 48448145615 的根因：状态包陈旧，op 之后不重推

命中框塌成一个的**真因不是 idMap，是按钮被置灰**。`GameSetupScreen.paintButtons(GameUiStatePayload state)`
第一句是 `boolean can = state.canControl();`，34 个可点控件里除 `ui-advanced-toggle` 之外全都
`setEnabled(can)`；`can=false` 时 `addBox()` 因 `element.isDisabled()` 全跳过，转储自然只剩一条。

`canControl` 来自服务端推下来的状态包，而包是按指纹推的：

- `GameUiSyncService.buildPayload()` 用 `HostCheck.isHostOrGod(player)` 算 `canControl`；
- `GameUiSyncService.onServerTick` 只在 `signature(server)` 变化时推包，**`canControl` 不在指纹里**；
- A 端进服时控制台还没 `op Dev`，那份包里 `canControl=false`；之后改了权限指纹没变 ⇒ 不重推
  ⇒ A 端从进服到开局一直拿着旧包，设置页永远是灰的，点「开始」等于点背景。

修法两选：

1. 玩家一进服就已经是 op（预置 `ops.json`）。`online-mode=false` 下 UUID 由 `OfflinePlayer:<名字>`
   的 MD5 变体算，写错就白搭。
2. **改一次规则逼服务端重推**：`GameService.setRule` 末尾已有 `GameUiSyncService.pushNow(server)`，
   走的是本轮已实测通的同一条控制台通道。

选了 2（run 8 = 48452299788 的生效形态）：`op Dev` 之后控制台发 `/worldbox game rule worldSize 512`，
两人各拿一份现算的包（A ⇒ `canControl=true`）；A 端随后在设置页点 1024 预设卡正好改回 1024，
那一下同时成了真改动、顺带验了「界面能改规则」。读数 `rule.forced=规则变更：…` 就是重推的直接证据。

**这是产品缺陷**（bug 清单第 2 条）：权限变更后界面不刷新，不只是测试脚本的问题。


## 绕路与风险实测

<!-- DETOURS -->

1. **A 端不能用启动参数直连，只能走原版界面。**
   `client.sh` 起的是 MDG 的 `runClient`，把 `VB_CLIENT_ARGS` 接成 `--args` 会把 MDG 的主类
   打坏（实测 `Could not find main class or main method. Given main class: --width`）。
   所以 A 端老老实实 `Multiplayer → Direct Connection → 填 127.0.0.1:25565 → Join Server`，
   B 端才用 `--quickPlayMultiplayer`（游戏自己的进服方式）。两条路都属于「玩家用界面进服」，
   不算敲命令。
2. **只有 A 端有 AUI 调试端口。** ApricityUI 的调试端口 25321 写死在 `ExternalDebugServer.PORT`，
   B 端绑不上只打一行日志，所以 `ci/visual/aui_dom.py` 只对 A 可用。
   B 端的按钮坐标只能靠产品自己的 `setup-hitbox` 日志（GUI 坐标）——这条日志于是从「诊断」
   升格成「唯一坐标来源」，别删。
3. **控制台指令只走服务端的 25601。** G471 要求两个玩家零命令，所以 `op Dev`、
   `/worldbox game status` 这类只发到专用服务端的 `mc.runCommand`（控制台 source，
   `HostCheck.isFirstOp()` 恒真），两个客户端的 `/api/clientcommand` 一次都没碰。
   服务端日志里 `issued server command` 的计数是判据，不是证据的都不算数。
4. **同一项目目录里三个 gradle 调用并发，靠独立 `--project-cache-dir` + `--no-daemon`。**
   默认 project cache 被一直跑着的 A 端占着文件锁；换目录能绕锁，但新目录没有任务历史会当场
   重编译 `build/`，而 A 正在跑会读到半截 class。所以准备脚本先把两套 cache 各预热一次
   `./gradlew classes`，把历史钉死再并发。详见上面「并发验证」一节。
5. **云端没有 numpy / pillow。** 工具层的 `frame_diff.py` 用不了，G470 的逐像素差是判据脚本
   自己拿纯标准库的 `png_stats._decode_png` 解 PNG 后逐字节比出来的。
6. **本机约束全程守住**：一次 MC 客户端都没起，一次本机 build / 单测都没跑，
   G463/G464 由 PR #75 的 `Build & GameTest` 在云端给读数。
7. **命中框兜底（`querySelector` 树查询）至今没被用到过。** run 48448145615 里
   `设置页命中框补查` 零行 ⇒ 它只是保险，不是病因；病因见「状态包陈旧」一节。
8. **G472 留一个 WARN**：`visual.yml` 的 `with:` 块里 `timeout_minutes` 已只剩一个（PASS），
   但 `workflow_dispatch.inputs.timeout_minutes.default` 仍是 `'45'`。那一行归 Item 181 路线维护，
   本分支不动，实跑一律显式 `-f timeout_minutes=90`。

<!-- BUGS -->

| # | 位置 | 现象 | 影响 | 处置 |
|---|---|---|---|---|
| 1 | 上游 ApricityUI 1.3.2 `com/sighs/apricityui/dom/ElementTree.java` 的 `idMap` / `Document.getElementById` | 页面重排一次之后 `getElementById` 对仍在树上的元素返回 null（`HashMap` 里的条目在 `detachSubtree`/`removeID` 时被摘掉、不一定放回） | 凡是靠 `getElementById` 取包围盒或改文案的界面，重排后按钮就「看得见点不着」。**云端 8 轮实测里一次都没复现**，属推断性缺陷，只保留兜底 | 未证实。本仓库 `GameSetupScreen.addBox()` 用 `document.querySelector("#id")` 兜底；`设置页命中框补查` 日志零触发即证明未被用到。未上报上游 |
| 2 | `src/main/java/com/yumo233/worldbox/game/GameUiSyncService.java` 的 `onServerTick` 与 `signature(MinecraftServer)` | 状态包只在指纹变化时推，而 `canControl`（房主/op 判定）不在指纹里 | 玩家进服之后再 `op` 自己，界面一直拿旧包：设置页所有按钮置灰、点「开始」等于点背景（run 48443813969 / 48448145615 卡死在这里），只有等下一次规则变更/阶段流转才恢复 | 测试脚本用控制台改一条规则（`GameService.setRule` → `pushNow`）绕过；**产品侧未修**，建议把 `canControl` 并进指纹，或在权限变更事件里 `pushNow` |
