# 对局设置界面（game setup UI）

目标：两个人不背命令也能开一局 —— 按键打开对局设置页，改规则、点「开始对局」，全体进选点；
顶部状态条常驻显示阶段 / 第 N 天 / 剩余人数；一局结束后点「下一局」。

服务端状态机本来就能跑（`GameService.start` / `placePlayer` / `beginRunning` / `next`、
`/worldbox game …` 指令、选点栅格与落点包都在）。这次只补入口：**第一个 KeyMapping + 一页 AUI + 两对网络包 + 状态条一个 chip**。

## 1. 入口与链路

| 层 | 类 / 资源 | 说明 |
|---|---|---|
| 键位 | `client/GameSetupKeys.java` | 默认 `J`，分类 `worldbox.key.category`、名字 `worldbox.key.game_setup`；`ClientTickEvent.Post` 里 `consumeClick()` → `setScreen(new GameSetupScreen())` |
| 界面 | `client/ui/GameSetupScreen.java` + `resources/worldbox/pages/hud/setup.html` | 真 `ApricityScreen`（不是平面 HUD 文档） |
| 上行包 | `net/GameSetupActionPayload.java` + `net/GameSetupNetwork.java` | `worldbox:game_setup_action`，动作 `rule|start|next|end|pause|resume` |
| 下行包 | `net/GameUiStatePayload.java` + `net/GameUiStateInbox.java` | `worldbox:game_ui_state`，阶段 / 天数 / 人数 / 六条可改规则 / 十条规则文案 / 回执 |
| 服务端唯一入口 | `game/GameSetupService.java` | 先 `HostCheck.isHostOrGod(ServerPlayer)`，再调 `GameService`；失败文案原样回给点的人 |
| 推送 | `game/GameUiSyncService.java` | 每 5 tick 比指纹变化才推；阶段流转 / 规则变更时 `pushNow`；点按钮后 `pushTo` 补一份带回执的 |
| 状态条 | `client/ui/AuiHud.java` + `status.html` 的 `#chip-phase` | `等待` / `选点 1/2` / `进行·剩 2 国` / `暂停·剩 2 国` / `结束·剩 1 国` |

页面发布：`HudResources.UI_FILES` 加了 `setup.html`，`UI_VERSION` 5 → 6（不涨版本老客户端不会重拷，按键下去是空白页）。

## 2. 定下来的事（为什么这么做）

- **用真 Screen，不用平面 HUD 文档。** 平面文档在鼠标被 grab 时收不到鼠标事件，只能自己算包围盒
  （`PlacementConfirmHud` 那套）；真 Screen 打开时 AUI 自带的 click 分发能命中元素，按钮就是 `div` + `target.closest("#id")`。
- **界面不自作主张。** 房主判定、阶段判定、规则区间全在服务端 `GameSetupService` / `GameRules`；
  界面上的置灰只是提示（`canControl`、`mapLocked` 由服务端算好随包下发），非房主就算硬点也只会收到拒绝文案。
- **`pushTo` 先推全量再补回执。** 客户端 inbox 只留最新一份，顺序反了会把人自己看到的成败覆盖成空回执。
- **规则热生效**靠现有的 `GameService.setRule` → `applyHotRule`（`SETTLE_MIN_DISTANCE` / `MARCH_SPEED_BLOCKS_PER_DAY` / `GLOBAL_SPEED`）；
  `worldSize` / `worldSeed` 是地图项，开局后服务端回「地图已锁定，要改就重建世界」，界面同步置灰。
- **暂停 / 恢复按钮只放在设置页。** 顶部状态条只显示「进行 / 暂停」，不做点击 —— 平面 HUD 文档在 grab 时收不到鼠标，
  要做就得再写一套包围盒命中，收益不抵成本。状态条上能一眼看到「暂停·剩 N 国」。
- **界面状态与规则文案同一口径。** 可改六项由 `GameRules.UI_FIELDS` 定义，包里的 `fields()` 和页面的输入框都按它生成，
  加字段只改一处。
- **开页面先补解压。** 玩家在沙盘外（主世界等开局）按键时 `AuiHud.bootstrap` 还没跑过，`GameSetupScreen.init()`
  里先调 `HudResources.ensureExtracted()`，否则模板文件缺失会开出一个空白页。

## 3. 边界行为（都有门禁用例兜）

| 场景 | 行为 |
|---|---|
| 非房主点任何按钮 | 全拒，文案「只有房主或上帝能用这个」；阶段与规则一字不动 |
| 连点两次「开始」 | 第二次回「已经在局中（选点中）」，状态不变、不抛异常 |
| 两个人只落了一个点 | 阶段停在 PLACING、时间仍是 0 速；第二个点落下才自动 `beginRunning` |
| 开局后改世界大小 / 种子 | 拒，文案「地图已锁定，要改就重建世界」 |
| 对局没结束点「下一局」 | 拒，文案「只有已结束的对局才能开下一局」 |
| 开局前改速度等六项 | 立刻生效（服务端当场变，不是下一局） |
| 会话断线 / 假连接（GameTest） | `GameUiSyncService.send` 判 `connection` 与 `hasChannel`，没通道直接跳过 |

