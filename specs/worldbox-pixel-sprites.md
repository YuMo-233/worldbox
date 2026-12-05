# 工单：远景建筑与树改成像素精灵层（地图只留地形）

状态：**2026-12-05 二次改版**——像素网格统一 + 精灵三档（DOT/PILE/SCATTER）。本版取代此前全部「精灵尺寸怎么调」的讨论，见 `docs/adr/0012-pixel-grid-and-sprite-tiers.md`
日期：2026-12-05
上游：
- 主人评论「建筑和树不入地图取色，地图本体只有地形，建筑和树靠 emoji 像素版来撑起，比如城堡就是一个比较大的城堡 emoji，房屋就是个房子，树就是 emoji 的树」
- 主人看正交俯瞰截图后：「在这种档位下，房子和树都应该只显示成一个点，不然太乱了，只有中间档显示成图标，然后图标不入调色盘」「这个图片混素了你懂吗，看上去最小像素单位不统一」
前置阅读：`docs/adr/0012-pixel-grid-and-sprite-tiers.md`（**开工前先读，这是本版的准绳**）、`docs/adr/0010-pixel-sprites-for-buildings-and-trees.md`、`docs/adr/0009-view-state-machine.md` §6、`CONTEXT.md` 的「像素精灵」「艺术像素」词条、`specs/worldbox-view-state.md`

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

- **不许自己挂 `RenderLevelStageEvent`。** 精灵层必须画进像素管线内部：`SandboxPixelRenderer.render()`
  已经把远景地形画进低分辨率 art 缓冲并合成贴回主画面，精灵要在**同一张 art 分辨率、同一套投影矩阵**
  下画（地形画完、`composite()` 之前），再一起最近邻放大。原因见 ADR 0012：精灵走原生分辨率、
  地形走 `/pixelScale` 分辨率，就是主人说的「混素、最小像素单位不统一」。
  - 推荐实现：再开一张与 art 同尺寸的第二张 `RenderTarget` 画精灵，`composite` 时先用 `Quantize`
    合成地形、再用 `Quantize = 0` 把精灵层叠上去（**图标与点不入调色盘**）。深度照旧测主画面的
    深度缓冲（地形 composite 已写 `gl_FragDepth`），精灵不许穿进真方块。
  - `-Dworldbox.sandboxPixelLook.off=true` 的退回路径下，精灵层也要退化成直画主画面，功能开关不许被绕过。
  - 历史坑：旧实现挂 `Stage.AFTER_TRANSLUCENT_BLOCKS` 时 Sodium 接管区块渲染后整段不派发（零像素），
    后来改挂 `AFTER_PARTICLES` 才有图——本版进像素管线后不再依赖这两个阶段。
- 每个精灵 = 一个**贴地四边形**（XZ 平面），不竖 billboard：
  - 中心在 `(x + 0.5, surfaceY + 0.03, z + 0.5)`；**图像「上」= 世界北（`-Z`）、「右」= 世界东（`+X`），不随相机旋转**（ADR 0014：沙盒禁止转头，朝向固定成世界轴；房子/树/点一律 0 转角，删掉 `quarterTurns`）。
  - 不剔除背面（`noCull`），从任何角度都能看见。
  - 深度测试开；用 `+0.03` 高度偏移或 polygon offset 防 z-fight。
- 按纹理合批：每种贴图一个动态顶点缓冲，每帧只更新顶点、不逐精灵建 mesh；静态树可缓存不重建。
- 可见性：视锥剔除 + 距离剔除。近景段只画视距外的（复用 `FarTerrainClient` 的远景可见范围/SeamMask 判定）；俯瞰段全画。
- 像素风开关关闭（近景段）时仍然画精灵（远景视距外的树/房子要有），但不吃像素后处理。

---

## 四、三档降级（DOT / PILE / SCATTER）

### 4.1 判据

用精灵的屏幕投影尺寸分档。城的 `d` 取疆域直径的投影：

```
d = |project(city.x + r, city.z) - project(city.x - r, city.z)|   // r = territoryRadius
```

树的 `d` 取树图标自身世界宽度的投影（不用疆域，树没有疆域）。

| 档 | 判据 | 画什么 |
|---|---|---|
| **DOT**（最远） | `d < 12 px` | **一个点**：1 个艺术像素大小、精灵代表色（城取房子/城堡主色，树取树冠色） |
| **PILE**（中间） | `12 px ≤ d < 48 px` | **图标**：城 → 3–5 栋最小 24 px 的小房子堆；树 → 单株树图标 |
| **SCATTER**（最近） | `d ≥ 48 px` | 散房（城）+ 单株树（树） |

三个边界（12、48）都加 ±10% 迟滞，每个精灵记住上次档位，防止缩放时来回闪。

「最小像素单位统一」的硬要求：**点/图标/散房在屏幕上任何可见方块的最小边长 == 1 个艺术像素
（`pixelScale × pixelScale` 设备像素）**。点必须正好 1 格，不许出现半格、1.5 格。

### 4.2 DOT 档（本版新增，俯瞰全盘的默认档）

- 一个点 = 1 个艺术像素。世界尺寸 = `1 / pixelsPerBlock × distance`，并按艺术像素网格量化，
  **量化档位要并进顶点/批次指纹**，否则每帧重建顶点（G58 会红）。
- 城的点用房子主色（`(255,232,182)` 一类），树的点用树冠主色，**不做调色板量化**。
- 点的数量可以等于精灵数量（不做额外稀疏化），但要让森林看上去是「噪点森林」而不是杂乱色斑：
  同一格森林内的点用同一代表色。
