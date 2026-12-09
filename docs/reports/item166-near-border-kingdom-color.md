# Item 166 回修：近景国界线改回「各自王国的颜色」

分支 `YuMo/territory-blocks`，head `69673dc`。主人原话：

> 要不然还是改回深色吧，这样子全是白色，好像分不清国线谁是谁国家的了

上一轮为了让近景线「看得见」，把单层近景线换成提亮档 `borderColorInner`（王国色混白 55% 再 ×1.35）、
`lineOpacity` 下限抬到 0.62。结果近景在草地上是一条**浅白色**线，所有国家一个样，分不出国界归属：
`shots/12-near3d-diagonal-on.png` 里王国色像素只有 98~1874，其余全是白/浅线。

代码细节以源码为准；本报告只写结论、规则、读数与指针。门禁条目见 `D:/app/小游戏mod/GATES.md` **G441**。

## 1. 改法

| 项 | 做法 | 为什么 |
|---|---|---|
| 近景单层线色 | `TerritoryClaim.borderColorNear(argb)` = 王国色每通道 ×`BORDER_NEAR_DARKEN`(0.90)，alpha 255，单通道下限 `BORDER_NEAR_MIN_CHANNEL`(2) | 色相不变、只压暗：既分得清归属，又不会糊进草地/沙/雪 |
| 单层/双层分流 | `borderLineColor(argb, layers, layer, borderAlpha)`：`layers ≤ 1` 走 `borderColorNear`；`layers > 1` 维持 layer0=`borderColorOuter`、layer1=`borderColorInner` | 俯瞰/艺术层的双层边界不动，只改近景单层 |
| 三处 emit 统一 | 水平段、垂直段、角片全部改调 `borderLineColor` | 同一条边界不会出现两种颜色口径 |

**相邻两国边界上「取哪一国」的规则**（工单第 2 条）：近景没有仲裁——每条边界条都画在**自己格子的内侧**
（左边界向右伸、右边界向左伸），相邻两国在边界处各画一条并排、互不重叠，所以两国色各归各。
唯一需要定死的是**转角角片**：角片铺在「三格同主、一格异己」的那个主格（对角格）上，
颜色取该主格的王国色。这个主格由格子归属唯一确定，与扫描顺序无关 ⇒ 同一条边界每次画都同色。

**可见性**：近景无填充层，屏幕像素 = `lineOpacity × 线色 + (1 - lineOpacity) × 地形`，y=110 机位实测
`lineOpacity = 0.62`（`ProjectionMorph.viewHalfHeight` = (相机y − 海平面) × tan(fov/2)）。
单测 `TerritoryBorderColorTest.nearViewLineIsVisibleAndStillTellsKingdomsApart` 按 α=0.62 合成草地/沙/雪/森林四种底：
线与底色 ΔE76 ≥ 20、WCAG 对比度 ≥ 1.15，两国线色两两 ΔE76 ≥ 40。

**没动**（工单第 4 条，一律不回退）：斜线连续性（`TerritoryDiagonalBorderTest` 4 连通分量 = 1、断口 = 0）、
角片补齐、1 格宽 `BORDER_WIDTH`、`renderedTopYAt` 高度口径、拉远 alpha 0..0.78（`TerritoryOverlayRenderer.lineOpacity`）。

## 2. 门禁怎么量「分得清是谁的」

`tools/territory_blocks_gate.py` 的近景判据（07/08 与 12/13）：

| 判据 | 阈值 | 说明 |
|---|---|---|
| 开关差异像素 | > 20000 | 关了就不画疆域（沿用） |
| 线宽 2A/P | ≥ 1.5 px | 沿用，确认线还是 1 格宽那条 |
| 近白占比 | ≤ 10% | 近白 = 饱和 ≤ 0.22 且亮度 ≥ 140；防回到全白 |
| 每国贴合王国色 | 线像素 ≥ 600 且 ΔE76 中位 ≤ 18 | 逐像素用关帧当地形底，反算期望合成色 `0.62 × 王国色×0.90 + 0.38 × 地形`，取最近王国归属 |
| 两国线色两两 | ΔE76 ≥ 25 | 不同王国的线必须分得开 |

旧的「亮 ≥ 3000 且亮 > 压暗×2」随颜色方案删除（线不再是提亮白）；其余判据一字节未放宽。

**阈值出处**：王国色 ×0.90 压暗后，压在草地/沙/雪上与该国填充色的 ΔE76 ≤ 58；
7 色（`PolityPalette.COLORS`）任意两国线色两两 ΔE76 ≥ 60（配对最低 60.4）。
判据不靠色相猜归属，而是逐像素反算期望合成色再取最近王国——色相在暗底/雪地上会漂。

