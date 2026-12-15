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

`item294_gate.py` 用合成图跑九组：正常数据 PASS；`[16,16,16,64]` 判红（O2 逐样本）；`远段=0` 判红（B3）；`最远=26 格` 判红（B3）；off/on 一模一样判红（B6，没画出人）；off==on 但只有背景在动判红（B6）；锚点读数缺失判红（B5）；24 个锚点只命中 12（正好一半）判红、命中 13 放行（B6 严格过半）。入口 `.tmp-294/gatetest.py`（临时产物，不入库）。

### 云端重测

本轮改了机位与读数来源（近景 yaw 180 / pitch 40 正对城1、可见锚点 + 像素差分；正交段人尺寸靠机位下方悬空实体量），新读数与锚点命中由 `visual.yml item294` 重跑后回填。

## 门禁命令

```
gh workflow run visual.yml -R github.com/YuMo-233/worldbox --ref YuMo-233/featherduster \
  -f scene=worldbox/item294 -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
  -f gate_script=ci/visual/scenario/worldbox/item294-gate.sh
```

判据脚本 `ci/visual/scenario/worldbox/item294_gate.py`（纯 Pillow）读 `item294-struct.txt` 断言：
正交机位与正交 / 近景统计行（跳过=0）、六图非黑；O1 正交段纸片数、O2 尺寸逐样本固定、
O3 人的艺术像素 3–5、O4 房子 24 设备像素、O5 人不比房子大；B1–B4 近景纸片成批、≥30 格还有 ≥10 人、
最远 ≥50 格；B5–B6 可见纸片锚点可解析（≥6 个）且锚点小窗里真有居民像素（扣掉动画背景后命中严格过半）；世界锁死画布不报锚点（棋盘像素 ≠ 窗口像素，不再掺假坐标），取证机位都在近景段，不受影响；
N1 / N2 两组阴性对照（同状态两拍）。

## 已知差异（不属本工单）

`residents-paper`（G211 纸片门禁）在 **master 上同样红**：`S2 纸片数 = 2，要求 3`，日志 `实体回收 residentId=12001 reason=despawn`。原因是它的三只悬空实体距玩家 61–63 格，贴着实体层 64+4 格回收线，偶发被回收；本次改动没有碰它的场景与判据。

## 截图

截图不入库（`docs/debug_shots/` 已在 `.gitignore`）；上一轮在云端 run 49464379808 的 artifact `ci-visual-out/worldbox/item294/shots/` 下：`ortho-off.png` / `ortho-on.png` / `ortho-on2.png` / `near-off.png` / `near-on.png` / `near-on2.png`。
