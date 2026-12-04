# 工单：远景建筑与树改成像素精灵层（地图只留地形）

状态：待派工（等 Item 61「远景改体素」合入 master 后开分支 `YuMo/pixel-sprites`）
日期：2026-12-05
上游：主人评论「建筑和树不入地图取色，地图本体只有地形，建筑和树靠 emoji 像素版来撑起，比如城堡就是一个比较大的城堡 emoji，房屋就是个房子，树就是 emoji 的树」
前置阅读：`docs/adr/0010-pixel-sprites-for-buildings-and-trees.md`（**开工前先读**）、`docs/adr/0009-view-state-machine.md` §6、`CONTEXT.md` 的「像素精灵」词条、`specs/worldbox-view-state.md`（视角状态机 API）

Done means：远景俯瞰时能看见一座座城（城堡图标/房子）和成片森林（树图标）；**这些都不是体素、不参与地图取色**；地图本体（高度图/远景网格）只有地形，且城市地坪是平的。

---

## 一、硬约束

1. **不引新依赖。** Twemoji 是图片资产不是库；CC-BY 4.0，署名写进 `NOTICE` 或 `LICENSES`。
2. **服务端代码不许 import 客户端包。** 服务端只负责把「城市地坪高度」写进高度图，**绝不把建筑体积或建筑顶面颜色写进去**。跨端只用 `net/SimSnapshot` 现有字段，**不改 `SimSnapshot.VERSION`**（`CityInfo` 已有 id/x/z/population/tier/walls/territoryRadius，`PolityInfo` 已有 capitalCityId）。
3. **不改 `sim` 的模拟计算**；本单对 `sim` 只允许加只读字段/方法。
4. 测试必须 hermetic：512 与 1024 两种沙盘尺寸都绿。
5. **画面问题自己跑起来看截图**，不许只靠读代码下结论。起任何 MC JVM 前先 `mcgate acquire`（全机只允许一个窗口实例），完事 finally 里 release。
6. 不许用 AUI `WorldWindow`、原版 `TextDisplay` 实体、`BlockEntityRenderer`。精灵层是普通的贴图四边形渲染。

---

## 二、资产（Twemoji → 像素图）

- 来源：Twemoji（`jdecked/twemoji` 仓库的 `assets/svg/` 或 `assets/72x72/`），许可 **CC-BY 4.0**，署名「Twemoji graphics © Twitter/X contributors, CC-BY 4.0」。
- 需要的三个：
  - `1f3f0` 🏰 城堡 → 缩成 **32×32**
  - `1f3e0` 🏠 房子 → **16×16**
  - `1f333` 🌳 树 → **16×16**
- 用**最近邻**缩放（不许双三次，会糊），保留 alpha；放到 `src/main/resources/worldbox/textures/sprites/castle.png`、`house.png`、`tree.png`。
- 不要预先把颜色量化死——最终像素风由现有 `sandbox_post.fsh` 统一量化。
- 贴图采样必须 `blur=false, mipmap=false`（原版 `RenderType.TEXT_INTENSITY` 同款），放大保持硬边。

---

## 三、渲染

新建 `client/render/FarSpriteRenderer.java`（名字可改，放 `client/render`）。

- 挂 `RenderLevelStageEvent`，`Stage.AFTER_TRANSLUCENT_BLOCKS`（在远景地形之后、实体之前）。
- 每个精灵 = 一个**贴地四边形**（XZ 平面），不竖 billboard：
  - 中心在 `(x + 0.5, surfaceY + 0.03, z + 0.5)`；图像「上」方向指向相机前方在 XZ 上的投影，随相机偏航旋转，保证俯视时图是正的、文字不躺倒。
  - 不剔除背面（`noCull`），从任何角度都能看见。
  - 深度测试开；用 `+0.03` 高度偏移或 polygon offset 防 z-fight。
- 按纹理合批：每种贴图一个动态顶点缓冲，每帧只更新顶点、不逐精灵建 mesh；静态树可缓存不重建。
- 可见性：视锥剔除 + 距离剔除。近景段只画视距外的（复用 `FarTerrainClient` 的远景可见范围/SeamMask 判定）；俯瞰段全画。
- 像素风开关关闭（近景段）时仍然画精灵（远景视距外的树/房子要有），但不吃像素后处理。

---

## 四、城的 LOD

### 4.1 判据

用城的屏幕投影直径 `d`：

```
d = |project(city.x + r, city.z) - project(city.x - r, city.z)|   // r = territoryRadius
```

- `d < 48 px` → **城图标**模式
- `d >= 48 px` → **房子**模式
- 48 px 附近加 ±10% 迟滞（每城记住上次模式），防止缩放时来回闪。

### 4.2 城图标模式

- 首都（`city.id == polity.capitalCityId`）或 `tier >= 3` → **城堡**；其余 → **房子**。
- 图标世界尺寸：城堡宽 **20 格**、房子宽 **10 格**（正方形，宽=深）。
- 锚点：图像底边中点落在城中心 `(x+0.5, z+0.5)`，图像向相机反方向铺开（贴地）。
- 城图标永远只画一个，不叠加房子。

### 4.3 房子模式

