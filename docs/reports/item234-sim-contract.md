# item234 sim 对外契约设计报告

范围：只出设计，零 `src/` 改动。新增 `tools/sim_surface_report.py`（报告全部数字的唯一来源）、`tools/sim_contract_docs_check.py`（G4 门禁）；产出 `docs/adr/0027-sim-external-contract.md`，更新 `CONTEXT.md` 的 sim 段。未开 PR，实现待主人拍板。

## 验收清单

- G1: 防「报告数字靠手算、脚本根本不产出数字」 / CHECK: `Select-String -Path tools/sim_surface_report.py -Pattern 'sim_type_count|sim_public_method_count|reverse_edge_count|gametest_sim_import_count'` / EXPECT: 命中统计赋值行与 `out.append` 打印行，说明数字确实由脚本计算并打印
- G2: 防「ADR 没落地或编号错」 / CHECK: `Get-ChildItem docs/adr -Name` / EXPECT: 列表以 `0027-sim-external-contract.md` 收尾，紧接 `0026`
- G3: 防「借设计之名偷改 src」 / CHECK: `git diff --stat origin/master...HEAD -- src` / EXPECT: 输出 0 行（空）
- G4: 防「报告正文里出现手算或编造的数字」 / CHECK: `python -X utf8 tools/sim_contract_docs_check.py` / EXPECT: `G4_RESULT=PASS`

## 逐条实跑原始输出

### G1

```text
===== G1: script contains printed stats =====
299:     sim_type_count = len(sim_types)
300:     sim_production_type_count = len(sim_production_types)
301:     sim_production_public_method_count = sum(
304:     sim_public_method_count = sum(len(info["methods"]) for info in sim_types.values())
305:     reverse_edge_count = len(reverse_edges)
306:     reverse_edge_count_test_only = len(reverse_edges_test_only)
307:     reverse_edge_count_all = len(reverse_edges_all)
341:     sim_public_type_count = sum(
353:     out.append(f"sim_type_count: {sim_type_count}")
354:     out.append(f"sim_production_type_count: {sim_production_type_count}")
355:     out.append(f"sim_production_public_method_count: {sim_production_public_method_count}")
356:     out.append(f"sim_public_type_count: {sim_public_type_count}")
357:     out.append(f"sim_public_method_count: {sim_public_method_count}")
358:     out.append(f"external_package_count: {len(external_edges)}")
359:     out.append(f"reverse_edge_count: {reverse_edge_count}")
360:     out.append(f"reverse_edge_count_all: {reverse_edge_count_all}")
361:     out.append(f"reverse_edge_count_test_only: {reverse_edge_count_test_only}")
362:     out.append(f"gametest_class_count: {len(gametest_classes)}")
363:     out.append(f"gametest_sim_import_count: {gametest_sim_imports}")
```

### G2

```text
===== G2: docs/adr listing =====
0001-simulation-core-free-of-minecraft.md
0002-one-world-two-look.md
0003-setup-flow-and-roles.md
0004-sodium-soft-dependency.md
0005-city-growth-and-foundation.md
0006-nameplate-and-aui-hud.md
0007-city-appearance-tiers.md
0008-ocean-and-lod-seam.md
0009-view-state-machine.md
0010-pixel-sprites-for-buildings-and-trees.md
0011-orthographic-sandbox-camera.md
0012-pixel-grid-and-sprite-tiers.md
0013-sandbox-pointer-controls.md
0014-sprites-always-upright.md
0015-war-visuals.md
0016-sandbox-controls-by-viewphase.md
0017-transition-fades.md
0018-resident-individuals.md
0019-population-capacity.md
0020-war-ignition.md
0021-right-drag-pan-place-confirm.md
0022-sandbox-pixel-bands.md
0023-resident-behaviour-layer.md
0024-creatures-layer.md
0025-shared-entity-and-movement-layers.md
0026-nameplate-always-on-top.md
0027-sim-external-contract.md

===== G2b: 0027 presence =====
FOUND: 0027-sim-external-contract.md
```

