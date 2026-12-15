# Item 297：像素一致性与 FAR 居民点（分支 item297-scale）

## 一句话

FAR 档（最远正交）下居民点**一个像素都画不出来**：正交俯视里世界 Y 是「往远」，
点却画在地形顶面上方 0.5 格，开着深度测试就被地形整片挡掉。
同一处门禁 ②-4 还是假绿：把顶部 HUD 的字色变化当成了「点画出来了」的证据。

## ① FAR 居民点零像素：根因

### 现象

- 云端读数正常：`[pixel-far] band=FAR 居民点=256 城点=27`（顶点确实在往画布里写）；
- 但 `far-off.png` 与 `far-on.png` 的**地图区差分精确为 0**，一个像素都没多。

### 根因：正交俯视里世界 +Y 是「往远」，点比地形更远

`FarTerrainClient.boardView`（行主序）把世界 Y 映射到观察空间的 Z：

```
[1  0  0  -half ]
[0  0 -1  +half ]
[0  1  0  -eyeY ]
```

即 `z_view = world.y - eyeY`，相机朝 **-Z** 看 → **`world.y` 越大越远**。

地形顶面顶点在平面 `y = h`（`VoxelTerrainMap.topFace`），点画在：

- 居民点 `h + 0.5`；
- 城点 `h + 0.6`。

两者都**比地形顶面更远**。`draw()` 里显式 `RenderSystem.enableDepthTest()`、
`RenderType.debugQuads()` 默认 `GL_LEQUAL` → **整片点被地形深度挡掉 = 零像素**。

旁证：同类的两层都**不测深度**。

- `FarSpriteRenderer` 的 `TREE_DOTS` / `CITY_DOTS` 之前明确 `disableDepthTest()`，
  注释写得很直白：点批不测深度，因为一个艺术像素在俯瞰段盖住七八个世界格，
  点落在中心那一格，同一像素里只要有一格坡比中心高，深度比较就会把点整块啃掉
  （实测 20 座城只剩 13 块）；点代表的就是这一格地皮，盖在自己的地形上才是对的。
- `TerritoryArtLayer.drawGeometry` 完全没碰深度测试状态，一样显示正常。

### 修法

`PixelDotLayer.draw()` 把 `enableDepthTest()` 换成 `disableDepthTest()`，
和精灵点批同一口径（点代表这一格地皮，盖在自己地形上）。

落点高度另外仍然用 `renderedTopYAt()`（**渲染顶面**）而不是 `surfaceYAt()`（**高度图**）：

- 细层一格只在**格原点**那一列采一次高度，整格铺一块平顶；
- 粗层一格取整格最高的 surfaceY。

用高度图会让点落到格内凸起的地皮下面。这条是**必要但不充分**的修正：
改成本分支的 `renderedTopYAt` 之后仍然零像素，零像素的真正原因是上面那条深度方向。

### 顺带修的两处坐标/颜色

- 居民点去掉 `+0.5F` 偏移：`ResidentInfo.x()/z()` 是连续世界位置（`ResidentPlacement` 直接传的），
  再加半格会把每个点整体挪半格，还会让「取高度的格」和「画点的位置」分家；
- 城市色改用 `TerritoryClaim.packColor(polityColor, 255)`：`polityColor()` 返回 ARGB，
  而顶点格式是 ABGR，不转会把红蓝互换。

### FAR 点要并上实体型居民

未锁画布的纸片路径会把「相机附近已经实体化、但快照名册里还没列上的人」并进纸片列表
（`ResidentRenderer#ensureViews` 的 `ENTITY_SCAN_RADIUS` 扫描）。
FAR 档改画点之后如果只认 `snapshot.residents()`，这批人（例如指令召出来的）在最远段就彻底消失
—— 实体本身被原版的 64 格剔除规则掐掉，点又不认识他们。

现在 `PixelDotLayer` 通过 `ResidentRenderer.farEntityResidents()` 拿同一份扫描结果，
按名册 id 去重后并进居民点，**和名册共用一个顶点上限**；
FAR 档不走 `frame()`，所以这个入口自己按主相机刷一次扫描（同样 250 ms 限频）。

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
2. 残差**没有扣掉「两拍之间本来就在变」的背景像素**，任何背景抖动都会被算成点。

### 新判据

`item297_gate.py` 的 ②-4 拆成三条：

| 判据 | 内容 |
|---|---|
| ②-4a | 客户端 FAR **帧计数**跨取样窗口单调增（证明这段时间一直在出帧）；读数取不到判红 |
| ②-4 | **画面区**（扣掉顶部 HUD 60 px / 底部工具条 34 px / 左右边距 4 px）off/on 差分，**先扣掉 on/on2 之间也在变的背景像素**（集合差），≥ 30 px |
| ②-4b | 差分不许全堆在 HUD 紧邻带（否则还是浮层在动） |

负对照 N1 也改成只统计画面区。

#### 为什么不拿「两拍字节相同」当冻结凭据

场景把模拟 / 时间 / 天气全冻住了，此时**正确**的渲染两拍本就该逐字节相同，
拿「字节相同 → 判红」会**误杀正确实现**；反过来，「字节相同」也证明不了画面是活的。
两个方向都不成立，所以更新凭据换成客户端自己数的帧：
`[pixel-far]` 行末尾带 `帧=N`（进程内累计，只增不减），
场景在 `far-off` 前后与 `far-on2` 之后各读一次，跨整段取样窗口比较。

### 口径验证

夹具生成器入库在 `ci/visual/scenario/worldbox/item297-fixtures.py`（纯 PIL，不占 MC 槽位）：

