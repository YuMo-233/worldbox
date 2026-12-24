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

## 四次返工：取景系统性朝天，改 A/B 差分（commit 6c5a89d63）

监工亲看上批 8 张图，结论是「画面全是天空+云+HUD 面板，没有任何生物/居民模型」——
相机 pitch 符号写反（`-pitch`，而 MC 里正 pitch 才是往下），实体进了世界但不在视锥里。
旧门禁的非黑比例与距离读数都证不了「真身被画进画面」（天空+云的非黑也高、相机朝天时
实体离玩家再近也不进画面），故判据框架整个收紧。

判据收紧（只收不放）：

1. **pitch 修正**：`tp @s ~$back ~$up ~ 90 $pitch`（去掉负号），pitch=atan2(up+1.62-aim_up,back) 向下。
2. **A/B 三连拍**：每个目标拍同机位三张 `<name>-on.png`（真身在）、`<name>-on-dup.png`（隔 3 秒
   连拍，量噪声底）、`<name>-off.png`（移除该目标）。三张之间相机一步都不动（新增 `raw_shot`
   只拍不动机位），所以 A 与 B 的差分像素就是这批真身实际落在屏幕上的投影。
3. **像素级判据**（`creatures-all-gate.sh` + 新工具 `entity_mask.py`，numpy+PIL）：
   - 三张都非黑 ≥0.99；
   - 差分占比 d = frac(on, off) ≥ 0.02 且 ≥ 3×frac(on, dup)（差分压过连拍噪声）；
   - 差分掩膜质心 |cu−0.5|≤0.30、|cv−0.5|≤0.30（真身落在画面中央）；
   - 中央 50% 框内含差异像素 ≥25%（不是只在边上晃了一下）；
   - 保留原几何判据：frustum yes、相机到实体实测距离（生物 ≤8、居民近景 ≤7）、64 格内实体数 ≥1。
4. **移除手法分两类**：生物真身只在 `sim tick` 时生成、服务端 tick 不补生成，
   直接 `kill @e[type=worldbox:<物种>_creature]`（确定性）；居民真身由服务端 tick 每 20 tick
   补生成，杀了会立刻补回，故 `/tick freeze` 冻住服务端再把居民整体挪到相机背后
   （yaw 90 朝 −X，+200X 在玩家背后），实测 `count_near` 归零才拍 B，最后 `/tick unfreeze` 还原。

云端读数（待跑完补）。
## 五轮返工：门禁读错键 + 全帧噪声底太高（commit 95d9672 / 64e2982）

visual run 51664540792（commit c6d94e81）判红，逐条核对根因并全部收紧修掉：

### 1. 门禁读错键 —— 永远读空必假红
场景改成 A/dup/B 三连拍后，读数键从 `creature_<sp>_frustum` 变成
`creature_<sp>_close_on_frustum`（多了 `_on_`），但门禁的 key 还按老写法取
`${key}_frustum`（= `creature_sheep_close_frustum`），六物种 + 两位居民的
「相机视锥读数缺失」全是从这里来的假红。门禁改成读 `${key}_on_frustum`。
（本地用 .art8 的 PNG 复跑新门禁，5/6 生物读数全对，证实这就是根因。）

### 2. 全帧差分噪声底太高 —— 收进中央 70% 框（判据收紧）
「在/不在」对用的是同机位三连拍：A（真身在）/ dup（隔 3 秒连拍，量噪声底）/ B（杀光）。
但画面是动态场景（云漂移、草动、生物自己走动），全帧差分把云和草也算进去，
噪声底实测 0.077–0.126，与「真身消失」的信号只差 1.4 倍，门禁不可靠。
`entity_mask.py` 加 `--window y0,y1,x0,x1`（坐标是整图比例），把统计限制在
中央框（实测用 0.15,0.80,0.15,0.85，即中央 70%×70%）；云在画面上部、HUD 在边角，
都不进框，噪声底掉到 0–0.010，与信号拉开 6.8–54192 倍（sheep 54192、wolf 52、
bandit 84、locust 9.9、rat 6.8），且窗口质心居中（cu_w 0.455–0.523、cv_w 0.355–0.635）。
门禁判据相应换成 `frac_w ≥ 0.02`、`frac_w ≥ 3×noise_w`、`|cu_w−0.5| ≤ 0.25`、
`|cv_w−0.5| ≤ 0.25`。

### 3. 生物/居民自己走动 —— 冻结后再拍 dup（判据收紧）
野猪这类大个子会在连拍的 3 秒里自己走开：on/dup 差分量的不是噪声底而是「它挪了位」，
实测野猪噪声底 0.0208（diff 只有 0.0318，区分度掉到 1.5 倍）。
居民更甚，64 个会在 3 秒里散开，噪声底 0.087–0.10，跟「移走」的信号（0.15）
区分不开。
改法：拍完 A 立刻 `/tick freeze` 冻住服务端 tick 再拍 dup，dup 与 A 之间只剩
客户端异步动画（云、草）的差，那才是真噪声底；拍完 B 再 `/tick unfreeze`。
生物每轮结束解冻，下一轮 `sim tick 1` spawn 不受影响；
居民另有一处相位坑：移走重试若冻在 20 的倍数，扫描每 tick 都跑，挪走的人立刻
被补回，off 帧清不空 → 差分与噪声同量级。改成解冻 sleep 1.5（30 tick ≡ 10 mod 20）
必然偏移相位，再冻一次就落到「不补生成」相位。

