# Item 298 —— 指挥入口与文案

结论先讲：这一轮把「指挥台」从「只有一条循环倍速芯片」改成「档位直选 + 快进一年 + 剩余时长」，
设置页补上「本局时长」读数卡和「AI 宣战」占位卡，HUD 文案按「对别人说话」的口吻重写。
天数与剩余时间的口径写进 `GameDuration`（纯算术、可单测），归本 item；**天数常量本身归 Item 300**。

## 做了什么

### HUD 控制条（状态条下方，不挡选城/放建器）

`status.html` 新增 `#ctl`，AuiHud 自算每个格子（含行、含按钮）的包围盒：

- 顶栏 `#chip-speed` 常显倍速读数，点一下循环到下一档；
- `#ctl-speed-toggle`：按钮上写当前档（如「速度 4× ▾」），点击展开 / 收起默认折叠的 `#ctl-speed-menu`，开合本身不发指令；
- `#ctl-speed-0/1/2/4/8`：菜单展开后可直接点档改流速，当前档高亮；
- `#ctl-year`：一次推进 360 天（界面口径 1 年 = 360 天，**与 `/worldbox time jump 1y` 的 365 天不是同一把尺**，
  两个口径都只在代码注释与本报告里写死，界面上不混用）；
- `#ctl-dur`：常驻「剩 X 天（约 Y 分钟）」，速度一变跟着变；
- 鼠标压到控制条可点格或顶栏倍速芯片上，`#ctl-hint` 立即显示对应说明（`worldbox.hud.ctl.hint.*`），默认 idle 挂 `wb-hidden` 整行不占位；说明文字随 hover 或 `H` 焦点向右展开（Item 408），鼠标移开且没有焦点时收回。
  悬停仍由 AuiHud 逐帧算鼠标位置，不走 AUI 的 hover 事件（它只绑过 click/keydown）。

命中规则：控制条整条 `pointer-events:none`（不能吃世界左键点击），由 AuiHud 自算包围盒判定。
非房主点档位/跳年，回执是「只有房主能改流速」，不是静默失败。

### 时长口径（GameDuration）

服务端只有 `maxGameMinutes`（现实分钟，默认 60、范围 0~600、0 = 不限），**没有「总天数」这个字段**，
所以天数一律客户端派生：`天 = 分钟 × 30 × 速度`；反过来 `现实分钟 = 天 ÷ 速度 ÷ 30`
（1× 下 2 秒走 1 天 → 每现实分钟 30 天；7200 天 @4× 反算 = 7200 ÷ 4 ÷ 30 = 60 分钟，与默认值对得上）。
常量集中在一处，等 Item 300 的常量表到位，只换 GameDuration 的实现，UI 不动。

### 设置页两张新卡

- **本局时长**（只读）：总时长「20 年（7200 天）· 4× 约 60 分钟」+「剩 X 天（约 Y 分钟）」，改速度跟着变；
- **AI 宣战**（占位骨架）：`aiCanDeclareWarOnPlayer` 服务端没有这个字段（机制侧另开一项），
  所以只摆位置与文案、按钮置灰不进可点清单，**不接字段、不造默认值**。卡片上明写「还没接上」。

## 规则与红线

- 键位提示一律走语言文件（`worldbox.key.game_setup`），页面里不硬编码「按 J」；
  设置页里的键位提示由 `GameSetupScreen` 按当前键位拼。
- 上帝工具卡文案改为按开关含义写：**开 = 仅房主 / 关 = 所有 OP**，说明「开＝只有房主有上帝按钮；
  关＝所有 OP 都能用」（`GodAccess.allowed` 的实现就是 `enabled ? host : op>=2`，语义一致）。
- 失败话术不再让玩家翻服务端日志：统一「服务端还没准备好，稍后重试」，
  具体动作（改城策/下指令/放灾/动地形/移民/开局）各自保留自己的动词。
- 离开沙盘提示改为「已离开沙盘，回到 X（对局还在后台跑，`/worldbox enter` 可以回去）」，
  避免玩家以为回主世界 = 对局结束。

## 验证与入口

- 单元：`GameDurationTest`（默认档折算、公式、剩余到 0、不限时/暂停）；
  页面与代码契约见 `GameSetupPageTest`（新卡 id、AI 宣战不进可点清单、控制条节点齐全）。
- 云端判据：`ci/visual/scenario/worldbox/item298-ui.sh` + `item298-gate.sh`，
  只认产品日志与 DOM 文本（不读像素），运行时准备复用 `prep-item262-zh.sh`（它自己会先跑 prep-yumoai）。
- 控制条折叠与悬停判据：`ci/visual/scenario/worldbox/item412-hud.sh` + `item412-gate.sh`，
  检查默认折叠、悬停出说明、点开后直选档位、再点收起。云端可用 `/worldbox view ctlhover <x> <y>`
  投递 GUI 逻辑坐标走同一套悬停命中判定，`/worldbox view ctlhover off` 恢复真实鼠标。

## 云端判据结果（visual.yml run 49464450041）

`verdict=PASS`。命令：`gh workflow run visual.yml --ref <分支> -f scene=worldbox/item298-ui -f prep_script=ci/visual/scenario/worldbox/prep-item262-zh.sh -f gate_script=ci/visual/scenario/worldbox/item298-gate.sh -f lang=zh_cn -f timeout_minutes=60`。

读到的数：控制条 9 格都有非零框；`1× → 总 1800 天`、`8× → 总 14400 天`（总天数与速度成正比）；
`/worldbox time jump 360` 后当前天数推进了 412 天（跳年余下的排队推完 + 这几秒自然走的零头）；
时长卡「20 年（7200 天）· 4× 约 60 分钟」/「剩 6780 天（约 57 分钟）」；AI 宣战卡占位句「还没接上，先摆在这儿」。



