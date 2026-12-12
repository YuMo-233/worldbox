# 工单 · 野兽层 C1：羊、狼、强盗袭城

- 单号：Item 211（分期 C1）
- 设计依据：`docs/adr/0024-creatures-layer.md`（六条裁决）、调研 `docs/reports/creatures-research.md`
- 起点：`origin/master`
- 分支：`YuMo-233/creatures-c1`，完成后开 PR 交审，不自行合并 master
- 工作区：新开

> 本单一句话：**让世界里第一次有「不是人的东西」——会自己走的羊、会吃羊也会咬人的狼、以及一次从棋盘边缘打过来的强盗袭城。**

---

## 一、范围

### 做

1. 模拟层一张**野兽表**（id / 物种 / 位置 / 血量 / 状态），随存档落盘。
2. 三个物种：`sheep`（羊，草食无害）、`wolf`（狼，捕食者）、`bandit`（强盗，**事件型**，不常驻）。
3. 实体层三个真身类型 + 生成 / 回收服务（照 `ResidentEntityService` 的形状）。
4. 一条**决策抽签**工具（候选 + 权重 + 冷却 + 优先级层，确定性）。
5. 强盗袭城事件：从边缘生成 → 行军 → 抵达某城 → 与驻军结算 → 事件日志三条。
6. 命令 `/worldbox sim creatures`（读数）与调试用的 `spawn` / `kill` / `raid`。
7. 存档版本 +1，加野兽块与袭城块；老档仍可读（读到老版本时野兽表为空）。

### 不做（越界即退稿）

- 不做进化 / 变异 / 亚种 / 繁殖链（新增只走「每天补种 N 头、到上限停」）。
- 不做飞行、远程、吃地形、拆建筑。
- 不做纪元（Ages）系统；袭城用最小触发器。
- 不做野兽的王国 / 氏族 / 外交 / 宗教 / 装备 / 经验 / 等级。
- **不改** `City.population` 的定义、`SimRules` 的任何数值、征兵公式、城等级、外交与战争规则。
- **不碰** `wildAiPolities`（野外部落）这条线——它是 AI 人国，与野兽无关。
- 不新建第二套战斗结算器。

---

## 二、数据模型

### 2.1 `sim/CreatureSpecies.java`（新）

照 `entity/RaceProfile.java` 的「一张表 + 按 key 查」的形状写，不要 `if (key.equals("wolf"))`。

```java
public record CreatureSpecies(
        String key,            // "sheep" / "wolf" / "bandit"
        String entityId,       // "sheep_creature" / "wolf_creature" / "bandit_creature"
        float  maxHealth,
        double moveSpeed,      // 格/天：模拟层一个 tick 就是一天，直接用这个数
        boolean hostile,       // 是否主动攻击居民
        List<String> prey,     // 可捕食物种键；羊为空，狼为 ["sheep"]
        boolean raider         // 是否只由袭城事件生成、不常驻
) { }
```

> 实体层的 `MOVEMENT_SPEED`（格/tick）由 `SimRules.CREATURE_TICKS_PER_SECOND` 换算，与模拟层的
> 「格/天」是同一份数值的两种单位，不另设第二套速度。

三个常量 + `ALL` + `byKey(key)`（未知 key 落回 `sheep`，手改档不炸）。

**初值（可调，但必须在报告里写明实测手感）**：

| 物种 | maxHealth | moveSpeed（格/天） | hostile | prey | raider |
|---|---|---|---|---|---|
| sheep | 8 | 1.2 | false | — | false |
| wolf | 20 | 3.2 | true | sheep | false |
| bandit | 20 | 2.5 | true | — | true |

> 数值全部是我们自定（公开材料没有任何原版数字，见调研 §7），**不许在注释里写「原版是 X」**。

### 2.2 `sim/Creature.java`（新）

```java
public final class Creature {
    public final int id;              // 1 起自增，世界生命周期内不复用
    public final CreatureSpecies species;
    public double x, z;               // 模拟层只存平面坐标，y 由实体层按地形取
    public float health;
    public CreatureState state;       // 见 2.3
    public int targetCreatureId;      // 0 = 无；追猎用
    public int targetCityId;          // 0 = 无；强盗袭城用
    public long bornDay;
}
```

