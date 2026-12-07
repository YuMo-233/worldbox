# 0021 名牌永远画在最上层，遮挡判定改距离剔除

## 背景

名牌原先按「会不会被挡住」决定画不画：透视段牌面用带 `LEQUAL_DEPTH_TEST` 的 RenderType，
另用射线 + 高度图做遮挡剔除；只有选中的那块走 `NO_DEPTH_TEST` 画在最上层。

云端软件渲染（Xvfb + Mesa llvmpipe）实测：**带深度测试的牌一个像素都不出**，不带深度测试的
（选中牌、正交段牌）正常画出。同机位、同世界、日志里「本帧画 5 块」的前提下，云端 on/off 差分在
牌带区域为 0，而本机是两块约 9000 像素的大块。这不是逻辑没画，是该渲染路径在 llvmpipe 下被整批剔掉。

## 决定

1. **名牌永远画在最上层**：牌面 RenderType 恒为 `NO_DEPTH_TEST`，绘制前显式
   `RenderSystem.disableDepthTest()`，文字恒 `Font.DisplayMode.SEE_THROUGH`；
   `frameOrthoHalfHeight > 0.0` 不再参与深度策略。牌内三层顺序、`depthMask(false)`、雾参数、
   `drawSelected` 路径、牌间无排序这几条不变。
2. **遮挡判定换成距离剔除**：阈值按「投影后牌面小于可读下限」推。
   第二行小字 = 9 牌面像素 × 0.8 = 7.2，要求至少 6 个屏幕像素，
   故 `MIN_READABLE_SCREEN_SCALE = 6 / (9 × 0.8) = 0.8333`；
   屏幕牌高 `< plateHeight × 0.8333` 就不画，选中牌豁免。
3. 正交段缩放恒定（1.25），距离剔除天然不触发，全景城不会被砍。

> **2026-12-07 口径合并**：`MIN_READABLE_SCREEN_SCALE` 已删除。名牌文字改到 GUI 层画之后
> （`docs/adr/` 名牌高清线），字号层自己就有一条「牌面太小不排版」的判据，
> 距离剔除直接复用 `NameplateTextLayout.isReadable(w, h, guiScale)`（低于 24×10 设备像素不画），
> 两处不会再走偏。等价门槛从 384 格放宽到 1280 格（牌面高 40 牌面像素 → 10 设备像素即 scale 0.25）；
> 上文第 2 条的推导只描述当时的实现，别再引为现行门槛。

## 取舍与理由

- 不再为「被山挡住」这种物理正确性付渲染后端的税：云端与本机行为一致，判据可复现。
- 阈值不是拍的，是从可读性推的：G168 的 278 格透视机位 scale = 320/278 = 1.151，高于门槛，
  **那 2 块牌必须还在**；384 格正好落在门槛上，400 格才剔。
- 旧基线全部作废，本机与云端按新行为重拍；只改 G167 一条门禁，其余门禁语义不动。

## 验证

- 单测 `NameplateLayoutTest.readableFloorKeepsG168CameraAndCullsOnlyFarPlates()`：
  278 格保留、384 格等于门槛、400 格剔除、正交 500 格不剔。
- 云端 run 47782289870：01 / 05 / 06 透视组 G167 全 PASS。
- 本机新基线：`docs/debug_shots/local-nodp9/`（01）、`docs/debug_shots/local-nodp8/`（06）、
  `docs/debug_shots/local-nodp7/`（02 / 05 / 09），四块牌 bbox 与云端一致。
- 判据口径见 G258；云端流水线与分层见 `docs/reports/visual-spike-cloud-runner.md`。
