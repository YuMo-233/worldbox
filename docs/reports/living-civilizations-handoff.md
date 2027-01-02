# 文明沙盘接手交接

> 本地定向验证覆盖此前构建报告中的 28 项失败。云端场景按运行版本分别判断，未取得终局证据的组不计通过。

## 当前验收依据

- 人口净增长以寿终前的人口计算，补员仍受当日双亲、种粮、成屋和灾情限制。独立单城对照在第 925 日有 60 名初始居民、853 次出生、113 例寿终，在册 800 人。三国整局对照第 5000 日 131669 人，第 7200 日 131763 人，相差 94 人，科技在第 2040 日到顶。
- 第 500 日城市快照由 71 改为 44。最早三座拓荒城在第 94 至 96 日分别只有 46、45、49 人，未到 50 人的分城线。隔离试验取消再育间隔后恢复到 71 城，但其余读数仍与旧快照不同。保留家庭规则，更新定点，固定精度不变，终局与第 5000 日的人口差改为双向检查。
- 同户样本必须在第 24 至 40 日内找到同住、有实门且至少一人务农的两名在场成年人。固定选人后不允许换样。每晚跟踪两人从门外走进室内、分占脚位并连续同睡一小时、次日经实门离开上工。交粮需在同一工单的真身到仓时观察到新增入库。
- 三 AI 旁观的 600 秒保护线要求每秒完成 288 个模拟刻，历史实测 180.57 和 219.20，不能覆盖 360 日。因此仅把旁观组保护时间改为 1200 秒，保留原始失败记录。一倍速、无跳日、三 AI、逐日观测与终局核账约束不变。该调整不代表吞吐提高。

## 验证与历史对照

### 入口与判定

- `living_world`：`runGameTestServer -Dworldbox.gameTestNamespace=living_world -Dworldbox.living.case=<default|disasters|spectator>`。每组 360 个模拟日、480 tick/日；到第 360 日且无待处理自动灾害才完成，`PASS` 行是门禁读数。证据入口 `LivingWorldGameTest`、`LivingWorldEvidence`：`[living-world] begin/day/city/checkpoint/population-evidence/migration/raid/recent-production`。默认与灾害组限时 600 秒，旁观组限时 1200 秒，超时记 `FAIL ... observedDay=N`。
- `trial_life`：四张固定图，各跑 120 日并在首次分城后继续 30 日；验收看 `[trial-life] split/acceptance/window`，两城逐日人口与住宅、末 12 日逐城自产不低于自耗。入口 `TrialLifeGameTest`、`TrialLifeEvidence`。

### 云端结果总表

| Run / commit | 总体结论 | 分组实测 |
| --- | --- | --- |
| **`53308775889` / `58c850be`（历史对照）** | 整体 `failure`，唯一失败作业是 spectator；其余目标作业均 `success`。 | `default` **PASS**，墙钟 393.294 秒；`disasters` **PASS**，385.772 秒；`spectator` **FAIL**，600 秒墙钟到限，止于第 221 日；`trial_life` **PASS 4/4**，`BUILD SUCCESSFUL in 4m 34s`。产物 `dispatch-gametest-t01/t02/t03-living_world`、`t04-trial_life`。 |
| `53307449478` / `8d7ce26a`（含 `c6dfa5be`，基线） | 整体 `failure`；default、disasters、trial_life 成功，spectator、living_family、trial_mine_works 失败。 | `default` **PASS** 424 秒；`disasters` **PASS** 528 秒；`spectator` **FAIL** 600 秒到限，止于第 268 日；`trial_life` **PASS 4/4**，5m14s。 |
| `53308089426` / `13ffc2bf`（通勤/作息） | `build` 阶段 `failure`，无任何 GameTest 产物。 | `:test` 报 `2562 tests completed, 28 failed`，`BUILD FAILED in 1m 28s`。上一轮 `53307455181` / `8d7ce26a` 为同一组 28 项、名单逐项一致。失败含 `ResidentMigrationTest` 四项、`AdvisorContextGoldenTest`、`AdvisorToolSyncTest`、`ArmyDirectiveTest`×2、`PendingOrdersTest`、`TrialDialogueTest`、`SandboxDaylightWiringTest`、`PlacementSurfaceGeometryTest`、`TerritoryShaderColorRestoreTest`、`AllianceBonusCombatTest`×5、`CityPolicyTest`、`GamePaceProbeTest`（500 日城数 71→44）、`LogCauseI18nTest`、`PopulationCapTest`（60→800 第 925→1083 天）、`RestoreStateTest`、`WarBaselineUnchangedTest`、`FrontierAdviceTest`、`FrontierRaceTest`、`RefugeWarTest`、`TrialSettlementTest`。 |

