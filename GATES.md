# GATES — 小游戏mod（WorldBox · NeoForge 1.21.1）

> GATES.md 是这个工作区当前任务的验收合同，不是账本。
> 1) 工作区里只写本轮任务的门禁；开工先把上一轮的段清掉，历史用 `git log -S "G114" -- GATES.md` 查。
> 2) 合进 master 只带本轮的段；master 上只保留还没收工的任务段，收工即删。
> 3) 引用门禁必须带段名，如「G173（文档归位段）」；新段开新号段，动手前先查 master 已占的最大号。

- [x] G1: 能编译打包（防改坏构建）
  CHECK: ./gradlew build --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G2: 产物 jar 确实生成（防只编译不出包）
  CHECK: ls build/libs/worldbox-*.jar
  EXPECT: 存在
  CWD: .

- [x] G3: 数据生成器能跑通（改了注册表/方块/物品/配方后必跑）
  CHECK: ./gradlew runData --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G4: 模组元数据展开正确（防 ${mod_version} 之类占位符没替换）
  CHECK: unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml
  EXPECT: 包含 "version=\"1.0.0\""，且包含 "modId=\"yumoai\""
  CWD: .

- [x] G5: yumoai 依赖能解析（防坐标写错 / 忘了 publishToMavenLocal）
  CHECK: ./gradlew dependencies --configuration runtimeClasspath --console=plain
  EXPECT: 包含 "com.yumo233:yumoai:1.0.2"
  CWD: .

- [x] G6: 沙盘维度存在且地形有起伏（防 dimension / noise_settings 写坏、地形压成一块平板）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS sandbox_terrain_has_relief" build/gametest.log
  EXPECT: 含 "PASS sandbox_terrain_has_relief"，且同一次运行含 "All 8 required tests passed :)"
  CWD: .
  断言内容：`server.getLevel(worldbox:sandbox)` 非 null；中心区块能生成且中心地表高度在 60~100；
  棋盘内 8 个比例化采样点的地表高度极差 ≥3；每点 ≤95；全盘地面最高 ≤95 且 ≥90% 的列落在 y=60~91；
  有水列占比 1%~70%（水/平地/丘陵三种都在）。实测值见下「当前状态」。

## 打包自检：worldbox 只当使用方，自己不嵌任何 jar

- CHECK: unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 输出 0（第三方库由 yumoai 的 jarJar 负责，worldbox 不重复嵌）

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
- yumoai 是本地 Maven 坐标（`com.yumo233:yumoai`），先在 yumoai 工程跑 `./gradlew publishToMavenLocal`；解析不到就**停下来报告**，别换版本、别改 yumoai 迁就

## 居民名册门禁（G200-1 ~ G200-8，2026-12-06）

Item 110（分期 A1）：模拟里真的有了一群人——每座城一份名册，居民有编号/名字/职业/出生日；
人口是名册长度，`city.population` 降成缓存。存档升 v4，v3 老档读进来补齐名册。画面零变化
（渲染、走动、寻路、逐个体战斗留给 A2/A3）。跑 GameTest 前先拿了 `mcgate.cmd acquire
--holder residents-a1 --kind headless --hold 120`（`ACQUIRED slot=headless-1`），跑完已 `release`
（`RELEASED slot=headless-1 holder=residents-a1`）。

- [x] G200-1: 全量构建通过
  CHECK: `./gradlew build --console=plain`
  EXPECT: `BUILD SUCCESSFUL`，编译 + 检查全过
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 1s`，`7 actionable tasks: 1 executed, 6 up-to-date`
  （紧接 G200-2 后跑，任务复用上一次结果；改动前首次构建为 `BUILD SUCCESSFUL in 11s`）。日志 `build/g200-1-build.log`。

- [x] G200-2: 单测全量重跑全绿
  CHECK: `./gradlew test --no-build-cache --rerun-tasks --console=plain`（不用 `cleanTest test`）
  EXPECT: `BUILD SUCCESSFUL`，`build/test-results/test/TEST-*.xml` 全 PASSED、0 FAILED
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 15s`；319 个用例、319 PASSED、0 FAILED
  （含新增 `ResidentLedgerTest` 8 条）。日志 `build/g200-2-test.log`。

- [x] G200-3: 名册账本单测 ≥ 6 条
  CHECK: `./gradlew test --tests com.yumo233.worldbox.sim.ResidentLedgerTest --console=plain`
  EXPECT: 名字确定性、名字差异率、出生加人、饥荒减人、tick 后人口 == 名册长度、存盘往返（含
          `nextResidentId` 不撞）都有用例，且全 PASSED
  CWD: .
  实测（2026-12-06）：8 条全 PASSED——`name_is_deterministic_for_same_arguments`、
  `names_are_at_least_90_percent_distinct_across_city_and_serial`、
  `founding_a_city_spawns_one_resident_per_population`、
  `famine_removes_residents_and_never_reuses_ids`、
  `every_tick_keeps_population_equal_to_roster_size`、`save_round_trip_keeps_roster_and_next_id`、
  `v3_stream_is_read_and_roster_is_backfilled`、`residents_of_is_a_copy`。

- [x] G200-4: v3 字节流能读并补齐名册
  CHECK: `ResidentLedgerTest.v3_stream_is_read_and_roster_is_backfilled`
  EXPECT: 构造一份 v3 数据（正常跑出 v4 状态 → 把 `dataVersion` 改成 3 再 `encode()`，编码器按
          版本号跳过居民块，产出无居民块的 v3 流）→ `decode()` 后 `residents` 为空 →
          `restoreState` 后每城名册长度 == `CityRecord.population`、名字 ==
          `ResidentNames.name(seed, cityId, i)`、生日 == `max(0, day - (i % 20))`、
          `nextResidentId` == 总人数 + 1；再 tick 10 天不变量仍成立
  CWD: .
  实测（2026-12-06）：该用例 PASSED（8 条里的第 7 条），补齐后连续 tick 10 天每城
  `population == residentsOf(cityId).size()` 全成立。

- [x] G200-5: GameTest 1024 档全过
  CHECK: `./gradlew runGameTestServer --console=plain`（`run/config/worldbox-common.toml` 第 19 行
         `size = 1024`）
  EXPECT: `All N required tests passed :)`，无 FAIL
  CWD: .
  实测（2026-12-06）：`========= 81 GAME TESTS COMPLETE IN 1.189 min ======================` +
  `All 81 required tests passed :)`，含新增 `g200_resident_command_readings`。日志 `build/gametest-1024.log`。
  （G107 当时写的 70 是当时的用例总数，本期新增 GameTest 后为 81。）

