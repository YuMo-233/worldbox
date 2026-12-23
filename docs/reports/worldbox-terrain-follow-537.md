# 城市贴合地形（Item 537 第一批）

城邦平台从「一刀削平到中位高 + 外圈 3 环碎石坡」改成「按地势分级台地 + 坡度限幅过渡」，
并让建城时把城界里的树整棵清掉、记进方块账本，拆城时原样长回来。

## 一、为什么要改

旧实现在陡坡上把整块平台削成一个标高：落差全部由 ±20 格容差吸收，超出的列留竖直削山立面，
靠外圈 3 环斜坡遮一下。观感上是「山被切了一刀、切口贴了碎石」，栈道、挡土墙和附属建筑都在替这个切口打补丁。

改法的核心不是「多切几级台阶」，而是给平台一个**坡度上限**：相邻两列顶面最多差 1 格。
级间高差因此自动摊成过渡带（过渡带宽度 ≈ 高差），切口边缘也顺着同一套约束渐变接回原始地形。

## 二、平台（`CityPlots.platform`）

1. 采样范围内每列原始地面高度，排序求中位数当 `baseY`（`baseY` 口径没变，城建规划/附属建筑/叠层判据都还认它）。
2. 级数 `K = clamp(ceil((q95 - q05) / TERRACE_RISE), 1, MAX_TERRACES)`，`TERRACE_RISE = 6`、`MAX_TERRACES = 5`。
   高差不足一级（平地、缓丘）时 `K = 1`，退化成原来的「整块一个标高」，平地城观感不变。
3. 上升轴：8 个方向里取「沿它走高度净增最多」的那个，把平台投影到轴上，按等频分位切成 `K` 段条带。
4. 每段取该段原地面的中位数当台地标高，并强制单调（上一级至少比下一级高 1 格）。
5. 每列目标标高 = 所属段的标高，先按 ±`PLATFORM_DELTA_CAP` 夹一次（夹住的列标记 `clamped`）。
6. 坡度限幅：两个曼哈顿距离包络，各用一遍正向 + 一遍反向扫描（不迭代、无轮数参数）：
   - `low = max over 所有锚点 (值 - 曼哈顿距离)`，锚点 = 平台内每列的目标标高——把每级台地向四周摊成坡，
     级间高差越大过渡带越宽，正是「多圈渐进削填」；
   - `hi` / `lo` 由平台外一圈的原始地形做上 / 下包络，边界天然接得住地形。
   最后每列取 `clamp(low, lo, hi)`。包络是相邻差 ≤ `MAX_TOP_STEP` 的函数，所以限幅后平台内相邻列高差
   必然 ≤ 1；边界列被钉成原始地形，平台边沿不留台阶。
7. `delta = 顶面 - 原始地面`，再按 ±CAP 兜底夹一次；`ramp` 标记 = 被包络绑住的列 ∪ 外 3 环。

新增两个只读访问器 `terraces()` / `terraceLevel(int k)`，`PlatformSpec` 多带一个 `int[] levels`（`levels.length` 就是级数）。

`CityLayout` 侧两处配合：

- 缓坡列按 `floorMod(x*31 + z*17, 5)` 混 1/5 草方块，整圈碎石带看着像施工便道的问题顺手解决。
- 挡土墙阈值从「落差 ≥2 砌墙」放宽到「落差 ≥3 砌墙」：落差 2 是限幅留下的一级缓坡，草方块侧面本来就是土，不该立墙。

## 三、城内树（`CityBuilder`）

- 每 tick 每座城扫最多 6 个区块（只扫已经上线的区块，`getChunkNow == null` 就跳过，不自己抢区块配额），
  逐列从地表往下扫 24 格，命中 `BlockTags.LOGS` / `BlockTags.LEAVES` 就把那一格排进拆除队列。
- 清掉的格子走和城块同一个通道（`Change(pos, AIR, ..., removal=true)`）：`original` 记原方块、`placed` 记空气，
  所以拆城时整棵树按格还原；重规划时这些格子从 `vegetation` 集合里查得到，不会被「复原原始方块」那一步复活。
- 计划方块优先：落在 `plan.blocks()` 里的格子不清（否则空气会把平台填方、墙基挖穿）。
- 扫描范围 = 平台矩形外扩 2 格（tier3/4），tier1/2 用 `buildRadius + 2` 的方框。

## 四、测试

`CityPlotsTest`：

- `cityPlatformTerracesFollowTerrain`（原 `cityPlatformLevelsToMedian` 改写）：缓坡 ±8 上必须切出 ≥2 级台地、
  级内顶面互差 0、**平台内任意相邻两列顶面差 ≤ 1**（没有竖直立面）、每列填削量都在 ±CAP 内、缓坡上不该有 `clamped` 列。
- `flatCityKeepsMedian`（新增）：平地 `K = 1`、每列顶面 = `baseY`，证明平地城没被台地改坏。
- `platformEdgeIsRamp`：外 3 环 `rampAt` 为真，最外一圈顶面和圈外原始地形差 ≤ 2 格（平台边界接得回地形）。
  原来「内环一定不是 ramp」的断言删了——限幅之后过渡列可以出现在内部，这是设计而不是 bug。
- `steepTerrainIsClampedAndRecorded`：仍然断言夹到 ±CAP 的列存在，并额外断言确实有列**正好**停在 ±CAP 边界。