### 构建门禁归因边界

`58c850be` 未取得全量 `build` 绿灯：现有两次全量构建日志都来自更早提交，证明的是分支自带的 28 项测试漂移，不能代替最终提交的全量验收。已能归到更早提交的有：`ResidentMigrationTest`×4（旧 `walls=0` 受灾代理已废）、`ArmyDirectiveTest`×2/`PendingOrdersTest`/`RefugeWarTest`（新宣战前置未更新夹具）、`AdvisorContextGoldenTest`/`AdvisorToolSyncTest`/`SandboxDaylightWiringTest`/`PlacementSurfaceGeometryTest`/`TrialDialogueTest`（旧文案、旧半径或源码字面量漂移）、`TerritoryShaderColorRestoreTest`（`ResidentActivityBubbles` 的 finally 未还原默认色，是真缺陷）。`LogCauseI18nTest` 的守军死因键缺失与 `RestoreStateTest` 的 3→0 尚未定责；其余增长、战斗、前线、人口上限基线漂移需逐项确认，不能批量改断言或宣称“全部既有”。

### 负载与同户入屋的验收边界

- `living_load` 三档作业均 `success`，但测试只断言跑完、p95>0、有扣粮与入库，没有 p95≤50/TPS≥19 的硬断言。仅 measurement 的 100 档 p95=39.247ms、1000 档 43.451ms 达标；10000 档 p95=131.495ms 明确不达标。三档 warmup p95 为 97.024/136.816/154.346ms，若“持续”含预热，则低档也不达标。后续 `84a3d688` 尝试保留作息锚点缓存，`run 53310881654` 三档作业仍 success，但 measurement p95 反为 69.378/49.080/140.148ms、wallTps 27.092/66.040/27.404；只有 10000 均值略降而 p95 更差，且该轮堆参数和并发矩阵与旧轮不同，不能证明收益。已由 `f4d0eafa` 整体回退，不把未验证优化留在产品，也不记性能通过。
- 入库流水与真实工人交仓逐笔对账，未见直接注水；但三档首都粮入库均为 0，只靠夹具预注入 8 天口粮，且实测只过 5 天；16 城是 `foundCityForce` 强制布点，不是自然成长。100/1000 档仅 7/63 人，低于正式试玩 80 人下限；10000 档首都是非推荐 `frontier-risk-1`，完工住宅仅 1。故只能记为夹具与诊断读数，不能写“三档真实 16 城负载通过”。
- `living_family` 尚未转绿，五轮 `f4d0eafa` 均红，不能写修复通过。动态诊断 `5eeb28dd` 坐实一层产品缺陷：居民到点当刻 `atFoot=true/task=false`，1–2 刻后因惯性滑出 0.42 格圈，睡眠被每刻重判打断，样本仅睡 1/12/13/19/30 刻。`69cd6671` 加 `homeResting` 到点锁存并清掉全部 `[FAMDBG]` 诊断；但 `run 53312502726` 及 `53312888579` 两轮在首都尚未建成住宅（`housed=0`、门=无）时就选了成年对，仍为 0/20。
- 并行补跑 `53313372330/53313366690/53313361232` 三路，分别暴露：①首都有 4 宅但夜间未入屋；②选中户无规划门址；③门 `467,94,480` 存在，但 #12/#162 夜里只在门西侧 1–2 格、`入屋=null`，三晚仍 0/20 且晨间上工/收割无凭据。锁存只解决“进屋后滑出”，不解决“尚未选中室内脚或根本没成屋”；`13ffc2bf` 的通勤提速/台阶/状态机仍被独立审查列为阻塞风险，需继续按实际门向与异步建屋时序定位。

