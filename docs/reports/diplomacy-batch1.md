# worldbox 外交系统第一批 · 服务端 · 交活报告

分支：`YuMo-233/worldbox-diplomacy-server-batch1`　commit：`b33dafd`（基于 master `b0fe9ee`「合并对局框架第一批」）
门禁文件：仓库根 `GATES.md` 已追加「G92 ~ G99」一节，每条带实测命令与输出行。

## 一、做了什么

- 信箱 `DiplomacyMail`：`id/fromPolityId/toPolityId/type/createdDay/status/counterId/note`，
  `MailType` 七种（DECLARE_WAR/PEACE/ALLIANCE/BREAK_ALLIANCE/BETRAY/VASSAL/THREAT）、
  `MailStatus` 五种；收件箱、发件箱按 polityId 过滤视图，不存两份；请求类信件 30 天无答复自动过期。
- 宣战：发起国 renown ≥ 50 否则拒（原因含「声望」）；发出即全服公告（只发一次）+ 双方 stance 置 `TENSION`，
  记 `warStartDay = 当天 + warPrepDays`；`warPrepDays` 是 `GameRules` 第十项规则（默认 5、范围 3~7、
  **不是** mapLocked、热生效，由 `SimHost` 每 tick 前从 `GameService.rules()` 同步进 `SandboxSim`）；
  到期日由独立 step 把 `TENSION` 转 `WAR`，与 `updateAiDiplomacy` 分离。
  实际备战期以 `warPrepDays` 为基准，太平 / 争雄 / 乱世分别减 0 / 1 / 2 天，限制在 3~7 天；排定日期和公告都用修正后的天数。仁君沿用默认公告，霸主、守成、外交家各有措辞前缀。
- 联盟：独立实体 `Alliance`（id/name/colorArgb/memberPolityIds/foundedDay/level），门槛 renown ≥ 60；
  等级 1~5 效果 = +5 兵 / +1 塔 / +10% 护甲 / +10% 伤害 / +1 单位等级；本批只做等级数值可查 +
  随存在天数涨级，`allianceBonuses()` 返回结构化加成留待下一批接战斗；成员同时保留 `Stance.ALLIANCE`；
  解盟走 `BREAK_ALLIANCE` 请求对方接受；背叛 = 退出 + 立即宣战（跳过准备期）、扣 20 声望、全服公告。
  AI 自动结盟另有声望门槛：AI↔AI 双方各按自己的国策判断，AI 向玩家发结盟信时检查发信 AI；默认 80，外交家 60。
- 附庸：`Polity` 加 `vassalOf`（0 = 不是附庸）；只有打赢一方可要求附庸，条件写死「对方总兵力 ≤ 自己总兵力的 50%」；
  接受后附庸不能自己宣战、宗主宣战时附庸自动跟进（stance 一起 TENSION → 到期 WAR）、每 30 天上缴
  粮食 20% + troops 10%、可造反（解除附庸并立即宣战、扣 20 声望、全服公告）；`rootPolityOf()` 返回最终宗主。
- 求和冷却：`PEACE` 接受后双方 stance 回 `PEACE` 并结束战争；此后 10 天内不得再互相宣战，拒绝原因含「冷却」。
- 指令 `/worldbox diplo`：`inbox [polityId]` / `send <type> <target> [note...]` /
  `respond <mailId> accept|reject|counter <type>` / `alliance list [polityId]` / `vassal list [polityId]`；
  普通玩家只看自己的，op/god 可看全部。
- 存档：`SimStateRecord` 升 v2，新增 nextMailId/nextAllianceId/warPrepDays 与
  MailRecord/AllianceRecord/DiploTimerRecord/VassalTributeRecord；`PolityRecord` 扩为 6 参（保留 4 参重载）。
  旧版本按既有规则拒绝。
- `GameRules` 加第十项 `warPrepDays`；`GameRulesTest` 加一条断言默认 5、非 mapLocked、3~7 范围校验。
- 七个 GameTest（均独占 batch）：`diplo_mailbox_persists` / `diplo_war_requires_renown` /
  `diplo_war_prep_countdown` / `diplo_alliance_renown_and_level` / `diplo_vassal_rules` /
  `diplo_peace_cooldown` / `diplo_commands_registered`。

## 二、G92 ~ G99 实测

命令统一是 `./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "<PASS 串>" build/gametest.log`。

- G92：`[worldbox-gametest] PASS diplo_mailbox_persists`
- G93：`[worldbox-gametest] PASS diplo_war_requires_renown`
- G94：`[worldbox-gametest] PASS diplo_war_prep_countdown`
- G95：`[worldbox-gametest] PASS diplo_alliance_renown_and_level`
- G96：`[worldbox-gametest] PASS diplo_vassal_rules`
- G97：`[worldbox-gametest] PASS diplo_peace_cooldown`
- G98：`[worldbox-gametest] PASS diplo_commands_registered`；同一次运行
  `[minecraft/GameTestServer]: All 54 required tests passed :)`（54 ≥ 45）
