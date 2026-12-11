# Item 188 盟友头像块（v3）云端证据（2026-12-11）

**结论**：PR #86 那条「飘带右端一条右对齐 11px 小格带」已整块换成「紧跟锚点头像的一坨居中分行的
等大方形拼图」（分支 `YuMo-233/item188-ally-mosaic`，同一分支继续改，未重开 PR）。
新判据在云端 1 盟友 / 3 盟友两块牌上都判绿；**同一份判据喂旧产物（run 48570179686）判红**，
且红的理由正好是「块没在锚点右边、没凸出飘带、牌宽只加了一格」。

## 1. 口径（2026-12-11 定案，别再改回去）

| 量 | 值（牌面像素） | 出处 |
|---|---|---|
| 格边长基准 | 18（= 城主头像 `AVATAR_SIZE_PIXELS`） | `NameplateLayout.ALLY_CELL_BASE_PIXELS` |
| 格边长上限 | 27（初始的 1.5 倍） | `ALLY_CELL_MAX_PIXELS = round(18 × 1.5)` |
| 块最大占地 | 36（= 2 × 18，最多 2 列 × 2 行） | `ALLY_BLOCK_BOX_PIXELS` |
| 头像格上限 | 5（再多补一格「+N」） | `MAX_ALLY_CELLS` |
| 块后空档 | 4（块右沿 → 文字左边沿） | `ALLY_BLOCK_TEXT_GAP` |
| 飘带高 | 20（不动） | `PLATE_HEIGHT_PIXELS` |

块几何（`NameplateLayout.allyBlockGeometry(n)`，纯函数）：

- `cols = ceil(sqrt(格数))`、`rows = ceil(格数 / cols)`；
- **从底行往上填**，余数行在最上面那行并水平居中 ⇒ 任何 n 都关于竖轴对称；
  n=4（以及任何完全平方数）每行填满，自然四方对称；
- `cellSize = min(27, 36 / max(rows, cols))`；
- 格与格紧贴无缝（间距 = 格边长），只有最外轮廓；
- 块起点 = 城牌 24 / 军牌 38（`NameplateTextLayout.textStart(kind)`，紧随左端装饰）；
- 块竖直居中于飘带中轴 ⇒ 块高 27/36 都大于牌高 20，**必然上下对称地凸出飘带**。

算例（单测与判据工具各自独立实现，两边读数一致）：

| n | 行 × 列 | 格边长 | 块宽 × 块高 |
|---|---|---|---|
| 0 | 不画 | — | — |
| 1 | 1×1 | 27 | 27×27 |
| 2 | 1×2 | 18 | 36×18 |
| 3 | 2×2（上排 1 居中） | 18 | 36×36 |
| 4 | 2×2 | 18 | 36×36 |
| 5 | 2×3（上排 2 居中） | 12 | 36×24 |
| 6+（5 头 + 角标） | 2×3 | 12 | 36×24 |

**工单里 n=3 那行「上排 2 下排 1」与它自己前面「从下往上填、余数放最上居中那行」自相矛盾**；
本实现照算法句（也是 n=5 那行给的形态）：**上排 1 个居中、下排 2 个**。若主人要的是上排 2，
改 `AllyBlock.slotY` 的填充方向即可，判据与单测的期望值要一起翻。

## 2. 代码改了哪些

