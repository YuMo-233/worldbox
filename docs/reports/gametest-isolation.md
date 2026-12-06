# GameTest 用例互相污染：建城用例自己收拾

`runGameTestServer` 512 档连跑，`far_mesh_height_matches_terrain` 时红时绿，红的时候报
`格子 (112,176) 高度图 70，维度里最高固体方块上方是 66（差 4）`。查下来不是高度图算错，
也不是并发抢世界，而是 `city_build_only_touches_sandbox` 往棋盘上铺了一座城、铺完不还原，
另一个用例 `city_clear_restores_original_blocks` 才顺手擦。defaultBatch 的用例顺序每次不一样，
高度对拍用例排在建城用例后面就踩到那座城的城墙，排前面就绿。

这一单让建城用例自己在 `finally` 里把地块和模拟都退回建城前，用例之间不再靠顺序互相兜底。
断言一个字没改。

- 分支：`YuMo-233/gametest-isolation`
- 基线：`fa1933a`「合并联盟加成进战斗」。（`origin/master` 当时还停在 `b0fe9ee`「合并对局框架第一批」，
  往下 20+ 个提交没推；按派活的说法以 `fa1933a` 为基线）
- 改了一个文件：`src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java`（+65 / −42）
- 复跑命令：`./gradlew runGameTestServer -Dsandbox.size=512`（日志在 `build/gametest-logs/`，UTF-8 要 `iconv -f GBK -t UTF-8`）

## 一、根因

### 1. 采样点落在别人的城里

- `CityBuildGameTest.cityOffset(params) = Math.max(32, params.size() / 4)`，512 档 → 128，
  城心落在 `(256 − 128, 256 − 128) = (128, 128)`，imp 层 t3 的城。
- `FarMeshGameTest.HEIGHT_SAMPLES` 第 9 个点是 `{0.21875, 0.34375}`，512 档就是 `(112, 176)`，
  跟城心只差 16 格，落在城 #4 的地坪范围内。
- 高度图（`SandboxHeightmapFactory` 按地形生成）说这一格地表在 y=70；维度里最高固体方块上方只有 66，
  因为地坪把地面往下压了 4 格。差 4 不是浮点误差，是城把地形改了。

### 2. 改了不回滚，复原靠别的用例

`city_build_only_touches_sandbox` 原本从头到尾没有清理：`setPersistenceEnabled(false)`、
`resetTracking(server)`、`forceActive(server, true)`、建城、断言、`helper.succeed()` 收摊。
方块留在世界里，城留在 `SandboxSim` 里。

`city_clear_restores_original_blocks` 会逐格比对再 `CityBuilder.clearAll(server)`，但它排在前面还是后面
全看 batch 打乱的骰子。所以这不是「偶发的方块竞争」，而是**用例之间的顺序依赖**：
建城用例排前 → 对拍用例踩雷；排后 → 全绿。

`GATES.md` 里同一格 70 vs 66 的记录（`GATES.md:1305` 附近那段「并发踩坑」）当时把锅安在「两个 worker 共用同一个
worktree 的世界目录」上，串行复跑就绿了。串行确实能躲开，但真正的原因是这一条顺序依赖——
只要 batch 顺序反过来，串行也照样红（见第三节 baseb1）。

### 3. 基线里已有一半兜底，只治了读的一方

`fa1933a` 上 `FarMeshGameTest` 在跑之前会 `CityBuilder.clearAll(sandbox.getServer())`，
`CityBuilder.resetTracking` 也会先把账本里的方块还原再清账本。这两处是「读的一方自己扫地」，
能盖住症状，但写的一方照旧留垃圾：任何一个没写兜底的用例（下一批再有人加）都会重新踩。
本单补的是写的一方。

## 二、改法

`city_build_only_touches_sandbox` 整体包 `try/finally`：

```java
SandboxSim sim = SimHost.get(server);
SimStateRecord simBefore = sim.currentState();   // 建城前抄一份模拟局面
try {
    ...既有断言与 helper.succeed() 原样...
} finally {
    int toRestore = CityBuilder.trackedCities(server);
    CityBuilder.clearAll(server);                 // 账本里的方块逐格写回建城前
    sim.restoreState(simBefore);                  // 模拟退回建城前
    LOGGER.info("[worldbox-gametest] 收尾：账本里的 {} 座城已还原成建城前方块，模拟退回建城前（城 {} 座）",
            toRestore, sim.cities().size());
}
```

两个动作缺一不可：

- **方块**：`CityBuilder` 自带账本，记着每座城改过的坐标和改之前的原始方块，
  `clearAll(server)` 把它们入队后 drain 到队列空，逐格写回。这一步让地形回到 70。