## 4. 门禁

`GATES.md` 追加 G290 – G297（在共享的 `D:/app/小游戏mod/GATES.md`，本仓 `.gitignore` 不含它）。
六条 GameTest 在 `gametest/GameSetupUiGameTest.java`（batch `g290`…`g295`），九条纯单测在
`game/GameRulesUiFieldsTest.java`（5 条）与 `client/ui/GameSetupPageTest.java`（4 条）。

本轮读数（2026-12-08，本机 headless 槽）：

- `./gradlew compileJava` → `BUILD SUCCESSFUL`
- `./gradlew clean test build` → `BUILD SUCCESSFUL in 31s`；`GameRulesUiFieldsTest` 5 条、`GameSetupPageTest` 4 条，0 失败
- `JAVA_TOOL_OPTIONS="-Xmx1500m" ./gradlew runGameTestServer` → `BUILD SUCCESSFUL in 4m 6s`，日志末行
  `All 93 required tests passed :)`；`Running test batch 'g290:0'` … `'g295:0'` 各出现一次，93 = 当前 `@GameTest` 注解总数

机器坑：本机空闲内存只有几百 MB 时第一次跑挂在 `Native memory allocation (mmap) failed to map 467664896 bytes for G1 virtual space`
（`error='页文件太小'`），是环境不是代码；`./gradlew --stop` + `JAVA_TOOL_OPTIONS="-Xmx1500m -XX:MaxMetaspaceSize=512m"` 之后一次过。

云端 CI（PR #34，run 48021350259）：`build` success；`game-test` 的 `sandbox.size=512` 与 `1024` 两档各
`93 GAME TESTS COMPLETE` + `All 93 required tests passed :)`（512 用 1.113 min，1024 用 1.890 min）。
⇒ 六条新用例在两种沙盘尺寸下都过，落点搜索不依赖世界大小。

## 5. 没做完 / 没验的

- **截图进度**：`docs/debug_shots/game-setup/` 已有 `00-setup-scale1.png`（GUI 缩放 1）、`02-placing.png`（选点中）、
  `03-running.png`（进行·剩 1 国）、`04-next.png`（已结束 + 顶部「下一局」）；`01-setup.png` 是七改之前的旧版面，
  待按缩放 2 与缩放 1 各重拍一张覆盖。
- **界面点击已补输入桥，但还没在真机复拍验证**：真机上点 AUI 按钮不触发（`InputInjector.tap` 走 screen-event 层，
AUI 返回 false），本轮的阶段流转是用 `/worldbox game start|place|end` 命令走的。现在界面自己算包围盒命中
（见 §7 末段），离屏单测覆盖判定逻辑，真机那一下等叫号后随截图一起验。
- **选点阶段别人落点的可见性**沿用现有 `SetupSyncService.pushGrid` 的行为，本轮没动。

## 6. 真机上怎么验（等叫号后照这个走）

1. 起服务端 + 客户端，两个玩家进服（一个 op 当房主）。
2. 任意玩家按 `J`：应弹出「对局设置」页；普通玩家看到按钮全灰、`ui-role` 写「你只能看」。
3. 房主把「开局人口」改成 40 → 点「改」→ `ui-msg` 出现「已改 startPopulation = 40」，上面「当前规则」那一行同步变。
4. 点「开始对局」→ 两人被推进沙盘、时间暂停、点地图落点；顶部状态条 chip 依次是 `选点 0/2` → `选点 1/2`。
5. 两人都落点 → 自动开局，chip 变 `进行·剩 2 国`，`#day` 随天数走；设置页里点「暂停」→ chip 变 `暂停·剩 2 国`。
6. 设置页点「结束」→ chip `结束·剩 N 国`，回主世界；再按 `J`、「下一局」→ 重建沙盘回选点，`ui-round` 变第 2 局。

## 7. 真机观感七改（分支 `YuMo-233/setup-ui-polish`，PR #39）

第一次真机拍图后主人按图点了七条，逐条落点与读数：

