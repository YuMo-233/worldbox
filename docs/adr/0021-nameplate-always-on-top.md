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
> 距离剔除直接复用 `NameplateTextLayout.isReadable(w, h, guiScale)`，两处不会再走偏。
> 当时把门槛写成「低于 24×10 设备像素不画」，等价门槛从 384 格放宽到 1280 格；
> 24×10 只是「字比牌还糊」的下限，没有正面回答「1 个字体像素摊几个设备像素」。
> 上文第 2 条的推导只描述当时的实现，别再引为现行门槛。

> **2026-12-08 门槛从「字比牌大」改成「1 个字体像素至少 2 个设备像素」**（主人拍板）：
> 判据只剩一条宽度线 `NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS = 160`
> （`MIN_PLATE_H_DEVICE_PIXELS = 10` 保留为防御性下限，牌宽达标时永不触发）。
> 160 = 城牌 148 牌面像素 × 1.081，即牌面在屏幕上再窄一点，
> 1 个字体像素就摊不到 2 个设备像素（汉字笔画塌成 1 设备像素、ASCII 笔画出现半像素，
> 正是主人说的「糊成一坨」）。这是**版面边界，不是为过验收设的门槛**。
> 折算到距离（透视段 `u = 320/d`，正交段恒 1.25×148 = 185）：
> **城牌 ≈296 格、军牌 ≈324 格**之外不画牌；实测（2026-12-08 六档距离扫描，160 门槛代码上重拍）
> 50/120/300 三档照画且可读，600/900/1280 三档渲染器「本帧画 0 块 / 距离剔除 3、3、7 块」= 整块不画，
> 不再有「画了但小」的中间区间（`docs/reports/nameplate-hd.md` 的 G246 距离扫描表、GATES.md G245/G246 实测段）。
> 300 格那档按牌种分开看：城牌 148×1.067=157.9 < 160 被剔、军牌 162×1.067=172.8 ≥ 160 仍画 ——
> 断言不许拿「面积最大那块牌」一刀切。
> 等价断言在 `NameplateLayoutTest.readableFloorIsLayoutLineAndKeepsG168Camera()`
> （278 格 > 门槛，那 2 块牌必须还在；正交段恒不触发）与
> `NameplateTextLayoutTest.readableLineMatchesLayoutNullExactly()`（`isReadable` ↔ `layout() == null` 逐尺寸逐缩放对齐）。
> 比 2026-12-07 的 24×10 更宽松（1280 格时宽度线先触底），但方向是同一个：宁可早剔一块看不清的牌。

## 取舍与理由

- 不再为「被山挡住」这种物理正确性付渲染后端的税：云端与本机行为一致，判据可复现。
- 阈值不是拍的，是从可读性推的：G168 的 278 格透视机位 scale = 320/278 = 1.151，牌宽 ≈170 设备像素，
  高于 160 的宽度线，**那 2 块牌必须还在**；296 格正好落在门槛上，再远才剔（2026-12-08 现行口径，
  旧的 384/400 格推导随 24×10 一起作废）。
- 旧基线全部作废，本机与云端按新行为重拍；只改 G167 一条门禁，其余门禁语义不动。

## 验证

- 单测 `NameplateLayoutTest.readableFloorIsLayoutLineAndKeepsG168Camera()`：
  278 格保留（牌宽 ≈170 > 160）、296 格正好落在门槛上、320 格剔除、正交 500 格不剔；
  `NameplateTextLayoutTest.readableLineMatchesLayoutNullExactly()` 逐尺寸逐缩放对齐
  `isReadable` 与 `layout() == null`（旧的 384/400 格断言随 `MIN_READABLE_SCREEN_SCALE` 一起删除）。
- 云端 run 47782289870：01 / 05 / 06 透视组 G167 全 PASS。
- 本机新基线：`docs/debug_shots/local-nodp9/`（01）、`docs/debug_shots/local-nodp8/`（06）、
  `docs/debug_shots/local-nodp7/`（02 / 05 / 09），四块牌 bbox 与云端一致。
- 判据口径见 G258；云端流水线与分层见 `docs/reports/visual-spike-cloud-runner.md`。
