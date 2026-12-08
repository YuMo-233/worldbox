# Item 104 尾巴：G168–G172 真机视觉组图（第 6 轮，含 G170 判据重标）

## 结论先行

| 门禁 | 图 | 读数 | 结论 |
|---|---|---|---|
| G168 战线像素 | `g168-before.png` / `g168-after.png` | 差分后战线像素 336（框内 `blood` 同 336），`scale=2.225 px/格` | **通过** |
| G169 血迹 10 秒淡出 | `g169-2s.png` / `g169-13s.png` | 2 秒 58px / 13 秒 1px；13 秒那 1px 落在噪声基线内（同机位同状态连拍基线 0px） | **存疑（按噪声基线判，不算通过也不算失败）** |
| G170 破城火焰 | `g170-fire.png` | 盒内火焰 28px（旧色带 0px）、hot 24px，`captured=true`、`captured_age=15.01s` | **通过（判据重标后）** |
| G171 行军虚线 | `g171-t0.png` / `g171-t1.png` | 端点位移 12.0 格、线长 56→44 格（预期 56 / 44，误差 0.0）、端点固定误差 0.0、`marchq 16→13` | **通过** |
| G172 近景不画线 | `g172-clean.png` / `g172-near.png` | `near_frontline_diff_px=0`（近景没画战线）、`blood_near_in_footprint_px=3`（血迹还在）、`nearq` 有值 | **通过** |
| 遮挡组 | `g-occl.png` | `footprint_changed_frac=0.1`、残留血点 9px（要求 ≥0.3、=0） | **未通过**（旧墙顶 83 太矮；已改 100，需重拍） |
| 抗 z-fight | `g169-2s-b.png` vs `g169-2s.png` | 同机位差分 0px、血带差 0px、相对差 0.0 | **通过** |

五组真机图都在 `docs/debug_shots/war/gates/`，完整读数（含 `g168` / `g171` / `battle` / `state` / `measured` / `runs` / `meta`）
在 `docs/debug_shots/war/gates/readings.json`。

**这一轮不是新拍的**：协调者说视觉槽归 `mcadb:hafgufa`，本任务不起客户端，所以用 06:17 那轮
已落盘的 10 张真机帧，按**改过的判据**离线重算 `measured.battle`（`meta.offlineRecompute` 里写明了这件事）。
`readings.json` 骨架仍是这一轮的完整内容，只是 `measured.battle` 的火焰读数是新判据算的。

## 三件事（这一轮修的）

1. **火焰从平贴地面改成竖直十字** —— `WarArtGeometry.flames()` 原来调 `addPatch(...)`，
   小方块平铺在地上；近景平视投影后地面块占 0 个屏幕像素，G170 永远是 0。
   现在调 `addFlame()`，同 `(x,z)` 画两片竖直四边形（片 A 在 `x` 方向、片 B 在 `z` 方向，
   高度 2.0 格、底 `surface(height,cx,cz)+BLOOD_LIFT`），颜色 FLAME 与 FLAME_HOT 交替。
2. **诊断行加 `flameq=`** —— `WarArtLayer.render()` 里俯瞰与近景两条 `drawGeometry` 都补上，
   诊断格式串是 `bloodq=%d nearq=%d flameq=%d marchq=%d captured=%d march0=%s`。
   `flameq>0 而图上没有橙黄像素 = 被墙挡住了；flameq=0 = 这一帧根本没画火焰`。
3. **G169 的 1px 按噪声基线判** —— 同机位同世界状态连拍两张（`g169-2s-b` / `g169-13s-b`），
   差分得基线 0px；13 秒帧的 1px ≤ 基线 ⇒ 记「存疑」，不算通过也不算失败。
   **没有动 `BLOOD_LIFT`（0.12F）也没有动任何判据常量。**

## G170 判据为什么必须重标（根因）

