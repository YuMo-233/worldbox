# Item 372 · 画面质感大升级：调研与可执行方案

> 状态：调研稿（未实施）　日期：2026-12-17　范围：**只出文档，不改 src / 不改 build / 不跑 gradle**
> 目标：worldbox 模组（NeoForge 1.21.1，客户端视觉走 AUI 1.3.2 自绘 UI + 世界渲染粒子/着色器）的「一眼卧槽」级画面升级。
> 所有开源项目均已在 **2026-12-17（UTC）** 用 GitHub API 实查 star/许可证/最近推送，并核对 LICENSE 原文；下文数字为查询时快照。

---

## 0. 结论摘要（先看这段）

**旗舰路线（North Star）**：放弃「加几个原版粒子」的似曾相识做法，改走三条辨识度最高的路线：

1. **战斗=古代战场沙尘暴**：自定义沙尘/砂石粒子场（横向疾风 + 上涌尘柱）+ 贴地血迹 decal 随战斗向外蔓延 + 全屏暖沙色尘雾与热浪扭曲后期。目标是「漫天飞沙走石、尘土涌动、血泊在土里慢慢洇开」。
2. **建设=城市在自己长出来**：落城时地面**规划网格线浮起**→道路先铺→围墙木栅**拔地而起**（逐块生长的建造动画）→房屋沿街落位→**旗帜猎猎**（顶点动画摆动）。要的是「看着一座城从地里长出来」。
3. **城市=真中世纪棋盘**：借 **Parish–Müller《Procedural Modeling of Cities》(t-mw/citygen, MIT)** 的 L-system 主干道 + 地块细分，叠加 **watabou 中世纪城（GPL-3.0，只借鉴观感不搬代码）** 的「城墙/环路/临街房/街区填充」经验，再用 **WFC（DeBroglie/MIT 思路，Java 自实现）** 填房屋落位。产出的**只有中间数据（路网/地块/房屋落位 JSON）**，交给现有建造器摆方块——**不整体搬库、不移植整库**。

**为什么这条路不土**：路网算法选的是能出「一眼规整、真的像中世纪城」的 Parish–Müller + 城墙环路体系，而不是美国郊区网格（ProbableTrain）或大陆级散点（Azgaar）；粒子走自定义 + 后期，而不是原版 `CAMPFIRE_SIGNAL_SMOKE` 这种一眼能认出来的烟。

**分期（按「先能演示 1-2 个惊艳锚点」排序，不按工程整洁度）**：
P1 战斗沙尘+血迹蔓延 → P2 建城网格浮现+建筑拔起+旗帜 → P3 城市路网规整 → P4 全局后期质感层 → P5 综合打磨与性能门禁。

**许可证判断**：本项目现为 BSL 1.1（按记忆两周后转 GPLv3）。当前阶段**只用 MIT 算法/思路自实现**，规避即时风险；GPL-3.0 的 watabou 仅作观感参考、不搬代码。

---

## A. 独立游戏「画面质感」拆解

逐款拆「为什么一上去就惊艳」，落到可复制的机制（不是美术吹捧）。