- 房子数量 = `min(48, 4 + tier * 8 + population / 120)`。
- 位置：以城中心为圆心、半径 `max(8, territoryRadius * 0.55)` 的圆盘内，用 `cityId` 与序号做确定性 hash（`mix64(cityId * 0x9E3779B97F4A7C15L + i)`），固定种子；**不依赖服务端布局种子，不要求与真方块房子一一对应**。
- 每栋房子宽 4–8 格（hash 取），朝随机 90° 方向旋转（仍贴地）。
- 房子之间允许少量重叠（世界盒子也叠），但中心距离小于 3 格时重摇一次。

### 4.4 城墙

v1 不做单独墙段：城堡图标已经带城墙轮廓。写进报告，不写代码。

---

## 五、树

- 沿用原 `specs/worldbox-voxel-far.md` §3.6 的落点逻辑（那一节现已作废、仅作为算法参考）：只在 `colorAt(x,z) == FOREST` 的格上，`hash(seed, x, z) < 1/6` 放一棵。
- 树图标世界尺寸 4–6 格（hash 取），贴地、随相机偏航转正、位置在格内 ±0.4 抖动。
- 屏幕投影小于 **2 px** 不画（远处树太多，省顶点）。
- 树干/树冠的体素做法已废弃，不要实现。

---

## 六、地形（服务端）

- `SandboxHeightmapFactory` / `SandboxHeightmapSender` 增加「城市地坪」来源：
  - 城市占地范围内的列，`topSolid = 该城地坪高度`（`CityBuilder` 铺地坪/广场用的那个 y，取同一个来源，不要另算一套）。
  - **不读建筑方块**、不取建筑顶面 MapColor。
  - 与现有 `ColumnOverride`（雕塑服务）保持可组合：先问雕塑、再问城市，不许互相覆盖。
- 城市铺完一批方块打脏标，两次广播至少隔 5 秒，后台重建，主线程换网格；服务端单次处理 ≤ 10 ms。与 `specs/worldbox-view-state.md` §5 同一套，不要做两份。

---

## 七、门禁（G50–G59）

| 编号 | 名称 | 判据 |
|---|---|---|
| G50 | 建筑不进高度图 | GameTest：造一座城（含一栋已知高度的房子）后，城占地内 `heightmap.topSolid` == 该城地坪高度，且 != 房顶高度；城占地内无建筑方块颜色 |
| G51 | 城地坪平整 | GameTest：城占地内所有列 topSolid 相等（允许 ±0 格） |
| G52 | 精灵资产 | 单测：三个 PNG 存在、尺寸分别 32×32 / 16×16 / 16×16、alpha 有非零像素 |
| G53 | 城 LOD 阈值 | 纯函数单测：投影直径 43 px → 图标，53 px → 房子（迟滞带内保持上次）；首都/tier3 → 城堡，tier1 → 房子 |
| G54 | 房子散布确定性 | 同一 `cityId` 两次调用位置完全一致；不同 cityId 不同；数量 ≤ 48；全在半径内 |
| G55 | 树落点确定性 | 同 seed 同结果；全部在 FOREST 格上；非森林 0 棵 |
| G56 | 近景段不抢真方块 | 截图：近景段贴地区域内没有精灵穿进真方块；远景视距外有树/房子 |
| G57 | 像素不糊 | 代码断言贴图 `blur=false/mipmap=false`；截图放大看边缘是硬边 |
| G58 | 性能 | 1024 全盘俯瞰（约 20 座城 + 全部森林），精灵层 CPU 绘制耗时 ≤ 3 ms/帧（debug 计时器输出）；不许每帧重建静态树网格 |
| G59 | 不回退 | G1–G49 全绿（含 512/1024 两种尺寸）；`./gradlew build` 出 jar；`META-INF/jarjar/` 计数 0 |

---

## 八、截图（人工看，只存盘不许 Read 回看）

`docs/debug_shots/` 下：

- `sprites-overview-1.png` 高空俯瞰全盘：能看见城图标（城堡/房子）与成片树，地图只有地形
- `sprites-overview-2.png` 同一座城，拉近到 LOD 切换后：城图标变成一栋栋房子
- `sprites-city-1.png` 城近景：房子精灵与真方块房子的边界（不许精灵穿进真方块）
- `sprites-forest-1.png` 森林：树图标与地形
- `sprites-seam-1.png` 近景段视距外：远景里的树/房子精灵
- `sprites-compare-1.png` 同机位关闭精灵层对照（用一个客户端配置开关 `worldbox-client.toml` 的 `farSprites=true/false`）

---

## 九、验证方式（工人必须照做）

1. 机器能判的全部先跑：`./gradlew test --rerun-tasks`、`./gradlew runGameTestServer`，两种沙盘尺寸（`run/config/worldbox-common.toml` 的 `size` 分别 512、1024）都要绿。
2. 截图走 `bin/mcgate.cmd acquire --holder pixel-sprites --kind visual --hold 20`，`release --kind visual` 放回；10 分钟拿不到槽就在报告里标「未做，卡在机器窗口槽位」。
3. 等世界加载要轮询（每 2 秒查维度非 null 且中心区块 `hasChunk`，最多 180 秒），不要固定 sleep。
4. **交接前必须 `worker_done`**，报告 ≤ 80 行，截图只写路径不要贴图。
5. 工具输出压到 50 行内，不要重读整个工单文件。

## 十、已知不能自动验的

- 城堡/房子/树的图标大小在世界里顺不顺眼——主人看截图定。
- LOD 切换时会不会觉得突兀（迟滞只能防抖，观感要人看）。
- 树密度像不像世界盒子的森林。
