# Item 297：像素一致性与 FAR 居民点（分支 item297-scale）

## 一句话

FAR 档（最远正交）下居民点**一个像素都画不出来**：落点高度用了高度图口径，
而地形画出来的是「渲染顶面」，点全落在地皮底下被整片挡掉。
同时门禁 ②-4 是假绿：它把顶部 HUD 的字色变化当成了「点画出来了」的证据。

## ① FAR 居民点零像素：根因

### 现象

- 云端读数正常：`[pixel-far] band=FAR 居民点=256 城点=27`（点确实在往画布里写顶点）；
- 但 `far-off.png` 与 `far-on.png` 的**地图区差分精确为 0**，一个像素都没多。

### 根因：落点高度用错了口径

`PixelDotLayer` 原来用 `FarTerrainClient.surfaceYAt()`（**高度图**口径）算落点高度，
但地形实际画出来的是**渲染顶面**：

- 细层一格 lod×lod 块，网格只在**格原点**那一列采一次高度，整格铺一块平顶；
- 粗层一格 8×8 取整格最高的 surfaceY。

`VoxelSurface#renderedTopY` 的注释写得很直白：

> 贴地的东西（像素精灵、牌子、旗帜）必须用这个而不是 `map.surfaceY`，
> 否则在粗格里会被凸出来的地皮挡掉、在细格里会被格内高处挡掉。

`FarTerrainClient#renderedTopYAt` 的 Javadoc 也点名了同一个坑（Item 69 实机零像素就是这么来的）。

正交俯视下点落在地形顶面之下 → 深度测试 `LEQUAL` 把整片点挡掉 → 零像素。

### 修法

`PixelDotLayer` 的居民点与城点都改用 `renderedTopYAt()`：

- 居民点：`renderedTopYAt(floor(r.x()), floor(r.z()))`（居民坐标是连续世界坐标，取所在格）；
- 城点：`renderedTopYAt(city.x(), city.z())`（城坐标是整格索引）。

另外在 `draw()` 里**显式** `RenderSystem.enableDepthTest()`，
不靠上一阶段（精灵层）留下的深度测试状态。

### 顺带修的两处坐标/颜色

- 居民点去掉 `+0.5F` 偏移：`ResidentInfo.x()/z()` 是连续世界位置（`ResidentPlacement` 直接传的），
  再加半格会把每个点整体挪半格，还会让「取高度的格」和「画点的位置」分家；
- 城市色改用 `TerritoryClaim.packColor(polityColor, 255)`：`polityColor()` 返回 ARGB，
  而顶点格式是 ABGR，不转会把红蓝互换。

## ② 门禁 ②-4 是假绿：怎么假绿的

### 假绿机制

旧判据算「off/on 差分残差」的方式是：把 on/on2 的差异膨胀成背景掩码，
再统计 off/on 差异里**不在背景掩码上**的像素。

实测数据：

- `far-on` 与 `far-on2` **字节完全相同**（`np.array_equal` = True）→ 背景掩码是**空集**；
- 于是 off/on 的**全部**差异都被算成残差：72 px；
- 而这 72 px **全在 y=12..23**，也就是顶部 HUD 的字（状态字/记分板）；
- 地图区（y≥24）差异**精确 0**。

于是「一个点都没画出来」反而报出了 72 px 残差 ≥ 阈值 30 → 判绿。

两个毛病叠在一起才造成假绿：

1. 差分统计**没有排除 HUD**，浮层变化被当成了产品信号；
2. **没有校验画面没冻结**——on/on2 字节相同说明两帧一模一样，
   「减掉动画背景」这个前提不成立，残差统计就失去意义（负对照 N1 也会假绿成 0.00000）。

### 新判据

`item297_gate.py` 的 ②-4 拆成三条：

| 判据 | 内容 |
|---|---|
| ②-4a | `far-on` 与 `far-on2` **不能字节完全相同**（相同 = 画面冻结 → 判红） |
| ②-4 | **画面区**（扣掉顶部 HUD 60 px / 底部工具条 34 px / 左右边距 4 px）off/on 差分 ≥ 30 px |
| ②-4b | 差分不许全堆在 HUD 紧邻带（否则还是浮层在动） |

负对照 N1 也改成只统计画面区。

### 口径验证

拿旧产物（假绿那次的图）跑新判据：

- ②-4a / ②-4 / ②-4b 全红（画面区差分 0 px，on/on2 字节相同）；
- 其余判据（① 比例、③ 海、结构）全绿 —— 说明没有把别的判据误伤；

另外造了三套夹具做红绿翻转：

| 夹具 | 形态 | 新判据 |
|---|---|---|
| red | 改前（无点、画面冻结） | FAIL |
| green | 改后（点画出来了、两拍有动画差异） | PASS |
| fakegreen | 只有 HUD 变、地图区不变（**旧判据的假绿形态**） | FAIL |

## ③ ③ 海断口判据的三处口径修正

### 3.1 抖动统计要用独立水体掩码

旧 `is_sea()` 卡亮度下限（`100 <= b <= 245`），深水 (20,34,62) 被整个滤掉。
一条明暗交替的带因此可能**一条相邻合格对都没有** → 抖动算成 0 → 看着像「盘内海很平滑」→ 假绿。

