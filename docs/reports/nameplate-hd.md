# 名牌文字与图标改高清（工单 nameplate-hd）

城市牌 / 军队牌上的字看着像另一种字体，根因不是字体不对（`NameplateRenderer` 一直走原版
`Font#drawInBatch`），而是它被**非整数倍**放大：牌面按牌面像素排版，再乘 `NameplateLayout.SCREEN_SCALE = 1.25`
和透视距离系数，1 个字体像素最终落到 **1.875 个屏幕像素**——汉字笔画一会儿粗 1 像素、一会儿粗 2 像素，
糊成一坨。图标同理：16×16 的 PNG 被放大到 11 牌面像素再放大。

这一单把文字与图标从世界空间搬到 **GUI 层**画（路线 A），并把手里的图标换成 72×72 高清 Twemoji。

- 工单：Orca item 113（主人 2026-12-07 评论）
- 分支：`YuMo-233/feat-nameplate-hd-tex`，PR #8（逐条改动看 PR 的提交列表与 diff）

## 渲染路线：A（屏幕层画文字与图标）

两个方案的取舍：

- **A. 屏幕层**：牌底（胶囊/矩形/描边）、头像、同盟拼图继续留在世界空间那张 billboard 上；
  文字与图标在世界画完之后，按 **GUI 像素坐标**重画在牌子的屏幕矩形里。
- **B. 留世界层但量化**：把牌面在屏幕上的尺寸对齐到整数设备像素，文字按整数倍矩阵缩放。
  B 要在透视段任意距离下都保证整数倍，就得让牌面尺寸随距离跳变（观感抖），而且要重做世界尺寸标定。

选 A 的理由：GUI 层的 `drawString` 单位就是 GUI 像素，**1 个字体像素 = 整数个 GUI 像素 = 整数个设备像素**，
和「视角被强制…」提示行（`SandboxHud#renderForcedBanner`）是同一套画法同一个量纲，天然满足 G240；
既有的遮挡（`isOccluded`；**2026-12-07 并入 #9 后已换成距离剔除**）、
避让（`NameplateLayout.avoidOverlaps`）、选中优先级（`NameplateLayout.choose`）、
透视 billboard / 正交屏幕对齐两种投影全都不用动，世界层照旧算出屏幕矩形交给上层。

代码分工：

| 文件 | 职责 |
|---|---|
| `client/ui/NameplateRenderer.java` | 世界层：底色/胶囊/描边、头像、同盟拼图、选中金圈；每帧把「这一帧画出来的牌」的屏幕矩形发给 overlay |
| `client/ui/NameplateTextLayout.java` | 版面数学（纯函数，不 import MC 类，单测直接喂数字）：GUI 像素矩形 → 设备像素版面，字号只允许整数倍 |
| `client/ui/NameplateOverlay.java` | GUI 层（`LayeredDraw.Layer`，`worldbox:nameplate_text`）：按版面画四段文字与四个图标 |

`NameplateOverlay` 在 `WorldBoxModClient` 里注册在 `SandboxHud` **之前**，所以 AUI HUD 永远盖在名牌上面。

## 字号：全部整数个设备像素

版面坐标沿用改之前的牌面像素坐标（`NAME_X=26` 那一套），所以位置观感不变；出口单位换成设备像素，
字号按「这一帧牌面一个牌面像素等于多少设备像素」算，只取整数个**设备**像素：

```
现场测得（tools/g240_text_density.py 与临时探针，guiScale=2）：一个牌面像素 = 1.25 设备像素
k = max(guiScale, min(round(牌面字号 × 1.25), 8 × guiScale))      // 至少 1 个 GUI 像素，且是整数个设备像素
```

牌面在屏幕上恒是 `148 × 1.25 = 185` **设备**像素宽（军牌 `162 × 1.25 = 202`），跟 GUI 缩放无关 ——
`NameplateLayout.baseWorldPerPixel` 按帧缓冲物理像素算，而 `ScreenBox` 用 `getGuiScaledWidth()` 投影，
所以「设备像素 / 牌面像素」恒为 `u = 1.25`。

