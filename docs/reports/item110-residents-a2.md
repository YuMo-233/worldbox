# Item 110 · 居民实体化 A2：把人画出来

> 范围：A2 只做「画出来」。人不走动、不逐个体打斗（A3 接）；模拟规则数值一个没动。
> 工单：`specs/` 里的居民实体化 A2 条；A1 已在 master（名册 / 名字生成 / 存档 v4 / `/worldbox sim residents`）。

## 1. 做了什么

### 1.1 快照 v5 → v7：下发活跃个体

> 版本号：A2 独立开发时用的是 v6；合并 master 的参谋分支（它先占了 v6：对局阶段 + 非和平两国关系）后，居民块排到 **v7**，两条特性同包共存，`VERSION = 7`。

- `net/SimSnapshot.java`：`VERSION = 7`，新增 `ResidentInfo(int id, int cityId, byte duty, float x, float z)`（`duty` 是 `ResidentDuty` 的序号，A2 只有 0=CITIZEN / 1=SOLDIER）与 `List<ResidentInfo> residents` 字段。
- 硬上限 `MAX_RESIDENTS_IN_SNAPSHOT = 256`：编码前按 id 升序截断（`clipResidents()`），解码时同样只读前 256 条就停 —— 超了**直接截断不报错**。
- 编码块放在「事件块 + 两国关系块」之后（末尾追加，前面的块字节位置不变）；`MAX_BYTES = 2 MiB` 预算照旧，超了仍抛 `worldbox 快照过大`。
- `version != VERSION` 仍然是整包拒绝（`worldbox 快照版本不支持: N`），客户端与服务端同版本，不做跨版本兼容。
- `signature()` 末尾把居民块（条数 + 每条 id/cityId/duty）混进签名，居民集合一变就重发；坐标是确定性的（见 §1.2），不会每帧抖。

### 1.2 活跃集与位置（服务端 `sim/SandboxSim.java`）

- `ACTIVE_RADIUS = 96.0`（格，与 ADR 0018 的「近景半径」一致）：沙盘维度里每个玩家的位置做一个圆心，取 96 格内所有居民的**并集**，按 id 升序，最多 256 人。
- **沙盘里没有玩家时活跃集为空**（不退回全图全量）。
- 位置来源（A2 简化）：`sim/ResidentPlacement.java` 纯函数——按 `(cityId, residentId)` 做 murmur 式哈希，角度取 `hash(cityId,id,0)*2π`、半径取 `hash(cityId,id,1)` 开方 × `min(12, territoryRadius*0.3)`，得到城中心附近的固定点；同一档读出来位置一样，每帧不变。A3 换成名册里存的位置后再谈走动。
- 高度：客户端用 `FarTerrainClient.surfaceYAt` 查地表，`feetY = 地面 + 1 + 0.03`（0.03 是精灵层同一个 LIFT，防 z-fighting）；高度图没到时这一帧跳过。

### 1.3 兵民分工（幂等）

- `SandboxSim.syncResidentDuties()`：每城按 id 升序，前 `min(city.troops, roster.size())` 个标 `SOLDIER`，其余 `CITIZEN`；只在真的变了时写字段，所以同一天算两次结果一样。
- 两个调用点：`updateCityDaily` 末尾（人口/兵源算完后的那次读数）与 `tick()` 的 ② 驻军重算之后（当天最终驻军数）。第二条是关键——`city.troops` 在 tick ② 才更新，只同步一次会差一天。
- 行军中的人（`Army.strength`）A2 不画，A3 处理。

### 1.4 客户端三档渲染（新文件 `client/render/ResidentRenderer.java`）

| 档 | 判据（CPU 侧 & GPU 侧一致） | 画法 |
|---|---|---|
| 近景 | 距相机 ≤ `min(96, 像素每格*1.8/24)` 且屏幕高度 ≥ 24 px | 透视段主画面原生分辨率：玩家王国用 `PlayerModel`（宽/细自动），AI 城用 `VillagerModel`（僵尸种族用僵尸贴图），士兵再叠一层 `HumanoidModel` 铁甲（内层 `iron_layer_2` + 外层 `iron_layer_1`） |
| 中档 | 不够近景但屏幕高度 ≥ 6 px | 皮肤正面纸片，走 `SandboxPixelRenderer` 的艺术分辨率缓冲，`QUANTIZE = 0`，始终面向相机；着色器复用 `worldbox:sprite`（`Anchor.w`=1.8、`MinPixels`=6、`NearCullRadius`=近景半径，剔除规则和 CPU 判据同源） |
| 远处 / 俯瞰 | 屏幕高度 < 6 px，或处于正交俯瞰段 | 不画 |

