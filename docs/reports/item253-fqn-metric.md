# Item 253：sim 表面统计脚本的全限定名盲区

工具：`tools/sim_surface_report.py`（只改这一个文件，`src/` 一行未动）。

## 结论

- 老字段全部保持原值：14 个字段逐字段对比、以及「把新增段落摘掉后整份输出逐字节比对」都一致。
- 新增 FQN 口径后，sim 生产代码里的全限定名引用共 **53 条**，另有 **2 条**只出现在 javadoc，单列不计耦合。
- 只按 import 数出边时，sim 生产代码只依赖 `根目录` 这 1 个外部包；把 FQN 也算成依赖后，`net`、`sandbox` 两个包变成真实生产依赖，反向边由 1 条涨到 **4 条**（其中 1 条仍只由测试代码诱导）。

## 补的是什么

原来 `IMPORT_RE` 只认 `import` 语句，正文里直接写全限定名的调用完全看不见，于是 `SandboxSim.java` 对 `net.SimStateRecord` 的几十处依赖、`SimHost.java` 对 `sandbox.SetupSession` 的依赖都被算成「不存在」。

| 引用形态 | 判定方式 | 落到哪 |
| --- | --- | --- |
| `import com.yumo233.worldbox.<pkg>.X;`、`import static ...X.m;` | 老 `IMPORT_RE`（未改） | 老字段，数值不变 |
| 正文内联 `com.yumo233.worldbox.<pkg>.X` | `FQN_REF_RE` 扫正文 | `fqn_reference_count` / `fqn_reference_table` |
| 正文内联内部类 `...X.Y`、javadoc 里的 `...X#method` | 同上，`#` 前截断；首个大写段切包与类型 | 同上 |
| javadoc 的 `{@code ...}` / `{@link ...}` | 注释剥离前单独抓 `/** ... */` | `fqn_javadoc_reference_count` / `fqn_javadoc_reference_table`（不算耦合） |

判定规则写死在 `scan_fqn_references` 里：先去注释得到正文，再抹掉字符串 / 字符字面量，再剔除 `import` / `package` 行，剩下的才算真代码引用；javadoc 表则在去注释之前从 `/** ... */` 块里单独取，两套表互不混。

## 新字段

| 字段 | 含义 | 本次读数 |
| --- | --- | --- |
| `fqn_reference_count` | sim 生产代码正文里 FQN 引用外部包的出现次数（不含 javadoc） | 53 |
| `fqn_reference_table` | 上面按 `文件 / 外部包 / 条数` 展开，可直接贴进报告 | 4 行，见下 |
| `reverse_edge_count_fqn_inclusive` | 把 FQN 也当成依赖后重新数的反向边条数 | 4 |
| `fqn_javadoc_reference_count` | 只在 javadoc 里出现的 FQN 提及条数 | 2 |
| `fqn_javadoc_reference_table` | 上面按 `文件 / 外部包 / 条数` 展开 | 2 行，见下 |

`fqn_reference_table` 原样：

```
src/main/java/com/yumo233/worldbox/sim/SandboxSim.java / net / 46
src/main/java/com/yumo233/worldbox/sim/SimControl.java / net / 2
src/main/java/com/yumo233/worldbox/sim/SimHost.java / net / 4
src/main/java/com/yumo233/worldbox/sim/SimHost.java / sandbox / 1
```

`fqn_javadoc_reference_table` 原样：

```
src/main/java/com/yumo233/worldbox/sim/PolityPalette.java / god / 1
src/main/java/com/yumo233/worldbox/sim/SimControl.java / net / 1
```

## G1 老字段一个字不变

逐字段对比（`before` = 基线 `65474f93` 的脚本输出，`after` = 改完的输出）：

| 字段 | 改动前 | 改动后 | 判定 |
| --- | --- | --- | --- |
| `scanned_java_files` | 472 | 472 | 一致 |
| `sim_package` | com.yumo233.worldbox.sim | com.yumo233.worldbox.sim | 一致 |
| `sim_type_count` | 96 | 96 | 一致 |
| `sim_production_type_count` | 74 | 74 | 一致 |
| `sim_production_public_method_count` | 427 | 427 | 一致 |
| `sim_public_type_count` | 47 | 47 | 一致 |
| `sim_public_method_count` | 432 | 432 | 一致 |
| `external_package_count` | 14 | 14 | 一致 |
| `reverse_edge_count` | 1 | 1 | 一致 |
| `reverse_edge_count_all` | 4 | 4 | 一致 |
| `reverse_edge_count_test_only` | 3 | 3 | 一致 |
| `gametest_class_count` | 34 | 34 | 一致 |
| `gametest_sim_import_count` | 106 | 106 | 一致 |
| `sim_production_outbound_file_count` | 1 | 1 | 一致 |

更强的一条：把 `after` 里的三段新段落（`-- FQN ...` 开头，含其前导空行与段内计数行）与头部三行新字段摘掉后，剩余 510 行与 `before` **逐字节相等**（脚本比对输出 `RESIDUAL == BEFORE (逐字节): True`）。

`reverse_edge_count_fqn_inclusive` 只加统计列，没有回写任何老字段：`reverse_edge_count`、`reverse_edge_count_all`、`reverse_edge_count_test_only`、`sim_production_outbound_file_count`、`external_package_count` 全部保持原读数。

## G2 两行证据

```
$ python -X utf8 tools/sim_surface_report.py | grep -nE 'SimHost\.java / sandbox / 1|SandboxSim\.java / net / 46'
517:src/main/java/com/yumo233/worldbox/sim/SandboxSim.java / net / 46
520:src/main/java/com/yumo233/worldbox/sim/SimHost.java / sandbox / 1
```

## G3 javadoc 的 god 引用没混进真代码

- 真代码表里 `god` 出现次数：0（`awk` 截 `-- FQN 引用（sim 生产代码` 到 `fqn_reference_count:` 之间，`grep -c ' / god / '` = 0）。
- `PolityPalette.java:7` 的 `{@code com.yumo233.worldbox.god.GodTools#nextPolityColor}` 只出现在 javadoc 段：`src/main/java/com/yumo233/worldbox/sim/PolityPalette.java / god / 1`。

## G4 契约文档自检：前后逐字节相同

这一关在基线上本来就是红的（ADR 0027 记的是改造前的旧数字），本轮不修它，只要求前后两次输出一字不差。

```
$ python -X utf8 tools/sim_contract_docs_check.py > g4_before.txt   # 基线
$ python -X utf8 tools/sim_contract_docs_check.py > g4_after.txt    # 改动后
$ diff -u g4_before.txt g4_after.txt && echo IDENTICAL
IDENTICAL
```

两端的判定行相同：

```
G4_RESULT=FAIL:scanned_java_files,sim_type_count,sim_production_type_count,sim_production_public_method_count,sim_public_type_count,sim_public_method_count,reverse_edge_count,reverse_edge_count_test_only,gametest_sim_import_count,sim_production_outbound_file_count,edge:advisor,edge:far,edge:game,edge:net,edge:sandbox,test_only,outbound-files
```

（`g4_after.txt` 的判定行与之逐字符相同。）

## G5 反证：把 FQN 正则故意写坏

把 `FQN_REF_RE` 临时收紧成只认 `com.yumo233.worldbox.net.` 前缀，再跑一次：

```
$ grep -nE '^fqn_reference_count:' g5_broken.txt
16:fqn_reference_count: 52
$ grep -c 'SimHost.java / sandbox / 1' g5_broken.txt
0
$ grep -n 'SandboxSim.java / net / 46' g5_broken.txt
517:src/main/java/com/yumo233/worldbox/sim/SandboxSim.java / net / 46
```

`SimHost.java / sandbox / 1` 这一行确实消失（G2 挂），总数从 53 掉到 52，而 `net` 那一行还在 —— 说明这行是靠包名解析出来的，不是写死的。

把正则改回来后重跑：

```
$ grep -nE '^fqn_reference_count:' after2.txt
16:fqn_reference_count: 53
$ grep -n 'SimHost.java / sandbox / 1' after2.txt
520:src/main/java/com/yumo233/worldbox/sim/SimHost.java / sandbox / 1
$ diff -q after.txt after2.txt && echo 恢复后与 G1 版逐字节相同
恢复后与 G1 版逐字节相同
```

`reverse_edge_count_fqn_inclusive` 在两端都是 4，不随这次破坏变化：`sandbox` 本来就有测试诱导的反向边，FQN 只是把它从「仅测试」升级为「生产 + 测试」。所以 G5 的判据取 `SimHost.java / sandbox / 1` 这一行的存亡，而不是这条汇总数。

## 为什么老字段一个数都没变

新逻辑只在 sim 生产文件上多跑一次「正文扫 FQN」，把结果写进两张新表和三列新字段；老的 `IMPORT_RE`、类型解析、反向边聚合、外部包清单、GameTest 清单的代码路径一行未改（`git diff --stat` 显示 104 行纯新增、0 行删除），所以老字段的输入与算法都没动。

## 复跑

```
cd <worktree>
python -X utf8 tools/sim_surface_report.py              # 表面报告
python -X utf8 tools/sim_contract_docs_check.py         # 契约文档自检（基线即红，不属本轮范围）
```

## 附录 A：改动前的完整输出