| 文字 | 改之前（设备像素 / 字体像素） | 现在 guiScale=1 | guiScale=2（主人常用） | guiScale=3～4 | guiScale=5 |
|---|---|---|---|---|---|
| 城名（`NAME_FONT_PX=1.5` 牌面像素） | 1.5 × 1.25 = **1.875**（非整数 → 同一笔有的 1 有的 2） | 2 | **2** | 3 | 3 |
| 人口 / 兵力 / 目标城名（`BODY_FONT_PX=1.0`） | 0.8 × 1.25 = **1.0**，但字号只 0.8 牌面像素 | 1 | **2** | 2 | 1 |

读数来源：`NameplateScaleProbeTest`（临时探针，已删）在 guiScale 1/2/3/4/5 下实打印 `name=2/2/3/3/3`、
`row=1/2/2/2/1`；截图侧印证为军牌人口 even=1.00（ASCII 笔画 2 设备像素）、人口字高 14 设备像素 = 7 字体像素 × 2。

「视角被强制…」提示行是 `graphics.drawString(...)` 直接画在 GUI 像素上，guiScale=2 时 1 字体像素 = 2 设备像素，
与上面 guiScale=2 那一列**完全同款**。第二行原来的 0.8 倍非整数比例去掉，正文改用 1.0 牌面像素：
牌面坐标里只大 25%，但屏幕上从 1.0 变成 2 设备像素/字体像素（大了一倍）—— 改之前那个 1.0 是
「0.8 牌面像素 × 非整数 1.25」凑出来的，字高只有 7 个字体像素 × 1 设备像素。

城名与正文在 guiScale ≥2 时**同档**（都 1 个 GUI 像素）；`CONTEXT.md` 与历史门禁 G126 里「城名比人口/兵力
数字大一档」只对 GUI 缩放 1 成立。观感上城名仍显大一档，那是汉字字形本身更高（9 vs 7 字体像素行盒），不是字号倍数。

GUI 缩放 ≥3 时牌面在屏幕上还是 50 设备像素高，两行「至少 1 个 GUI 像素」的字要 `9 + 9` 个字体像素 × 缩放 ≥ 54
设备像素，塞不下 —— `NameplateTextLayout.layout` 按剩下的高度收一档（仍是整数个设备像素，不糊），
所以 gs=5 的正文落到 1；GUI 缩放 1/2 时这条兜底不生效，字与提示行同档。

透视远端牌面被放大时字号跟着长（`MAX_TEXT_SCALE=8` 封顶 → 最多 16 设备像素/字体像素），实测
u 放大 2/4/8/16/32/64 倍时 `name/row = 2/2、4/3、8/5、15/10、16/16、16/16`，全部整数。

上面这条竖向兜底只动 GUI 缩放 ≥3：guiScale=1/2 时算出来的字号本来就在牌内，与加兜底之前**逐像素相同**，
所以 G240–G244 那批 guiScale=2 的截图读数不用重拍。

### 取证工具（G240–G244 复现路径）

