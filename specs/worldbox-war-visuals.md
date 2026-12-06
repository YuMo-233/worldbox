# 工单：战争可视化（战线描红 / 地上血迹 / 行军虚线）

状态：待做（2026-12-06 由主人 grill 定案，四题答案见 Item 104 评论）
上游：`docs/adr/0015-war-visuals.md`、`docs/adr/0012-pixel-grid-and-sprite-tiers.md`、`docs/adr/0009-view-state-machine.md`
Item：104

## 0. 一句话

在沙盘画面里补三样战争信号：两个交战国接壤的那段国界描红（战线）、打过仗的地上留红色血迹约 10 秒淡出（破城再加一小簇火焰）、行军中军队从当前位置到目标城画一条半透明王国色虚线。全部画进艺术像素缓冲，俯瞰段全画、近景段只留血迹。

## 1. 硬约束

- 不引新依赖；不动 `build.gradle`；不改 `gradle.properties`。
- 所有图形都画进 `SandboxPixelRenderer` 的 **art RT**（跟 `client/pixel/TerritoryArtLayer.java` 同一条路），量化系数 0，不许画到主画面原生分辨率上（那是 ADR 0012 要消灭的「混素」）。
- 不改动 `FarSpriteRenderer` / `NameplateRenderer` / AUI HUD 的既有行为。
- 服务端只加「导出战争关系 + 发战斗事件」，不改战斗、外交、行军的既有规则与数值；`WarBaselineUnchangedTest` 那种「不打仗的世界 200 天基线逐项一致」必须继续绿。
- 起任何 MC JVM 前必须拿槽：`C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "<名>" --kind headless|visual --hold <分钟>`，放 `finally` 里 `release`。起客户端**只能** `D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project <本工区> --port 25614 --hold <分> --timeout 5400`（内部先拿槽），收工 `mcadb.cmd stop`；**禁止手动 `./gradlew runClient`**。get 槽前先看 `mcgate.cmd status`，visual 只有 1 个槽、别人在用就等。
- 截图只落盘到 `docs/debug_shots/war/`，交付只列路径与读数；不许 `Read` 图片、不许贴图到 Item。
- 不自己开 PR。

## 2. 数据层：快照升 v6

`src/main/java/com/yumo233/worldbox/net/SimSnapshot.java`：

1. `VERSION` 5 → 6。
2. 新增**交战对**：`List<WarInfo>`，`public record WarInfo(int polityA, int polityB)`。约定 `polityA < polityB`，去重，按 `polityA/polityB` 升序（确定序，便于 `signature()` 稳定）。来源：服务端外交状态里当前处于 `WAR` 的每一对（用现有 `SandboxSim.isAtWar` / 外交表导出，别在客户端推）。
3. 新增**战斗事件**：`sim/SimEventKind.java` 末尾加 `BATTLE`（**加在最后**，别插中间——kind 是按 `ordinal()` 编码的）。战斗结算处（现有 `SandboxSim.battleQueue` 的产出点）发一条事件：`kind=BATTLE`、`x/z` = 战场格、`polityId` = 攻方、`otherPolityId` = 守方、params 依次为 `attackerLosses`、`defenderLosses`、`cityCaptured ? "1" : "0"`。
4. `encode()/decode()` / `signature()` 带上交战对；`MAX_BYTES` 别超（交战对上限按 `MAX_POLITIES` 一半算，或干脆设 `MAX_WARS = 256` 并在超出时截断，截断要打一次日志）。
5. 老版本（v5）编码数据要能 decode（补空表）或明确拒绝——选一种并在报告里说明。

## 3. 渲染层

新增 `src/main/java/com/yumo233/worldbox/client/pixel/WarArtLayer.java`（`@OnlyIn(Dist.CLIENT)`，风格照 `TerritoryArtLayer`），由 `SandboxPixelRenderer` 在领土层之后、量化/合成之前调用一次。

### 3.1 战线（红）

- 只有「交战对」两国**互相接壤**的那段边界描红；其余国界仍是王国色。
- 判定：一格的四个（或八个）邻格分属交战对两国 ⇒ 该格是战线格，画红。用与领土层同一套格子数据（`TerritoryClaim` / 省份归属），不要另建一套地图。
- 红：用固定的战线红（建议 `0xFFD32F2F` 一类高饱和红，与王国色系拉开），做 1 格带宽，不要发光、不要外扩。
- 语义：`CONTEXT.md` 的「战线」词条（已存在，别改定义）。

### 3.2 血迹与火焰

