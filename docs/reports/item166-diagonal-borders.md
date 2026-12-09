# Item 166：斜线边界断断续续 → 连续闭合（转角角片）

分支 `YuMo/territory-blocks`，基线 `origin/master@7bc3e59`。本报告只写「结论、怎么验、为什么这么做」，
代码细节以源码为准。工单原话：「边缘连接，特别是斜线的连接还是断断续续的」（2026-12-09）。
追加要求：近景 3D 界线太淡，一并修。

## 1. 根因（几何）

`TerritoryClaim.buildGeometry` 的边界由两条独立路径拼出：

- `emitHorizontalBorders`（约 `:712`）：逐行找「本格 = owner 且边界外邻居 = edgeOwner」的连续段，
  段内两角高一致才合并，一段一个四边形，铺在 `zEdge ± layer*bw` 的位置。
- `emitVerticalBorders`（约 `:764`）：同理逐列，铺在 `xEdge ± layer*bw`。

两条路径各管各的格子，**转角顶点 V 处两段窄条只在一点接触**：斜线量化后是每格错一级的阶梯，
V 的四格是三格同主、一格异己。两条窄条分别长在异己格的两个直邻格里，各止于 V，于是 V 的对角象限
（多数国那一侧）空出 `borderWidth × borderWidth` 见方，4 连通断开 —— 每级台阶一个洞。
水平/竖直长边没有这个问题，所以主人看到的就是「斜线断」。

> 一点口径修正：8 连通下「点接触」也算连通（修前 8 连通分量也是 1），所以缺口判据必须用 **4 连通**。

## 2. 修法

新增 `TerritoryClaim.emitCornerPatches`（约 `:828`），在水平/竖直段之后统一补角片：

| 项 | 做法 | 为什么 |
|---|---|---|
| 触发 | 遍历每个格点 V，四格「三格同主、一格异己」且多数国有主才补 | 异己格无主的凸角本来就有窄条接上，补了反而重叠 |
| layer 0 | 在 V 的对角象限补一片 `bw × bw` 方片 | 正好补上点接触处的那个缺口 |
| layer ≥ 1 | 拆成不重叠的两片：A 顺横条内错方向（x 到 `(l+1)bw`），B 顺竖条内错方向 | 两层照窄条的内外错层方向铺；双层最大外扩 `2bw = 2.8 < CELL = 4`，不出格 |
| 颜色 | 双层：layer 0 = `borderColorOuter`，layer 1 = `borderColorInner`；单层（近景 3D）= 提亮档 | 与既有窄条同色同 alpha；单层取提亮档见 §4 |
| 高度 | 对角格四角高在角片实际 `(x,z)` 处**双线性插值**再抬 `BORDER_LIFT`（`cornerHeight`，约 `:915`） | 与填充面（分片平面）同源：角片不会悬空，也不会拱进地形 |

**没选「边图重构」**：把边界改成从每格四条边出发的边图能自动接角，但要重写两条 emit 路径与
行/列合并逻辑，代价远大于收益；缺口只在每级台阶一个象限，角片是局部补齐。

**没改 `BORDER_WIDTH` / 层数 / alpha 糊弄视觉**：工单纪律明令，且单测证明几何连通性已够。

### 高度差（斜线两侧 `corners[]` 不同）

角片取的是**双线性内插值**，不是某个角的单值，所以两侧角高不同时角片是倾斜的面，与填充面平行，
始终比填充面高 `BORDER_LIFT`。单测 `TerritoryDiagonalBorderTest.borderQuadsSitOnTheTerrainSurface`
逐个边界四边形量「边界顶点相对地形面的高度差」，实测 **最低 0.0 格 / 最高 0.0 格**（0.5 格容差）。
注意 `TerritoryClaimTest.unknownHeightFallsBack` 因此放宽了一处断言：角片顶点高度落在两端角高度之间
（原来是「顶点必须等于某个角高」），改为识别「四边形 x/z 跨度都小于一格」的角片顶点并单独判区间。

## 3. 几何单测（修前失败 → 修后通过）

`src/test/java/com/yumo233/worldbox/client/ui/TerritoryDiagonalBorderTest.java`（新建）：

- 场景：SIZE = 128、`height = (x,z) -> x > z ? 100 : 0`、单城 `(127,0)` 半径 400、polity 1，
  量化后宣称区正好是 `gx > gz` 的 31 级阶梯（`quantizationMakesTheExpectedStaircase` 断言每个格）。