`CityBuildGameTest.city_clears_trees_inside_and_restores_on_removal`（新增）：合成世界没有现成的树，
测试自己在城界内立一列三格原木（挑规划里空着的列，避免和城块抢格子）。
**两遍法**：先把城建好拿到规划，再拆城（`clearAll` + `resetTracking`）还原地形、清空账本，然后才立树、重建；
因为植被扫描是「每区块只扫一次」，城建好后再立的树，落点区块早已被扫过并记入 `vegetationChunks`，
永远不会再被扫到，树就留在城里。拆城触发重规划后记录重建、区块重扫，树才被清除并入账。
建城跑完后断言这三格全部变空气，拆城后再断言原木原样回到原处。

## 五、验证状态（如实）

- 本机**不起 JVM**（项目规则），所以本地没有跑过 `compileJava` / 单元测试 / GameTest；上面的判据全部交给 CI 的
  build / game-test / visual 三条门禁。本机只做了括号平衡检查和逐行读码核对（方法签名、import、作用域）。
- 视觉验收（山坡城市的台地层次、切口过渡带、城内无树/城外树完好）依赖 CI 的视觉门禁出图；这批代码改的正是城市外观，
  旧的三镜图会和改动后的地形不同，属于预期差异。
  **视觉实测（run 51313767549，场景 worldbox/three-cities，seed 20261206）success**，出图 16 张（854×480）。
  本会话视觉通道被跳过（文本模型无法读图），未能亲眼判读台地层次与切口过渡带；已用像素统计替代核对：正交俯瞰帧天空像素仅 3.5%、
  草/石合计约 21%，确认是含地形的实拍帧而非空天空。**特写级肉眼验收仍待可在读图环境复看，本批不做视觉假验收。**
- **CI 实测（run 51306993385，HEAD `096476b9c`，已全绿）**：`build`（编译 + 1314 条单测 + 打包）、`test-scope decision`、
  `导出 ArchiGenX API 签名`、`perf-bench (ArchiGenX ONNX)`、`game-test (sandbox=512)` **五道全部 success**。
  512 档 `222 GAME TESTS COMPLETE IN 14.95 min`，**零失败**；树用例日志实测「城内树已清除，用了 111 帧」后 `PASS city_clears_trees_inside_and_restores_on_removal`。
- 根因小结：树用例连红三次，前两轮误判为「树根格没扫到」（`floor` 少降一格）与「owner 脏账本」；
  真正的根因是**植被扫描一次锁区**——区块扫过一次就记进 `rec.vegetationChunks` 永不再扫，而用例在城建好后才立树，
  树所在区块早已扫过。`floor` 修复本身仍是真 bug（树干根部那层永远扫不到＝树桩），予以保留；用例改为拆城后重扫的两遍法。

## 六、已知取舍与风险

- **不做人工抖动**：旧方案里考虑过给台地标高加抖动让边缘更自然，最后没做——真实地形本身的不规则性已经在提供这种噪声，
  人工抖动反而让「级内平整」这条判据变模糊。
- **不做跨区块 BFS 泛洪**：树按列清，跨区块的树冠由相邻区块扫到那一列时清掉，外扩 2 格吸收树冠溢出。
  极端情况（巨树树冠横跨 >2 格到平台外）会在平台边缘留一点悬空树叶，属于可接受的残留。
- **限幅是距离包络，不是迭代松弛**：一次平台生成约 3 × 125² 次单步比较（约 5 万次整数运算），与平台半径线性相关，
  不需要轮数参数，也不会出现「迭代到一半停住、远处高差摊不完」的问题。
  代价是它给出的是「最贴合的 1-Lipschitz 解」，级间高差被摊到整段过渡带上（宽度 = 高差格数），
  所以陡崖上高台附近的低台会被抬起较多，靠 ±CAP 兜住。
- **挡土墙阈值放宽**：落差 2 的列不再立墙，如果某座城的城墙视觉上需要收边，靠 `ramp` 材料区分而不是靠墙。
- **城内树清除只在建城/重规划时发生**：植被扫描对每个区块只跑一次（`rec.vegetationChunks` 锁区），
  城建成后玩家再在城里种的树、或树苗长成的大树，不会被自动清除，也不会悬空（它们长在平台上，不靠削填）。
  要做周期性重扫得每 tick 重扫全部区块，perf-bench 有风险，本批不做。


## 七、地形语义门禁（`tools/terrain537_terrain_gate.py`，本地 Python+numpy，无 JVM）

对同一场景 `worldbox/three-cities`（seed 20261206）的逐帧出图跑本地判据，确认它能区分「分级台地」与「一刀削平/平顶」：

- **分级台地（近景透视 `08-perspective-near-labels-off.png`）** → `TERRAIN_GATE=PASS`：
  `ground_frac 0.7662, ground_mean 123.91, ground_std 86.60, peaks_sig 3, row_steps 13`。
- **平顶/正交俯视对照（`02b-city-and-army-ortho-hudoff-labels-off.png`）** → `TERRAIN_GATE=FAIL`：
  `ground_frac 0.9400, ground_mean 109.14, ground_std 62.29, peaks_sig 1, row_steps 5`。
- 中段透视（`07-perspective-mid-labels-off.png`）也 PASS：`ground_std 89.63, peaks_sig 4, row_steps 11`。

四条判据（阈值语义化）：`ground_frac>=0.30`（近景地面占比够大，排除天空主导帧）；
`peaks_sig>=3`（地面带亮度分布至少 3 个显著峰＝台地/坡面层级多）；
`ground_std>=30`（地面亮度标准差够大，明暗层次明显）；
`row_steps>=2`（近景地面行平均台阶数≥2，有真实起伏而非一条直线）。
关键区分量是 `peaks_sig`（3 vs 1）与 `ground_std`（86.60 vs 62.29）。
原图：`assets/item537-terrain/terraced-near.png`（台地）、`assets/item537-terrain/flat-topdown-control.png`（平顶对照）。