| 游戏 | 一眼惊艳的点 | 可复制的具体手法 |
| --- | --- | --- |
| **Dorfromantik** | 手绘水彩村庄，色板极统一，放下地块「咔哒」落定 | ①全局低饱和暖色板 + 统一光照方向；②地块放下有轻微缩放回弹 + 吸附对齐；③**道路自动连成网**（相邻地块路端自动接缝）——这就是「路成网」的现成范本；④草地/田野用细密贴图噪点避免死板平色 |
| **Townscaper** | 纯色无贴图也高级，点击建筑就长出来 | ①**纯色 + 强环境光遮蔽(AO)**，靠明暗塑体积而非贴图；②点击即时生成 + 轻微弹跳缓冲动画；③水面反射 + 湿润高光；④暖色调 + 极简 UI 融进画面 |
| **Manor Lords** | 真实光照与天气，中世纪街道一眼真 | ①**体积雾 + 云影掠过地面**的动态光照；②房屋沿街规整排布、屋顶朝向随街；③烟囱炊烟 + 走动人流撑密度；④季节/天气换色板 |
| **Songs of Syx** | 超高人口密度 + 巨型建筑，拥挤的劳动感 | ①**人群密度本身就是质感**（几百个单位小点铺满街）；②大建筑的体积阴影；③地表尘土/踩踏痕迹；④低分辨率贴图靠暗角与层次取胜 |
| **RimWorld** | 简洁但很有氛围，事件有镜头感 | ①**事件镜头**：爆炸闪光、弹道拖尾、命中血花；②血迹 decal 落地后**渐隐**；③植被分高低层次打散单调；④统一暖灰调 + 阴影 |
| **Kingdom Two Crowns** | 剪影 + 视差，氛围极强 | ①**强剪影 + 前景/中景/远景多层视差**；②萤火/雪/雨粒子做空气感；③昼夜色温渐变；④金币/动作都有小粒子反馈 |
| **Foundation** | 无网格有机城，建造有生长感 | ①**道路自适应弯曲成网**、房屋贴路生成；②建造时建筑**从地基往上长**的动画；③晨昏暖光 + 长阴影 |
| **Timberborn** | 水是主角，干湿对比强 | ①真实水体流动 + 水花飞溅粒子；②湿润/干燥地面材质对比；③动物动画节奏 |

**提炼：本项目可直接用的「质感配方」（12 条，含实现路径与工作量）**

| # | 配方 | 在 MC/AUI 里的实现路径 | 工作量 |
| --- | --- | --- | --- |
| 1 | **环境颗粒层**（空气里飘的细尘/浮尘） | 一层贴屏幕的低密度 billboard 粒子，或全屏后处理撒 dust motes；跟镜头走、不跟世界走 | 小 |
| 2 | **战斗尘埃粒子场**（扬尘 + 砂石） | 自定义 `ParticleType` + `ParticleProvider`，横向速度 + 上涌 + 生命周期；在 art RT/主帧都适用 | 中 |
| 3 | **血迹贴花随战斗蔓延** | 扩展现有 `WarArtGeometry/WarArtLayer`（已有 10s 血迹），改成多帧叠加 + 半径随战斗强度扩散 + 慢衰减 | 中 |
| 4 | **建城地面网格浮现** | 落点后在地表上方画一层发光线框网格（贴地 quad，AUI 或世界几何），2 秒内淡入 | 小 |
| 5 | **建筑拔地而起动画** | 建造器已有逐块排队（`build.tickBudgetMillis`），把「已铺高度/占比」映射成方块从下往上显形 | 中 |
| 6 | **城墙/木栅生长** | 同上，对城墙段做「沿墙线从一端铺到另一端」的顺序，而不是随机 | 小 |
| 7 | **旗帜猎猎（顶点摆动）** | 自定义 shader 对旗面顶点做正弦波位移（时间 + 位置相位），已有 `SpriteShaders/FarVoxelShaders` 注册范式可套 | 中 |
| 8 | **全屏暖沙色调 + 暗角** | 扩展现有 `sandbox_post.fsh`（已能拿整帧），加色温/vignette/dust tint；无需新 PostChain 也能做 | 小 |
| 9 | **热浪扭曲 / 尘雾** | 同上后期加屏幕空间 UV 微扰（仅战斗中/炎热地形） | 中 |
| 10 | **道路自动接缝成网** | 地块/道路记录里带「端点方向」，相邻端点方向匹配则画连接段（Dorfromantik 思路） | 中 |
| 11 | **事件镜头小粒子**（命中血花/箭矢拖尾） | 复用自定义粒子，短寿命 + 重力；配合现有 BATTLE 事件触发 | 小 |
| 12 | **昼夜/天气色温渐变** | 后期层按 sim 天数插值暖冷，长阴影靠原版光照即可 | 小 |

---

## B. 战斗特效技术调研（Minecraft 1.21.1）

### B.1 渲染家底（调研时的仓库快照）