| 夹具 | 形态 | 期望 | 实测 |
|---|---|---|---|
| red | 改前：无点、盘内 Bayer 抖动、无 `[pixel-far]` 读数 | FAIL | FAIL（7 项红：①-2、②-2、②-3、②-4a、②-4、②-4b、③-3） |
| green | 改后：点画进画面区、海平滑、两拍之间背景动画 | PASS | PASS（0 项红） |
| fakegreen | 只有 HUD 变、画面区 0 差分（**旧假绿形态**） | FAIL | FAIL（只红 ②-4 / ②-4b） |
| frozen_ok | 改后但两拍**逐字节相同** | PASS | PASS（0 项红 —— 字节相同不再误杀） |
| bgonly | 画面区只有**背景动画**在变、没有点 | FAIL | FAIL（原始 228 px 被背景全扣掉 → 残差 0） |

green 与 bgonly 两条一起证明「扣背景」真的在起作用：
green 的 off/on 原始差分 1311 px，扣掉两拍都在变的 227 px 背景后残差 1084 px；
bgonly 的原始差分 228 px 全是背景，扣完正好 0 → 不再假绿。

## ③ 海断口判据的三处口径修正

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

场景脚本读相机 Rotation 写进结构读数。**报文的真实形态**是
`Dev has the following entity data: [0.0f, 90.0f]`（yaw 在前、pitch 在后，
**没有 `Rotation:` 前缀**），同一个命令族的解析见
`ci/visual/scenario/worldbox/creatures-bodies.sh:84`。
早先的正则期望 `Rotation:` 前缀，永远匹配不上 → `yaw` 恒为 `None` → 恒走 +Z 分支，
机位 yaw 翻到 ±45° 以外时算出来的行仍可能等于常量而判绿。
现在按 `entity data: \[([-\d.]+)f` 解析，**读不到 yaw 直接判红**，不拿 +Z 当默认值凑绿。

另有 ③-0 从 CAMERA-C + BAND-C 反推边界行与常量对账，差 > 2 px 就判红。

### 3.4 边界行是诊断量

③-0 只负责把「上下两条带」放对位置，好让 ③-1/③-2/③-3 读到真正的盘内/盘外海。
它红了说明机位或朝向变了，**不代表产品有断口**。

## ④ 采样失败帧与缺图不进判据

`three-cities.sh` 的 `shot_valid` 重拍 3 次仍有黑带时，原来 `return 0`（当成功），
黑带帧会一路绿灯走进判据。现在 `return 1`，并在 `resample.tsv` 写一行「采样失败」。

`item297_gate.py` 读 `resample.tsv`：

- 采样失败的帧**不参与**像素判定；
- **缺图**不再 `non_black(None)` 抛 `AttributeError` 崩掉整个门禁，而是判红并说清是哪张、为什么；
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
| CR9 | 缺图时 `non_black(None)` 崩掉门禁、绕过 `finish()` | 已改（`shot_or_reason` 守卫，缺图/采样失败判红并写进汇总） |
| CR10 | ②-4 没扣掉 on/on2 之间也在变的背景像素 | 已改（残差改集合差：off/on 差分集 − on/on2 差分集） |
| CR11 | 「两拍字节相同」会误杀正确的静态渲染 | 已改（改用客户端 FAR 帧计数单调增；字节相同不再判红） |
| CR12 | yaw 正则永远匹配不上 `ROT-C` 报文 | 已改（按 `entity data: [yawf, pitchf]` 解析；读不到判红） |
| CR13 | 报告引用的夹具生成器不在仓库 | 已改（入库 `ci/visual/scenario/worldbox/item297-fixtures.py`） |
| CR14 | 报告命令里 `\\` 被 shell 当转义而非续行 | 已改（单个 `\`） |
| CR15 | FAR 点漏掉实体型居民 | 已改（并入 `ResidentRenderer.farEntityResidents()`，与名册共用顶点上限） |

## 复现方式

```
判据自测（纯 PIL 夹具，不占 MC 槽位）：
  python ci/visual/scenario/worldbox/item297-fixtures.py --out build/item297-fixtures
  for n in red green fakegreen frozen_ok bgonly; do
      python ci/visual/scenario/worldbox/item297_gate.py \
          --dir build/item297-fixtures/$n \
          --struct build/item297-fixtures/$n/struct.txt \
          --out build/item297-fixtures/$n-out
  done
  # 期望：red / fakegreen / bgonly = FAIL，green / frozen_ok = PASS

云端：
  gh workflow run visual.yml --ref item297-scale \
    -f scene=worldbox/item297 \
    -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
    -f gate_script=ci/visual/scenario/worldbox/item297-gate.sh \
    -f scaffold_ref=visual-v4
```

云端跑完必须核三件事（不能只看 verdict 行）：

1. 判据汇总里「画面区 off/on 差分」> 0（点真画出来了）；
2. `[pixel-far]` 的 `帧=` 跨两拍单调增（客户端一直在出帧）；
3. ②-4a / ②-4 / ②-4b 全绿。

## 已知限制

- ③ 段读的是 C 机位（正交俯视）的像素。按项目门禁口径，正交帧只适合做结构/诊断判据，
  像素级结论以结构读数（`[pixel-far]` 居民点/城点计数）为主。
- `FAR_UI_TOP_PX=60` 等 UI 边距按当前 HUD 布局写死；HUD 改版要同步。
- 帧计数只在 FAR 像素层渲染时自增（别的档位不产生 `[pixel-far]` 行），所以它只服务这一档的取证。
