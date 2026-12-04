# 工单：世界盒子 M4 —— 沙盘呈现与 HUD

基线：`master` = `ebdc12c`（M3 已合入）。分支从 master 开，命名 `YuMo/sanddab-m4-hud`。
Done means（主人的原话）：高空视角能看出王国疆域染色、城市人口、军队旗帜与移动；HUD 显示天数与选中对象信息，切换选中时信息跟着变。

## 一、硬约束

1. **不引任何新依赖**。渲染只用 Minecraft 自带 `GuiGraphics` / `RenderType` / `PoseStack`，不许加 Sodium / AUI 依赖（ADR 0004：Sodium 只允许 `compileOnly` + 懒加载，本单不需要）。
2. **服务端代码不许 import 客户端包**；客户端专属类一律放 `com.yumo233.worldbox.client.ui`，需要跨端共用的纯数据类放 `com.yumo233.worldbox.net`（纯 Java，无 `net.minecraft`）。
3. 不改 `sim` 包的模拟数学；不改 M1/M2/M3 已经过的任何门禁断言。
4. 测试必须 hermetic：不读 `run/config` 里的任何值，512 与 1024 两种沙盘尺寸都要绿。
5. 客户端界面/画面问题你自己跑起来看截图，不许只靠读代码下结论。

## 二、数据链路（服务端 → 客户端）

现在客户端完全看不到模拟状态，先补这一条。

- 新增 `com.yumo233.worldbox.net.SimSnapshot`（不可变值类）+ `SimSnapshotPayload`（`CustomPacketPayload`），把整份只读状态发下去：
  - `day` / `speed` / `size` / `nextTickInMillis`
  - `polities[]`：id、name、colorArgb、capitalCityId、cityCount、totalTroops
  - `cities[]`：id、polityId、name、x、z、population、food、troops、happiness、tech、tier、walls、territoryRadius
  - `armies[]`：id、polityId、x、z、strength、targetCityId、marching、homeCityId
  - 用 varint / 短字符串编码；几百座城也就几十 KB。加防御性上限（城 ≤ 4096、军队 ≤ 4096），超了报错并拒绝解包。
- 新增 `com.yumo233.worldbox.sim.SimSyncService`（服务端）：
  - `ServerTickEvent.Post` 里判断「距上次发包 ≥ 50 ms」且「`day` 变了 / 城数变了 / 军队数变了 / 速度变了 / 有城易主」才发；
  - 玩家首次进入 `worldbox:sandbox` 维度、或 `/worldbox enter` 之后，立刻单发一份给该玩家；
  - 组装时走 `SimView#snapshot()`，别直接遍历活集合（见 `SimView` 类注释的线程规则）。
- `WorldBoxNetwork.VERSION` 从 `"1"` 改成 `"2"`，登记新包。老客户端连新服务端要报协议不匹配，属正常。
- 客户端 `com.yumo233.worldbox.client.ui.SimClientState`：保存最近一份快照 + 收到时刻（`System.nanoTime`），渲染线程只读。

## 三、要画出来的四样东西

### 1) 疆域染色 `TerritoryOverlayRenderer`
- 每座城画一片**贴地圆盘**，半径 = 该城 `territoryRadius`，颜色 = 所属王国 `colorArgb`，alpha ≈ 0.30，堆叠同色处自然加深。
- 顶点高度**取自客户端已有的高度图**（`client/FarTerrainClient` / `far/FarTerrainMap` 里那份），跟地形起伏贴合，再整体抬高 0.08 格防 z-fighting。别写死一个平面 y。
- 只允许在沙盘维度、且沙盘视野下画；关深度写入（`RenderType` 用不写深度的，或 `debugQuads` 之类）。
- 重建时机：快照里的城位置/半径/归属变了才重建顶点缓冲，每帧只提交绘制。8 座城 × 半径 130 格，顶点量要控制住（建议每格 4 格取一个采样点，别一格一个顶点）。
- 开关 `/worldbox ui territory on|off`。

### 2) 城市人口牌 `CityLabelRenderer`
- 屏幕空间文字：城名 + 人口。tier ≥ 2 的城市再加兵力。远处（> 800 格）只显示名字。
- 自己算投影：相机基向量 + 视口 + 该城世界坐标（顶部抬高 6 格）→ 屏幕坐标；背向相机、超出视口、距离 > 1500 格的直接跳过。
- 同屏最多 120 个，按距离由近到远取舍；互相压住时往下错行（简单贪心即可）。
- 半透明黑底保证可读；字色用王国色描边或直接用白字。
- 开关 `/worldbox ui labels on|off`。

### 3) 军队旗帜 `ArmyMarkerRenderer`
- 世界内 billboard：一根 6 格高的旗杆 + 一面 3×2 的旗（王国色），地面上画一个半径 4 的圆圈示意范围。
- 位置要**插值**：两次模拟 tick 之间用 `nextTickInMillis` 与速度档对应的间隔（1× = 2000 ms、2× = 1000 ms、4× = 500 ms）算比例，行军看起来是滑过去的，不是瞬移。
- 最多画 64 支，超了只画最近的 64 支。
- 开关 `/worldbox ui armies on|off`。