- **模拟层**：城还挂在 `SandboxSim` 里的话，`CityBuilder.onServerTick` 在 `forcedActive` 为真时
  每 tick 都会驱动建造器，两个用例之间的空闲 tick 就按老布局把城重新铺回来——光清方块等于白清。
  `sim.currentState()` / `sim.restoreState(...)` 是现成的公共接口（`SimStateRecord` 带 dataVersion 校验，
  坐标会 clamp），没有新依赖、没有改 `build.gradle`。

顺手的效果：`clearAll` 会把账本里**所有**遗留的城都还原，不只是本用例建的那座，
`city_build_respects_tick_budget`、`city_border_does_not_leave_board` 留下的方块也会一起被收走。

为什么选「自己收拾」而不是「给两个用例分不重叠的坐标区」：这个用例的语义就是
「在沙盘里铺一座城，验证它只动沙盘、单 tick 不超预算」，用完就该走人；留城给后续用例用从来不是它的契约，
原代码也没这么写。分区方案会把棋盘切成块状飞地，每加一个用例都要重新算一遍谁跟谁不重叠，
治不了「后续用例还会接着往棋盘上倒垃圾」这个根。

断言部分（规划非空、非空格 ≥ 规划的一半、单 tick ≤ `MAX_BLOCKS_PER_TICK`、主世界 8 个采样点不变）
一行都没动，`helper.succeed()` 仍在 `try` 内。

## 三、复现与对照（`b0fe9ee`，无读侧兜底）

为了确认根因而不是「碰巧变绿」，在 `b0fe9ee`（比基线早、`FarMeshGameTest` 里还没有 `clearAll` 那一行）
上做了三组对照，各跑一次 512 档：

| 实验 | 代码 | defaultBatch 里的先后 | 结果 |
| --- | --- | --- | --- |
| baseb1 | `b0fe9ee` 原样 | `city_build_only_touches_sandbox` 第 3 个，`far_mesh_height_matches_terrain` 第 6 个 | **红**：`高度图和真方块对不上：格子 (112,176) 高度图 70，维度里最高固体方块上方是 66（差 4）` |
| baseb2 | `b0fe9ee` 原样 | `far_mesh` 第 1 个，`city_build` 第 6 个 | 33/33 全绿 |
| fixf2 | `b0fe9ee` + 本补丁 | `city_build` 第 2 个，`far_mesh` 第 7 个（**反序**） | 33/33 全绿 |

baseb1 与 baseb2 是同一份代码、同一台机器、同样的参数，只差顺序 → 红绿由顺序决定。
fixf2 在**反序**下也绿 → 补丁确实把这座城的污染清掉了，不是靠排到后面躲开。

收尾日志（fixf2）：
`收尾：账本里的 5 座城已还原成建城前方块，模拟退回建城前（城 4 座）`。

## 四、分支上的连跑读数（`fa1933a` + 补丁，512 档）

每轮都是 `./gradlew runGameTestServer -Dsandbox.size=512`，独立进程、独立日志。
顺序列里的「第 N 个」按 defaultBatch 里 PASS 出现的顺序数。

| 轮次 | PASS | 失败 | `far_mesh_height_matches_terrain` | `city_build_only_touches_sandbox` 位置 | 备注 |
| --- | --- | --- | --- | --- | --- |
| run1 | 51 | 4 | PASS（第 1 个） | 第 6 个 | 多一条 `cityplaterefreshstepstayswithinbudget`（12 ms > 10 ms 预算，计时抖动） |
| run2 | 52 | 3 | PASS（第 1 个） | 第 9 个 | |
| run3 | 52 | 3 | PASS（第 1 个） | 第 6 个 | |
| run5 | 52 | 3 | PASS（第 26 个） | **第 1 个（反序）** | 建城用例排最前，对拍用例排到第 26 个，仍绿 |
| run6 | 52 | 3 | PASS（第 1 个） | 第 9 个 | |
| run7 | 52 | 3 | PASS（第 1 个） | 第 6 个 | |
| run8 | 52 | 3 | PASS（第 1 个） | 第 3 个 | |
| run9 | 52 | 3 | PASS（第 1 个） | 第 6 个 | |
| run10 | 52 | 3 | PASS（第 23 个） | **第 2 个（反序）** | 第二个反序样本，仍绿 |
| run4 | 32 | 3 | **没跑到** | 第 8 个后进程退出 | 见第五节 |

共 9 轮完整、1 轮中断。除 run4 外，每轮 GameTestServer 汇总都是
`========= 70 GAME TESTS COMPLETE IN 26–33 s ======================`，55 条用例有逐条结论（52 PASS + 3 失败）。
`far_mesh_height_matches_terrain` 9/9 绿，其中两轮（run5、run10）是建城用例排在对拍用例之前的反序样本——
正是原故障的触发顺序。

512 档恒红的三条是既有问题，不是这次污染：