```
== sim 对外表面报告（tools/sim_surface_report.py 原始输出） ==
repo_root: C:\Users\Administrator\orca\workspaces\小游戏mod\item253-fqn-metric
scanned_java_files: 472
sim_package: com.yumo233.worldbox.sim
sim_type_count: 96
sim_production_type_count: 74
sim_production_public_method_count: 427
sim_public_type_count: 47
sim_public_method_count: 432
external_package_count: 14
reverse_edge_count: 1
reverse_edge_count_all: 4
reverse_edge_count_test_only: 3
gametest_class_count: 34
gametest_sim_import_count: 106

-- 反向边（外部包 -> sim，且 sim -> 该外部包，构成双向环；含仅测试诱导） --
pkg | induced_by | sim_types_imported | sim_import_stmts | files | sim_imports_back
god | test | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7 | GodTools
net | test | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4 | SimSnapshot, SimStateRecord, SimSyncService
sandbox | test | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4 | SetupSites
根目录 | production | com.yumo233.worldbox.sim.SimHost | 1 | 1 | Config

-- 生产反向边（sim 的生产代码也导入该外部包） --
pkg | sim_types_imported | sim_import_stmts | files
根目录 | com.yumo233.worldbox.sim.SimHost | 1 | 1

-- 仅测试代码诱导的反向边（只有 sim 自身测试导入、生产 sim 不导入） --
pkg | sim_types_imported | sim_import_stmts | files
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4

-- 反向边明细：包外调用文件（全部反向边，含仅测试诱导） --
[god]
  src/main/java/com/yumo233/worldbox/god/DisasterService.java
  src/main/java/com/yumo233/worldbox/god/GodActionService.java
  src/main/java/com/yumo233/worldbox/god/GodTarget.java
  src/main/java/com/yumo233/worldbox/god/GodTools.java
  src/main/java/com/yumo233/worldbox/god/OrderService.java
  src/main/java/com/yumo233/worldbox/god/SculptService.java
  src/main/java/com/yumo233/worldbox/god/SettleService.java
[net]
  src/main/java/com/yumo233/worldbox/net/DiplomacyActionPayload.java
  src/main/java/com/yumo233/worldbox/net/DiplomacyService.java
  src/main/java/com/yumo233/worldbox/net/SimSnapshot.java
  src/main/java/com/yumo233/worldbox/net/SimSyncService.java
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SandboxEnvironment.java
  src/main/java/com/yumo233/worldbox/sandbox/SandboxSimStore.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- sim 向外导入（生产代码，消解对象：sim -> 外部包，消掉后该反向边即断） --
target_pkg | sim_imports | files
根目录 | Config | 1

-- sim 测试代码向外导入（仅测试侧，不计入生产反向边） --
target_pkg | sim_imports | files
god | GodTools | 1
net | SimSnapshot, SimStateRecord, SimSyncService | 7
sandbox | SetupSites | 1

-- sim 生产代码里带出边的源文件（去重） --
  src/main/java/com/yumo233/worldbox/sim/SimHost.java
sim_production_outbound_file_count: 1


-- 外部包 -> sim 调用文件清单（全部外部包，供契约盘点引用） --
[advisor]
  src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorEventSink.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorMailKind.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorToolArgs.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java
  src/main/java/com/yumo233/worldbox/advisor/AiActionService.java
  src/main/java/com/yumo233/worldbox/advisor/MailDigest.java
  src/main/java/com/yumo233/worldbox/advisor/PendingOrders.java
[build]
  src/main/java/com/yumo233/worldbox/build/CityBuilder.java
  src/main/java/com/yumo233/worldbox/build/CityLayout.java
  src/main/java/com/yumo233/worldbox/build/CityPlots.java
[client.pixel]
  src/main/java/com/yumo233/worldbox/client/pixel/WarArtLayer.java
  src/main/java/com/yumo233/worldbox/client/pixel/WarTraceBook.java
[client.render]
  src/main/java/com/yumo233/worldbox/client/render/ResidentMobRenderer.java
  src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java
[client.ui]
  src/main/java/com/yumo233/worldbox/client/ui/DiplomacyScreen.java
  src/main/java/com/yumo233/worldbox/client/ui/DiplomacyText.java
  src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java
[command]
  src/main/java/com/yumo233/worldbox/command/CityPolicyCommands.java
  src/main/java/com/yumo233/worldbox/command/DiplomacyCommands.java
  src/main/java/com/yumo233/worldbox/command/EventLogCommands.java
  src/main/java/com/yumo233/worldbox/command/SandboxSetupCommands.java
  src/main/java/com/yumo233/worldbox/command/SandboxTravelCommands.java
  src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java
[entity]
  src/main/java/com/yumo233/worldbox/entity/AbstractResident.java
  src/main/java/com/yumo233/worldbox/entity/BanditCreature.java
  src/main/java/com/yumo233/worldbox/entity/CreatureEntity.java
  src/main/java/com/yumo233/worldbox/entity/CreatureEntityService.java
  src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java
  src/main/java/com/yumo233/worldbox/entity/ResidentBehaviourGoal.java
  src/main/java/com/yumo233/worldbox/entity/ResidentDeathHandler.java
  src/main/java/com/yumo233/worldbox/entity/ResidentEntityService.java
  src/main/java/com/yumo233/worldbox/entity/SheepCreature.java
  src/main/java/com/yumo233/worldbox/entity/WolfCreature.java
[far]
  src/main/java/com/yumo233/worldbox/far/HeightmapTerrainSource.java
[game]
  src/main/java/com/yumo233/worldbox/game/GameRuleSet.java
  src/main/java/com/yumo233/worldbox/game/GameService.java
[gametest]
  src/main/java/com/yumo233/worldbox/gametest/AdvisorActionGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/AdvisorMailGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityPlateGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityPolicyGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ColonySiteGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CreatureGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/DiplomacyGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/DiplomacyPayloadGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameFrameworkGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameSetupUiGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GodDisasterGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/M5GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/M6GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/PlayabilityBatch1GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentCommandsGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentEntityGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentNameplateGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentTargetOwnershipGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/SimSyncGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/TimeControlGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/TravelGameTest.java
[god]
  src/main/java/com/yumo233/worldbox/god/DisasterService.java
  src/main/java/com/yumo233/worldbox/god/GodActionService.java
  src/main/java/com/yumo233/worldbox/god/GodTarget.java
  src/main/java/com/yumo233/worldbox/god/GodTools.java
  src/main/java/com/yumo233/worldbox/god/OrderService.java
  src/main/java/com/yumo233/worldbox/god/SculptService.java
  src/main/java/com/yumo233/worldbox/god/SettleService.java
[net]
  src/main/java/com/yumo233/worldbox/net/DiplomacyActionPayload.java
  src/main/java/com/yumo233/worldbox/net/DiplomacyService.java
  src/main/java/com/yumo233/worldbox/net/SimSnapshot.java
  src/main/java/com/yumo233/worldbox/net/SimSyncService.java
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SandboxEnvironment.java
  src/main/java/com/yumo233/worldbox/sandbox/SandboxSimStore.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- 外部包对 sim 的直接导入（含未成环的） --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEventSink, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimNotice, com.yumo233.worldbox.sim.Stance | 24 | 9
build | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules | 5 | 3
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 2 | 2
client.render | com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate | 2 | 2
client.ui | com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SimRules | 6 | 3
command | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.EventLog, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 32 | 6
entity | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.CreatureState, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns, com.yumo233.worldbox.sim.behaviour.BehaviourPlan, com.yumo233.worldbox.sim.behaviour.BehaviourRandom, com.yumo233.worldbox.sim.behaviour.IdleMotion, com.yumo233.worldbox.sim.behaviour.ResidentAnchors, com.yumo233.worldbox.sim.behaviour.ResidentBehaviour, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState, com.yumo233.worldbox.sim.behaviour.SimPathFollower, com.yumo233.worldbox.sim.behaviour.SimPathGrid | 36 | 10
far | com.yumo233.worldbox.sim.SimHeightmap, com.yumo233.worldbox.sim.SimTerrainSource | 2 | 1
game | com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRuleSet | 6 | 2
gametest | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.Battle, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimTerrain, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 106 | 25
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4
根目录 | com.yumo233.worldbox.sim.SimHost | 1 | 1

-- test 侧对 sim 的直接导入 --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.Stance | 12 | 8
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 1 | 1
client.ui | com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Stance | 4 | 2
god | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimTerrain | 3 | 1
net | com.yumo233.worldbox.sim.MailType | 1 | 1
sandbox | com.yumo233.worldbox.sim.SimRules | 1 | 1

-- sim 公开面：类型 -> 包外调用方与触到的方法 --
type | kind | public_methods | imported_by_pkgs | importer_files | used_outside
com.yumo233.worldbox.sim.AiAllianceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Alliance | class | 7 | command, gametest, net | 4 | allianceBonuses, describe, has, size, toString
com.yumo233.worldbox.sim.AllianceBonusCombatTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.AllianceBonuses | record | 5 | client.ui, command, gametest | 4 | attackMultiplier, defenseMultiplier, describe, forLevel, hasImplementedEffect
com.yumo233.worldbox.sim.AllianceNameSnapshotTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Army | class | 2 | advisor, command, gametest, god, net | 7 | describe, toString
com.yumo233.worldbox.sim.Battle | record | 1 | gametest | 2 | describe
com.yumo233.worldbox.sim.City | class | 3 | advisor, build, command, entity, gametest, god, net, sandbox | 28 | describe, territoryRadius, toString
com.yumo233.worldbox.sim.CityGrowth | record | 2 | - | 0 | -
com.yumo233.worldbox.sim.CityPolicy | enum | 7 | advisor, command, gametest, net | 13 | displayName, fromId, id, idList, orDefault, toString
com.yumo233.worldbox.sim.CityPolicyTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ColonySiteTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Creature | class | 3 | command, entity, gametest | 3 | describe, toString
com.yumo233.worldbox.sim.CreatureLedger | class | 26 | command, entity, gametest | 3 | activeRaid, activeSpots, add, all, byId, configure, count, countOf, nextId, raids, remove, rosterCap, startRaid, tick
com.yumo233.worldbox.sim.CreatureLedger.CreatureSpot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.CreatureLedgerTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.CreatureRaid | class | 3 | command, gametest | 2 | describe, over, toString
com.yumo233.worldbox.sim.CreatureRaid.RaidOutcome | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.CreatureRaid.RaidStage | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.CreatureSpecies | record | 2 | command, entity, gametest | 8 | byKey
com.yumo233.worldbox.sim.CreatureState | enum | 1 | entity | 1 | -
com.yumo233.worldbox.sim.DiplomacyMail | class | 5 | command, gametest, net | 4 | describe, pending, toString
com.yumo233.worldbox.sim.DiplomacyOffice | class | 43 | advisor, command, gametest, net | 6 | allianceOf, alliances, announcements, clear, countAnnouncementsContaining, daysUntilTribute, formAlliance, inbox, mail, mails, outbox, overlordOf, peaceCooldownUntil, renameAlliance, requestVassal, respond, rootPolityOf, send, tributeDeltaOf, truceUntilDay, vassalsOf, warStartDay
com.yumo233.worldbox.sim.DiplomacyOffice.Result | record | 2 | - | 0 | -
com.yumo233.worldbox.sim.EventLog | class | 6 | command | 1 | clear, size
com.yumo233.worldbox.sim.EventLogCapacityTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.EventLogDeterminismTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.MailStatus | enum | 1 | advisor, client.ui, command, gametest, net | 12 | label
com.yumo233.worldbox.sim.MailType | enum | 3 | advisor, client.ui, command, gametest, net | 17 | label, parse
com.yumo233.worldbox.sim.Polity | class | 3 | advisor, command, entity, game, gametest, god, net | 10 | describe, toString, totalTroops
com.yumo233.worldbox.sim.PolityPalette | class | 0 | client.ui, god | 3 | -
com.yumo233.worldbox.sim.PopulationCapTest | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.Resident | class | 2 | command, entity, gametest, god, net | 6 | describe, toString
com.yumo233.worldbox.sim.ResidentDuty | enum | 2 | client.render, entity, gametest | 4 | -
com.yumo233.worldbox.sim.ResidentDutyTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentLedgerTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNameplate | class | 2 | client.render, entity | 2 | hasName, shouldShowName
com.yumo233.worldbox.sim.ResidentNameplateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNames | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.ResidentPlacement | class | 3 | net | 1 | x, z
com.yumo233.worldbox.sim.RestoreStateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim | class | 95 | advisor, build, command, entity, game, gametest, god, net, sandbox | 45 | Spot, activeResidentSpots, allianceId, alliances, armies, army, battleTotal, bindPlayerPolity, canDeclareWar, cities, city, clearColonyTarget, colonyTarget, creatures, currentState, day, declareWar, diplomacy, drainBattles, emitCreatureKilled, eventCount, formAlliance, foundCity, foundCityForce, foundPolity, isInTruce, isSettleable, lastColonyReject, lastColonyRejectDay, lastExpansionChoice, marchSpeed, maxCities, maxResidentId, nearestResident, nextCityId, nextPolityId, orderArmy, orderAttack, orderExpand, pendingJumpDays, playerPolityId, polities, polity, recentEvents, removeResident, resetToEmpty, resident, residentCount, residentsOf, restoreState, seed, setCityPolicy, setColonyTarget, setMarchSpeed, setPlayerPolity, setSettleMinDistance, setSpeed, setStance, settleMinDistance, size, snapshot, spawnArmy, spawnResidents, speed, speedPeriodMillis, stance, territoryRadius, tick, wars
com.yumo233.worldbox.sim.SandboxSim.ColonyChoice | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.ColonyTarget | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.ResidentSpot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.SiteChoice | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.Snap | class | 21 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.Spot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSimTest | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSimTest.SimRun | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SettingsBeamTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimControl | interface | 13 | - | 0 | -
com.yumo233.worldbox.sim.SimEnvironment | interface | 3 | sandbox | 1 | seaLevel, seed, size
com.yumo233.worldbox.sim.SimEvent | record | 5 | command, game, gametest, net | 5 | params, toString
com.yumo233.worldbox.sim.SimEventKind | enum | 0 | client.pixel, game, gametest, net | 7 | -
com.yumo233.worldbox.sim.SimEventSink | interface | 2 | advisor | 1 | onDayTick, reset
com.yumo233.worldbox.sim.SimHeightmap | interface | 8 | far | 1 | cellCount, colorAt, hasSurfaceOverride, overrideAt, seaLevel, size, surfaceY, topSolidAt
com.yumo233.worldbox.sim.SimHost | class | 23 | advisor, build, command, entity, game, gametest, god, net, sandbox, 根目录 | 41 | advance, clearSaved, get, jump, onServerStopped, onServerTick, peek, reset, saveNow, savedState, seedOf, setEnvironmentFactory, setEventSinkFactory, setRuleSetFactory, setSandboxDimension, setStoreFactory, setTerrainSourceFactory, spawnWildPolities, startEmpty, view
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimNotice | record | 0 | advisor | 1 | -
com.yumo233.worldbox.sim.SimRandom | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimRuleSet | interface | 9 | game | 1 | globalSpeed, godToolsEnabled, marchSpeedBlocksPerDay, maxGameMinutes, settleMinDistance, startPopulation, warPrepDays, wildAiPolities, worldSize
com.yumo233.worldbox.sim.SimRules | class | 20 | build, client.ui, command, entity, gametest, net, sandbox | 20 | allowsAutoAttack, allowsAutoExpand, capacityFor, cityName, defenseMultiplier, expandCooldownDays, foodConsumptionMultiplier, garrisonForPopulation, garrisonMultiplier, growthMultiplier, mix, polityName, setupThreePopulations, tierForPopulation, wallsForTier
com.yumo233.worldbox.sim.SimSettings | interface | 11 | - | 0 | -
com.yumo233.worldbox.sim.SimStore | interface | 4 | sandbox | 1 | clear, hasState, load, save
com.yumo233.worldbox.sim.SimTerrain | interface | 3 | gametest, god | 3 | allLand
com.yumo233.worldbox.sim.SimTerrainSource | interface | 1 | far | 1 | buildHeightmap
com.yumo233.worldbox.sim.SimView | interface | 26 | command, gametest, god, net | 7 | allianceId, allianceLevel, alliances, armies, army, cities, city, day, eventCount, marchSpeed, nextTickInMillis, polities, polity, recentEvents, size, snapshot, speed, stance, territoryRadius, truceDaysLeft, wars
com.yumo233.worldbox.sim.SimView.AllianceColor | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimView.War | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SpeedAdvanceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Stance | enum | 0 | advisor, client.ui, command, gametest, net | 13 | -
com.yumo233.worldbox.sim.TerritoryPaletteTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarBaselineUnchangedTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarIgnitionTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarIgnitionTest.Timeline | record | 1 | - | 0 | -
com.yumo233.worldbox.sim.WeightedDraw | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.WeightedDraw.Candidate | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns | class | 4 | entity | 1 | markUsed
com.yumo233.worldbox.sim.behaviour.BehaviourLayer | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.BehaviourPlan | record | 2 | entity | 1 | unroutable
com.yumo233.worldbox.sim.behaviour.BehaviourRandom | class | 3 | entity | 1 | nextDouble
com.yumo233.worldbox.sim.behaviour.IdleMotion | class | 9 | entity | 1 | consumeMove, fromConfig, pendingDx, pendingDz, shouldStep, shouldTurn
com.yumo233.worldbox.sim.behaviour.ResidentAnchors | class | 4 | entity | 1 | food, home, work
com.yumo233.worldbox.sim.behaviour.ResidentAnchors.Point | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour | enum | 3 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourBrain | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector | class | 1 | entity | 1 | select
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState | record | 1 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentGates | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathFollower | class | 6 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid | class | 2 | entity | 2 | find
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Node | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Passable | interface | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Point | record | 0 | - | 0 | -

-- sim 公开方法里包外没人触到的（候选可收口） --
type.method
com.yumo233.worldbox.sim.Alliance.levelForAge
com.yumo233.worldbox.sim.Alliance.refreshLevel
com.yumo233.worldbox.sim.CityGrowth.describe
com.yumo233.worldbox.sim.CityGrowth.tierChanged
com.yumo233.worldbox.sim.CityPolicy.fromIdOrDefault
com.yumo233.worldbox.sim.Creature.isDead
com.yumo233.worldbox.sim.CreatureLedger.CreatureSpot
com.yumo233.worldbox.sim.CreatureLedger.aiPeriodTicks
com.yumo233.worldbox.sim.CreatureLedger.clear
com.yumo233.worldbox.sim.CreatureLedger.dailyRespawn
com.yumo233.worldbox.sim.CreatureLedger.ensureNextId
com.yumo233.worldbox.sim.CreatureLedger.ensureNextRaidId
com.yumo233.worldbox.sim.CreatureLedger.nextRaidId
com.yumo233.worldbox.sim.CreatureLedger.raidEnabled
com.yumo233.worldbox.sim.CreatureLedger.residentBeastCount
com.yumo233.worldbox.sim.CreatureLedger.respawnPerDay
com.yumo233.worldbox.sim.CreatureLedger.restoreCreature
com.yumo233.worldbox.sim.CreatureLedger.restoreRaid
com.yumo233.worldbox.sim.CreatureRaid.RaidOutcome.fromOrdinal
com.yumo233.worldbox.sim.CreatureRaid.RaidStage.fromOrdinal
com.yumo233.worldbox.sim.CreatureSpecies.residentBeast
com.yumo233.worldbox.sim.CreatureState.fromOrdinal
com.yumo233.worldbox.sim.DiplomacyMail.addressedTo
com.yumo233.worldbox.sim.DiplomacyMail.sentBy
com.yumo233.worldbox.sim.DiplomacyOffice.Result
com.yumo233.worldbox.sim.DiplomacyOffice.alliance
com.yumo233.worldbox.sim.DiplomacyOffice.allianceLevel
com.yumo233.worldbox.sim.DiplomacyOffice.announcementTotal
com.yumo233.worldbox.sim.DiplomacyOffice.beginTribute
com.yumo233.worldbox.sim.DiplomacyOffice.betray
com.yumo233.worldbox.sim.DiplomacyOffice.clearTrucesFor
com.yumo233.worldbox.sim.DiplomacyOffice.dailyTick
com.yumo233.worldbox.sim.DiplomacyOffice.declareWar
com.yumo233.worldbox.sim.DiplomacyOffice.drainAnnouncements
com.yumo233.worldbox.sim.DiplomacyOffice.foundAlliance
com.yumo233.worldbox.sim.DiplomacyOffice.highIdOf
com.yumo233.worldbox.sim.DiplomacyOffice.inTruce
com.yumo233.worldbox.sim.DiplomacyOffice.lastTributeDayOf
com.yumo233.worldbox.sim.DiplomacyOffice.lowIdOf
com.yumo233.worldbox.sim.DiplomacyOffice.raiseAllianceLevel
com.yumo233.worldbox.sim.DiplomacyOffice.removePolity
com.yumo233.worldbox.sim.DiplomacyOffice.setWarPrepDays
com.yumo233.worldbox.sim.DiplomacyOffice.startTruce
com.yumo233.worldbox.sim.DiplomacyOffice.takeExpiredTruces
com.yumo233.worldbox.sim.DiplomacyOffice.warPrepDays
com.yumo233.worldbox.sim.DiplomacyOffice.Result.fail
com.yumo233.worldbox.sim.DiplomacyOffice.Result.ok
com.yumo233.worldbox.sim.EventLog.add
com.yumo233.worldbox.sim.EventLog.addedCount
com.yumo233.worldbox.sim.EventLog.all
com.yumo233.worldbox.sim.EventLog.recent
com.yumo233.worldbox.sim.MailType.selfExecuting
com.yumo233.worldbox.sim.PopulationCapTest.foodYield
com.yumo233.worldbox.sim.PopulationCapTest.isSettleable
com.yumo233.worldbox.sim.ResidentDuty.fromOrdinal
com.yumo233.worldbox.sim.ResidentDuty.isNameplateWorthy
com.yumo233.worldbox.sim.ResidentNames.name
com.yumo233.worldbox.sim.ResidentPlacement.radius
com.yumo233.worldbox.sim.SandboxSim.ColonyTarget
com.yumo233.worldbox.sim.SandboxSim.ResidentSpot
com.yumo233.worldbox.sim.SandboxSim.activeResidents
com.yumo233.worldbox.sim.SandboxSim.allianceLevel
com.yumo233.worldbox.sim.SandboxSim.battleHistory
com.yumo233.worldbox.sim.SandboxSim.biteResident
com.yumo233.worldbox.sim.SandboxSim.daysForTicks
com.yumo233.worldbox.sim.SandboxSim.drainGrowth
com.yumo233.worldbox.sim.SandboxSim.emitCreatureKilledResident
com.yumo233.worldbox.sim.SandboxSim.emitCreatureSpawned
com.yumo233.worldbox.sim.SandboxSim.emitRaidEnded
com.yumo233.worldbox.sim.SandboxSim.emitRaidResidentKilled
com.yumo233.worldbox.sim.SandboxSim.emitRaidStarted
com.yumo233.worldbox.sim.SandboxSim.enqueueJumpDays
com.yumo233.worldbox.sim.SandboxSim.killSoldier
com.yumo233.worldbox.sim.SandboxSim.nearestCity
com.yumo233.worldbox.sim.SandboxSim.nextArmyId
com.yumo233.worldbox.sim.SandboxSim.nextResidentId
com.yumo233.worldbox.sim.SandboxSim.nextTickInMillis
com.yumo233.worldbox.sim.SandboxSim.pollAdvance
com.yumo233.worldbox.sim.SandboxSim.raiseAllianceLevel
com.yumo233.worldbox.sim.SandboxSim.setTechFoodThreshold
com.yumo233.worldbox.sim.SandboxSim.syncResidentDuties
com.yumo233.worldbox.sim.SandboxSim.takeJumpDays
com.yumo233.worldbox.sim.SandboxSim.techFoodThreshold
com.yumo233.worldbox.sim.SandboxSim.truceDaysLeft
com.yumo233.worldbox.sim.SandboxSim.ColonyChoice.displayName
com.yumo233.worldbox.sim.SandboxSim.Snap.allianceId
com.yumo233.worldbox.sim.SandboxSim.Snap.allianceLevel
com.yumo233.worldbox.sim.SandboxSim.Snap.alliances
com.yumo233.worldbox.sim.SandboxSim.Snap.armies
com.yumo233.worldbox.sim.SandboxSim.Snap.army
com.yumo233.worldbox.sim.SandboxSim.Snap.cities
com.yumo233.worldbox.sim.SandboxSim.Snap.city
com.yumo233.worldbox.sim.SandboxSim.Snap.day
com.yumo233.worldbox.sim.SandboxSim.Snap.eventCount
com.yumo233.worldbox.sim.SandboxSim.Snap.marchSpeed
com.yumo233.worldbox.sim.SandboxSim.Snap.nextTickInMillis
com.yumo233.worldbox.sim.SandboxSim.Snap.polities
com.yumo233.worldbox.sim.SandboxSim.Snap.polity
com.yumo233.worldbox.sim.SandboxSim.Snap.recentEvents
com.yumo233.worldbox.sim.SandboxSim.Snap.settleMinDistance
com.yumo233.worldbox.sim.SandboxSim.Snap.size
com.yumo233.worldbox.sim.SandboxSim.Snap.snapshot
com.yumo233.worldbox.sim.SandboxSim.Snap.speed
com.yumo233.worldbox.sim.SandboxSim.Snap.stance
com.yumo233.worldbox.sim.SandboxSim.Snap.territoryRadius
com.yumo233.worldbox.sim.SandboxSim.Snap.wars
com.yumo233.worldbox.sim.SandboxSimTest.foodYield
com.yumo233.worldbox.sim.SandboxSimTest.isSettleable
com.yumo233.worldbox.sim.SimControl.currentState
com.yumo233.worldbox.sim.SimControl.drainBattles
com.yumo233.worldbox.sim.SimControl.drainGrowth
com.yumo233.worldbox.sim.SimControl.foundCity
com.yumo233.worldbox.sim.SimControl.foundPolity
com.yumo233.worldbox.sim.SimControl.orderAttack
com.yumo233.worldbox.sim.SimControl.orderExpand
com.yumo233.worldbox.sim.SimControl.resetToEmpty
com.yumo233.worldbox.sim.SimControl.restoreState
com.yumo233.worldbox.sim.SimControl.setCityPolicy
com.yumo233.worldbox.sim.SimControl.setSettleMinDistance
com.yumo233.worldbox.sim.SimControl.setSpeed
com.yumo233.worldbox.sim.SimControl.spawnArmy
com.yumo233.worldbox.sim.SimEvent.defaultKey
com.yumo233.worldbox.sim.SimEvent.paramsText
com.yumo233.worldbox.sim.SimEvent.stableKey
com.yumo233.worldbox.sim.SimHost.control
com.yumo233.worldbox.sim.SimHost.deriveSeed
com.yumo233.worldbox.sim.SimHost.onServerStopping
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain.foodYield
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain.isSettleable
com.yumo233.worldbox.sim.SimRandom.bits
com.yumo233.worldbox.sim.SimRandom.unit
com.yumo233.worldbox.sim.SimRules.applyHit
com.yumo233.worldbox.sim.SimRules.clampHappiness
com.yumo233.worldbox.sim.SimRules.garrisonWithTribute
com.yumo233.worldbox.sim.SimRules.stanceKey
com.yumo233.worldbox.sim.SimRules.territoryRadiusForTier
com.yumo233.worldbox.sim.SimSettings.aiPolities
com.yumo233.worldbox.sim.SimSettings.banditRaidEnabled
com.yumo233.worldbox.sim.SimSettings.banditRaidIntervalDays
com.yumo233.worldbox.sim.SimSettings.banditRaidMinDay
com.yumo233.worldbox.sim.SimSettings.creatureAiPeriodTicks
com.yumo233.worldbox.sim.SimSettings.creatureRespawnPerDay
com.yumo233.worldbox.sim.SimSettings.creatureRosterCap
com.yumo233.worldbox.sim.SimSettings.marchSpeed
com.yumo233.worldbox.sim.SimSettings.settleMinDistance
com.yumo233.worldbox.sim.SimSettings.startPopulation
com.yumo233.worldbox.sim.SimSettings.techFoodThreshold
com.yumo233.worldbox.sim.SimTerrain.foodYield
com.yumo233.worldbox.sim.SimTerrain.isSettleable
com.yumo233.worldbox.sim.SimView.AllianceColor
com.yumo233.worldbox.sim.SimView.War
com.yumo233.worldbox.sim.SimView.nextArmyId
com.yumo233.worldbox.sim.SimView.nextCityId
com.yumo233.worldbox.sim.SimView.nextPolityId
com.yumo233.worldbox.sim.WarIgnitionTest.Timeline.toString
com.yumo233.worldbox.sim.WeightedDraw.Candidate
com.yumo233.worldbox.sim.WeightedDraw.draw
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.clear
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.isReady
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.setReadyAt
com.yumo233.worldbox.sim.behaviour.BehaviourLayer.priority
com.yumo233.worldbox.sim.behaviour.BehaviourPlan.routable
com.yumo233.worldbox.sim.behaviour.BehaviourRandom.nextInt
com.yumo233.worldbox.sim.behaviour.BehaviourRandom.nextIntBetween
com.yumo233.worldbox.sim.behaviour.IdleMotion.hasPendingMove
com.yumo233.worldbox.sim.behaviour.IdleMotion.nextMoveTick
com.yumo233.worldbox.sim.behaviour.IdleMotion.nextTurnTick
com.yumo233.worldbox.sim.behaviour.ResidentAnchors.Point
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.baseWeight
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.cooldownTicks
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.layer
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourBrain.decide
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState.idle
com.yumo233.worldbox.sim.behaviour.ResidentGates.blocked
com.yumo233.worldbox.sim.behaviour.SimPathFollower.done
com.yumo233.worldbox.sim.behaviour.SimPathFollower.straightLine
com.yumo233.worldbox.sim.behaviour.SimPathFollower.tick
com.yumo233.worldbox.sim.behaviour.SimPathFollower.travelled
com.yumo233.worldbox.sim.behaviour.SimPathFollower.x
com.yumo233.worldbox.sim.behaviour.SimPathFollower.z
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Point
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Passable.passable

-- GameTest 类清单（含 @GameTest 注册注解的源文件） --
src/main/java/com/yumo233/worldbox/gametest/AdvisorActionGameTest.java
src/main/java/com/yumo233/worldbox/gametest/AdvisorMailGameTest.java
src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityPlateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityPolicyGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ColonySiteGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CreatureGameTest.java
src/main/java/com/yumo233/worldbox/gametest/DiplomacyGameTest.java
src/main/java/com/yumo233/worldbox/gametest/DiplomacyPayloadGameTest.java
src/main/java/com/yumo233/worldbox/gametest/FarMeshGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameFrameworkGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameSetupUiGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GodDisasterGameTest.java
src/main/java/com/yumo233/worldbox/gametest/M5GameTest.java
src/main/java/com/yumo233/worldbox/gametest/M6GameTest.java
src/main/java/com/yumo233/worldbox/gametest/PlayabilityBatch1GameTest.java
src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentBehaviourSeamGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentCommandsGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentDamageGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentEntityGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentNameplateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentTargetOwnershipGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentTickBudgetGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SandboxGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SetupGridGateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SimAgentGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SimSyncGameTest.java
src/main/java/com/yumo233/worldbox/gametest/TimeControlGameTest.java
src/main/java/com/yumo233/worldbox/gametest/TravelGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ViewStateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/VoxelBaseColorGameTest.java
```