## 几条会绊人的事实（文档里别重复，代码注释里已写）

- AUI 的 `<translation>` 节点取 DOM 文本拿到的是**键名**而不是译文：判据要读可断言的中文，得让客户端 `setText`（`detail-aiWar` 就是）。
- 语言 JSON 掉一个逗号整份失效，屏幕上所有文字原样印成键名，而按键逐行读的测试照样绿：`LangKeysTest` 现在多一条严格 JSON 解析。
- `/worldbox time jump` 是「先同步推一段、余下排队在接下来几秒推完」，读数要等它推完。
- 设置页 8 张卡在 854×480（13px 档）排 4 行，第 4 行落在折叠线以下，要滚一格（与高级设置一样）。
## 云端为什么点不到 HUD：注入的三条路

脚手架 `InputInjector.tapInternal` 按优先级三选一：

1. `InjectionHooks.handleClick(x, y, button)` 返回 true → `mode=hook`（有人注册了 Handler 并吃掉这一击）；
2. 没有界面（`screen == null`）→ 直接走 `gameMode` 的世界点击，`mode=world`
   —— **这条完全不碰 `HumanPathInjector`**，不发 `InputEvent.MouseButton.Pre`；
3. 有界面且 `mouseClicked` 返回 false → 才走 `HumanPathInjector`（`mode=screen-event`）。

沙盘里 HUD 就是「没有界面」的情形，所以云端 tap 永远走第 2 条，`SandboxInputHandler.onMouseButton` 收不到注入坐标。
要让 HUD 也吃注入点击，只能走第 1 条：HUD 自己注册 `InjectionHooks.Handler`（`AuiHud#ensureInputBridge`，
左键时把坐标交给 `controlTapped`）。**槽位是单例**：装的时候把槽里原有那份存下来链在后面，自己没吃到的点原样交给它
（上帝面板、AUI 面板照旧能点），卸载时只在槽里还是自己那份时才还回去。

顺带查出一个真错：仓库里对脚手架的反射类名一直写 `com.yumo233.mcadb.client.InjectionHooks`，运行时**不存在**——
脚手架 modid 是 `aiscaffold`、包名同 modid（`com.yumo233.aiscaffold.client`）。所以放置注入钩子、设置页/外交面板的输入桥、
外交滚动探针一直是死代码（此前 `mode=hook` 是 AUI 自己注册的那份在吃）。改成真类名后这些才真装上。

## 新云端判据（visual.yml run 49477085408）

`verdict=PASS`。控制条改成**真点**：读 RECT 中心 → `/api/input/tap` → 断言返回 `"mode":"hook"` 且产品打了点击日志；
场景不再补发 `/worldbox speed`、`/worldbox time jump`（状态变化全部来自那一次注入点击）：

- `tap #ctl-speed-8@(118,30) => mode=hook`，日志 `控制条 速度点击 目标=8 当前=1`，时长行 `总天=14400 速度=8`（1× 时 1800）；
- `tap #ctl-year@(149,30) => mode=hook`，日志 `控制条 快进一年 天=360`，当前天 1 → 420（360 天排队推完 + 8× 自然走的零头）；
- `tap #ctl-speed-4@(94,30) => mode=hook`。

命中判定本身另在单测里钉死（`ControlBarTest`）：9 格中心各命中自己、8× 右沿落在格子缝里不命中、再右 3px 才是「+1 年」、
行外返回 null；`ControlBar.command` 覆盖 0/1/2/4/8 与芯片循环、跳年发 360 天而不是老指令的 365。

**回归**：`ui-shots` 场景里 `03 点「开始对局」` 仍 `mode=hook` 且进入选点，聊天面板输入/发送也都 `mode=hook`
—— 设置页桥这次才真装上（链式转发没把 AUI 的点顶掉）。`god-panel` 场景本身要用专用服务端 + 第二台客户端，
不在 `visual.yml` 单客户端流程里，别拿它当回归。

## 格子尺寸（合并前返工：要真人瞄得住）

旧版 `min-width: 16px; height: 12px`（云端实测 21.3×12.0）：脚本算好坐标点得中，真人拿鼠标瞄 12px 高的条很难。
现在 `min-width: 30px; height: 20px; padding: 0 6px; font-size: 11px`；矮屏媒体查询的 `top` 从 22 提到 24
（状态条 22px 高，别压上去）。右侧「剩余时长」与悬停说明也垫了跟按钮同款半透明底——无底的 11px 灰字压在
亮绿地表上读不出来。`HudResources.UI_VERSION` 22 → 23：样式变了，页面得重载。

判据多一条硬断言：可点的 7 格（`ctl-speed-0/1/2/4/8`、`ctl-year`；`chip-speed` 不在场景清单里）里最小的也必须 ≥ 28×20；
`#ctl`（容器）、`#ctl-dur`（只读文字）、`#ctl-hint`（可展开的只读提示）不参与这条。`ControlBarTest` 的行几何同步换成 30 宽 / 间隔 4 / 行高 20。

新读数（visual.yml run 49482893216，`verdict=PASS`）：`ctl-speed-0 = 36.0×20.0`、`ctl-speed-1/2/4/8 = 30.2×20.0`、
`ctl-year = 44.7×20.0`；三下 tap 仍 `mode=hook`，跳年 +422 天。图：`docs/debug_shots/01-hud.png`（8× 高亮、剩 1800 天）、
`docs/debug_shots/05-full.png`（4× 高亮、剩 6765 天）。