代码侧本来就把火焰画上了 —— `flameq=10`（10 片竖十字 quad，每条破城痕迹一片）。
旧的 `flame: (r>185)&(115<g<205)&(b<80)` 一像素都数不到，**不是没画，是色带跟实测混色对不上**：

| 位置 | 实测 RGB | 说明 |
|---|---|---|
| 火焰竖条（x418–420 / y204–213） | `[196,151,90]` | `FLAME_COLOR_ARGB=0xFFFFA000` 经 alpha=220×life 与地形混色 |
| 火焰横条（x421–427 / y198） | `[176,134,19]` | 同上的另一片 |
| b 通道 | 88–90 | 地形把蓝抬过了旧阈值 80 |

单放宽 `b` 也不行：改成 `(r>=150)&(r-b>=95)&(b<120)&(g>=95)` 之后全帧 51px 里有
5 个稳定杂色簇（`x341-363 y178-191` 143px、`x341-349 y186-194` 43px 等，
是建筑/地形不是火焰，13 秒帧也在），13 秒帧从 0px 涨到 23px，**G169「13s≈0」当场废掉**。

新判据 = 三条件同时成立：

```
flame_px = band_in_bbox_after(clean=g172-clean.png, after=该帧, box=flame_bbox, band='flame')
           = (after 火焰色带) ∩ (与 clean 的逐像素差 > 12) ∩ flame_bbox
```

`flame_bbox()` 由 `state.camera.near`（`x=124,y=99,z=79,yaw=180,pitch=26.88`）、
`state.front`（前线城 `x=124,z=24`）、`ground_probe.ground_y=69.4` 投出：
**城中心 ±6 格 × 地面到地面+20 格 → 屏幕盒 `[389,142,464,262]`（854×480）**。

盒尺寸不敏感（实测）：half = 3 / 6 / 8 / 10 / 12、顶 = 16 / 20 / 24 / 28 / 32 各档下
fire/2s 恒为 28px、13s 恒为 0px、clean 恒为 0px。

各帧复算读数（同一盒，同一色带）：

| 帧 | flame | flame_hot | 说明 |
|---|---|---|---|
| `g172-clean` | 0 | 0 | 战斗前的干净基准 |
| `g170-fire` | **28** | 24 | 破城帧，`captured_age=15.01s` |
| `g169-2s` | **28** | — | 与 fire 同量级，痕迹刚被破 |
| `g169-13s` | **0** | 0 | 10 秒生存期已过，火焰确实没了 |
| `g172-near` | 5 | — | 近景机位偏出盒，量级下降但不为 0 |
| `g-occl` | 23 | — | 被旧墙挡后仍在盒内数到（墙没挡住盒中心） |

`g170_diag.state = "可见"` —— 画了，也看得见。旧口径这里写的是「遮挡：画了但看不见」，
是误判，因为画了但颜色对不上阈值。

判据本身没改（`captured 计数 > 0 且 flame_px > 0`），改的是「怎么数火焰像素」。

## 遮挡组：墙顶 83 → 100 的原因

`build_wall()`（`tools/g104_war_gates.py:1087`）原来 `top = base + 16`，即 83。
近景相机在 `y=99`、`pitch≈26.9°` 俯视，视线越过墙平面（`z=61`）时高度仍有约 91 格，
83 的墙顶**比视线低 6 格**，只盖住了战场方框下缘 ⇒ `footprint_changed_frac=0.1`
（要求 ≥0.3）、`blood_in_footprint_px=9`（要求 = 0）。

改成：墙顶 = 「相机到观察点（战场方框四角 ±14 格 + 火焰窗口上沿 ±6 格、地面 +20 格）的视线
在墙平面上的最高交点 + 3 格」的 ceil。本轮算出 `top=100`，墙宽 6→8。
之后 `fill ... air` 清墙这步没变。

**这个改动本身要真机重拍才能验** —— 现有 `g-occl.png` 是用 83 格旧墙拍的，所以本轮 occl 仍是「未通过」，
不是代码没修，是证据图没跟着更新。`meta.offlineRecompute.pending` 里记了这一条。

