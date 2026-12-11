# Item 217：灾害放完看不出放了什么 —— 大面积画面表现

## 结论

三灾（火 / 瘟疫 / 地震）放完之后，受影响区域现在会留下**成片的方块痕迹**，不再只有原版粒子：

| 灾 | 画面上留下什么 | 实现 |
|---|---|---|
| 火 | 半径内地表整片换成**焦黑料**（`coal_block`），烟照旧由原机制冒 | `DisasterVisuals.burn` |
| 瘟疫 | 半径内地表换**病斑**（`sculk`）、地表之上的植被换**枯死**（`dead_bush`） | `DisasterVisuals.blight` |
| 地震 | 半径内**建筑方块直接移除**（变空气，不是变废墟），地形升降保留 | `DisasterVisuals.quake` |

## 改了哪些文件

| 文件 | 改了什么 |
|---|---|
| `src/main/java/com/yumo233/worldbox/god/DisasterVisuals.java`（新增） | 纯 Java 的改写内核：世界抽象成 `Grid`（`surfaceY` / `surfaceTile` / `aboveTile` / `set`），三种灾各一个入口；不引用任何 `net.minecraft` 类型 |
| `src/main/java/com/yumo233/worldbox/god/DisasterService.java` | 三条灾各挂一次画面改写；新增 `LevelGrid` 适配器把沙盘包成 `Grid`，`MAX_PAINT_COLUMNS = 20000` 的列预算；回执文本带上改写读数 |
| `src/test/java/com/yumo233/worldbox/god/DisasterVisualTest.java`（新增） | 纯逻辑单测，喂假网格数格子（9 个用例 / 35 条断言） |
| `tools/item217_disaster.py`（新增） | 判据读数工具：两张同机位 PNG → `changed_ratio` / `mean_abs`，阈值写死在文件头 |
| `ci/visual/scenario/worldbox/prep-item217-disaster.sh`（新增） | 运行时准备（yumoai 发布 + options 基线） |
| `ci/visual/scenario/worldbox/item217-disaster.sh`（新增） | 场景：造局、落机位、三灾各拍灾前/灾后（各带一帧重复图作噪声基线） |
| `ci/visual/scenario/worldbox/item217-disaster-gate.sh`（新增） | 判据薄壳：噪声基线 / 三灾受灾区 / 左缘对照 / 时间对照 / 改写读数，汇总 `verdict` |

**没改**：`SimEventKind`（灾害进事件日志是 Item 213 的范围）、灾害的连锁与存档逻辑、`GATES.md`（不入 git）。

## 表现是用什么手段做的

按项目里现成的两条路子，没有另起渲染体系：

1. **方块替换**（主手段）：服务端 `setBlock(flag=2)` 直接换真方块。沙盘近景画的是真方块（`ViewState` 的 NEAR 段，相机在海平面 +80 格以下），所以换掉的料直接看得见。
2. **地表口径取高度图**，不取「最高固体方块」：`DisasterVisuals` 认的「地表」来自 `SandboxHeightmapSender.map(...).topSolidAt`（生成器地形 + 雕塑/城市地坪补丁）。取最高固体方块的话，城里那一列的地表会变成屋顶，瘟疫就去染屋顶了。

### 为什么没有动远景调色板（这条边界要说清）

远景体素与像素风管线的颜色来自 `TerrainPalette` 的 6 个色号（`SEABED..SNOW`），色号由**高度**算出来。想让它也显示「焦黑 / 病斑」，得往调色板加色号——那要同时改
`sandbox_post.json` 的 uniform 数组长度（`TerrainColors[21]`、`TerrainSlots[7]`、`SeaIndex`）、
`sandbox_post.fsh` 的数组声明、`SandboxPixelLook.TERRAIN_SLOTS/SLOT_LO/SLOT_HI`，等于**新增一层渲染约定**，
正是本条「别为这个另起一套渲染体系」要避免的。而且新增基色的方向会和岩石/雪撞（灰度方向几乎重合，
会把整片岩石判成烧痕）。所以本条只做方块层；远景在真机上的观感由近景方块承担。

## 单测

`./gradlew build`（GitHub Actions `build` job）**SUCCESS**，`DisasterVisualTest` 全绿。

判据与阈值（半径 24 的圆在整数网格上正好 **1793** 列，πr² = 1809.6 的 99%）：