| 文件 | 改了什么 |
|---|---|
| `client/ui/NameplateLayout.java` | 新增块口径常量 + `AllyBlock` 记录（`slots/rowCount/rowLeft/slotX/slotY`）+ `allyBlockGeometry(n)`；删除旧 `ALLY_CELL_PIXELS` / `ALLY_CELL_SIZE_PIXELS` / `ALLY_STRIP_TOP_PIXELS` |
| `client/ui/NameplateTextLayout.java` | `allyStripPixels` → `allyBlockPixels`；新增 `textStartAfterBlock(kind, n)`（牌宽与文字位置都只吃它）；`AllyStrip` → `AllyBlockRects`（块原点 + 逐格设备像素矩形 + 角标格）；删除 `ALLY_STRIP_RIGHT_EDGE` |
| `client/ui/NameplateRenderer.java` | `drawAvatars` 画等大紧贴方块（填格顺序从底行往上）；「+N」格底色由 `drawBackdrop` 铺；诊断行新增 `盟友块` / `盟友格位` / `锚点头像` 三段读数 |
| `client/ui/NameplateOverlay.java` | 「+N」画在角标格心（放得下不缩、放不下收字号，仍是整数设备像素） |
| `src/test/.../NameplateLayoutTest.java`、`NameplateTextLayoutTest.java` | 按新几何重写（见 §5） |
| `ci/visual/scenario/worldbox/item188-ally.sh` | 场景扩到 4 个真人玩家，结出 n=1 与 n=3 两种牌，同机位前后各拍一轮 |
| `ci/visual/scenario/worldbox/item188-ally-gate.sh`、`tools/item188_ally_block.py` | 判据重写（见 §3） |
| `ci/visual/scenario/worldbox/prep-item188-ally.sh`、`build.gradle`、`.gitignore` | 两台小号客户端（`client3=Bo` / `client4=Cy`）的运行目录、端口、减负与 cache 预热 |

## 3. 判据抓的是什么（`tools/item188_ally_block.py`）

每一条都能被「把块挪个位置」弄红：

1. **帧读数**：GUI×1（牌面矩形即设备像素）、两帧同机位；
2. **目标牌**：按盟友数挑（并列时取画面中心那块 —— 结盟是互相的，两块牌可能都是 n=1）；
3. **块几何**：渲染器报的 `行,列,格边长,块宽,块高,起点` 与 Python 独立反算逐项相等，起点 = 24（城）；
4. **逐格**：等大方形（边长 = round(格边长 × u)）、每行左右留白相等（行中心 = 块中心）、
   行内相邻格间距 = 格边长（紧贴无缝）、每格位置 = 口径算出的位置、块竖直中心 = 牌身中心；
5. **锚点**：锚点头像边长 = round(18 × u)、块起点 = 锚点右沿 + 2 牌面像素；
6. **牌宽增量** = 块宽 + 空档（证明「牌按块加宽、文字整体让位」）；
7. **像素凸出定位（纯画面，不信任渲染器自报坐标）**：块必然比飘带高，所以在牌身上沿之上 /
   下沿之下各取 5 设备像素的带，逐列统计「结盟前 vs 结盟后」的变化像素；一列要 ≥3 行有变化
   才算真凸出（左端纹章圆盘只凸 1~2 行，被这条门槛挡掉）。找到的那段必须落在报的块位置 ±4 px 内，
   且**只该有这一段**；
8. **格矩形差分**：changed_ratio ≥ 0.35、mean_abs ≥ 8.0（与旧判据同值，一个字节没放宽），
   并低于同机位连拍噪声（≤ 0.10 / ≤ 3.0）；
9. 「没量到 ≠ 达标」：整轮没量到锚点读数、或没量到块矩形差分，一律判红。

证据图顺带由判据写出：`n1-plate.png` / `n1-plate-6x.png` / `n3-plate.png` / `n3-plate-6x.png`
（整牌裁图 + 6 倍最近邻放大），只存盘不回看。

## 4. 两次读数：旧产物判红、新产物判绿

（见 §7 的实测读数）

## 5. 单测（本机零 JVM，读数取自云端 build）

（见 §7）

## 6. 边界（照实写，不许含糊）

- **云端两张图里两个盟友的头像长得一样**：云端的两个离线 UUID 都走 `ResidentSkin.texture` 的兜底
  `DefaultPlayerSkin.getDefaultTexture()`，没有按 UUID 分皮肤。所以云端图只能验
  **几何与轮廓**（块是否等大、左右/上下是否对称、+N 是否接块尾、整块是否一起淡），
  **验不了「两个玩家头像长得不一样」** —— 那条要真机有真皮肤才看得到。
