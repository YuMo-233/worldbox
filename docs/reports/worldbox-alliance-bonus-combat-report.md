# worldbox 外交第二批 · 联盟等级加成进战斗 · 交活报告

分支：`YuMo-233/alliance-bonus-combat`（基于 master `fc5a8b4`「合并对局框架第二批」）
门禁文件：仓库根 `GATES.md` 已追加「G130 ~ G139」一节，每条带实测命令与输出。

## 一、映射表

原版 WorldBox 的联盟 1~5 级效果，在本模拟里的接法：

| 等级 | 原版效果 | 本模拟接法 | 代码位置 | 接入 |
| --- | --- | --- | --- | --- |
| 1 | 兵力上限 +5 | 本模拟没有兵力上限字段 | `AllianceBonuses.maxWarriors` 仅保留展示 | **N/A** |
| 2 | 塔上限 +1 | 本模拟没有塔实体 | `AllianceBonuses.towerLimit` 仅保留展示 | **N/A** |
| 3 | 护甲 +10% | 守方 `defense` 乘 `1 + armorRatio` | `SandboxSim.resolveBattle` + `AllianceBonuses.defenseMultiplier()` | 已接 |
| 4 | 伤害 +10% | 攻方 `attack` 乘 `1 + damageRatio` | `SandboxSim.resolveBattle` + `AllianceBonuses.attackMultiplier()` | 已接 |
| 5 | 单位等级 +1 | 攻守双方各乘 `1 + ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS × unitLevel` | `SimRules.ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS = 0.10d` | 已接 |

细节：

- 攻守各按**自己所在联盟**的等级取：`DiplomacyOffice.allianceOf(polityId)` → `Alliance.allianceBonuses()`；
  不在任何联盟里返回 `null`，走 `AllianceBonuses.NONE`。
- 顺序固定：**先算 jitter，再乘联盟加成**。jitter 仍是
  `new Random(SimRules.mix(seed, day, target.x, target.z))` 的第 1、2 个 `nextDouble()`，种子构成没改。
- 3 级只加守方防御，4 级只加攻方攻击；5 级是唯一同时作用于攻守两侧的等级。
- 5 级折算常量取 0.10，与 3 级护甲、4 级伤害同一量级；这是我们的映射，不是原版数值。

## 二、为什么 1 级 / 2 级不接

`City` 没有兵力上限字段，模拟里也没有塔实体或建塔逻辑。工单明确要求不为接它硬造接口或假字段，
所以 `maxWarriors` / `towerLimit` 只作为原版数据保留在 `AllianceBonuses` 里供指令展示，不参与战斗或建城。
类注释里已写明：「**本模拟无兵力上限与塔，这两项 N/A**」。

如果以后真要做兵力上限或塔，正确顺序是先给 `City` / 模拟加真实字段与规则，再把这两项接进去；
本批不提前占位。

## 三、无联盟时一位不差的证据

`AllianceBonuses.NONE` 是 `forLevel(0)`，四个加成值全为 0：

- `attackMultiplier() = (1 + 0) × (1 + 0.10 × 0) = 1.0`
- `defenseMultiplier() = (1 + 0) × (1 + 0.10 × 0) = 1.0`

`SandboxSim.allianceBonusesOf(int)` 在 `allianceOf` 返回 `null` 时直接返回 `NONE`，不 NPE。
因此无联盟路径等价于旧公式：

```java
double attack = army.strength * attackJitter * 1.0;
double defense = target.troops * (1 + WALL_DEFENSE_BONUS * target.walls) * defendJitter * 1.0;
```

固定场景（seed `20261206`、day 1、守城 `(100,100)`、攻城 `(20,20)`、人口 `1000`、兵力 `100`）的实测：

| 场景 | attackerLosses | defenderLosses | cityCaptured |
| --- | ---: | ---: | --- |
| 双方无联盟（改动前基线） | 100 | 18 | false |
| 守方 3 级 | 100 | 16 | false |
| 攻方 4 级 | 100 | 19 | false |
| 守方 5 级 | 100 | 15 | false |
| 攻方 5 级 | 100 | 20 | false |

无联盟的 `100 / 18 / false` 已写死进 `AllianceBonusCombatTest` 和 `AllianceBonusCombatGameTest`；
现有 278 条单测与 63 条 GameTest 的断言一条没改，全部原样通过。

## 四、改了什么

- `src/main/java/com/yumo233/worldbox/sim/SimRules.java`
  - 新增 `public static final double ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS = 0.10d;`
  - 注释写明「原版单位等级无对应物，这里按战力折算，是我们的映射不是原版数值」。