### 4. 野猪锚定黑带 —— 抬升机位
boar-on 首试黑带 3 次全失败、缺图。`entity_shot` 的锚定重试原是「同高度重拍」——
确定性无效。改成每重试一轮把机位整体抬高 0.9 格、pitch 按新高度重算，
才可能真正越过地形。

## 证据口径声明

- **判据收紧、不放松**：差分阈值 12→25、统计收进中央 70% 框、噪声倍率 3×、
  质心容差 0.25、距离上限不变（生物 8 / 居民 7）、非黑 ≥0.99、视锥必须 yes。
- **看门狗假红**：build 51659152112 的 game-test 失败是城/archigenx 游戏测试，
  与本轮只改 `ci/visual` 脚本无关（game-test 不跑 ci/visual），同 commit 在 51655601940 通过；
  判定为环境 flaky，不是回归。
- **本机不能看图的说明**：本执行环境 read_image 返回 base64、harness 不做视觉分析，
  绝不能声称「看过了」；最终「无镂空/无缺体块」由郁酱亲眼看图贴票。
  本报告的云端读数是 gate 的像素级判据（非黑比例、中央差分占比、噪声底、窗口质心、
  相机到实体实测距离、64 格内实体数、相机视锥），是「真身确实画进画面中央」的硬证据。

## 第六轮：dup 要冻、off 必须解冻（本轮真因）

### 5. 冻着拍 off 拿到残帧，差分塌方（真 bug）
`/tick freeze` 只冻服务端 tick，**实体移除（kill / 挪走居民）的同步包要等解冻才发出**。
上一轮把 freeze 一直拉到 off 之前，导致 off 截图是**还没更新的残帧——生物/居民仍在画面里**，
于是 A 与 B 几乎重合、差分塌陷：

- 狼：全帧 frac `0.069 → 0.0089`（塌 3 倍），窗口 `frac_w 0.029 → 0.0089`，
  狼 off 与 on 逐像素同（残帧），非黑 0.99 但差分不可用，判 RED。
- 兔：on / off 字节完全相同（同一个残帧），非黑掉到 0.9595 被非黑门拦下。

**改法**：拍 dup 时冻结（把噪声底压到客户端异步动画），**拍 off 前先 `/tick unfreeze`**，
生物与居民一致；dup 与冻结之间不再 `sleep 1`（间隙压到 0）；每轮结束仍 `/tick unfreeze`，
保证下一轮 `sim creatures spawn` + `sim tick 1` 能生成。居民保留解冻 `sleep 1.5`（≡10 mod 20）换相位。

### 6. 最终云端读数（全绿）

**visual run 51669849157**（commit `2744214ee`，scene=`worldbox/creatures-all`，
gate=`ci/visual/scenario/worldbox/creatures-all-gate.sh`）——**判决 GREEN**：

| 目标 | 非黑 | 中央差分 | 噪声底 | 差分/噪声 | 窗口质心 | 距离 | 实体数 |
|---|---|---|---|---|---|---|---|
| sheep-close | 0.994387 | 0.05518 | 0.0 | ∞ | (0.501,0.4666) | 5 | 2 |
| wolf-close | 0.994387 | 0.029372 | 0.006276 | 4.7× | (0.4958,0.4291) | 5 | 1 |
| bandit-close | 0.994128 | 0.032116 | 0.005304 | 6.1× | (0.4978,0.39) | 5 | 2 |
| locust-close | 0.992037 | 0.062079 | 0.00816 | 7.6× | (0.5692,0.3117) | 3 | 2 |
| rat-close | 0.991357 | 0.079581 | 0.007785 | 10.2× | (0.4257,0.4275) | 3 | 2 |
| boar-close | 0.992152 | 0.034779 | 0.00844 | 4.1× | (0.5335,0.3649) | 5 | 2 |
| humans-wide | 0.993411 | 0.127384 | 0.010152 | 12.6× | (0.5232,0.5702) | 4 | 64 |
| humans-close | 0.992889 | 0.129225 | 0.029399 | 4.4× | (0.5311,0.4012) | 7 | 64 |

8/8 全 `[OK]`：6 物种 + 居民宽/近全过，差分/噪声全部 ≥3×，窗口质心居中，非黑 ≥0.99。

**build run 51671485745**（commit `2744214ee`）——**SUCCESS**，
7 个 job 全绿：build / game-test(sandbox=512) / perf-bench / pre-baking 一致性 / ArchiGenX javap / 离线烘焙。