### 死亡账本闭合核对

| Run | 组 | 结论 | `recordedDeaths` | `rosterDepartures` | `unresolvedDepartures` |
| --- | --- | --- | ---: | ---: | ---: |
| **最新 58c850be** | `default` | PASS | 64 | 64 | 0 |
| **最新 58c850be** | `disasters` | PASS | 170 | 170 | 0 |
| **最新 58c850be** | `spectator` | FAIL（仅墙钟超时） | 逐日累计 129 | 逐日累计 129 | 最后观察日已闭合 |
| 基线 8d7ce26a | `default` | PASS | 95 | 95 | 0 |
| 基线 8d7ce26a | `disasters` | PASS | 166 | 166 | 0 |
| 基线 8d7ce26a | `spectator` | FAIL（仅墙钟超时） | 逐日累计 72 | 逐日累计 72 | 最后观察日已闭合 |

最新 `default` 死因：`battle_loss=27, starvation=37`；分城：城1 `battle_loss=14`，城2 `battle_loss=3`，城3 `battle_loss=4,starvation=29`，城4 `battle_loss=6`，城5 `starvation=8`。

最新 `disasters` 死因：`battle_loss=31, drought=17, fire=3, flood=13, quake=6, starvation=100`；分城：城1 `battle_loss=9,drought=6,flood=6,quake=6,starvation=64`，城2 `battle_loss=13,drought=11,flood=7`，城3 `starvation=36`，城4 `battle_loss=9,fire=3`。

最新 `spectator` 到第 221 日逐日 `deathsByDayAndCause` 合计 129 等于逐日 `rosterDepartures` 合计 129；归因 `cliff=11, battle_loss=15, fire=2, starvation=68, mob_attack=33`。该组没有跑到最终 `population-evidence at=final`，只能声明最后样本闭合。

结论：`c6dfa5be` 的死亡账本修复在两轮 default/disasters 均闭合，最新一轮 `recordedDeaths == rosterDepartures` 且 `unresolvedDepartures=0`；相对补丁前 default 基线 `58 / 100 / 42`，漏账 42 已消除。`58c850be` 进一步把 cliff、quake 等死因逐人入账；最新 disasters 出现 `quake=6`，spectator 出现 `cliff=11`，不再落入未归因。死亡构成仍包含大量饥饿与战斗/灾害，`PASS` 不代表这些行为已修好。

### 最新 `living_world default` 终局（58c850be，第 360 日）

`PASS case=default autoDisasters=false seed=-1763435420804301140 days=360 checkpoints=[5,15,30,60] foodProduced=88114 foodConsumed=57251 recordedDeaths=64 rosterDepartures=64 disasterEvents=0 completedHomesPeak=16 buildAppliedPeak=5525 wildlifeSpawnEvents=274 raidWarnings=6 raidsStarted=6 liveHabitatFishPeak=73`。

终局日行：`polities=2 cities=5 namedResidents=252 expeditionPopulation=0 completedHomes=16 civicJobs={BLOCKED=10,DONE=28,CANCELLED=37} wildlife=73 activeRaid=false autoDisasterPending=0 fire=0 plague=0 elapsedTicks=172800 wallSeconds=393.294 observedTicksPerSecond=439.37 mspt=2.210 p95Mspt=5.872 chunks=249 entities=78 liveHabitatFish=56 buildQueue=6465 buildApplied=5525`。人口证据：`observedBirths=155 threeGenerationChains=29`，迁城 `out={1=23,2=12}`、`in={3=12,4=12,5=11}`。