- `src/main/java/com/yumo233/worldbox/sim/AllianceBonuses.java`
  - 类注释改为：3/4/5 级已接战斗；1/2 级 N/A。
  - 新增 `attackMultiplier()`：`(1 + damageRatio) × (1 + ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS × unitLevel)`。
  - 新增 `defenseMultiplier()`：`(1 + armorRatio) × (1 + ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS × unitLevel)`。
- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`
  - `resolveBattle` 里取 `attackerBonuses` / `defenderBonuses`，先 jitter 后乘加成。
  - 新增 `private AllianceBonuses allianceBonusesOf(int polityId)`：`allianceOf == null` → `NONE`。
- `src/test/java/com/yumo233/worldbox/sim/AllianceBonusCombatTest.java`（新增，6 条纯单测）：
  G132 护甲、G133 伤害、G134 无联盟基线、G135 单位等级常量、G136 各按自己等级、G137 无联盟不 NPE。
- `src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java`（新增，7 条 GameTest）：
  与单测同名六条 + `alliance_bonus_describe_in_alliance_list`；每个用例独占 batch（g132~g137、g137b）。
- `/worldbox diplo alliance list` 回执：`Alliance.describe()` 调 `allianceBonuses().describe()`，
  `DiplomacyCommands.describeAlliance` 再把它拼进列表；第一批已经接好，本批用 GameTest 钉住，
  5 级五段（兵力上限+5 / 塔上限+1 / 护甲+10% / 伤害+10% / 单位等级+1）都在回执里。
- `GATES.md`：新增 G130 ~ G139。

## 五、G130 ~ G139 实测

### G130 构建与单测

```sh
./gradlew build --console=plain
./gradlew test --rerun-tasks --console=plain
```

- `BUILD SUCCESSFUL in 9s`，退出码 0。
- `build/test-results/test/*.xml` 聚合：**tests=284 failures=0 errors=0 skipped=0**（38 个文件）。
  基线 278 + 本批 `AllianceBonusCombatTest` 6 条 = 284。

### G131 全量 GameTest

```sh
./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1
grep -a "All .* required tests passed" build/gametest.log
```

- `[14:20:16] [minecraft/GameTestServer]: All 70 required tests passed :)`
- 基线 63 + 本批 7 = 70；`grep -ac "failed at" build/gametest.log` = 0。
- `BUILD SUCCESSFUL in 51s`，退出码 0。
- 本批 7 条全部出现 PASS：

```text
PASS alliance_bonus_describe_in_alliance_list
PASS alliance_bonus_without_alliance_is_none
PASS alliance_bonus_uses_members_own_level
PASS alliance_unit_level_bonus_scales_both_sides
PASS alliance_bonus_absent_matches_baseline
PASS alliance_damage_bonus_applied_to_attack
PASS alliance_armor_bonus_applied_to_defense
```

### G132 护甲加成

同一场仗（同 seed 同天同格），守方 3 级 vs 无联盟：

- 无联盟 `defenderLosses=18`，守方 3 级 `defenderLosses=16`，严格更少。
- 单测 `alliance_armor_bonus_applied_to_defense` PASS；GameTest 同名 PASS。

### G133 伤害加成

攻方 4 级 vs 无联盟：

- 无联盟 `defenderLosses=18`，攻方 4 级 `defenderLosses=19`，严格更多。
- 单测 `alliance_damage_bonus_applied_to_attack` PASS；GameTest 同名 PASS。

### G134 无联盟与基线逐位一致

- `attackerLosses == 100`、`defenderLosses == 18`、`cityCaptured == false`。
- `AllianceBonuses.NONE.attackMultiplier() == 1.0`、`defenseMultiplier() == 1.0`（精确相等，无浮点容差）。
- 单测 + GameTest 都 PASS；现有测试断言未改。

### G135 单位等级常量与双侧生效

- 断言 `ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS == 0.10`，改常量就红。
- `five.attackMultiplier() / four.attackMultiplier() == 1 + 0.10`，
  `five.defenseMultiplier() / three.defenseMultiplier() == 1 + 0.10`（误差 < 1e-12）。
- 实战：守方 5 级守损 15 < 基线 18；攻方 5 级守损 20 > 基线 18。

### G136 各按自己联盟等级

A 在 1 级联盟、B 在 4 级联盟：

- 守方 1 级 + 攻方 4 级 = `19`，与「仅攻方 4 级」完全一致（守方 1 级没拿到 4 级护甲）。
- 两边同 4 级 = `18`（1.1 攻 × 1.1 守互相抵消），与各自等级的结果 `19` 不同，
  证明不是拿同一个等级套两边。
- 单测 + GameTest 都 PASS。

### G137 无联盟不 NPE

- 两边都不在联盟时 `allianceOf(defender) == null`、`allianceOf(attacker) == null`。
- 双方无联盟、仅攻方有联盟两条路径都跑过，无 NPE。
- 单测 `alliance_bonus_without_alliance_is_none_without_npe` PASS；GameTest 同名 PASS。

### G138 sim 包不 import net.minecraft

本批新增 / 修改的 sim 文件：

```sh
grep -rn "import net.minecraft" \
  src/main/java/com/yumo233/worldbox/sim/SimRules.java \
  src/main/java/com/yumo233/worldbox/sim/AllianceBonuses.java \
  src/main/java/com/yumo233/worldbox/sim/SandboxSim.java \
  src/test/java/com/yumo233/worldbox/sim/AllianceBonusCombatTest.java
```

→ 0 命中（退出码 1）。

**基线例外，照实记录**：对整个 `src/main/java/com/yumo233/worldbox/sim/` 做同一条 grep，会有 4 条命中：

```text
src/main/java/com/yumo233/worldbox/sim/SimHost.java:21:import net.minecraft.server.MinecraftServer;
src/main/java/com/yumo233/worldbox/sim/SimHost.java:22:import net.minecraft.server.level.ServerLevel;
src/main/java/com/yumo233/worldbox/sim/SimSyncService.java:17:import net.minecraft.server.MinecraftServer;
src/main/java/com/yumo233/worldbox/sim/SimSyncService.java:18:import net.minecraft.server.level.ServerPlayer;
```

这两个类是外交第一批就存在的 Minecraft 桥接层（`SimHost` 管服务器生命周期 / 存档，`SimSyncService` 管发包），
不是本批新增，也不在本批改动范围。为了不把「不许 import」误读成「把桥接层也搬走」，本批没有动它们；
纯模拟类（`SandboxSim` / `SimRules` / `AllianceBonuses` / `Alliance` / `DiplomacyOffice` 等）仍然零 Minecraft 依赖。

### G139 改动路径

```sh
git status --short
git diff --stat
```

改动只落在：

- `src/main/java/com/yumo233/worldbox/sim/SimRules.java`
- `src/main/java/com/yumo233/worldbox/sim/AllianceBonuses.java`
- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`
- `src/test/java/com/yumo233/worldbox/sim/AllianceBonusCombatTest.java`（新增）
- `src/main/java/com/yumo233/worldbox/gametest/AllianceBonusCombatGameTest.java`（新增）
- `GATES.md`
- `docs/reports/worldbox-alliance-bonus-combat-report.md`（本文件）

没有碰 `client/`、`view/`、`far/`、`sandbox/`、`game/`。

## 六、测试数字汇总

| 项 | 数字 |
| --- | --- |
| `./gradlew build` | BUILD SUCCESSFUL，退出码 0 |
| 单测 | **284 tests / 0 failures / 0 errors / 0 skipped** |
| 单测基线 | 278（本批 +6 = 284） |
| GameTest | **All 70 required tests passed :)** |
| GameTest 基线 | 63（本批 +7 = 70） |
| `failed at` | 0 |
| GameTest 耗时 | 51s |

## 七、剩余风险

1. **5 级是映射不是原版数值**：原版单位等级改的是单位面板成长，本模拟没有这一层，只能折算成战力乘数。
   0.10 是设计选择，后续如果模拟长出真正的单位等级，应改回真实等级机制。
2. **加成为乘法叠加**：护甲 / 伤害 / 单位等级直接乘在 jitter 后的攻击、防御上，和城墙加成、
   兵力差、地形等现有系数连乘；目前没有上限。极端等级（5 级 + 高墙 + 大兵力差）下仍可复现，
   但数值平衡需要实机对局再观察。
3. **1 级 / 2 级仍是 N/A**：`maxWarriors` / `towerLimit` 只在回执里展示，不参与任何逻辑。
   这是工单明确要求，不是漏接。
4. **G138 字面全包 grep 有 4 条基线命中**：`SimHost` / `SimSyncService` 是第一批就有的桥接层。
   本批改动文件 0 命中；没有为了过门禁去动桥接层。
5. **首次 GameTest 尝试未出总结行**：第一次 `runGameTestServer` 在 10:34 左右被后台时限杀掉，
   日志停在 `defaultBatch` 中途（`g132` 还没轮到），不是用例失败。拿到机器锁后完整重跑一次，
   51s 出 `All 70 required tests passed :)`，`failed at` 0；上面所有 GameTest 数字都来自这次完整重跑。