### G3

```text
===== G3: git diff --stat origin/master...HEAD -- src =====
G3_OUTPUT_LINES=0
```

### G4

```text
===== G4: report body checked against script output =====
== G4.1 头部计数：ADR 值 vs 脚本值 ==
OK    scanned_java_files: script=454 adr=[454]
OK    sim_type_count: script=90 adr=[90]
OK    sim_production_type_count: script=69 adr=[69]
OK    sim_production_public_method_count: script=401 adr=[401]
OK    sim_public_type_count: script=40 adr=[40, 40]
OK    sim_public_method_count: script=406 adr=[406]
OK    external_package_count: script=14 adr=[14]
OK    reverse_edge_count: script=7 adr=[7, 7, 7]
OK    reverse_edge_count_test_only: script=0 adr=[0]
OK    gametest_class_count: script=34 adr=[34]
OK    gametest_sim_import_count: script=107 adr=[107]
OK    sim_production_outbound_file_count: script=2 adr=[2]
== G4.2 反向边调用文件数：ADR 正文 vs 脚本明细 ==
OK    advisor: adr=8 script=8
OK    far: adr=1 script=1
OK    game: adr=1 script=1
OK    god: adr=7 script=7
OK    net: adr=3 script=3
OK    sandbox: adr=2 script=2
OK    根目录: adr=1 script=1
== G4.3 reverse_edge_count_test_only 必须为 0（7 条全是生产诱导） ==
OK    reverse_edge_count_test_only=0
== G4.4 生产带出边文件恰为 SimHost.java + SimSyncService.java ==
OK    count=2 files=['src/main/java/com/yumo233/worldbox/sim/SimHost.java', 'src/main/java/com/yumo233/worldbox/sim/SimSyncService.java']

G4_RESULT=PASS
G4_EXIT=0
```

## 脚本原始输出全文

以下为 `python -X utf8 tools/sim_surface_report.py` 的完整原始输出，是本报告中所有数字的唯一出处。