- G99：`./gradlew build --console=plain` → `BUILD SUCCESSFUL in 11s`；
  `./gradlew test --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 21s`，
  `build/test-results/test` 合计 **204 tests / 0 failures / 0 errors / 0 skipped**

稳定性：同一 `runGameTestServer` 连跑 3 次全部 EXIT=0 且 `All 54 required tests passed :)`
（日志 build/gametest-r1.log、r2、r3）。

## 三、估算常量与理由

| 常量 | 取值 | 为什么这么取 |
|---|---|---|
| `warPrepDays` | 默认 5，范围 3~7 | 工单指定的原版口径（原版 WorldBox 宣战有固定准备期）；3 天下限防「打完立刻又打」无缓冲，7 天上限防备战期拖死战局节奏 |
| `ALLIANCE_LEVEL_UP_DAYS` | 20 | 估的。原版没有联盟等级，参照扩张同类节奏（`EXPAND_COOLDOWN_DAYS=20`、`AI_ATTACK_COOLDOWN_DAYS=30`）取 20：联盟要能持续给正反馈又不至于一周拉满五级 |
| `VASSAL_TRIBUTE_DAYS` | 30 | 估的。参照 `START_FOOD_DAYS=5` 之外的月度经济节拍（AI 攻击冷却 30 天）取 30：附庸要持续出血才有附庸意义，但太短会瞬间把附庸榨干 |
| `PEACE_COOLDOWN_DAYS` | 10 | 估的。介于备战 5 天与升级 20 天之间：停战后双方要能喘口气，又不至于把战争变成永久和平 |
| `VASSAL_STRENGTH_RATIO` | 0.5 | 工单写死（对方总兵力 ≤ 自己总兵力的 50% 才可要求附庸） |
| `VASSAL_TRIBUTE_FOOD_PERCENT` / `VASSAL_TRIBUTE_TROOPS_PERCENT` | 20 / 10 | 参照粮食日消耗占产出的 20%~40% 区间，粮食取偏重的 20% 让附庸有存在感，兵力取 10% 不立刻废掉附庸军 |
| `RENOWN_PER_DAY` / `RENOWN_MAX` | 1 / 100 | 宣战门槛 50、结盟门槛 60，若每日 0 声望则门槛永远够不到；100 为软上限防止声望无限膨胀 |

## 四、与现有 `updateAiDiplomacy()` 的共存方式

- **改了什么**：`SandboxSim.tick()` 在 ⑤ `updateAiDiplomacy()` 之后新增 ⑤b `diplomacy.dailyTick(this)`
  （信件过期、备战倒计时、联盟升级、附庸上缴、声望自然增长）；`resetToEmpty` 清空 `diplomacy`；
  `restoreState` / `currentState` 各加一个口子（`restoreDiplomacy` / `exportDiplomacy`）；
  `Polity` 加 `renown` / `vassalOf` 两字段。`updateAiDiplomacy()` 本身**一行未改**。
- **没改什么**：`GamePhase` / `GameService` / `GameSavedData` / `GameCommands` / `WorldBoxCommands`
  原有链路（只在 `WorldBoxCommands` 挂了新 `DiplomacyCommands.node()`）。
- **怎么不打架**：`updateAiDiplomacy()` 只处理「双方都不是玩家」的对子，且遇到 `TENSION` 时
  需要 `tensionSince` 非空才转 WAR。我方宣战写的是 `TENSION` 但**不写** `tensionSince`，
  于是 AI 的 TENSION 分支会原地跳过，不会用 AI 自己的随机延迟（3~15 天）覆盖工单口径的固定 5 天。
  玩家发起的外交给 `DiplomacyOffice` 独占；AI 的自动外交照常跑，两者各管各的对子集合。
- 另修了两处既有测试卫生缺陷（被新增 batch 打乱执行顺序后暴露，不是本批功能）：
  `CityBuilder.resetTracking` 清账本前先把账本里还记着的方块还原（否则上一个用例的城留在共享沙盘维度，
  让 far_mesh / 起伏类地形门禁把城墙当地形对不上）；`SandboxChunkManager.findGroundY` 跳过自镶石砖，
  避免边界列每跑一遍长高 1~2 格。这两处改动已让全套 54 个 GameTest 连跑三次全绿。

## 五、没做的（留给后续批次）

- 界面：AUI / 客户端 / 网络包一律没做，`MailType` 只服务指令与测试。
- AI 接入：野生 AI 仍用原有随机逻辑，没让它发信、结盟、要附庸。
- 联盟加成作用到战斗：`allianceBonuses()` 已返回结构化加成，但 MAX_WARRIORS / TOWER_LIMIT / ARMOR /
  DAMAGE / UNIT_LEVEL 尚未接进 `computeOutcome` 与城防计算。
- 附庸 `troops` 上缴只是数值转移，没做附庸军的归属变更与宗主军旗。