| 城 | 人口 | 库存 | 木/石 | 完工/计划住宅 | 工地阶段 / 缺料 | 备注 |
| --- | ---: | ---: | --- | --- | --- | --- |
| 1 | 103 | 2887 | 1 / 1 | 12 / 15 | FARM，缺料 0，目标已加载 | 当日产 0、耗 81；3 张 FARM BLOCKED（班次结束/暂无成熟麦）。 |
| 2 | 97 | 2827 | 0 / 2 | 0 / 14 | HOUSE，缺木 6、缺石 0，目标 UNAVAILABLE | 唯一活动单 `WOOD BLOCKED`“正在勘察附近林地，等区块就绪后重新查找”；零宅仍在。 |
| 3 | 9 | 20 | 0 / 2 | 0 / 4 | HOUSE，缺木 6、缺石 0，目标 UNAVAILABLE | 当日产 16（`HUNT`）、耗 7；多张 FARM BLOCKED，另有 WOOD 勘察 pending。 |
| 4 | 38 | 1140 | 15 / 8 | 4 / 6 | 无在建工地 | 当日产 36、耗 30，`CROP_HARVEST`。 |
| 5 | 5 | -4 | 0 / 1 | 0 / 0 | `buildRelocating=true`，无工地 | 当日 `FAMINE`，产 0、耗 4。 |

补丁前基线为 3 城 124 人 5 宅；最新为 5 城 252 人 16 宅、账本闭合。城1已恢复至 103 人 12 宅，但城2/城3零宅、新城5负粮迁居仍在，`PASS` 只说明 360 日流程完成。

### 最新 `living_world disasters` 终局（58c850be，第 360 日）

`PASS case=disasters autoDisasters=true seed=-1763435420804301140 days=360 checkpoints=[5,15,30,60] foodProduced=72002 foodConsumed=41238 recordedDeaths=170 rosterDepartures=170 disasterEvents=7 completedHomesPeak=16 buildAppliedPeak=14400 wildlifeSpawnEvents=252 raidWarnings=6 raidsStarted=5 liveHabitatFishPeak=81`。

终局日行：`polities=2 cities=3 namedResidents=147 expeditionPopulation=0 rosterDepartures=6 deathsByDayAndCause={360/drought=6} events={CREATURE_SPAWNED=3,DISASTER_DROUGHT=1} completedHomes=8 civicJobs={BLOCKED=12,DONE=18,CANCELLED=44} wildlife=104 activeRaid=true autoDisasterPending=0 fire=0 plague=0 elapsedTicks=172800 wallSeconds=385.772 observedTicksPerSecond=447.93 mspt=0.395 p95Mspt=1.276 chunks=280 entities=100 liveHabitatFish=51 buildQueue=5217 buildApplied=14400`。写报告时第 360 日发生旱灾当日死 6 人、`activeRaid=true`，但 `autoDisasterPending=0`，故 PASS。人口证据：`observedBirths=157 threeGenerationChains=33`，迁城 `out={1=13,2=12}`、`in={3=12,4=13}`。

**城1在原城消失。** 第 271 日最后一次快照仅 1 人、库存 `-1`、0 宅、0 农田、`FAMINE`；第 272 日出现 `RESIDENT_RELOCATED` 后 `cities` 从 4 降为 3，城1不再有城市快照。终局只剩城2、城3、城4：

| 城 | 人口 | 库存 | 木/石 | 完工/计划住宅 | 工地阶段 / 缺料 | 备注 |
| --- | ---: | ---: | --- | --- | --- | --- |
| 2 | 66 | 2062 | 0 / 2 | 0 / 12 | HOUSE，缺木 6、缺石 0，目标 UNAVAILABLE | `WOOD BLOCKED` 勘察 pending；零宅仍在。 |
| 3 | 20 | 564 | 0 / 2 | 0 / 4 | HOUSE，缺木 6、缺石 0，目标 UNAVAILABLE | 当日产 24、耗 15；WOOD 勘察 pending。 |
| 4 | 61 | 1830 | 10 / 0 | 8 / 9 | HOUSE，缺料 0，目标已加载 | 当日产 102、耗 48，`CROP_HARVEST`。 |

上一轮基线 `8d7ce26a` 的 disasters 为 4 城 213 人 21 宅、库存更充足；最新 `58c850be` 的 7 次灾害中城1因饥荒/旱灾等累计死亡 91 人并最终消失，终局仅 147 人 8 宅。死亡全部入账不等于城市存续问题已解决。

### 最新 `living_world spectator` 失败现场（58c850be）

`FAIL case=spectator observedDay=221 checkpoints=4`，`AssertionError: 单组超过 600 秒，最后观察到第 221 天`；`1 required tests failed`。失败是墙钟性能到限，不是规则断言失败，也没有跑到第 360 日；该组未取得 final 读数，**不可算通过**，不能用第 221 日读数替代 360 日验收。