- 客户端维护一份「战场痕迹」列表：key = 事件 `seq`，值 = `(x, z, 本地收到时刻, cityCaptured)`。
- 从快照事件里取 `kind == BATTLE` 的新事件（比上次见到的 `seq` 大者），存进列表；生存期 **10 秒**（墙钟），到点即删。
- 画法：战场格及周围几格随机撒红点（血量像素风格，别画成圆），透明度随剩余时间线性衰减到 0。
- `cityCaptured == true`：在城中心再加一小簇火焰像素（橙/黄，3–5 个艺术像素），同样 10 秒淡出。
- 上限：同屏最多保留 **64** 个痕迹（超了丢最旧的），别让长局攒出上千个点。

### 3.3 行军虚线

- 数据：`ArmyInfo.marching == true`（`targetCityId != 0`）的军队。
- 从军队 `(x, z)` 到目标城 `(x, z)` 画直线虚线：段长 4 格、间隔 3 格（艺术像素单位按当前像素比例换算，视觉上要「一眼看出是虚线」），线宽 1 格。
- 颜色：该军队所属王国的 `colorArgb`，alpha ≈ 0.55。
- 端点跟着军队走（每帧/每次快照更新重画），目标端固定在城。
- 军队在城里（`marching == false`）不画。

### 3.4 分阶段

- **俯瞰段（正交权重 > 0.5）**：3.1 / 3.2 / 3.3 全画。
- **近景段（透视权重 > 0.5）**：只画 3.2 的血迹与火焰；战线和虚线不画。
- 过渡期（正交/透视插值中）按同一阈值切换，不要求渐隐。

### 3.5 诊断口

在现有 `/worldbox view` 子树里加只读诊断（不新开根命令）：`/worldbox view war` 打印 `wars=N battles_live=N stains=N line=N phase=OVERVIEW|NEAR`，供门禁取证。

## 4. 门禁（写进 `GATES.md` 新节，号 G163–G172）

每条都要真实跑过的读数，不许只写「应该」。

- `G163` 全量构建：`./gradlew build --console=plain` → BUILD SUCCESSFUL。
- `G164` 全量单测：`./gradlew test --no-build-cache --rerun-tasks --console=plain`，聚合 `build/test-results/test/*.xml`，failures=0 / errors=0，条数 ≥ 现有基线。
- `G165` 全量 GameTest 1024：`./gradlew runGameTestServer --console=plain`（`run/config/worldbox-common.toml` 里 `size = 1024`），含 `All N required tests passed` 且 N ≥ 基线，`failed at` 0。
- `G166` 全量 GameTest 512：同上改 `size = 512`，跑完**必须**还原 `size = 1024`。
- `G167` 快照 v6 往返：单测 —— `encode` 后 `decode` 出同样的 `wars`（排序/去重/`polityA<polityB` 都断言），且 v5 老数据 decode 行为按 §2.5 的选择断言。
- `G168` 战线像素：真客户端截图 `docs/debug_shots/war/01-frontline.png`（两个交战国 + 至少一处接壤），配 `docs/debug_shots/war/01-frontline.txt` 写脚本量出的红像素数，以及「非接壤边界仍是王国色」的抽样读数。
- `G169` 血迹生存期：先触发一场战斗（`/worldbox sim attack …`），连拍两张（战斗后 ~2 秒 / ~13 秒）`02-blood-2s.png` / `02-blood-13s.png`，脚本量红点像素数：前者 > 0，后者 ≈ 0。
- `G170` 破城火焰：攻城得手时截图 `03-capture-fire.png`，写火焰像素读数。
- `G171` 行军虚线：出军后截图 `04-march.png`，与再推进几秒后的 `04-march-2.png` 量「线段端点位移」和「线长缩短」，读数写进交付报告。
- `G172` 近景不画线：近景机位（透视）截图 `05-near.png`，脚本量「非血迹的纯红像素 ≈ 0」「王国色虚线像素 ≈ 0」，并确认血迹仍在。

## 5. 交付

- 分支从 `origin/master` 开：`YuMo/war-visuals`，推 origin，不开 PR。
- 报告 `docs/reports/item104-war-visuals.md`：改了什么、v6 兼容怎么选、七条门禁的实测读数、截图清单、已知局限。
- 工作区 `run/config/worldbox-common.toml` 只允许临时改 `size`，跑完还原 1024。
- 收工前释放 mcgate 槽（`mcadb.cmd stop` + `mcgate.cmd release --holder <你的名> --kind visual`）。