**id 空间与居民分开**：`nextCreatureId` 独立自增，绝不复用 `nextResidentId` 的号段。

### 2.3 `sim/CreatureState.java`（新，枚举，只许在末尾追加）

`IDLE` / `WANDER` / `HUNT` / `FLEE` / `MARCH`（强盗行军）

> **五态**（ADR 0024「行为与状态」）。**死亡不是一个状态**：血到 0 就从野兽表移除，
> 表里不存在「已经死了但还占着编号」的条目，所以没有 `DEAD`。
>
> 与 `ResidentDuty` 同一条规矩：枚举按 `ordinal` 落盘，只能追加，不能插队或改名。

### 2.4 `sim/CreatureLedger.java`（新）

一张表 + 一次 tick，别塞进 `SandboxSim` 变成一个巨类。

```java
public final class CreatureLedger {
    public int nextId();                                   // 自增发号
    public Creature add(CreatureSpecies s, double x, double z);
    public Creature byId(int id);
    public List<Creature> all();                           // 只读视图，别把内部 list 漏出去
    public boolean remove(int id, String reason);           // 记一条日志
    public int count();
    public int countOf(String speciesKey);
    public List<CreatureSpot> activeSpots(Collection<Spot> centers, double radius, int limit); // 照 activeResidentSpots
    public void dailyRespawn(int perDay, int cap, long day); // 补种
    public void tick(SandboxSim sim, long tickIndex);        // 决策 + 移动
    public void clear();
    public record CreatureSpot(Creature creature, double x, double z) {}
}
```

### 2.5 `sim/CreatureRaid.java`（新）

强盗袭城**不是** `Battle`，单独一个对象。

```java
public final class CreatureRaid {
    public final int id;
    public final int targetCityId;
    public final long startDay;
    public int remaining;             // 剩余强盗数
    public RaidStage stage;           // APPROACH / ENGAGED / OVER
    public RaidOutcome outcome;       // NONE / REPELLED / SACKED（sacked = 守卫全灭、城被抢，但**不换旗**）
}
```

> **硬约束**：袭城不许调用 `captureCity`、不许改 `city.polityId`、不许产生 `Battle`、不许进 `battleHistory`。

### 2.6 `sim/WeightedDraw.java`（新，可复用）

ADR 0024 第 5 节定的「共用抽签工具」。居民行为层将来也用这一个。

```java
public final class WeightedDraw {
    public record Candidate(String key, int tier, double weight, boolean enabled) {}
    /** 先取最高可用层；同层按 exp(weight) 归一化抽一条。randomBits 由调用方的确定性随机源给。 */
    public static String draw(List<Candidate> candidates, long randomBits);
}
```

规矩（与 ADR 0023 第 1 节同源）：

- 一次决策只出一条行为。
- 优先级层先于权重：低层不能盖掉高层，哪怕权重更高。
- 权重只在同层之间比大小。
- 随机源是**模拟层的确定性随机源**（世界种子 + 个体 id + 决策序号），**不许** `Math.random()`、不许吃帧率。

### 2.7 `sim/SimRandom.java`（新，小工具）

```java
public final class SimRandom {
    /** 由 (世界种子, 个体 id, 用途, 序号) 得出稳定的 64 位随机位。形状照 ResidentPlacement#unit 的 mix。 */
    public static long bits(long worldSeed, int id, int purpose, int seq);
}
```

---

## 三、配置（`Config.java`，全部带中英双注释，写进 `worldbox-common.toml`）

| 键 | 默认 | 范围 | 说明 |
|---|---|---|---|
| `sim.creatureRosterCap` | 128 | 0~1024 | 野兽表总上限；0 = 关掉野兽层 |
| `sim.creatureEntityCap` | 48 | 0~256 | 同屏真身上限；0 = 只跑模拟不画 |
| `sim.creatureEntityRadius` | 64 | 8~256 | 真身活跃半径（格） |
| `sim.creatureAiPeriodTicks` | 8 | 1~40 | 个体决策间隔（tick） |
| `sim.creatureRespawnPerDay` | 2 | 0~32 | 羊 / 狼每天补种头数 |
| `sim.banditRaidEnabled` | true | — | 强盗袭城开关 |
| `sim.banditRaidMinDay` | 30 | 1~1000 | 第一次袭城最早在第几天 |
| `sim.banditRaidIntervalDays` | 60 | 1~1000 | 两次袭城最小间隔 |