**双色城怎么来的**（工单第 5 条）：wide 的 5×5 网格（间距 90）把城#1 周围占满，`settleMinDistance=100` 会拒近点；
于是在网格角外建一座 3 级城：`/worldbox sim city found 215 503 2 200`（人口 200 → 3 级 → 疆域半径 90），
与 1 级城 (300,588)（半径 40）相距 120、交叠 10 格。为此给 `sim city found` 加了可选的 `[polity] [population]`
参数（旧两参形式不变）。斜线帧里于是同时出现国2 青绿与国1 橙两条线，`DIAG_POLITY_A=2` `DIAG_POLITY_B=1` 写进
`scene-consts.txt` 供门禁取色。

## 3. 云端读数（before / after）

after：run [48349169287](https://github.com/YuMo-233/worldbox/actions/runs/48349169287)（head `69673dc`，
artifact `visual-worldbox-188`），汇总 **PASS 29 / FAIL 0 / READ 24**。

| 帧 | 指标 | 改造前（统一提亮白，run 48268507840） | 改造后（王国色，run 48349169287） |
|---|---|---|---|
| 07/08 近景 3D | 开关差异像素 | 89061 | 49251 |
| 07/08 | 线像素 | 亮 64816 / 压暗 11547 | 王国#1 1547，期望色 ΔE 中位 0.8，线色 RGB(173,98,61) |
| 07/08 | 线宽 | 2A/P 8.78px / 中位 5.0px | 2A/P 8.13px / 中位 5.0px |
| 07/08 | 近白占比 | 13.6%（新判据判红） | 0.0% |
| 12/13 斜线 | 开关差异像素 | 45437 | 63787 |
| 12/13 | 线像素 | 亮 37668 / 暗 4624；王国色像素仅 1415 | 王国#2 2307（ΔE 0.5，RGB(31,131,101)）+ 王国#1 1981（ΔE 0.8，RGB(173,98,61)） |
| 12/13 | 两国线色两两 ΔE76 | 无法测（只有一种颜色） | **67.6 ≥ 25** |
| 12/13 | 线宽 | 2A/P 8.23px / 中位 6.0px | 2A/P 6.78px / 中位 5.0px |
| 11 斜线局部 | 王国色像素 | 98 | 11560 |

改造前那组旧图用**新判据**干跑的结果（证明门禁能区分前后）：近白占比 13.6% > 10%、王国#1 仅 7 像素、
王国#2 0 像素 ⇒ 判红。

**图路径**（截图只存盘不入库，`docs/debug_shots/` 已 `.gitignore`）：

- `docs/debug_shots/item166-near-color/07-near3d-on.png` / `08-near3d-off.png`（近景，国1 橙线）
- `docs/debug_shots/item166-near-color/12-near3d-diagonal-on.png` / `13-near3d-diagonal-off.png`（斜线，双色）
- `docs/debug_shots/item166-near-color/11-diagonal-closeup.png`（斜线局部俯视）
- `docs/debug_shots/item166-near-color/12-near3d-diagonal-on-before-white.png`（改造前的白线对照）

## 4. 验证

- `./gradlew build --rerun-tasks`：BUILD SUCCESSFUL。
- `./gradlew test --rerun-tasks`：BUILD SUCCESSFUL；`build/test-results/test/*.xml` = **96 文件 / 651 tests / 0 failures / 0 errors / 0 skipped**。
- 云端：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo/territory-blocks -f scene=worldbox/territory-blocks -f gate_script=ci/visual/scenario/worldbox/territory-blocks-gate.sh` → success。
- 未合并 PR #58（按工单纪律）。

## 5. 已知坑（留给下一轮）

- 云端 `setup three` 偶发 `{"ok":false,"error":"timeout"}` 警告但场景继续跑；城列表来自客户端日志，
  `sim city list` 每轮打印**全部**城，所以 `city-pos-25.txt` 是全量列表而非「新增列表」——挑近邻城要按距离选，
  不能拿第一行（第一行是初始远城 (1000,24)）。
- 3 级城（人口 200）疆域半径 90，软件渲染下场景耗时明显变长（本轮云端约 10 分钟），别按 7 分钟估。
- 门禁函数是模块级的，`record` / `results` 都是 `main()` 的局部量，**必须显式传参**；
  本地干跑时若用 monkeypatch 会掩盖这类 NameError。