| 工具 | 干什么 |
|---|---|
| `tools/g240_shots.sh` | 全套验收截图（透视 on/off / 正交 on/off 带提示行 / 选中三态 / 远景精灵），写到 `docs/debug_shots/nameplate-hd/`；开头统一冻结世界（spectator、关昼夜与天气、固定时间） |
| `tools/g240_aim.py` | 给相机与目标格算 yaw/pitch 并 `/tp`，机位可复现 |
| `tools/g240_plate_boxes.py` | labels on/off 两张图做差集、连通块就是牌子屏幕矩形（先前按暗度找牌的做法会漏牌，已删） |
| `tools/g240_text_lines.py` | 按 y 聚行切出每行文字的行框（字高、亮像素、笔画游程直方图），喂取样框 |
| `tools/g240_text_density.py` | G240 主判据：汉字段「与提示行同签名」（笔画游程众数相同 + 字高差 ≤3）、ASCII/数字段「偶游程占比 ≥0.85」，退出码 0/1 |
| `tools/g240_text_density_selftest.py` | 判据自检：合成 2.000× / 3.000× 必须 PASS、1.875× / 1.500× 必须 FAIL |
| `tools/g241_segments.py` | G241：每段墨迹外框非空、字高 12..24、完全在牌内、两两不相交 |
| `tools/g242_icon_assets.py` | G242：量图标源资产（边长 ≥64、mcmeta `blur=true`、颜色数 ≥10、alpha 档 ≥4、半透明占比 ≥0.003）；`--expect-fail` 反向验证旧 16×16 全部不达标 |
| `tools/g242_icon_detail.py` | 早期截图内图标量测，牌底半透明串色导致无区分力，**不再作 G242 主判据**，仅留作目视参考 |
| `tools/g243_behavior.py` | G243：金圈随选中走（选中图 ≥30 金且 ≥3× 无选中图）+ 解析日志里的避让/遮挡帧数 |
| `tools/g244_sprite_run.py` | G244：远景截图同色横向游程众数必须是 4（精灵 1 像素放大成 4 设备像素） |
| `tools/g240_banner.py` | 从截图里自动切出「视角被强制」横幅的汉字基准框（按 GUI 像素找 20 px 高的文字带、再按空列切 UI 块取中间那块），`--banner-only` 供拍前断言用：横幅不在场就 exit 1，`tools/g240_shots.sh` 据此 exit 4、一张正式图都不发 |
| `tools/g245_plate_survival.py` | G245：只吃渲染器自己的「名牌诊断」行，`--near` / `--far` / `--parity` 三档判距离剔除有没有误伤近处牌 |
| `tools/g246_sweep_shots.sh` | G246：距离扫描驱动，50/120/300/600/900/1280 六档各拍名牌开/关两张，相机沿固定视线方向（`UDIR`）后退 |
| `tools/g246_sweep_read.py` | G246 读数表：每档牌宽×高、`u = 320/d`、字高、笔画众数、墨迹，按「字高 ≥8 设备像素且墨迹 ≥20」判读得出 |
| `tools/g167_plate_shape.py` | 复用旧工具判胶囊 / 矩形（正交军牌 `top_ratio=0.733` 判 CAPSULE）；新增 `--expect "CAPSULE:1,RECTANGLE:2"` 显式声明形状计数，透视段两块军牌用 `--expect "CAPSULE:2"` |

## 图标：高清 Twemoji

名牌的 `population` / `troops` / `target` / `crown`，以及 AUI HUD 的 16 个图标，全部换成
**Twemoji 72×72 PNG**（`jdecked/twemoji` 的 `assets/72x72/<码位>.png`），每张配一份 `.png.mcmeta`：

```json
{ "texture": { "blur": true } }
```

`SimpleTexture` 读 `TextureMetadataSection` → 上传时 `blur=true` → 采样走线性过滤，
高清大图缩到 14–28 设备像素是清晰的（不再是 16×16 块状放大）。AUI 侧同步去掉
`hud.css` 里 `.wb-ico` 的 `image-rendering: pixelated`，`HudResources.UI_VERSION` 4→5 触发运行时重拷。

| 图标 | 码位 | 备注 |
|---|---|---|
| ally | 1f91d | 握手（原来是两个环） |
| army | 1f6a9 | 红旗 |
| city | 1f3d9 | 城市天际线 |
| clock | 1f552 | 钟面 |
| crown | 1f451 | 王冠 |
| day | 2600 | 太阳 |
| food | 1f33e | 麦穗 |
| happiness | 1f60a | 笑脸 |
| population | 1f465 | 两个人 |
| speed | 231b | 沙漏 |
| target | 27a1 | 右箭头 |
| tech | 1f52c | 显微镜（语义最接近「科技」） |
| territory | 1f5fa | 地图 |
| tier | 2b50 | 星 |
| troops | 2694 | 交叉双剑 |
| walls | 1f9f1 | 砖墙 |