### 7. 看门狗/并发假红复核
- `2744214ee` 首次派发的 build（51669175963）game-test「1 required tests failed」是 flaky：
  该 commit 只改 `ci/visual/scenario/worldbox/creatures-all.sh`，不含任何 Java/game-test 代码，
  game-test 根本不跑 ci/visual；重派后 51671485745 同 commit 全绿。
- 并发 push 会把在跑的 Build 取消（51666599918 / 51664546045 / 51666438996 均 cancelled），
  属共享分支的调度现象，不是回归。

### 8. 最终证据口径（同上，重申）
- 判据收紧不放松：差分阈值 12→25、统计收进中央 70% 框、噪声倍率 3×、
  质心容差 0.25、距离上限不变（生物 8 / 居民 7）、非黑 ≥0.99、视锥必须 yes。
- 本环境不做视觉判定，「无镂空/无缺体块」由郁酱亲眼看图贴票；
  以上读数是「真身确实画进画面中央且被干净移除」的像素级硬证据。

## 第七轮：冻住再拍 on/dup（把实体自身动画从噪声底里摘掉）

### 1. 症状与定位
548tex 在 rebase 到 main（含 546 修复，commit `9f2fd1b1f`）后，visual `51672277525` 判决 RED：
`creature-boar-close` 中央差分 0.031069 压不过噪声底 0.014125（只有 2.2×，判据要 3×），
`humans-close` 0.129757 / 0.051185（2.5×）。
逐张差分定位：噪声的包围盒**正好落在实体自身区域内**（不是云、也不是草），
说明 on/dup 之间差分里混进了「真身挪了位」。旧写法是 `entity_shot`（on）拍完才 `/tick freeze` 拍 dup，
on→冻之间约 1 秒服务端仍在跑，真身自己走了一段、还换了摆腿相位，dup 拿到的是冻结后的新位/新相位，
on 拿到的是 1 秒前的位置/相位，两者自然对不上。

### 2. 改法（判据一字未动）
把 `/tick freeze` 提到 `entity_shot`（on）**之前**，冻结后 `sleep 2` 让客户端把插值收敛到冻结位，
再拍 on 与 dup——两张落在同一帧世界状态，差分只剩客户端异步动画（云、草），即真噪声底；
off 仍解冻后拍（dup 要冻、off 必须解冻的旧坑不变）。生物循环与居民 `humans_pair` 一致。

### 3. 云端读数（全绿）
**visual run 51677485777**（commit `cf9995247`，scene=`worldbox/creatures-all`，
gate=`ci/visual/scenario/worldbox/creatures-all-gate.sh`）——**判决 GREEN**：

| 目标 | 非黑 | 中央差分 | 噪声底 | 窗口质心 | 距离 | 实体数 |
|---|---|---|---|---|---|---|
| sheep-close | 0.994443 | 0.036631 | 0.0 | (0.518,0.4439) | 5 | 2 |
| wolf-close | 0.994306 | 0.023241 | 0.0 | (0.5029,0.4381) | 5 | 2 |
| bandit-close | 0.993811 | 0.033458 | 0.0 | (0.5419,0.4054) | 5 | 2 |
| locust-close | 0.991352 | 0.035192 | 0.0 | (0.5614,0.3452) | 3 | 2 |
| rat-close | 0.991389 | 0.077938 | 0.0 | (0.4235,0.4563) | 3 | 2 |
| boar-close | 0.992857 | 0.027885 | 0.0 | (0.5167,0.4476) | 5 | 2 |
| humans-wide | 0.992323 | 0.081272 | 0.0 | (0.3692,0.6953) | 5 | 64 |
| humans-close | 0.993265 | 0.105345 | 0.0 | (0.6077,0.3717) | 7 | 64 |

8/8 全 `[OK]`，7 张近景（6 物种 + humans-close）非空、居中、与背景显著区分；
差分全部 ≥3×噪声（噪声底压到 0.0）。

**build run 51676815265**（commit `cf9995247`）——**SUCCESS**；game-test(sandbox=512) 里
`[worldbox-gametest] PASS city_clears_trees_inside_and_restores_on_removal`，
`CreatureRenderDisciplineTest` 4 项（renderChainKeepsTheThreeAllowedJobs /
modelLayerAndTextureAreAlwaysVanillaPaired / rendererCoversEveryLayerTheProfilesUse /
renderChainHasNoHandRolledGeometry）全部 PASSED。

### 4. 证据口径（重申）
判据全部收紧、未放松：差分阈值 25、统计收进中央 70%×70% 框、噪声倍率 3×、质心容差 0.25、
距离上限不变（生物 8 / 居民 7）、非黑 ≥0.99、视锥必须 yes。本环境不做视觉判定，
「无镂空/无缺体块」由郁酱亲眼看图贴票。

PR #343 按「CI 全绿直接合」合入 main。