# Item 294 · 俯瞰光圈 / 居民固定尺寸 / 远景补人

PR：https://github.com/YuMo-233/worldbox/pull/141

## 结论

三条需求都落地，仓库已有的门禁条目与判据一条没改；本工单新增云端门禁 `item294`（场景 `ci/visual/scenario/worldbox/item294.sh` + 判据 `item294_gate.py`）。

## 改动（文件:行）

### 1. 俯瞰段渐隐，不再 hard off

- `src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java:189-193`：按正交权重拆两套几何——竖直光束 ×(1−权重)、贴地光圈 ×权重，BLEND 过渡帧两边同时在变，没有跳变。
- `src/main/java/com/yumo233/worldbox/client/ui/TerritoryBeam.java:206` `buildGroundGlow`：每城一圈贴地三段环带（内→外 alpha 1.0 / 0.52 / 0.22，`GLOW_ALPHA=0.62`），半径取城墙半径，高度贴地 +0.02 格，走普通混合；`:129` `build(..., alphaScale)` 让光束和光圈共用一个权重。
- `src/test/java/com/yumo233/worldbox/client/ui/TerritoryBeamGlowTest.java`：共面、半径范围、环带 alpha 递减、权重线性、alphaScale=0 不画。

### 2. 正交段居民尺寸固定

- `src/main/resources/assets/worldbox/shaders/core/sprite.vsh:22,53`：新增 uniform `OrthoPixelsPerBlock`（正交一格投多少艺术像素）；>0 时 `px = Anchor.w × OrthoPixelsPerBlock`，不再除距离，也就不会被透视公式按距离放大。`sprite.json:14` 同步声明。
- `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java`：`frame(...)` 多收一个 `lockedCanvasDensity` —— 世界锁死画布是 **1 画布像素 = 1 格**，正交段直接拿它当 `OrthoPixelsPerBlock`，不再用 `画布高 ÷ (2 × 视野半高)` 反算（1024 盘、半高 300 时会多算约 1.7 倍，把锁死画布的居民画大）。锁死传 `1.0`，透视 / 非锁死传 `0` 走原公式；三个调用点在 `SandboxPixelRenderer.java:206/340/350`。
- 艺术像素下限 = clamp(目标 4 设备像素 ÷ 像素档, 4, 8)，恒定不随距离变。
- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java:930` 起：远景色精灵层把 `OrthoPixelsPerBlock` 与 `MinSpritePixels` 显式清零，免得同一帧里树和房子被 OrthoPixelsPerBlock 的正交口径牵连。

### 3. 近景可见阈值压到 2px，远处那批人也交给纸片档

- `MID_MIN_PIXELS` 6 → 2；比 2 像素还小的人不再按整批丢弃，由 `MinSpritePixels` 抬到 2 艺术像素继续画。`statSkipped` 只剩「被着色器水平剔除」的人：`sprite.vsh` 对 `dxz < NearCullRadius` 的纸片直接丢顶点，渲染器统计按同一口径把他们记跳过、不算纸片，`活跃 = 近景 + 纸片 + 跳过` 仍对得上。
- 新增 `MID_FAR_MIN_DIST = 30` 与 `midDistanceLine()`：`/worldbox view residents` 追加一行日志 `居民距离 纸片=N 远段=M 最近=a 最远=b 窗口=WxH 锚点=K: x,y …`。前半是逐人档位计数（诊断）；后半是**可见锚点**：把这一帧真会画的纸片人（纸片档、`dxz ≥ NearCullRadius`、投影在视锥内）的纸片中点投到屏幕设备像素，最多列 24 个。

> **近景「远处还有人」的证据分两层**：档位计数只说明有多少人被分了档（不说明在相机前 / 屏幕上有像素，图面无变化也可能为正），只当诊断；判据要求可见锚点在「居民 off / on」两张图的 ±14 px 小窗里有变化像素，并扣掉 on/on2 同状态两拍的动画背景（每窗 ≥3 个非背景变化像素、命中过半）。旧口径用 off/on 差分连通域数「人」得到 60 块，那是会动的云 / 水面（快照只含玩家 96 格内的活跃居民，透视段纸片贴地又只几个像素）；「231 格」是旧注释口径，判据统一按 **≥30 格**（旧 6px 阈值的可见上限约 26 格）。
>
> 场景脚本不再刷名册居民：`setup three` 只建 AI 王国、不把玩家绑进王国，`residents spawn` 会被「你还没有王国」拒掉；近景机位正对的城1「银杉堡4」本就有 191 人名册，够当样本。

### 4. 俯瞰段居民批量：活跃集不足时补全盘抽样

- **根因**：快照里的居民只有「每个玩家 `ACTIVE_RADIUS`=96 格内的并集」（`SimSyncService.activeResidentInfos` → `SandboxSim.activeResidentSpots`），实体层另有 `RESIDENT_ENTITY_RADIUS`/`RESIDENT_ENTITY_CAP`（64 格 / 64 个）两道闸。正交俯瞰一屏覆盖整张盘，这两条口径下画面里只会剩机位身边那一两个人 —— 云端 `run 49548298049` 的 `居民 活跃=2 纸片=2` 就是它，不是「名册空了」。
- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java` `boardResidentSpots(perCity, limit)`：按城 id 升序、每座城取名册里 id 最小的 `perCity` 个人，位置仍走 `ResidentPlacement`（和活跃集同源、同一局稳定不抖）。
- `src/main/java/com/yumo233/worldbox/net/SimSyncService.java` `withBoardSample(...)`：**只在活跃集占不满 `MAX_RESIDENTS_IN_SNAPSHOT`(256) 名额时**用全盘抽样补满（`BOARD_SAMPLE_PER_CITY`=64/城，总量仍封顶 256，包体不变大）。近景段活跃集本来就占满名额 → 这段一个都不加，近景口径（活跃 / 近景 / 纸片 / 跳过）与上一轮逐字一致。
- `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java` `overviewDistributionLine()`：把本帧**真送去绘制**的纸片按城分组报一行 `居民分布 城=N 各城=a/b/c 点=M`，由 `ViewCommands.residents()` 与 `居民距离`/`居民 ` 两行一起进日志。