**版权**：Twemoji 图形是 CC-BY 4.0（© Twitter, Inc and other contributors，现由 jdecked 维护），
与仓库里原有的署名方式一致：图标是原图 PNG 的**未修改**拷贝，只做缩放绘制。

**地图上的像素精灵没动**：`assets/worldbox/textures/sprites/*.png`（castle/house/tree）与
`FarSpriteRenderer` 的像素网格原样保留（G244）。

## 改了的常量

- `NameplateTextLayout`：`NAME_FONT_PX=1.5`（不变）、`BODY_FONT_PX=1.0`（第二行原来 0.8）、`EDGE_MARGIN=4`、
  `GAP=3`、`MAX_TEXT_SCALE=8`、`GLYPH_LINE_PX=9`。
- 图标不再乘 tint：旧代码给人口图标乘 `0xFF9FD4FF`（淡蓝）、兵力图标乘 `0xFFEDEDED`（灰白），
  那是给单色点阵图染色的做法；高清 Twemoji 自带配色，再染会变成一块蓝糊，故按原色画。
- 军牌（胶囊）改用自身宽度 `162` 排版（旧代码两行文字一律按城牌 `148` 居中算，军牌右边会差 7 牌面像素）；
  位置差异只有几个设备像素，肉眼是「更居中」而不是「挪了位置」。
- 新增 `NameplateTextLayout.snap()`：文字与图标的左上角对齐到 GUI 像素整数倍。`pose` 的单位是 GUI 像素，
  只有落在网格上字形的每条边才落在整数设备像素上；差半个设备像素时最近邻过滤会把同一笔的竖线画成
  2/3 像素混着，正是本工单要消灭的现象。
- 字号口径从「GUI 像素整数倍」改成「设备像素整数倍」：`textDevicePixels = max(guiScale, min(round(牌面字号 × u), 8 × guiScale))`
  （旧写法的 `nameScale/rowScale` 是 GUI 像素口径，量出来比真机大一档）。另加竖向兜底：GUI 缩放 ≥3 时
  两行「至少 1 个 GUI 像素」的字要 54 设备像素而牌面只有 50，按剩余高度收一档（gs3/4 → 城名 3 / 正文 2，
  gs5 → 3 / 1），仍是整数个设备像素；GUI 缩放 1/2 不受影响。
- 牌面尺寸（`NameplateLayout.PLATE_WIDTH_PIXELS=148` / `ARMY_PLATE_WIDTH_PIXELS=162` / `SCREEN_SCALE=1.25`）
  **一个没动**——屏幕上的牌子仍是 185×50 设备像素，观感大小不变（工单 §2.3 允许 ±15%，这里不需要动）。
- `HudResources.UI_VERSION`：`"4"` → `"5"`。

## 门禁读数

完整命令与读数在 `GATES.md` 的 G240–G245（2026-12-07 起 `GATES.md` 已移出 git、只在本机维护，
见 `79a2301 GATES.md 移出 git`；本工作区的 `GATES.md` 是被忽略的本地文件）。截图在
`docs/debug_shots/nameplate-hd/`（该目录不入库）。摘要：