> 注释里写「改大更热闹、改小更安静」这类**手感说明**，不许写「原版是 X」。

---

## 四、模拟层接入点

`SandboxSim.tick()` 现在的顺序是 ⓪停战 → ①城市 → ②驻军 → ②-b 兵民分工 → ③军队 → ③b 灭国 → ④分城 → ⑤外交 → ⑤-b 信箱 → ⑥AI 出兵 → ⑦兵力汇总 → ⑧粮库收口。

**新增 ⑨「野兽层」，插在 ⑧ 之后、方法末尾**，写成 `creatures.tick(this, day)`。理由：野兽的伤亡会改名册（第 3 节），必须让 ① 的人口对账先跑完、⑧ 的粮库收口先收完，避免同一天里两处互相覆盖。

顺序固定是为了确定性，**不许**插到 ① 前面。

---

## 五、交互接线（本单唯一允许碰战斗的地方）

| 场景 | 落点 | 必须满足 |
|---|---|---|
| 狼咬死居民 | `removeResidents(cityId, 1, "被狼咬死")` | `city.population == residentsOf(cityId).size()` 仍成立 |
| 狼咬死士兵 | 同上 + 该城 `troops` 同步减 | 驻军与名册对得上 |
| 士兵打死野兽 | `creatures.remove(id, "被士兵打死")` | **不**产生 `Battle`、**不**进 `battleHistory` |
| 狼吃羊 | `creatures.remove(sheepId, "被狼吃掉")` | 不落名册（羊不在名册里） |
| 强盗袭城 | `CreatureRaid` 状态推进 | 不换旗、不产生 `Battle`、不夺城 |

**伤害口径**：一次命中扣「攻击方基础伤害」点血，血 ≤ 0 判定死亡。

> **实现结论（C1 落地时核实过）**：既有逐个体战斗里**没有**「单次命中伤害」这一个常量 ——
> `SandboxSim#resolveBattle` 是按攻守兵力比例结算伤亡的（`COMBAT_JITTER` / `WALL_DEFENSE_BONUS` /
> `CIVILIAN_LOSS_PER_SOLDIER`），不存在「打一下掉几点血」的量。所以野兽的命中在 `SimRules` 里
> 新增了 `CREATURE_HIT_DAMAGE` 与 `RESIDENT_HIT_POINTS` 两个常量，**与战斗结算同处一个数值来源**
> （同一个 `SimRules`，不另立结算器），并且三处伤害（野兽咬野兽 / 野兽咬居民 / 驻军砍野兽）
> 全部走同一个 `SimRules.applyHit`「扣血、血到 0 即死」的最小路径。

---

## 六、实体层

### 6.1 文件