```text
== sim 对外表面报告（tools/sim_surface_report.py 原始输出） ==
repo_root: C:\Users\Administrator\orca\workspaces\小游戏mod\i234-sim-contract
scanned_java_files: 454
sim_package: com.yumo233.worldbox.sim
sim_type_count: 90
sim_production_type_count: 69
sim_production_public_method_count: 401
sim_public_type_count: 40
sim_public_method_count: 406
external_package_count: 14
reverse_edge_count: 7
reverse_edge_count_all: 7
reverse_edge_count_test_only: 0
gametest_class_count: 34
gametest_sim_import_count: 107

-- 反向边（外部包 -> sim，且 sim -> 该外部包，构成双向环；含仅测试诱导） --
pkg | induced_by | sim_types_imported | sim_import_stmts | files | sim_imports_back
advisor | production | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.Stance | 20 | 8 | AiActionService, PendingOrders
far | production | com.yumo233.worldbox.sim.SimSyncService | 1 | 1 | SandboxHeightmapFactory
game | production | com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 6 | 1 | GameRules, GameSavedData, GameService
god | production+test | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService, com.yumo233.worldbox.sim.SimView | 25 | 7 | GodPermissions, GodTools
net | production+test | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 20 | 3 | SimSnapshot, SimSnapshotPayload, SimStateRecord
sandbox | production+test | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost | 5 | 2 | SandboxDimension, SandboxHeightmap, SandboxParams, SetupSites, SimSavedData
根目录 | production | com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 2 | 1 | Config

-- 生产反向边（sim 的生产代码也导入该外部包） --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.Stance | 20 | 8
far | com.yumo233.worldbox.sim.SimSyncService | 1 | 1
game | com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 6 | 1
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService, com.yumo233.worldbox.sim.SimView | 25 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 20 | 3
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost | 5 | 2
根目录 | com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 2 | 1

-- 仅测试代码诱导的反向边（只有 sim 自身测试导入、生产 sim 不导入） --
pkg | sim_types_imported | sim_import_stmts | files

-- 反向边明细：包外调用文件（全部反向边，含仅测试诱导） --
[advisor]
  src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorMailKind.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorToolArgs.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java
  src/main/java/com/yumo233/worldbox/advisor/AiActionService.java
  src/main/java/com/yumo233/worldbox/advisor/MailDigest.java
  src/main/java/com/yumo233/worldbox/advisor/PendingOrders.java
[far]
  src/main/java/com/yumo233/worldbox/far/WorldBoxNetwork.java
[game]
  src/main/java/com/yumo233/worldbox/game/GameService.java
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
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- sim 向外导入（生产代码，消解对象：sim -> 外部包，消掉后该反向边即断） --
target_pkg | sim_imports | files
advisor | AiActionService, PendingOrders | 1
far | SandboxHeightmapFactory | 1
game | GameRules, GameSavedData, GameService | 2
god | GodPermissions | 1
net | SimSnapshot, SimSnapshotPayload | 1
sandbox | SandboxDimension, SandboxHeightmap, SandboxParams, SimSavedData | 2
worldgen | SandboxChunkGenerator | 1
根目录 | Config | 1

-- sim 测试代码向外导入（仅测试侧，不计入生产反向边） --
target_pkg | sim_imports | files
god | GodTools | 1
net | SimSnapshot, SimStateRecord | 5
sandbox | SetupSites | 1

-- sim 生产代码里带出边的源文件（去重） --
  src/main/java/com/yumo233/worldbox/sim/SimHost.java
  src/main/java/com/yumo233/worldbox/sim/SimSyncService.java
sim_production_outbound_file_count: 2


-- 外部包 -> sim 调用文件清单（全部外部包，供契约盘点引用） --
[advisor]
  src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
  src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java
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
  src/main/java/com/yumo233/worldbox/command/SandboxUiCommands.java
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
  src/main/java/com/yumo233/worldbox/far/WorldBoxNetwork.java
[game]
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
[sandbox]
  src/main/java/com/yumo233/worldbox/sandbox/SetupService.java
  src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java
[根目录]
  src/main/java/com/yumo233/worldbox/WorldBoxMod.java

-- 外部包对 sim 的直接导入（含未成环的） --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.Stance | 20 | 8
build | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules | 5 | 3
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 2 | 2
client.render | com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate | 2 | 2
client.ui | com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SimRules | 6 | 3
command | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.EventLog, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimSyncService, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 35 | 7
entity | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.CreatureState, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.ResidentNameplate, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns, com.yumo233.worldbox.sim.behaviour.BehaviourPlan, com.yumo233.worldbox.sim.behaviour.BehaviourRandom, com.yumo233.worldbox.sim.behaviour.IdleMotion, com.yumo233.worldbox.sim.behaviour.ResidentAnchors, com.yumo233.worldbox.sim.behaviour.ResidentBehaviour, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector, com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState, com.yumo233.worldbox.sim.behaviour.SimPathFollower, com.yumo233.worldbox.sim.behaviour.SimPathGrid | 36 | 10
far | com.yumo233.worldbox.sim.SimSyncService | 1 | 1
game | com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 6 | 1
gametest | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.AllianceBonuses, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.Battle, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.Creature, com.yumo233.worldbox.sim.CreatureLedger, com.yumo233.worldbox.sim.CreatureRaid, com.yumo233.worldbox.sim.CreatureSpecies, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.ResidentDuty, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimSyncService, com.yumo233.worldbox.sim.SimTerrain, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 107 | 25
god | com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Resident, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService, com.yumo233.worldbox.sim.SimView | 25 | 7
net | com.yumo233.worldbox.sim.Alliance, com.yumo233.worldbox.sim.Army, com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.DiplomacyMail, com.yumo233.worldbox.sim.DiplomacyOffice, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.Polity, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimEvent, com.yumo233.worldbox.sim.SimEventKind, com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimRules, com.yumo233.worldbox.sim.SimView, com.yumo233.worldbox.sim.Stance | 20 | 3
sandbox | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimHost | 5 | 2
根目录 | com.yumo233.worldbox.sim.SimHost, com.yumo233.worldbox.sim.SimSyncService | 2 | 1

-- test 侧对 sim 的直接导入 --
pkg | sim_types_imported | sim_import_stmts | files
advisor | com.yumo233.worldbox.sim.CityPolicy, com.yumo233.worldbox.sim.MailStatus, com.yumo233.worldbox.sim.MailType, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.Stance | 12 | 8
client.pixel | com.yumo233.worldbox.sim.SimEventKind | 1 | 1
client.ui | com.yumo233.worldbox.sim.PolityPalette, com.yumo233.worldbox.sim.Stance | 2 | 1
god | com.yumo233.worldbox.sim.City, com.yumo233.worldbox.sim.SandboxSim, com.yumo233.worldbox.sim.SimTerrain | 3 | 1
net | com.yumo233.worldbox.sim.MailType | 1 | 1
sandbox | com.yumo233.worldbox.sim.SimRules | 1 | 1

-- sim 公开面：类型 -> 包外调用方与触到的方法 --
type | kind | public_methods | imported_by_pkgs | importer_files | used_outside
com.yumo233.worldbox.sim.AiAllianceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Alliance | class | 7 | command, gametest, net | 4 | allianceBonuses, describe, has, size, toString
com.yumo233.worldbox.sim.AllianceBonusCombatTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.AllianceBonuses | record | 5 | client.ui, command, gametest | 4 | attackMultiplier, defenseMultiplier, describe, forLevel, hasImplementedEffect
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
com.yumo233.worldbox.sim.PolityPalette | class | 0 | client.ui, god | 2 | -
com.yumo233.worldbox.sim.PopulationCapTest | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.Resident | class | 2 | command, entity, gametest, god | 5 | describe, toString
com.yumo233.worldbox.sim.ResidentDuty | enum | 2 | client.render, entity, gametest | 4 | -
com.yumo233.worldbox.sim.ResidentDutyTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentLedgerTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNameplate | class | 2 | client.render, entity | 2 | hasName, shouldShowName
com.yumo233.worldbox.sim.ResidentNameplateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.ResidentNames | class | 1 | - | 0 | -
com.yumo233.worldbox.sim.ResidentPlacement | class | 3 | - | 0 | -
com.yumo233.worldbox.sim.RestoreStateTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SandboxSim | class | 95 | advisor, build, command, entity, game, gametest, god, net, sandbox | 43 | Spot, activeResidentSpots, allianceId, alliances, armies, army, battleTotal, bindPlayerPolity, canDeclareWar, cities, city, clearColonyTarget, colonyTarget, creatures, currentState, day, declareWar, diplomacy, drainBattles, emitCreatureKilled, eventCount, formAlliance, foundCity, foundCityForce, foundPolity, isInTruce, isSettleable, lastColonyReject, lastColonyRejectDay, lastExpansionChoice, marchSpeed, maxCities, maxResidentId, nearestResident, nextCityId, nextPolityId, orderArmy, orderAttack, orderExpand, pendingJumpDays, playerPolityId, polities, polity, recentEvents, removeResident, resetToEmpty, resident, residentCount, residentsOf, restoreState, seed, setCityPolicy, setColonyTarget, setMarchSpeed, setPlayerPolity, setSettleMinDistance, setSpeed, setStance, settleMinDistance, size, snapshot, spawnArmy, spawnResidents, speed, speedPeriodMillis, stance, territoryRadius, tick, wars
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
com.yumo233.worldbox.sim.SimEvent | record | 5 | command, game, gametest, net | 5 | params, toString
com.yumo233.worldbox.sim.SimEventKind | enum | 0 | client.pixel, game, gametest, net | 7 | -
com.yumo233.worldbox.sim.SimHost | class | 17 | advisor, build, command, entity, game, gametest, god, net, sandbox, 根目录 | 39 | advance, clearSaved, get, jump, onServerStopped, onServerTick, peek, reset, saveNow, savedState, seedOf, spawnWildPolities, startEmpty, view
com.yumo233.worldbox.sim.SimHost.HeightmapTerrain | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimRandom | class | 2 | - | 0 | -
com.yumo233.worldbox.sim.SimRules | class | 20 | build, client.ui, command, entity, gametest, net, sandbox | 20 | allowsAutoAttack, allowsAutoExpand, capacityFor, cityName, defenseMultiplier, expandCooldownDays, foodConsumptionMultiplier, garrisonForPopulation, garrisonMultiplier, growthMultiplier, mix, polityName, setupThreePopulations, tierForPopulation, wallsForTier
com.yumo233.worldbox.sim.SimSyncService | class | 8 | command, far, game, gametest, god, 根目录 | 8 | buildSnapshot, onServerStopped, onServerTick, pushNow, select, settings
com.yumo233.worldbox.sim.SimSyncService.ByteArrayCache | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimSyncService.Settings | class | 10 | - | 0 | -
com.yumo233.worldbox.sim.SimTerrain | interface | 3 | gametest, god | 3 | allLand
com.yumo233.worldbox.sim.SimView | interface | 26 | command, gametest, god, net | 6 | allianceId, allianceLevel, alliances, armies, army, cities, city, day, eventCount, marchSpeed, nextTickInMillis, polities, polity, recentEvents, size, snapshot, speed, stance, territoryRadius, truceDaysLeft, wars
com.yumo233.worldbox.sim.SimView.AllianceColor | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SimView.War | record | 0 | - | 0 | -
com.yumo233.worldbox.sim.SpeedAdvanceTest | class | 0 | - | 0 | -
com.yumo233.worldbox.sim.Stance | enum | 0 | advisor, client.ui, command, gametest, net | 12 | -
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
com.yumo233.worldbox.sim.ResidentPlacement.x
com.yumo233.worldbox.sim.ResidentPlacement.z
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
com.yumo233.worldbox.sim.SimSyncService.forPlayer
com.yumo233.worldbox.sim.SimSyncService.isSandboxPlayer
com.yumo233.worldbox.sim.SimSyncService.Settings.beamText
com.yumo233.worldbox.sim.SimSyncService.Settings.flag
com.yumo233.worldbox.sim.SimSyncService.Settings.selectedText
com.yumo233.worldbox.sim.SimSyncService.Settings.setFlag
com.yumo233.worldbox.sim.SimSyncService.Settings.setTerritoryBeam
com.yumo233.worldbox.sim.SimSyncService.Settings.setTerritoryMode
com.yumo233.worldbox.sim.SimSyncService.Settings.territory
com.yumo233.worldbox.sim.SimSyncService.Settings.territoryBeam
com.yumo233.worldbox.sim.SimSyncService.Settings.territoryModeText
com.yumo233.worldbox.sim.SimSyncService.Settings.territoryOutline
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

## 结论

- 契约设计落在 [ADR 0027](../adr/0027-sim-external-contract.md)：对外只留三扇门（宿主 / 只读视图 / 写入指令）加契约数据，其余降为 `sim` 内部；7 条反向依赖改端口，先迁 `SimSyncService` 一刀断 `net` / `god`。
- 术语进 `CONTEXT.md`：新增「模拟门面」，「模拟核心」指向它。
- 7 条反向边全部由生产代码诱导（`reverse_edge_count_test_only: 0`）；生产带出边只落在 `SimHost.java` 与 `SimSyncService.java` 两个文件。
- GameTest 的 107 条 sim import 按四批（只读断言 / 写入操作 / 契约数据 / 直连核心）迁移，各批带验收标准。
- 所有数字来自 `tools/sim_surface_report.py` 原始输出；G1–G4 均实跑并贴原始输出。
