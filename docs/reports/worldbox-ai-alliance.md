# AI 政体结盟（AI↔AI、AI↔玩家）与 op 代答外交信

范围：只做模拟机制与单测。画面（结盟图标、场景与截图验收）另派，本报告不含任何 `client/ui/` 改动。

## 规则（代码读不到的取舍）

**AI↔AI 自动结盟的判据取「紧张条件的反面」**：疆域接壤、双方声望各自达到国策门槛（默认 `SimRules.AI_ALLIANCE_RENOWN_MIN` 为 80，外交家为 60）、
双方按 `canPressWar` 都打不动对方、且两国都还不在任何联盟里，就直接
`setStance(ALLIANCE)`。

- 为什么用「兵力拉不开」而不是「好感度」：`Polity` 里没有逐国好感度，可观测量只有声望与兵力。
  取 TENSION 条件的反面保证同一对王国不可能一边备战一边结盟（两种状态互斥，不必再写优先级），
  紧张与结盟共用 `canPressWar`（可出征兵力对目标城防御），开战门槛随难度和攻方国策一起调整。
- 为什么默认门槛比递信高 20（80 vs 60）：AI 结盟没有「提议 → 答复」这一步，判出来就是既成事实，
  所以要求比玩家发信更硬的信任。声望每天 +1，80 = 开局起没打过仗没背叛过的最早第 80 天；
  背叛一次扣 20，等于毁约方要再等 20 天才有资格再结盟。
- 为什么已经在联盟里的不再自动拉人：自动合并会把第三国一夜之间塞进别人的盟，那一步留给人自己谈。

**AI↔玩家不绕开信件流程**：AI 自己的声望达到其国策门槛（默认 80，外交家 60）、且与玩家是「干干净净的和平」（没有 TENSION / WAR / TRUCE /
联盟 / 附庸、不在停战冷却）时，往玩家信箱递一封 `MailType.ALLIANCE` 信；玩家答复「接受」才由现成的
`DiplomacyOffice.accept` 结盟。不直改 stance 是硬约束：玩家侧全部结盟入口都要能看见这封信。

- 为什么被拒后不每 5 天重提：AI 外交判定周期是 5 天，只靠 `sendRequest` 的「有一封在路上」拦不住
  「拒 → 5 天后又递」的刷屏，所以额外按 `SimRules.MAIL_EXPIRE_DAYS`（30 天）节流，一封到期才重提。

**`diplo respond` 的可选 `polityId`**：不带参数时行为与改动前完全一致（以调用者自己的国答复）；
带参数且调用者是 op / 上帝，就以那个王国的身份答复（op 与剧本脚本据此代 AI 应答外交信）；
普通玩家带了也只按自己的国算——与 `diplo inbox`、`alliance list` 的老权限分工一致。判定抽成纯函数
`DiplomacyActor.resolve`，命令层只负责文案。

**没有做的事**：`net/SimSnapshot.java` 的序列化格式一位没动（结盟状态本来就是 stance + `Alliance`，
老字段够用）；没有旧存档迁移代码；没有新增 `SimEventKind`，也不额外播报，结盟沿用
`ALLIANCE_FORMED` 与「🤝 … 结盟（Lv …）」那条现成播报。

## 验收读数

全部跑在 GitHub Actions，本机没起 JVM。判据 = `./gradlew build` 里新增用例逐条 PASSED，加
game-test 两档全过。

### 正证 run 48988278984（PR #110，commit fa8f89d3）

新增单测逐条 PASSED（原始行）：

```
DiplomacyActorTest > unknownPolityIsReportedAsMissing() PASSED
DiplomacyActorTest > withoutPolityArgumentAlwaysAnswersAsSelf() PASSED
DiplomacyActorTest > onlyOpOrGodMayAnswerAsAnotherPolity() PASSED
AiAllianceTest > aiProposesAllianceToPlayerByMailAndAcceptSealsIt() PASSED
AiAllianceTest > twoAiPolitiesFormAllianceOnceRenownClearsTheBar() PASSED
```

game-test（`sandbox.size=512` 与 `1024` 各一次）：

```
========= 121 GAME TESTS COMPLETE IN 2.371 min ======================
All 121 required tests passed :)
========= 121 GAME TESTS COMPLETE IN 5.993 min ======================
All 121 required tests passed :)
```

`g211_fall_kills_resident` 这条用例本身不打印 `PASS <用例名>`（它用 `check(...)` 断言，只在
`residents list` 里给出证据），跑通的证据是下面这行：

```
[g211] worldbox residents list: #5502 died=true deathCause=fall killer=- day=0 race=zombie city=7 duty=soldier
```

`121` 不是本轮数字：同一条工作流在 master `385441e5` 上的 run 48906200899 也是
`All 121 required tests passed :)`（两档同值），本轮没有掉用例。

### 反证 run 48990269607（`YuMo-233/sablefish-negctl`，故意摘掉结盟逻辑）

摘掉 `updateAiDiplomacy` 里 `tryFormAlliance` 与 `proposeAllianceToPlayer` 两个调用，以及
`DiplomacyActor.resolve` 的 op 守卫之后，三条单测**全红**，其余 791 条仍绿：

```
DiplomacyActorTest > onlyOpOrGodMayAnswerAsAnotherPolity() FAILED
    org.opentest4j.AssertionFailedError: 普通玩家带了编号也只能按自己的国算 ==> expected: <7> but was: <3>
AiAllianceTest > aiProposesAllianceToPlayerByMailAndAcceptSealsIt() FAILED
    org.opentest4j.AssertionFailedError: AI 声望够了就该往玩家信箱递一封结盟信 ==> expected: not <null>
AiAllianceTest > twoAiPolitiesFormAllianceOnceRenownClearsTheBar() FAILED
    org.opentest4j.AssertionFailedError: 接壤 + 兵力相当 + 声望够，AI 应该自己结盟 ==> expected: <ALLIANCE> but was: <PEACE>
794 tests completed, 3 failed
```

反证分支只用来留档，已删除；要复跑就按上面三处摘掉再 `gh workflow run build.yml --ref <分支>`。

## 复跑方式

```
gh workflow run build.yml --ref YuMo-233/sablefish    # 或任意分支：手动触发的 run 不会被并发取消
```

页面/观感验收下一轮单独派，走 `visual.yml`，本轮不涉及。
