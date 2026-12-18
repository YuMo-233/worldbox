# 上帝面板（Item 200 第三块）交付报告

PR：[#90](https://github.com/YuMo-233/worldbox/pull/90)。设计事实底座见 [`worldbox-god-panel-research.md`](worldbox-god-panel-research.md)。

## 结论

沙盘里有上帝权限时，俯瞰段的 HUD 面板**默认收在底部，只露一条小条**；悬停或快速向下接近小条时展开，也可以固定展开。展开后沿用**原版快捷栏那条底带**的落位（底部居中、撞上 LLM 聊天面板就顺移），
把本仓已有 / 已合并的能力摆到鼠标底下：
捏地形、放移民建城、给城下令、三灾、旁观视角。没权限时只留显示设置栏，不显示上帝能力和收纳条。

面板只是入口：每个按钮最终都落到**同一个已有服务**上，权限判定仍在
`GodAccess.allowed`（卡开＝房主、卡关＝op≥2）那一条上看，面板绕不过去。

## 面板的显隐判定写在哪一行

`src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java`，`tick()` 把文档显隐和上帝能力权限分开判：

```java
SimSnapshot snapshot = minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)
        ? null : SimClientState.snapshot();
boolean visible = snapshot != null && snapshot.hud();
godActions = visible && snapshot.godAllowed();
```

`visible` 为假时拆掉文档；`godActions` 为假时不进入上帝能力段，也不启用停靠。

```java
if (!visible) {
    NAME_BAR.clear();
    probeTicks = 0;
    detach();
    return;
}
```

- `snapshot.godAllowed()` 是服务端按收包人各算一份的 `GodPermissions.allowed(server, player)`
  （`SimSyncService.forPlayer`，PR #85 已合并的 v8 字段），客户端没有任何本地权限推断。
- 「不在沙盘」走同一个出口（`tick()` 前半段 `SandboxDimension.isSandbox` 判假也 `detach()`）。
- `detach()` 会 `ApricityUI.removeDocument` 把文档拆掉，所以**不会留一块空板子**在屏上；
  真拆过一次会打一行 `[worldbox] 上帝面板已拆下（…）`，这一行就是门禁的正向证据。

## 判据阈值有没有动

**没有。** 逐条核对：

| 常量 | 位置 | 本 PR |
|---|---|---|
| `GodAccess.allowed(godToolsEnabled, host, op)` | `god/GodAccess.java` | 未改 |
| `GodTools.REQUIRED_PERMISSION = 2` | `god/GodTools.java` | 未改 |
| `DisasterService.MAX_FIRE_CELLS / FIRE_SPREAD_TICKS / FIRE_BURN_TICKS` | `god/DisasterService.java` | 未改 |
| `DisasterService.MAX_INFECTED / PLAGUE_DEATH_CHANCE / INCUBATING_DAYS / SICK_DAYS` | 同上 | 未改 |
| `DisasterService.STRENGTH_MIN/MAX = 1/5`、`RADIUS_MAX = 256` | 同上 | 未改 |
| `SandboxGodCommands.RADIUS_MAX/AMOUNT_MAX = 256/32` | `god/SandboxGodCommands.java` | 未改 |
| `SculptPlan.MAX_BLOCKS_PER_CALL`（地震每 tick 用） | `god/SculptPlan.java` | 未改 |

面板只**新增**了两个自己的默认值（不是门禁阈值，也不改任何已有行为）：
`GodActionService.SCULPT_RADIUS = 12`、`SCULPT_AMOUNT = 4` —— 就是「面板那一下点多大」，
指令口仍然由调用方自己传参，一行没动。

## 文件清单

### 新增

| 文件 | 作用 |
|---|---|
| `god/GodActionKind.java` | 12 个能力 / 4 分类的唯一清单（协议值 + 页面按钮 id + 要不要先选城） |
| `god/GodActionService.java` | 面板动作 → 已有服务的翻译层（权限先挡一道，各服务内部还会再判） |
| `god/GodTarget.java` | 「进攻」选目标的纯函数（最近的别国城），单测得起来 |
| `net/GodActionPayload.java` | 面板按钮（C→S）：只带一个协议值，不带坐标 |
| `net/GodActionResultPayload.java` | 执行回话（S→C）：沙盘里聊天层是关的，这是面板唯一回执通道 |
| `net/GodActionNetwork.java` | 单开一个 registrar（版本 1），不碰 far/ 那条老链路 |
| `client/ui/GodPanel.java` | AUI 平面文档 + 每 tick 缓存命中框 + 显隐判定 + 运行时落位 |
| `client/ui/GodPanelLayout.java` | 落位口径（纯算术）：居中于原版快捷栏、撞上 LLM 聊天面板就顺移 |
| `resources/worldbox/pages/hud/god.html` | 12 个按钮 + 4 个分类 tab 的静态行池 |
| `ci/visual/scenario/worldbox/god-panel.sh` | 云端场景（有权限 / 没权限 / 点一下真放灾）+ 语言参数 + RECT 探针取证 |
| `ci/visual/scenario/worldbox/god-panel-gate.sh` | 云端判据（G509~G515） |
| `ci/visual/crop_png.py` | 纯标准库裁切放大（给特写用，不参与断言） |
| `test/.../god/GodActionKindTest.java` | 协议值稳定 / 按钮 id 唯一 / 分类覆盖 |
| `test/.../god/GodTargetTest.java` | 进攻选目标：最近别国城 / 排除自己与同国 / 平局确定 |
| `test/.../client/ui/GodPanelLayoutTest.java` | 落位算术：快捷栏带 / 与聊天面板不相交 / 越界兜底 |
| `god/GodRecents.java` | 3D 快捷栏的「最近用过 9 格」LRU + 按世界种子确定性初填（纯 Java） |
| `test/.../god/GodRecentsTest.java` | 去重 / 挤旧 / 定长 9 / 同种子同一排 / 换种子会变 / 读档优先 / 清洗 |

### 改动

| 文件 | 改了什么 |
|---|---|
| `WorldBoxMod.java` | 加一行 `GodActionNetwork::onRegisterPayloads` |
| `client/ui/HudResources.java` | `UI_VERSION` 15→16，`UI_FILES` 加 `god.html` |
| `client/ui/SandboxHud.java` | 每 tick 多调一次 `GodPanel.tick()` |
| `client/ui/AuiHud.java` | ① `remove()` 里一起拆上帝面板；② `HUD_PATHS` 加 god.html（zoom 补偿）；③ 探针 `rootIds`/`rowClasses` 加面板；④ 新客户端指令 `/worldbox godpanel` |
| `client/ui/SandboxInputHandler.java` | 左键按下时先问面板（命中就 `setCanceled`，不再平移 / 点选） |
| `client/setup/PlacementInjectHook.java` | 脚手架 tap 槽是单例：放置确认没吃掉时再交给面板 |
| `command/WorldBoxCommands.java` | `god(...)` 由 private 提成 public，让面板复用同一段旁观切换（行为一字未改） |
| `gametest/GodDisasterGameTest.java` | 追加一条 `g509`：面板动作的服务端路径 + 非房主被拒 |
| `resources/.../hud.css` | 末尾追加 `.wb-god*` 段（落点由 Java 每 tick 写内联 left/bottom，CSS 只留首帧兜底） |
| `.github/workflows/visual.yml` | `lang` 输入默认 `en_us` → **`zh_cn`**（仍可 `-f lang=en_us`） |
| `game/GameSavedData.java` | 新增 `godRecents` 段（段内 `godRecentsVersion=1`）：读档 / 初填 / 记一次使用；`clear()` 不清它 |
| `god/GodActionService.java` | 动作执行成功后记一次快捷栏顺序（面板按钮与快捷栏格子共用这一个入口） |
| `net/SimSnapshot.java` | v8→v9：末尾带 `godRecents`（≤ 9 条），v8 老包按空表补，signature 也掺它 |
| `sim/SimSyncService.java` | 两处组包都 `.withGodRecents(ensureGodRecents(世界种子))` |
| `client/ui/GodPanel.java` | 按视角段切画法（近景只画 9 格 / 俯瞰画完整面板）、`refreshHotbar`、`selectSlot`、`tap` 认 `god-slot-N` |
| `client/ui/SandboxInputHandler.java` | 数字键 1~9 → `GodPanel.selectSlot`（沙盘 + 没开界面时吃掉这一下） |
| `resources/.../god.html` | 新增 `#god-bar` 与 9 个 `#god-slot-N` 空壳 |
| `assets/worldbox/lang/{zh_cn,en_us}.json` | 各加 18 个键（1 标题 + 4 分类 + 12 能力 + 1 回话模板） |

### 明说没做的事

- **没有**新增任何世界操作：12 个按钮全部翻译成已有服务的调用（`SculptService` /
  `SettleService` / `OrderService` / `DisasterService` / `WorldBoxCommands.god`）。
- **没有**改 `far/`、`sim/`、`pixel/`、`build/` 那四段。
- **没有**给面板加「资源消耗 / 冷却」：报告的结论是原版也没有（§0.3），我们照抄这条。

## 布局取舍（对照调研报告 §8.2）

报告建议的是「底部横贯整宽、13 列 × 2 行、左侧 7 格分类竖条」，那是按原版 **117 个 power
分页**量的。我们只有 **12 个能力 / 4 个分类、一页装得下**，照搬会白占 23% 屏高、挡住世界。
所以按同一套密度口径缩下来（报告 §8.2 的备选「方案 C」思路）：

- 位置：**原版快捷栏那条底带**（底部居中、贴底 2px），落点由 `GodPanelLayout.place()` 每 tick 按
  「视口 + yumoai 聊天面板真矩形」算，见下节；俯瞰段详情面板宽 196px，根矩形高 34px
  （能力格与工具钮同一行 28px + 上下内边距 4px + 边框 2px，占 240 逻辑高的约 14%）；
- 分类：**一行 4 个 tab + 固定钮 `#god-pin`**（高 24px，控件间距 2px），`#god-cats` 绝对定位在面板上方，留 2px 缝，不计入根矩形高度；
- 能力：一行最多 4 格（40×18，间隔 4px），12 个能力分 4 类翻；
- 回话：详情面板的回话行在分类条上方（`.wb-god-detail .wb-god-msg` 的 `margin-bottom: 29px`），
  成功灰字、失败红字 —— 沙盘里原版聊天层被 `SandboxHud` 关掉了，
  这是面板**唯一**能告诉玩家「点下去发生了什么」的地方。

按钮上写文字标签而不是图标：报告 §6.1 说原版是手绘像素 sprite，我们这批能力没有对应图标资产，
现造图标不在本块范围内；9px 短标签（抬高 / 降低 / 铲平 / 撤销 / 建城 / 扩张 / 进攻 /
放火 / 瘟疫 / 地震 / 旁观 / 落地）在 40×18 里读得清、点得中。

### 底部收纳条与固定

- `GodPanel.frame()` 只在有上帝能力且使用完整面板时启用停靠，背包旁的详情面板不参与。收起时面板本体移出视口，只露 **128×24** 的 `#god-strip`。
- 指针进入底部 **72px** 感应区即展开；在 **144px** 的预测走廊内快速向下接近小条，也可提前展开。移开后收回，除非面板已固定或固定钮仍有键盘焦点。
- 点「钉住」固定，点「已钉」解除。未打开其他界面时，`P` 展开并聚焦固定钮，再按一次移除焦点；焦点在钮上时用 `Enter` / 小键盘 `Enter` / 空格切换固定。
- 展开 90ms、收回 80ms，ease-out 不回弹。启动时设 `WORLDBOX_REDUCE_MOTION=1` 或 JVM 参数 `-Dworldbox.reduceMotion=true` 可关闭停靠动效，直接切换状态。
- 调试走 `/worldbox view`：`godpin on|off` 固定或解除，`godmotion on|off` 开关动效，`goddock` 读停靠状态，`godfocus` / `godfocusact` 对应焦点切换 / 激活。

## 落位：快捷栏底带 × 不压 LLM 聊天面板（两条硬约束怎么同时成立）

主人两条要求在这里打架：位置要「原本相当于我的世界快捷栏的位置」，又**不许挡住 LLM 面板**。
云端档（427×240 逻辑屏）真读数：yumoai 1.1.10 的覆盖层预算把小视口聊天 HUD 压成
`persistent-micro` **176×22** 钉在 `left:10px; bottom:26px` → 矩形 **(10,192,176,22)**；
而快捷栏带是 **(123,218,182,22)**。以下是初版 184×57 面板的落位实测：**水平居中于快捷栏的落点
(121.5,181,184,57) 会压住聊天面板**（实测交集 `(121.5,192.0,64.5,22.0)`），旧的左下角落点
`(6,177,184,57)` 更是整块盖住（实测交集 `(10.0,192.0,176.0,22.0)`）。

所以落点不能写死在 CSS 里（任何一组坐标只对某一档视口成立），改由 `GodPanelLayout.place()` 算：

1. 首选：**水平居中于原版快捷栏 + 贴底 2px**；
2. 与聊天面板（外扩 4px 缝）相撞 → **顺移到它右侧**（右缘 + 4）；
3. 右边塞不下 → 试左侧；左右都塞不下 → 从聊天面板上方过；
4. 全程夹在视口内。

云端实测落点 **`根rect=(190.0,181.0,184.0,57.0)`**：底边 238（贴底、进快捷栏带），
左缘 190 = 聊天面板右缘 186 + 4 缝，**与 (10,192,176,22) 严格几何相交 = 0**。
`GodPanel.applyPlacement()` 每 tick 写 `#god` 的内联 `left` / `bottom`，落点没变就不写（避免每 tick 重排）。

为什么读 yumoai 的文档不算越界：只做 `getElementById("ya-hud-panel").getBoundingClientRect()`
只读查询，一行样式都不改（`EngineHintGuard` 的红线同款）。单测 `GodPanelLayoutTest` 7 条把
427×240 / 512×288 / 960×540 等档位的「不越界 + 不相交」扫了一遍。

## 语言：云端拍图必须出中文（一个真缺陷）

**缺陷**：`visual.yml` 有 `lang` 输入并把语言当**第一个场景参数**传（`:62`，注释写着「场景自己重启客户端切语言」），
但 `god-panel.sh` 当时**完全没解析脚本级参数**（`$1` 全是函数内参数），所以 **lang 被静默丢掉、
客户端一直跑 `en_us`** —— 主人看我们的面板截图，标签全是 Terrain/Civ/Disaster/Raise。

**现在的做法**（照 `eventlog-i18n.sh` 的口径，但省掉一次重启）：

1. `god-panel.sh` 接住 `$1` 当语言，只认 `en_us | zh_cn`，非法值 `exit 2`（`parse_lang()`）；
2. 起客户端 B **之前**把 `run-client2/options.txt` 的 `lang:` 行改掉（有就 `sed` 替换、没有就追加，
   `set_options_lang()`）——客户端由本场景自己 `gradlew runClient2` 起，所以「改完再起」就等于
   「改完重启」，不像 `eventlog-i18n` 那样客户端已经被 workflow 起好、必须杀一次；
3. `visual.yml` 的 `lang` 默认值 `en_us` → **`zh_cn`**，仍可 `-f lang=en_us`；
4. 场景里 `lang_selftest()` 跑三遍读数，判据据此断「两种取值都认、非法值报错」。

**文案怎么读出来**：面板标签是页面里的静态 `<translation>` 元素，AUI 1.3.2 的 `getTextContent()`
只回**键**（翻译在排版时才替换，没有可读的 DOM 文本端点 —— `PlacementConfirmHud` 里同一条坑）。
所以 `GodPanel.rectDebug()` 把 DOM 里的键交给 `HudText.tr()`（= `Component.translatable().getString()`，
与 AUI 排版用同一份语言表）解析一次，读数形如
`语言=zh_cn 文案=[worldbox.god.group.terrain=地形/…view=视角 | sculpt_raise=抬高/…sculpt_undo=撤销]`。
G514c 就断这一行里**同时有「=地形」「=抬高」且没有「=Terrain」**。

## 3D 快捷栏（近景段）

主人第三条口径：**3D（近景）下只画一条 9 格快捷栏**（原版快捷栏那条底带），内容是「最近用过的 9 种」，
新用挤旧；**数字键 1~9 只选中，左键点同一格才执行**；一次没用过时按**世界种子确定性初填**；
顺序**进存档**。沙盒俯瞰段从底部收纳条展开完整面板（分类 + 全部按钮）。按视角段切画法修掉了旧口径里那个真陷阱：
以前**没有任何按视角段的绘制门控**，3D 下面板看得见却点不到（输入层只认俯瞰段）。

### 画在哪 / 按在哪（三处接线）

| 事 | 写在哪一行 |
|---|---|
| 按视角段切画法 | `GodPanel.update()`：`boolean near = ViewState.get().phase() == ViewState.Phase.NEAR;` → `refreshMode(near)`（近景段挂 `wb-hidden` 到 `#god-cats`/`#god-grid`/`#god-msg`，摘掉 `#god-bar` 的） |
| 9 格内容 | `GodPanel.refreshHotbar(snapshot)`：把快照里的 `godRecents()` 依次写进 `#god-slot-0..8`，文案 `HudText.tr("worldbox.god.action." + kindKey(id))`（中文靠语言文件） |
| 数字键 1~9 | `SandboxInputHandler.onKey` → `godHotbarKey(key)` → `GodPanel.selectSlot(index)`（**只改选中**，不执行） |
| 左键触发 | `SandboxInputHandler.onMouseButton` 里本来就是「先问面板」，`GodPanel.tap()`：点在 `god-slot-N` 上——`N == 选中格` 才执行，否则只改选中；执行走 `activate(id)` → `GodActionPayload(kind.id())`，跟面板按钮同一个包、同一个服务端入口 |
| 落点 | 复用上一条的 `GodPanelLayout.place()`（运行时算，近景段就是 9 格那条 200×28，仍在快捷栏底带、仍不压 LLM 面板） |

`GodPanel.rectDebug()` 的「选中格」按视角段读：`NEAR` 是从 1 起算的快捷栏槽位号，
`OVERVIEW` 是能力在 `god.html` 的 12 格静态行池里的 1 基下标（按 `GodActionKind.values()` 顺序，
`disaster.fire` 是第 8 格），不是当前分类内的位置。选中能力变化时，`selectKind()` 会清掉
`boxesDump` 的指纹；即使点的是同分类的格，面板读数也会重打。

### LRU 怎么记、存到哪（版本从几升到几）

- 纯逻辑在 `god/GodRecents.java`：**第 0 位最新**、同 id 只留一份、第 10 个挤掉末尾、长度恒 ≤ 9；
  `touch()` 顺手清洗「这版已经删掉的能力 / 空串」（否则老档里过期的 id 会一直占格）。
- 记录点在 `GodActionService.apply(...)` 尾部：`if (result.ok()) remember(player, kind);`
  —— **只记真执行成功的**（点了个没选城的「扩张」不算用过）。面板按钮与快捷栏格子都走这一个入口，顺序天然一致。
- 存档在 `game/GameSavedData.java`：新增 `godRecents` 段 + 段内自带 `godRecentsVersion = 1`，
  `clear()` **不清它**（这是「这个世界里我用过什么」，不是这一局的一次性状态）。
  **`GameState.DATA_VERSION` 没动（仍是 1）**：LRU 不是对局状态，跟着对局版本号升会把阶段/规则一起废掉。
  老档读出来是空表 → `ensureGodRecents(世界种子)` 确定性初填后落盘。
- 下发走快照：`SimSnapshot` **v8 → v9**（末尾追加 `godRecents` ≤ 9 条，v8 老包按空表补）；
  `SimSyncService` 两处组包都 `.withGodRecents(GameSavedData.get(server).ensureGodRecents(世界种子))`。

### 确定性来源（为什么不是随机乱填）

`GodRecents.initialFill(worldSeed)`：**splitmix64 风格的纯哈希**（`mix(seed ^ 盐, 序号)`）+ **不放回抽样**，
输入只有 `server.overworld().getSeed()`（同一存档恒定）。**全程没有 `Math.random()` / `new Random()`**，
也不落盘任何随机数 —— 同种子重放必然得到同一排（`GodRecentsTest` 有一条专门验「同种子两次完全一样」，
另一条验「换种子会换一排」，证明种子真参与了）。

### 五、3D 快捷栏的实测读数（visual run 48696223785，**success**，7 m 26 s）

判据 **29 条全 PASS / 0 FAIL / 0 SKIP**（G509~G515 + G516~G520），原文见 artifact 的
`god-panel-gate-assertions.txt`。

近景段（D 段）读数：

```
视角段=NEAR
快捷栏格=n=9 slots=9 ids=disaster.fire,order.expand,sculpt.flatten,view.god_off,sculpt.undo,sculpt.raise,view.god_on,settle,disaster.quake
命中框（日志最后一组）：分类 tab 0 条、能力按钮 0 条、快捷栏格 9 个
快捷栏命中框原文：god-hitbox god-slot-8 x=364.0 y=214.0 w=20.0 h=20.0 cx=374.0 cy=224.0
数字键：先敲 2 → 选中格=2；再敲 1 → 选中格=1，日志「上帝面板快捷栏选中第 1 格：disaster.fire」
左键点第 1 格 → god panel disaster.fire → ok=true 火放起来了：圆心(24,24) 半径6 → 点着 113 格（上限 2048，现有 113 格在烧）
放火后 LRU 顺序：disaster.fire,sculpt.undo,view.god_off,settle,order.expand,order.attack,sculpt.raise,sculpt.lower,disaster.quake
```

**确定性初填的服务端原文**（同一个 run 的 readings，世界种子是真值不是 0）：

```
3D 快捷栏初填（世界种子 -567997140979985057）：n=9 slots=9 ids=order.expand,sculpt.flatten,view.god_off,sculpt.undo,sculpt.raise,view.god_on,settle,disaster.quake,disaster.plague
god panel 快捷栏顺序更新：n=9 slots=9 ids=disaster.fire,order.expand,sculpt.flatten,view.god_off,sculpt.undo,sculpt.raise,view.god_on,settle,disaster.quake
```

第二行就是「新用挤旧」的实证：放火从第 5 格挪到第 1 格，末尾的 `disaster.plague` 被挤出去。
（第一行与 `GodRecents.initialFill(同种子)` 的计算结果一致 —— 单测
`初填：同一个种子两次完全一样` 与 `初填：换种子会换一排` 把这条钉死。）

| 图 | 路径 | 这一张证明什么 |
|---|---|---|
| ④ 3D 快捷栏 | `docs/debug_shots/god-panel/god-panel-hotbar.png` | 近景段画的是**一条 9 格快捷栏**（不是完整面板）：格子里是中文能力名、第 1 格金色描边=选中（534810 B、`unique=12096 nonblack=1.0000`） |
| ① 有权限 | `docs/debug_shots/god-panel/god-panel-allowed.png` | 有权限时面板在场（同帧读数 `来源=AUI 根rect=(190.0,181.0,184.0,57.0) 快捷栏=(123,218,182,22) LLM面板=(10,192,176,22) 相交=0 语言=zh_cn`；407269 B、`unique=1747`） |
| ② 没权限 | `docs/debug_shots/god-panel/god-panel-denied.png` | `/deop` 之后同一机位整块消失（`来源=无 根rect=(无)`、`已拆下` 1 条、新命中框 0 条；425786 B、`unique=9767`） |
| ③ 真放灾 | `docs/debug_shots/god-panel/god-panel-fire.png` | 点面板「灾害→放火」世界里真有火（回执 `ok=true … 点着 112 格`；78541 B、`unique=3518`） |

**存档往返的实证**（两档 GameTest 内，见下节 g509 的第 ⑥ 段）。

### 六、这一轮的编译 + 单测 + 两档 GameTest（run 48696192638，**success**，14 m 3 s）

`build` **pass**（1 m 13 s）、`game-test` **pass**（12 m 44 s）；`GodRecentsTest` 9 条全 PASS
（日志里逐条 `上帝快捷栏：最近用过 9 格 + 确定性初填 > … PASSED`）。

两档读数都是 `All 117 required tests passed :)`：
`GameTest sandbox.size=512`（`117 GAME TESTS COMPLETE IN 3.146 min`）、
`GameTest sandbox.size=1024`（`7.908 min`）。

g509 新增第 ⑥ 段的原文（两档一样）：

```
[g211] 快捷栏初填: n=9 slots=9 ids=sculpt.flatten,disaster.fire,sculpt.undo,view.god_off,order.expand,sculpt.lower,settle,disaster.plague,disaster.quake
[g211] 快捷栏顺序: n=9 slots=9 ids=disaster.fire,sculpt.flatten,sculpt.undo,view.god_off,order.expand,sculpt.lower,settle,disaster.plague,disaster.quake
[g211] 快捷栏存档往返: n=9 slots=9 ids=disaster.fire,sculpt.flatten,sculpt.undo,view.god_off,order.expand,sculpt.lower,settle,disaster.plague,disaster.quake
```

三行说明：初填只用种子决定；房主点「放火」后它排第一；**存档编解码往返顺序一字不差**（这就是「进存档」）。

## 交互与坐标（踩过的坑）

1. **AUI 平面文档收不到游戏内鼠标事件**（1.3.2：元素输入只挂界面事件层）。所以面板按钮
   不靠 `onclick`，而是每 tick 缓存 `getBoundingClientRect()`，由 `SandboxInputHandler` 在
   `InputEvent.MouseButton.Pre` 里自己命中 —— 和 `PlacementConfirmHud` 同一套做法。
2. **脚手架 `/api/input/tap` 的注入槽是单例**：`PlacementInjectHook` 在客户端初始化就占了它。
   所以云端 tap 要走面板，只能在那个钩子里串一层（放置确认先吃、没吃到再给面板），
   不能各挂各的。
3. **坐标口径**：`/api/input/tap` 吃 GUI 缩放坐标（手写 `-f` 传物理像素会打偏），
   面板缓存的矩形也是 GUI 坐标（1 CSS px = 1 GUI px，见 `AuiHudScale`），所以中心直接喂。

## 验证

本机零 JVM：编译 / 单测 / GameTest / 拍图全部在 GitHub Actions 上跑。

### 一、编译 + 单测（PR #90 的 build job，head `7d21fdf`）

run **48674361959**，job `build` **pass**（1 m 3 s）：`> Task :testClasses`、`> Task :test` 均通过，
`BUILD SUCCESSFUL in 1m 3s`。（Gradle 默认不打印用例条数，这一跑没有 `N tests completed` 那一行，
所以不编条数；G513 记的 712 条是上一跑的读数，本单只加了 `GodPanelLayoutTest` 7 条。）

新增单测 `GodPanelLayoutTest`（7 条）：427×240 下 184×57 与聊天面板 `(10,192,176,22)` 算出
`(190,181,184,57)` 且交集为空；无聊天面板时居中于快捷栏；宽视口照旧居中；左右都塞不下时改从上方过；
常见视口扫一遍不越界；严格相交口径（贴边不算、重叠 0.1px 算）。

### 二、GameTest 两档（同一个 run 的 game-test job）

job `game-test` **pass**（8 m 23 s），两档都是 `All 114 required tests passed :)`：
`PASS 行数：71`、`GameTest sandbox.size=512`（`BUILD SUCCESSFUL in 2m 34s`）与
`GameTest sandbox.size=1024`（`BUILD SUCCESSFUL in 5m 55s`）。

用例 **`g509` / `GodDisasterGameTest.godPanelActionsReachTheWorld`**：走
`GodActionService.apply(...)` —— **和面板按钮完全同一个服务端入口**。实测读数：

| 读数 | 512 沙盘 | 1024 沙盘 |
|---|---|---|
| 面板常量 | `sculptRadius=12 sculptAmount=4 reach=256 actions=12` | 同 |
| 房主点「放火」 | `火放起来了：圆心(194,98) 半径6 → 点着 109 格` | `圆心(698,42) … → 点着 112 格` |
| 非房主点同一个按钮 | `只有裁判能动这个世界`（火格 0） | 同 |
| 认不出的协议值 | `不认识的上帝动作：sculpt.explode` | 同 |
| 没选城就点「扩张」 | `先左键点选一座城，再点「扩张」` | 同 |

### 三、云端画面（visual.yml，run 48674379852，**success**，5 m 51 s）

场景 `worldbox/god-panel`，判据 `worldbox/god-panel-gate.sh`，
prep `worldbox/prep-two-player.sh`，scaffold 钉 `visual-v4`，`-f lang=zh_cn`。复现完整面板的读数时，场景切到俯瞰后用 `/worldbox view godpin on` 保持面板展开。
**判据 24 条全 PASS / 0 FAIL / 0 SKIP**（原文见 artifact 的 `god-panel-gate-assertions.txt`）。

为什么要专用服务端：单机单人机的房主**永远**有 op（`IntegratedServer` 的 owner 判定），
而且集成服上 `/op` / `/deop` 根本没注册（云端实测回 `Unknown or incomplete command: op Dev`）——
**「没权限」这个状态在单人客户端上造不出来**。所以借 Item 122 的双人基建：
`runServerMp`（控制台 25601）+ `runClient2`（Alex，25600，quickPlay 直连），
用服务端控制台的 `/op Alex` / `/deop Alex` 做权威开关，机位一动不动 —— 这才是真的同机位对照。

| 图 | 路径 | 这一张证明什么 |
|---|---|---|
| ① 有权限 | `docs/debug_shots/god-panel/god-panel-allowed.png` | 沙盘里有上帝权限时面板**常驻在快捷栏那条底带**：4 个分类 tab + 当前分类 4 个能力按钮 + 回话行都在，标签是中文（同帧读数 `根rect=(190.0,181.0,184.0,57.0) 快捷栏=(123,218,182,22) LLM面板=(10,192,176,22) 相交=0 语言=zh_cn`；图 122204 B、`unique=1349 nonblack=1.0000`） |
| ① 特写 | `docs/debug_shots/god-panel/closeup-god-panel-allowed.png` | 上面那张按面板根矩形裁下来再放大 3 倍（21236 B），看清中文分类与按钮文字，不用眯眼 |
| ② 没权限 | `docs/debug_shots/god-panel/god-panel-denied.png` | `/deop Alex` 之后**同一机位**（相机一行没动）面板整块消失：同帧读数 `上帝面板 来源=无 根rect=(无)`，日志 `上帝面板已拆下` 1 条，拆掉之后新命中框 0 条 —— 不是画了一块空板子（图 488066 B、`unique=12635`） |
| ③ 真的放出灾 | `docs/debug_shots/god-panel/god-panel-fire.png` | 点快捷栏位置上那块面板的「灾害 → 放火」之后世界里真的有火：产品回执 `god panel disaster.fire → ok=true 火放起来了：圆心(40,24) 半径6 → 点着 110 格`，`DisasterService` 自己那条也在（图 591486 B、`unique=15991`） |

对应判据编号（GATES.md）：G509 常驻显示、G510 没权限不显示、G511 点一下真放灾、G512 三图 + 特写、
**G514 文案是真中文、G515 落在快捷栏带且不压 LLM 面板**。图只存盘不回看；观感归人眼，判据只读读数与日志。

### 四、这一轮两条新判据的原文读数（run 48674379852）

```
PASS G514a 客户端 B 的 options.txt 语言行 = 请求的语言（  run-client2/options.txt lang 行：lang:zh_cn）
PASS G514b 客户端真的用 zh_cn 起的（RECT-BEGIN 里 lang=zh_cn）
PASS G514c 面板文案解析成中文（worldbox.god.group.terrain=地形/worldbox.god.group.civ=文明/
        worldbox.god.group.disaster=灾害/worldbox.god.group.view=视角 | worldbox.god.action.sculpt_raise=抬高/
        worldbox.god.action.sculpt_lower=降低/worldbox.god.action.sculpt_flatten=铲平/worldbox.god.action.sculpt_undo=撤销）
PASS G514d 语言参数只认 en_us / zh_cn，非法值报错退出（en_us 与 zh_cn 仍都可用）
PASS G515a 面板贴底（底边 238.0 ≤ 视口高 240，留白 ≤ 4px）
PASS G515b 面板进了原版快捷栏那条底带（底边 238.0 ≥ 快捷栏顶边 218）
PASS G515c 面板横向在视口内（左 190.0 ≥ 0、右 374.0 ≤ 427）
PASS G515d 与 LLM 面板严格几何不相交（  A 段相交判定：面板根rect=(190.0,181.0,184.0,57.0) ∩
        LLM面板=(10.0,192.0,176.0,22.0) → 相交=0 交集=空）
PASS G515e 聊天面板矩形有原文读数（  A 段 LLM 面板矩形（探针 el=#ya-hud-panel）：(10.0,192.0,176.0,22.0)）
```

参数自检三行（同一次 run 的 readings）：`语言参数自检：en_us → 接受（认成 en_us）` /
`zh_cn → 接受（认成 zh_cn）` / `xx_yy → 拒绝（退出码 2）`。

**落点反证**（本地纯 bash 跑同一段 `rect_intersect`，不起 JVM）：旧落点 `(6,177,184,57)` 与聊天面板
→ `相交=1 交集=(10.0,192.0,176.0,22.0)`；居中落点 `(121.5,181,184,57)` → `相交=1 交集=(121.5,192.0,64.5,22.0)`；
新落点 `(190,181,184,57)` → `相交=0 交集=空`。这就是「居中会压住聊天面板、所以必须顺移」的量化证据。

### 四、这一轮踩到并修掉的真问题（不是凑绿）

| 现象 | 根因 | 修法 |
|---|---|---|
| 面板被撑到 **536px**（云端实测 `根rect=(6,177,536,57)`） | 隐藏按钮仍占布局：`.wb-hidden{display:none}` 与 `.wb-god-cell{display:flex}` 特指度相同、后者后写 | 补 `.wb-god-cell.wb-hidden` / `.wb-god-cat.wb-hidden` 更高特指度规则（同 `.wb-log-row.wb-hidden` 先例），收回 184px；G509e 把这条钉住 |
| `/op @a`、`/op Dev` 都是 `Unknown or incomplete command` | 集成服不注册 `OpCommand/DeOpCommand`；且 `/op` 只收玩家名，不吃选择器 | 改用专用服务端 + `/op <玩家名>`（名字从日志 `高度图发给 <名>` 取） |
| 垂直俯视那片草地 `unique=494`，被有效帧判据拦下 | 机位正对一片平色草地，颜色种类不够 | A/B 机位改成 130 高、俯角 55°、偏航 20°（`unique=1794`），放火前再垂直对准那座城 |
| 云端 tap 点面板没反应 | 脚手架 `/api/input/tap` 的注入槽是**单例**，被 `PlacementInjectHook` 占着 | 在 `PlacementInjectHook.click` 里串一层：放置确认没吃掉时再交给 `GodPanel.tap` |
| 单测 5 条全红 | `setSettleMinDistance(8)` 被 `SandboxSim` 的硬校验（16~512）拒了 | 改 16，坐标按 ≥40 格重摆 |
| 面板截图标签全是 Terrain/Civ/Disaster/Raise | `visual.yml` 把 `lang` 当第一个场景参数传，但 `god-panel.sh` 一行脚本级参数都没解析 → **参数被静默丢掉**，客户端一直 `en_us` | 场景接住 `$1` 当语言（只认 `en_us/zh_cn`，非法 `exit 2`），起客户端前写 `run-client2/options.txt` 的 `lang:` 行；`visual.yml` 默认值改 `zh_cn` |
| 面板读数里的 `文案` 打出 `worldbox.god.group.terrain` 这种键 | AUI 1.3.2 的 `getTextContent()` 对 `<translation>` 只回键（翻译在排版时才替换，没有可读的 DOM 文本端点） | 读数改打「键=当前语言解析结果」（`HudText.tr`），判据据此断中文 |
| G514c 连续两跑都红、文案取到空串 | 判据脚本自己的 bug：`sed` 的分组写成 `(.*)` 没转义，BRE 里那是字面括号，`\1` 报 `invalid reference` | 改成 `\(.*\)`；用上一跑的真 readings 本地复跑抽取校验 |
| 旧落点挡住 LLM 面板 | 面板贴左下角，yumoai 聊天 HUD 面板在小视口被压成 176×22 钉在 `left:10;bottom:26` | 落点改运行时算：居中于快捷栏，撞上就顺移到它右侧（交集实测从 `(10,192,176,22)` 收到 0） |

## 未做 / 留给下一块

- 面板只有 12 个能力，报告里的 374 个 power 绝大部分不在本仓能力范围内（召唤生物、天气、
  打印机、图层等），本块不新增世界操作，只做入口。
- 面板参数是固定档（捏地形 半径 12 / 量 4，三灾走各自默认半径），没有做「画笔档位 / 半径滑条」。
  要精细控制仍走 `/worldbox` 指令（参数一个没少）。
