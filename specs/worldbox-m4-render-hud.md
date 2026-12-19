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
  - 玩家登出、切换维度进出 `worldbox:sandbox`，或 `/worldbox enter` / `/worldbox leave` 传送完成后，作废该玩家按 UUID 记录的发包签名，不改个人设置与模拟状态；首次进入、再次进入或同 UUID 重连后回到沙盘时，首轮同步要单发一份快照给该玩家，即使状态没变；
  - 组装时走 `SimView#snapshot()`，别直接遍历活集合（见 `SimView` 类注释的线程规则）。
- `WorldBoxNetwork.VERSION` 从 `"1"` 改成 `"2"`，登记新包。老客户端连新服务端要报协议不匹配，属正常。
- 客户端 `com.yumo233.worldbox.client.ui.SimClientState`：保存最近一份快照 + 收到时刻（`System.nanoTime`），渲染线程只读。

## 三、要画出来的四样东西

### 1) 疆域染色 `TerritoryOverlayRenderer`（**按格宣称，不是圆盘**）

原版观感的核心是：疆域是**一格一格宣称出来的方块**，边界是锯齿状的、沿海岸线和山脊走；不是每座城一个几何圆。圆盘方案已否决（2026-12-04 主人看图指出「应该是那种按块划分的领域，而不是这种一个粗暴的圆圈」）。

- **宣称图算法**（客户端自己算，快照里只给城的位置与半径）：
  - 采样格 `TERRITORY_CELL = 4` 格；1024 沙盘即 256×256 个采样格。
  - 每个采样格：在**所有城**里找平面距离（只算 x/z）最近的一座；若该距离 ≤ 那座的 `territoryRadius`，这格归它所属王国；否则是**无主荒野，不染色**。
  - ⇒ 两城之间沿垂直平分线分割，三城交界处自然形成三角分界，形状随城的位置生长，永远不是圆。
  - 该格地表高度 ≤ 水面线（M1 水线 y≈66，用客户端高度图判定）→ **不宣称、不染色**，让水岸线成为天然边界。
  - **陡坡阻断**：某格与它最近的城之间若存在高度差 > 3 格的地形（采样时按 4 格步长走过一遍，任一步高差 > 3 即算阻隔）→ 该格不宣称。让山脊成为自然边界，疆域不会翻山。
  - **外缘不许是圆弧**：对每座城的半径阈值加一层确定性噪声（value-noise，种子 = `polityId`，频率约每 16 格一个起伏，幅度 ±18%）。判定改成 `距离 ≤ territoryRadius * (1 + noise(cellX, cellZ))`。这样疆域外缘是凹凸不规则的块状，不会出现一个规整的圆边。
  - 内部的分界仍然是「最近城」的垂直平分线 —— 两片疆域交界处是一条直的、由格子拼出来的线，这正是原版那种「一块一块的领土」的核心观感。
  - 重算时机：快照里的城位置 / 半径 / 归属 / 数量变了才重算并重建顶点缓冲；每帧只提交绘制。
- **绘制观感（「对味」的关键，逐条照做）**：
  - 每格一个贴地四边形，四个顶点高度取自客户端高度图，整体抬高 0.08 格防 z-fighting。别写死平面 y。
  - 填充色 = 王国 `colorArgb`，alpha ≈ 0.30（地形纹理要能透出来）。
  - **每格做 ±4% 亮度微扰**，抖动源用 `(cellX * 31 + cellZ * 17 + polityId)` 的哈希（确定性，不用随机数）。这一条让同色区域显出「一块一块」的方格质感，是原版最像的地方，不能省。
  - **王国边界描边**：相邻采样格归属不同（含「归属 A vs 无主」）时，沿那条公共边画一条约 0.6 格宽的窄条，颜色 = 该王国色提亮、alpha ≈ 0.55。原版疆域最醒目的就是这条界线，必须画。
- 圆盘填充不要画。以后若要「选中城市时提示疆域半径」，单独画一圈 1 格宽的环形虚线，不要填充圆。
- 只在沙盘维度、且沙盘视野下画；关深度写入（`RenderType` 用不写深度的或 `debugQuads` 之类）。
- 顶点量：256×256 格，只画陆地格（约一半），约 4 万四边形以内；用 `ByteBufferBuilder` 一次性建缓冲、只在快照变时重建。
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
- **M4-5b** 疆域形状必须是**按格划分的方块拼图**，不是圆：截图里疆域外轮廓是折线/锯齿，两片疆域之间有一条直的、由格拼出来的分界线；同色区域能看出一格一格的深浅。判据（机器可跑）：从 `TerritoryOverlayRenderer` 暴露的采样格数组里取一片陆地区域，统计 (a) 该片所有格子亮度级数 ≥ 3 种（→ 抖动生效），(b) 沿两片疆域分界线取样 20 个相邻格对，归属跳变位置与「垂直平分线」的偏差中位数 ≤ 2 个采样格（→ 是 Voronoi 分割不是画圆）。把这两个数字写进报告。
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
- 写 `docs/reports/m4-render-hud.md`：做了什么、门禁实测原文、没做到的（如实写）、下一步建议。
- 交活时把「门禁命令 + 实测输出 + commit id」一起报。