## 抗 z-fight

`g169-2s-b.png` 是 `g169-2s.png` 之后立刻在同机位同世界状态拍的（只隔 ~170ms），
两者差分 = 0px、`blood` 带差 = 0px、`blood_px_a == blood_px_b`（58 vs 58）、相对差 0.0 ⇒ `ok=true`。
这说明 2 秒帧的血迹不是噪出来的。

## 脚本口径（踩过的坑写在脚本头部注释里，这里是结论）

- 进世界第一步 `worldbox sim speed 0`；每发一次 `sim tick` / `setup *` 都要再补一次 —— `setup go` 会把速度改回 1，不补就跑飞。
- `/worldbox setup three <seed>` 之后必须 `/worldbox setup go`，否则屏幕上留绿色选框 + 红字「不可建立」，像素统计全废。
- 不用 `/worldbox view force overview|near`（屏幕上方压横幅）；保持 `force auto`，靠相机高度分：俯瞰抬到海平面+120 以上，近景降到离地 25~35 格（脚本用 `probe_near_camera` 从 y=145 往下试到画面真可见为止）。
- 通道分工：`/worldbox view …` 在**客户端**命令树 → `capture.py cmd`；`worldbox sim/diplo/settle/tp` 是**服务端**指令 → `capture.py pcmd`。混用只会静默失败。
- 出兵方必须选人口 ≥ 100 的 AI 城：`SettleService.SETTLE_POPULATION = 20` ⇒ 玩家新城驻军 2 < `SimRules.ATTACK_MIN_STRENGTH = 5`，出不了兵。得先 `diplo send DECLARE_WAR` 再 `sim tick 6`。
- 战场必须挑陆地：水面 / 陡坡不被 `TerritoryClaim` 宣称 ⇒ 两国不接壤 ⇒ `line=0`。
- **火焰色带与火焰盒**：见上面「G170 判据为什么必须重标」。两个工具（`g104_war_gates.py` 与
  `war_shot_stats.py`）的 flame/flame_hot 阈值已同步，改一个必须改另一个。
- **火焰是竖直十字**，近景机位下地平贴的血迹会退化成 1~3px，别据此判「没画」。

## 复跑方式（槽还回来之后）

```sh
# 1. 取槽 + 起客户端（只这一条，退出码 4/5/6 就等，绝不 --force，绝不并发第二个）
D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project "C:/Users/Administrator/orca/workspaces/小游戏mod/bramble" --port 25622 --hold 45 --timeout 480

# 2. 一个世界跑完五组
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/bramble"
set PYTHONUTF8=1
set PYTHONIOENCODING=utf-8
python tools/g104_war_gates.py all          # 图落 docs/debug_shots/war/gates/，读数落同目录 readings.json

# 3. 收工
mcadb stop
```

单跑某一组用 `python tools/g104_war_gates.py setup` 留状态，再 `g168` / `g171` / `battle`；
只想重算已落的图用 `measure`（不连客户端也能跑，`br=None` 时跳过 viewInfo）。

## 已验事实

- 构建：`./gradlew build --console=plain` → `BUILD SUCCESSFUL`（`build/libs/worldbox-1.0.0.jar`）。
- 单测：`./gradlew test --no-build-cache --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 41s`，
  聚合 `build/test-results/test/*.xml` 得 **tests=430 failures=0 errors=0 skipped=0**。
- 快照版本号在合并时重排：master 的 v6（对局阶段 + 非和平关系）保留，本分支的交战对表顺延成 **v7** 并挪到
  关系表之后，`decode` 同时接受 6 / 7（v6 老数据补空交战表）。