- 把 `buildGeometry(OUTLINE, ALPHA, layers, borderAlpha, bw)` 的全部四边形栅格化到**每格 8 子像素**
  （256 × 256 掩膜），顶点 alpha 与 `borderAlpha` 匹配才纳入。
- 每个「三格同主、一格异己」的拐点 V，取对角方向偏移的两个点 `p_h / p_v`，沿连线按 0.2 格步长采样，
  采样点落在掩膜外 → 记一处断口；另统计 4 / 8 连通分量数。
- 两种配置都测：沙盘/俯瞰**双层**（2 / `BORDER_ALPHA` / `BORDER_WIDTH = 1.4`）与近景 3D **单层**
  （1 / 255 / 1.0）。

读数（命令：`./gradlew test --tests "*TerritoryDiagonalBorderTest*" --no-build-cache --rerun-tasks`）：

| 配置 | 修前（commit `fcecec9` 的代码，把 TerritoryClaim 改动 stash 掉） | 修后 |
|---|---|---|
| 双层 | 拐点 30 / **断口拐点 30** / 中线采样 180（漏 150）/ **4 连通分量 30** / 8 连通分量 1 — FAILED | 拐点 30 / **断口拐点 0** / 中线采样 180（漏 0）/ **4 连通分量 1** / 8 连通分量 1 — PASS |
| 近景单层 | 拐点 30 / **断口拐点 30** / 中线采样 150（漏 120）/ **4 连通分量 30** / 8 连通分量 1 — FAILED | 拐点 30 / **断口拐点 0** / 中线采样 150（漏 0）/ **4 连通分量 1** / 8 连通分量 1 — PASS |
| 边界贴地 | 最低 0.0 / 最高 0.0（PASS） | 最低 0.0 / 最高 0.0（PASS） |

先提交修前基线 `fcecec9`「斜线断口单测（修前基线）」（故意失败），再提交修法 `dc6e556`「斜线边界补角片」。

## 4. 近景 3D 线太淡（追加）

- **根因**：`TerritoryOverlayRenderer` 近景路径（约 `:225`）用
  `claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA, 1, 255, 1.0F)`。
  `layers == 1` 时 layer 0 取的是**压暗档** `borderColorOuter`（王国色向 `0x1E1E1E` 混 50%），
  与 `buildGeometry` 注释「1 = 单层提亮」自相矛盾；再乘 `lineOpacity = clamp(zoom*0.3, 0, 0.78)`
  的近景下限 0.3 → 草地上一根深色细线，等于没画。
- **修法**：
  1. `buildGeometry`：单层（`layers == 1`）取提亮档 `borderColorInner`（双层不变）；
     `TerritoryBorderColorTest.singleLayerBorderTakesTheBrightColorSoTheNearViewSeesIt` 守着这条。
  2. `TerritoryOverlayRenderer.MIN_LINE_OPACITY = 0.62F`，`lineOpacity` 下限 0.3 → 0.62，
     拉远仍按 `zoom*0.3` 升到 **0.78 上限**。
- **保持只画线不填色**：近景路径 `Mode.OUTLINE` 没动。
- 转角角片同时覆盖沙盘/俯瞰双层与近景 3D 单层两条路径（同一个 `emitCornerPatches`）。
- 云端差分读数与判据见 §5；修前协调者云端读数「近景王国色像素 **开 3035 / 关 4270**（开反而更少）」。

## 5. 云端出图与门禁（已跑，读数见下）

沿用现有场景 `worldbox/territory-blocks`（没新建场景），新增 `diag` 分组：

| 图 | 机位 | 用途 |
|---|---|---|
| `01-wide-ortho.png` | 俯瞰城群，正交 | 沙盘/俯瞰双层边界全景 |
| `02-teal-topdown.png` | 青色王国俯视 | 沙盘俯视 |
| `11-diagonal-closeup.png` | 斜向相邻两城中点，像素俯视，y = 120 | **斜线局部放大**（1.4 格边界 ≈ 5 像素） |
| `12-near3d-diagonal-on.png` / `13-near3d-diagonal-off.png` | 边界一侧 45 格沿连线平视 | **近景 3D 斜线近照**（开 / 关对照） |
| `07-near3d-on.png` / `08-near3d-off.png` | 原有近景机位 | 近景 3D 开关差分判据 |