- **离屏艺术缓冲 `art`（RenderTarget）+ 自定义 core shader**：`SandboxPixelRenderer` 把远景画进低分辨率 RT，再由 `sandbox_post.fsh` 放大 + 调色板量化。已有 `sprite / sprite_dot / far_voxel / view_fade / sandbox_post` 五套 shader，全部走 `ShaderInstance` + `RegisterShadersEvent` 自编译（`SpriteShaders.java` 就是范式）。
- **战争视觉已有先例**：`WarArtGeometry` / `WarArtLayer` 已在艺术缓冲里画「战线红条 / 10 秒淡出血迹 / 行军虚线」，血迹是「3 大点 + 32 外围小点 + alpha 线性衰减」，上限 64 痕迹。这就是**贴地 decal 在本项目里的既有做法**，战斗特效可以直接在这套上扩。
- **粒子目前只用原版**：全仓库只有 `DisasterService` 调 `sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE/SNEEZE)`；**尚无自定义 `ParticleType` 注册**（`DeferredRegister` 目前只注册了 block/item/tab/entity/chunkgen）。
- **无 PostChain**：现在没有用 `ShaderManager.getPostChain` 跑多 pass 后期，但 `sandbox_post` 已经能拿到整帧，先扩它最省事。

**俯瞰效果的实现范围**：沙盒俯瞰支持默认关闭的浪缘水花、屏幕空间浮尘、世界坐标锚定的命中火花和体积光，均由着色器绘制。屏幕浮尘与命中火花不等同于下文规划的战场沙尘暴、贴地血迹蔓延或热浪扭曲。开关与门禁见[沙盒俯瞰视角画面质感调研](sandbox-view-render-quality-research.md)。

### B.2 原版粒子系统能做什么、限制在哪

- **能做**：`DeferredRegister<ParticleType>` 注册自定义粒子；`ParticleProvider` + `SpriteSet` 给客户端渲染；自定义 `ParticleOptions` 传参数（颜色/大小/速度）；`ParticleRenderType` 选混合模式；`Level.sendParticles` 服务端广播。
- **限制**：①粒子**不写深度、不吃遮挡**（半透明 billboard，穿墙可见）；②原版有每区块粒子上限与视距裁剪；③自定义粒子必须在客户端注册 provider，服务端只认 `ParticleType`；④粒子是屏幕空间的，远景正交段里尺寸/密度会失真；⑤大量粒子逐帧生成几何，**CPU/带宽**是主要瓶颈，不是 GPU。

### B.3 三条实现路线取舍（血迹 / 尘埃 / 飞沙走石）

| 效果 | 推荐实现 | 理由 |
| --- | --- | --- |
| **血迹 decal** | **扩 `WarArtLayer` 的艺术缓冲贴地几何**（不走原版粒子） | 贴地、可控衰减、能与艺术像素网格统一、已有代码；缺点是要处理深度（近景段已有免深度先例） |
| **尘埃/尘土** | **自定义 `ParticleType` billboard**（主帧）+ 少量画进艺术缓冲 | 扬尘是体积感，需要真实 3D 位置；自定义粒子能控速度场 |
| **飞沙走石** | **自定义粒子（砂石小方块贴图）+ 少量实体化碎屑** | 砂石要「有重量地下落/被风卷」；用重力 + 横向风场 |
| **全屏尘雾/热浪** | **后期 shader（扩 `sandbox_post` 或新 PostChain）** | 屏幕空间最适合做空气感、色温、扭曲 |

**关键判断**：不要只靠原版粒子（一眼能认出是 Minecraft 的烟）；要有辨识度，必须 **自定义粒子 + 艺术缓冲 decal + 全屏后期** 三层叠。

### B.4 性能约束（目标 ≥30fps）

建议预算（分档，可挂到 debug 命令行观察）：
- **后期全屏 pass**：≤2 个额外全屏 quad；`sandbox_post` 已存在，新增尘雾/热浪尽量合并进同一个 fsh，不新开 RT。
- **自定义粒子**：同屏活跃上限建议 ≤4000（战斗热点局部 ≤1500），生命周期 ≤2s，避免长寿命堆积；远段（正交）粒子密度按视野半高降档。
- **艺术缓冲 decal**：血迹痕迹上限复用现有 64（可提到 128），每帧只重建脏痕迹的几何。
- **量化门禁**：把「同屏粒子数 / 帧耗时」写进 `/worldbox debug` 读数，云端口径按 GATES 现成的 fps/帧耗时判据。