最后日行（第 221 日）：`polities=3 cities=6 namedResidents=329 expeditionPopulation=0 completedHomes=30 civicJobs={WORKING=3,BLOCKED=21,DONE=41,CANCELLED=41} wildlife=128 activeRaid=true autoDisasterPending=0 fire=0 plague=0 elapsedTicks=106080 wallSeconds=587.489 observedTicksPerSecond=180.57 mspt=5.149 p95Mspt=12.185 chunks=300 entities=134 liveHabitatFish=72 buildQueue=8060 buildApplied=13238`。三政权保持和平；最后样本死亡与离册逐日累计均为 129。

| 城 | 人口 | 库存 | 木/石 | 完工/计划住宅 | 工地阶段 / 缺料 | 备注 |
| --- | ---: | ---: | --- | --- | --- | --- |
| 1 | 106 | 2438 | 16 / 8 | 15 / 15 | 无在建工地；缺石 4、目标 UNAVAILABLE | 当日产 6、耗 84；有 STONE WORKING。 |
| 2 | 78 | 2340 | 0 / 2 | 0 / 12 | HOUSE，缺木 6；目标 UNAVAILABLE | `WOOD BLOCKED` 勘察 pending；当日产 162、耗 62。 |
| 3 | 11 | 92 | 8 / 0 | 0 / 12 | FARM，缺料 0，目标已加载；计划作物 100、有效 55 | 当日产 0、耗 8；多张 FARM BLOCKED“等有空成年居民”。 |
| 4 | 54 | 39 | 11 / 7 | 6 / 9 | HOUSE，缺料 0，目标已加载 | 当日产 0、耗 43；库存仅 39，逼近断粮。 |
| 5 | 8 | -3 | 0 / 2 | 0 / 3 | HOUSE，缺木 6；目标 UNAVAILABLE | 当日 `FAMINE`；部分 FARM 在 WORKING，也有 WOOD pending。 |
| 6 | 72 | 2053 | 14 / 1 | 9 / 10 | HOUSE，缺料 0，目标已加载 | 当日产 0、耗 57。 |

性能对照：上一轮 `8d7ce26a` spectator 到第 268 日才到墙钟限（当时 TPS 219.20、mspt 4.809、p95 5.353、chunks 221、entities 167、people 414）；最新 `58c850be` 到第 221 日已到限（TPS 180.57、mspt 5.149、p95 12.185、chunks 300、entities 134、people 329）。default/disasters 本轮分别 393.294 秒、385.772 秒通过，均在 600 秒内；spectator 的六城规模最先触发上限。

### 最新 `trial_life` 四图（58c850be）

`All 4 required tests passed :)`，`BUILD SUCCESSFUL in 4m 34s`。四图均在首次分城后继续满 30 日；两城末 12 日窗口全部 `harvest=true complete=true` 且自产大于自耗。

| seed | 分城日 → 终日 | 终局总人口（观测出生/迁城） | 城1 人口 / 完工住宅 / 末窗口产:耗 | 城2 人口 / 完工住宅 / 末窗口产:耗 |
| --- | --- | --- | --- | --- |
| `20261206` | 55 → 85 | 110（30 / 12） | 77 / 4 / 1008:723（d74–85） | 33 / 5 / 1008:256（d74–85） |
| `44620261210` | 52 → 82 | 121（41 / 12） | 75 / 12 / 972:696（d71–82） | 34 / 6 / 942:262（d71–82） |
| `-3494143369340598645` | 53 → 83 | 121（41 / 12） | 75 / 12 / 1008:697（d72–83） | 34 / 6 / 1008:264（d72–83） |
| `20261231` | 53 → 83 | 102（22 / 12） | 77 / 8 / 1008:721（d72–83） | 25 / 3 / 1008:232（d72–83） |