- 入口一 `frame(camera, modelView, projection, w, h, scale)`：由 `SandboxPixelRenderer` 在直画分支与离屏分支各调一次（离屏那次画布是艺术分辨率、`scale` 是艺术→屏幕倍数）。
- 入口二 `onRenderLevelStage(AFTER_ENTITIES, EventPriority.LOWEST)`：画近景模型，排在 `FarTerrainRenderer`(NORMAL) 的像素合成之后，深度已写回主画面。
- 性能：每帧只为活跃集（≤256）算距离；皮肤/外观/纸片顶点只在**快照或高度图变化时**重建，相机怎么转都不重建。
- 取证开关 `居民渲染 on|off`：关掉时三档统计照算、一个像素不画 —— 截图用「关/开」两张做差分量像素（见 §3），也顺手当性能对照。

### 1.5 皮肤来源与降级

- **玩家王国**（`PolityInfo.playerUuid` 非空）：`getSkinManager().getInsecureSkin(new GameProfile(uuid, ""))`。它只读本地缓存（拿不到就返回默认皮肤），**不自建任何网络请求**；解码失败/坏 uuid → 默认皮肤。
- **AI 王国**（`playerUuid` 空）：`race == "zombie"` → 僵尸贴图人形；**其余种族（human / skeleton / pillager）A2 统一按村民画**（村民贴图 + 村民上半身模型、人形手臂）。这一步是「最简版」，原因见下。
- **士兵**：在皮肤外面加铁盔甲（`armorCutoutNoCull` + 原版 `iron_layer_1/2`）；非玩家皮肤的士兵用默认皮肤打底，保证「一眼能看出穿甲」。
- 降级链：玩家皮肤 → 默认皮肤（steve）→ 这档不画（模型烘焙失败时）。

## 2. 门禁读数（2026-12-07）

