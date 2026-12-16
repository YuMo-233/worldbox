# Item 303：AI 宣战开关（aiCanDeclareWarOnPlayer）

一句话：设置页「AI 宣战」卡从「摆着好看」变成真开关 —— 默认开，AI 会像打别的王国一样把玩家推到紧张、宣战；关掉就回到 ADR 0020 v1 的硬关（只递结盟信，不紧张不宣战）。

## 一、开关语义

- 字段 `aiCanDeclareWarOnPlayer`，默认 `true`（`GameRules.AI_CAN_DECLARE_WAR_ON_PLAYER_DEFAULT`）。
- **不进 `UI_FIELDS`**：规则清单仍是 10 行，`GameRulesUiFieldsTest` 的 `assertEquals(10, text.split("\n").length)` 与 `GameSetupUiGameTest` 的 `fields().size()==10` 都不受影响；这张卡另有自己的读数与两个档位按钮。
- **热项**：`mapLocked=false`，`GameService.applyHotRule` 里 `case AI_CAN_DECLARE_WAR_ON_PLAYER -> sim.setAiCanDeclareWarOnPlayer(rules.aiCanDeclareWarOnPlayer())`，改完下一 tick 生效，不用重开局。
- **存档**：`GameRules` 写 `tag.putBoolean("aiCanDeclareWarOnPlayer", ...)`，`loadField` 读回；旧档缺这个键时取默认值 true。

## 二、模拟侧（`sim/SandboxSim.updateAiDiplomacy`）

玩家对先递结盟信，再按开关分流：

```java
boolean playerPair = isPlayerPolity(a.id) || isPlayerPolity(b.id);
if (playerPair) {
    proposeAllianceToPlayer(a, b);
    if (!aiCanDeclareWarOnPlayer) {
        continue; // 开关关：恢复 ADR 0020 v1，AI 不向玩家宣战
    }
}
```

- 开关**开**：继续走 AI 互殴同一套判定（疆域接壤 + 兵力比 ≥ `AI_TENSION_TROOP_RATIO`(1.4) + 3..14 天备战），所以「关＝平和」是行为回退，不是删功能。
- 开关**关**：`continue`，`updateAiArmies` 只在 `Stance.WAR` 时动手，玩家王国不会进战场。
- **注入**：`SimHost.shellOf(...)` 构造期与 `syncDiplomacyRules(...)` tick 期都把 `ruleSetFactory.apply(server).aiCanDeclareWarOnPlayer()` 推给 sim；`SimHost.aiWarAllowed(server)` 在 `server == null || ruleSetFactory == null` 时返回 true（没服务端就不拦）。

## 三、界面

| 位置 | 内容 |
|---|---|
| `worldbox/pages/hud/setup.html` | 卡 `card-aiWar`，按钮 `aiWar-off` / `aiWar-on` |
| `SetupButtons.AI_WAR_IDS` | 这两个 id 的可点性单独挂上（id 不带 `preset-` 前缀 → 不进 `SetupPresets` 的常规卡清单） |
| `GameSetupScreen.paint()` | 签名加 `+ "\|" + state.aiCanDeclareWarOnPlayer()`；明细用 `setDetailText("aiWar", tr(state.on/off), …)`，两个按钮用 `setPresetStyle("aiWar-on", can, aiWarOn)` / `setPresetStyle("aiWar-off", can, !aiWarOn)` 高亮当前档位 |
| `GameSetupScreen.activate()` | 两个分支发 `GameSetupActionPayload.ofRule("aiCanDeclareWarOnPlayer", "true"/"false")` |

文案（`zh_cn.json` / `en_us.json` 各一份，键名对齐）：

| 键 | zh_cn | en_us |
|---|---|---|
| `worldbox.hud.setup.card.ai_war` | AI 宣战 | AI declares war |
| `worldbox.hud.setup.ai_war.on` | 允许 AI 向玩家宣战（世界有威胁） | Allow AI to declare war on players (a dangerous world) |
| `worldbox.hud.setup.ai_war.off` | 禁止 AI 向玩家宣战（世界更平和） | Forbid AI to declare war on players (a calmer world) |
| `worldbox.hud.setup.ai_war.state.on` | 开 | On |
| `worldbox.hud.setup.ai_war.state.off` | 关 | Off |
| `worldbox.hud.setup.note.ai_war` | 开＝允许 AI 向玩家宣战（世界有威胁）；关＝禁止 AI 向玩家宣战（世界更平和）。 | On = AI may declare war on players (a dangerous world); off = never (a calmer world). |

旧的 `worldbox.hud.setup.ai_war.pending` 两侧都删了（`grep -rn 'ai_war.pending' src/ docs/ specs/` 无命中）：接线后没有「还没接线」这个状态了。

## 四、门禁（本轮实测，命令与输出原样）