- [x] G200-6: GameTest 512 档全过并还原配置
  CHECK: 把第 19 行 `size` 改成 `512`，跑同一条命令；跑完再改回 `1024`
  EXPECT: `All 81 required tests passed :)`；`grep -n "size" run/config/worldbox-common.toml` 第 19 行为 `1024`
  CWD: .
  实测（2026-12-06）：`========= 81 GAME TESTS COMPLETE IN 38.58 s ======================` +
  `All 81 required tests passed :)`。日志 `build/gametest-512.log`。跑完已还原，第 19 行复核为 `size = 1024`。

- [x] G200-7: 命令读数对账（总数 == 各城人口之和，tick 后仍相等）
  CHECK: 服务端里依次跑 `/worldbox sim residents`、`/worldbox sim city list`、`/worldbox sim tick 10`、
         再跑前两条；读数以 `ResidentCommandsGameTest` 抄进服务端日志的形式留存
  EXPECT: 每城人口之和 == 居民总数（tick 前、tick 10 天后各一次）；单城头部「人口N · 居民N人」
          与名册一致；前 10 行 `#id 名字 生于第N天` 与名册逐条一致
  CWD: .
  实测（2026-12-06，1024 档，服务端真实输出）：
          `[g200] sim residents: 第0天 · 居民60人 · 城3座 · 平均每城20.0人 · 最大编号#60`
          `[g200] sim city list: #1 云起城 国1 @512,512 人口20 ...`
          `[g200] sim city list: #2 黄沙堡2 国2 @612,512 人口20 ...`
          `[g200] sim city list: #3 苍岭港3 国3 @612,612 人口20 ...`
          tick 前 `20+20+20 = 60` == 总人数 60；`sim tick 10` 后
          `[g200] sim residents (after tick 10): 第10天 · 居民90人 · 城3座 · 平均每城30.0人 · 最大编号#90`，
          各城 `人口30`，`30+30+30 = 90` == 总人数 90。512 档读数相同（60 → 90）。
          完整输出见 `docs/reports/item110-residents-a1.md` §6。

- [x] G200-8: 不存在的城回一行中文拒绝、不抛异常
  CHECK: `/worldbox sim residents 9999`
  EXPECT: 恰好一行 `没有城 #9999，用 /worldbox sim city list 看现有城`，不抛异常
  CWD: .
  实测（2026-12-06）：`[g200] sim residents 9999: 没有城 #9999，用 /worldbox sim city list 看现有城`，
  恰好一行（用例断言行数与文案）。


## AI 参谋接线（G250 起，2026-12-07，分支 YuMo-233/feature-ai-advisor-wiring）

- [x] G250: yumoai 依赖升到 1.1.2 且 CI 检出同一个提交
  CHECK: `grep -n "yumoai:1" build.gradle`；`grep -n "YUMOAI_REF:" .github/workflows/build.yml`；`gh run view 47683119586 --json conclusion,jobs -q '.conclusion, (.jobs[]|.name+" "+.conclusion)'`
  EXPECT: 依赖是 `1.1.2`；`YUMOAI_REF` 是 `f997189c0b1d0bfcb74482577019808003628c6d`（它的 `gradle.properties` 里 `mod_version=1.1.2`）；CI 总结论 `success`，`build` / `game-test` 两个 job 都 `success`
  CWD: worldbox 检出根
  实测（2026-12-07）：`198:    implementation "com.yumo233:yumoai:1.1.2"`；`32:  YUMOAI_REF: f997189c0b1d0bfcb74482577019808003628c6d`；CI run 47683119586 输出 `success` + `build success` + `game-test success`（512 与 1024 两个尺寸都是 `All 85 required tests passed`）。rebase 到 master `0ffb293` 之后复验：run 47731733720 同样 `build success` + `game-test success`（`All 86 required tests passed`，多出的是 G257 那条）。

- [x] G251: 参谋上下文组装单测
  CHECK: `./gradlew test --tests "com.yumo233.worldbox.advisor.AdvisorContextTest" --console=plain`；再从 `build/test-results/test/TEST-com.yumo233.worldbox.advisor.AdvisorContextTest.xml` 读 `tests/failures/errors`
  EXPECT: 0 失败；覆盖空快照（回「玩家不在对局中」）、超 12 城折叠、无军队（不输出「在外军队」行）、无事件（不输出「最近事件」行）、战争关系与事件只留最近 10 条
  CWD: worldbox 检出根
  实测（2026-12-07）：XML 头 `tests="5" skipped="0" failures="0" errors="0"`。折叠那条断言写的是「另 3 座：总人口 342 总兵 30」（15 城只列前 12）。

- [x] G252: 五个参谋工具注册与参数校验
  CHECK: `./gradlew test --tests "com.yumo233.worldbox.advisor.AdvisorToolsTest" --console=plain`；再从 `build/test-results/test/TEST-com.yumo233.worldbox.advisor.AdvisorToolsTest.xml` 读计数
  EXPECT: 0 失败；断言五工具名齐全、描述是中文且 `send_mail` 描述写了「玩家确认」、schema 是合法 JSON schema 对象；非法 policy / 超过 64 个 cityIds / 缺 armyId 一律被拒且不碰后端；工具回执截到 200 字
  CWD: worldbox 检出根
  实测（2026-12-07）：XML 头 `tests="6" skipped="0" failures="0" errors="0"`。

- [x] G253: 服务端越权与阶段校验（GameTest）
  CHECK: GitHub Actions `build.yml` 的 game-test job（`gh run view 47683119586 --log | grep -a "\[advisor\]"`），用例 `AdvisorActionGameTest.cannot_change_other_polity_city` / `rejected_when_game_not_running`
  EXPECT: 两条都 ok；改非本国城的整批被拒且文案含 `#<城> 不是你的城`（混着自家城也整批拒）、调别人军队被拒；对局不在 RUNNING 时任何动作被拒且文案含「对局不在进行中」
  CWD: worldbox 检出根（用例在 CI 上跑，不在本机跑全量）
  实测（2026-12-07）：512 与 1024 两个尺寸都打印 `[advisor] cannot_change_other_polity_city ok`、`[advisor] rejected_when_game_not_running ok`。