| 门禁 | 结论 | 关键读数 |
|---|---|---|
| G240 文字像素密度 | 通过 | 基准 = 同一张 `02-ortho.png` 里「视角被强制」横幅的汉字，由 `tools/g240_banner.py` 自动切出 `151,68,88,24`（字高 16 / 众数 1，与牌矩形零相交），再由 `--json` 的 `cjk_region` 喂给 `tools/g240_text_density.py --ref-region`，坐标无一处手填；军牌城名 高17/众数1、城牌城名A 高16/众数1、城牌城名B 高16/众数1、军牌目标 高16/众数1 全与基准同签名；军牌人口 even=1.00（1 字体像素 = 2 设备像素）；判据自检 2.000×/3.000× PASS、1.875×/1.500× FAIL |
| G241 四段不截断 | 通过 | 四块牌 14 段全 PASS，字高 14~20，全在牌内、两两不相交 |
| G242 图标高清 | 通过 | 新 16 张 72×72、颜色 14~62、alpha 档 7~20、半透明 0.0062~0.0573；旧 16 张（`--from-git 4fc3c4f^`）颜色 2~4、alpha 档恒 2、半透明恒 0，`--expect-fail` 16/16 不达标 |
| G243 行为回归 | 通过 | 正交军牌判 CAPSULE（`top_ratio=0.733`）、城牌判 RECTANGLE；金圈牌2 79 金 vs 无选中 12 金；日志 269 帧、避让移动 227 块 |
| G244 精灵层没动 | 通过 | 远景截图同色横向游程众数 4（占 0.723，4 的整数倍占 0.936）；`textures/sprites` 相对 master 零改动 |
| G245 牌没被悄悄干掉 | 工具自检通过，真机读数待重拍 | `tools/g245_plate_survival.py` 在合成日志上六种情形全判对（近处剔除 0 + 照画 / 近处被剔 → FAIL / 远处剔 3 画 2 → PASS / 远处不剔 → FAIL / 同机位 3→2 → FAIL / 无诊断行 → exit 2）；真机三档（近处 / 远处 / 同机位对拍）要等拿到槽位随 G240–G244 一起跑 |
| G246 剔除线与可读性对齐 | 工具与表格式就绪，真机读数待重拍 | `tools/g246_sweep_shots.sh` 一次拍 50/120/300/600/900/1280 六档、每档名牌开/关两张（同机位同朝向，`TARGET=(540,86,730)`、`UDIR=(0.114604,0.194836,-0.974183)`），`tools/g246_sweep_read.py` 出「距离 / 牌宽×高 / u=320/d / 字高 / 笔画众数 / 墨迹 / 判定」表；判定线 = 字高 ≥8 设备像素且墨迹 ≥20 才算读得出；合成图自检：400×108 假牌 → 字高 12「可读」、40×11 假牌 → 字高 2「读不出」、缺图行写「缺图」 |

G243 的「被挡不画」在本批机位（合并 #9 **之前**拍的）拿不到像素证据：所有日志里遮挡剔除恒 0，镜头里没有遮挡物，
当时只留了代码路径证据 —— `NameplateRenderer.java:339-342` 的遮挡 `continue` 在 `NameplateOverlay.publish`（`:365`）之前。

> **2026-12-07 rebase 后已落地**：`PR #9`（`2feb5a0`）把名牌改成「一律画最上层、不吃深度，遮挡判定换成距离剔除」，
> 本分支已 rebase 到该 master 并删掉世界层文字/图标的重复实现。上面那段「遮挡 `continue`」的代码路径
> **已不存在**（`isOccluded` 随 #9 删除、不恢复），G243 的遮挡读数随之作废，其余判据（胶囊形状 / 矩形形状 /
> 金圈随选中走 / 避让移动）重新拍图后照跑。文字层不受影响：`NameplateOverlay` 只消费 `draw()` 里 `chosen` 的结果。

## #9 原常量与合并后口径（2026-12-07）

`PR #9` 引入的距离剔除门槛是 `NameplateLayout.MIN_READABLE_SCREEN_SCALE = 6 / (9 × 0.8) ≈ 0.833`，
由 `FONT_HEIGHT_PIXELS`、`ROW2_TEXT_SCALE`（世界层 0.8 倍小字）、`MIN_LEGIBLE_TEXT_HEIGHT_PIXELS` 三个常量推出。
这套推导**只对世界层文字成立**：本工单把文字搬到 GUI 层并用整数设备像素排版后，第二行不再是 0.8 倍（`BODY_FONT_PX = 1.0`），
「小字缩到 6 屏幕像素就糊」这个前提消失了，门槛也就失去了算法依据。

合并口径（主人拍板）：

