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
- `test/.../CreatureRenderDisciplineTest.java`（新）：仿 `ResidentRenderDisciplineTest`。
  ① 渲染源码禁手拼几何 / 变换 / UV（同一套 FORBIDDEN 列表）；② 层↔贴图必须同源配对，
  六物种配对表逐项断言；③ 渲染器对每个层字面量必须有构建分支。
- `ci/visual/scenario/worldbox/creatures-all.sh` + `creatures-all-gate.sh`（新）：
  六物种各一张近景 + 居民近景，判据同 211 场景框架（几何，非像素差分）。

## 验收（云端，不合并 PR，等监工看图）
- `build.yml`：build + GameTest(512/1024) + archigenx-api。
- `visual.yml`（workflow_dispatch，ref 指到本分支）：`creatures-all` 场景出图，
  机位探针（视锥 / 中央区 / 距离 / 实体数）+ 日志里 `modelLayer=... texture=...` 的注册读数为证。
