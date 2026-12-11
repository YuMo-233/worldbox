# Item 188 v4：头像积木块（城主 + 盟友拼成一整块）云端证据

分支 `YuMo-233/item188-ally-mosaic`（同一分支继续改，PR #86 不重开、不合并）。

**结论**：v3 那版「城主头像当锚点、盟友块排在它右边」的形态换成 **一坨等大格子的积木块**：
城主是第一格（底行最左）、盟友跟在后面、所有格等大紧贴无缝、只有外轮廓。

- 云端跑 `scene=worldbox/item188-ally` + `gate_script=…/item188-ally-gate.sh`：**verdict=GREEN**（9 条断言全过）。
- 同一份判据喂旧产物（run 48570179686，右对齐 11px 小格带那版）：**verdict=RED**（8 条里 6 红）。
- 0 盟友时的读数与 v3 前逐像素一致（文字仍在 24 / 军牌 38），由单测 `zeroAlliesPlateMatchesLegacyPixelForPixel` 钉死。

## 1. 口径（A2 拍板，别再改回去）

| 量 | 值（牌面像素） | 出处 |
|---|---|---|
| 格数 `m` | 首都/军牌 `1 + 盟友数`；普通城 `盟友数` | `NameplateLayout.allyBlock` |
| 行/列 | `cols = ceil(sqrt(m))`、`rows = ceil(m / cols)` | 同上 |
| 格边长 | `min(18, 36 / max(rows, cols))` | 同上 |
| 块起点 | 带城主格 **4**（原地顶替头像）／否则城 24、军 38 | `NameplateTextLayout.blockStart` |
| 块后空档 | 带城主格 **2**／普通城 4 | `NameplateTextLayout.gapAfterBlock` |
| 牌高 | 20（不动） | `PLATE_HEIGHT_PIXELS` |

填格顺序：从底行往上、行内从左到右；最上面那行不满时水平居中 ⇒ 任何 `m` 都关于竖轴对称，`m=4` 自然四方对称。

**v3 的 27 上限作废**：块里有城主的头，放大等于把城主也放大，与「盟友跟城主一样大」直接冲突。
格边长只缩不放；`m=1 → 18`、`m=2 → 36×18`、`m=3,4 → 36×36`、`m≥5 → 12 / 36×24`。

**空档为什么是 2 而不是工单写的 4**：工单那句「文字起点 = 块起点 + 块宽 + 空档 4」是按 v3 那块（起点 24）算的；
A2 把块挪到 4 之后必须换成 2，否则文字整体右移 2 像素，和「0 盟友跟现在一模一样」直接打架。
普通城的块仍排在 24，沿用 4。

## 2. 代码改了哪些

| 文件 | 改了什么 |
|---|---|
| `client/ui/NameplateLayout.java` | `allyBlockGeometry(m, leader, overflow)` 只按格数算几何；新增 `allyBlock(allyCount, leader)` 折算 `m`；`AllyBlock` 带 `leader` / `leaderSlot()` / `allyIndexOf(slot)`；删掉 `ALLY_CELL_BASE_PIXELS` 与只按军牌算的 `allyBlockStart` |
| `client/ui/NameplateTextLayout.java` | `blockStart` / `gapAfterBlock` / `textStartAfterBlock(…, leader)` / `armyFlagX`；`Layout` 补 `plateWidthPixels`；`AllyBlockRects` 补 `leader` |
| `client/ui/NameplateRenderer.java` | `drawAvatars` 整块一次画完（第 0 格画城主、`allyIndexOf` 贴盟友、「+N」只铺底色）；军旗改吃 `armyFlagX`；诊断「盟友块 / 盟友格位 / 锚点头像」改按 `allyBlock`/`blockStart` 取；新增「王冠角标」读数（走 `layout` 同一条路径） |
| `tools/item188_ally_block.py` | 几何按 `m` 反算、块起点按城主格判定、牌宽增量两套口径、凸出按行数分档、新增「城主格等大」「王冠落点」两条断言 |
| `ci/visual/scenario/worldbox/item188-ally-gate.sh` | 薄壳注释改 v4；阈值常量一个字节没动 |
| `src/test/…/NameplateLayoutTest.java`、`NameplateTextLayoutTest.java` | 算例表补 `m=1..6`；新增 6 条（见 §5） |
| `tools/item188_ally_block_selftest.py` | 新增：合成帧零云端自检（m=4 绿 / m=2 绿 / 旧产物红） |