- [x] G254: 改城策 / 调兵真生效（GameTest）
  CHECK: 同上 CI run 的 `[advisor]` 行，用例 `AdvisorActionGameTest.city_policy_and_army_order_take_effect`
  EXPECT: `ok`；批量改策后每座城 `policy()` 都是目标值；`order_army` 带目标城时 `army.marching=true` 且 `targetCityId` 是目标，传 0 时目标清空且 `marching=false`
  CWD: worldbox 检出根
  实测（2026-12-07）：512 与 1024 两个尺寸都打印 `[advisor] city_policy_and_army_order_take_effect ok`。

- [x] G255: 宣战/背叛先确认、确认后才生效（GameTest）
  CHECK: 同上 CI run 的 `[advisor]` 行，用例 `AdvisorActionGameTest.war_needs_confirmation`
  EXPECT: `ok`；没带确认标记的 `send_mail declare_war` 被拒、文案含「确认」、两国仍和平；带确认标记后立刻转备战（`Stance.TENSION`，`DiplomacyOffice` 的 warPrepDays 倒计时），备战时满转 `WAR`；威胁信不需要确认直接发出
  CWD: worldbox 检出根
  实测（2026-12-07）：512 与 1024 两个尺寸都打印 `[advisor] war_needs_confirmation ok`。

- [ ] G256: 真机截图落盘（不要求 CI）
  CHECK: `ls -l docs/debug_shots/advisor/`
  EXPECT: `01-situation.png` / `02-city-policy.png` / `03-order-army.png` / `03b-army-panel.png` / `04-plan-card.png`（+ 点确认后的 `05-war-declared.png`）都在，全是 1920×1080 全屏、guiScale 2（`/api/screen/state` 报 `"width":960,"height":540,"scale":2.0`），聊天面板整块在画内；整条流程走干净开局（`game start` → `game place` → 阶段自己进 `RUNNING`），不许用 `/gamemode` 绕
  CWD: worldbox 检出根
  实测（2026-12-07）：待拍

- [x] G257: 开局落子后阶段自己进 RUNNING（GameTest）
  CHECK: GitHub Actions `build.yml` 的 game-test job：`gh run view 47731733720 --log | grep -a "game_start_then_place_enters_running\|required tests passed"`；用例 `GameFramework2GameTest.game_start_then_place_enters_running`
  EXPECT: 512 与 1024 两个尺寸都打印 `[worldbox-gametest] PASS game_start_then_place_enters_running`，总结行 `All 86 required tests passed`；用例断言 `game start` 把人切成旁观者之后本局名单里仍有人、中途改 gamemode 也不掉人、落子后阶段是 RUNNING 且模式被还原
  CWD: worldbox 检出根（用例在 CI 上跑，不在本机跑全量）
  实测（2026-12-07）：run 47731733720（`build` / `game-test` 都 `success`）。512 档 `[01:53:37] ... [worldbox-gametest] PASS game_start_then_place_enters_running` + `All 86 required tests passed :)`；1024 档 `[01:54:39] ... PASS game_start_then_place_enters_running` + `All 86 required tests passed :)`。修复前是 85 条用例，这条是第 86 条。日志里 `给 g257-player 推远景高度图失败（不影响选点）` 是 detached 测试玩家没连接、推 payload 失败，用例照样过。

## 战争可视化门禁（G163 ~ G172，2026-12-06，Item 104）

三样战争信号：战线描红、血迹与破城火焰、行军虚线。全部画进艺术像素缓冲（art RT，量化系数 0）；
服务端只多导出「交战对 + BATTLE 事件」，战斗 / 外交 / 行军规则与数值一行没改。

- [x] G163: 全量构建
  CHECK: ./gradlew build --console=plain > build/build-g163.log 2>&1
  EXPECT: BUILD SUCCESSFUL
  CWD: .
  实测（2026-12-07，合 master 后重跑）：`BUILD SUCCESSFUL in 13s`，退出码 0，产物 `build/libs/worldbox-1.0.0.jar` 1.0 MB。