### 4) HUD `SandboxHud`
- 顶部居中一条：`第 N 天 · 速度 x2 · 城 5 座 · 在外军队 2 支 · 下次推进 0.8s`（暂停时不显示倒计时，显示「已暂停」）。
- 选中面板（左上）：
  - 城：名 / 归属王国 / 人口 / 粮食 / 兵力 / 幸福 / 科技 / 等级 / 城墙层数 / 疆域半径 / 坐标
  - 军队：归属王国 / 兵力 / 从哪座城出来 / 目标城 / 是否行军中 / 坐标
  - 与上次选中不同时面板内容立刻换（这就是 Done means 里「切换选中时信息跟着变」）。
- 选中方式：**鼠标左键点选**（仅当 `mc.screen == null` 且在沙盘维度时，挂 `InputEvent.MouseButton.Pre`），取屏幕空间 40 像素内最近的城或军队；没命中就取消选中。别拦 `Esc`，别影响正常破坏/放置（旁观者模式本来就点不动方块）。
- 键盘 `Tab`：在城市之间循环切换（调试/验收用）。
- 开关 `/worldbox ui hud on|off`。

## 四、指令（只加一行到 `WorldBoxCommands`）

新建 `com.yumo233.worldbox.command.SandboxUiCommands`，提供
`public static LiteralArgumentBuilder<CommandSourceStack> node()`，在 `WorldBoxCommands.onRegisterCommands` 的链上**只加一行** `.then(SandboxUiCommands.node())`（放在 `build` 那段之后）。不要改别人的子树、不要动 `pixel` / `sim` / `build` 三段。

子命令：

```
/worldbox ui hud on|off
/worldbox ui labels on|off
/worldbox ui territory on|off
/worldbox ui armies on|off
/worldbox ui select <cityId|armyId>      # 直接设定选中，给验收用
/worldbox ui status                       # 把当前快照 + 各开关 + 当前选中打成一行写进日志和聊天栏
```

`ui status` 是给无头验收用的：至少要包含 `day=N speed=S cities=C armies=A selected=city:3 hud=on labels=on territory=on armiesOn=on`。

## 五、门禁（做完把原文写进 GATES.md 末尾新的一节 `## M4`，不要改已有段落）

- **M4-1** `./gradlew build --console=plain` → 含 `BUILD SUCCESSFUL`，且 JUnit 全绿。
- **M4-2** `./gradlew runData --console=plain` → 含 `BUILD SUCCESSFUL`。
- **M4-3** 纯逻辑单测（JUnit，不进 MC）：`SimSnapshot` 编解码往返一致（含空列表、含 500 座城）、投影函数在已知相机下的屏幕坐标、剔除逻辑（背后/超距/视口外）、点选命中（最近者胜）。新增测试类，不许只写 smoke test。
- **M4-4** GameTest：`SimSyncService.buildSnapshot(server)` 非空，城数/军队数与 `SimHost.get(server).snapshot()` 一致。
- **M4-5** 客户端实跑截图：进沙盘 → `/worldbox sim speed 4` 跑 30 天 → 截图。EXPECT：至少 2 片不同颜色的疆域、至少 2 个城市名牌带人口数字、顶部 HUD 有「第 N 天」。
- **M4-6** 军队可见：`/worldbox sim attack <城A> <城B>` 之后连拍两张间隔 5 秒的截图。EXPECT：能看到旗帜，两张里旗帜屏幕位置不同（移动可见）。
- **M4-7** 点选：aiscaffold 点击某城市名牌的屏幕坐标 → `/worldbox ui status` 里 `selected=city:<那座城 id>`。
- **M4-8** 开关生效：`/worldbox ui hud off` 后截图与开时截图做像素差，差异像素数 > 0（写出 Diff 数字）。

门禁格式照抄 GATES.md 现有写法（`CHECK:` / `EXPECT:` / `CWD: .`），实测输出原文粘在条目下面，不许编。

## 六、实跑环境

- 机器全机只允许一个 MC 窗口：起客户端前 `C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "m4-hud" --kind visual --hold 40`，跑完 `release --holder m4-hud --kind visual`。
- 端口用 **25608**：`run/config/aiscaffold-common.toml` 里 `[http] port = 25608`（文件名就是这样，写 `aiscaffold.toml` 不生效）。
- aiscaffold jar：`D:/app/mc-ai-scaffold/build/libs/aiscaffold-1.0.0.jar` 拷进 `run/mods/`（只放运行目录，不写进 `build.gradle`）。
- 截图存 `docs/debug_shots/`（该目录已被 gitignore，不进提交），文件名带 `m4-` 前缀。
- 调试方法见 `docs/debug_md/sandbox_debug.md` 和 `docs/debug_md/common_debug.md`，遇到 AUI/合成输入问题先读那里。

## 七、交付

- 分支 `YuMo/sanddab-m4-hud` 自己提交（小步多次也行），**不要开 PR**（本仓库没有远程），不要合 master，我合并。
- 写 `REPORT-m4.md`：做了什么、门禁实测原文、没做到的（如实写）、下一步建议。
- 交活时把「门禁命令 + 实测输出 + commit id」一起报。