| 文件 | 作用 |
|---|---|
| `entity/CreatureEntity.java` | 抽象父类，`extends PathfinderMob`；同步字段 `creatureId`、`speciesKey`；**不注册任何原版 goal**（照 `AbstractResident` 的写法） |
| `entity/SheepCreature.java` / `WolfCreature.java` / `BanditCreature.java` | 三个具体类，只设默认 `speciesKey` |
| `entity/CreatureEntityTypes.java` | 三个 `EntityType` 注册 + `bootstrap()` + `typeFor(key)` + `all()`。**照抄 `ResidentEntityTypes` 的类初始化陷阱说明与 `bootstrap()` 写法**（本类若在 `RegisterEvent` 之后才被首次访问会直接抛 `IllegalStateException`，模组加载失败） |
| `entity/CreatureProfiles.java` | 外形 / 属性表（模型层、贴图、碰撞箱、属性基准），形状照 `RaceProfile`，渲染器与属性注册都遍历它 |
| `entity/CreatureAttributes.java` | 属性注册（`EntityAttributeCreationEvent`）；**每个 `EntityType` 都必须有一条**，否则实体构造时拿不到 `AttributeSupplier`，召唤瞬间 NPE |
| `entity/CreatureEntityService.java` | 生成 / 回收 / 压上限；形状与语义照搬 `ResidentEntityService`（含 4 格滞回、不在未加载区块刷、`discard()` 不是死亡） |
| `entity/CreatureDecision.java` | **未单独成类**：候选集与抽签在 `sim/CreatureLedger#decide` 里，候选表是野兽自己的（游荡 / 追猎 / 逃开），与居民那份不同源 |
| `client/render/CreatureMobRenderer.java` | 渲染器本体（贴图从表里取，不按状态换） |
| `client/render/CreatureQuadrupedModel.java` | 四足模型薄子类：原版 `QuadrupedModel` 的绑定构造器是 `protected`，且原版 `SheepModel` / `WolfModel` 的泛型绑死在 `Sheep` / `Wolf` 上，只能这样复用原版几何 |
| `client/render/CreatureEntityRenderers.java` | 渲染器注册 |

### 6.2 模型复用（不新增美术管线）

| 物种 | 模型层 | 贴图 |
|---|---|---|
| sheep | 原版 `ModelLayers.SHEEP` | 原版 sheep 贴图 |
| wolf | 原版 `ModelLayers.WOLF` | 原版 wolf 贴图 |
| bandit | 复用居民的人形链（`ModelLayers.PLAYER`） | 玩家默认贴图；**不穿盔甲**（盔甲是士兵的事） |

> 这三条必须写在 `CreatureProfiles` 的表里，不许在渲染器里 `instanceof` 分支。

### 6.3 必须钉死的两个坑

1. `CreatureEntityTypes.bootstrap()` **必须由 `WorldBoxMod` 构造器调用一次**（同 `ResidentEntityTypes` 的理由：
   类初始化是懒的，晚于 `RegisterEvent` 就注册失败）。
2. 实体构造器里调 `setPersistenceRequired()`，**回收只归 `CreatureEntityService`**，不归原版 `removeWhenFarAway`。
   这与 `AbstractResident` 一致；否则野兽会跟着原版逻辑随机消失，野兽表与画面长期对不上。

---

## 七、事件日志

`sim/SimEventKind` 是**按 `ordinal` 编码**的，只能追加在末尾。本单追加 5 条（顺序固定）：

```java
CREATURE_KILLED,          // 野兽死亡（被士兵 / 被同类 / 被陷阱）
CREATURE_KILLED_RESIDENT, // 野兽咬死了一个居民（带城 id 与被咬者名字）
RAID_STARTED,             // 强盗袭城开始，带目标城
RAID_ENDED,               // 袭城结束，带结果（击退 / 被抢）
CREATURE_SPAWNED          // 补种（低频，别每头一条刷屏——同一天合并成一条）
```

事件文案用现成的中文文风（跟 `WAR_DECLARED` 那一批一致），不许塞英文。

---

## 八、存档

- `net/SimStateRecord.java`：`DATA_VERSION` **5 → 7**，新增 `CREATURE_VERSION = 7`。
  > 版本号是**先合先占**的资源：v5 已被殖民落点（Item 210）占用、v6 被外交修整（PR #98）预定，
  > 野兽层让号取 **v7**，殖民块保持 v5 不动。
- 块顺序：王国 → 城 → 军队 → 外交 → 居民 → **落点（v5）** → **野兽（v7）** → **袭城（v7）**（新块放最后，写盘与解码同序）。
- 野兽块：`count`（varint）+ 每条 `id, speciesKey(utf，上限 32 字节), x, z（各 double 或 ×100 的 int，二选一并写明；**实现取 double**）, health(float), state(byte), bornDay(varint)`。`MAX_CREATURES = 4096`，超了整份丢弃（同 `MAX_CITIES` 的处理）。
- 袭城块：`count` + 每条 `id, targetCityId, startDay, remaining, stage(byte), outcome(byte)`。
- **老档仍能读**：`dataVersion < 7` 时野兽表与袭城表留空，其余字段照原样恢复，不抛异常。
- `SandboxSim.currentState()` / `restoreState(...)` 带上两张表；恢复时 `nextCreatureId = 已用最大 id + 1`。

