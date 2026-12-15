# Item 297：房人比例与像素渲染一致性

## 改了什么

1. **房人比例**：`CityPlots` 各档房宽查表收紧到 5–9 格（tier4 原 15 格、8.3:1）。
   房宽按人高 1.8 格定标：5 格 ≈ 2.8:1，9 格 = 5.0:1。
2. **FAR 档居民走像素管线**：新增 `client/pixel/PixelDotLayer` —— FAR 档（精灵层不画）
   居民画 1×1 格点、城市画 2×2 格点（政体色），与地形共用同一张世界锁死画布与像素缓冲。
   旧 `ResidentRenderer` 纸片路径只在 NEAR/MID 档跑；`ResidentRenderer.clearStats()` 负责
   切档时重置统计。`/worldbox view residents off` 开关对点层同样生效（关时只画城点，
   off/on 两拍差分即居民点证据）。
3. **盘内盘外海风格**：`sandbox_post.fsh` 海面分支改原水色直出，不再掺两档原版水色、
   不再 bayer 明暗抖动，与盘外「回」字海环的平滑直画一致。

## 验证（云端门禁，本机不起 JVM）

- 场景 `ci/visual/scenario/worldbox/item297.sh`：三机位一轮跑完（近景透视 / 中远正交 /
  最远正交），读 `[scale]`（房宽像素 / 人高像素 / 比）与 `[pixel-far]`（居民点 / 城点）。
- 判据 `ci/visual/scenario/worldbox/item297-gate.sh` → `item297_gate.py`：
  ① 房宽 ∈ [5,9] 格且比 ≤ 5.0；② FAR 居民点 ≥ 50、城点 ≥ 1、off/on 差分残差 ≥ 30px
  （扣动画背景）；③ 盘北缘（屏幕高度 0.202）上下两带海水平均色差 ≤ 18、盘内抖动 ≤ 1.6
  且 ≤ 3× 盘外。
- 判据用合成夹具本地自测过红绿翻转（改前数据 → FAIL，改后数据 → PASS）。

## 已知差异

- 本仓库没有 GATES.md（CLAUDE.md 引用了它但文件缺失）；本轮判据落在 ci/visual，未加 GATES 条目。