## 附录 B：改动后的完整输出

```
== sim 对外表面报告（tools/sim_surface_report.py 原始输出） ==
repo_root: C:\Users\Administrator\orca\workspaces\小游戏mod\item253-fqn-metric
scanned_java_files: 472
sim_package: com.yumo233.worldbox.sim
sim_type_count: 96
sim_production_type_count: 74
sim_production_public_method_count: 427
sim_public_type_count: 47
sim_public_method_count: 432
external_package_count: 14
reverse_edge_count: 1
reverse_edge_count_all: 4
reverse_edge_count_test_only: 3
gametest_class_count: 34
gametest_sim_import_count: 106
fqn_reference_count: 53
fqn_javadoc_reference_count: 2
reverse_edge_count_fqn_inclusive: 4

-- 反向边（外部包 -> sim，且 sim -> 该外部包，构成双向环；含仅测试诱导） --
pkg | induced_by | sim_types_imported | sim_import_stmts | files | sim_imports_back
god | test | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7 | GodTools
net | test | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4 | SimSnapshot, SimStateRecord, SimSyncService
sandbox | test | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4 | SetupSites
根目录 | production | com.yumo233.worldbox.sim.SimHost | 1 | 1 | Config

-- 生产反向边（sim 的生产代码也导入该外部包） --
pkg | sim_types_imported | sim_import_stmts | files
根目录 | com.yumo233.worldbox.sim.SimHost | 1 | 1

-- 仅测试代码诱导的反向边（只有 sim 自身测试导入、生产 sim 不导入） --
pkg | sim_types_imported | sim_import_stmts | files
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4

-- 反向边明细：包外调用文件（全部反向边，含仅测试诱导） --
[god]
  src/main/java/com/yumo233/worldbox/god/DisasterService.java
  src/main/java/com/yumo233/worldbox/god/GodActionService.java
  src/main/java/com/yumo233/worldbox/god/GodTarget.java
  src/main/java/com/yumo233/worldbox/god/GodTools.java
  src/main/java/com/yumo233/worldbox/god/OrderService.java
  src/main/java/com/yumo233/worldbox/god/SculptService.java
  src/main/java/com/yumo233/worldbox/god/SettleService.java
[net]
  src/main/java/com/yumo233/worldbox/net/DiplomacyActionPayload.java
  src/main/java/com/yumo233/worldbox/net/DiplomacyService.java
  src/main/java/com/yumo233/worldbox/net/SimSnapshot.java
  src/main/java/com/yumo233/worldbox/net/SimSyncService.java
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SandboxEnvironment.java
  src/main/java/com/yumo233/worldbox/sandbox/SandboxSimStore.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- sim 向外导入（生产代码，消解对象：sim -> 外部包，消掉后该反向边即断） --
target_pkg | sim_imports | files
根目录 | Config | 1

-- sim 测试代码向外导入（仅测试侧，不计入生产反向边） --
target_pkg | sim_imports | files
god | GodTools | 1
net | SimSnapshot, SimStateRecord, SimSyncService | 7
sandbox | SetupSites | 1

-- sim 生产代码里带出边的源文件（去重） --
  src/main/java/com/yumo233/worldbox/sim/SimHost.java
sim_production_outbound_file_count: 1


-- 外部包 -> sim 调用文件清单（全部外部包，供契约盘点引用） --
[advisor]
  src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorEventSink.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorMailKind.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorToolArgs.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java
  src/main/java/com/yumo233/worldbox/advisor/AiActionService.java
  src/main/java/com/yumo233/worldbox/advisor/MailDigest.java
  src/main/java/com/yumo233/worldbox/advisor/PendingOrders.java
[build]
  src/main/java/com/yumo233/worldbox/build/CityBuilder.java
  src/main/java/com/yumo233/worldbox/build/CityLayout.java
  src/main/java/com/yumo233/worldbox/build/CityPlots.java
[client.pixel]
  src/main/java/com/yumo233/worldbox/client/pixel/WarArtLayer.java
  src/main/java/com/yumo233/worldbox/client/pixel/WarTraceBook.java
[client.render]
  src/main/java/com/yumo233/worldbox/client/render/ResidentMobRenderer.java
  src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java
[client.ui]
  src/main/java/com/yumo233/worldbox/client/ui/DiplomacyScreen.java
  src/main/java/com/yumo233/worldbox/client/ui/DiplomacyText.java
  src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java
[command]
  src/main/java/com/yumo233/worldbox/command/CityPolicyCommands.java
  src/main/java/com/yumo233/worldbox/command/DiplomacyCommands.java
  src/main/java/com/yumo233/worldbox/command/EventLogCommands.java
  src/main/java/com/yumo233/worldbox/command/SandboxSetupCommands.java
  src/main/java/com/yumo233/worldbox/command/SandboxTravelCommands.java
  src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java
[entity]
  src/main/java/com/yumo233/worldbox/entity/AbstractResident.java
  src/main/java/com/yumo233/worldbox/entity/BanditCreature.java
  src/main/java/com/yumo233/worldbox/entity/CreatureEntity.java
  src/main/java/com/yumo233/worldbox/entity/CreatureEntityService.java
  src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java
  src/main/java/com/yumo233/worldbox/entity/ResidentBehaviourGoal.java
  src/main/java/com/yumo233/worldbox/entity/ResidentDeathHandler.java
  src/main/java/com/yumo233/worldbox/entity/ResidentEntityService.java
  src/main/java/com/yumo233/worldbox/entity/SheepCreature.java
  src/main/java/com/yumo233/worldbox/entity/WolfCreature.java
[far]
  src/main/java/com/yumo233/worldbox/far/HeightmapTerrainSource.java
[game]
  src/main/java/com/yumo233/worldbox/game/GameRuleSet.java
  src/main/java/com/yumo233/worldbox/game/GameService.java
[gametest]
  src/main/java/com/yumo233/worldbox/gametest/AdvisorActionGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/AdvisorMailGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityPlateGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CityPolicyGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ColonySiteGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/CreatureGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/DiplomacyGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/DiplomacyPayloadGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameFrameworkGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GameSetupUiGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/GodDisasterGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/M5GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/M6GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/PlayabilityBatch1GameTest.java
  src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentCommandsGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentEntityGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentNameplateGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/ResidentTargetOwnershipGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/SimSyncGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/TimeControlGameTest.java
  src/main/java/com/yumo233/worldbox/gametest/TravelGameTest.java
[god]
  src/main/java/com/yumo233/worldbox/god/DisasterService.java
  src/main/java/com/yumo233/worldbox/god/GodActionService.java
  src/main/java/com/yumo233/worldbox/god/GodTarget.java
  src/main/java/com/yumo233/worldbox/god/GodTools.java
  src/main/java/com/yumo233/worldbox/god/OrderService.java
  src/main/java/com/yumo233/worldbox/god/SculptService.java
  src/main/java/com/yumo233/worldbox/god/SettleService.java
[net]
  src/main/java/com/yumo233/worldbox/net/DiplomacyActionPayload.java
  src/main/java/com/yumo233/worldbox/net/DiplomacyService.java
  src/main/java/com/yumo233/worldbox/net/SimSnapshot.java
  src/main/java/com/yumo233/worldbox/net/SimSyncService.java
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SandboxEnvironment.java
  src/main/java/com/yumo233/worldbox/sandbox/SandboxSimStore.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- 外部包对 sim 的直接导入（含未成环的） --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEventSink, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimNotice, com.yumo233.worldbox.sim.Stance | 24 | 9
build | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules | 5 | 3
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 2 | 2
client.render | com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate | 2 | 2
client.ui | com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SimRules | 6 | 3
command | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.EventLog, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 32 | 6
entity | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.CreatureState, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns, com.yumo233.worldbox.sim.behaviour.BehaviourPlan, com.yumo233.worldbox.sim.behaviour.BehaviourRandom, com.yumo233.worldbox.sim.behaviour.IdleMotion, com.yumo233.worldbox.sim.behaviour.ResidentAnchors, com.yumo233.worldbox.sim.behaviour.ResidentBehaviour, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState, com.yumo233.worldbox.sim.behaviour.SimPathFollower, com.yumo233.worldbox.sim.behaviour.SimPathGrid | 36 | 10
far | com.yumo233.worldbox.sim.SimHeightmap, com.yumo233.worldbox.sim.SimTerrainSource | 2 | 1
game | com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRuleSet | 6 | 2
gametest | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.Battle, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimTerrain, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 106 | 25
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimView | 24 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentPlacement, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 25 | 4
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEnvironment, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimStore | 7 | 4
根目录 | com.yumo233.worldbox.sim.SimHost | 1 | 1

-- test 侧对 sim 的直接导入 --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.Stance | 12 | 8
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 1 | 1
client.ui | com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Stance | 4 | 2
god | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimTerrain | 3 | 1
net | com.yumo233.worldbox.sim.MailType | 1 | 1
sandbox | com.yumo233.worldbox.sim.SimRules | 1 | 1

-- sim 公开面：类型 -> 包外调用方与触到的方法 --
type | kind | public_methods | imported_by_pkgs | importer_files | used_outside
com.yumo233.worldbox.sim.AiAllianceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Alliance | class | 7 | command, gametest, net | 4 | allianceBonuses, describe, has, size, toString
com.yumo233.worldbox.sim.AllianceBonusCombatTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.AllianceBonuses | record | 5 | client.ui, command, gametest | 4 | attackMultiplier, defenseMultiplier, describe, forLevel, hasImplementedEffect
com.yumo233.worldbox.sim.AllianceNameSnapshotTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Army | class | 2 | advisor, command, gametest, god, net | 7 | describe, toString
com.yumo233.worldbox.sim.Battle | record | 1 | gametest | 2 | describe
com.yumo233.worldbox.sim.City | class | 3 | advisor, build, command, entity, gametest, god, net, sandbox | 28 | describe, territoryRadius, toString
com.yumo233.worldbox.sim.CityGrowth | record | 2 | - | 0 | -
com.yumo233.worldbox.sim.CityPolicy | enum | 7 | advisor, command, gametest, net | 13 | displayName, fromId, id, idList, orDefault, toString
com.yumo233.worldbox.sim.CityPolicyTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ColonySiteTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Creature | class | 3 | command, entity, gametest | 3 | describe, toString
com.yumo233.worldbox.sim.CreatureLedger | class | 26 | command, entity, gametest | 3 | activeRaid, activeSpots, add, all, byId, configure, count, countOf, nextId, raids, remove, rosterCap, startRaid, tick
com.yumo233.worldbox.sim.CreatureLedger.CreatureSpot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.CreatureLedgerTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.CreatureRaid | class | 3 | command, gametest | 2 | describe, over, toString
com.yumo233.worldbox.sim.CreatureRaid.RaidOutcome | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.CreatureRaid.RaidStage | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.CreatureSpecies | record | 2 | command, entity, gametest | 8 | byKey
com.yumo233.worldbox.sim.CreatureState | enum | 1 | entity | 1 | -
com.yumo233.worldbox.sim.DiplomacyMail | class | 5 | command, gametest, net | 4 | describe, pending, toString
com.yumo233.worldbox.sim.DiplomacyOffice | class | 43 | advisor, command, gametest, net | 6 | allianceOf, alliances, announcements, clear, countAnnouncementsContaining, daysUntilTribute, formAlliance, inbox, mail, mails, outbox, overlordOf, peaceCooldownUntil, renameAlliance, requestVassal, respond, rootPolityOf, send, tributeDeltaOf, truceUntilDay, vassalsOf, warStartDay
com.yumo233.worldbox.sim.DiplomacyOffice.Result | record | 2 | - | 0 | -
com.yumo233.worldbox.sim.EventLog | class | 6 | command | 1 | clear, size
com.yumo233.worldbox.sim.EventLogCapacityTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.EventLogDeterminismTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.MailStatus | enum | 1 | advisor, client.ui, command, gametest, net | 12 | label
com.yumo233.worldbox.sim.MailType | enum | 3 | advisor, client.ui, command, gametest, net | 17 | label, parse
com.yumo233.worldbox.sim.Polity | class | 3 | advisor, command, entity, game, gametest, god, net | 10 | describe, toString, totalTroops
com.yumo233.worldbox.sim.PolityPalette | class | 0 | client.ui, god | 3 | -
com.yumo233.worldbox.sim.PopulationCapTest | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.Resident | class | 2 | command, entity, gametest, god, net | 6 | describe, toString
com.yumo233.worldbox.sim.ResidentDuty | enum | 2 | client.render, entity, gametest | 4 | -
com.yumo233.worldbox.sim.ResidentDutyTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentLedgerTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNameplate | class | 2 | client.render, entity | 2 | hasName, shouldShowName
com.yumo233.worldbox.sim.ResidentNameplateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNames | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.ResidentPlacement | class | 3 | net | 1 | x, z
com.yumo233.worldbox.sim.RestoreStateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim | class | 95 | advisor, build, command, entity, game, gametest, god, net, sandbox | 45 | Spot, activeResidentSpots, allianceId, alliances, armies, army, battleTotal, bindPlayerPolity, canDeclareWar, cities, city, clearColonyTarget, colonyTarget, creatures, currentState, day, declareWar, diplomacy, drainBattles, emitCreatureKilled, eventCount, formAlliance, foundCity, foundCityForce, foundPolity, isInTruce, isSettleable, lastColonyReject, lastColonyRejectDay, lastExpansionChoice, marchSpeed, maxCities, maxResidentId, nearestResident, nextCityId, nextPolityId, orderArmy, orderAttack, orderExpand, pendingJumpDays, playerPolityId, polities, polity, recentEvents, removeResident, resetToEmpty, resident, residentCount, residentsOf, restoreState, seed, setCityPolicy, setColonyTarget, setMarchSpeed, setPlayerPolity, setSettleMinDistance, setSpeed, setStance, settleMinDistance, size, snapshot, spawnArmy, spawnResidents, speed, speedPeriodMillis, stance, territoryRadius, tick, wars
com.yumo233.worldbox.sim.SandboxSim.ColonyChoice | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.ColonyTarget | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.ResidentSpot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.SiteChoice | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.Snap | class | 21 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim.Spot | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSimTest | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSimTest.SimRun | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SettingsBeamTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimControl | interface | 13 | - | 0 | -
com.yumo233.worldbox.sim.SimEnvironment | interface | 3 | sandbox | 1 | seaLevel, seed, size
com.yumo233.worldbox.sim.SimEvent | record | 5 | command, game, gametest, net | 5 | params, toString
com.yumo233.worldbox.sim.SimEventKind | enum | 0 | client.pixel, game, gametest, net | 7 | -
com.yumo233.worldbox.sim.SimEventSink | interface | 2 | advisor | 1 | onDayTick, reset
com.yumo233.worldbox.sim.SimHeightmap | interface | 8 | far | 1 | cellCount, colorAt, hasSurfaceOverride, overrideAt, seaLevel, size, surfaceY, topSolidAt
com.yumo233.worldbox.sim.SimHost | class | 23 | advisor, build, command, entity, game, gametest, god, net, sandbox, 根目录 | 41 | advance, clearSaved, get, jump, onServerStopped, onServerTick, peek, reset, saveNow, savedState, seedOf, setEnvironmentFactory, setEventSinkFactory, setRuleSetFactory, setSandboxDimension, setStoreFactory, setTerrainSourceFactory, spawnWildPolities, startEmpty, view
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimNotice | record | 0 | advisor | 1 | -
com.yumo233.worldbox.sim.SimRandom | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimRuleSet | interface | 9 | game | 1 | globalSpeed, godToolsEnabled, marchSpeedBlocksPerDay, maxGameMinutes, settleMinDistance, startPopulation, warPrepDays, wildAiPolities, worldSize
com.yumo233.worldbox.sim.SimRules | class | 20 | build, client.ui, command, entity, gametest, net, sandbox | 20 | allowsAutoAttack, allowsAutoExpand, capacityFor, cityName, defenseMultiplier, expandCooldownDays, foodConsumptionMultiplier, garrisonForPopulation, garrisonMultiplier, growthMultiplier, mix, polityName, setupThreePopulations, tierForPopulation, wallsForTier
com.yumo233.worldbox.sim.SimSettings | interface | 11 | - | 0 | -
com.yumo233.worldbox.sim.SimStore | interface | 4 | sandbox | 1 | clear, hasState, load, save
com.yumo233.worldbox.sim.SimTerrain | interface | 3 | gametest, god | 3 | allLand
com.yumo233.worldbox.sim.SimTerrainSource | interface | 1 | far | 1 | buildHeightmap
com.yumo233.worldbox.sim.SimView | interface | 26 | command, gametest, god, net | 7 | allianceId, allianceLevel, alliances, armies, army, cities, city, day, eventCount, marchSpeed, nextTickInMillis, polities, polity, recentEvents, size, snapshot, speed, stance, territoryRadius, truceDaysLeft, wars
com.yumo233.worldbox.sim.SimView.AllianceColor | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimView.War | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SpeedAdvanceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Stance | enum | 0 | advisor, client.ui, command, gametest, net | 13 | -
com.yumo233.worldbox.sim.TerritoryPaletteTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarBaselineUnchangedTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarIgnitionTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.WarIgnitionTest.Timeline | record | 1 | - | 0 | -
com.yumo233.worldbox.sim.WeightedDraw | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.WeightedDraw.Candidate | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns | class | 4 | entity | 1 | markUsed
com.yumo233.worldbox.sim.behaviour.BehaviourLayer | enum | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.BehaviourPlan | record | 2 | entity | 1 | unroutable
com.yumo233.worldbox.sim.behaviour.BehaviourRandom | class | 3 | entity | 1 | nextDouble
com.yumo233.worldbox.sim.behaviour.IdleMotion | class | 9 | entity | 1 | consumeMove, fromConfig, pendingDx, pendingDz, shouldStep, shouldTurn
com.yumo233.worldbox.sim.behaviour.ResidentAnchors | class | 4 | entity | 1 | food, home, work
com.yumo233.worldbox.sim.behaviour.ResidentAnchors.Point | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour | enum | 3 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourBrain | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector | class | 1 | entity | 1 | select
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState | record | 1 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.ResidentGates | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathFollower | class | 6 | entity | 1 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid | class | 2 | entity | 2 | find
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Node | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Passable | interface | 1 | - | 0 | -
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Point | record | 0 | - | 0 | -

-- sim 公开方法里包外没人触到的（候选可收口） --
type.method
com.yumo233.worldbox.sim.Alliance.levelForAge
com.yumo233.worldbox.sim.Alliance.refreshLevel
com.yumo233.worldbox.sim.CityGrowth.describe
com.yumo233.worldbox.sim.CityGrowth.tierChanged
com.yumo233.worldbox.sim.CityPolicy.fromIdOrDefault
com.yumo233.worldbox.sim.Creature.isDead
com.yumo233.worldbox.sim.CreatureLedger.CreatureSpot
com.yumo233.worldbox.sim.CreatureLedger.aiPeriodTicks
com.yumo233.worldbox.sim.CreatureLedger.clear
com.yumo233.worldbox.sim.CreatureLedger.dailyRespawn
com.yumo233.worldbox.sim.CreatureLedger.ensureNextId
com.yumo233.worldbox.sim.CreatureLedger.ensureNextRaidId
com.yumo233.worldbox.sim.CreatureLedger.nextRaidId
com.yumo233.worldbox.sim.CreatureLedger.raidEnabled
com.yumo233.worldbox.sim.CreatureLedger.residentBeastCount
com.yumo233.worldbox.sim.CreatureLedger.respawnPerDay
com.yumo233.worldbox.sim.CreatureLedger.restoreCreature
com.yumo233.worldbox.sim.CreatureLedger.restoreRaid
com.yumo233.worldbox.sim.CreatureRaid.RaidOutcome.fromOrdinal
com.yumo233.worldbox.sim.CreatureRaid.RaidStage.fromOrdinal
com.yumo233.worldbox.sim.CreatureSpecies.residentBeast
com.yumo233.worldbox.sim.CreatureState.fromOrdinal
com.yumo233.worldbox.sim.DiplomacyMail.addressedTo
com.yumo233.worldbox.sim.DiplomacyMail.sentBy
com.yumo233.worldbox.sim.DiplomacyOffice.Result
com.yumo233.worldbox.sim.DiplomacyOffice.alliance
com.yumo233.worldbox.sim.DiplomacyOffice.allianceLevel
com.yumo233.worldbox.sim.DiplomacyOffice.announcementTotal
com.yumo233.worldbox.sim.DiplomacyOffice.beginTribute
com.yumo233.worldbox.sim.DiplomacyOffice.betray
com.yumo233.worldbox.sim.DiplomacyOffice.clearTrucesFor
com.yumo233.worldbox.sim.DiplomacyOffice.dailyTick
com.yumo233.worldbox.sim.DiplomacyOffice.declareWar
com.yumo233.worldbox.sim.DiplomacyOffice.drainAnnouncements
com.yumo233.worldbox.sim.DiplomacyOffice.foundAlliance
com.yumo233.worldbox.sim.DiplomacyOffice.highIdOf
com.yumo233.worldbox.sim.DiplomacyOffice.inTruce
com.yumo233.worldbox.sim.DiplomacyOffice.lastTributeDayOf
com.yumo233.worldbox.sim.DiplomacyOffice.lowIdOf
com.yumo233.worldbox.sim.DiplomacyOffice.raiseAllianceLevel
com.yumo233.worldbox.sim.DiplomacyOffice.removePolity
com.yumo233.worldbox.sim.DiplomacyOffice.setWarPrepDays
com.yumo233.worldbox.sim.DiplomacyOffice.startTruce
com.yumo233.worldbox.sim.DiplomacyOffice.takeExpiredTruces
com.yumo233.worldbox.sim.DiplomacyOffice.warPrepDays
com.yumo233.worldbox.sim.DiplomacyOffice.Result.fail
com.yumo233.worldbox.sim.DiplomacyOffice.Result.ok
com.yumo233.worldbox.sim.EventLog.add
com.yumo233.worldbox.sim.EventLog.addedCount
com.yumo233.worldbox.sim.EventLog.all
com.yumo233.worldbox.sim.EventLog.recent
com.yumo233.worldbox.sim.MailType.selfExecuting
com.yumo233.worldbox.sim.PopulationCapTest.foodYield
com.yumo233.worldbox.sim.PopulationCapTest.isSettleable
com.yumo233.worldbox.sim.ResidentDuty.fromOrdinal
com.yumo233.worldbox.sim.ResidentDuty.isNameplateWorthy
com.yumo233.worldbox.sim.ResidentNames.name
com.yumo233.worldbox.sim.ResidentPlacement.radius
com.yumo233.worldbox.sim.SandboxSim.ColonyTarget
com.yumo233.worldbox.sim.SandboxSim.ResidentSpot
com.yumo233.worldbox.sim.SandboxSim.activeResidents
com.yumo233.worldbox.sim.SandboxSim.allianceLevel
com.yumo233.worldbox.sim.SandboxSim.battleHistory
com.yumo233.worldbox.sim.SandboxSim.biteResident
com.yumo233.worldbox.sim.SandboxSim.daysForTicks
com.yumo233.worldbox.sim.SandboxSim.drainGrowth
com.yumo233.worldbox.sim.SandboxSim.emitCreatureKilledResident
com.yumo233.worldbox.sim.SandboxSim.emitCreatureSpawned
com.yumo233.worldbox.sim.SandboxSim.emitRaidEnded
com.yumo233.worldbox.sim.SandboxSim.emitRaidResidentKilled
com.yumo233.worldbox.sim.SandboxSim.emitRaidStarted
com.yumo233.worldbox.sim.SandboxSim.enqueueJumpDays
com.yumo233.worldbox.sim.SandboxSim.killSoldier
com.yumo233.worldbox.sim.SandboxSim.nearestCity
com.yumo233.worldbox.sim.SandboxSim.nextArmyId
com.yumo233.worldbox.sim.SandboxSim.nextResidentId
com.yumo233.worldbox.sim.SandboxSim.nextTickInMillis
com.yumo233.worldbox.sim.SandboxSim.pollAdvance
com.yumo233.worldbox.sim.SandboxSim.raiseAllianceLevel
com.yumo233.worldbox.sim.SandboxSim.setTechFoodThreshold
com.yumo233.worldbox.sim.SandboxSim.syncResidentDuties
com.yumo233.worldbox.sim.SandboxSim.takeJumpDays
com.yumo233.worldbox.sim.SandboxSim.techFoodThreshold
com.yumo233.worldbox.sim.SandboxSim.truceDaysLeft
com.yumo233.worldbox.sim.SandboxSim.ColonyChoice.displayName
com.yumo233.worldbox.sim.SandboxSim.Snap.allianceId
com.yumo233.worldbox.sim.SandboxSim.Snap.allianceLevel
com.yumo233.worldbox.sim.SandboxSim.Snap.alliances
com.yumo233.worldbox.sim.SandboxSim.Snap.armies
com.yumo233.worldbox.sim.SandboxSim.Snap.army
com.yumo233.worldbox.sim.SandboxSim.Snap.cities
com.yumo233.worldbox.sim.SandboxSim.Snap.city
com.yumo233.worldbox.sim.SandboxSim.Snap.day
com.yumo233.worldbox.sim.SandboxSim.Snap.eventCount
com.yumo233.worldbox.sim.SandboxSim.Snap.marchSpeed
com.yumo233.worldbox.sim.SandboxSim.Snap.nextTickInMillis
com.yumo233.worldbox.sim.SandboxSim.Snap.polities
com.yumo233.worldbox.sim.SandboxSim.Snap.polity
com.yumo233.worldbox.sim.SandboxSim.Snap.recentEvents
com.yumo233.worldbox.sim.SandboxSim.Snap.settleMinDistance
com.yumo233.worldbox.sim.SandboxSim.Snap.size
com.yumo233.worldbox.sim.SandboxSim.Snap.snapshot
com.yumo233.worldbox.sim.SandboxSim.Snap.speed
com.yumo233.worldbox.sim.SandboxSim.Snap.stance
com.yumo233.worldbox.sim.SandboxSim.Snap.territoryRadius
com.yumo233.worldbox.sim.SandboxSim.Snap.wars
com.yumo233.worldbox.sim.SandboxSimTest.foodYield
com.yumo233.worldbox.sim.SandboxSimTest.isSettleable
com.yumo233.worldbox.sim.SimControl.currentState
com.yumo233.worldbox.sim.SimControl.drainBattles
com.yumo233.worldbox.sim.SimControl.drainGrowth
com.yumo233.worldbox.sim.SimControl.foundCity
com.yumo233.worldbox.sim.SimControl.foundPolity
com.yumo233.worldbox.sim.SimControl.orderAttack
com.yumo233.worldbox.sim.SimControl.orderExpand
com.yumo233.worldbox.sim.SimControl.resetToEmpty
com.yumo233.worldbox.sim.SimControl.restoreState
com.yumo233.worldbox.sim.SimControl.setCityPolicy
com.yumo233.worldbox.sim.SimControl.setSettleMinDistance
com.yumo233.worldbox.sim.SimControl.setSpeed
com.yumo233.worldbox.sim.SimControl.spawnArmy
com.yumo233.worldbox.sim.SimEvent.defaultKey
com.yumo233.worldbox.sim.SimEvent.paramsText
com.yumo233.worldbox.sim.SimEvent.stableKey
com.yumo233.worldbox.sim.SimHost.control
com.yumo233.worldbox.sim.SimHost.deriveSeed
com.yumo233.worldbox.sim.SimHost.onServerStopping
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain.foodYield
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain.isSettleable
com.yumo233.worldbox.sim.SimRandom.bits
com.yumo233.worldbox.sim.SimRandom.unit
com.yumo233.worldbox.sim.SimRules.applyHit
com.yumo233.worldbox.sim.SimRules.clampHappiness
com.yumo233.worldbox.sim.SimRules.garrisonWithTribute
com.yumo233.worldbox.sim.SimRules.stanceKey
com.yumo233.worldbox.sim.SimRules.territoryRadiusForTier
com.yumo233.worldbox.sim.SimSettings.aiPolities
com.yumo233.worldbox.sim.SimSettings.banditRaidEnabled
com.yumo233.worldbox.sim.SimSettings.banditRaidIntervalDays
com.yumo233.worldbox.sim.SimSettings.banditRaidMinDay
com.yumo233.worldbox.sim.SimSettings.creatureAiPeriodTicks
com.yumo233.worldbox.sim.SimSettings.creatureRespawnPerDay
com.yumo233.worldbox.sim.SimSettings.creatureRosterCap
com.yumo233.worldbox.sim.SimSettings.marchSpeed
com.yumo233.worldbox.sim.SimSettings.settleMinDistance
com.yumo233.worldbox.sim.SimSettings.startPopulation
com.yumo233.worldbox.sim.SimSettings.techFoodThreshold
com.yumo233.worldbox.sim.SimTerrain.foodYield
com.yumo233.worldbox.sim.SimTerrain.isSettleable
com.yumo233.worldbox.sim.SimView.AllianceColor
com.yumo233.worldbox.sim.SimView.War
com.yumo233.worldbox.sim.SimView.nextArmyId
com.yumo233.worldbox.sim.SimView.nextCityId
com.yumo233.worldbox.sim.SimView.nextPolityId
com.yumo233.worldbox.sim.WarIgnitionTest.Timeline.toString
com.yumo233.worldbox.sim.WeightedDraw.Candidate
com.yumo233.worldbox.sim.WeightedDraw.draw
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.clear
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.isReady
com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns.setReadyAt
com.yumo233.worldbox.sim.behaviour.BehaviourLayer.priority
com.yumo233.worldbox.sim.behaviour.BehaviourPlan.routable
com.yumo233.worldbox.sim.behaviour.BehaviourRandom.nextInt
com.yumo233.worldbox.sim.behaviour.BehaviourRandom.nextIntBetween
com.yumo233.worldbox.sim.behaviour.IdleMotion.hasPendingMove
com.yumo233.worldbox.sim.behaviour.IdleMotion.nextMoveTick
com.yumo233.worldbox.sim.behaviour.IdleMotion.nextTurnTick
com.yumo233.worldbox.sim.behaviour.ResidentAnchors.Point
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.baseWeight
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.cooldownTicks
com.yumo233.worldbox.sim.behaviour.ResidentBehaviour.layer
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourBrain.decide
com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState.idle
com.yumo233.worldbox.sim.behaviour.ResidentGates.blocked
com.yumo233.worldbox.sim.behaviour.SimPathFollower.done
com.yumo233.worldbox.sim.behaviour.SimPathFollower.straightLine
com.yumo233.worldbox.sim.behaviour.SimPathFollower.tick
com.yumo233.worldbox.sim.behaviour.SimPathFollower.travelled
com.yumo233.worldbox.sim.behaviour.SimPathFollower.x
com.yumo233.worldbox.sim.behaviour.SimPathFollower.z
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Point
com.yumo233.worldbox.sim.behaviour.SimPathGrid.Passable.passable

-- GameTest 类清单（含 @GameTest 注册注解的源文件） --
src/main/java/com/yumo233/worldbox/gametest/AdvisorActionGameTest.java
src/main/java/com/yumo233/worldbox/gametest/AdvisorMailGameTest.java
src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityPlateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CityPolicyGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ColonySiteGameTest.java
src/main/java/com/yumo233/worldbox/gametest/CreatureGameTest.java
src/main/java/com/yumo233/worldbox/gametest/DiplomacyGameTest.java
src/main/java/com/yumo233/worldbox/gametest/DiplomacyPayloadGameTest.java
src/main/java/com/yumo233/worldbox/gametest/FarMeshGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameFrameworkGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GameSetupUiGameTest.java
src/main/java/com/yumo233/worldbox/gametest/GodDisasterGameTest.java
src/main/java/com/yumo233/worldbox/gametest/M5GameTest.java
src/main/java/com/yumo233/worldbox/gametest/M6GameTest.java
src/main/java/com/yumo233/worldbox/gametest/PlayabilityBatch1GameTest.java
src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentBehaviourSeamGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentCommandsGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentDamageGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentEntityGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentNameplateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentTargetOwnershipGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ResidentTickBudgetGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SandboxGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SetupGridGateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SimAgentGameTest.java
src/main/java/com/yumo233/worldbox/gametest/SimSyncGameTest.java
src/main/java/com/yumo233/worldbox/gametest/TimeControlGameTest.java
src/main/java/com/yumo233/worldbox/gametest/TravelGameTest.java
src/main/java/com/yumo233/worldbox/gametest/ViewStateGameTest.java
src/main/java/com/yumo233/worldbox/gametest/VoxelBaseColorGameTest.java

-- FQN 引用（sim 生产代码直接写全限定名，不经 import；含内部类 X.Y） --
file / external_pkg / count
src/main/java/com/yumo233/worldbox/sim/SandboxSim.java / net / 46
src/main/java/com/yumo233/worldbox/sim/SimControl.java / net / 2
src/main/java/com/yumo233/worldbox/sim/SimHost.java / net / 4
src/main/java/com/yumo233/worldbox/sim/SimHost.java / sandbox / 1
fqn_reference_count: 53

-- FQN 引用（javadoc 里的 {@code ...} / {@link ...}，仅文档提及，不算真耦合） --
file / external_pkg / count
src/main/java/com/yumo233/worldbox/sim/PolityPalette.java / god / 1
src/main/java/com/yumo233/worldbox/sim/SimControl.java / net / 1
fqn_javadoc_reference_count: 2

-- FQN 计入后的反向边（import 与 FQN 任一成立即算 sim 依赖该外部包） --
pkg | induced_by | via_fqn_only
god | test | -
net | production+test | yes
sandbox | production+test | yes
根目录 | production | -
reverse_edge_count_fqn_inclusive: 4
```

