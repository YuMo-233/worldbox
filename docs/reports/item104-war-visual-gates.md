# Item 104 尾巴：G168–G172 真机视觉组图（待补：视觉槽被独占）

## 结论先行

| 门禁 | 图 | 读数 | 结论 |
|---|---|---|---|
| G168 战线像素 | `g168-before.png` / `g168-after.png` | 未取 | **待补** |
| G169 血迹 10 秒淡出 | `g169-2s.png` / `g169-13s.png` | 未取 | **待补** |
| G170 破城火焰 | `g170-fire.png` | 未取 | **待补** |
| G171 行军虚线 | `g171-t0.png` / `g171-t1.png` | 未取 | **待补** |
| G172 近景不画线 | `g172-near.png` | 未取 | **待补** |

五组都没拍：2026-12-07 起本机 `mcgate` 的 visual 槽归「视觉槽扩容」那个工人独占（holder=`visual-spike-nodp`），
本任务不许 acquire、不许排队、不许重试。取证脚本已写完入库，槽还回来后 `python tools/g104_war_gates.py all`
一条命令出五组图 + 读数，把读数补进下面各节、`GATES.md` 的 G168–G172 从 `[ ]` 改 `[x]` 即可。

已验部分（G163–G167）与本次合并后的重跑读数见文末「已验事实」。

## 复跑方式（槽还回来之后）

```sh
# 1. 取槽 + 起客户端（只这一条，退出码 4/5/6 就等，绝不 --force，绝不并发第二个）
D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project "C:/Users/Administrator/orca/workspaces/小游戏mod/sculpin" --port 25622 --hold 45 --timeout 480

# 2. 一个世界跑完五组：造世界 → 宣战 → 拍 G168 → 出军拍 G171 → 打一仗拍 G169/G170/G172
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/sculpin"
set PYTHONUTF8=1
set PYTHONIOENCODING=utf-8
python tools/g104_war_gates.py all          # 图落 docs/debug_shots/war/gates/，读数落同目录 readings.json

# 3. 收工
mcadb stop
mcgate release --holder "mcadb:sculpin" --kind visual
```

单跑某一组用 `python tools/g104_war_gates.py setup` 留状态，再 `g168` / `g171` / `battle`；
只想重算已落的图用 `measure`。脚本的机位、坐标、判据都从 `gates/_state.json` 读，重跑得同一套读数。

## 脚本口径（踩过的坑写在脚本头部注释里，这里是结论）

- 进世界第一步 `worldbox sim speed 0`；每发一次 `sim tick` / `setup *` 都要再补一次 —— `setup go` 会把速度改回 1，
  不补就跑飞（实测冲到第 99 天 27 座城，盘上没地可建）。
- `/worldbox setup three <seed>` 之后必须 `/worldbox setup go`，否则屏幕上留绿色选框 + 红字「不可建立」，
  像素统计全废。
- 不用 `/worldbox view force overview|near`（屏幕上方压横幅）；保持 `force auto`，靠相机高度分：俯瞰抬到
  海平面+120 以上，近景降到离地 25~35 格（脚本用 `probe_near_camera` 从 y=145 往下试到画面真可见为止）。
- 通道分工：`/worldbox view …` 在**客户端**命令树 → `capture.py cmd`；`worldbox sim/diplo/settle/tp` 是**服务端**
  指令 → `capture.py pcmd`。混用只会静默失败。
- 日志读法：`run/logs/latest.log` 是 UTF-8，按 `decode('utf-8', errors='replace')` 读；特意不退回 gb18030，
  免得中文悄悄匹配不上。
- 出兵方必须选人口 ≥ 100 的 AI 城：`SettleService.SETTLE_POPULATION = 20` ⇒ 玩家新城驻军 2 <
  `SimRules.ATTACK_MIN_STRENGTH = 5`，出不了兵。`orderAttack` 只要求两支军队分属两国、兵力够，
  但战线要 `wars()` 非空 ⇒ 得先 `diplo send DECLARE_WAR` 再 `sim tick 6`（5 天备战期后才是 `Stance.WAR`）。
- 战场必须挑陆地：水面 / 陡坡不被 `TerritoryClaim` 宣称 ⇒ 两国不接壤 ⇒ `line=0`，战线根本不会画。

## G168：战线像素（待补）

- 命令：`python tools/g104_war_gates.py g168`（`all` 里的第一段）。
- 图：`docs/debug_shots/war/gates/g168-before.png`（宣战前一帧）、`g168-after.png`（宣战后同机位、同模拟）。
- 判据：`before` 里精确 `#D32F2F` 容差 12 的像素数 = 0；`after` 里同色 > 0；两帧都记 `view war` 读数，
  `after` 的 `wars=` 必须 ≥ 1、`phase=OVERVIEW`。
