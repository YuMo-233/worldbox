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
| `tools/g245_plate_survival.py` | G245：只吃渲染器自己的「名牌诊断」行，`--near`（剔除必须 0、本帧画 ≥ `--min-drawn`）/ `--far`（至少一帧剔 ≥1 且该帧本帧画 ≥1）/ `--culled-out`（**整块不画**：本帧画恒 0 且距离剔除 ≥ `--min-culled`，监工 2026-12-08 口径）/ `--parity` 四档判距离剔除有没有误伤近处牌、远档有没有整档被悄悄干掉 |
| `tools/g246_sweep_shots.sh` | G246：距离扫描驱动，50/120/300/600/900/1280 六档各拍名牌开/关两张，相机沿固定视线方向（`UDIR`）后退；**每档读渲染器诊断**落 `diag.tsv`（距离/模式/相机/牌子/候选/画/剔除/差集块数），并自带断言：600/900/1280 必须「画 0 + 剔 ≥1」，50/120/300 必须画 ≥1，否则 `exit 8` 整批作废。每档 on 图还要过**横幅在场断言**（`g240_banner.py --banner-only`，找不到「视角被强制」横幅就 `exit 9`——证明这档真是透视段而非 auto 切正交）；远档（≥600 格）在 off 之前再钉一次 `/time set 6000` + `/weather clear`，并同状态多拍一张 `*-off2.png` 用 **`tools/g246_noise.py`** 量**冻结噪声底**（两张差集像素占比，超 `NOISE_MAX_PCT=4.0` 就 `exit 10`——差集被时间/天气/云污染） |
| `tools/g246_sweep_read.py` | G246 读数表：每档牌宽×高、`u`（**d≤256 格恒 1.25，d>256 格 320/d**）、渲染器 牌子/候选/画/剔、字高、笔画众数、墨迹；按牌种（`expect_by_kind`）判近档「牌宽 ≥160 且字高 ≥16」、远档「整块不画」，`--diag` 喂 `diag.tsv` |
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

完整命令与读数在 `GATES.md` 的 G240–G246（2026-12-07 起 `GATES.md` 已移出 git、只在本机维护，
见 `79a2301 GATES.md 移出 git`；本工作区的 `GATES.md` 是被忽略的本地文件）。截图在
`docs/debug_shots/nameplate-hd/`（该目录不入库）。摘要：

| 门禁 | 结论 | 关键读数 |
|---|---|---|
| G240 文字像素密度 | 通过 | 基准 = 同一张 `02-ortho.png` 里「视角被强制」横幅的汉字，由 `tools/g240_banner.py` 自动切出 `151,68,88,24`（字高 16 / 众数 1，与牌矩形零相交），再由 `--json` 的 `cjk_region` 喂给 `tools/g240_text_density.py --ref-region`，坐标无一处手填；五段全 PASS：军牌城名 高17/众数1、城牌城名A 高16/众数1、城牌城名B 高14/众数2、军牌目标 高16/众数1 全与基准同签名；军牌人口 even=0.97、城牌城名B even=1.00（1 字体像素 = 2 设备像素的直接证据）；判据自检 2.000×/3.000× PASS、1.875×/1.500× FAIL |
| G241 四段不截断 | 通过 | 军牌四段全 PASS（牌 `200,273,203,51`）：城名 墨迹179/框 `231,278..288,295`/字高17、人口 49/`201,304..219,322`/18、兵力 108/`222,306..244,320`/14、目标 268/`278,306..340,322`/16；总判定通过（完整、不越界、两两不相交） |
| G242 图标高清 | 通过 | 新 16 张 72×72、颜色 14~62、alpha 档 7~20、半透明 0.0062~0.0573；旧 16 张（`--from-git 4fc3c4f^`）颜色 2~4、alpha 档恒 2、半透明恒 0，`--expect-fail` 16/16 不达标 |
| G243 行为回归 | 通过 | `_o`/`_s` 同轮：军牌 (200,273) 203×51 判 CAPSULE、城牌A (456,160) 185×52 与城牌B (231,77) 185×50 判 RECTANGLE；`_s-army` 对 `_s-none` 牌1 金像素 799 vs 4（增量 795）、`_s-city` 牌2 1227 vs 72（增量 1155），三张 md5 互不相同；62 帧避让移动 97 块、丢弃 0 块；投影分布 PERSPECTIVE 49 / ORTHO 13 |
| G244 精灵层没动 | 通过 | `05-far-sprites.png` 同色横向游程 64253 条，众数 4（占 0.725，4 的整数倍占 0.931）；`textures/sprites` 相对 master 零改动 |
| G245 牌没被悄悄干掉 | 通过 | 2026-12-08 真机（`run/logs/latest.log` = 08:29–08:32 六档那轮）：`--near` 50 格 `546/94/680` 6 帧剔除 0、带牌帧本帧画最少 2 块；120 格 `554/103/611` 5 帧剔除 0、带牌帧最少 3 块；`--culled-out` 600 格 `610/128/134` 画恒 0/剔最少 3、900 格 `645/128/-164` 画 0/剔 3、1280 格 `690/128/-541` 画 0/剔 7，五步全 exit 0。`--far` 在门槛单调后不再适用（远档本帧画恒 0），由 `--culled-out` 取代。坑：`/tp` 落位途中快照空（牌子 0 块 → 剔除 0 块），逐帧取最小值会假红，现只统计带牌帧 |
| G246 剔除线与可读性对齐 | 通过 | 六档 12 张 2026-12-08 08:30–08:32 重拍在 160 门槛上（`EXIT-sweep=0`）：50 牌宽217×62/字高18/众数2/墨迹774 可读（画 2 剔 0）、120 195×54/18/2/717 可读（画 3 剔 0）、300 199×54/18/1/322 可读（画 1 剔 2）、600/900/1280 渲染器画 0 且剔 3/3/7 → 整块不画。`g246_sweep_read.py` exit 0、violations 空；**最后一个还画牌的距离 = 300 格、最后一个还能读出字的距离 = 300 格**（两列分开看，见下节「两个距离」）。11:53–11:56 复跑补证：六档 on 图横幅全在场（透视段钉住），远档冻结噪声底 600/900/1280 = 1.43%/1.27%/0.55%（阈值 4%，max_channel 42/47/47），结论仍是 300/300 格 |