- 全盘俯瞰时城与树都落 DOT 档，画面应是「地形色块 + 稀疏的点」，不再是现在的任意尺寸小块。

### 4.3 PILE 档

- 首都（`city.id == polity.capitalCityId`）或 `tier >= 3` 用城堡造型的小房子堆（贴图 `castle.png`），
  其余用 `house.png`。城堡图标仍只画一坨，不再单独存在「城图标」这一档（原版主画面也不画城图标）。
- 3–5 栋（`cityId` 确定性 hash），中心间距 ≥ 两栋世界半宽之和 × 1.1，摇不出就少放一栋。
- 堆的位置固定在城内（`cityId` 确定性），贴地、朝向固定为世界轴（不转）。
- 每栋的最小屏幕尺寸 24 px（`MIN_HOUSE_SCREEN_PX`），按艺术像素网格量化。

### 4.4 SCATTER 档

- 房子数量 = `min(48, 4 + tier * 8 + population / 120)`。
- 位置：以城中心为圆心、半径 `max(8, territoryRadius * 0.55)` 的圆盘内，用 `cityId` 与序号做确定性 hash
  （`mix64(cityId * 0x9E3779B97F4A7C15L + i)`），固定种子；**不依赖服务端布局种子，不要求与真方块房子一一对应**。
- 每栋房子宽 4–8 格（hash 取），**不旋转**，和所有精灵同一朝向（ADR 0014）。
- 城地坪范围内不许撒树（见 §五）。

### 4.5 城墙

v1 不做单独墙段：PILE 档的城堡造型已带城墙轮廓。写进报告，不写代码。

---

## 五、树

- 沿用原 `specs/worldbox-voxel-far.md` §3.6 的落点逻辑（那一节现已作废、仅作为算法参考）：只在 `colorAt(x,z) == FOREST` 的格上，`hash(seed, x, z) < 1/6` 放一棵。
- 树图标世界尺寸 4–6 格（hash 取），贴地、朝向固定为世界轴（不转）、位置在格内 ±0.4 抖动。
- 树也走 §4.1 的三档：远档退化成一个点（**不再「屏幕 < 2 px 不画」**，主人明确要「只显示成一个点」），
  中档单株树图标，近档单株树图标按比例放大。
- 树不许长进城里：城地坪半径 `houseRadius(territoryRadius)` 内撒树要跳过（`FarSpriteRenderer.updateTrees`
  现在只判 `map.colorAt == FOREST`，而城地坪颜色按地形调色板重算、城心可能是森林绿）；
  城指纹要并进树点/树图标的批次指纹，避免每帧重建。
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
| G53 | 三档阈值 | 纯函数单测：`d = 10` → DOT，`20` → PILE，`60` → SCATTER（迟滞带内保持上次档位）；两两边界 ±10% 都测到 |
| G54 | 房子散布确定性 | 同一 `cityId` 两次调用位置完全一致；不同 cityId 不同；数量 ≤ 48；全在半径内 |
| G55 | 树落点确定性 | 同 seed 同结果；全部在 FOREST 格上；非森林 0 棵；城地坪内 0 棵 |
| G56 | 近景段不抢真方块 | 截图：近景段贴地区域内没有精灵穿进真方块；远景视距外有树/房子 |
| G57 | 像素不糊 | 代码断言贴图 `blur=false/mipmap=false`；截图放大看边缘是硬边 |
| G58 | 性能 | 1024 全盘俯瞰（约 20 座城 + 全部森林），精灵层 CPU 绘制耗时 ≤ 3 ms/帧；静止 3 s 顶点重建次数不增长 |
| G59 | 不回退 | G1–G49 全绿（含 512/1024 两种尺寸）；`./gradlew build` 出 jar；`META-INF/jarjar/` 计数 0 |
| **G60** | **像素格统一** | 截图量：俯瞰段（`pixelScale=4`）里精灵与点的可见最小方块边长 == 4 设备像素（±0）；出现任意 1–3 px 或 5–7 px 的方块即红。做法：把 `sprites-overview-1.png` 按 `pixelScale` 整除网格切块，断言同一元素内的色块边界都落在网格线上 |
| **G61** | **DOT 档生效** | 全盘俯瞰截图里，城与树都退化成 1 格的点：房子/树原色命中像素数 ÷ 16 ≈ 连通块数（每块正好 4×4） |
| **G62** | **点与图标不入调色盘** | 代码断言精灵合成的 `Quantize = 0`；截图量：点的颜色是贴图主色（容差 25 命中），不是地形调色板色阶 |
| **G64** | **精灵永远摆正** | 截图：所有精灵（房子/树/城点/树点）的四边形边都平行于屏幕横竖轴，量不出斜边；代码断言 `SpriteMath.HousePlacement` 不再有朝向字段、`sprite.vsh` 不再吃相机朝向 uniform；转身为 0 再截一张 `sprites-upright-1.png` 对照 |
| **G63** | **森林不空** | 全盘俯瞰截图：森林区（`sprites-overview-1.png` 的林地）必须有树点，不许因为「太小不画」变成空地 |

---

## 八、截图（人工看，只存盘不许 Read 回看）

`docs/debug_shots/` 下：

- `sprites-overview-1.png` 高空俯瞰全盘（**DOT 档**）：城与树都是一个点，画面里找不到任意尺寸的小块，地图只有地形
- `sprites-dot-mid-1.png` **PILE 档**：拉近到城能看出「一坨小房子」、森林能看出单株树，但还没到散房
- `sprites-overview-2.png` 同一座城，拉近到 SCATTER 档：一栋栋房子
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
