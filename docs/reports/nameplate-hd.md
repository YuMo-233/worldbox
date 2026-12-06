# 名牌文字与图标改高清（工单 nameplate-hd）

城市牌 / 军队牌上的字看着像另一种字体，根因不是字体不对（`NameplateRenderer` 一直走原版
`Font#drawInBatch`），而是它被**非整数倍**放大：牌面按牌面像素排版，再乘 `NameplateLayout.SCREEN_SCALE = 1.25`
和透视距离系数，1 个字体像素最终落到 **1.875 个屏幕像素**——汉字笔画一会儿粗 1 像素、一会儿粗 2 像素，
糊成一坨。图标同理：16×16 的 PNG 被放大到 11 牌面像素再放大。

这一单把文字与图标从世界空间搬到 **GUI 层**画（路线 A），并把手里的图标换成 72×72 高清 Twemoji。

- 工单：Orca item 113（主人 2026-12-07 评论）
- 分支：`YuMo-233/feat-nameplate-hd-tex`，PR #8
- 提交：`4fc3c4f` 名牌文字图标改高清、`def4058` 修版面单测取整容差、`816694c` 量测工具、`3a5f181` 文字锚设备像素网格、`c8fc557` 图标高清判据脚本

## 渲染路线：A（屏幕层画文字与图标）

两个方案的取舍：

- **A. 屏幕层**：牌底（胶囊/矩形/描边）、头像、同盟拼图继续留在世界空间那张 billboard 上；
  文字与图标在世界画完之后，按 **GUI 像素坐标**重画在牌子的屏幕矩形里。
- **B. 留世界层但量化**：把牌面在屏幕上的尺寸对齐到整数设备像素，文字按整数倍矩阵缩放。
  B 要在透视段任意距离下都保证整数倍，就得让牌面尺寸随距离跳变（观感抖），而且要重做世界尺寸标定。

选 A 的理由：GUI 层的 `drawString` 单位就是 GUI 像素，**1 个字体像素 = 整数个 GUI 像素 = 整数个设备像素**，
和「视角被强制…」提示行（`SandboxHud#renderForcedBanner`）是同一套画法同一个量纲，天然满足 G240；
既有的遮挡（`isOccluded`）、避让（`NameplateLayout.avoidOverlaps`）、选中优先级（`NameplateLayout.choose`）、
透视 billboard / 正交屏幕对齐两种投影全都不用动，世界层照旧算出屏幕矩形交给上层。

代码分工：

| 文件 | 职责 |
|---|---|
| `client/ui/NameplateRenderer.java` | 世界层：底色/胶囊/描边、头像、同盟拼图、选中金圈；每帧把「这一帧画出来的牌」的屏幕矩形发给 overlay |
| `client/ui/NameplateTextLayout.java` | 版面数学（纯函数，不 import MC 类，单测直接喂数字）：GUI 像素矩形 → 设备像素版面，字号只允许整数倍 |
| `client/ui/NameplateOverlay.java` | GUI 层（`LayeredDraw.Layer`，`worldbox:nameplate_text`）：按版面画四段文字与四个图标 |

`NameplateOverlay` 在 `WorldBoxModClient` 里注册在 `SandboxHud` **之前**，所以 AUI HUD 永远盖在名牌上面。

## 字号：全部整数倍

版面坐标沿用改之前的牌面像素坐标（`NAME_X=26` 那一套），所以位置观感不变；出口单位换成设备像素，
字号按「这一帧牌面一个牌面像素等于多少设备像素」算 `k = round(牌面像素 × u / guiScale)`，只取整数：

| 文字 | 改之前 | 现在（常规机位，guiScale=2） | 现在（guiScale=1） |
|---|---|---|---|
| 城名 | 1.5 × 1.25 = **1.875** 屏幕像素/字体像素 | 2 GUI 像素 = **4 设备像素** | **2 设备像素** |
| 人口 / 兵力 / 目标城名 | 0.8 × 1.25 = **1.0**，但字号只 0.8 牌面像素 | 1 GUI 像素 = **2 设备像素** | **1 设备像素** |

「视角被强制」提示行在 guiScale=2 下就是 1 字体像素 = 2 设备像素，所以城名比提示行大一档（4 设备像素），
正文与提示行**完全同款**。第二行原来的 0.8 倍非整数比例去掉，正文改用 1.0 牌面像素（`BODY_FONT_PX=1.0`），
字比改前大约 25%，但落在整数像素上。

透视远端牌面被放大时字号跟着长（`MAX_TEXT_SCALE=8` 封顶），仍是整数倍。

### 取证工具（G240–G244 复现路径）

| 工具 | 干什么 |
|---|---|
| `tools/g240_shots.sh` | 六张验收截图（透视 / 正交带提示行 / 选中军牌 / 选中城牌 / 远景精灵），写到 `docs/debug_shots/nameplate-hd/` |
| `tools/g240_find_plates.py` | 按暗底连通块定位名牌与横幅的屏幕矩形，给量测脚本喂区域（`--labels` 先不画字，量出来的就是纯牌底） |
| `tools/g240_text_density.py` | G240 主判据：量「1 字体像素 = 几个设备像素」（亮像素掩码 → 整块 k×k 判据），退出码 0/1 直接进 CI |
| `tools/g242_icon_detail.py` | G242 主判据：颜色数 / 最长同色游程 / 中间色比例，判定「还是不是 16×16 块状放大」 |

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
- 牌面尺寸（`NameplateLayout.PLATE_WIDTH_PIXELS=148` / `ARMY_PLATE_WIDTH_PIXELS=162` / `SCREEN_SCALE=1.25`）
  **一个没动**——屏幕上的牌子仍是 185×50 设备像素，观感大小不变（工单 §2.3 允许 ±15%，这里不需要动）。
- `HudResources.UI_VERSION`：`"4"` → `"5"`。

## 门禁读数

（见 `GATES.md` 的 G240–G244；截图在 `docs/debug_shots/nameplate-hd/`，该目录不入库。）

## 已知限制

- 文字在 GUI 层画，天然压在世界画面之上；牌底被地形挡住一角时，字仍可能完整可见——
  整块牌被挡（`isOccluded`）时字一起不画，这是工单允许的路线 A 行为。
- 贴脸（牌面缩到 24×10 设备像素以下）时 `NameplateTextLayout.layout` 返回 null，不画字，
  避免字比牌还大糊成一团。