- **+N 溢出（n > 5）只有单测覆盖**：云端场景凑得出 1 与 3 个盟友，凑不出 6 个真人玩家，
  所以「5 头 + 一格 +N」的形态没有云端图。
- 云端是 Xvfb + llvmpipe 软件渲染，只代表结构不代表最终观感；人眼观感仍需本机。
- 城市名称 / 属主在线与否不影响块：块按「政体的盟友里有几个带玩家皮肤的王国」画，
  所以拍图时只留 A 端在线也能正确出块（场景里就是这么做的：结完盟把 B/C/D 三台全杀掉让 CPU）。

## 7. 实测读数

### 7.1 单测（`./gradlew build`，云端 run 48622422992 / head `4d05980`）

`build` job = **success**（18:58:37，含 `./gradlew build` 全量编译 + 全部单测）。
按新几何重写的两组断言（节选，全部通过）：

| 测试 | 断的是什么 |
|---|---|
| `allyBlockGeometryMatchesSpec` | n=1→27 / n=2..4→18 / n=5→12，行×列与块宽高逐个对算例 |
| `allyBlockNeverExceedsMaxBox` | n=1..16 格边长 ≤27、块宽高 ≤36、格数 ≤6 |
| `allyBlockIsMirrorSymmetricForEveryCount` | n=1..8 每行左右留白相等、块宽 = 列数×格边长 |
| `allyBlockOfFourIsFourfoldSymmetric` | n=4 块宽==块高、两行都填满、上下两排 x 逐格相同 |
| `allyBlockFillsBottomUpWithCenteredTopRow` | n=3 顶行 1 格居中(留白 9)、n=5 顶行 2 格居中(留白 6) |
| `allyBlockOverflowAppendsBadgeCell` | n=6 → 5 头 + 1 角标格；角标在顶行最右（块尾） |
| `bannerWidthGrowsByBlockPlusGap` | n=0/+0、n=1/+31、n=3/+40、n=5/+40、n=6 与 n=5 同宽 |
| `textStartShiftsByBlockWidth` | `textStartAfterBlock` = 24/55/64；有盟友时 nameX 真的右移 |
| `avatarAnchorStaysFixedSize` | 锚点头像 0/1/4 个盟友时尺寸与位置都不变 |
| `allyBlockSitsAfterAnchorAndCentersOnPlateAxis` | 块在锚点右边、文字在块右沿之后、块竖直中心=牌心、上下凸出、逐行镜像 |
| `allyBlockTopRowIsCentered` | slot0/1 在底行且紧贴（间距=1 格），slot2 在顶行居中（半格偏移） |
| `allyBlockOverflowBadgeIsLastCell` | 角标格与头像格同高、就是最后填的那格、不出块 |

### 7.2 云端判据：新产物 GREEN / 旧产物 RED（同一份判据）