```
$ git status --short
 M docs/adr/0020-war-ignition.md
 M src/main/java/com/yumo233/worldbox/client/ui/GameSetupScreen.java
 M src/main/java/com/yumo233/worldbox/client/ui/SetupButtons.java
 M src/main/java/com/yumo233/worldbox/game/GameRuleSet.java
 M src/main/java/com/yumo233/worldbox/game/GameRules.java
 M src/main/java/com/yumo233/worldbox/game/GameService.java
 M src/main/java/com/yumo233/worldbox/game/GameUiSyncService.java
 M src/main/java/com/yumo233/worldbox/net/GameUiStatePayload.java
 M src/main/java/com/yumo233/worldbox/sim/SandboxSim.java
 M src/main/java/com/yumo233/worldbox/sim/SimHost.java
 M src/main/java/com/yumo233/worldbox/sim/SimRuleSet.java
 M src/main/resources/assets/worldbox/lang/en_us.json
 M src/main/resources/assets/worldbox/lang/zh_cn.json
 M src/main/resources/worldbox/pages/hud/setup.html
 M src/test/java/com/yumo233/worldbox/client/ui/GameSetupPageTest.java
?? src/test/java/com/yumo233/worldbox/sim/AiWarOnPlayerTest.java

$ grep -n 'AI_CAN_DECLARE_WAR_ON_PLAYER' src/main/java/com/yumo233/worldbox/game/GameRules.java
111:        AI_CAN_DECLARE_WAR_ON_PLAYER("aiCanDeclareWarOnPlayer", false, "AI 宣战");

$ grep -n 'appendLine' src/main/java/com/yumo233/worldbox/game/GameRules.java | head -20   # describeLines 行数
363..376 共 10 条 appendLine（世界大小/种子/开局人口/边境距离/行军速度/野外部落/单局时长/全局速度/上帝工具/备战天数）→ assertEquals(10) 不变

$ grep -n 'aiCanDeclareWarOnPlayer' src/main/java/com/yumo233/worldbox/sim/SandboxSim.java src/main/java/com/yumo233/worldbox/sim/SimHost.java src/main/java/com/yumo233/worldbox/sim/SimRuleSet.java
SandboxSim.java:85:    private boolean aiCanDeclareWarOnPlayer = true;
SandboxSim.java:2416:                    if (!aiCanDeclareWarOnPlayer) {
SandboxSim.java:2793:    public boolean aiCanDeclareWarOnPlayer() {
SimHost.java:294:        return ruleSetFactory.apply(server).aiCanDeclareWarOnPlayer();
SimHost.java:307:        boolean allowed = ruleSetFactory.apply(server).aiCanDeclareWarOnPlayer();
SimRuleSet.java:42:    boolean aiCanDeclareWarOnPlayer();

$ grep -n 'setPresetStyle' src/main/java/com/yumo233/worldbox/client/ui/GameSetupScreen.java
680:    private void setPresetStyle(String id, boolean enabled, boolean selected)   # 类内私有，不是 ApricityUI 的 API

$ grep -rn 'ai_war.pending' src/ docs/ specs/
(无输出)
```

**为什么没有 GATES.md 条目**：`GATES.md` 已被 `79a23018`（2026-12-07）移出 git（`.gitignore` 第 73 行），本 worktree 与主检出 `D:/app/小游戏mod` 磁盘上都没有这份文件（`ls` 均报 No such file or directory）。所以门禁记录落在这份报告里，编号顺延为 **G179**（CLAUDE.md 记的当前最大号是 G178）。

## 五、门禁 G179（云端实跑，本地禁 JVM）

跑法：`gh workflow run build.yml --ref YuMo-233/scallop`（`.github/workflows/build.yml` 的 `on:` 是 `push: branches [master]` / `pull_request` / `workflow_dispatch`，推特性分支本身不触发）。PR #162 的 run [49865963790](https://github.com/YuMo-233/worldbox/actions/runs/49865963790)（head `574dc2a5`）两档全绿：

```
$ gh run view 49865963790 --json status,conclusion
completed / success

$ gh run view 49865963790 --log | grep -a 'required tests passed'
[minecraft/GameTestServer]: All 139 required tests passed :)   # sandbox.size=512
[minecraft/GameTestServer]: All 139 required tests passed :)   # sandbox.size=1024
```

139 条与 master 基线一致（master 最近绿 run 49788822922 同为 139），本次不新增 GameTest 用例。

`build` job（1m4s）单测全绿，含新增 `AiWarOnPlayerTest` 四例：

| 用例 | 断言 |
|---|---|
| `switch_defaults_to_open` | 新造沙盘默认允许 AI 向玩家宣战 |
| `open_switch_lets_ai_drive_player_into_war` | 开着时 40 天内玩家被拖进 `Stance.WAR` |
| `closed_switch_keeps_the_player_out_of_war` | 关掉后 40 天内从不进 TENSION / WAR |
| `closed_switch_still_sends_the_alliance_offer` | 关掉后 AI 仍递结盟信，且递信不等于已结盟 |

### 一次偶发红：不是回归，别照着修

dispatch run [49864846885](https://github.com/YuMo-233/worldbox/actions/runs/49864846885) 的 `game-test` 在 `sandbox.size=512` 档 15 分钟超时。线程栈卡在等区块加载，调用链全在沙盘树木索引里，与 item 303 碰的外交规则 / UI / payload 没有交集：

```
"Server thread" ... TIMED_WAITING (parking)
  at net.minecraft.server.level.ServerChunkCache.getChunk(...)
  at com.yumo233.worldbox.sandbox.SandboxTreeIndex.isLeafAt(SandboxTreeIndex.java:287)
  at com.yumo233.worldbox.sandbox.SandboxTreeIndex.processPending(SandboxTreeIndex.java:114)
  at com.yumo233.worldbox.sandbox.SandboxChunkManager.onServerTick(SandboxChunkManager.java:215)
```

`build.yml` 的看门狗注释本来就写着「沙盘重建疑似卡死」。同一提交在 PR run 里 512 档过、1024 档也过，判定偶发。**遇到这条红先重跑，别改代码。**

### 仍未验（要本机人眼）

按钮高亮走 `.wb-preset-on`（`hud.css:729` 有规则），观感与手感只能本机起客户端看。
## 六、指针

- 架构决策：`docs/adr/0020-war-ignition.md`（新增「玩家王国：从硬关到可调开关（item 303）」一节）
- 规则字段清单与存读：`game/GameRules.java`
- 开关在模拟里的落点：`sim/SandboxSim.java` 的 `updateAiDiplomacy` / `proposeAllianceToPlayer`
- 界面接线：`client/ui/GameSetupScreen.java`（`paint` / `activate`）、`client/ui/SetupButtons.java`
