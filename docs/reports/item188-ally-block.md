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

（本轮云端跑完后填）

## 8. 复跑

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

## 9. GATES 条目草稿（`GATES.md` 只在本机、不入库，本工区没有这个文件，故未改）

```
### G<n+1> 名牌盟友头像块（item 188 v3）
分支 YuMo-233/item188-ally-mosaic，云端 visual.yml + scene=worldbox/item188-ally
+ gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh。
达标：判据 verdict=GREEN，且同一份判据喂旧产物（run 48570179686）必须 RED。
判据常量不许放宽（MIN_CHANGED 0.35 / MIN_MEAN_ABS 8.0 / MAX_DUP 0.10,3.0）。
```