---

## 九、命令

挂在 `WorldBoxCommands` 的 `gated("sim")` 节点下，写法照 `sim residents`：

```
/worldbox sim creatures                 → 总数 · 上限 · 半径 · 各物种数量 · 野兽表 id 范围
/worldbox sim creatures <speciesKey> <count> [x z]   → 调试用，立即在指定点或相机附近放 N 头
/worldbox sim creatures kill <id>       → 调试用，杀掉一头
/worldbox sim creatures raid <cityId>   → 调试用，立即对某城发起一次强盗袭城
```

读数格式要求：一行能看全，中文，城不存在 / 物种名不认识一律回一行中文拒绝，**不抛异常**。

示例（实现时按实际输出贴进报告）：

```
[worldbox] creatures: 野兽 37 头 · 上限 128 · 半径 64格 · 羊 22 / 狼 14 / 强盗 1 · id 1..41
```

---

## 十、验收

### 10.1 需要起实例的步骤先取槽位

```
C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd acquire --holder creatures-c1 --kind headless --hold 180
```

完事 `release`。拿不到就等，不许硬起第二个实例。

### 10.2 门禁条目

`GATES.md` 不入库（各机器本地维护），**编号接 master 现有最大号**：本轮占 **G528 ~ G539**。
下表是判据原文；落地的门禁段写在本地 `GATES.md`，读数是真命令的真输出，报告 `docs/reports/item211-creatures-c1.md` 里逐条贴。

| 编号 | 判据 | 真命令 |
|---|---|---|
| G528 | 构建成功 | `./gradlew build --console=plain` |
| G529 | 单测全绿（不许用 `cleanTest test`，会从缓存秒还原） | `./gradlew test --no-build-cache --rerun-tasks --console=plain` |
| G530 | 单测文件 `CreatureLedgerTest` 至少 8 条 | 见 10.3 |
| G531 | GameTest 1024 档全过 | `./gradlew runGameTestServer --console=plain -Dsandbox.size=1024` |
| G532 | GameTest 512 档全过 | `./gradlew runGameTestServer --console=plain -Dsandbox.size=512` |
| G533 | 野兽会走动 | 见 10.4 `creature_wanders` |
| G534 | 狼会咬死居民且名册 / 人口不变量成立 | 见 10.4 `wolf_kills_resident` |
| G535 | 士兵能打死狼 | 见 10.4 `soldier_kills_wolf` |
| G536 | 强盗袭城跑完整条链、且没产生 `Battle` / 没易主 | 见 10.4 `bandit_raid_full_chain` |
| G537 | 上限裁剪与回收语义 | 见 10.4 `creature_cap_and_recycle` |
| G538 | 命令读数（贴真实输出） | `/worldbox sim creatures` |
| G539 | 云端出图：野兽 on/off 差分 + 袭城一帧 | 见 10.5 |

> 两档 GameTest 跑完把 `run/config/worldbox-common.toml` 还原（`size = 1024`）。

### 10.3 `src/test/java/.../sim/CreatureLedgerTest.java`（至少 8 条）

1. `add` 后 `count` 增 1、`byId` 取得到、`nextId` 单调不复用（删掉再增，拿到的号不等于被删的号）。
2. 上限：`add` 超过 `creatureRosterCap` 时被拒（或按策略裁剪），`count` 不超过上限。
3. `activeSpots` 的半径过滤正确（半径内全含、半径外全不含），`limit` 生效。
4. `remaining` 为 0 / 空表时 `activeSpots` 返回空表而不是抛异常。
5. `dailyRespawn`：`perDay=0` 时一头不加；到上限后一头不加。
6. 确定性：同 `(worldSeed, id, purpose, seq)` 调 `SimRandom.bits` 两次结果相同；换 `seq` 结果不同。
7. `WeightedDraw`：**高层压过低层**（低层权重再高也不选中）；同层内分布大致符合 `exp(权重)`；
   全部 `enabled=false` 时返回 `null` 而不是抛异常。