## 3. 云端读数

两块目标牌，`GUI×1`（牌面矩形即设备像素）、同机位。最终 head 上跑了两次，读数逐条一致：

- run [48665350955](https://github.com/YuMo-233/worldbox/actions/runs/48665350955)（head `3c5ae61`，14m25s，成功）
- run [48669360522](https://github.com/YuMo-233/worldbox/actions/runs/48669360522)（head `64bfcfc`，含报告，11m59s，成功）

```
【达标】[03-dev-ally] 目标牌 #1 盟友数 = 1，牌面 681,320 173x25
【达标】[03-dev-ally] 块几何 [1, 2, 18, 36, 18] = 反算值（2 格 → 1x2，边长 18，块 36x18）
【达标】[03-dev-ally] 块起点 4 牌面像素（城牌：原地顶替头像）
【达标】[03-dev-ally] 逐格读数 2 格（城主 1 + 头像 1 + 角标 0）
【达标】[03-dev-ally] 每格等大方形：边长 23 设备像素（≈ 18 牌面像素 × u）
【达标】[03-dev-ally] 每行水平居中、行内紧贴无缝（行中心 == 块中心）
【达标】[03-dev-ally] 每格位置 = 口径算出的位置（起点 4 + 行内居中 + 行高=格边长）
【达标】[03-dev-ally] 块竖直居中于飘带中轴（块心 332.5 ≈ 牌心 332.5），1 行嵌在牌内不凸出
【达标】[03-dev-ally] 城主格边长 23 设备像素 == 队友格边长 22（所有格等大）
【达标】[03-dev-ally] 城主格就是块的第 0 格（块起点 4 牌面像素，无错位）
【达标】[03-dev-ally] 王冠角标 [701, 321, 8] 贴在城主格右上角范围内
【达标】[03-dev-ally] 牌宽增量 23 设备像素 = 块宽 36 − 头像 18（块原地顶替头像）
【达标】[03-dev-ally] 块矩形像素差分达标：changed_ratio 0.9140（≥0.35）mean_abs 66.47（≥8.0）
【达标】[03-dev-ally] 连拍噪声基线低：changed_ratio 0.0000 mean_abs 0.00（≤0.10 / ≤3.0）

【达标】[04-alex-ally] 目标牌 #2 盟友数 = 3，牌面 679,347 178x25
【达标】[04-alex-ally] 块几何 [2, 2, 18, 36, 36] = 反算值（4 格 → 2x2，边长 18，块 36x36）
【达标】[04-alex-ally] 块起点 4 牌面像素（城牌：原地顶替头像）
【达标】[04-alex-ally] 逐格读数 4 格（城主 1 + 头像 3 + 角标 0）
【达标】[04-alex-ally] 块竖直居中于飘带中轴（块心 360.0 ≈ 牌心 359.5），上下对称凸出
【达标】[04-alex-ally] 城主格边长 23 设备像素 == 队友格边长 22（所有格等大）
【达标】[04-alex-ally] 城主格就是块的第 0 格（块起点 4 牌面像素，无错位）
【达标】[04-alex-ally] 王冠角标 [699, 360, 8] 贴在城主格右上角范围内
【达标】[04-alex-ally] 牌宽增量 23 设备像素 = 块宽 36 − 头像 18（块原地顶替头像）
【达标】[04-alex-ally] 上沿之上凸出段 x=684..728 与报的顶行位置 684..730 对得上（±4）
【达标】[04-alex-ally] 下沿之下凸出段 x=684..728 与报的底行位置 684..730 对得上（±4）
【达标】[04-alex-ally] 块矩形像素差分达标：changed_ratio 0.9504（≥0.35）mean_abs 87.08（≥8.0）
【达标】[04-alex-ally] 连拍噪声基线低：changed_ratio 0.0024 mean_abs 0.05（≤0.10 / ≤3.0）

断言：①✓ ②✓ ③✓ ④✓ ⑤✓ ⑥✓ ⑦✓ ⑧✓ ⑨✓
verdict=GREEN
```

**两条新断言**：`城主格边长 == 队友格边长`（23 vs 22，设备像素 ±1 是两边取整口径差）、
`王冠角标落在城主格右上角范围内`（王冠右沿 == 城主格右沿、王冠上沿 == 城主格上沿）。

**按行数分档**：`03-dev-ally` 是 `m=2`（1 行），块高 18 ≤ 牌高 20，**嵌在飘带里不凸出**，这一档不量凸出；
`04-alex-ally` 是 `m=4`（2 行），块高 36 > 20，上下对称凸出，两条都量到并落在报的行位置 ±4 内。

## 4. 旧产物对照（同一份判据必须红）

旧 artifact（run 48570179686 → `visual-worldbox-251`）本地复跑：

```
【不达标】[02-ally] 诊断行没有「盟友块 #1=行,列,格边长,块宽,块高,起点」读数
【不达标】[02-ally] 诊断行没有「盟友格位 #1=…」逐格矩形读数
【不达标】[02-ally] 牌宽增量 14 != 22 设备像素（块宽 36 − 头像 18；solo 149x25 -> ally 163x25）
【不达标】整轮没有任何目标牌报出「锚点头像」读数——城主格这件事没验到
【不达标】整轮没有任何目标牌报出「王冠角标」读数——王冠落点这件事没验到
【不达标】整轮没有任何目标牌量到块矩形像素差分——像素这一关没验到
断言：①✓ ②✓ ③✗ ④✗ ⑤✗ ⑥✗ ⑦✗ ⑧✓ ⑨✗
verdict=RED
```

`牌宽增量 14` 就是旧版一格 11 牌面像素 × u=1.25 ≈ 13.75 → 14；v4 的 `m=2` 增量是 22（= 36 − 18 牌面像素 × u）。
阈值常量（`MIN_CHANGED 0.35` / `MIN_MEAN_ABS 8.0` / `MAX_DUP 0.10, 3.0`）一个字节没改。

## 5. 单测（`./gradlew build`，本机 head `3c5ae61`，BUILD SUCCESSFUL）

| 测试 | 断的是什么 |
|---|---|
| `allyBlockGeometryMatchesSpec` | `m=1..6` 的行/列/格边长/块宽高逐个对算例（18/18/18/18/12/12） |
| `allyBlockWithLeaderIsOnePlusAllies` | `m = 1 + 盟友数`、城主恒第 0 格、`allyIndexOf` 城主与角标返回 −1 |
| `allyBlockNeverExceedsMaxBox` | 盟友 0..16：格边长 ≤ 18、块 ≤ 36×36、格数 ≤ 1+5+1 |
| `everyCellOfAnyBlockIsEqualSized` **（新）** | 任意 `m` 的所有格等大、同行相邻格间距 = 格边长（紧贴无缝） |
| `allyBlockIsMirrorSymmetricForEveryCount` | 任意 `m` 每行左右留白相等、块宽 = 列数 × 格边长 |
| `allyBlockOfFourIsFourfoldSymmetric` | `m=4` 四方对称 |
| `allyBlockFillsBottomUpWithCenteredTopRow` | 从底往上填、余数行居中（`m=3` 留白 9、`m=5` 留白 6） |
| `allyBlockOverflowAppendsBadgeCell` | 5 头 + 角标在块尾（有/无城主格两种） |
| `bannerWidthGrowsWithBlock` | 带城主格增量 = 块宽 − 18；普通城 = 块宽 + 4 |
| `textStartShiftsByBlockWidth` | 0 盟友时文字仍 24 / 38；军牌 0 盟友军旗仍 24 |
| `allyBlockSitsOnAvatarAndCentersOnPlateAxis` | 块起点 = 头像原位 4、城主格是第 0 格、块竖居中 |
| `allyBlockOfTwoSitsInPlateWithoutProtruding` **（新）** | `m=2` 块高 18 ≤ 牌高 20，整体嵌在飘带里 |
| `allyBlockTopRowIsCentered` | 城主 + 2 盟友 = 3 格：顶行 1 格居中 |
| `everyCellInLayoutIsEqualSized` **（新）** | 版面里 0..5 个盟友：每格矩形边长 == 格边长，城主格 == 队友格 |
| `crownStaysOnLeaderCellTopRight` **（新）** | 王冠右沿 == 城主格右沿、王冠上沿 == 城主格上沿；普通城无王冠 |
| `zeroAlliesPlateMatchesLegacyPixelForPixel` **（新）** | 0 盟友：城主头 18 / 左沿 4 / 竖居 1；文字 24 / 军 38；军旗 24；牌面宽 == 无块版 |
| `leaderCellShrinksWithBlock` | ≤4 格时城主格 18，5 格起缩到 12（城主与盟友永远等大） |
| `allyBlockOverflowBadgeIsLastCell` | 城主 + 6 成员 = 7 格，角标接块尾、与头像格等大 |

判据侧另有一份零云端自检（`tools/item188_ally_block_selftest.py`）：合成帧跑出
m=4 绿 / m=2 绿 / 旧产物红，用来在没有云端配额时先验判据本身。

## 6. 证据图（6 倍最近邻放大，只存盘不回看）

| 文件 | 内容 |
|---|---|
| `docs/debug_shots/item188-ally-v4/m2-1x2-6x.png` | 1 盟友（`m=2`，1×2）那块整牌，6× |
| `docs/debug_shots/item188-ally-v4/m4-2x2-6x.png` | 3 盟友（`m=4`，2×2）那块整牌，6× |
| `docs/debug_shots/item188-ally-v4/m2-1x.png` / `m4-1x.png` | 同两块牌的 1× 对照 |

云端 artifact 里原名 `n1-plate-6x.png` / `n3-plate-6x.png`（tag 按期望盟友数命名）。
`docs/debug_shots/` 已 gitignore，不入库。

## 7. 边界（照实写）

- **云端两个盟友的头像长得一样**：离线 UUID 都走 `ResidentSkin.texture` 的默认皮肤兜底，
  云端图只能验**几何与轮廓**，验不了「两个玩家头像长得不一样」。
- **`+N` 溢出（盟友 > 5）只有单测覆盖**：云端场景凑不出 6 个真人玩家。
- 云端是 Xvfb + llvmpipe 软件渲染，只代表结构不代表最终观感。
- **v3 的「锚点恒 18 在最左」不再是口径**：城主格跟着块一起缩（5 格起 12），判据已改成
  「城主格边长 == 队友格边长」+「城主格就是第 0 格」。

## 8. 复跑

```bash
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item188-ally-mosaic \
  -f scene=worldbox/item188-ally -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item188-ally.sh \
  -f gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh \
  -f timeout_minutes=90

# 旧产物喂同一份判据（必须红）
python3 tools/item188_ally_block.py \
  --tsv <旧 artifact>/shots/item188-ally-diag.tsv --shots <旧 artifact>/shots \
  --pair 01-solo:02-ally --pair 01-solo:02-ally --expect 1,1 --require

# 零云端自检
python3 tools/item188_ally_block_selftest.py
```