| 问题 | 改法 | 位置 |
| --- | --- | --- |
| 规则区是驼峰 + 等号，看不懂 | `describeLines()` 改中文标签，输出 `标签：值（备注）`，十行 | `game/GameRules.java` |
| 长条被省略号截断 | `.wb-rule` 改 `white-space: normal` + `text-overflow: clip`，规则两列 | `hud.css` |
| 提示行是英文 | 界面提示改「种子填 0 就是随机。」；键位提示仍走语言文件（页面里不许硬编码「按 J」） | `setup.html` |
| Event Log 与「未选中」面板重叠 | 没选中就整块隐藏左上角面板 | `AuiHud.java` |
| 速度芯片看不懂 | `x1` → `1 倍`，暂停 →「已暂停」，倒计时加单位 `%.1f 秒换天` | `AuiHud.java` / `GameSetupScreen.java` |
| 缩放 1 下字只有 9 像素、右列「改」贴边 | 新增 `@media (min-height: 300px)` 一档：720 宽、13/16px、输入 104×20、按钮 96×24、小按钮 44×20 | `hud.css` |
| 低缩放有棕底没字的空城名牌 | 界面打开时世界层不画牌面（文字层本来就整层跳过）；另加 `MIN_TEXT_DEVICE_PIXELS=2`，字会画成 1 设备像素的牌整块剔除 | `NameplateRenderer.java` / `NameplateTextLayout.java` |

另外面板改「宽而扁」（400 宽 / 230 高 / top 4），`#ui-start` 等五个操作按钮提到规则区上面，
一开页就在视野里；`UI_VERSION` 8 → 9（`setup.html` 与 `hud.css` 变了，客户端必须重拷）。

本轮读数（2026-12-08，本机）：

- `./gradlew test --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 32s`；
  `build/test-results/test/TEST-*.xml` 汇总 `files=72 tests=497 failures=0 errors=0`
- `GameRulesUiFieldsTest` 6 条（含新 `rules_text_is_chinese_and_has_no_camel_case_or_equals`）、
  `NameplateTextLayoutTest` 10 条（含新 `tiny_font_on_low_gui_scale_is_rejected_before_drawing`）、
  `GameSetupPageTest` 4 条，三份 XML 全 `failures="0" errors="0"`
- 云端 CI（PR #39，run 48081361004）：`build` success；`game-test` 的 `sandbox.size=512` 用 `58.44 s`、
  `1024` 用 `1.837 min`，两档都 `94 GAME TESTS COMPLETE` + `All 94 required tests passed :)`

### 真机点击输入桥（`SetupHitTest` + `GameSetupScreen`）

真机上 AUI 自己的 click 分发点不中按钮，根因是 AUI 只在 `activeElement != null` 时才补发 click
（`dispatchMouseUpFollowupEvents`），而点按钮不聚焦任何输入框；`mcadb tap` 走的 screen-event 层也因此返回 false。
做法照 `PlacementConfirmHud`：界面拿每个按钮的 `getBoundingClientRect()` 自己判命中。

- `client/ui/SetupHitTest.java`：纯几何（`record Box(id,x,y,width,height)` + `hit(List<Box>,x,y)`，倒序遍历 =
  后画的盖在上面，宽高非正跳过，半开区间），不碰 AUI/MC 类型，纯单测能钉死。
- `GameSetupScreen`：覆写 `mouseClicked` → `handleClick(guiX,guiY,button)` → `SetupHitTest.hit(hitBoxes(),…)` →
  命中 `activate(id)` 发同一种动作包、没命中返回 `false` 交回 AUI/原版（输入框还要吃事件）。`hitBoxes()` 覆盖
  `ACTION_BUTTONS` 与 `RULE_BUTTONS` 两类，置灰（`isDisabled()`）的按钮不进列表。
- 脚本点击桥：装有 aiscaffold（只是 `run/mods` 里的调试 mod）时，`ModList.get().isLoaded("aiscaffold")` →
  `Class.forName` + `Proxy` 反挂 `InjectionHooks.register`，`click(guiX,guiY,button)` 直接进同一个 `handleClick`；
  `removed()` 里卸载。整段 `try/catch`，挂不上只打一条日志 ⇒ **不对 aiscaffold 加编译期依赖**，正式包不受影响。

读数（2026-12-08，本机）：`./gradlew test --rerun-tasks --console=plain` → `files=73 tests=503 failures=0 errors=0`；
`SetupHitTestTest` 6 条 `failures="0" errors="0"`；`./gradlew build` → `build/libs/worldbox-1.0.0.jar` 重新产出。
`SandboxSimTest.perf`（阈值 2 ms/tick）在本机被并行线的 MC 客户端抢 CPU 时会读到 3.5–4.1 ms 假红，
空载 `--rerun-tasks` 连跑 4 次全过。

#### 云端喂坐标（`/api/input/tap` 用哪组数）

界面每次布局变化会把可点区打进日志（`setup-hitbox` 前缀纯 ASCII，GBK 日志也 grep 得到），一个按钮一行：

```
[worldbox] setup-hitbox ui-start x=.. y=.. w=.. h=.. cx=.. cy=..
[worldbox] setup-hitbox ui-next …
[worldbox] setup-hitbox apply-startPopulation …
```

