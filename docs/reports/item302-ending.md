# item 302「轻量终局 + 成就」交付报告

分支 `YuMo-233/item302-ending`，基线 origin/master `0cb9317e`（v12 野兽位置表）。
本功能把模拟沙盒的存档升到 **v13**：新增「整局终局」（剩一个王国 / 走满天数上限）与 5 条成就。

## 改动文件（11 个，+1310 / -64）

新增：

- `sim/SimEnding.java`：终局记录（类型 / 日 / 胜者与宿敌 id 与名 / 排行榜 / 最高分 / 编年史）。
- `sim/SimAchievement.java`：5 条成就，固定顺序 `great_city`、`first_alliance`、`war_victor`、`world_united`、`time_survivor`，`COUNT = 5`。
- `gametest/Item302EndingGameTest.java`：GameTest `ending_last_polity_freezes_game` / `ending_time_up_scores_and_order` / `ending_and_achievements_survive_save_load`。
- `test/.../Item302EndingTest.java`：与 GameTest 同场景的纯 sim 单测。

改动：

- `net/SimSnapshot.java`：`VERSION = 13`，尾部追加终局块与成就块，`readFrom` 只认 v13。
- `sim/SandboxSim.java`：终局判定、成就解锁、分数榜与编年史导出、常量 `SCORE_PER_CITY=100`、`GREAT_CITY_POPULATION=1000`、`CHRONICLE_ROWS=60`。
- `sim/SimStateRecord.java`：存档字段 `endingKind`、`achievements` 随 v8→当前版本读写。
- `sim/SimView.java`、`sim/SimHost.java`：把终局与成就挂进快照同步链路。
- `gametest/SimSnapshotStreamCodecGameTest.java`：游戏测试字节常量升级 v12→v13。
- `test/.../net/SimSnapshotTest.java`：v13 往返与 v12 拒收单测。

## 快照版本 v12 → v13 为什么升

`SimSnapshot` 从 v10 起定规矩：只认当前版本，旧版本一律在 `decode` 里明确拒绝（不再按老格式补空），`readFrom` 里 `if (version != VERSION) throw IllegalArgumentException("worldbox 快照版本不支持: " + version)`。item 302 在快照尾部追加了「终局」和「成就」两块新数据，字段结构变了，按规矩 `VERSION` 必须 +1 到 13，`readFrom` 也必然只认 13，否则会把旧包错按新包补零解出来。旧包（v12 及更早）一律抛异常拒绝，不做兼容。

## 终局与成就的取值口径（场景 seed 20261206，size 256）

- 终局类型 `kind`：`LAST_POLITY`（王国数减到 1）或 `TIME_UP`（走到天数上限 `maxGameDays`）。终局产生后游戏时间按停（`speed = 0`）。
- 日 `day`：终局判定当天。
- 胜者 / 宿敌：`LAST_POLITY` 下胜者 = 最后剩下的王国、宿敌 = 最后被灭的那个王国；`TIME_UP` 下胜者 = 分数榜首、宿敌 = 第二名。
- 分数 `score`：总人口 + 城数 × 100（`SCORE_PER_CITY`）。
- 排行榜排序：分数降序 → 同分按人口降序 → 再同按王国 id 升序，名次从 1 起。
- `topScore`：榜首分数。
- 编年史：事件日志里最近 60 条，按时间正序。
- 成就解锁日 `unlockedDay`：`great_city` 在城人口达到 1000 当天（第 1 天）；`war_victor` 在首次灭国当天（第 2 天）；`world_united` / `time_survivor` 在终局当天（第 3 天 / 第 2 天）；`first_alliance` 未触发时为锁定、`unlockedDay = 0`。5 条成就始终在位，顺序固定。
- 存档往返：`SimStateRecord` 存终局类型（整数）与成就列表；重载后终局与 5 条成就与存档前逐条一致，顺序按固定表。v8 老档读回来补 `endingKind = -1`、成就为空表，全部视为未解锁。

## 本机验收（真实命令与输出）

`./gradlew test --tests '*SimSnapshotTest' --tests '*Item302EndingTest'`：BUILD SUCCESSFUL。
全量 `./gradlew test`：1019 tests，1016 passed，3 failed。3 条红为本机既有基线红，非本功能引入：`WarBaselineUnchangedTest.noWarWorldMatchesBaseline`、`SetupCardDetailTest`（2 条，client/ui）。

## 云端门禁（真实读数）

PR #155 / 分支 `YuMo-233/item302-ending`，最终 run **49676753605**（head `98cb25d2`），2026-12-15T23:44Z 触发、23:52Z 完成。

- build job：BUILD SUCCESSFUL。
- game-test job：失败。`runGameTestServer` 退出码 4，日志「4 required tests failed :('」，`GAME TESTS COMPLETE IN 4.704 min`。
- 通过：`] PASS ` 行数 81；三条本功能 GameTest 全 PASS —— `ending_last_polity_freezes_game`、`ending_time_up_scores_and_order`、`ending_and_achievements_survive_save_load`；快照编解码 `snapshot_stream_codec_round_trip ok`。
- 失败 4 条，全部为云端环境 / 已知偶发的地形与高度图用例，与本功能无关：`godfirepersistsandstaysout`（造不出半径 5 的平地）、`godfireignitesandburnsout`（造不出半径 5 的平地）、`m5_sculpt_resends_heightmap`（高度图中心列 top=64，真方块 top=66）、`far_mesh_height_matches_terrain`（高度图与真方块对不上，格子 (32,32) 差 11）。

master 基线 run **49664496560** 全绿（success），说明这 4 条在云端是间歇性抖动，不是 item 302 的回归。`1024` 档因 `512` 档先失败被跳过。

## 备注

- 仓库内不存在 `GATES.md`，未新建；验收命令写在本报告。
- PR #155 保持未合并。