| 断言 | 阈值 | 取值理由 |
|---|---|---|
| 火：受影响区域焦黑格 | ≥ 1500 | 1793 的 83.6%。要「成片」而不是几个斑点；留出水面 / 悬空列的余量 |
| 瘟疫：受影响区域病斑格 | ≥ 1500 | 同上 |
| 瘟疫：植被层枯死格 | ≥ 700 | 棋盘格种一半植被时圆内约 897 列，盖住七成以上 |
| 地震：受影响区域建筑格 | = 0 | 建筑必须清空 |
| 地震：区域外建筑格 | 一格不动 | 对照：区域外不该变 |
| 三种灾的动作 | 全部落在半径内 | 对照：区域外不该变 |

实测（本地按同一份 `columns()` 数格子）：半径 24 平地上焦黑 **1793**、病斑 **1793**、枯死 **897**，
均远高于阈值。

## 云端画面

跑法（`visual.yml`，`worldbox/item217-disaster` 场景）：

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item217-disaster-visual \
  -f scene=worldbox/item217-disaster -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item217-disaster.sh \
  -f gate_script=ci/visual/scenario/worldbox/item217-disaster-gate.sh \
  -f timeout_minutes=90
```

场景做法：
- 世界种子 `20261206`，`/worldbox setup three` 造三国开局（三座城，自带建筑）。
- **一灾一座城**：灾害痕迹是写进方块的、留着不还原，同一块地放完火再放瘟疫，地面已经不是草皮、
  瘟疫染不上去。所以火用城 #1、瘟疫用城 #2、地震用城 #3。
- 机位：相机永远在目标点正南 50 格、离地 136（< 沙盘近景线 146，保证画的是真方块），朝北俯拍 55°。
- 灾害圆心**夹到盘内**：`setup three` 的三座城里两座落在角上（(1000,24) / (24,24)），
  半径 40 的圆盘会有四分之一落到盘外、根本染不到（实测瘟疫那组只有 0.3071，同一半径的火在盘心是 0.4378）。
  把圆心夹进 `[半径+4, 边长-半径-4]` 后三组齐平。
- 落位后先连拍两帧丢掉（热身）：llvmpipe 下区块流式加载，机位一挪要几十秒才画全。
- 每对拍四帧：`before` / `before-dup`（隔 8 s）/ 放灾 / `after` / `after-dup`。

判据（`tools/item217_disaster.py` + `item217-disaster-gate.sh`，阈值写死）：

| 判据 | 阈值 | 说明 |
|---|---|---|
| 受影响区域 `changed_ratio` | ≥ **0.35** | 受影响区域 = 画面 25%~75% × 25%~80%（受灾圆盘落在画面中央） |
| 受影响区域 `mean_abs` | ≥ **8.0** | 逐通道绝对差均值 |
| 左缘对照 `changed_ratio` | ≤ **0.05** | 画面 2%~12% × 35%~65%，离圆心 90 格开外 |
| 时间对照 `changed_ratio` | ≤ **0.05** | 不放灾、只等同样长的时间与加载 |
| 噪声基线 `changed_ratio` | ≤ **0.05** | 同状态连拍两帧，整幅 |
| 火-焦黑格 | ≥ **1000** | 服务端回执里的实际改写格数 |
| 瘟疫-病斑格 | ≥ **1000** | 同上 |
| 地震-移除建筑格 | ≥ **100** | 同上 |

阈值**事先写死，跑不出来改表现面积、不降阈值**（这一轮确实改过两次表现面积：瘟疫换更暗的痕迹料、
灾害圆心夹到盘内，阈值一次没动）。

### 读数（run `48694990849`，`verdict=GREEN`）

| 读数 | changed_ratio | mean_abs | 阈值 | 判定 |
|---|---|---|---|---|
| 火-受灾区 | **0.4350** | **25.91** | ≥0.35 / ≥8.0 | PASS |
| 瘟疫-受灾区 | **0.4690** | **20.29** | ≥0.35 / ≥8.0 | PASS |
| 地震-受灾区（有建筑的那块地） | **0.4887** | **14.95** | ≥0.35 / ≥8.0 | PASS |
| 火-左缘 | 0.0000 | 0.00 | ≤0.05 | PASS |
| 瘟疫-左缘 | 0.0000 | 0.00 | ≤0.05 | PASS |
| 地震-左缘 | 0.0000 | 0.00 | ≤0.05 | PASS |
| 时间对照 | 0.0036 | 0.43 | ≤0.05 | PASS |
| 火-基线 | 0.0002 | 0.01 | ≤0.05 | PASS |
| 瘟疫-基线 | 0.0000 | 0.00 | ≤0.05 | PASS |
| 地震-基线 | 0.0000 | 0.01 | ≤0.05 | PASS |
| 火-焦黑格 | **5025** | — | ≥1000 | PASS |
| 瘟疫-病斑格 | **5025** | — | ≥1000 | PASS |
| 瘟疫-枯死格 | 151 | — | ≥0 | PASS |
| 地震-移除建筑格 | **2508** | — | ≥100 | PASS |

即：受影响区域有近一半像素真的变了（火 43.5% / 瘟疫 46.9% / 地震 48.9%），
而同一帧的左缘、什么灾都不放的时间对照、以及同状态连拍，全都在 0.0036 以下 —— 不是全局抖动。
另外服务端回执里能读到「这一次到底换了多少格」：火 5025 格焦黑、瘟疫 5025 格病斑 + 151 格枯死、
地震 2508 格建筑被移除。

## 对照（改前的产物）

分支 `YuMo-233/item217-disaster-before` = 基线 `9ff7df7` + 只 cherry-pick 判据脚本与场景脚本
（**不含任何 Java 改动**），同一套场景、同一套判据（run `48695050907`，`verdict=RED`）。

| 读数 | 改前 | 改后 | 阈值 | 改前判定 |
|---|---|---|---|---|
| 火-受灾区 changed_ratio | **0.1241** | 0.4350 | ≥0.35 | **RED** |
| 瘟疫-受灾区 changed_ratio | **0.0002** | 0.4690 | ≥0.35 | **RED** |
| 地震-受灾区 changed_ratio | 0.4266 | 0.4887 | ≥0.35 | PASS |
| 火 / 瘟疫 / 地震 的改写读数 | **全部「缺」**（改前的实现没有这几句） | 5025 / 5025+151 / 2508 | — | **RED** |

**要说清楚的一点**：地震那一组的**纯像素差**在改前也能过线（0.4266）—— 原版地震抬压地形本身就会
动掉四成像素。所以「建筑被移除」这件事不能只靠像素差证明，判据因此加了第五组**读数**
（服务端回执里的 `建筑移除 N 格`）：改前那条日志根本不存在，改后是 2508 格。
地震那组的总判定靠这一条读数判红，报告不把它写成「像素差证明了建筑消失」。

## 证据出处（别把二手当实测）

「原版灾害是整片规则色斑铺开、不是粒子」这句话出自项目内调研文档
`docs/reports/visuals-research.md:48` 与 `:174-175`、`:278-280`。**那是二手归纳（对官方截图/视频的整理），
不是原版实机读数**。本条只把它当方向参考，没有据此宣称「与原版一致」。

## 已知边界

- **烟不进像素判据**：云端 `options.txt` 基线是 `particles:0`（全仓统一，为了同机位差分稳定），
  所以截图里看不到粒子。火的烟仍是原机制（`MAX_FIRE_PUFFS_PER_TICK` 每 tick 冒），残留靠焦黑方块体现。
- **远景调色板没扩**：理由见上。
- **建筑移除与 `CityBuilder` 账本**：移除的是方块本身；`CityBuilder` 的账本没有同步，城市后续
  **重新规划**（人口/等级变化触发）时会把该列重新铺一次。这属于「灾害怎么连锁」的机制侧（Item 200 / 213），
  本条不碰。
- **列预算**：`MAX_PAINT_COLUMNS = 20000`。默认半径（火 6 / 瘟疫 64 / 地震 16）都在预算内、整盘盖满；
  手动把半径开到几百格时按「离圆心由近到远」切，外圈不再染——一次性铺二十万格会把服务端卡住十几秒。

## 截图

云端产物在 workflow artifact `ci-visual-out/` 下，路径：

```
ci-visual-out/worldbox/item217-disaster/shots/
  warmup-a.png / warmup-b.png          （落位热身帧，丢掉不用）
  01-fire-before.png   / -before-dup.png   / 01-fire-after.png   / -after-dup.png
  02-plague-before.png / -before-dup.png   / 02-plague-after.png / -after-dup.png
  03-quake-before.png  / -before-dup.png   / 03-quake-after.png  / -after-dup.png
  04-control-before.png / 04-control-after.png
```

- 改后（GREEN）：run **48694990849**
- 改前对照（RED）：run **48695050907**
- 单测 / 构建：PR #101 的 `build` 与 `game-test` 两个 job 都 SUCCESS

截图只存盘，没有 Read 回看（人眼核图由主人这边做）。
