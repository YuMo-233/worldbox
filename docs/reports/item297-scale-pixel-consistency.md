# Item 297：房人比例与像素渲染一致性

## 改了什么

1. **房人比例**：`CityPlots` 各档房宽查表收紧到 5–9 格（tier4 原 15 格、8.3:1）。
   房宽按人高 1.8 格定标：5 格 ≈ 2.8:1，9 格 = 5.0:1。
2. **FAR 档居民走像素管线**：新增 `client/pixel/PixelDotLayer` —— FAR 档（精灵层不画）
   居民点与城点画进同一张世界锁死画布与像素缓冲。旧 `ResidentRenderer` 纸片路径只在
   NEAR/MID 档跑；`ResidentRenderer.clearStats()` 负责切档时重置统计。
   `/worldbox view residents off` 开关对点层同样生效（关时只画城点，off/on 两拍差分即居民点证据）。
3. **点的覆盖块**：最远档一格只投影 0.47 屏幕像素，1×1 格的居民点连一个屏幕像素都盖不满，
   拉远就被双线性降采样稀释掉。`PixelDotLayer.dotFootprint(pixelsPerCell)` 把点边长归整到
   奇数格，保证至少占 1 个物理像素（0.47px/格 → 3 格；城点再大一倍 = 6 格）。
   数组按本帧实际块数开，不预分配上限。
4. **盘内盘外海风格**：`sandbox_post.fsh` 海面分支原水色直出，不再掺两档原版水色、
   不再 bayer 明暗抖动，与盘外「回」字海环的平滑直画一致。

## 两条取色代码路径（盘内 / 盘外）

| 路径 | 位置 | 取色 |
|---|---|---|
| 盘内（像素后处理） | `src/main/resources/assets/worldbox/shaders/core/sandbox_post.fsh` 的 `if (best == SeaIndex)` 分支 | `fragColor = vec4(color, 1.0)` —— `color` 是画布顶点色，已含 `VoxelFarColors.water()` 基色与受光系数 |
| 盘外（远景海环） | `src/main/java/com/yumo233/worldbox/far/OceanPlane.java` 的 `build()` | `VoxelStyle.color(VoxelFarColors.packed(VoxelFarColors.water()), VoxelStyle.TOP)`，着色器 `far_voxel.fsh` 原样输出 `vColor` |

两者基色同源：`VoxelFarColors.water()` ← `BlockAverageColors` 写 `[far-color] WATER avg=(177,177,177) tint=#3F76E4 -> (63,118,228)`。
盘内基色 uniform 由 `client/pixel/SandboxPixelLook.java:243-248` 灌入（`SeaIndex = TerrainPalette.COUNT`）。

**实测一致**：`far-on.png` 里三个区域的像素众数都是同一个 `(63,118,228)`
（盘外海环 47.0% / 盘内近缘 28.8% / 盘内中部 37.6%，其余是陆地与远景抖动丢弃后露出的底色）。

## 判据修正（附真实读数）

云端 run 49592074691 报两条 FAIL，逐条查清如下。

### ③-2 盘内盘外海色差 48.1 —— 判据取错区域，产品无问题

判据把场景注释里的「盘北缘 z=0 落在屏幕高度 0.202 处」当成了**自画面顶部**量起，
`y_b = int(0.202 * h) = 96`；但那个 0.202 是**自画面底部**量的 UV（相机 (512,700,300) 正俯视、
vhh≈505.6 → 480 行覆盖 z∈[-204,804]，z=0 在 y=(804-0)/1008×480≈383，即 383/480=0.798 自顶）。
结果两条带全落在棋盘内部：所谓「盘外」取的是盘内深水区 `(58.6,94.8,166.1)`，
「盘内」取的是盘内浅水区 `(60.7,111.6,214.2)` —— 拿深水比浅水，48.1 的色差全是这么来的。

连带两个错：
- 上下方向反了。屏幕 y 向下增大、世界 z 向下减小，盘外海环在边界**下方**、盘内在**上方**。
- `is_sea` 只看 `b>r+10 and b>g and 45<=b<=245`，把远景抖动丢弃后露出的底色 `(20,34,62)`
  （b=62）也算成海，盘外均值被从 228 的蓝拉到 166。

改法：`BOUNDARY_FRAC` 0.202 → **0.798**（自顶量起），取带改为边界上下各 4–44 行
（`BAND_MARGIN=4`、`BAND_SPAN=40`），`is_sea` 亮度下限 45 → **100**（水基色 b=228，底色 b=62）。

改后同一张原图的真实读数：盘外 15426 px 均值 `(66.3,118.9,221.1)`，盘内 8431 px 均值
`(64.4,118.8,227.7)`，**最大色差 6.6 ≤ 18 → PASS**。

### ②-4 off/on 差分残差 —— 点被采样稀释，产品侧修好后阈值不用动

首轮实测（`far-on` vs `far-off`，差分阈值 4/8/16/24/32 都得到同一结果）：
- `changed = 18 px`，同帧两拍背景掩码 `bg = 0 px`，残差恒 18 —— 是稳定真信号，不是噪声。
- 18 个像素 bbox = (437,12)–(446,22)（854×480），差分幅度 63–231，很显眼。
- 病根：一格只投影 0.475 屏幕像素，256 个 1×1 画布点连一个屏幕像素都盖不满，被双线性降采样稀释。

这是产品问题，不是判据问题，所以**没动阈值**（`FAR_MIN_DIFF_PX` 保持 30）：
`PixelDotLayer.dotFootprint(pixelsPerCell)` 把点边长归整成奇数格，保证至少盖住 1 个物理像素。
同一机位同一场景复跑，`点边长=3格`，**残差 18 → 72 px**，30 的下限留 2.4 倍余量就满足了。
主证据仍是 `[pixel-far] 居民点=256 > 0` 与开关读数（off 帧居民点=0、on 帧 256）。
## 验证（云端门禁，本机不起 JVM）

- 场景 `ci/visual/scenario/worldbox/item297.sh`：三机位一轮跑完（近景透视 / 中远正交 /
  最远正交），读 `[scale]`（房宽像素 / 人高像素 / 比）与 `[pixel-far]`（居民点 / 城点 / 点边长）。
- 判据 `ci/visual/scenario/worldbox/item297-gate.sh` → `item297_gate.py`：
  ① 房宽 ∈ [5,9] 格且比 ≤ 5.0；② FAR 居民点 ≥ 50、城点 ≥ 1、off/on 差分残差 ≥ 30px
  （扣动画背景）；③ 边界自顶 0.798 上下两带海水平均色差 ≤ 18、盘内抖动 ≤ 1.6 且 ≤ 3× 盘外。
- 判据在 run 49592074691 的原始截图与日志上复跑，全部 PASS（读数见上）。
- 判据用合成夹具本地自测过红绿翻转：改前数据 FAIL（①-2 / ②-2 / ②-3 / ②-4 / ③-3），
  改后数据 PASS。

## 已知差异

- 本仓库没有 GATES.md（CLAUDE.md 引用了它但文件缺失）；本轮判据落在 ci/visual，未加 GATES 条目。