**新产物**（run [48638533754](https://github.com/YuMo-233/worldbox/actions/runs/48638533754)
→ artifact `visual-worldbox-256`，head `ff66d42`，**整轮 job = success**）：

```
【达标】[03-dev-ally] 目标牌 #1 盟友数 = 1，牌面 673,320 189x25
【达标】[03-dev-ally] 块几何 [1, 1, 27, 27, 27] = 反算值（1x1 格，边长 27，块 27x27）
【达标】[03-dev-ally] 块起点 24 牌面像素（城牌：左端装饰之后）
【达标】[03-dev-ally] 每格等大方形：边长 34 设备像素（≈ 27 牌面像素 × u）
【达标】[03-dev-ally] 每行水平居中、行内紧贴无缝（行中心 == 块中心）
【达标】[03-dev-ally] 块竖直中心 = 牌身中心（333.0 ≈ 332.5），上下对称凸出飘带
【达标】[03-dev-ally] 锚点头像边长 23 设备像素（恒 18 牌面像素，不参与缩放）
【达标】[03-dev-ally] 块起点 = 锚点右沿 + 2（锚点右沿 22.4 牌面像素）
【达标】[03-dev-ally] 牌宽增量 39 设备像素 = 块宽 27 + 空档 4
【达标】[03-dev-ally] 上沿之上凸出段 x=703..737 与报的顶行位置 703..737 对得上（±4）
【达标】[03-dev-ally] 下沿之下凸出段 x=703..737 与报的底行位置 703..737 对得上（±4）
【达标】[03-dev-ally] 块矩形像素差分达标：changed_ratio 0.9870（≥0.35）mean_abs 57.77（≥8.0）
【达标】[03-dev-ally] 连拍噪声基线低：changed_ratio 0.0000 mean_abs 0.00（≤0.10 / ≤3.0）

【达标】[04-alex-ally] 目标牌 #2 盟友数 = 3，牌面 665,347 206x25
【达标】[04-alex-ally] 块几何 [2, 2, 18, 36, 36] = 反算值（2x2 格，边长 18，块 36x36）
【达标】[04-alex-ally] 逐格读数 3 格（头像 3 + 角标 0）
【达标】[04-alex-ally] 每格等大方形：边长 23 设备像素（≈ 18 牌面像素 × u）
【达标】[04-alex-ally] 块竖直中心 = 牌身中心（360.0 ≈ 359.5），上下对称凸出飘带
【达标】[04-alex-ally] 牌宽增量 51 设备像素 = 块宽 36 + 空档 4
【达标】[04-alex-ally] 上沿之上凸出段 x=706..728 与报的顶行位置 706..729 对得上（±4）
【达标】[04-alex-ally] 下沿之下凸出段 x=695..740 与报的底行位置 695..741 对得上（±4）
【达标】[04-alex-ally] 块矩形像素差分达标：changed_ratio 0.8261（≥0.35）mean_abs 84.44（≥8.0）
【达标】[04-alex-ally] 连拍噪声基线低：changed_ratio 0.0080 mean_abs 0.31（≤0.10 / ≤3.0）

断言：①✓ ②✓ ③✓ ④✓ ⑤✓ ⑥✓ ⑦✓ ⑧✓
verdict=GREEN
```

**旧产物**（run 48570179686 → artifact `visual-worldbox-251`，右对齐 11px 小格带那版）：

```
【不达标】[02-ally] 诊断行没有「盟友块 #1=行,列,格边长,块宽,块高,起点」读数
【不达标】[02-ally] 诊断行没有「盟友格位 #1=…」逐格矩形读数
【不达标】[02-ally] 牌宽增量 14 ≠ 块宽+空档 39 设备像素（solo 149x25 → ally 163x25）
【不达标】[02-ally] 上沿之上找不到凸出来的块（块高 27 > 牌高 20，必然凸出）
【不达标】[02-ally] 没有任何一块牌的盟友数 = 3（本帧读数 {'0': 1, '1': 1}）
【不达标】整轮没有任何目标牌报出「锚点头像」读数——锚点固定这件事没验到
【不达标】整轮没有任何目标牌量到块矩形像素差分——像素这一关没验到

断言：①✓ ②✗ ③✗ ④✗ ⑤✗ ⑥✗ ⑦✗ ⑧✗
verdict=RED
```

旧产物判红的两条硬读数最能说明「格子真画进了牌身」：

- **牌宽增量 14 ≠ 39**：旧版一格 11 牌面像素 × u=1.25 = 13.75 → 14；新版块宽 27 + 空档 4 = 31 × 1.25 = 38.75 → 39。
- **上沿之上找不到凸出**：旧版格子画在飘带体内（格高 10 < 牌高 20），飘带外面一点凸出都没有；
  新版块高 27 > 牌高 20，按几何必然在飘带上下各凸出 3.5 牌面像素 —— 画面上一量就在。

### 7.3 五条 RED 各自的成因与修法（判据自己的测量问题，产物没动）

| # | 红的原因 | 为什么是判据的错 | 怎么修 |
|---|---|---|---|
| 1 | `[03-dev-ally] 上沿之上另有一段宽 ≥8 的凸出 [(838,861)]（块只该有一处）` | 同屏有多块政体牌，别的牌也有自己的盟友块凸出（Dev 与 Alex 互为盟友 ⇒ 两块牌都是 n=1） | 取消「只该有一处」，只要求目标牌自己那一行对得上 |
| 2 | `[04-alex-ally] 上沿之上凸出段 [(706,728)] 与报的块位置 695..741 对不上` | 2×2 块的**顶行只有 1 个居中格**（宽 23），拿整块满宽 695..741 去对必然对不上 | 上沿之上对**顶行**、下沿之下对**底行** |
| 3 | `[04-alex-ally] 格子边长不一致：[23]（反算 22）` | 工具用「整数牌高/20」反推 u，渲染器用「牌宽/牌面宽」算 u，18×1.25=22.5 两边取整不同 | 设备像素边长放宽 ±1（块几何（牌面像素）仍逐项精确相等） |
| 4 | `[04-alex-ally] y=360 那行左右留白不等（695..741，块心 717）` | 块心用 `block_w×u` 算，同一个 u 取整差把合法的 2×2 对称算成差 1 | 块心改为「所有格的外接矩形中心」，容差 2 |
| 5 | 行内紧贴的容差 | 与 #3 同源（格边长本身带 ±1） | 间距容差统一到 ±1 |

判据阈值（`MIN_CHANGED 0.35` / `MIN_MEAN_ABS 8.0` / `MAX_DUP_CHANGED 0.10` / `MAX_DUP_MEAN 3.0`）
一个字节没改；块的几何口径没改。

### 7.4 几何四条逐条读数

| 口径 | n=1（Dev 城） | n=3（Alex 城） |
|---|---|---|
| 每格等大、边长 = min(27, 36/max(r,c)) | 27 牌面像素（上限值）= 34 设备像素，1 格 | 18 牌面像素 = 23 设备像素 × 3 格，三格边长一致 |
| 块以飘带中轴为中心、上下对称凸出 | 块竖直中心 333.0 vs 牌心 332.5（Δ0.5），块高 27 > 牌高 20 | 块竖直中心 360.0 vs 牌心 359.5（Δ0.5），块高 36 > 牌高 20 |
| 左右/上下对称 | 上凸出段 703..737、下凸出段 703..737，完全一致 | 上凸出段 706..728（顶行单格居中）、下凸出段 695..740（底行满宽）—— 正是「底行满、顶行居中」的形态 |
| 块起点 = 锚点右沿 + 2、锚点恒 18 | 锚点 23 设备像素（18×1.25），起点 24 牌面像素，锚点右沿 22.4 | 同 |
| 牌宽增量 = 块宽 + 空档 4 | 39 = (27+4)×1.25 | 51 = (36+4)×1.25 |
| +N 接块尾（n>5） | **仅单测覆盖**（`allyBlockOverflowAppendsBadgeCell`） | **仅单测覆盖** |
| 远景整块一起淡 | 走 `NameplateLayout.scaleAlpha` 套每一个顶点色（含头像块与角标底色），沙盘正交段 `viewAlpha` 压回 1.0；单测 `viewAlphaIsFullyOpaqueInOrtho` / `scaleAlphaOnlyTouchesAlphaChannel` 覆盖 | 同 |

### 7.5 证据图（6 倍最近邻放大，只存盘不回看）

| 文件 | 内容 |
|---|---|
| `shots/n1-plate.png` / `shots/n1-plate-6x.png` | 1 个盟友那块整牌（裁自 `03-dev-ally-on.png`），后者 6× 最近邻 |
| `shots/n3-plate.png` / `shots/n3-plate-6x.png` | 3 个盟友那块整牌（裁自 `04-alex-ally-on.png`），后者 6× 最近邻 |

裁图窗口（设备像素）：n=1 `665,312 → 870,353`；n=3 `657,339 → 879,380`（整牌外扩 8px，凸出的块完整入镜）。

两张图都在 run 48638533754 的 artifact `visual-worldbox-256` 里：
`worldbox/item188-ally/shots/n1-plate-6x.png`、`worldbox/item188-ally/shots/n3-plate-6x.png`。

已经解包到本机（`docs/debug_shots/` 不入库，只是给主人看图的落脚点）：

| 本机路径 | 内容 |
|---|---|
| `docs/debug_shots/item188-ally-block/n1-ally-block-6x.png` | **1 个盟友**的整牌，6× 最近邻放大 |
| `docs/debug_shots/item188-ally-block/n3-ally-block-6x.png` | **3 个盟友**的整牌，6× 最近邻放大 |
| `docs/debug_shots/item188-ally-block/n1-ally-plate.png` | 同一块牌 1×（对照大小） |
| `docs/debug_shots/item188-ally-block/n3-ally-plate.png` | 同一块牌 1× |

看图时对一下这几处（都是判据量到的读数）：
- n=1：块是**一格 27 牌面像素**的方块，比锚点头像（18）大一圈，上下各凸出飘带；
- n=3：块是 **2×2 三格**（底行两格、顶行一格居中），整块 36×36，上下凸出更多；
- 两块牌的左端都是「锚点头像 → 盟友块 → 文字」，文字整体右移让位。

## 8. CI 读数（PR #86，最终 head `934bc14`）

| check | 结论 |
|---|---|
| build（`Build & GameTest` run [48644752856](https://github.com/YuMo-233/worldbox/actions/runs/48644752856) job `build`） | **SUCCESS**（2026-12-10 20:53:04） |
| game-test（同 run，job `game-test`） | **SUCCESS**（2026-12-10 21:03:24，沙箱 512 / 1024 两档都过） |
| visual（run [48638533754](https://github.com/YuMo-233/worldbox/actions/runs/48638533754)） | **success**，判据 verdict=GREEN |

云端判绿那次（48638533754）跑在 head `ff66d42`（只差一份报告文本到最终 head `934bc14`，
代码与判据逐字节相同）；最终 head 的 build + game-test 已全绿。
PR #86 = `同盟拼图格挪进牌身（item 188）`，OPEN，未合并（等主人核图后自己合）。

## 9. 云端踩过的两道坑（都为流程问题，没有为凑绿改判据）

1. **四台客户端并发启动会炸 assets**：`prepareClient3Run` 报
   `Asset properties file does not contain assets_root` —— NeoForge MDG 的 `downloadAssets`
   只写一份 assets 属性文件，一台在写、另一台在读就互相踩。修法：prep 里把四个 run 的
   prepare 任务串行跑一遍，场景里改成 B→等 Alex 进服→C→等 Bo→D→等 Cy 依次起（run 48622409195 红在这里）。
2. **多行块的凸出只有一行**：判据最初拿整块外接矩形去对凸出段，n=3 的顶行只有 1 个居中格、
   上方凸出本来就只有那一格宽 ⇒ 假红。改成上沿对顶行、下沿对底行（见 §7.3 第 2 条）。

## 10. 复跑

```bash
# 云端场景（同盟块）
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item188-ally-mosaic \
  -f scene=worldbox/item188-ally -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item188-ally.sh \
  -f gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh \
  -f timeout_minutes=90

# 旧产物喂同一份判据（必须红）
VB_SHOT_DIR=<旧 artifact>/shots \
VB_DIAG_TSV=<旧 artifact>/shots/item188-ally-diag.tsv \
VB_PAIRS="01-solo:02-ally 01-solo:02-ally" VB_EXPECT="1,3" \
  bash ci/visual/scenario/worldbox/item188-ally-gate.sh
```

## 11. GATES 条目草稿（`GATES.md` 只在本机、不入库，本工区没有这个文件，故未改）

```
### G<n+1> 名牌盟友头像块（item 188 v3）
分支 YuMo-233/item188-ally-mosaic，云端 visual.yml + scene=worldbox/item188-ally
+ gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh。
达标：判据 verdict=GREEN，且同一份判据喂旧产物（run 48570179686）必须 RED。
判据常量不许放宽（MIN_CHANGED 0.35 / MIN_MEAN_ABS 8.0 / MAX_DUP 0.10,3.0）。
```