## 实测读数

### 读数口径（本轮修正后的定论）

- **房子像素** = `SpriteMath.MIN_HOUSE_SCREEN_PX` = **24 设备像素**。渲染层用 `minHouseScreenPx() / pixelScale` 换成艺术像素再画，所以门禁比对的是设备像素，**不能乘 scale**。旧表里「24 艺术像素 → 96 设备像素」是错的（scale=4 时把 24 写成 96，会放过过大的居民）。
- **正交段人的尺寸**：ortho on/off 差分连通域高度中位数，**每个样本**都必须在 ±4 px 内，不用百分比阈值。
- **近景远处还有人**：读 `DIST-B`（`居民距离`）的 `远段`、`最远`、`窗口`、`锚点`，再用锚点在近景 off/on 差分小窗里核对像素变化并扣除 on/on2 背景动画。

### 已作废的旧读数（commit `1877e83f`）

| 项 | 旧读数 | 作废原因 |
|---|---|---|
| 房子像素尺寸 | 「24 艺术像素 → 96 设备像素」 | 口径错，应为 24 设备像素 |
| 近景「231 格以外人数」 | 关/开差分 60 块 | 60 块是动画云 / 水面；场景里 96 格外没有居民实体 |

### 判据自测（本地，纯 Pillow，不启实例）

`item294_gate.py` 用合成图跑二十三组（全绿，无 BAD）：正常数据 PASS；`[16,16,16,64]` 判红（O2 逐样本）；`远段=0` 判红（B3）；`最远=26 格` 判红（B3）；off/on 一模一样判红（B6，没画出人）；off==on 但只有背景在动判红（B6）；锚点读数缺失判红（B5）；24 个锚点只命中 12（正好一半）判红、命中 13 放行（B6 严格过半）；纸片\=2 / 只覆盖 1 城 / 只有 2 城够 8 点 / 像素挤成一簇判红；**`board` 段只有背景在动（`board-off==board-on`，`board-on` 与 `board-on2` 有云位移）判红**、背景在动但居民也在（扣背景后仍两簇）放行；三城一带（64/64/66/3）放行。

档位三项（本轮新增）的坏样/正常样实测输出：

```
OK  档位读数整行缺失（<MISSING>）必须红        -> verdict=FAIL(S5c 全盘俯瞰段档位读数可解析（BAND-C，/worldbox view pixel）)
OK  档位 vhh=410 超出中远档上限必须红           -> verdict=FAIL(S5d 全盘俯瞰段是「中远档 + 精灵照画 + 世界锁死」)
OK  档位 vhh=200 低于中远档下限必须红           -> verdict=FAIL(S5d 全盘俯瞰段是「中远档 + 精灵照画 + 世界锁死」)
OK  中远档但 精灵=不画 必须红                  -> verdict=FAIL(S5d 全盘俯瞰段是「中远档 + 精灵照画 + 世界锁死」)
OK  中远档但 世界锁死=否 必须红                 -> verdict=FAIL(S5d 全盘俯瞰段是「中远档 + 精灵照画 + 世界锁死」)
OK  BAND-C 与 PROJ-C 差得离谱（不是同一帧）必须红 -> verdict=FAIL(S5e 档位 vhh 与 PROJ-C halfHeight 一致（同一帧）)
OK  中远档 + 精灵=画 + 世界锁死=是 + vhh=321.3   -> verdict=PASS
```