- [x] G164: 全量单测
  CHECK: ./gradlew test --no-build-cache --rerun-tasks --console=plain；再聚合 build/test-results/test/*.xml
  EXPECT: failures=0 / errors=0，条数 ≥ 现有基线
  CWD: .
  实测（2026-12-07，合 master 后重跑）：`BUILD SUCCESSFUL in 19s`；聚合 **tests=361 failures=0 errors=0 skipped=0**
  （合 master 前 318 条，master 侧新增用例并进来）。

- [x] G165: 全量 GameTest 1024
  CHECK: run/config/worldbox-common.toml 的 `size = 1024`，`./gradlew runGameTestServer --console=plain > build/gametest-1024.log 2>&1`
  EXPECT: 含 `All N required tests passed` 且 N ≥ 基线，`failed at` 0
  CWD: .
  实测（2026-12-06 20:25，含本批在 `polity_destroyed_removes_entity_and_alliance` 里新加的 BATTLE / wars() 断言）：
  `All 80 required tests passed :)`（基线 75），`80 GAME TESTS COMPLETE IN 1.320 min`，`failed at` 计数 0，
  `BUILD SUCCESSFUL in 1m 47s`，退出码 0。

- [x] G166: 全量 GameTest 512
  CHECK: 同上把 `size` 临时改 512 再跑，跑完必须还原 1024
  EXPECT: `All N required tests passed` 且 `failed at` 0，收工后 `size = 1024`
  CWD: .
  实测（2026-12-06 20:26）：`All 80 required tests passed :)`（47.54 s），`failed at` 0，`BUILD SUCCESSFUL in 1m 11s`；
  跑完已还原 `run/config/worldbox-common.toml` 的 `size = 1024`（grep 第 19 行复核）。

- [x] G167: 快照 v7 往返 + v6 老数据
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.net.SimSnapshotTest"
  EXPECT: `warsAreSortedDedupedAndRoundTrip` / `signatureChangesWithWars` / `versionSixDataStillDecodesWithEmptyWars` 全 PASS
  CWD: .
  实测（2026-12-07，合 master 后重测）：3 条全 PASS；排序断言 `(9,4)/(2,7)/(7,2)` → `[(2,7),(4,9)]`（换位 + 去重 + 升序），
  `atWar` 两个方向都成立；v7 `encode`→`decode` 交战对原样回来；把末尾空 wars 表剪掉、版本号改 6 的 v6 字节
  decode 成功且 `wars()` 为空表。（合 master 时版本号重排：master 的 v6 = 阶段 + 关系表，本分支的交战对表顺延进 v7，
  表位置也挪到关系表之后；decode 同时接受 6 / 7。）

- [ ] G168: 战线像素
  CHECK: 真客户端截图 `docs/debug_shots/war/gates/g168-after.png`（两个交战国 + 至少一处接壤），
         用差分量法跟同机位「开战前」帧比：`python tools/war_shot_stats.py --before <开战前>.png --after docs/debug_shots/war/gates/g168-after.png`
  EXPECT: 差异里战线红像素 > 0；非接壤边界抽样仍是王国色
  CWD: .
  待补（2026-12-07）：本机视觉槽被扩容任务独占，实机组图未拍。可复跑取证脚本 `tools/g104_war_gates.py`
  已就位（宣战前后同机位落图 + 打 `view war` 读数），重跑后补 `docs/debug_shots/war/gates/g168-before.png`
  与 `g168-after.png`。

- [ ] G169: 血迹生存期
  CHECK: `/worldbox sim attack …` 触发一场战斗后连拍 `docs/debug_shots/war/gates/g169-2s.png` / `g169-13s.png`，
         `python tools/war_shot_stats.py --before <开战前>.png --after <战斗后>.png` 量血迹像素数
  EXPECT: 2 秒那张差异里血迹像素 > 0；13 秒那张 ≈ 0（痕迹按 10 秒生存期自然消失）
  CWD: .
  待补（2026-12-07）：本机视觉槽被扩容任务独占，实机组图未拍。`tools/g104_war_gates.py` 已就位
  （战斗后近景同机位连拍 3s / 13s），重跑后补 `docs/debug_shots/war/gates/g169-2s.png` 与 `g169-13s.png`。

- [ ] G170: 破城火焰
  CHECK: 攻城得手时截图 `docs/debug_shots/war/gates/g170-fire.png`，`python tools/war_shot_stats.py --before <开战前>.png --after docs/debug_shots/war/gates/g170-fire.png`
  EXPECT: 差异里 flame / flame_hot 像素 > 0
  CWD: .
  待补（2026-12-07）：本机视觉槽被扩容任务独占，实机组图未拍。`tools/g104_war_gates.py` 已就位
  （破城帧近景落图，火焰只能靠差分色带统计），重跑后补 `docs/debug_shots/war/gates/g170-fire.png`。

- [ ] G171: 行军虚线
  CHECK: 出军后隔一天截 `docs/debug_shots/war/gates/g171-t0.png` / `g171-t1.png`，两帧分别与同机位基准帧做差
  EXPECT: 线段端点位移 > 0、线长变短（读数写进交付报告）
  CWD: .
  待补（2026-12-07）：本机视觉槽被扩容任务独占，实机组图未拍。`tools/g104_war_gates.py` 已就位
  （隔一天两帧 + 读 `view war` 的 `march0=起点→终点` 几何端点），重跑后补
  `docs/debug_shots/war/gates/g171-t0.png` 与 `g171-t1.png`。

- [ ] G172: 近景不画线
  CHECK: 近景机位（透视）截图 `docs/debug_shots/war/gates/g172-near.png`，与同机位基准帧做差
  EXPECT: 差异里非血迹的纯红像素 ≈ 0、王国色虚线像素 ≈ 0，且血迹仍在
  CWD: .
  待补（2026-12-07）：本机视觉槽被扩容任务独占，实机组图未拍。`tools/g104_war_gates.py` 已就位
  （近景同机位帧量纯红与血迹两带），重跑后补 `docs/debug_shots/war/gates/g172-near.png`。
## 居民实体化 A2（Item 110）· G210-1 ~ G210-8

- [x] G210-1: 构建通过
  CHECK: `./gradlew build --console=plain`
  EXPECT: `BUILD SUCCESSFUL`
  CWD: worldbox 检出根
  实测（2026-12-07，改挂到 origin/YuMo/war-visuals `af6d905` 后）：`BUILD SUCCESSFUL in 12s`。同一分支早前基于 origin/master `5c688da` 的读数是 24s，基于 `0ffb293` 是 20s（再早 14s）。

- [x] G210-2: 单测全绿（含 A2 新增）
  CHECK: `./gradlew test --no-build-cache --rerun-tasks --console=plain`，再汇总 `build/test-results/test/*.xml` 的 tests/failures/errors
  EXPECT: `BUILD SUCCESSFUL`；tests = origin/YuMo/war-visuals 基线 361 + A2 新增 11 = 372，failures=0、errors=0、skipped=0
  CWD: worldbox 检出根
  实测（2026-12-07，改挂到 origin/YuMo/war-visuals `af6d905` 后）：`BUILD SUCCESSFUL in 15s`；汇总 `tests=372 failures=0 errors=0 skipped=0 files=51`。新增 11 条 = `net/SimSnapshotTest`（6→10：`roundTripResidents` / `clipsResidentsToHardLimit` / `decodeTruncatesOversizedResidentBlock` / `emptyResidentsRoundTrip`）+ 新建 `sim/ResidentDutyTest`（7 条：兵民分工幂等、无驻军全平民、无玩家活跃集为空、玩家并集、上限截断与升序、位置确定且在半径内、半径上限 12）。基线 361 由 `git grep -h "@Test" origin/YuMo/war-visuals -- 'src/test/*.java' | wc -l` 核对；改挂前基于 origin/master `5c688da` 的读数是 359（基线 348），更早基线 337（读数 348）来自 `0ffb293`，325（读数 336）再往前。

- [x] G210-3: GameTest 1024 档全过
  CHECK: `./gradlew runGameTestServer -Dsandbox.size=1024 --console=plain`
  EXPECT: `All 86 required tests passed :)`（合并 master 参谋分支后用例数 81→86），`BUILD SUCCESSFUL`
  CWD: worldbox 检出根（本机跑要先取 mcgate headless 槽；本轮走 CI）
  实测（2026-12-07）：CI run [47738005765](https://github.com/YuMo-233/worldbox/actions/runs/47738005765)（PR #12 头 `5c5509f`，`game-test` job `success`，4m44s）——512 与 1024 两档都打印 `All 86 required tests passed :)`。更早基于 `0ffb293` 的本机读数是 `All 81 required tests passed :)` / `1m 27s`。

- [x] G210-4: GameTest 512 档全过，跑完配置还原 1024
  CHECK: `./gradlew runGameTestServer -Dsandbox.size=512 --console=plain`，跑完 `grep -n "size" run/config/worldbox-common.toml`
  EXPECT: `All 86 required tests passed :)`；配置里 `size = 1024`
  CWD: worldbox 检出根
  实测（2026-12-07）：CI run 47738005765 的 512 档同样 `All 86 required tests passed :)`（job `success`）。更早基于 `0ffb293` 的本机读数是 `All 81 required tests passed :)` / `1m 24s`，跑完 `run/config/worldbox-common.toml:19:	size = 1024`（`-Dsandbox.size` 不落盘，配置本来就停在 1024）。

- [x] G210-5: 快照往返 + 活跃集上限（v6 底座合并后为 v7）
  CHECK: `./gradlew test --tests "com.yumo233.worldbox.net.SimSnapshotTest" --console=plain`
  EXPECT: `roundTripResidents` / `clipsResidentsToHardLimit` / `decodeTruncatesOversizedResidentBlock` / `emptyResidentsRoundTrip` 四条全绿
  CWD: worldbox 检出根
  实测（2026-12-07）：四条均绿（随 G210-2 的 372 条一起跑）。覆盖：3 城 6 人编解码后 id/cityId/duty/坐标逐条一致、`soldier()` 语义；倒序塞 400 人 → 构造即截到 256（首 id=1、末 id=256），编解码后仍是 256；手工拼一条 `count=300` 的流 → 解码只取 256 且不抛错；0 居民往返。版本号：master 的参谋分支占了 v6（对局阶段 + 两国关系），Item 104 的战争分支与 A2 又都把 v7 用在自己那套字段上，故本分支改挂到 `origin/YuMo/war-visuals` 之上统一成**一份 v7**：`SimSnapshot.VERSION = 7`、`VERSION_WITHOUT_WARS = 6`，编码顺序「事件块 → 两国关系块 → 交战对表 → 居民块」，`decode` 同时接受 6 和 7（v6 补空交战表 + 空居民表），`versionSixDataStillDecodesWithEmptyWarsAndResidents` 钉住这条兼容。

- [ ] G210-6: `/worldbox view residents` 打出四档人数
  CHECK: 沙盘里执行 `/worldbox view residents`，看聊天与日志里的那一行
  EXPECT: `居民 活跃=A 近景=B 纸片=C 跳过=D 皮肤=玩家xP/默认xQ`，且 `B + C <= A <= 256`
  CWD: worldbox 检出根（需 `mcadb.cmd launch` 起客户端进沙盘）
  实测：待补 —— 本机 visual 槽被扩容任务独占（2026-12-07 10:27 `visual-1` holder=`visual-spike-nodp`，机器上 1 个客户端、可用内存 0.9GB；协调人明确要求停拍），等槽释放后补拍。命令与渲染开关的代码已实现并编译通过，读数不许先编。

- [ ] G210-7: 三档截图 + 脚本量像素
  CHECK: `tools/g210_residents_shots.sh`（同机位拍 `res-{near,mid,far}-{off,on}.png`）后 `python tools/g210_residents_measure.py`
  EXPECT: near 最高连通域 ≥ 24 px；mid 高度 6..24 px 的连通域 ≥ 3 个；far 差分占比 < 0.01%
  CWD: worldbox 检出根
  实测：待补 —— 本机 visual 槽被扩容任务独占，等槽释放后补拍（同 G210-6；此前 2026-12-07 01:09 起 `visual-1` 被 `mcadb:sculpin` 占到 01:37，到期后立刻被 `mcadb:bonefish` 接手 1794 s）。测量脚本本身用合成图自测过三种判定（30 px 方块判 near PASS、3 个 10 px 方块判 mid PASS、全等图判 far PASS）；截图脚本已加 F1 藏 HUD，避免聊天回显被差分当成假人。

- [ ] G210-8: 同机位连拍 3 秒 fps 与基线差 ≤ 10%
  CHECK: 中档机位连发 7 次 `/worldbox view info`（每 0.5 s），分别在 `view residents off`（≈ 合并前基线，统计循环照跑）与 `on` 下各取一轮
  EXPECT: 两轮 fps 中位数相差 ≤ 10%
  CWD: worldbox 检出根
  实测：待补 —— 本机 visual 槽被扩容任务独占，等槽释放后补拍（同 G210-6）。取证脚本里的 fps 采样段已写好，`view residents off` 那一轮即合并前基线（统计循环照跑，只不落笔）。

---

## 沙盒操控第二轮门禁（Item 114，G114-1 ~ G114-9，2026-12-07）

ADR 0016（修订 0013 的 §1 与 §5）落地：滚轮方向对调（上滚 = 降低靠近、下滚 = 抬高拉远）、
俯瞰段右键不参与、近景段整体交还原版（抓鼠标 + 准星 + 左右键 + 抬头低头）、滚轮两段都生效。
分支 `YuMo/sandbox-controls-v2`，起点 `45e51ef`（origin/master）。GameTest 前用
`mcgate.cmd acquire --holder sandbox114 --kind headless --hold 30` 拿槽（`ACQUIRED slot=headless-1`），
两轮跑完 `RELEASED slot=headless-1 holder=sandbox114`。客户端门禁（G114-5 ~ 9）用
`mcadb.cmd launch --project <工区> --port 25599 --hold 45` 起，`mcadb.cmd stop` 收。

- [x] G114-1: 构建
  CHECK: `./gradlew build --console=plain`
  EXPECT: `BUILD SUCCESSFUL`
  CWD: .
  实测（2026-12-07 00:15）：`BUILD SUCCESSFUL in 11s`，`7 actionable tasks: 3 executed, 4 up-to-date`。
  复跑（2026-12-07 11:33，rebase 到 `origin/master` 3144141 后）：`BUILD SUCCESSFUL in 16s`，
  `7 actionable tasks: 5 executed, 2 up-to-date`（日志 `.tmp-sandboxv2/build3.log`）。

- [x] G114-2: 单测全量重跑
  CHECK: `./gradlew test --no-build-cache --rerun-tasks --console=plain`（不用 `cleanTest test`）
  EXPECT: 0 failures 0 errors
  CWD: .
  实测（2026-12-07 00:15）：`BUILD SUCCESSFUL in 13s`；`build/test-results/test/*.xml` 汇总 44 个套件
  `tests=341 failures=0 errors=0 skipped=0`（含新增 `CameraDragMathTest` 16 例，日志逐条 `PASSED`）。
  复跑（2026-12-07 06:13，修完 §5 第 3 条朝向存档后）：`BUILD SUCCESSFUL in 14s`；45 个套件
  `tests=347 failures=0 errors=0 skipped=0`（新增 `OverviewOrientationTest` 6 例全 `PASSED`）。
  复跑（2026-12-07 11:34，rebase 到 `origin/master` 3144141 后）：`BUILD SUCCESSFUL in 17s`，
  `6 actionable tasks: 6 executed`；53 个套件
  `tests=394 failures=0 errors=0 skipped=0`（比上一基多 3 个套件 24 例，来自 master 侧战争可视化与
  居民实体化；`CameraDragMathTest` 16 例、`OverviewOrientationTest` 6 例仍在；日志 `.tmp-sandboxv2/test3.log`）。

- [x] G114-3: GameTest 1024
  CHECK: `./gradlew runGameTestServer --console=plain`
  EXPECT: 全过
  CWD: .
  实测（2026-12-07 00:19）：日志 `.tmp-g114/gametest-1024.log` 末行
  `All 81 required tests passed :)`，`BUILD SUCCESSFUL in 1m 34s`。
  本机未复跑（2026-12-07 10:46，rebase 到 5c688da 后）：本机 visual 槽被扩容任务独占
  （`holder=visual-spike-nodp`）、空余内存一度只有 0.8 GB，低于「headless 起 JVM 前 ≥ 2 GB」的线，
  这轮本机只跑 512 档（G114-4 已换到 86 条用例）。1024 档改由本分支 PR 的 CI `game-test` job 覆盖：
  run 47738139173（PR #13，HEAD 9b5b845）`game-test` 3m7s `pass`，日志两行
  `[02:53:08] ... ========= 86 GAME TESTS COMPLETE IN 1.238 min` 与
  `[02:53:08] ... All 86 required tests passed :)`（同 job 的 512 档
  `[02:51:35] ... 86 GAME TESTS COMPLETE IN 38.64 s` 也对上本机读数）。
  本机未复跑（2026-12-07 11:35，rebase 到 `origin/master` 3144141 后）：visual 槽仍被
  `visual-spike-nodp` 占着、空余内存只有 1.1 ~ 1.7 GB，低于「headless 起 JVM 前 ≥ 2 GB」的线，
  本轮本机两档 GameTest 都没跑；512 与 1024 双尺寸由本次推送的 PR CI `game-test` job 覆盖，
  实测读数（`All 86 required tests passed` 两行）记在 PR #13 正文里。

- [x] G114-4: GameTest 512
  CHECK: `run/config/worldbox-common.toml` 的 `size` 改 512 再跑 `./gradlew runGameTestServer --console=plain`，跑完还原 1024
  EXPECT: 全过，跑完配置回到 1024
  CWD: .
  实测（2026-12-07 00:21）：改前 `sed -n '19p'` 为 `	size = 512`；日志 `.tmp-g114/gametest-512.log` 末行
  `All 81 required tests passed :)`，`BUILD SUCCESSFUL in 49s`；跑完改回，`sed -n '19p'` 为 `	size = 1024`。
  复跑（2026-12-07 10:45，rebase 到 `origin/master` 5c688da 后）：`sed -n '19p'` 改前 `	size = 1024`
  → 改 `	size = 512`；日志 `.tmp-sandboxv2/gametest-512-r2.log` 有
  `========= 86 GAME TESTS COMPLETE IN 29.23 s` 与 `All 86 required tests passed :)`，
  `BUILD SUCCESSFUL in 49s`；跑完还原，`sed -n '19p'` 为 `	size = 1024`。
  headless 槽：`ACQUIRED slot=headless-1 holder=sandbox-v2-headless hold=40min` →
  `RELEASED slot=headless-1 holder=sandbox-v2-headless`。
  本机未复跑（2026-12-07 11:35，rebase 到 3144141 后）：内存只有 1.1 ~ 1.7 GB，不够起 headless JVM，
  没有硬上；512 档由本次推送的 PR CI `game-test` job 覆盖（读数见 PR #13 正文，见 G114-3 同段说明）。

- [x] G114-5: 滚轮方向（上滚 = 降低、下滚 = 抬高）
  CHECK: 近景段 `mcadb call mc.runCommand command="execute as Dev run worldbox view info"` 取基线，用
  `PostMessage(WM_MOUSEWHEEL)` 发一格上滚（delta=+120）再取，一格下滚（delta=-120）再取
  EXPECT: 上滚后 `相机高度`/`离海平面` 变小，下滚后变大
  CWD: .
  实测（2026-12-07 05:32）：基线 `操控 视角段=NEAR 相机高度=81.16 离海平面=15.16 鼠标grab=true 锁yaw=null
  手势=空闲`；上滚 1 格（delta=+120）→ `滚轮 dir=-1 相机高度=79.94 离海平面=13.94 步长=1.21 fov=77.00
  视角段=NEAR`：**变小**；再下滚 1 格（delta=-120）→ `滚轮 dir=1 相机高度=81.06 离海平面=15.06
  步长=1.12`：**变大**。另实测贴地下界：`滚轮 dir=-1 相机高度=68.00 离海平面=2.00 步长=1.95`（clamp 住）。

- [x] G114-6: 天上右键不拖
  CHECK: 俯瞰段 `/worldbox view drag gesture right 200 0`，前后各拍一张截图
  EXPECT: 相位相关位移 ≈ 0 px，相机位置一致
  CWD: .
  实测（2026-12-07 05:33）：`拖拽手势 button=1 未接管（不是左键，交还原版）`、
  `拖拽手势 side=right 位移=(200.0,0.0) 被接管=false 相机XZ (512.500,512.500)→(512.500,512.500)
  位移=(0.000,0.000)`；截图 `docs/debug_shots/controls2/g114-6-right-before.png` /
  `g114-6-right-after.png`，`shift.py` 相位相关 `dx=0.000 dy=0.000 response=1.0000`、
  `PIXEL_DIFF mean=0.000 max=0 changed_gt2=0.00%`（逐像素全等）。

- [x] G114-7: 天上左键照旧拖
  CHECK: 俯瞰段 `/worldbox view drag gesture left 200 0`，拖前拖后各 `/worldbox view picktest 113 120`
  EXPECT: 屏幕位移 ≈ 200 px（1:1），同一点世界坐标一致
  CWD: .
  实测（2026-12-07 05:34）：`拖拽手势 side=left 位移=(200.0,0.0) 被接管=true 相机XZ (512.500,512.500)→
  (831.124,512.500) 位移=(318.624,0.000)`；`拖拽平移 dx=200.0 dy=0.0 worldPerPixel=1.5931 半高=382.35
  fov=77.00 世界位移=(318.62,0.00)`；`picktest 313 120` 得 `ground=(514,512)` = 拖前 `picktest 213 120` 的
  世界点（200 窗口像素 = 100 GUI 像素，`halfHeight=382.35` 对 240 GUI 高 = 3.19 世界/px，100 px = 318.6）。
  截图 `g114-7-left-before.png` / `g114-7-left-after.png`，相位相关 `dx=199.576`（≈200）。
  同一行日志里的 `m11反解=0.5000` 与 `worldPerPixel=1.5931` 不等**不是缺陷**：纯正交时两者
  离线逐位相等（探针 `1.5931250` vs `1.5931250`），客户端指令跑到时 `RenderSystem.getProjectionMatrix()`
  已被 GUI 那趟矩阵覆盖，这一格只当反向自查（详见 `docs/reports/item114-sandbox-controls-v2.md` §3.4）。
  注意：这一格**已按协调方拍板改名**为 `m11反解(非世界投影,仅参考)=`（2026-12-07 06:03），
  上面抄的是改名前的原始日志行；重新跑同一条手势时，同名数值会以新标签出现，位置不变。

- [x] G114-8: 近景段回原版
  CHECK: 相机降到近景段后截图 + `/worldbox view info`
  EXPECT: 截图里有准星；info 显示 PERSPECTIVE/NEAR；鼠标 grab=true
  CWD: .
  实测（2026-12-07 05:36）：`投影 PERSPECTIVE weight=0.00 halfHeight=61.07 pitch=90.0 yaw=0.0 active=true
  fov=77.00（活）`、`操控 视角段=NEAR 相机高度=142.77 离海平面=76.77 鼠标grab=true 锁yaw=null 手势=空闲`；
  截图 `docs/debug_shots/controls2/g114-8-near.png`，`.tmp-g114/cross.py` 读数
  `size=854x480 bg=(79,124,34) cross_px=22 bbox=(426, 230, 441, 247)`
  （原版准星是反色混合不是纯白，中心像素约 `(171,115,222)`，纵向 18 px、横向 20 px 十字）；
  俯瞰段同位置 `g114-6-right-before.png: bg=(31,59,68) cross_px=0 bbox=None` 作对照。注意：沙盘入口是 `/worldbox enter` = SPECTATOR，原版在旁观者下
  `canHurtPlayer()==false`、HUD 不画准星；本条在 05:36:05 先 `/gamemode creative Dev` 再降近景段拍，
  所以准星是原版在 creative 下画的（`mouseHandler.grabbed=true` 全程为真，两段都成立）。

- [x] G114-9: 近景段滚轮仍升降
  CHECK: 近景段朝抬高方向（下滚）滚 12 格
  EXPECT: `相机高度` 单调变大、最终进 OVERVIEW；fov 不变
  CWD: .
  实测（2026-12-07 05:40）：12 条 `滚轮` 日志高度 `148.91→155.54→162.71→170.44→178.80→187.82→197.57→208.09
  →219.46→231.74→245.00→259.32`（严格单调），`视角段` 从 `NEAR` → `NEAR(渐变中)` → `OVERVIEW`，
  每行 `fov=77.00` 不变。

### 待补：需窗口（本机视觉槽被扩容任务独占，未拍实测）

协调方 2026-12-07 10:27 下令：本机 visual 槽这段时间归视觉槽扩容的工人独占（`holder=visual-spike-nodp`），
本线停止抢槽、停止排队，两条真窗口门禁**不做假读数**，等对方喊槽空了再补拍。判据照抄，别改口径。
下面两条只有代码级证据，全部在 rebase 到 `origin/master` 后的代码上核过。

- [ ] 近景段左键不接管（原工单 §3：回到地面变成 3D 后由 mc 原版逻辑接管左右键）
  CHECK: 相机先在近景段（`view info` 显示 `视角段=NEAR`），再
  `mcadb call mc.runCommand command="execute as Dev run worldbox view drag gesture left 200 0"`
  EXPECT: 日志 `被接管=false 视角段=NEAR`；前后截图画面一致（没有平移）
  代码证据（已有）：`SandboxInputHandler.gestureAllowed = screen==null && level!=null
  && ViewPhase.overview(minecraft) && !ViewTransition.active()`（rebase 时把 master 的过渡拦截并进来），
  PRESS / RELEASE / 帧轮询三处都从这里放行；`onRenderFramePre` 里
  `!gestureAllowed` 直接 `reset()`，所以近景段按着的手也不会在落地瞬间补一段位移。
  冷启动自检：`debugGesture` 在 `gestureAllowed` 为假时打 `拖拽手势 button=0 未接管（NEAR）` 并返回
  `false`，命令行那行就是 `被接管=false 视角段=NEAR`。

- [ ] 近景段滚轮不切物品栏（原工单 §4：近景段里滚轮不切物品栏，但仍升降相机）
  CHECK: 近景段滚 12 格前后各取一次 `view info`，读 `点选 selected=%s:%d`
  EXPECT: 两行 `selected` 完全一致（滚轮只动相机，没动快捷栏）
  代码证据（已有）：`onMouseScrolling` 在 `scrollStep` 之前无条件 `event.setCanceled(true)`，
  原版 `MouseHandler.onScroll` 见 canceled 即返回，不走到物品栏切换。

## 依赖 yumoai 1.1.2（G182 ~ G187，2026-12-07，分支 YuMo-233/bump-yumoai-1.1.2）

只升级依赖坐标与 CI 检出 ref：`.github/workflows/build.yml` 的 `YUMOAI_REF` 从 `f997189c…`
（AI 参谋底层三件套，PR #9）换成 `36bc176…`（AUI 跟随界面缩放，PR #8 合入后的 merge commit），
两者的 `gradle.properties` 都是 `mod_version=1.1.2`，所以 `build.gradle:198` 的坐标不用动。
本次不升版本号、不改 worldbox 代码，视觉验收留给后续任务。

- [x] G182: 依赖坐标是 1.1.2，源码里没有旧坐标
  CHECK: `grep -n "yumoai:1" build.gradle`；`grep -rn "yumoai:1.0.2" build.gradle src .github`（README.md、GATES.md 里 G5 的历史 EXPECT 文本是历史记载，允许留着）
  EXPECT: `build.gradle` 依赖行是 `com.yumo233:yumoai:1.1.2`；上面那条 grep 命中 0
  CWD: worldbox 检出根
  实测（2026-12-07）：`198:    implementation "com.yumo233:yumoai:1.1.2"`；`grep -rn "yumoai:1.0.2" build.gradle src .github` 命中 0（rc=1）。

- [x] G183: CI 的 yumoai 检出 ref 与制品路径对得上 1.1.2
  CHECK: `grep -n "YUMOAI_REF\|yumoai/1.1.2" .github/workflows/build.yml`；`git diff origin/master -- .github/workflows/build.yml`
  EXPECT: `YUMOAI_REF` 是 `36bc176ba10e2b912be2cd84acdc5150015dadf3`；两个 job 的制品检查路径都是 `~/.m2/repository/com/yumo233/yumoai/1.1.2/`；env 块上方的注释说明了这个 ref 是「AUI 跟随界面缩放合入后的 merge commit」且和坐标 1.1.2 对齐
  CWD: worldbox 检出根
  实测（2026-12-07）：`34:  YUMOAI_REF: 36bc176ba10e2b912be2cd84acdc5150015dadf3`；`88:` 与 `135:` 两行都是 `run: ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.2/`；env 块注释改成「当前钉的是 yumoai main 上『AUI 跟随界面缩放』合入后的 merge commit / 36bc176…（yumoai PR #8，gradle.properties mod_version=1.1.2），和上面坐标 1.1.2 对齐」。`git diff origin/master -- .github/workflows/build.yml` 只有这三处 hunk（`YUMOAI_REF` + 注释两行）。

- [x] G184: PR 上 CI 绿
  CHECK: `gh pr checks <PR 号> --repo YuMo-233/worldbox`；`gh run view <run 号> --json conclusion,jobs -q '.conclusion, (.jobs[]|.name+" "+.conclusion)'`
  EXPECT: `build` 与 `game-test` 两个 job 都 `success`，总结论 `success`
  CWD: worldbox 检出根
  实测（2026-12-07）：PR #14，run 47751232930（head 222c305）`conclusion=success`，`build success` + `game-test success`。日志里两个 job 都执行了 `ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.2/` 且失败即红；yumoai 源码检出后 `BUILD SUCCESSFUL`（build 22s / game-test 20s）；512 与 1024 两个尺寸都 `All 86 required tests passed :)`（04:46:36 / 04:49:00）。

- [x] G185: 本地编译（尽力而为，本机内存不够就靠 CI）
  CHECK: `D:\app\mc-ai-scaffold\bin\mcgate.cmd status`；`./gradlew compileJava --console=plain`
  EXPECT: mcgate 报 free ≥ 3GB 时跑 `compileJava`，含 `BUILD SUCCESSFUL`；不足 3GB 时**不要跑**，在报告里如实写内存读数并注明靠 CI 覆盖
  CWD: worldbox 检出根
  实测（2026-12-07）：mcgate `ram total=15.7GB free=4.2GB`（≥3GB，允许跑）；`./gradlew compileJava --console=plain --no-build-cache --rerun-tasks` → `BUILD SUCCESSFUL in 9s`，`2 actionable tasks: 2 executed`（`:compileJava` 真跑，不是缓存命中），只有一条 deprecation 提示。另跑 `./gradlew cleanTest test --no-build-cache` → `BUILD SUCCESSFUL in 21s`，53 个 XML 合计 `tests=394 skipped=0 failures=0 errors=0`。本地 mavenLocal 工件时间戳 2026-12-07 01:08（= f997189 时代的 1.1.2），PR #8 未动编译类路径，等价性说明见报告。

- [x] G186: 差异报告在
  CHECK: `ls -l docs/reports/item117-yumoai-bump.md`
  EXPECT: 报告在 `docs/reports/`，标题/工单号/分支 PR 链接齐，且写清 yumoai 1.0.2..1.1.2 里哪些 API/资源改动影响了 worldbox（按 git log 筛，不抄全部），是否动过 worldbox 代码及原因
  CWD: worldbox 检出根
  实测（2026-12-07）：报告在 `docs/reports/item117-yumoai-bump.md`（6.7KB）。含「yumoai 1.0.2..1.1.2 影响 worldbox 的改动清单」（工具三件套 API、`YumoAi` 门面新增接口、`ChatCallbacks` default 方法、引擎路径/节点切换/配置键、资源改动）与「本次 36bc176 相对 f997189 的 17 个 commit 差异」，明确写「worldbox 一行代码没改」及原因（PR #8 未动编译类路径）。

- [x] G187: 改动范围干净
  CHECK: `git diff --stat origin/master...HEAD`；`git diff origin/master...HEAD --name-only -- src/main/resources/worldbox/pages/hud src/main/java/com/yumo233/worldbox/sim src/main/java/com/yumo233/worldbox/game src/main/java/com/yumo233/worldbox/client`
  EXPECT: diff 只含 `build.gradle`（若本次没动就是没有）、`.github/workflows/build.yml`、`GATES.md`、`docs/reports/`；若编译不过逼出了最小代码改动，每处单独列明并写原因；上面第二条命令输出为空（HUD 页面与 sim/game/client 一行没动）
  CWD: worldbox 检出根
  实测（2026-12-07，HEAD=c6faa15）：`3 files changed, 159 insertions(+), 2 deletions(-)`，文件是 `.github/workflows/build.yml`、`GATES.md`、`docs/reports/item117-yumoai-bump.md`；第二条命令输出为空。`build.gradle` 没在 diff 里（master 上坐标已是 1.1.2，本次没动）。本行补写会让 GATES.md 再多 1 行，文件清单不变。
