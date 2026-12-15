# Item 294 · 俯瞰光圈 / 居民固定尺寸 / 远景补人

PR：https://github.com/YuMo-233/worldbox/pull/141

## 结论

三条需求都落地，已有门禁与 `GATES.md` 判据一条没改；新增云端门禁 `item294` 全绿（`verdict=PASS`）。

## 改动（文件:行）

### 1. 俯瞰段渐隐，不再 hard off

- `src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java:189-193`：按正交权重拆两套几何——竖直光束 ×(1−权重)、贴地光圈 ×权重，BLEND 过渡帧两边同时在变，没有跳变。
- `src/main/java/com/yumo233/worldbox/client/ui/TerritoryBeam.java:206` `buildGroundGlow`：每城一圈贴地三段环带（内→外 alpha 1.0 / 0.52 / 0.22，`GLOW_ALPHA=0.62`），半径取城墙半径，高度贴地 +0.02 格，走普通混合；`:129` `build(..., alphaScale)` 让光束和光圈共用一个权重。
- `src/test/java/com/yumo233/worldbox/client/ui/TerritoryBeamGlowTest.java`：共面、半径范围、环带 alpha 递减、权重线性、alphaScale=0 不画。

### 2. 正交段居民尺寸固定

- `src/main/resources/assets/worldbox/shaders/core/sprite.vsh:22,53`：新增 uniform `OrthoPixelsPerBlock`（正交一格投多少艺术像素）；>0 时 `px = Anchor.w × OrthoPixelsPerBlock`，不再除距离，也就不会被透视公式按距离放大。`sprite.json:14` 同步声明。
- `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java:287-290`：艺术像素下限 = clamp(目标 4 设备像素 ÷ 像素档, 4, 8)；正交段 `OrthoPixelsPerBlock = 画布高 ÷ (2 × 正交视野半高)`（`:110` 起），恒定不随距离变。
- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java:930` 起：远景色精灵层把 `OrthoPixelsPerBlock` 与 `MinSpritePixels` 显式清零，免得同一帧里树和房子被 OrthoPixelsPerBlock 的正交口径牵连。

### 3. 近景可见阈值压到 2px，231 格外交给纸片档

- `ResidentRenderer.java:106` `MID_MIN_PIXELS` 6 → 2；`:355` 附近不再按像素整批丢弃，比 2 像素还小的人由 `MinSpritePixels` 抬到 2 艺术像素继续画，`statSkipped` 恒 0。

## 实测读数

云端 `visual.yml` run 49464379808（commit `1877e83f`，854×480，像素档 scale=4），末行 `verdict=PASS`：

| 项 | 读数 |
|---|---|
| 正交段人的像素尺寸 | 两块连通域，高度 [16, 16] 设备像素 = 4.0 艺术像素（100% 落在中位数 ±4px 内） |
| 正交段统计 | 活跃=2 近景=0 纸片=2 跳过=0 |
| 房子像素尺寸 | 下限 24 艺术像素 → 96 设备像素；人 16 px < 房子 96 px |
| 近景统计 | 活跃=256 近景=0 纸片=256 跳过=0 |
| 231 格以外人数（城离相机 300 格） | 关/开差分 60 块连通域，高度 2–3 px |
| 阴性对照（同状态两拍） | 正交 0.00000，近景 0.00552（门槛 0.01） |

## 门禁命令

```
gh workflow run visual.yml -R github.com/YuMo-233/worldbox --ref YuMo-233/featherduster \
  -f scene=worldbox/item294 -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
  -f gate_script=ci/visual/scenario/worldbox/item294-gate.sh
```

判据脚本 `ci/visual/scenario/worldbox/item294_gate.py`（纯 Pillow）读 `item294-struct.txt` 断言：正交机位、正交/近景统计行、六图非黑、正交差分人像素尺寸及其固定性、房子读数、人不比房子大、300 格外差分有人、两组阴性对照。

## 已知差异（不属本工单）

`residents-paper`（G211 纸片门禁）在 **master 上同样红**：`S2 纸片数 = 2，要求 3`，日志 `实体回收 residentId=12001 reason=despawn`。原因是它的三只悬空实体距玩家 61–63 格，贴着实体层 64+4 格回收线，偶发被回收；本次改动没有碰它的场景与判据。

## 截图

截图不入库（`docs/debug_shots/` 已在 `.gitignore`）；本次在云端 run 49464379808 的 artifact `ci-visual-out/worldbox/item294/shots/` 下：`ortho-off.png` / `ortho-on.png` / `ortho-on2.png` / `near-off.png` / `near-on.png` / `near-on2.png`。
