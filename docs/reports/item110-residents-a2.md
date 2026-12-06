# Item 110 · 居民实体化 A2：把人画出来

> 范围：A2 只做「画出来」。人不走动、不逐个体打斗（A3 接）；模拟规则数值一个没动。
> 工单：`specs/` 里的居民实体化 A2 条；A1 已在 master（名册 / 名字生成 / 存档 v4 / `/worldbox sim residents`）。

## 1. 做了什么

### 1.1 快照 v5 → v6：下发活跃个体

- `net/SimSnapshot.java`：`VERSION = 6`，新增 `ResidentInfo(int id, int cityId, byte duty, float x, float z)`（`duty` 是 `ResidentDuty` 的序号，A2 只有 0=CITIZEN / 1=SOLDIER）与 `List<ResidentInfo> residents` 字段。
- 硬上限 `MAX_RESIDENTS_IN_SNAPSHOT = 256`：编码前按 id 升序截断（`clipResidents()`），解码时同样只读前 256 条就停 —— 超了**直接截断不报错**。
- 编码块放在事件块之后（末尾追加，前面的块字节位置不变）；`MAX_BYTES = 2 MiB` 预算照旧，超了仍抛 `worldbox 快照过大`。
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

## 2. 门禁读数

（见 §3 与 `GATES.md` G210-1 ~ G210-8；每条命令、真实输出、日期都在 GATES 里，这里只留一行摘要。）

## 3. 截图取证（不用肉眼看图，脚本量像素）

`tools/g210_residents_shots.sh`：同一机位先 `/worldbox view residents off` 拍一张、再 `on` 拍一张，三档各一对；`tools/g210_residents_measure.py` 用 `numpy + scipy.ndimage` 做两张的差分，连通域包围盒高度 = 人物高度。

（读数见 GATES G210-7。）

## 4. 明确没做的

- 人**不走动**：位置是哈希出来的固定点，每帧不动；A3 才用名册存的位置。
- **不逐个体战斗**：`Army.strength` 还是数字，行军中的军队不画人。
- 不同种族外观只做了两档（玩家皮肤 / 村民 + 僵尸贴图）；骷髅、掠夺者的专属模型没做。
- 近景模型是**静态站姿**（不挥手、不动腿），朝向「面向相机」；没有走路/待机动画。
- 快照仍是整包重发（没有增量/差别更新），只是居民块只有活跃集。
- 存档格式没动（`SimStateRecord` `DATA_VERSION` 仍是 4）；居民坐标不落盘。