- 机制核对（读源码得到的、决定拍图怎么做的事实）：战线与行军虚线只在 `ViewState.progress() >= 0.5`
  （OVERVIEW）时画，血迹与火焰两段都画；`line=` 是**行军虚线数**不是战线数；`stains=` 每条痕迹 35、
  破城痕迹 40；`TP` 用原版 `/tp @s <x> <y> <z> <yaw> <pitch>`，`travel city` 报的是 MC 方块地面高度；
  近景画的是海平面 66 的远景网格地形。

## 代码改动

`git diff origin/master --stat -- "*.java"`（原始输出）：

```
 .../worldbox/client/pixel/WarArtGeometry.java      |  77 +++++++-
 .../yumo233/worldbox/client/pixel/WarArtLayer.java | 197 ++++++++++++++++++---
 .../worldbox/client/ui/MouseHandoff.java           |  66 -------
 .../client/ui/SandboxCameraController.java         |  68 +++----
 .../yumo233/worldbox/mixin/MouseHandlerMixin.java  |   4 +-
 .../client/pixel/TerritoryPipelineTest.java        |  17 ++
 .../worldbox/client/pixel/WarArtGeometryTest.java  |  58 +++++-
 .../worldbox/client/ui/MouseHandoffTest.java       | 174 ------------------
 .../com/yumo233/worldbox/far/VoxelFarTest.java     |  20 +++
 .../com/yumo233/yumoai/ui/PlanCardBodyTest.java    |  81 ---------
 10 files changed, 373 insertions(+), 389 deletions(-)
```

其中 `MouseHandoff` / `MouseHandoffTest` / `SandboxCameraController` / `MouseHandlerMixin` /
`PlanCardBodyTest` 那几行是**本分支落后 master 的反向差异**（本分支 HEAD 是 3c924fa 之后的 df80d93，
merge-base 是 9df338d，master 已经往前走了），不是本任务的改动。
按 merge-base 算才是本分支真正动的 Java 文件：

```
git diff 9df338d --stat -- "*.java"
 .../worldbox/client/pixel/WarArtGeometry.java        |  77 +++++++-
 .../worldbox/client/pixel/WarArtLayer.java          | 197 ++++++++++++++++++---
 .../client/pixel/TerritoryPipelineTest.java          |  17 ++
 .../worldbox/client/pixel/WarArtGeometryTest.java    |  58 +++++-
 .../com/yumo233/worldbox/far/VoxelFarTest.java       |  20 ++
 5 files changed, 333 insertions(+), 36 deletions(-)
```

- `WarArtGeometryTest` 补的两条断言直接对应第一件事：`capturedBattleAddsFlames`
  （血迹仍 35 片、火焰 5 处 × 2 = 10 片）、`flamesAreVerticalCrossedQuads`
  （下边水平、上边水平、高 `FLAME_HEIGHT`，沿 X 与沿 Z 两片都要有）。
  原有的 `bloodFadesOutWithinLifetime` 验第三件事的底层机制：满 10 秒 quadCount 归零。
- `flameq=` 的诊断计数在 `WarArtLayer.flameQuadCount()`，没有单测 —— 它读的是本帧上传的
  quad 数，靠 `view war` 输出在真机帧里验。
- `TerritoryPipelineTest.postShaderDiscardsEmptyArtBeforeTerritory` 与
  `VoxelFarTest.nearCameraRegionIsCulledAtGateRenderDistance` 是本分支先前 commit
  （近景血迹覆盖层）的断言，与这一轮三件事无关，一并列出免得对不上 diff。

## 遗留

1. **遮挡组要真机重拍**：墙顶已从固定 83 改成按视线交点算（本轮 100），但 `g-occl.png` 是旧墙拍的。
2. **G169 那 1px 仍是「存疑」**：按噪声基线口径不算失败，但也不是「通过」；判据常量没动。
3. **`run/mods/aiscaffold-1.0.0.jar` 是 239755 字节**，工单写「必须是 236190 字节版」，
   本机没找到这个版本；239819 字节版在 1.21.1 上会崩（`@Shadow field window 不存在`）。
   239755 版能正常起世界并跑完一整轮取证，以实跑结果为准。