- 距离剔除的**行为**保留：牌仍按距离剔，选中的那块永远不剔，永远画最上层；
- 门槛**只认一条线**：`NameplateTextLayout.isReadable(widthGui, heightGui, guiScale)`——
  牌面投到屏幕上小于 24×10 设备像素（`MIN_PLATE_W_DEVICE_PIXELS` / `MIN_PLATE_H_DEVICE_PIXELS`）才不画，
  与文字层 `layout()` 返回 null 是同一根线，不会有「牌不画了字还画」；
- `MIN_READABLE_SCREEN_SCALE`、`MIN_LEGIBLE_TEXT_HEIGHT_PIXELS`、`FONT_HEIGHT_PIXELS`、`ROW2_TEXT_SCALE`
  四个常量从 `NameplateLayout` 删除，别处不再写屏幕缩放常量；
- 门槛随之变宽：牌面高 40 牌面像素 → 10 设备像素对应 `scale = 0.25`，透视段（`scale = 320/d`）到 **1280 格**才剔，
  比原来的 384 格宽松，牌更不会被提前抹掉。等价断言在
  `NameplateLayoutTest.readableFloorIsLayoutLineAndKeepsG168Camera()` 与
  `NameplateTextLayoutTest.readableLineMatchesLayoutNullExactly()`（`isReadable` ↔ `layout() == null` 逐尺寸逐缩放对齐）。
- G245 专门证明「牌没被悄悄干掉」：近处 `距离剔除 = 0`、远处 `距离剔除 ≥ 1` 且 `本帧画 ≥ 1`、同机位牌数不比基线少。

并入边界：本分支随后又并入 master `7aff40c`（PR #20 + 视觉流水线 `ci/visual/` + `docs/adr/0021`）。
`CONTEXT.md` 的「名牌」词条取 master 的距离剔除表述，把「字号按整数个设备像素取」并进同屏那行、
阈值改写成本口径的 24×10；`docs/adr/0021-nameplate-always-on-top.md` 补一段「2026-12-07 口径合并」，
说明 `MIN_READABLE_SCREEN_SCALE` 已删、别再把原文那段 384 格推导当现行门槛。

### 截图（`docs/debug_shots/nameplate-hd/`，854×480，仅存盘不入库）

| 文件 | 内容 |
|---|---|
| `01-perspective.png` | 透视机位正式图（名牌全开） |
| `02-ortho.png` | 正交投影 + 「视角被强制：OVERVIEW」横幅，G240 的整数像素基准来源 |
| `_o-on.png` / `_o-off.png` | 正交俯视，名牌开 / 关（差集 = 牌矩形，G240、G241、G243 的输入） |
| `_q-on.png` / `_q-off.png` | 透视机位，名牌开 / 关（含一块选中牌的金圈） |

盘上现在只有这 6 张（2026-12-07 07:37 那轮）；`_s-army/_s-city/_s-none.png`（G243 金圈证据）、
`05-far-sprites.png`（G244 远景证据）、`_p1*`（机位标定过程图）在本轮清理时被一并删掉了，
**要复现 G243/G244 的逐张对比必须重跑 `bash tools/g240_shots.sh`**（脚本的 `_s` 段与 `05` 段会重新出这几张）。

`02-ortho.png` 与 `_o-*` / `_q-*` / `01-perspective.png` 来自 2026-12-07 07:37 那一轮：客户端由
`mcadb launch` 起在 worktree 的 `run/` 下，进存档后 `/execute as @a run worldbox enter` 进沙盘维度
（不是所有世界都在沙盘维度里；`ViewStateClient` 在非沙盘维度每帧 `forget()`，会把 `forced` 一起清掉），
再用客户端命令树 `/worldbox view force overview` 强制正交。这批图是**在加 `ui hud off` 之前**拍的，
所以画面左上角有 AUI HUD 面板；横幅定位器现在先按列间隙把带内白字切成「几块 UI 文字」
（`UI_GAP=24`：横幅内词间隙实测 ≤11、面板离横幅 130），只认含屏幕中心的那块，
因此 HUD 开或关都能切准横幅，G240 在这张图上照样复现（`tools/g240_shots.sh` 里的 `ui hud off`
留着是为了减少无关白字，不是判据的前提）。
`tools/g240_shots.sh` 已把这一整套（进世界探测、force 生效断言、冻结时间天气、机位、出图序列）固化，
拿到槽位 `bash tools/g240_shots.sh` 一条命令复现。