G243 的「被挡不画」已经随 #9 删除（`isOccluded` 删除、遮挡 `continue` 不再存在），
本批机位距离剔除也恒 0（近处没有该剔的牌），这一条没有像素证据 —— 现在只剩
「距离剔除不误伤近处牌」由 G245 管。文字层不受影响：`NameplateOverlay` 只消费 `draw()` 里 `chosen` 的结果。

> **2026-12-07 rebase 后已落地**：`PR #9`（`2feb5a0`）把名牌改成「一律画最上层、不吃深度，遮挡判定换成距离剔除」，
> 本分支已 rebase 到该 master 并删掉世界层文字/图标的重复实现。上面那段「遮挡 `continue`」的代码路径
> **已不存在**（`isOccluded` 随 #9 删除、不恢复）。

## #9 原常量与合并后口径（2026-12-07）

`PR #9` 引入的距离剔除门槛是 `NameplateLayout.MIN_READABLE_SCREEN_SCALE = 6 / (9 × 0.8) ≈ 0.833`，
由 `FONT_HEIGHT_PIXELS`、`ROW2_TEXT_SCALE`（世界层 0.8 倍小字）、`MIN_LEGIBLE_TEXT_HEIGHT_PIXELS` 三个常量推出。
这套推导**只对世界层文字成立**：本工单把文字搬到 GUI 层并用整数设备像素排版后，第二行不再是 0.8 倍（`BODY_FONT_PX = 1.0`），
「小字缩到 6 屏幕像素就糊」这个前提消失了，门槛也就失去了算法依据。

合并口径（主人拍板）：

- 距离剔除的**行为**保留：牌仍按距离剔，选中的那块永远不剔，永远画最上层；
- 门槛**只认一条线**：`NameplateTextLayout.isReadable(widthGui, heightGui, guiScale)`，
  与文字层 `layout()` 返回 null 是同一根线，不会有「牌不画了字还画」；
- `MIN_READABLE_SCREEN_SCALE`、`MIN_LEGIBLE_TEXT_HEIGHT_PIXELS`、`FONT_HEIGHT_PIXELS`、`ROW2_TEXT_SCALE`
  四个常量从 `NameplateLayout` 删除，别处不再写屏幕缩放常量；
- G245 专门证明「牌没被悄悄干掉」：近处 `距离剔除 = 0` 且带牌帧 `本帧画 ≥ 1`、
  远档（≥600 格）`本帧画 = 0` 且 `距离剔除 ≥ 1`（`--culled-out`）、同机位牌数不比基线少（`--parity`）。

并入边界：本分支随后又并入 master `7aff40c`（PR #20 + 视觉流水线 `ci/visual/` + `docs/adr/0026`），
当时把门槛按「24×10 设备像素」折算成 1280 格（牌面高 40 → 10 设备像素即 `scale = 0.25`）。

### 2026-12-08 门槛：1 个字体像素至少 2 个设备像素（监工拍板）

- `NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS` 由 24 改成 **160**（148×1.081）；
  `MIN_PLATE_H_DEVICE_PIXELS = 10` 保留为防御性下限（牌宽达标时永不触发）。`isReadable()` 本体没动。
