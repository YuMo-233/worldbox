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

- `MID_MIN_PIXELS` 6 → 2；比 2 像素还小的人不再按整批丢弃，由 `MinSpritePixels` 抬到 2 艺术像素继续画，`statSkipped` 恒 0。
- 新增 `MID_FAR_MIN_DIST = 30` 与 `midDistanceLine()`：`/worldbox view residents` 追加一行日志 `居民距离 纸片=N 远段=M 最近=a 最远=b`，逐人报出这一帧真交给纸片档的人数、其中 ≥30 格的人数与距离区间。

> **为什么近景不用像素差分**：透视段纸片是贴地四边形，低俯角下几乎看成一条线，云 / 水面又在动，差分连通域数到的往往是背景而不是人（旧口径「60 块」就是这么来的）。「远处还有人」改用渲染器逐人档位计数：报出来的必须是这一帧真按纸片档画出来的人，动画背景造不出这个数。「231 格」只是 6px 阈值下的旧注释口径，判据统一按 **≥30 格**（旧 6px 阈值的可见上限约 26 格）。

## 实测读数

### 读数口径（本轮修正后的定论）

- **房子像素** = `SpriteMath.MIN_HOUSE_SCREEN_PX` = **24 设备像素**。渲染层用 `minHouseScreenPx() / pixelScale` 换成艺术像素再画，所以门禁比对的是设备像素，**不能乘 scale**。旧表里「24 艺术像素 → 96 设备像素」是错的（scale=4 时把 24 写成 96，会放过过大的居民）。
- **正交段人的尺寸**：ortho on/off 差分连通域高度中位数，**每个样本**都必须在 ±4 px 内，不用百分比阈值。
- **近景远处还有人**：读 `DIST-B`（`居民距离`）的 `远段` 与 `最远`，不再数差分连通域。

### 已作废的旧读数（commit `1877e83f`）

| 项 | 旧读数 | 作废原因 |
|---|---|---|
| 房子像素尺寸 | 「24 艺术像素 → 96 设备像素」 | 口径错，应为 24 设备像素 |
| 近景「231 格以外人数」 | 关/开差分 60 块 | 60 块是动画云 / 水面；场景里 96 格外没有居民实体 |

### 判据自测（本地，纯 Pillow，不启实例）

`item294_gate.py` 用合成图跑四组：正常数据 PASS；`[16,16,16,64]` 判红（O2 逐样本）；`远段=0` 判红（B3）；`最远=26 格` 判红（B3）。入口 `.tmp-294/gatetest.py`（临时产物，不入库）。

### 云端重测

本轮改了机位与读数来源（近景 yaw 180 / pitch 40 正对城1；正交段人尺寸靠机位下方悬空实体量），新读数由 `visual.yml item294` 重跑后回填。

## 门禁命令

```
gh workflow run visual.yml -R github.com/YuMo-233/worldbox --ref YuMo-233/featherduster \
  -f scene=worldbox/item294 -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
  -f gate_script=ci/visual/scenario/worldbox/item294-gate.sh
```

判据脚本 `ci/visual/scenario/worldbox/item294_gate.py`（纯 Pillow）读 `item294-struct.txt` 断言：
正交机位与正交 / 近景统计行（跳过=0）、六图非黑；O1 正交段纸片数、O2 尺寸逐样本固定、
O3 人的艺术像素 3–5、O4 房子 24 设备像素、O5 人不比房子大；B1–B4 近景纸片成批、≥30 格还有 ≥10 人、
最远 ≥50 格；N1 / N2 两组阴性对照（同状态两拍）。

## 已知差异（不属本工单）

`residents-paper`（G211 纸片门禁）在 **master 上同样红**：`S2 纸片数 = 2，要求 3`，日志 `实体回收 residentId=12001 reason=despawn`。原因是它的三只悬空实体距玩家 61–63 格，贴着实体层 64+4 格回收线，偶发被回收；本次改动没有碰它的场景与判据。

## 截图

截图不入库（`docs/debug_shots/` 已在 `.gitignore`）；上一轮在云端 run 49464379808 的 artifact `ci-visual-out/worldbox/item294/shots/` 下：`ortho-off.png` / `ortho-on.png` / `ortho-on2.png` / `near-off.png` / `near-on.png` / `near-on2.png`。