## 七、rebase 到 master 后的复测（2026-12-14）

复测树 = `origin/master` `a35a30f1`（234 已并入）+ 本 item 单提交 `a9ad85d2`。本节读数取代上面所有「当时读数」；上面的表格只作为「新旧脚本同树 A/B 一致」的证据保留。

老 14 字段（新旧脚本各跑一次、逐字节比对，全部一致）：

| 字段 | 值 |
|---|---|
| `scanned_java_files` | 478 |
| `sim_package` | com.yumo233.worldbox.sim |
| `sim_type_count` | 98 |
| `sim_production_type_count` | 75 |
| `sim_production_public_method_count` | 429 |
| `sim_public_type_count` | 49 |
| `sim_public_method_count` | 434 |
| `external_package_count` | 14 |
| `reverse_edge_count` | 0 |
| `reverse_edge_count_all` | 3 |
| `reverse_edge_count_test_only` | 3 |
| `gametest_class_count` | 36 |
| `gametest_sim_import_count` | 107 |
| `sim_production_outbound_file_count` | 0（清单为空） |

FQN 新增列：`fqn_reference_count` 53、`fqn_javadoc_reference_count` 2、`reverse_edge_count_fqn_inclusive` 3。

### 4 → 3 的原因（不动正则）

`reverse_edge_count_fqn_inclusive` 从当时的 4 掉到 3，是 master 自己的改动：`d6fafe81`「根目录配置走端口」把 `SimHost` 对根包 `Config` 的 import 换成端口，`根目录` 那条生产反向边消失，`god` / `net` / `sandbox` 三条仍在。这一列数的是「外部包条数」，不是引用次数，所以它本来就不等于 `fqn_reference_count`（53 = 引用出现次数）。

### 反证（本轮重测）

1. 把 `src/main/java/com/yumo233/worldbox/sim/SimHost.java:191` 的 `com.yumo233.worldbox.sandbox.SetupSession` 全限定名写法临时改成短名 → `fqn_reference_count` 53 → **52**。
2. 按字节还原该文件 → 回到 **53**（`git status` 干净）。
3. 更粗的一刀：把 sim 生产代码里所有 `com.yumo233.worldbox.net.` 前缀临时去掉（命中 3 个文件）→ `fqn_reference_count` 53 → **1**（只剩 sandbox 那条）；`git checkout --` 还原后回到 **53**。

`reverse_edge_count_fqn_inclusive` 在这两组里都是 3 不动：`net` / `sandbox` 本来就有测试代码诱导的反向边，FQN 只是把 `induced_by` 从「仅测试」升级成「生产 + 测试」。所以判「FQN 口径是否真的挂着」要看 `fqn_reference_count` 与逐行表，不看这条汇总数。