- 理由：牌面在屏幕上再窄一点，1 个字体像素就摊不到 2 个设备像素 —— 汉字笔画塌成 1 设备像素、
  ASCII 笔画出现半像素，正是「糊成一坨」的那条线。160 是**版面边界，不是为过验收设的门槛**。
- 折算到距离（透视 `scale = 320/d`、正交恒 185 设备像素）：**城牌 ≈296 格、军牌 ≈324 格**之外不画牌。
- 实测（2026-12-08 08:30–08:32 重拍，`docs/debug_shots/nameplate-hd/sweep/` 六档 12 张，投影全 PERSPECTIVE）：
  50/120/300 三档照画且可读（牌宽 217/195/199，字高 18，笔画众数 2/2/1）；
  600/900/1280 三档渲染器诊断 **画 0 块、距离剔除 3/3/7 块**，即整块不画，不再有「画了但小」的垃圾区间。
- **两个距离必须分开看，别混成一个数**：
  - **最后一个还画牌的距离**（渲染器真的把牌画出来了）= **300 格**（实测 300 档画 1 块、剔 2 块：
    城牌 148×1.067=157.9<160 被剔、军牌 162×1.067=172.8≥160 仍画，与版面推导一致）；
    折算线仍是城牌 ≈296 格、军牌 ≈324 格（`isReadable` 牌宽 <160 就不画；d≤256 格 u 恒 1.25、d>256 格 u=320/d）。
    正交段牌宽恒 185，**永远不会触发**这条线。
  - **最后一个还能读出字的距离** = **300 格**（300 格牌宽 199×54、字高 18、笔画众数 1、墨迹 322）。
  - 两者这轮恰好都落在 300 格：**牌被画出来 ≠ 字读得清**是两条判据，160 门槛把画牌线收到 296/324 格，
    而「读得清」实测也在 300 格附近，两条线现在同一个量级（旧 24×10 门槛下画牌线在 1280 格，
    中间 600–1280 那一段就是「画了但读不出」的垃圾区间，这轮把它砍掉了）。
- sweep 图已于 2026-12-08 在 160 门槛代码上重拍（`docs/debug_shots/nameplate-hd/sweep/` 12 张，08:30–08:32），
  重拍后 600+ 三档由渲染器诊断确认「画 0 块」（G245 `--culled-out` 三档 PASS，剔除 3/3/7）；
  远档差集里仍有 2–13 块碎块，那是两张图之间世界的动画噪声（云、水、生物走动），
  不是牌——`tools/g246_sweep_read.py` 的远档判定已改为以渲染器诊断为准。
- **冻结噪声底（2026-12-08 11:53–11:56 复跑补证）**：远档 600/900/1280 在同状态多拍一张 `*-off2.png`，
  `tools/g246_noise.py` 实测 off↔off2 差集 = 5857 / 5223 / 2243 像素（**1.43% / 1.27% / 0.55%**，
  max_channel 42/47/47），全部低于 `NOISE_MAX_PCT=4.0`——差集里的碎块是云/水/生物/天数这类世界动画底噪，
  不是还在画的小牌。同轮六档 on 图全部定位到「视角被强制」横幅（证明都是透视段），
  `tools/g246_sweep_read.py` 复跑 exit 0、violations 空，两个结论仍是 **300 / 300 格**。
- 等价断言：`NameplateLayoutTest.readableFloorIsLayoutLineAndKeepsG168Camera()`
  （278 格牌宽 ≈170 > 160，那 2 块牌必须还在；正交段恒不触发）、
  `NameplateTextLayoutTest.readableLineMatchesLayoutNullExactly()`（`isReadable` ↔ `layout() == null` 逐尺寸逐缩放对齐）。
- `docs/adr/0026-nameplate-always-on-top.md` 补「2026-12-08 门槛…」引用块，`CONTEXT.md`「名牌」词条同步。

### 截图（`docs/debug_shots/nameplate-hd/`，854×480，仅存盘不入库）

| 文件 | 内容 |
|---|---|
| `01-perspective.png` | 透视机位正式图（名牌全开） |
| `02-ortho.png` | 正交投影 + 「视角被强制：OVERVIEW」横幅，G240 的整数像素基准来源 |
| `_o-on.png` / `_o-off.png` | 正交俯视，名牌开 / 关（差集 = 牌矩形，G240、G241、G243 的输入） |
| `_q-on.png` / `_q-off.png` | 透视机位，名牌开 / 关（G243 胶囊形状证据） |
| `_s-none.png` / `_s-army.png` / `_s-city.png` | 同正交机位的选中态三连（无选中 / 军牌1 / 城牌1），G243 金圈增量判据的输入 |
| `03-select-army.png` / `04-select-city.png` | 选中态正式图 |
| `05-far-sprites.png` | 远景像素精灵证据（G244） |
| `06-hud.png` | AUI HUD 打开时的图标证据（G242） |
| `sweep/50|120|300-{on,off}.png`、`sweep/600|900|1280-{on,off,off2}.png` | 距离扫描六档，每档名牌开/关两张；远档（≥600 格）多一张同状态 `off2`，用来量冻结噪声底（G246） |

