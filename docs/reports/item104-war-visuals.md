# Item 104 战争可视化（战线 / 血迹 / 行军虚线）

日期：2026-12-06　分支：`YuMo/war-visuals`（从 `origin/master` 4602f21 开）　目标：`docs/adr/0015-war-visuals.md`

## 一句话

沙盘上补三样战争信号：交战两国接壤的国界描红（战线）、打过仗的地上留 10 秒淡出的血迹（破城加一簇火焰）、
行军中军队到目标城画半透明的王国色虚线。全部画进艺术像素缓冲（art RT），俯瞰段全画、近景段只留血迹；
服务端只多导出「交战对 + BATTLE 事件」，战斗 / 外交 / 行军的规则与数值没动。

## 改了什么

### 数据层（快照升 v6）

| 文件 | 改动 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/net/SimSnapshot.java` | `VERSION` 5 → 6；新增 `WarInfo(polityA, polityB)` 与 `wars()` 表；`encode/decode/signature` 带上交战对；构造里做「换位 + 去重 + 按 (a,b) 升序」，超过 `MAX_WARS=256` 截断并打一次警告 |
| `src/main/java/com/yumo233/worldbox/sim/SimEventKind.java` | 末尾追加 `BATTLE`（不插中间，kind 按 `ordinal()` 编码） |
| `src/main/java/com/yumo233/worldbox/sim/SimEvent.java` | 新增 `KEY_BATTLE = "worldbox.log.battle"`，`defaultKey` 加 case |
| `src/main/java/com/yumo233/worldbox/sim/SimView.java` | 新增 `record War(int polityA, int polityB)`（构造自动换位）与 `default wars()`（空表） |
| `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java` | `wars()` / `warsOf(Map<Long,Stance>)` 从外交表挑出 WAR 对并排序（`snapshot()` 内部投影也实现）；`resolveBattle` 在 `battleQueue.add` 后 `emit(BATTLE, 攻方, 守方, x, z, KEY_BATTLE, 攻方损失, 守方损失, captured?"1":"0")` |
| `src/main/resources/assets/worldbox/lang/{zh_cn,en_us}.json` | 加 `worldbox.log.battle` 文案 |

- 交战对来源是服务端外交表，客户端不自己推；外交表的 key 是 `((long)min<<32)|(max&0xFFFFFFFFL)`，导出时直接拆 key，不搞两两查询（1024 王国时那是百万次）。
- `SimSnapshot` 仍是纯 Java（不 import `net.minecraft`），日志用 `java.util.logging`，JUnit 直接 new 不受影响。

### 渲染层

| 文件 | 改动 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/client/pixel/WarArtGeometry.java` | 新文件（纯 Java）：战线 / 血迹火焰 / 虚线三套几何，顶点格式同 `FarGeometry`（颜色 `0xAABBGGRR`） |
| `src/main/java/com/yumo233/worldbox/client/pixel/WarArtLayer.java` | 新文件（`@OnlyIn(Dist.CLIENT)`）：维护战场痕迹表、按帧重建几何、上传与绘制；`QUANTIZE = 0.0F` |
| `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java` | `drawTerritory` 里领土层之后调用一次 `WarArtLayer.render(modelView, baseProjection)`，仍在 art RT 的 `bindWrite(true)` 内 |
| `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` | `/worldbox view war` 只读诊断：`wars=N battles_live=N stains=N line=N phase=OVERVIEW\|NEAR` |

- 战线：复用 `TerritoryClaim.ownerAt`（和领土层同一套采样格），只查每格右/下两个邻居，判定 `snapshot.atWar(ownerA, ownerB)`；命中就画一条宽 `CELL` 的红条骑在边界上（1 格带宽），颜色 `0xFFD32F2F`，不发光不外扩。
- 血迹：客户端只收比 `lastSeq` 新的 `BATTLE` 事件，key = `seq`，生存期 10 秒墙钟；每场 3 个大点 + 32 个外围小点（位置/大小由 `seq` 哈希决定，重画不跳），alpha 从 220 线性衰减到 0；破城再加 5 个橙/黄火焰像素。上限 64 个痕迹，超了丢最旧的。
- 虚线：`ArmyInfo.marching && targetCityId != 0` 的军队，起点用 `SimClientState.armyX/armyZ`（帧间插值），终点是目标城坐标；段长 4 格 + 空 3 格（`CELL=2`，即 8 方块实段 / 6 方块空段），线宽 1 格，颜色 = 该军王国色、alpha 140（≈0.55）；实段按 2 方块步长采地表高度，翻山不钻地。
- 阶段：`overviewPhase()` = `ViewState.get().progress() >= 0.5F`；俯瞰画三样，近景只画血迹（战线/虚线缓冲直接释放）。近景段血迹免深度测试——art RT 拷来的深度是远景网格壳，和真实地面差得远，开着深度会被整片挡掉（领土填充当初也是因此回主帧缓冲）。

### 服务端不动规则

- 战斗数值、外交、行军、AI 决议一行没改；只多了一条 BATTLE 事件与一张导出表。
- `WarBaselineUnchangedTest`（不开战的世界 200 天基线逐项一致）继续绿。

## v6 兼容怎么选

工单选「v5 老数据 decode 补空表，或明确拒绝」二选一：**选了「可 decode、wars 补空表」**。
理由：v5 与 v6 只差王国表后面那张交战对表，老客户端数据（重连中的旧包、录制的回放）解出来等价于「没人打仗的世界」，
正好落进新渲染层「`wars` 为空就不画战线」的分支，不会崩也不会画出假战线，没有必要为多一张表把连接直接掐掉。
`decode` 的版本判断是 `version == VERSION || version == VERSION_WITHOUT_WARS`，其余版本照旧抛
`IllegalArgumentException("worldbox 快照版本不支持: N")`。

## 门禁实测读数

（见下节，G163–G172 逐条贴 `GATES.md` 里的同一份读数）

- G163 build：BUILD SUCCESSFUL。
- G164 全量单测：**tests=318 / failures=0 / errors=0 / skipped=0**（基线 311 + 本批 7）。
- G165 GameTest 1024：`All 80 required tests passed :)`（基线 75 / 75 条 PASS，`failed at` 0）。
- G166 GameTest 512：`All 80 required tests passed :)`（47.54 s），跑完已还原 `size = 1024`。
- G167 快照 v6：3 条用例 PASS（排序去重 + signature + v5 补空表）。
- G168–G172：待补（真客户端截图与像素读数）。

## 截图清单

（待补）

## 已知局限

1. 战线只按「采样格邻接」判定，一格带宽按艺术像素比例（`CELL=2`）可能不足 1 个屏幕像素；缩得很远时红线会断续。
2. 近景段血迹免深度测试，理论上会穿过前景山体/建筑显示（战役一般发生在开阔地，实际影响小；要修得给 art RT 单独拷真实深度）。
3. 血迹位置用战场格 + 固定哈希撒点，不随地形投影，陡坡上可能悬空或埋进坡面（`BLOOD_LIFT=0.12` 只兜底常见坡度）。
4. 行军虚线每帧重建几何（军队端点每帧插值），军队数很多时是每帧 N×~20 个小四边形；已按军数预分配 Builder，未做脏检查。
5. 交战对上限 256：1024 王国理论上能同时有几十万对，超限截断后多出来的战争画不出战线（日志有警告）。