8. 存档往返：`currentState()` → `restoreState()` 后野兽表逐字段相等，`nextCreatureId` 不撞号。
9. 老档兼容：把 version 手工降到 4 再 decode，野兽表为空、其余字段正常、不抛异常。

### 10.4 `src/main/java/.../gametest/CreatureGameTest.java`（5 个用例）

尺寸**自己钉死**（按 `center ± 256` 定位），不读 run 配置。

| 用例 | 做什么 | 断言什么 |
|---|---|---|
| `creature_wanders` | 放 8 头羊，跑 200 tick | 每头位移 > 2.0 格；8 个头位置互不相同 |
| `wolf_kills_resident` | 一城 + 若干居民 + 1 头狼放在居民旁，跑 400 tick | ①该城 `population` 至少减 1；②`population == residentsOf(cityId).size()` 仍成立；③`EventLog` 里出现 `CREATURE_KILLED_RESIDENT` |
| `soldier_kills_wolf` | 有驻军的城 + 1 头狼，跑 400 tick | ①野兽表里找不到这头狼；②`EventLog` 有 `CREATURE_KILLED`；③`city.troops` 相比开局有减少 |
| `bandit_raid_full_chain` | 直接调 `raid <cityId>`，跑到结束 | ①`RAID_STARTED` 与 `RAID_ENDED` 都在日志里；②`drainBattles()` **没有**新增；③该城 `polityId` 未变（没易主） |
| `creature_cap_and_recycle` | 超上限放野兽 | ①`count` ≤ 上限；②被回收真身的 `creatureId` 在野兽表里**仍然存在**（回收 ≠ 死亡） |

### 10.5 云端出图

按 `CLAUDE.md` 的云端拍图口径，`visual.yml`，同机位、**同一世界时间**：

1. `野兽 on` / `野兽 off` 两张差分 → 证明羊与狼确实在世界里，且位置在变。
2. 强盗袭城跑到 `ENGAGED` 阶段取一帧 → 能看到城名牌 + 事件日志里有一条袭城记录。

图只存盘、不贴进报告正文；报告里写路径。

---

## 十一、边界（红了就是回归，先修自己）

- 不许改 `SimRules` 的任何数值。
- 不许改 `City.population` 的定义与既有不变量。
- 不许动 `wildAiPolities` 及其配置键。
- 不许动既有用例（`far_mesh_height_matches_terrain`、`game_place_*`、`diplo_*`、`resident_*` 等）来「让它过」。
- 不许把野兽塞进 `Battle` / `battleHistory` / `captureCity`。
- 不许在注释、报告、命令回执里写「原版是怎么做的」——公开材料里没有对应数字，写了就是编。
- 有疑问先写进报告，别猜着改规则。

---

## 十二、交付物

1. 代码 + 单测 + GameTest（上述全部）。
2. `docs/reports/item211-creatures-c1.md`：改了什么、不变量怎么保证、**门禁真实输出**（不许编读数）、
   物种数值的实测手感、以及「伤害常量取的是哪一个」的说明。
3. `GATES.md` 追加 12 条（编号接 master 现有最大号）。
4. PR 描述里点明：动了 `SimEventKind` 的末尾追加、`SimStateRecord` 版本 +1、`Config` 新增 8 个键。

---

## 附：实现顺序建议（防止中途跑不起来）

1. 先 `CreatureSpecies` + `Creature` + `CreatureLedger` + 单测（纯 Java，不碰 Minecraft，最快验证）。
2. 再 `SimStateRecord` 版本 +1 与往返单测（此时还没有实体，就能验存档）。
3. 再 `WeightedDraw` + `SimRandom` + 单测。
4. 再实体类型注册 + `CreatureProfiles` + 渲染器（这一步最容易卡在类初始化陷阱上，先只放一头羊看它能不能站住）。
5. 再 `CreatureEntityService`（生成 / 回收 / 上限）。
6. 再决策与移动（先羊的游荡，再狼的追猎）。
7. 再伤害接线（狼咬居民、士兵杀狼）。
8. 最后袭城事件与命令、事件日志、门禁与报告。
