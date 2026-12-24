# Item 548：生物 / 动物 / 居民贴图错误（镂空洞、缺体块）

## 根因
不是自建 UV，也不是自己拼体块 —— 3D 渲染链早就是 ADR 0024 ① 档的原版
`ModelLayers` 链（居民皮影层早已删除，资产目录里也没有自建实体贴图）。
问题出在 `CreatureProfiles` 里 **模型层与贴图跨物种错配**：原版每个模型层的 UV 布局是按
它自己的那张贴图定的，层配错了贴图，UV 采样就会落到对方贴图的透明区，画面就是镂空洞 +
缺体块。三个错配物种：

| 物种 | 原配（错） | 修复后（同源配对） |
|---|---|---|
| 蝗虫 LOCUST | `sheep` 层 + chicken.png | `chicken` 层 + chicken.png |
| 鼠 RAT | `wolf` 层 + rabbit.png | `rabbit` 层 + rabbit.png |
| 野猪 BOAR | `wolf` 层 + pig.png | `pig` 层 + pig.png |

羊 / 狼 / 强盗本来就同源，居民（人类玩家皮肤 / 僵尸 / 骷髅）也无恙，未动。

## 改动
- `entity/CreatureProfiles.java`：三个物种的 `modelLayer` 改为与各自贴图同源的原版层。
- `client/render/CreatureEntityRenderers.java`：`buildModel` 新增 `chicken` / `rabbit` / `pig`
  分支；`sheep` 提为显式分支；未知层改为启动即抛，不再静默落回羊层。
- `client/render/CreatureChickenModel.java`（新）：蝗虫的薄模型壳，继承原版
  `ChickenModel<CreatureEntity>`，只开构造器 + 屏蔽绑定 `Chicken` 实体类型的动画，
  几何 / UV 全部来自原版 `ModelLayers.CHICKEN` 烘焙层。
- `client/render/CreatureRabbitModel.java`（新）：兔子的薄模型壳，继承原版
  `AgeableListModel<CreatureEntity>`，部件按名取自原版 `ModelLayers.RABBIT` 烘焙层
  （兔层部件名与四足层不同，四足构造器会在启动期抛异常，见文末补充）。
- `test/.../CreatureRenderDisciplineTest.java`（新）：仿 `ResidentRenderDisciplineTest`。
  ① 渲染源码禁手拼几何 / 变换 / UV（同一套 FORBIDDEN 列表）；② 层↔贴图必须同源配对，
  六物种配对表逐项断言；③ 渲染器对每个层字面量必须有构建分支。
- `ci/visual/scenario/worldbox/creatures-all.sh` + `creatures-all-gate.sh`（新）：
  六物种各一张近景 + 居民近景，判据同 211 场景框架（几何，非像素差分）。

## 验收（云端，不合并 PR，等监工看图）
- `build.yml`：build + GameTest(512/1024) + archigenx-api。
- `visual.yml`（workflow_dispatch，ref 指到本分支）：`creatures-all` 场景出图，
  机位探针（视锥 / 中央区 / 距离 / 实体数）+ 日志里 `modelLayer=... texture=...` 的注册读数为证。

## 补充：兔层与四足层的部件名差异（548 二次返工）

首轮修复把兔子挂到原版兔层后，云端 visual 客户端连续三次卡死在启动阶段，
日志尾是 `NoSuchElementException: Can't find part right_hind_leg`，栈顶在
`QuadrupedModel.<init>` → `CreatureQuadrupedModel.<init>` → `buildModel`。

两个事实：

1. 实体渲染器是在资源重载时被批量构造的（`EntityRenderDispatcher.onResourceManagerReload`
   → `EntityRenderers.createEntityRenderers` 遍历所有注册工厂），所以 buildModel 里任何
   一条分支抛异常，客户端都过不去启动——这不是惰性代码。
2. 原版兔层（`ModelLayers.RABBIT`）的部件名是 `right_haunch` / `right_hind_foot` 一套，
   与四足层的 `right_hind_leg` 对不上；原版四足构造器一进来就 `getChild("right_hind_leg")`。

处理：兔子改走薄子类 `CreatureRabbitModel`（`extends AgeableListModel<CreatureEntity>`），
部件全部按名取自原版烘焙层（与原版鸡模型同一个套路），几何 / UV / 位姿仍然
零自建；`headParts` / `bodyParts` 返回这些部件。其余五个层的部件名与所用模型类核对过：
sheep / wolf / pig 层部件名与四足模型匹配，chicken 层部件名与鸡模型匹配，
player 层走原版人形链，均无需改动。


## 三次返工与云端实测读数

1. **纪律测试转义假红**：`CreatureRenderDisciplineTest` 断言里 `\"` 多了一个反斜杠，
   恒不命中，game-test 假红。改回 `"layer"` 匹配后 GameTest 恢复绿。
2. **兔层部件名差异**：`ModelLayers.RABBIT` 部件名是 `right_haunch` / `right_hind_foot` 一套，
   与四足层的 `right_hind_leg` 对不上，原版四足构造器启动期即抛。处理：`CreatureRabbitModel`
   薄子类按名取自原版烘焙层（见上文补充）。
3. **视觉场景取景基建退化**：`ent_pos` 依赖 `data get` 回文本，而原版命令输出不回客户端，
   探针全部落空（main 上同样如此）。处理：场景改实体锚定——先 `tp` 玩家到实体身上，
   再按几何后退+抬高，目标由构造保证在画面中央；实体在场由 `count_near` 实测；
   锚定加重试（首帧踩在玩家下落空档）。

## 最终云端读数（commit 41ef6c63b）

`build.yml`（run 51642188189）：
- build pass；game-test (sandbox=512) pass（7 个 GameTest 全 PASSED）；
- perf-bench (ArchiGenX ONNX) pass；test-scope decision pass；
- 导出 ArchiGenX API 签名（javap）pass；离线烘焙预烘焙 pass；预烘焙门禁 pass。

`visual.yml`（run 51642183309，ref=YuMo-233/548tex，scene=worldbox/creatures-all）：
- 客户端正常启动，世界生成，`sim creatures` 逐物种 spawn 成功。
- 门禁判据（`creatures-all-gate.sh`）：**GREEN**。逐帧读数：
  - creature-sheep-close 非黑 0.990042 视锥/中央/距离 7 实体 2
  - creature-wolf-close 非黑 0.992011 视锥/中央/距离 7 实体 2
  - creature-bandit-close 非黑 0.992045 视锥/中央/距离 7 实体 2
  - creature-locust-close 非黑 0.992147 视锥/中央/距离 7 实体 1
  - creature-rat-close 非黑 0.992047 视锥/中央/距离 7 实体 2
  - creature-boar-close 非黑 0.990181 视锥/中央/距离 7 实体 2
  - humans-close 非黑 0.999761 视锥/中央/距离 7 实体 64
- 图路径（runner artifacts `visual-worldbox-1236`）：
  `worldbox/creatures-all/shots/creature-{sheep,wolf,bandit,locust,rat,boar}-close.png` 与
  `worldbox/creatures-all/shots/humans-close.png`（各 854×480）。

本地程序化核验（本环境 read_image 不做视觉分析，故以文本证据代替肉眼看图）：
每帧中心 24% 区域独色数 46–359（实体确被画出，非纯背景）、全帧独色 12714–18693；
中心与四角背景色距 73–121（实体与背景显著区分）。

说明：居民近景采用俯视 43° 取景（原水平取景在城内会带出暗建筑带导致非黑比例贴 0.99），
判据未改松，仍为 ≥0.99；居民实体在场 64 个。

PR 保持开而不合，等监工看图拍板。