| 门禁 | 命令 | 读数 |
|---|---|---|
| G210-1 构建 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 12s`（rebase 到 origin/YuMo/war-visuals `af6d905` 后；此前基于 origin/master `5c688da` 是 24s、基于 `0ffb293` 是 20s、再早 14s） |
| G210-2 单测 | `./gradlew test --no-build-cache --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 15s`；`tests=372 failures=0 errors=0 skipped=0 files=51`（war-visuals `af6d905` 基线 361 + 新增 11；master `5c688da` 基线 348 → 359 是改挂前的读数） |
| G210-3 GameTest 1024 | `./gradlew runGameTestServer -Dsandbox.size=1024 --console=plain` | CI run 47738005765（PR #12）：512 与 1024 两档都 `All 86 required tests passed :)`，`game-test` job `success`（4m44s）；更早基于 `0ffb293` 的本机读数是 81 条 / `1m 27s` |
| G210-4 GameTest 512 | `-Dsandbox.size=512` | 同上 CI：`All 86 required tests passed :)`；更早本机读数 81 条 / `1m 24s`，跑完 `run/config/worldbox-common.toml:19: size = 1024` |
| G210-5 快照往返 | `./gradlew test --tests "com.yumo233.worldbox.net.SimSnapshotTest"` | `roundTripResidents` / `clipsResidentsToHardLimit` / `decodeTruncatesOversizedResidentBlock` / `emptyResidentsRoundTrip` 四条全绿（v7 统一底座，`versionSixDataStillDecodesWithEmptyWarsAndResidents` 同时验 v6 补双空表） |
| G210-6 命令读数 | `/worldbox view residents` | **待补：本机 visual 槽被扩容任务独占，等槽释放后补拍** |
| G210-7 三档截图 | `tools/g210_residents_shots.sh` + `tools/g210_residents_measure.py` | **待补：本机 visual 槽被扩容任务独占，等槽释放后补拍** |
| G210-8 性能 | 中档机位 `view residents off/on` 各拍 3 秒 fps | **待补：本机 visual 槽被扩容任务独占，等槽释放后补拍** |

新增 11 条单测：`net/SimSnapshotTest`（6→10）——`roundTripResidents`、`clipsResidentsToHardLimit`、`decodeTruncatesOversizedResidentBlock`、`emptyResidentsRoundTrip`；新建 `sim/ResidentDutyTest`（7 条）——兵民分工幂等、无驻军全平民、无玩家活跃集为空、玩家并集、上限截断与升序、位置确定且在半径内、半径上限 12。

### 与 master 参谋分支的合并（2026-12-07）

master `5c688da` 先合了「AI 参谋接线」，它把快照升到 v6（flags 里的对局阶段 + 末尾的非和平两国关系），A2 独立开发时也用了 v6（末尾居民块），同一版本号两套字段，直接合会互相解错包。处理：

- 版本号抬到 **v7**，编码顺序固定为「事件块 → 两国关系块 → 居民块」，解码同序；两边的块都只是末尾追加，老块字节位置不变。
- 构造函数合成一个：`SimSnapshot(..., List<EventInfo> events, int phase, List<StanceInfo> stances, List<ResidentInfo> residents)`，`from(...)` 也一样（`phase` 收 `int` 常量，`SimSyncService` 传 `GameService.state(server).phase().ordinal()`），旧 14/15/21 参重载照旧委派。
- `AdvisorContextTest` 与 `SimSnapshotTest` 的构造调用各补一个参数；两边的单测都绿（359 条）。

### 与 Item 104 战争可视化分支的合并（2026-12-07，PR #11）

`origin/YuMo/war-visuals`（PR #11）同样把快照抬到 v7，末尾放**交战对表**；A2 的 v7 末尾放**居民活跃集**。两套 v7 字段布局不同，先后合进 master 会让后来的客户端把交战对表当居民表解——静默错包，不报错。处理：本分支改挂到 `af6d905` 之上，两条分支共用同一份 `SimSnapshot`，master 里只会有一份 v7。

- 统一编码顺序：**事件块 → 两国关系块 → 交战对表 → 居民块**（前两块是 v6 的，位置不变；交战对、居民都在最末尾，逐块追加）。
- `VERSION = 7`，`VERSION_WITHOUT_WARS = 6`；`decode` 同时接受 6 和 7，v6 老数据按**空交战表 + 空居民表**补，不会因缺块解不出来。
- 构造与 `from(...)` 合成一套：全参构造多收 `List<WarInfo> wars, List<ResidentInfo> residents`，旧的 14/15/20 参重载照旧委派；`from(..., int phase, List<ResidentInfo> residents)` 内部从 `SimView.wars()` 现取交战对（`WarInfo` 与 `ResidentInfo` 参数位置不同，不撞签名擦除）。
- `normalizeWars()`（排序 / 去重 / 截到 256）与 `clipResidents()`（截到 256）各守自己那道闸，客户端解码对人数再做一次同样的硬截断，超了只取前 256 不抛错。
- 冲突期间改过的调用点：`SimSnapshot.java:297` 的 v4 委派重载补第 4 个空表参数；`AdvisorContextTest.java:118` 与 `WarArtGeometryTest.java:32` 各补一个空表参数。
- `GATES.md` 的战争可视化段（G163~G172）与居民段（G210-1~8）都保留，谁也不删。

### 待补：代码已实现、视觉未取证

G210-6/7/8 三条都是**真机取证**，需要 `mcadb.cmd launch` 起沙盘客户端。2026-12-07 协调人下令：本机 visual 槽这段时间归「视觉槽扩容」任务独占（`mcgate status` 实测 10:27 `holder=visual-spike-nodp`，机器上 1 个客户端、可用内存 0.9GB），其他人不许起客户端、不许抢槽，命令到就停拍；本轮因此**没有跑，也没有编造读数**，`GATES.md` 里明确标成未勾选的待补项，槽释放后再补。此前 01:09–01:41 也曾被 `mcadb:sculpin` / `mcadb:bonefish` 依次占满。取证脚本已经写死流程（进沙盘 → `setup three`+`go` → 三档机位各拍「居民关/开」一对 → 抓 `view residents` 与 `view info` 的 fps → 量像素），槽一空直接 `bash tools/g210_residents_shots.sh <serial>` 补拍即可。

涉及的部分是**代码已实现、编译与单测通过、视觉上尚未取证**：近景（原版生物模型 + 玩家皮肤/村民/僵尸 + 士兵铁甲）、中档（皮肤正面纸片走 `SandboxPixelRenderer` 艺术缓冲、`QUANTIZE = 0`）、俯瞰不画。取证脚本已经写好并自测过判定逻辑（合成图：30 px 判定 near PASS、3 个 10 px 判定 mid PASS、全等图判定 far PASS），槽位一空跑一遍即可。

## 3. 截图取证（不用肉眼看图，脚本量像素）

`tools/g210_residents_shots.sh`：同一机位先 `/worldbox view residents off` 拍一张、再 `on` 拍一张，三档各一对，另在中档机位分别拍「居民关」与「居民开」各 3 秒 fps。`tools/g210_residents_measure.py` 用 `numpy + scipy.ndimage` 做两张的差分（单通道差 > 8 才算），连通域包围盒高度 = 人物高度：near 要求最高连通域 ≥ 24 px，mid 要求 6..24 px 的连通域 ≥ 3 个，far 要求差分占比 < 0.01%。

读数待补（见 §2）。

## 4. 明确没做的

- 人**不走动**：位置是哈希出来的固定点，每帧不动；A3 才用名册存的位置。
- **不逐个体战斗**：`Army.strength` 还是数字，行军中的军队不画人。
- 不同种族外观只做了两档（玩家皮肤 / 村民 + 僵尸贴图）；骷髅、掠夺者的专属模型没做。
- 近景模型是**静态站姿**（不挥手、不动腿），朝向「面向相机」；没有走路/待机动画。
- 快照仍是整包重发（没有增量/差别更新），只是居民块只有活跃集。
- 存档格式没动（`SimStateRecord` `DATA_VERSION` 仍是 4）；居民坐标不落盘。