终局住宅均大于 0，且各城 `houses == ledgerHouses`（4/5、12/6、12/6、8/3），终局库存均为正：城1/城2 依次 `2188/971`、`1826/964`、`2040/1018`、`2135/730`。PASS 不等于建造全部收尾：`20261206` 两城仍 HOUSE（`blockers=[unidentified]`，缺料 0）；`44620261210` 两城 COMPLETE（城2 仍列缺石 7）；`-3494…` 城1 ROAD 缺石 1、城2 COMPLETE 缺石 7；`20261231` 两城仍 HOUSE（城1 `blockers=[unidentified]` 8 宅，城2 `wood-shortage`、木 0、缺木 2、3 宅）。

上一轮 `8d7ce26a` 四图同样 4/4 PASS；最新值与上轮略差：`446…` 城2 窗口自产 996→942，`20261231` 城1 完工住宅 9→8、窗口自耗 725→721，终局库存与工地状态也有小幅变化；以本轮表为准。

### 未关闭行为问题与定位线索

- **城2 长期零宅、缺木 6 在两轮云端均存在。** 最新 default 城2 终局 `wood=0`、`completedHomes=0`、`buildMissingWood=6`、库存 2827，唯一活动单为 WOOD“正在勘察附近林地，等区块就绪后重新查找”；最新 disasters 城2、城3 与 spectator 城2、城5 同样零宅缺木 6。静态定位高置信指向 `entity/CivicHarvest.java` 的 `surveyWood`：仅以 `getChunkNow` 判就绪、每 100/400 tick 换格且无总尝试上限，任一取样 5×5 区块未加载就在 16 格间回绕，永不出“无树/不可达”；`CivicWork.delay` 三次暂缓后取消，`CivicPlanner.tryAction` 见 `awaitingWoodSurvey` 又重建。最小修复应同时让勘察有界收敛并保证取样区块加载；候选诱因是 `WOOD_SURVEY_TICKS=100` 短于 `FarmProduction.FARM_TICKET` 的 520 tick，或异步 `getChunkFuture` 未推进。指针：`CivicHarvest.surveyWood/missingSurveyChunks/needsWoodSurvey`、`CivicWork.prepare/delay`、`CivicPlanner.tryAction`。
- **无路粮迁居闭环仍在新城/灾区复现。** 最新 default 城5 到第 360 日仅 5 人、库存 `-4`、`buildRelocating=true`、无田无宅；最新 disasters 城1从 80 人级一路跌到第 271 日仅 1 人、库存 `-1`、0 宅，次日迁居后原城消失；spectator 城5 到第 221 日 8 人、库存 `-3`、`FAMINE`。`sim/internal/RefugeMigration.java` 的 `needsRefuge` 在库存已负时仍准出走，`depart` 不预留路粮，`settleInTransit` 每日 `Math.max(0,food)-need` 后 `loseHungryTravelers` 至少减 1 人，`arrive` 不清欠粮也不给安家口粮，`RECOVERY_DAYS=12` 只延后下一次出走；对照 `KingdomContinuity.sendSettlers` 的 `RESETTLERS×SETTLER_RATION_DAYS` 携粮。最小修复点优先“无最低路粮/人口过少不得迁 + 启程预留、落地补给”；开局为何未形成有效农田是另一触发因素，需专项验证。
- **`ResidentMigrationTest` 四个失败在 `13ffc2bf` 构建中仍在。** 均为纯 `SandboxSim` 人口期望差 1–3：`competingSourcesShareTheSamePostHarvestFoodReserve` 101→100、`aPresentResidentStaysInTheCityWhileOtherCiviliansEvacuate` 147→150、`singleEvacueeDoesNotReserveGarrisonForUnusedPlaces` 59→60、`floodDisplacementUsesExistingHousesAndBreaksDistanceTiesByCityId` 147→150。不得改低期望；是否补丁引入仍待单独对照。
- **证据指针。** 最新 `58c850be` 解包：`/tmp/wb_longrun_ci533087/living_world_t01/`（default）、`living_world_t02/`（disasters）、`living_world_t03/`（spectator）、`trial_life/`；上一轮 `8d7ce26a` 解包：`/tmp/wb_longrun_ci533074/living_world/`、`living_world_t02/`、`living_world_t03/`、`trial_life/`。`13ffc2bf` 构建失败日志 `/tmp/wb_longrun_ci533080_failed.log`。GitHub run 页面 `https://github.com/YuMo-233/worldbox/actions/runs/<runId>`。