O6 扣动画背景（本轮新增）的坏样/正常样实测输出：

```
OK  全盘俯瞰像素全挤在中央一簇必须红             -> verdict=FAIL(O6 全盘俯瞰居民点分散在多处（扣掉动画背景后粗格簇≥2）)
OK  全盘俯瞰只有背景在动（居民没画）必须红       -> verdict=FAIL(O6 全盘俯瞰居民点分散在多处（扣掉动画背景后粗格簇≥2）)
OK  全盘俯瞰背景在动 + 居民点也在（扣背景后仍两簇）应放行 -> verdict=PASS
```

第一组坏样：`board-off == board-on`（没开居民、画面一样），但 `board-on` 与 `board-on2` 里两块云各移了 3px —— 旧版 O6 会在两处相隔 32px 的粗格里各数到一簇而假过；扣掉 `on/on2` 掩码（外扩 4px）后残差为空 → 判红。第三组是反向保护：云在动、居民点也在时，扣背景不能把居民像素一起扣没，簇数仍 ≥2 → 放行。

入口 `.tmp-294/gatetest.py`（临时产物，不入库）。

### 判据收紧：新增全盘俯瞰段（C）

上一版判据 `O1 正交段看得见人（纸片数≥2）` 收紧前只要求差分里 ≥2 块连通域，机位身边那 1~2 个人就能过 —— **云端 `run 49548298049` verdict=PASS 是假过**（`活跃=2 纸片=2`）。本轮改成两条独立证据：

| 判据 | 阈值 | 依据 |
|---|---|---|
| `S5c 档位读数可解析` | BAND-C 里能抠出 `像素档位 …(id) vhh=… 精灵=… 世界锁死=…` | 读数出自 **`/worldbox view pixel`**（`/worldbox view info` 不打这一行）。首跑（run 49559014323）这里写错命令名，BAND-C 读成 `<MISSING>` → S5c 判红 |
| `S5d 档位取值` | 档位 = 中远段(MID) 且 `240 < vhh ≤ 400`、精灵=画、世界锁死=是 | 切点是 PixelBand 的默认值；机位落到近段/最远档、精灵不画、画布没锁死都直接红，不靠默认值放行 |
| `S5e 同帧一致` | `|PROJ-C halfHeight − BAND-C vhh| ≤ 2.0` | 两行必须描述同一帧，防止拿别处的读数顶数 |
| `S7 全盘俯瞰纸片成批` | 纸片 ≥ **20**，跳过 = 0 | 一屏覆盖三座城、名册 898 人、每城抽样 64 人；20 是「一批」的下限，比 1~2 高出十倍以上 |
| `S7b 三档对账` | 活跃 = 近景 + 纸片 + 跳过 | 保持老口径，多算 / 漏算直接红 |
| `S9 居民点跨多座城` | 至少 **3** 座城各有 **≥8** 个点，总点 ≥20 | 一座城的居民挤在城中心 12 格内 = 一簇；「8」= 一簇里至少 8 个人才看得出是**一群**而不是零散几个点 |
| `O6 居民点分散在多处` | **扣掉动画背景后**，差分按 32px 粗格降采样有 **≥2** 处彼此分开的簇 | 像素侧独立复核「不是全挤在画面中央那一小块」：机位框住南边两座城 → 正好两簇。动画背景用 `board-on` vs `board-on2` 同状态两拍做掩码并外扩 4px（云/水面两拍之间有小位移），从 `board-off/board-on` 差分里扣掉再数簇——不扣的话云在两处相隔 32px 的粗格里变色就能假过 |
| `N3 阴性对照` | board on/on2 同状态两拍变化 < 0.005 | 排除「会动的云 / 水面」当证据 |

机位：`C 全盘俯瞰 (512,470,24) pitch 90`，正交半高 ≈321 格（中远档：世界锁死画布 + 精灵照画），视野 x∈[≈-60,≈1084]、z∈[≈-297,≈345]，把南边两座城 (24,24)/(1000,24) 框进画面（横向各留 35 格以上余量）；第三座城 (480,768) 在视口外，由「整盘绘制清单」（DIST-C）覆盖。A 段仍留在 (±100 格) 只负责量人的像素尺寸（那里的城框不进来，量尺寸靠三只悬空实体）。