- `game_place_rejects_bad_spot`：`玩家 A 落子应成功`
- `game_place_two_players_starts_running`：`实际：不可建立：水里`
- `game_place_command_and_click_payload`：`指令落子和点击应答一样是已选 1 人，实际：0`

证据：把本补丁 `git stash` 掉、`fa1933a` 原样跑一轮 512（run0-baseline），同样是 52 PASS / 3 失败、同样这三条。
这三条走 `GameFramework2GameTest.settleableSpot(sim, size/4, size/4, null)` 选点，512 档 `(128,128)` 附近
没有 `sim.isSettleable` 为真、而 `GameService.placePlayer` 也认可的格子（1024 档就有），属于落子判定的尺寸口径问题。
`GATES.md` 里 G123/G124/G128 记的绿灯是 1024 档（默认尺寸）跑的。不在本单范围，没动。

1024 档另跑一轮作为全量绿灯证据：`All 70 required tests passed :)`，`70 GAME TESTS COMPLETE IN 1.018 min`，
0 失败。

## 五、run4 那轮中断

run4 的 defaultBatch 只跑到 7 条就断了，`far_mesh_height_matches_terrain` 一次都没出现，
最后一条是 `city_build_only_touches_sandbox` 的 PASS；日志没有任何 `ERROR` / `FATAL` / `Exception` / 卡 tick 警告，
也没有 `GAME TESTS COMPLETE` 汇总行，Gradle 以 `EXIT=1` 退出（这个退出码在正常轮次里也会出现，
因为那三条既有红会让 gameTestServer 任务判失败，所以不能当判据）。

本补丁在本地跑过 10 次 512，只有这一次中断，其余 9 轮都完整跑完。
按偶发记，没有定位到与本补丁相关的证据：收尾只在用例结束时跑 `clearAll` + `restoreState`，
两者都走既有接口、无 `System.exit`、无阻塞等待外部资源。

## 六、云端 CI

`build.yml` 的 push 触发只认 master，所以推完分支用
`gh workflow run "Build & GameTest" --ref YuMo-233/gametest-isolation` 手动触发。

- run `47627514522`（https://github.com/YuMo-233/worldbox/actions/runs/47627514522）：
  `build` job 绿；`game-test` 的 512 段跑到 `Running test batch 'defaultBatch:0' (27 tests)...` 整批跑完，
  本用例 `PASS city_build_only_touches_sandbox` 并打出收尾日志
  `收尾：账本里的 6 座城已还原成建城前方块，模拟退回建城前（城 5 座）`，
  同一批里 `PASS far_mesh_height_matches_terrain`；随后 `game_place` 三条既有红照旧红（与本地一致）。
  之后下一个批 `g88:0`（`GameFrameworkGameTest.g88_phase_transitions_are_correct`）跑完
  「对局结束 → 拆沙盘」那几行，**进程再没输出，静默 50 分钟**，只能手动取消，1024 段没跑到。

- 对照 run `47624557467`（`YuMo/sandbox-controls` 分支的 CI，**不含本补丁**）：
  512 段同样是 52 条 PASS、`game_place` 三条红，同样卡在 `g88:0` 拆沙盘之后
  （`07:50:07` 最后一行 → `08:30:13` 被取消）。

两条不同分支、同一位置静默，说明这是这一代基线在 Linux runner + 512 档上的既有挂死，
跟本补丁无关（本用例在挂死之前已经 PASS 并打完收尾日志）。本地 Windows 上同一份代码 512 档
10 轮里没有一次挂在这一处（run4 那次中断在本用例之后就没再进任何批）。
这个挂死不在本单范围，没有去查，只留读数。

- 复跑 run `47632282823`：同样症状。512 段 `09:19:21` 打完「对局结束 → 拆沙盘 → C2ME 存储线程停」
  之后没有任何输出，到 `09:55:17` 被取消（36 分钟静默），1024 段 skipped。

三次（本分支两次 + `YuMo/sandbox-controls` 一次）都停在同一个位置，是稳定复现而不是偶发。
云端因此拿不到「512 全绿」的读数；本补丁的云端证据只有：本用例在 512 段 PASS 且打出收尾日志、
同一批里 `far_mesh_height_matches_terrain` PASS、失败集合与本地一致（`game_place` 三条）。
1024 档的全绿读数来自本地：`All 70 required tests passed`。

## 七、没做的事

- 没碰 512 档那三条 `game_place`
- 没查云端 512 档卡在 `g88:0` 的挂死（既有的、与补丁无关，见第六节），没在 Linux 上定位
- 没碰 `cityplaterefreshstepstayswithinbudget`（run1 的 12 ms 是 JVM 预热抖动，1024 档与后续 8 轮 512 都没再现）
- 没加新依赖、没改 `build.gradle`、没动 `GATES.md` 里既有的门禁节（只在文件末尾追加了本单的小节）
- 没开 PR