## 已知限制

- **`/worldbox view force` 只能走客户端命令树**。用服务端口子（`mcadb call mc.runCommand`）发
  `worldbox view force overview` 时 Brigadier 只在服务端报 `unknown/incomplete`（日志留 `<--[HERE]`），
  客户端 `ViewState.forced()` 保持 null：横幅不画、投影不切，于是「正交段」其实还是俯视透视，
  G240 的整数基准会找不到横幅、退回拿名牌跟自己比（2026-12-07 因此被打回过一次）。
  脚本现在只认 `mcadb call client.command` 返回的 `executed:"client"`，并从 `run/logs/latest.log`
  断言 `force=overview` 与 `投影 ORTHO weight=1.00` 两行（`ViewCommands.info()` 打的），缺一条就停拍。
  `ViewCommands.force()` 本身只发聊天栏成功提示、不写 LOGGER，所以日志证据要靠 `view info`。
- 文字在 GUI 层画，天然压在世界画面之上；牌底被地形挡住一角时，字仍可能完整可见——
  整块牌被挡（`isOccluded`）时字一起不画，这是工单允许的路线 A 行为。
  **（待新基线：2026-12-07 起名牌要改成不吃深度、遮挡改距离剔除，本条随时可能变，别引用成结论）**
- 贴脸（牌面缩到 24×10 设备像素以下）时 `NameplateTextLayout.layout` 返回 null，不画字，
  避免字比牌还大糊成一团。
- **已知边界：牌宽 ≥160 设备像素才保证 2 设备像素/字体像素。** `NameplateTextLayout.java:170-171`
  的两行 `Math.min` 按 `row2YSnap - nameYSnap` 与 `bottom - row2YSnap` 卡竖向密度，
  牌一矮（透视远处）第二行就被压到 1 设备像素/字体像素，ASCII 墨迹只剩 7~11 设备像素。
  这是版面数学的边界，不是为过门禁设的门槛；`tools/g240_shots.sh` 的拍前断言要求每块牌
  ≥160 设备像素，只是为了让 G241 的 12..24 字高判据在这批证据图上成立 ——
  牌更小的机位得另立判据（按牌宽推出期望字高），不能拿 12..24 硬套。
- **拍图前必须关事件日志与选中面板**：`SandboxHud.onClientTick` 无条件每 tick 调 `EventLogPanel.tick()`，
  `EventLogPanel.ensureDocument()`（`EventLogPanel.java:126`）在 `doc == null || !doc.isActive()` 时每 tick
  `Document.create(PATH)`，堆会一路涨到 `OutOfMemoryError: Java heap space` 把客户端踢出世界
  （2026-12-07 18:54 实测，任何视觉线约 8 分钟必掉）。这是 master 既有缺陷，与本单无关；
  `tools/g240_shots.sh` / `tools/g246_sweep_shots.sh` 进沙盘后都先发 `/worldbox log off` 与
  `/worldbox ui panel off`，收尾再打开。
- **mcgate 空闲回收会连客户端一起停**：visual 槽按 `idle-min=3` 判（180 秒没有 API 请求即回收），
  `--idle-min` 参数压不住。所以拍照必须一条会话连着跑完（命令与截图本身就是保活），
  中途停手超过三分钟会看到「客户端自己消失」。槽释放要带 `--kind visual`。
- CI 的 GameTest 里 `cityPlateRefreshStepStaysWithinBudget`（`CityPlateGameTest.java:312`，G46-4 服务端
  地坪增量刷新的性能预算）偶发红：冷 JVM 第一次处理读到 26 ms，超过 10 ms 预算，rerun 即绿。
  该用例走服务端 `CityPlateRefresher`，与本单的客户端渲染改动无关，属既有 flaky。