---

## C. 开源城市规划项目选型（重点）

> 查询时间 **2026-12-17 UTC**；star / 许可证 / 最近推送经 GitHub API 实查；标注 LICENSE 原文核验的另注。

### C.1 候选清单（含淘汰理由）

| 项目 | ★ | 语言 | 许可证（原文核验） | 最近推送 | 成熟度 / demo | 算法思路 | 接入难度 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| [t-mw/citygen](https://github.com/t-mw/citygen) | 251 | TypeScript | **MIT**（LICENSE 原文 MIT） | 2026-04-08 | 有在线 demo（tmwhere.com/city_generation.html） | **Parish–Müller《Procedural Modeling of Cities》**：L-system 生成主干道/环路 → 地块细分 → 建筑体块；局部道路自适应 | 低：算法清晰，**MIT 可作蓝本自实现**（TS→Java） |
| [watabou/TownGeneratorOS](https://github.com/watabou/TownGeneratorOS) | 2006 | Haxe | **GPL-3.0** | 2021-01-09 | 中世纪奇幻城 generator 源码（缺水体/选项 UI），itch 有成品 | 沃罗诺伊/畸变网格做街区 → 城墙/护城河 → 环路+径向主街 → 临街地块 → 屋顶；**观感最像中世纪城** | 高：Haxe+GPL，**只借鉴思路，不搬代码** |
| [josauder/procedural_city_generation](https://github.com/josauder/procedural_city_generation) | 599 | Python | **MPL-2.0** | 2023-01-12 | 学术级，Blender 可视化，有文档站 | **张量场(tensor field)** 生主干道(arterial) → 次级道路递归细分；自然弯曲路网 | 中：算法可读，MPL 文件级 copyleft，适合借鉴 |
| [ProbableTrain/MapGenerator](https://github.com/ProbableTrain/MapGenerator) | 1500 | TypeScript | **LGPL-3.0** | 2024-05-09 | 有在线 generator + 文档站，很活跃 | **张力松弛(parrismapping)**：先撒节点 → 边松弛找张力 → 生成**美国式网格**郊区 | 中：效果规整但**偏美国郊区网格，不像中世纪**，只作路网松弛参考 |
| [Azgaar/Fantasy-Map-Generator](https://github.com/Azgaar/Fantasy-Map-Generator) | 6300 | TypeScript | **MIT**（LICENSE 原文 MIT，API spdx 未识别） | 2026-12-16 | 超成熟 web 应用、海量用户 | 大陆级：高度图 → 文化/宗教 → 城市点(burg) + 粗路网；**是「洲/国家」尺度，不是单城街区** | 中：可拿「城市点+粗路网」数据，但做单城街区太粗 |
| [mxgmn/WaveFunctionCollapse](https://github.com/mxgmn/WaveFunctionCollapse) | 25613 | C# | **MIT**（LICENSE 原文 MIT） | 2026-10-15 | WFC 鼻祖参考实现，被 Bad North 等商用 | WFC：从样本学 N×N 模式约束，熵最低处坍塌+传播；**负责局部填充，不负责路网拓扑** | 中：算法经典，Java 已有社区实现可参考 |
| [BorisTheBrave/DeBroglie](https://github.com/BorisTheBrave/DeBroglie) | 540 | C# | **MIT** | 2025-12-21 | 成熟库、有文档站，支持**非局部约束** | WFC 库 + 额外约束（可做「道路必须连通」），适合街区/房屋落位 | 中：思想成熟，MIT 可作 Java 自实现蓝本 |
| [allison-casey/wavefunctioncollapse](https://github.com/allison-casey/wavefunctioncollapse) | 35 | Java | **无许可证**（API license=null） | 2020-11-20 | 个人 Java 版 WFC | WFC 的 Java 实现，仅作**语法/结构参考** | —：**无许可证不可直接抄**，只读思路 |
| [pvigier/Simulopolis](https://github.com/pvigier/Simulopolis) | 51 | C++ | GPL-3.0 | 2020-07-10 | 个人城市建造游戏（PCG+AI），停更 | 城市建造 PCG 综合 | 高：GPL + 停更，只借鉴 |
| [CityGenerator/CityGenerator](https://github.com/CityGenerator/CityGenerator) | 135 | Perl | **无版权声明** | 2026-07-31 | TRPG 城市设定生成器 | 文本/设定级，不是几何 | —：**排除**（无许可证 + 非几何） |

### C.2 明确推荐

**主选组合（都不整体搬库，生成中间数据交给 MC 摆方块）：**

1. **路网骨架：借 `t-mw/citygen`（MIT）的 Parish–Müller 算法自实现。** 它天生就是「主干道 + 环路 + 自适应局部街道」，出来的路网规整、有中世纪/欧洲老城的放射+环状感，而不是网格郊区。MIT 允许改编，TS 算法移植到 Java 工作量可控（核心就是 L-system + 地块细分 + 张力松弛）。
2. **中世纪观感校正：借 `watabou` 的中世纪城思路（GPL-3.0，只读不抄）。** 城墙/护城河圈定 → 环路 + 从城门放射的主街 → 街区内**临街地块**（房屋贴路、背面留院）→ 街区内部填充。这套「城墙+环路+临街房」是把「整齐」变「像中世纪」的关键，纯路网算法给不了。
3. **街区/房屋落位：借 WFC（DeBroglie/MIT 思路）做 Java 自实现。** 用「道路/房屋/空地」的 tile 约束 + 道路连通非局部约束，把地块内部填成不杂乱又有机的房屋阵列。

**为什么不是别的：**
- **不选 ProbableTrain**：效果是美式网格郊区，一眼「现代小区」，不符合「真中世纪城」；LGPL 也比 MIT 束手。
- **不选 Azgaar 做主路网**：它是大陆/国家尺度，单个城市街区太粗，拿来做「城与城之间」的宏观路网可以，做城内街道不够。
- **不选 josauder 做主**：张量场路网很自然但偏现代有机城市，中世纪城墙体系它没有；可作备用路网算法。
- **不整体移植任何库**：Haxe/C#/Python 都可能，但搬进来维护成本 + 许可证耦合都高；**「借鉴算法自己写、只产出数据」是唯一同时满足「成熟 + 协议够用 + 好接入」的路**。

### C.3 特别评估：能否只生成「路网 + 地块 + 房屋落位」中间数据

**能，而且这是本方案的核心设计。** 城市生成与方块摆放解耦：

```
// 中间数据（纯 Java record / JSON），MC 侧不关心算法怎么来的
RoadSegment { int ax, az, bx, bz; int width; RoadKind kind; }   // 主干/环路/巷道
Lot         { int[] polygon; boolean frontOnStreet; int roadId; } // 临街地块
Building    { int[] footprint; int floors; int facing; BuildingKind kind; } // facing=临街朝向
CityPlan    { int seed; int[] wallLoop; List<RoadSegment> roads; List<Lot> lots; List<Building> buildings; }
```
- **现有建造器已具备条件**：项目里已有按时间预算逐块铺方块的建造器（`build.tickBudgetMillis`、`/worldbox build flush`），只要 `CityPlan` 给到「每格放什么方块」，建造器照旧分帧铺。
- **对 MC 侧唯一新增**：一个 `CityPlanner`（纯 Java，可单测，不 import net.minecraft），输入地形+中心+种子，输出 `CityPlan`；建造器读 `CityPlan` 摆方块。
- **好处**：算法可单测（假地形跑），不依赖客户端；换算法只换 `CityPlanner`，建造器不动；WFC/路网都能单独验证。

---

## D. 旗舰视觉方案（North Star）

用文字把最终观感描绘到能脑补：

**开战那一刻**：两军相接的土坡上先扬起一层薄尘，几秒内尘柱从地面翻涌上来、砂石被横风卷着打旋飞过镜头；地面新出现一摊摊暗红血迹，随着交锋点蔓延、边缘慢慢洇进土里；全屏蒙上一层暖沙色，远处景物在热浪里轻微扭曲；破城时一簇橙黄火星炸开，城墙缺口处尘土与火星一起涌出。**不是硝烟，是古代战场那种呛人的黄土+血+铁器碰撞的厚重感。**

**落城那一刻**：一处空地上，一层发光的规划网格从中心向外浮现、把街道和地块的骨架先画出来；接着道路像被「画」上去一样一段段铺开、自动接缝成网；围墙和木栅沿着网格线**拔地而起**、从一端向另一端生长；房屋贴着街道一块块从地基往上涨，屋顶最后盖上；城头旗帜随风猎猎摆动。**看着一座城从地里长出来，而不是凭空出现。**

**俯瞰一座成熟的中世纪城**：城墙圈着城，一条主街从城门放射进来、环城一圈环路，街道两旁房屋整齐临街、背面临院，街区内部是错落但不杂乱的小屋与院落；屋顶朝向随街，远处有炊烟升起；天色随昼夜由暖转冷，云影偶尔掠过屋顶。**一眼规整，但一眼就是真的中世纪城，不是方块堆。**

---

## E. 惊艳锚点清单（8 个一截图/一演示就能镇住人的瞬间）

> 后续实施就照这张表验收；每条约定了「场景 / 看到什么 / 为什么炸」。

| # | 场景 | 看到什么 | 为什么炸 | 落地阶段 |
| --- | --- | --- | --- | --- |
| 1 | 两军交锋 3 秒 | 地面尘土翻涌成柱、砂石横飞打旋、全屏暖沙色 | 动态体积感 + 沙石飞过镜头的冲击，一眼不是原版烟 | P1 |
| 2 | 交锋点停留 | 血迹随战斗向外蔓延、边缘洇进土里、慢衰减 | 「会呼吸」的血泊，比静态贴图高一档 | P1 |
| 3 | 空地落城瞬间 | 规划网格线由内向外浮起 | 第一次让人「看懂」城市要长成什么样，仪式感 | P2 |
| 4 | 建城过程 | 围墙从一端长到另一端、房屋从地基往上冒、旗帜摆动 | 「生长动画」+ 旗帜动效，最抓眼的一镜 | P2 |
| 5 | 云台上俯瞰新城 | 放射主街 + 环城路 + 临街房，规整而不呆板 | 路网像真城，瞬间和「方块乱堆」区分开 | P3 |
| 6 | 近景飞进街道 | 房屋屋顶朝向随街、院落错落、烟囱炊烟 | 近看也经得起看，中世纪街区质感 | P3 |
| 7 | 战斗中拉远俯瞰 | 全屏尘雾 + 热浪扭曲 + 远处血迹点点 | 后期层一上，整幅画面的「电影感」直接拉满 | P4 |
| 8 | 昼夜/天气过渡 | 暖冷色温渐变、长阴影、云影掠过城市 | 氛围叙事，截图发朋友圈级 | P4/P5 |

---

## F. 分阶段实施建议（按「先做出 1-2 个惊艳锚点能演示」排序）

> 每阶段可单独派工；验收 = 云端视觉门禁（`gh workflow run visual.yml`，同机位同世界时间对照）+ GameTest（服务端数据/建造行为）。**本机禁止起 JVM。**

### P1 · 战斗沙尘 + 血迹蔓延（锚点 1、2）
- **改/新增**：新增 `client/particle/` 自定义 `ParticleType` + `ParticleProvider`（沙尘、砂石）；扩 `client/pixel/WarArtGeometry` + `WarArtLayer` 血迹为多帧蔓延；`DisasterService` 已有的 `sendParticles` 范式复用。
- **验收**：云端 visual 场景「两军交锋」出对照图，肉眼见尘柱/砂石/血迹蔓延；GameTest 断言 BATTLE 事件仍正常、战斗数值零变化（`WarBaselineUnchangedTest` 继续绿）。
- **风险**：粒子数超预算掉帧 → 先定粒子上限读数；近景血迹深度遮挡（沿用现有免深度先例并记录局限）。

### P2 · 建城网格浮现 + 建筑拔起 + 旗帜（锚点 3、4）
- **改/新增**：落点处画贴地网格线（世界几何或 AUI 覆盖）；建造器把「已铺占比」映射成从下往上显形；新增旗帜顶点摆动 shader（套 `SpriteShaders` 注册范式）。
- **验收**：云端「落城过程」逐帧截图，见网格→道路→围墙→房屋的生长顺序；GameTest 断言建造总量与 `build status` 账目一致。
- **风险**：生长动画与 `tickBudgetMillis` 的时间预算冲突 → 动画只做视觉插值、不改真实铺块节奏。

### P3 · 城市路网规整（锚点 5、6）
- **改/新增**：新增 `sim/city/CityPlanner`（纯 Java，Parish–Müller 路网 + 城墙环路 + 临街地块 + WFC 房屋落位），输出 `CityPlan`；建造器读 `CityPlan` 摆方块；单测用假地形跑。
- **验收**：GameTest 断言生成的路网连通、地块不重叠、房屋临街率；云端俯瞰截图见放射+环路+临街房。
- **风险**：算法移植工作量大 → 先只做「主街+环路+临街地块」，WFC 内部填充放 P3 后半；性能上 `CityPlanner` 离线算一次、不逐帧跑。

### P4 · 全局后期质感层（锚点 7、8）
- **改/新增**：扩 `sandbox_post.fsh`（或新 PostChain）加暖沙色/暗角/热浪 UV 微扰/昼夜色温；按 sim 天数/战斗状态驱动。
- **验收**：云端同机位「无后期 vs 有后期」对照，肉眼见色温与暗角；帧耗时读数不破 30fps 线。
- **风险**：全屏 pass 抢 GPU → 合并进单 fsh、只在必要时开；软件渲染差异设 30 分钟排查上限（见 GATES 云端已知差异条款）。

### P5 · 综合打磨与性能门禁
- **改/新增**：把各层强度统一到一份可调参数表（`--wb-color-*` token + 新视觉参数）；补 debug 读数；整体平衡。
- **验收**：8 个锚点全过一遍云端对照；fps/帧耗时/粒子数三类硬指标写进 GATES（追加在末尾、编号顺延）。
- **风险**：多层叠加互相打架（尘雾盖住血迹）→ 参数表分场景预设；本机人眼终验只留合并前一次。

---

## G. 核实说明与合规

- **许可证**：`t-mw/citygen`、`mxgmn/WaveFunctionCollapse`、`ProbableTrain/MapGenerator`、`Azgaar/Fantasy-Map-Generator` 的 API `spdx` 显示 `NOASSERTION`，但已逐个拉 `LICENSE` 原文确认为 **MIT / LGPL-3.0 / MIT**（详见 C.1 列注）；`allison-casey/wavefunctioncollapse` 与 `CityGenerator/CityGenerator` 无许可证，**不采用其代码**。
- **本项目许可证**：`LICENSE` 为 Business Source License 1.1（Licensor 郁子酱）。当前阶段只引 MIT 算法/思路，不引 GPL 代码；即便将来转 GPLv3，本方案也不强制绑 GPL 依赖。
- **数字口径**：star / 推送时间取自 GitHub API `2026-12-17 UTC` 快照，会随时间变化；引用时以链接为准。
- **本任务约束**：只写本文档，未改 `src`、未改 `build`、未跑 gradle；PR 交由监工合并，本人不自合。

## H. 参考链接

- [t-mw/citygen](https://github.com/t-mw/citygen) · [watabou/TownGeneratorOS](https://github.com/watabou/TownGeneratorOS) · [josauder/procedural_city_generation](https://github.com/josauder/procedural_city_generation)
- [ProbableTrain/MapGenerator](https://github.com/ProbableTrain/MapGenerator) · [Azgaar/Fantasy-Map-Generator](https://github.com/Azgaar/Fantasy-Map-Generator)
- [mxgmn/WaveFunctionCollapse](https://github.com/mxgmn/WaveFunctionCollapse) · [BorisTheBrave/DeBroglie](https://github.com/BorisTheBrave/DeBroglie) · [allison-casey/wavefunctioncollapse](https://github.com/allison-casey/wavefunctioncollapse)
- [pvigier/Simulopolis](https://github.com/pvigier/Simulopolis) · [CityGenerator/CityGenerator](https://github.com/CityGenerator/CityGenerator)