### 云端实测（`visual.yml item294`，run 49564829736，head `8072336f`）

**verdict=PASS**（28 条全绿）。C 段档位原文：`像素档位 中远段(MID) vhh=322.6 画布=1024x1024 一格投影=0.744px 平滑采样=关 精灵=画 世界锁死=是` —— `S5d` 判 `vhh=322.60` 落在 (240,400] 且精灵=画、世界锁死=是；`S5e` 与同帧 `PROJ-C halfHeight=322.64` 差 0.04。该轮 `O6` 粗格簇 4 处（变化像素 0.00124，当时还没扣动画背景）。上一条 run 49559014323 这里曾读成 `<MISSING>`：探针写成 `/worldbox view info`，那行只有 `/worldbox view pixel` 才打。产品侧读数全对：

| 读数 | 原文 / 数值 | 判据 |
|---|---|---|
| `BAND-C` | `像素档位 中远段(MID) vhh=322.6 画布=1024x1024 一格投影=0.744px 平滑采样=关 精灵=画 世界锁死=是` | S5c/S5d/S5e 全通过 |
| `PROJ-C` | `投影 ORTHO … halfHeight=322.64` | 落在中远档 240–400 内（S1 通过） |
| `RES-C` | `居民 活跃=256 近景=0 纸片=256 跳过=0 皮肤=默认x256` | S7 纸片 ≥20、S7b 三档对账 通过 |
| `DIST-C` | `居民分布 城=5 各城=64/59/64/47/22 点=256` | S9 至少 3 座城各 ≥8 点 通过 |
| `O6` | 差分粗格簇 4 处（变化像素 0.00124） | S8 / N3 通过 |

> 全盘抽样生效：活跃集只占 256 名额里的「身边那一圈」，补样把名额填满成 256 人、分布在 5 组里（三座城 + 另外两组零散），不再出现假过时的 `纸片=2`。

本轮（第三轮）只修 `BAND-C` 探针命令（`/worldbox view pixel`）并把 S5c 拆成 S5c 解析 / S5d 取值 / S5e 与 PROJ-C 同帧一致三条；产品代码一个字没动。`BAND-C` 那一行原文待 `visual.yml item294` 重跑后回填。

A 段（量尺寸机位）与 B 段（近景远处还有人）的读数口径没变。

## 门禁命令

```
gh workflow run visual.yml -R github.com/YuMo-233/worldbox --ref YuMo-233/featherduster \
  -f scene=worldbox/item294 -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
  -f gate_script=ci/visual/scenario/worldbox/item294-gate.sh
```

判据脚本 `ci/visual/scenario/worldbox/item294_gate.py`（纯 Pillow）读 `item294-struct.txt` 断言：
九图非黑；S6–S9 全盘俯瞰段纸片成批（≥20）+ 三档对账 + 跨多座城（≥3 座城各 ≥8 点），
O6 扣掉动画背景后差分粗格簇 ≥2 处；A 段 O1 量尺寸样本、O2 尺寸逐样本固定、
O3 人的艺术像素 3–5、O4 房子 24 设备像素、O5 人不比房子大；B1–B4 近景纸片成批、≥30 格还有 ≥10 人、
最远 ≥50 格；B5–B6 可见纸片锚点可解析（≥6 个）且锚点小窗里真有居民像素（扣掉动画背景后命中严格过半）；世界锁死画布不报锚点（棋盘像素 ≠ 窗口像素，不再掺假坐标），取证机位都在近景段，不受影响；
N1 / N2 两组阴性对照（同状态两拍）。

## 已知差异（不属本工单）

`residents-paper`（G211 纸片门禁）在 **master 上同样红**：`S2 纸片数 = 2，要求 3`，日志 `实体回收 residentId=12001 reason=despawn`。原因是它的三只悬空实体距玩家 61–63 格，贴着实体层 64+4 格回收线，偶发被回收；本次改动没有碰它的场景与判据。

## 截图

截图不入库（`docs/debug_shots/` 已在 `.gitignore`）；上一轮在云端 run 49464379808 的 artifact `ci-visual-out/worldbox/item294/shots/` 下：`ortho-off.png` / `ortho-on.png` / `ortho-on2.png` / `near-off.png` / `near-on.png` / `near-on2.png`。