判据脚本 `tools/territory_blocks_gate.py` 新增：

- `_line_pixels`：开/关两帧的**亮度差分**（提亮线饱和度只有 ~0.12，hue/sat 窗口抓不到）。
- `_line_width`：`2 × 面积 / 周长`（细长条 ≈ 线宽）+ 逐行连续 run 中位数。
- 硬判（07/08 与 12/13 各一条）：线像素 **亮 ≥ 3000 且 亮 > 压暗 × 2**（即「开 > 关」翻转）、
  线宽 **2A/P ≥ 1.5 px**。

（云端读数与 artifact 路径在跑完后补进本节。）

### 云端读数

run [48268507840](https://github.com/YuMo-233/worldbox/actions/runs/48268507840) `completed success`，
head `9502194`，gate 退出码 0。关键读数：

| 判据 | 修前 | 修后（本次） |
|---|---|---|
| 近景 3D 边界线像素（07/08） | 开 3035 / 关 4270（开反而更少，协调者云端基线） | **亮 64816 / 压暗 11547**（亮 ≥ 3000 且亮 > 压暗 × 2） |
| 近景 3D 线宽 | — | **2A/P 8.78 px / 逐行中位 5.0 px** ≥ 1.5 |
| 近景 3D 开关差异像素（07/08） | — | 89061 > 20000 |
| 近景 3D 斜线（12/13）开关差异 | — | 45437 > 20000 |
| 近景 3D 斜线边界线像素 | — | 亮 37668 / 压暗 4624 |
| 近景 3D 斜线线宽 | — | 2A/P 8.23 px / 逐行中位 6.0 px |
| 11 斜线局部非黑比例 | — | 1.0000 ≥ 0.99 |
| 01 俯瞰非黑 / 开关差异 | — | 0.9998 / 17266 > 5000 |
| 02 青绿 dE76 | — | 35.0 ≥ 25 |
| 双层边界对比度（03 / 04） | — | 7.23 / 4.18 ≥ 1.5 |

图片（artifact 本地落盘，`docs/debug_shots/` 已 gitignore，不入库）：
`docs/debug_shots/cloud-item166/visual-worldbox-157/worldbox/territory-blocks/shots/`
- `01-wide-ortho.png`（沙盘俯瞰正交）
- `02-teal-topdown.png`（沙盘俯视）
- `11-diagonal-closeup.png`（**斜线局部放大**）
- `12-near3d-diagonal-on.png` / `13-near3d-diagonal-off.png`（**近景 3D 斜线开/关**）
- `07-near3d-on.png` / `08-near3d-off.png`（近景 3D 开关差分）

## 6. 全量验收

命令：`./gradlew build test --no-build-cache --rerun-tasks`

- 修后实测（HEAD `9502194`，命令见 GATES G416 的 CHECK）：`BUILD SUCCESSFUL`，
  `build/test-results/test/*.xml` = **93 套件 / 624 例 / 0 失败 / 0 错误 / 0 跳过**。
- 日志里 25 城重建读数：`门 4 格 / 城 25 | 声称块 = 7813（125008 方块）| 四边形 = 4873 | 顶点 = 19492 | 耗时中位 = 35 ms（20 次）`。
- 单测基线 `fcecec9` 上同一命令只有新增 `TerritoryDiagonalBorderTest` 两条失败（证明修前断口 ≥ 1）。
- `TerritoryBorderColorTest` 补「直线分割不该有台阶拐点（两城半径 800 铺满全图）」与
  「两层 = 2 × 一层 + 拐点数」的角片数量口径。

## 7. GATES

`D:/app/小游戏mod/GATES.md`（主检出，不入 git）末尾追加 G410（当时最大号 G409）：
斜线断口几何门禁 + 近景 3D 线像素/线宽云端门禁，含真实命令与真实读数。

## 8. 顺手修的云端阻塞

`git merge origin/master` 后 `.github/workflows/visual.yml` 出现**两个 `scenario_args` 键**
（master 的 `lang` 透传 + 本分支新增的追加参数），GitHub 直接 422 拒绝派发。
合成一条 `format('{0} {1}', lang, scenario_args)`；`territory-blocks.sh` 参数解析忽略裸
`en_us / zh_cn`，避免把语言当成输出目录。