盘上这批 `01`~`06`、`_o-*`、`_q-*`、`_s-*` 是 2026-12-08 00:07–00:11 那一轮拍的（`bash tools/g240_shots.sh` 十张），
854×480、GUI 缩放 2；`_q` 段机位 `(480,120,600)→(540,86,760)` 判 `{'CAPSULE':1,'RECTANGLE':2}`、牌宽 219/197/187，
`_o` 段 `force=overview` + `ORTHO weight=1.00` 双断言通过、牌宽 203/185/185（均 ≥160）、横幅汉字 `151,68,80,24`
（字高 16、众数 1）。牌矩形在 `.tmp-hd/o_boxes.txt`：
`x=200 y=273 w=203 h=51`（军牌胶囊）/ `x=456 y=160 w=185 h=52` / `x=231 y=77 w=185 h=50`。
`sweep/` 十二张是 2026-12-08 08:30–08:32 在 160 门槛代码上重拍的那轮（G246 真机读数）；
`600/900/1280-off2.png` 三张是 11:53–11:56 复跑轮补拍的冻结噪声底对照图。
主图那轮（00:07）早于 160 门槛合入，但那轮文字层是同一版，且正交段牌宽 185 设备像素
**本来就高于 24 与 160 两条宽度线**，G240–G244 的四组读数不受门槛改动影响。

`02-ortho.png` 与 `_o-*` 来自 2026-12-08 00:08 那轮（同一版文字层）：客户端由 `mcadb launch` 起在 worktree 的 `run/` 下，
进存档后 `/execute as @a run worldbox enter` 进沙盘维度（不是所有世界都在沙盘维度里；`ViewStateClient` 在非沙盘维度
每帧 `forget()`，会把 `forced` 一起清掉），再用客户端命令树 `/worldbox view force overview` 强制正交。
`tools/g240_shots.sh` 已把这一整套（进世界探测、force 生效断言、冻结时间天气、机位、出图序列）固化，拿到槽位一条命令复现。

## 已知限制

- **`/worldbox view force` 只能走客户端命令树**。用服务端口子（`mcadb call mc.runCommand`）发
  `worldbox view force overview` 时 Brigadier 只在服务端报 `unknown/incomplete`（日志留 `<--[HERE]`），
  客户端 `ViewState.forced()` 保持 null：横幅不画、投影不切，于是「正交段」其实还是俯视透视，
  G240 的整数基准会找不到横幅、退回拿名牌跟自己比（2026-12-07 因此被打回过一次）。
  脚本现在只认 `mcadb call client.command` 返回的 `executed:"client"`，并从 `run/logs/latest.log`
  断言 `force=overview` 与 `投影 ORTHO weight=1.00` 两行（`ViewCommands.info()` 打的），缺一条就停拍。
  `ViewCommands.force()` 本身只发聊天栏成功提示、不写 LOGGER，所以日志证据要靠 `view info`。
- 文字在 GUI 层画，天然压在世界画面之上；牌底被地形挡住一角时字仍可能完整可见 ——
  这是工单允许的路线 A 行为。#9 之后「被挡不画」已删除（`isOccluded` 没了，改成距离剔除），
  牌一律画最上层。
- **已知边界：牌宽 160 设备像素是「1 个字体像素 = 2 个设备像素」的下限，也就是现在的剔除线。**
  `NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS = 160`（148×1.081），投影后牌宽不到 160 就整块不画
  （`isReadable` 与文字层 `layout()` 返回 null 同一条线）；折算透视段城牌 ≈296 格、军牌 ≈324 格，
  实测 600 格起肉眼已不可辨（G246 表）。同一门槛下 `NameplateTextLayout.java:170-171` 的
  两行 `Math.min` 还会按 `row2YSnap - nameYSnap` 与 `bottom - row2YSnap` 卡竖向密度，
  牌一矮第二行会被压到 1 设备像素/字体像素 —— 所以牌宽 ≥160 既是剔除线也是「两行都是 2 设备像素/字体像素」的边界，
  不是为过门禁设的门槛（`tools/g240_shots.sh` 的拍前断言要求每块牌 ≥160，只是为了让 G241 的 12..24 字高判据
  在这批证据图上成立；牌更小的机位得按牌宽推期望字高，不能拿 12..24 硬套）。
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
