# 上帝面板（Item 200 第三块）交付报告

PR：[#90](https://github.com/YuMo-233/worldbox/pull/90)。设计事实底座见 [`worldbox-god-panel-research.md`](worldbox-god-panel-research.md)。

## 结论

沙盘里**有上帝权限就常驻显示**一块 HUD 面板（左下角），把本仓已有 / 已合并的能力摆到鼠标底下：
捏地形、放移民建城、给城下令、三灾、旁观视角。**没权限时整份文档拆掉**，不画占位空面板。

面板只是入口：每个按钮最终都落到**同一个已有服务**上，权限判定仍在
`GodAccess.allowed`（卡开＝房主、卡关＝op≥2）那一条上看，面板绕不过去。

## 面板的显隐判定写在哪一行

`src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java`，`tick()` 第 96–100 行：

```java
SimSnapshot snapshot = SimClientState.snapshot();
// ── 主人定的口径：有上帝权限就常驻显示，没权限就不显示（不画占位空面板）──
if (snapshot == null || !snapshot.hud() || !snapshot.godAllowed()) {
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
| `client/ui/GodPanel.java` | AUI 平面文档 + 每 tick 缓存命中框 + 显隐判定 |
| `resources/worldbox/pages/hud/god.html` | 12 个按钮 + 4 个分类 tab 的静态行池 |
| `ci/visual/scenario/worldbox/god-panel.sh` | 云端场景（有权限 / 没权限 / 点一下真放灾） |
| `ci/visual/scenario/worldbox/god-panel-gate.sh` | 云端判据（G509~G512） |
| `ci/visual/crop_png.py` | 纯标准库裁切放大（给特写用，不参与断言） |
| `test/.../god/GodActionKindTest.java` | 协议值稳定 / 按钮 id 唯一 / 分类覆盖 |
| `test/.../god/GodTargetTest.java` | 进攻选目标：最近别国城 / 排除自己与同国 / 平局确定 |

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
| `resources/.../hud.css` | 末尾追加 `.wb-god*` 段 |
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

- 位置：**左下角**贴底（`left:6px; bottom:6px`），垂直只吃约 60px（240 逻辑高的 25%）；
- 分类：**一行 4 个 tab**（40×12），当前分类描边转金色 `#ffd24a`（报告 §8.2 最后一条）；
- 能力：一行最多 4 格（40×18，间隔 4px），12 个能力分 4 类翻；
- 回话：底部一行 9px，成功灰字、失败红字 —— 沙盘里原版聊天层被 `SandboxHud` 关掉了，
  这是面板**唯一**能告诉玩家「点下去发生了什么」的地方。

按钮上写文字标签而不是图标：报告 §6.1 说原版是手绘像素 sprite，我们这批能力没有对应图标资产，
现造图标不在本块范围内；9px 短标签（抬高 / 降低 / 铲平 / 撤销 / 建城 / 扩张 / 进攻 /
放火 / 瘟疫 / 地震 / 旁观 / 落地）在 40×18 里读得清、点得中。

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

（读数见下方各节；本机零 JVM，全部在 GitHub Actions 上跑。）