- **取中心点**：`cx` / `cy` 就是可以直接喂 `/api/input/tap` 的 `x` / `y`（GUI 像素，与 AUI
  `getBoundingClientRect()` 同一坐标系；本机 2026-12-08 那轮 tap 用的也是这套，只是那时没有命中桥所以点不动）。
- **哪些 id 会被列**：`ui-start`/`ui-next`/`ui-end`/`ui-pause`/`ui-resume` 五个动作按钮，加六个
  `apply-worldSize`/`apply-worldSeed`/`apply-startPopulation`/`apply-warPrepDays`/`apply-globalSpeed`/
  `apply-godToolsEnabled`。置灰（服务端不给这个玩家控制权、或阶段不允许）的按钮**不进列表** ⇒ 日志里没有它
  就说明当前点不动，别硬点。
- **读法**：`grep setup-hitbox run/logs/latest.log | tail -11`（一次完整布局最多 11 行；某条规则按钮置灰就少一行）。
  云端场景起客户端 → 按 `J` 开页 → 等一帧 → grep → tap `cx/cy`。
- 布局随 GUI 缩放变化（缩放 1 走 `@media (min-height: 300px)` 的 720 宽档，缩放 2 走 400 宽档），
  **不同缩放别复用坐标**，每档各自 grep 一份。
- 布局没变时不重复打日志；换分辨率/改规则导致重排才会再打一遍。

## 8. 云端取证：开局后 / 结束两屏（分支 `YuMo-233/match-settings`）

验收要四张图：设置页 ✔、选点中 ✔、**开局后状态条**、**结束后下一局**。后两张补在
`ci/visual/scenario/worldbox/ui-shots.sh` 的 03 之后，判据是 `ui-gate.sh` 的 12 / 13 两节（门禁 G397 ~ G399）。

**开局不靠鼠标点。** 选点确认是 AUI 叠层，tap 落到哪一格由相机决定；取证要的是「开局后这一屏」，
所以用服务端命令口替玩家落子 `/execute as @a at @s run worldbox game place`——单人局只有一个人，
落完一个点 `GameService` 自己 `beginRunning`。

- `placeHere` 读「玩家脚下这一格」，而 `GameService.start` 的概览传送把玩家放在棋盘中心
  （y = `min(maxBuildHeight-4, 200)`，x/z 随世界大小变，**不写死坐标**）；中心是水/陡坡会被拒，
  就按九宫格相对 `tp` 32 格再落。位移与落子必须是**两条指令**：原版 `tp` 认 `~`，`worldbox game place`
  的坐标参数是 `IntegerArgumentType`，不认相对坐标。
- 成没成只认日志 `[worldbox] 对局阶段 -> RUNNING`（指令回包只有 ok + count，不带文案）；
  落点被拒看 `[worldbox] 投部落被拒：<玩家> @x,z —— <hint>`。

**状态条是 AUI 浮层，只在没有界面挡着时才画。** 03 点完「开始对局」后设置页可能还挂着，
拍 12 之前必须 `close_screens` 关干净，否则拍到的是设置页而不是状态条——判据里
「12 拍图时没有界面挡着」就是在守这一条。

**「下一局」在设置页的高级折叠区里**（`#ui-next` 在 `#ui-advanced` 内，默认 `wb-hidden`），
13 要先 `dom_click '#ui-advanced-toggle'` 展开再抓 `#ui-next` 的框。

云端读数（run [48230370229](https://github.com/YuMo-233/worldbox/actions/runs/48230370229) / artifact `visual-worldbox-140` / head `1efe409` / 判据 **80 PASS、0 FAIL**）：

| 项 | 实测 |
|---|---|
| 12 落子 | `12 第 1 次落子后开跑`（棋盘中心那一格直接落成） |
| 12 阶段 | `阶段：RUNNING（进行中） 第 1 局 · 第 1 天 · 模拟速度 1×` |
| 12 视图 | `name=null`、`854×480 scale=1.0`（没有界面挡着） |
| 12 状态条 | `#status 0 0 854 22`；`#day 2`；`#phase 进行·剩 1 国`；`#speed 1 倍` |
| 13 阶段 | `阶段：ENDED（已结束） 第 1 局 · 第 3 天 · 模拟速度 0×` |
| 13 界面 | `GameSetupScreen`；`#ui-status 第 3 天 · 对局结束 · 1 国存活`；`#ui-next 80 322 96 24` |

场景坑（不是产品问题）：`04-chat-buttons.png` 的「有效帧」判据（unique ≥ 800）挂背景细节——
settle 之后玩家一直低头 90° 看脚下，聊天屏又只占屏幕一角，白天那次 unique 掉到 661 假红
（夜里那次 1102 是侥幸过线）。修法是把镜头抬平（站高 10 格、低头 30°，世界已关摔落伤害），
让画面里有天空 + 地平线 + 地形，而不是调门限；改完 04 的 unique 是 3253。