- 像素读数：未取。
- `view war` 读数：未取（脚本会把 `wars= battles_live= stains= line= phase=` 原样写进 `readings.json`）。
- 结论：**待补**。

## G169：血迹 10 秒淡出（待补）

- 命令：`python tools/g104_war_gates.py battle`（与 G170 / G172 同一场战斗，同机位同冻结）。
- 图：`docs/debug_shots/war/gates/g169-2s.png`（战斗后 3 秒）、`g169-13s.png`（战斗后 13 秒）。
- 判据：与战斗前干净帧差分，血迹带 `(r-g>55)&(r>90)&(b<75)&(g<85)` 的像素数 2 秒那张 > 0、13 秒那张 = 0；
  `view war` 的 `stains=` 应为 35 → 0（每条痕迹 35，破城痕迹 40）。血量按墙钟走（`WarArtLayer` 用
  `System.nanoTime()`），`sim speed 0` 不影响淡出。
- 像素读数：未取（诊断侧已单独验过 `stains=35` → 13 秒后 `stains=0`，缺的是同机位像素证据）。
- `view war` 读数：未取。
- 结论：**待补**。

## G170：破城火焰（待补）

- 命令：同上 `battle`。
- 图：`docs/debug_shots/war/gates/g170-fire.png`（`captured=true` 那一帧）。
- 判据：与同机位战斗前帧做差后，flame 带 `(r>185)&(115<g<205)&(b<80)` 的差分像素 > 0，且该帧
  `view war` 的 `captured` 计数 > 0。裸 `#FFA000` 永远数到 0 —— 代码里 alpha 是 `220`×life，必然与地形混色，
  只能靠差分带统计。
- 像素读数：未取。
- `view war` 读数：未取。
- 结论：**待补**。

## G171：行军虚线（待补）

- 命令：`python tools/g104_war_gates.py g171`（宣战后出军，隔一天两帧）。
- 图：`docs/debug_shots/war/gates/g171-t0.png` / `g171-t1.png`。
- 判据：两帧虚线端点在屏幕上位移 > 0，且**线长变短**（终点固定在目标城），终点误差 ≈ 0；
  颜色是所属国 polityColor 半透明（alpha 140），与自家领土填充同 alpha，纯色掩膜分不开 ⇒ 用「与无虚线基准帧
  `g168-after` 差分」+ 几何投影量 bbox 与到目标城名牌的距离。
- 像素读数：未取（诊断侧只验到「`march-3.png` 里有『军队 2 · 6 → 前线城』名牌」，端点位/线长还没量）。
- `view war` 读数：未取（脚本读 `line=` 与诊断里附带的 `march0=起点→终点`）。
- 结论：**待补**。

## G172：近景不画线（待补）

- 命令：同上 `battle`（近景段）。
- 图：`docs/debug_shots/war/gates/g172-near.png`（透视近景，相机离地 25~35 格、pitch −20）。
- 判据：非血迹的纯红（`#D32F2F`）像素数 = 0（`WarArtLayer.render()` 里 `if (!overview) { releaseFrontline();
  releaseMarch(); return; }`，近景本就不画战线与虚线），但地上的血迹仍要数得到 > 0。
- 像素读数：未取（机制上成立，缺实拍）。
- `view war` 读数：未取（该帧 `phase=NEAR`、`line=0`）。
- 结论：**待补**。

## 已验事实（本次合 master 后重跑）

- 构建：`./gradlew build --console=plain` → `BUILD SUCCESSFUL in 13s`，产物 `build/libs/worldbox-1.0.0.jar`。
- 单测：`./gradlew test --no-build-cache --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 19s`，
  聚合 `build/test-results/test/*.xml` 得 **tests=361 failures=0 errors=0 skipped=0**。
- GameTest（1024 / 512 各 80 条）是合 master 前那次跑的读数，合完后没重跑：跑 GameTest 也要占机器实例槽，
  本轮槽被别的任务独占。
- 快照版本号在合并时重排：master 的 v6（对局阶段 + 非和平关系）保留，本分支的交战对表顺延成 **v7** 并挪到
  关系表之后，`decode` 同时接受 6 / 7（v6 老数据补空交战表）。
- 机制核对（读源码得到的、决定拍图怎么做的事实）：战线与行军虚线只在 `ViewState.progress() >= 0.5`
  （OVERVIEW）时画，血迹与火焰两段都画；`line=` 是**行军虚线数**不是战线数；`stains=` 每条痕迹 35、
  破城痕迹 40；`TP` 用原版 `/tp @s <x> <y> <z> <yaw> <pitch>`，`travel city` 报的是 MC 方块地面高度
  （该世界 y≈−6），近景画的是海平面 66 的远景网格地形。