改法：平均色仍用 `is_sea`（底色不能进均值，否则报假色差），
抖动另用 `is_water`（只看蓝主导，不管明暗）。

### 3.2 抖动口径：小差值占比，不是相邻差均值

相邻差均值会被**个别大跳变**（海陆边界、远景丢弃，实测最大 472）拉高——
平滑的盘内反而算出比盘外更大的数，拿它判红绿是错的。

Bayer 抖动的指纹是「**几乎每一对**相邻像素都有 ±2~6 的小差值」：

| 带 | 相邻对 | 差值=0 | 小差值(0,12] | 大跳变(>40) |
|---|---|---|---|---|
| 盘外 | 28194 | 92.5% | 1.2% | 5.4% |
| 盘内 | 17900 | 89.5% | 3.8% | 5.3% |

所以抖动量的是**小差值相邻对占比**：Bayer 棋盘格接近 1，平滑海面只有几个百分点。
实测盘内 0.042 / 盘外 0.013，判据卡「占比 ≤ 0.25 且 ≤ 6×盘外」。

另加 ③-4：两带的相邻对数都要 ≥ 100，**没量到东西不等于量到平滑**，判红。

### 3.3 边界行按相机实际 yaw 推

方向映射（和 `sandbox_post.fsh` 的 WorldLocked 分支同一套）：

```
屏幕上方向 = dirUp = (-sin yaw, cos yaw)
yaw=0   → 屏幕上 = 世界 +Z（南），北缘 z=0 在屏幕自顶 (camZ+vhh)/(2vhh) ≈ 0.798H
yaw=180 → 屏幕上 = 世界 -Z（北），北缘 z=0 在屏幕自顶 (vhh-camZ)/(2vhh) ≈ 0.202H
```

相机 (512,700,300) 俯视、vhh≈505.6 → 覆盖 z∈[-204,804]，z=0 落在自顶 0.798H，
盘外海环在边界**下方**。

场景脚本现在额外读相机 Rotation（`/data get entity @a[limit=1] Rotation`）写进结构读数，
判据按实测 yaw 选公式；另有 ③-0 从 CAMERA-C + BAND-C 反推边界行与常量对账，
差 > 2 px 就判红（正交/透视口径混淆时宁可红）。

### 3.4 边界行是诊断量

③-0 只负责把「上下两条带」放对位置，好让 ③-1/③-2/③-3 读到真正的盘内/盘外海。
它红了说明机位或朝向变了，**不代表产品有断口**。

## ④ 采样失败帧不进判据

`three-cities.sh` 的 `shot_valid` 重拍 3 次仍有黑带时，原来 `return 0`（当成功），
黑带帧会一路绿灯走进判据。现在 `return 1`，并在 `resample.tsv` 写一行「采样失败」。

`item297_gate.py` 读 `resample.tsv`：

- 采样失败的帧**不参与**像素判定；
- 缺图不再 `raise AssertionError` 崩掉整个门禁，而是判红并说清是哪张、为什么；
- 所有收尾都走 `finish()`，中途判红也能输出完整汇总与 `verdict=`。

## ⑤ 评审意见的处理

| 编号 | 意见 | 处理 |
|---|---|---|
| CR1 | 居民坐标不要加 `+0.5F` | 已改（连续世界坐标直接用） |
| CR2 | 颜色 ARGB → ABGR | 已改（`TerritoryClaim.packColor`） |
| CR3 | FAR 绕过 `frame()` 要清 `NEAR` | 已改（`clearStats()` 里 `NEAR.clear()`） |
| CR4 | 正交像素测量只做诊断 | 已改（③ 段注释标注 + ③-0 不作产品判据） |
| CR5 | 排除采样重试耗尽的帧 | 已改（`shot_valid` 返回非零 + 判据读 `resample.tsv`） |
| CR6 | 俯视 yaw 要与海带坐标对齐 | 已改（读 Rotation，按实测 yaw 选公式 + ③-0 对账） |
| CR7 | 抖动统计要保留深水对比 | 已改（`is_water` 独立掩码 + 小差值占比口径 + ③-4 样本下限） |
| CR8 | 绕过 `frame()` 要清缓存近景模型 | 已改（同 CR3） |

## 复现方式

```
本地夹具（不占 MC 槽位）：
  python build/item297-selftest/make_fixtures.py
  python ci/visual/scenario/worldbox/item297_gate.py \\
    --dir build/item297-selftest/red --struct build/item297-selftest/red/struct.txt \\
    --out build/item297-selftest/red-out      # 期望 verdict=FAIL

云端：
  gh workflow run visual.yml \\
    -f scene=worldbox/item297 \\
    -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \\
    -f gate_script=ci/visual/scenario/worldbox/item297-gate.sh \\
    -f scaffold_ref=visual-v4
```

云端跑完必须核两件事（不能只看 verdict 行）：

1. 判据汇总里「画面区 off/on 差分」> 0（点真画出来了）；
2. `far-on` 与 `far-on2` **不是**字节相同（画面没冻结）。

## 已知限制

- ③ 段读的是 C 机位（正交俯视）的像素。按项目门禁口径，正交帧只适合做结构/诊断判据，
  像素级结论以结构读数（`[pixel-far]` 居民点/城点计数）为主。
- `FAR_UI_TOP_PX=60` 等 UI 边距按当前 HUD 布局写死；HUD 改版要同步。
