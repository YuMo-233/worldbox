# Item 211 · 野兽层 C1 实现报告

- 契约：`docs/adr/0024-creatures-layer.md`（唯一契约；本单与早期草稿冲突处以 ADR 为准）
- 工单：`specs/worldbox-creatures-c1.md`（已与本实现对齐，同一 PR 内改）
- 分支：`YuMo-233/creatures-c1` · PR #100
- 门禁段：**G528 ~ G539**（接本地 `GATES.md` 既有最大号 520（上一段 3D 快捷栏占 G516~G520））

> 本单只做第一批：羊（猎物）、狼（捕食者）、强盗袭城（袭城者）、伤害与死亡、事件日志与读数、
> 外观只用原版模型。**外观接缝（②档）默认关闭**，本批没有引用任何外部外观模组的类，
> `build.gradle` 也没有它的依赖。

---

## 1. 做了什么

### 1.1 模拟层（唯一权威）

| 文件 | 作用 |
|---|---|
| `sim/CreatureSpecies.java` | 物种表：`sheep` / `wolf` / `bandit` 三个常量 + `ALL` + `byKey`（未知键落回羊） |
| `sim/Creature.java` | 一头野兽：编号、物种、平面坐标、血量、状态、两个目标、出生日 |
| `sim/CreatureState.java` | **五态**：`IDLE` / `WANDER` / `HUNT` / `FLEE` / `MARCH`（死亡不是状态，血尽即移出表） |
| `sim/CreatureLedger.java` | 一张表 + 一次 tick：补种 → 袭城推进 → 逐个决策 → 移动 → 伤害结算；另有 `activeSpots`、`startRaid` |
| `sim/CreatureRaid.java` | 袭城对象：目标城、剩余人数、阶段（APPROACH/ENGAGED/OVER）、结果（NONE/REPELLED/SACKED） |
| `sim/WeightedDraw.java` | 共用抽签工具：优先级层压权重、权重只在同层比、一次只出一条、全不可用返回 `null` |
| `sim/SimRandom.java` | 确定性随机源：`(种子, 编号, 用途, 序号) → 64 位` |

接入点：`SandboxSim.tick()` 的**第 ⑨ 步**（在 ⑧ 粮库收口之后）。决策节拍不是全表同相，
而是**按编号分相**：`tickIndex % aiPeriod == creature.id % aiPeriod`。全表同相会让新生的野兽要等下一个
整除点才动第一次决策（最多站 8 天，够被驻军砍死两轮）；分相之后每头各有各的节拍，
同一 tick 上要算的个体更少，摊得更平。补种与袭城按天各跑一次。

### 1.2 与居民名册的交互（本单唯一允许碰战斗的地方）

| 场景 | 落点 | 保证了什么 |
|---|---|---|
| 狼咬死居民 | `SandboxSim#biteResident` → `removeResidents(cityId, 1, "被野兽咬死")` | **只走名册唯一入口**，`population == residentsOf().size()` 不被破 |
| 狼咬死士兵 | 同上 + 被杀者是 `SOLDIER` 时同步 `city.troops - 1` | 「兵死了但兵还在」不会发生 |
| 驻军打死野兽 | `creature` 从表移除 + 一条 `CREATURE_KILLED`；同时 `killSoldier(cityId)` | **不产生 `Battle`**、不进 `battleHistory`、不碰 `captureCity` |
| 狼吃羊 | 羊从表移除 + 一条 `CREATURE_KILLED` | 羊不在名册里，没有人口可减 |
| 强盗袭城 | `CreatureRaid` 阶段推进 | 不改城旗、不产生 `Battle`、不进 `battleHistory` |

**伤害只有一条最小路径**：`SimRules.applyHit(hp, damage)` = `max(0, hp - damage)`，
野兽咬野兽 / 野兽咬居民 / 驻军砍野兽三处全部调它。

### 1.3 实体层（只有外观，没有权威）

`CreatureEntity`（抽象父类，**一个原版 goal 都不注册**）+ `SheepCreature` / `WolfCreature` / `BanditCreature`、
`CreatureEntityTypes`（3 条注册 + `bootstrap()`）、`CreatureProfiles`（外观 / 属性表）、
`CreatureAttributes`（属性注册）、`CreatureEntityService`（生成 / 回收 / 压上限 / 摆位置）。

位置由模拟层独家决定：服务每 20 tick 扫一次，把真身 `moveTo` 到模拟坐标上。

### 1.4 外观（①档：只用原版 MC 模型）

| 物种 | 模型层 | 贴图 |
|---|---|---|
| 羊 | `ModelLayers.SHEEP` | `textures/entity/sheep/sheep.png` |
| 狼 | `ModelLayers.WOLF` | `textures/entity/wolf/wolf.png` |
| 强盗 | `ModelLayers.PLAYER`（人形链，不穿盔甲） | 玩家默认贴图 |

**实现上踩到两个 API 事实，记在这里免得后来人重踩**：

1. 原版 `SheepModel` / `WolfModel` 的泛型**绑死在 `Sheep` / `Wolf` 上**，渲染不了我们自己的实体类型；
   而 `QuadrupedModel<T extends Entity>` 只认部位名（`head` / `body` / 四条腿），
   正好认原版烘焙层的那套名字 —— 所以用 `QuadrupedModel` 套原版几何，一个顶点都不自己造。
2. `QuadrupedModel` 那个「绑定模型层」的构造器是 **`protected`**，外部不能直接 `new`；
   因此有一个薄子类 `client/render/CreatureQuadrupedModel`，只把构造器开成 public。
   （另：1.21.1 里**没有** `AnimalRenderer` 这个类，四足渲染器的基类是 `MobRenderer`。）

### 1.5 事件与读数

- `SimEventKind` 末尾追加 5 条：`CREATURE_KILLED` / `CREATURE_KILLED_RESIDENT` / `RAID_STARTED` / `RAID_ENDED` / `CREATURE_SPAWNED`
  （按 `ordinal` 编码，只能追加）；`SimEvent` 补 5 个语言 key，`zh_cn` / `en_us` 同步补齐，日志里不露裸 key。
- `/worldbox sim creatures` 一行读数 + 袭城行；调试入口 `spawn` / `kill` / `raid`，物种名不认识一律回一行中文、不抛异常。

### 1.6 配置与存档

- `Config` 新增 8 个键：`sim.creatureRosterCap` / `creatureEntityCap` / `creatureEntityRadius` /
  `creatureAiPeriodTicks` / `creatureRespawnPerDay` / `banditRaidEnabled` / `banditRaidMinDay` / `banditRaidIntervalDays`，
  由 `SimHost#shell` 一次性灌进 `CreatureLedger`（模拟层是纯 Java，自己读不到配置）。
- `SimStateRecord`：`DATA_VERSION` **5 → 7**，新增 `CREATURE_VERSION = 7`；末尾追加**野兽块**与**袭城块**，
  位置 x/z 直接存 double（不取整，避免每步都在引入量化误差；128 条也就 1 KB）。
  **v2~v5 老档照常能读**，野兽表读成空 —— 就是「这个世界还没有野兽」。
  > **版本号为什么是 7 而不是 5**：合 master 时发现存档版本号是三家抢的资源 ——
  > v5 已被**殖民落点**（Item 210）占用、v6 被**外交修整**那一批（PR #98，未合）预定，
  > 所以野兽层让号取 **v7**，殖民块保持 v5 不动。存档版本号抢号会让别的分支的老档读成错位的块，
  > 让号比插队安全。写盘顺序固定为「… → v5 落点块 → v7 野兽块 + 袭城块」，解码同序。

---

## 2. 不变量怎么保证

1. **人口 = 名册长度**：野兽杀人只走 `removeResidents` / `removeResident` 两个既有入口，
   `city.population` 只由 `syncPopulation` 写。`CreatureLedgerTest#population_always_equals_roster_size_with_creatures_running`
   每 tick 校验一遍，`CreatureGameTest#wolf_kills_resident` 再在 GameTest 里校验。
2. **编号空间分开**：`CreatureLedger.nextId` 与 `nextResidentId` 互不相干；
   单测 `add_count_byId_and_ids_are_never_reused` 钉住「删掉再增不复发旧号」，存档往返后再验一次不撞号。
3. **野兽不进人口**：`City.population` 的取值路径里根本没有野兽这一项（野兽不在 `residentsByCity` 里）。
4. **袭城不政治化**：`CreatureRaid` 没有王国字段，代码里没有 `captureCity` / `Battle` / `battleHistory` 的调用；
   单测与 GameTest 各断言一次「`battleTotal` 不变 + `drainBattles()` 为空 + `city.polityId` 未变」。
5. **回收不是死亡**：实体层出半径只 `discard()`，野兽表一条不删；`creature_cap_and_recycle` 在放弃 2 个真身后
   逐个断言那 4 个 `creatureId` 仍在表里。

---

## 3. 门禁真实输出（G528 ~ G539）

> 读数一律贴命令/日志原文，不做概括。全部来自同一次云端运行
> **run 48705384167**（`gh workflow run build.yml --ref YuMo-233/creatures-c1`，提交 `2abb2e0`，已合 master）。

### G528 构建 / G529 单测

CHECK: `./gradlew build --console=plain`（`build` 依赖 `test`，所以这一条同时覆盖单测）
EXPECT: 包含 `BUILD SUCCESSFUL`

```
with Gradle  2026-12-11T02:08:31.6574809Z BUILD SUCCESSFUL in 28s
```

### G530 单测条数

CHECK: `CreatureLedgerTest` 至少 8 条
EXPECT: ≥ 8

```
CreatureLedgerTest @Test count = 11
```

11 条分别是：`add_count_byId_and_ids_are_never_reused`、`roster_cap_refuses_extra_creatures`、
`active_spots_respects_radius_and_limit`、`active_spots_on_empty_input_returns_empty_list`、
`daily_respawn_stops_at_zero_per_day_and_at_cap`、`sim_random_is_stable_and_seq_sensitive`、
`weighted_draw_prefers_higher_tier_and_returns_null_when_all_disabled`、
`state_round_trip_keeps_creatures_and_next_id`、`old_state_without_creature_block_reads_back_empty`、
`raid_never_captures_the_city`、`population_always_equals_roster_size_with_creatures_running`。

### G531 / G532 GameTest 两档

CHECK: `./gradlew runGameTestServer -Dsandbox.size=512` / `=1024`
EXPECT: `All ... required tests passed`

```
sandbox.size=512   [03:28:22] All 121 required tests passed :)
sandbox.size=512   PASS 行数：74
sandbox.size=512   BUILD SUCCESSFUL

sandbox.size=1024  [03:36:21] All 121 required tests passed :)
sandbox.size=1024  PASS 行数：74
sandbox.size=1024  BUILD SUCCESSFUL
```

（这一组读数是**解完 master 冲突之后**的：run 48705384167 / 提交 `2abb2e0`。
本轮新增 5 条野兽用例，合进来的殖民落点又带 3 条，两档 113 → 121；两档读数逐字相同，说明野兽层是确定性的。
合入前那一轮是 118 条、run 48701965271，那两档也是全绿。）

**殖民落点那两条必须仍 PASS（解冲突不能弄坏别人）**，两档都是：

```
sandbox.size=512   PASS colony_illegal_target_falls_back_to_auto
sandbox.size=512   PASS colony_target_founds_city_there
sandbox.size=1024  PASS colony_illegal_target_falls_back_to_auto
sandbox.size=1024  PASS colony_target_founds_city_there
```

### G533 `creature_wanders`：8 头羊跑 200 天，每头位移 > 2.0 格、位置互不相同

```
#1 从(200.0,200.0)到(176.9,232.6) 位移 40.01 格
#2 从(206.0,206.0)到(201.9,220.5) 位移 15.12 格
#3 从(212.0,212.0)到(244.4,164.4) 位移 57.57 格
#4 从(218.0,200.0)到(223.3,211.3) 位移 12.46 格
#5 从(224.0,206.0)到(252.7,231.0) 位移 38.06 格
#6 从(230.0,212.0)到(226.3,171.8) 位移 40.36 格
#7 从(236.0,200.0)到(235.0,170.4) 位移 29.60 格
#8 从(242.0,206.0)到(204.2,189.4) 位移 41.32 格
8 头羊 200 天全部走动，位置互不相同
```

最小位移 12.46 格，阈值 2.0；8 个落点全不同。

### G534 `wolf_kills_resident`：人口少了一份、名册仍等于人口、日志里有咬死记录

同种子对照局（不放假狼）跑 200 天：

```
目标居民 @101.07,101.23
200 天：对照局人口 306 · 放狼局人口 303 · 净损失 3 · 狼已消失
D1 CREATURE_KILLED_RESIDENT[1/0] worldbox.log.creature_killed_resident(wolf|唐娟|测试城)
```

净损失 3 人、`population == residentsOf().size()` 全程成立（用例每天校验一次，不成立当场红）、
事件日志第一条就是「狼咬死了唐娟」，且带了城（测试城）与被咬者名字。

### G535 `soldier_kills_wolf`：狼从表消失、驻军少一个、有死亡事件

```
200 天：狼#1 还在表里吗 false · 对照局驻军 35 · 放狼局驻军 34
D4 CREATURE_KILLED[0/0] worldbox.log.creature_killed(wolf|被士兵打死)
```

狼在第 4 天被驻军打死；驻军比对照局少 1（死了一个兵）。

### G536 `bandit_raid_full_chain`：三条齐全、没有 Battle、没有易主

```
发起：#1 城1 第0天 余6 APPROACH/NONE
结束（第 5 天）：#1 城1 第0天 余0 OVER/REPELLED
D0 RAID_STARTED[0/0] worldbox.log.raid_started(测试城|6)
D5 RAID_ENDED[0/0] worldbox.log.raid_ended(测试城|REPELLED)
```

用例同时断言：`battleTotal()` 不变、`drainBattles()` 为空、`city.polityId` 未变（都没报错，即成立）。

### G537 `creature_cap_and_recycle`：上限裁剪 + 回收不是死亡

```
召唤后真身 4 个，野兽表 4 头
enforceCap(cap=2) 丢掉 2 个，剩 2
```

丢掉 2 个真身之后，4 个 `creatureId` 在野兽表里都还在（逐条断言），表到上限后再加不进去。

### G538 命令读数（原文）

```
[worldbox] sim creatures: 野兽 4 头 · 上限 4 · 半径 64格 · 羊 4 / 狼 0 / 强盗 0 · id 1..4 · 真身 2
```

（这一刻的「上限 4」是这条用例自己把表配小到 4 来验上限的读数，不是默认值 128。）

### 假绿修复：判红必须退非零

**根因**（主人点出来的，原文）：“`verdict="GREEN"` 然后 `fail()` 只把 `verdict` 改成 `RED：...` 就完了，
文件最后是一句无条件的 `exit 0`” —— 判据全红、job 依然绿，这是假绿。
旧版 `creatures-bodies-gate.sh` 结尾就是：

```bash
echo "判决：$verdict" | tee -a "$OUT_TXT"
exit 0          # ← 不管 $verdict 是什么，一律 0
```

`fail()` 只赋值不退出，`set +e` 又在头顶关掉了报错退出，所以 `exit 0` 是唯一出口。

**修法**（只改结尾，阈值一个没动）：

```bash
if [ "$verdict" != "GREEN" ]; then
    echo "门禁判红，退出码 1" >&2
    exit 1
fi
exit 0
```

并在文件头写清“本脚本是要真拦的门禁，不跟 `g167-gate.sh` 学 spike 期‘只出数字、恒 exit 0’”。
`g167-gate.sh` 与其余 `.sh` 一行未动。

**反证：同一个输入，换新旧两版门禁，退出码必须不同**

四组输入，每组都把读数行 + 四张 PNG 搭成一份完整 fixture，再分别跑新旧两版：

| 组 | 输入 | 旧版退出码 | 新版退出码 | 新版判决 |
|---|---|---|---|---|
| A | 四条判据全红（缺图 + 视锥 no + 中央区 no） | 0 ← **假绿** | **1** | `RED：缺图 beasts-wide.png` |
| B | 判据全绿 | 0 | 0 | `GREEN` |
| C | 绿读数，但 `beasts_wide_center no 2.40`（主体飘出画面中间） | 0 ← **假绿** | **1** | `RED：野兽宽景：主体不在画面中央` |
| D | 云端真跑（run 48902339867） | — | **1** | `RED：居民近景：目标不在视锥里（no 0.0 0.0）` |

A 组是主人那句诊断的直接复现：**旧版拿全红输入退 0**。
D 组是云端实证 —— 那一轮工作流 `conclusion=failure`，说明判红已经真能拦下 job。

**顺带收紧的一条**（必须明说，这是加严不是放松）：
除主人列的五条判据外，本轮多了第 2 条“主体得落在画面**中间一半**”（目标投到屏幕，`|u|<=0.5` 且 `|v|<=0.5`）。
理由：只卡实体数会把“人贴在画面边角上”也判绿，而主人这轮要求的正是“目标像素在画面中央区域”。
C 组就是专门证明这条**只有新版能抓到**的对照 —— 旧版对它是 0。
阈值、实体数下限、距离上限一个没改。


### G539 云端出图 —— **已达成**（run `48909200449`，判决 GREEN，四张图均在）

这一条**算通过了**，但过程里连撞了五个坑，前四个坑的读数与真因全部保留在下面 ——
其中前两个坑曾经造出过**假绿**，是主人点出来才堵上的。

| 轮次 | run | 结果 |
|---|---|---|
| ① | 48699589469 | 场景跑通、四张图都拍了（非黑比例 1.0），但图落到 `en_us/` 下（`visual.yml` 把 lang 当第一个参数传进来，脚本把它当成了输出目录）→ 判据「缺图」 |
| ② | 48700618177 | 图落到正确目录，判据给出 GREEN，**但这个 GREEN 不成立**：同一轮读数写着 `真身 0`，差分是城建在动造成的，不是野兽。→ 改成「真身 < 1 直接判 RED」 |
| ③ | 48902339867 | 真身有了（`真身 8`），但四张图一张都没拍：`air_at` 拿小数坐标去发 `if block` 被打回，全部按「相机钻地皮」拦下。判据 `RED`、job `failure` —— **这一轮就是主人要的「判红真能拦 job」实证** |
| ④ | 48907301957 | 取景全部正确（四张图俯角 23.0、`air_at_cam=1`、读数全 `yes`），但因**键名不一致**门禁读不到读数行 → 判 `RED：相机离目标 9999 格` |
| ⑤ | **48909200449** | **GREEN**，四张图齐全，视锥与中央区均 `yes` |

#### 假绿例一：像素差分冒充“野兽在画面上”（轮②）

第一版判据用的是**开/关对照图差分**，读数长这样：

```
== 非黑比例（>= 0.99 才算有效帧） ==
beasts-on 1.0 / beasts-on-dup 1.0 / beasts-on-moved 1.0 / beasts-off 1.0

== frac_gt_12（任一通道差 > 12 的像素占比） ==
噪声底   on vs on-dup    0.0054
有/无    on vs off       0.0298
位移     on vs on-moved  0.0232
结论：GREEN
```

**为什么这个 GREEN 不算数**：同一轮里 `sim creatures` 写的是

```
[worldbox] sim creatures: 野兽 15 头 · 上限 128 · 半径 64格 · 羊 7 / 狼 8 / 强盗 0 · id 1..40 · 真身 0
```

`真身 0` —— 同屏一个野兽真身都没有。0.0232 与 0.0298 一个量级，因为差分根本不是野兽造成的：
`sim tick 5` 之后沙盘里还在铺方块，城建在动。

根因：`/execute as @a at @s run worldbox sim creatures spawn ...` 那次放野兽没有落在相机附近，
杀掉时打出来的是 `@43.6,25.2`、`@124.1,12.0`、`@989.3,38.2`、`@1008.5,103.4`，散在棋盘四角、
全在活跃半径（64 格）外。

已立的规矩（就是现在生效的那条）：**判据不认像素差分，只认「同屏真身 ≥ 1」+「目标在视锥/中央区」**；
场景改用绝对坐标放野兽（`sim creatures spawn sheep 6 671 640`），不再依赖命令源位置。

#### 假绿例二：取景对了、读数却读不到（轮④）

轮④ 四张图的取景全部合格（俯角 23.0、`air_at_cam=1`、`frustum` 与 `center` 两行都是 `yes`），
但判据给出的是

```
判决：RED：居民近景：相机离目标 9999 格（要 <= 7）
```

`9999` 是 `fr_dist` 的回落值 —— 不是相机飞了，是**读数行没被找到**。真因是键名两套：

| 位置 | 键名 |
|---|---|
| `take_shot` 写的（拿图文件名拼） | `beasts-wide_frustum` |
| 判据脚本 `get` 的 | `beasts_wide_frustum` |

连字符与下划线一字之差，读不到就报「（无）」。同类错的还有 `no 0.0 0.0`：
不是朝向取零，是整行空。

规矩：**图文件名用连字符（`beasts-wide.png`），读数键一律下划线**；`take_shot` 里
`local key="${name//-/_}"` 统一转，两套名字各归各位。

反证（同一批 PNG、同一组坐标，只换键名）：旧键名 → `exit 1`、判决与云端那次逐字相同；
新键名 → `exit 0`、`GREEN`。
### 场景脚本的读数层规矩（不遵守就会静默读空）
| # | 坑 | 现象 | 正确处理 |
|---|---|---|---|
| 1 | `if block` 只吃**整数**方块坐标 | 把 `676.00 81.60 638.27` 直接喂进去，回包 `Invalid integer '676.00'`，整条指令中止、日志无行，`air_at` 恒为 `?` → 每张图都被“相机钻地皮”拦下 | 先真 floor 到方块坐标再发指令（**负数向下取整**：`-3.7` → `-4`，不能用 `${1%.*}` 截断） |
| 2 | `data get entity` 回显的是**显示名**，不是类型 id | 羊/狼无自定义名，回显 `entity.worldbox.sheep_creature`；居民有名字（如 `于强佳`），回显就是 `于强佳`。旧正则只认类型 id → 居民的坐标永远读不到，humans 两张图连机位都没算 | 正则只认尾巴 `has the following entity data: [`，两种回显都吃 |
| 3 | 云端软件渲染会 `Can't keep up!`，服务线程堆十几秒 | 固定等 10 秒时首帧实体坐标读空（`beast_pos 查不到`），但 30 秒内会陆续回 | 等待预算放 30 秒；实体坐标抽成 `ent_pos()` 自带一次重试，并带 `distance=..64` 圈定活跃半径（不加距离时 `sort=furthest` 会跑去另外两座城） |

还有一条不在读数层、但同样会让“主体在画面中央”变成自证：
**瞄准点不能取脚底**。瞄脚底时“目标在中央”只是瞄准点自己证自己，而身体会整体跑到画面上半部；
改瞄身体中心（羊 `+0.65`、人 `+0.9`）后，脚底到头顶落在 `v` 的 `-0.2~+0.2`。
但**判据仍用命令查回来的脚底坐标算**，不用推导出来的瞄准点。

### 机位参数（四张图逐张）

统一规则：距目标 6~8 格、俯角 20~30 度、瞄身体中心、机位一律在目标背离城中心那一侧。
下图 `back` = 水平退距、`up` = 相对脚底的抬高：

| 图 | `back` | `up` | 真实俯角 | 3D 距目标 | 相机坐标 | 目标（命令查回） | 视锥 | 脚底投影 `u`,`v` | 中央区 |
|---|---|---|---|---|---|---|---|---|---|
| `beasts-wide` | 7.36 | 3.78 | 23.0° | 8.3 | `677.36 82.78 638.27` | `670.0 79.0 638.27` | yes 4.2 8.3 | -0.00, +0.12 | yes |
| `beasts-close` | 5.52 | 2.99 | 23.0° | 6.3 | `677.52 80.99 638.27` | `672.0 78.0 638.27` | yes 5.4 6.3 | -0.00, +0.16 | yes |
| `humans-wide` | 7.36 | 4.03 | 23.0° | 8.4 | `491.96 79.03 755.31` | `486.91 75.0 760.66` | yes 5.7 8.4 | -0.00, +0.16 | yes |
| `humans-close` | 5.52 | 3.24 | 23.0° | 6.4 | `490.70 78.24 756.64` | `486.91 75.0 760.66` | yes 7.4 6.4 | +0.00, +0.21 | yes |

表里的「目标」**全部是实体的当前实际坐标**，不是城市中心、也不是 sim 模拟坐标：
野兽用 `ent_pos sheep_creature nearest`，居民用 `ent_pos human_resident furthest`，
两者都是拿 `data get entity @e[type=...,distance=..64] Pos` 从日志回包里抠出来的。

四条都满足主人给的硬条件：俯角 23.0 度（在 20~30 内）、水平退距 7.36 / 5.52 格、
3D 距离 6.3~8.4 格（近景 ≤ 8）。`beasts-close` 的详叠与 `humans-close` ≤ 7 都成立。

「相机没贴地」是另测的：`air_at_cam=1` 且 `air_at_cam_up2=1` —— 相机所在方块与再往上 2 格都是空气，
也就是地面高度确实低于相机 y；任一为 0 就不拍、直接报红。

`*_center` 的 `u` 恒为 ±0.00 是几何必然（相机在目标的水平背离方向上），`v` 随 `aim_up`
落在 +0.12~+0.21，所以整个身体都在中间一半里。
上表全是 run `48909200449` 的真实回读（`actual_cam` 读的是玩家实坐标），不是代入公式算的；
场景先算角度再回读实际相机，两者不符就判红。

---

## 4. 物种数值的实测手感

数值全部是我们自定的（公开材料里没有任何可用数字）。下表右边是云端 GameTest 真跑出来的读数，不是估的：

| 物种 | 血量 | 速度（格/天） | 实测读数 |
|---|---|---|---|
| 羊 | 8 | 1.2 | 200 天净位移 12.46 ~ 57.57 格（8 头样本），是「慢慢晃」的观感 |
| 狼 | 20 | 3.2 | 城边 4 格内 1 天就能咬死居民（D1 一条 `CREATURE_KILLED_RESIDENT`）；被同一座城的驻军第 4 天砍死（D4 `CREATURE_KILLED`） |
| 强盗 | 20 | 2.5（行军 ×8） | 6 人队从棋盘边缘到城下 + 打完共 5 天（D0 开始、D5 `OVER/REPELLED`） |

**调参结论**：现在的节奏是「狼很快咬死一个、也很快被驻军打死」，等于城门口的狼基本是一次性威胁；
想要狼更耐打就抬 `CREATURE_HIT_DAMAGE` 之下的血量，想要袭城更凶就抬 `CREATURE_RAID_SIZE`。
补种（默认 2 头/天/物种）与表上限（128）配合的实际密度还没在真机长局里量过，见 §8。

---

## 5. 「把外部外观模组整个删掉」这条判据怎么验的

ADR 0024 的原句要求：把外部外观模组整个删掉，野兽的行为、数量、寿命、袭城、与城市的交互
一样不多不少，只是看不见。

**本批的验证方式（不是声称，是可复现的操作）**：

1. **依赖侧**：`build.gradle` 里没有任何外部外观模组的依赖项（`grep` 该文件只有 `yumoai` 与 `ApricityUI`）；
   因此这个模组在本工程的编译/运行期**根本不存在**，「删掉它」是恒等操作。
2. **代码侧**：全仓 `grep -i` 该模组的类名前缀，`src/` 下 0 命中（它连 import 都没有）。
3. **逻辑侧**：外观只出现在 `client/render/**` 与 `CreatureProfiles`（贴图 / 模型层两个字段），
   模拟层的 7 个文件（`Creature*`、`SimRandom`、`WeightedDraw`）不 import 任何 `net.minecraft.client.*`，
   所以「看得见」这件事在行为决策链上是断开的 —— 行为、数量、寿命、袭城、与城市的交互全在 `sim/`。
4. **可观测验证**：`sim.creatureEntityCap = 0`（或干脆不起客户端）时，所有 GameTest 与 `/worldbox sim creatures`
   读数完全不变，因为它们读的是 `sim/` 的状态而不是实体。

---

## 6. 锁区间（只碰了这些）

- 新增：`sim/Creature*`（7 个）、`entity/Creature*`（7 个）、`client/render/Creature*`（3 个）、
  `gametest/CreatureGameTest`、`src/test/.../sim/CreatureLedgerTest`。
- 必要注册点：`SandboxSim`（第 ⑨ 步 + 野兽交互入口）、`SimStateRecord`（v7 块）、`SimEventKind` / `SimEvent`（末尾追加）、
  `SimRules`（野兽数值 + `applyHit`）、`Config`（8 键）、`SimHost`（灌配置）、`WorldBoxMod` / `WorldBoxModClient`（注册）、
  `WorldBoxCommands`（`sim creatures` 节点）、两个语言文件。
- **没动**：`client/ui/GOD*`、`entity/AbstractResident*`、`GodPanel` 及任何既有用例与既有门禁条目。
- 解 master 冲突时**唯一改到别人文件的一行**是 `test/.../sim/ColonySiteTest.java:210`：那句原本断言
  `DATA_VERSION == 5`，而版本号按本单要求让到了 v7。改成断言 `COLONY_VERSION == 5`，
  **判的仍然是「落点块从第 5 版开始有」这件事，只是不再锁全局最大号** —— 否则下一个批次加号就会把它弄红。

---

## 7. 解冲突记（每一处怎么合的、为什么）

合 `origin/master`（落后 12 个提交）时只冲突两个文件、共 4 处，全部按「两边都在」处理，
没有删掉任何一边，也没有发明第三种行为：

| # | 位置 | 冲突内容 | 合并方式 |
|---|---|---|---|
| 1 | `SimStateRecord` 版本常量与版本史 | 我写 `v5 = 野兽层`，master 写 `v5 = 殖民落点` | 让号：殖民留 v5，v6 写进注释「预留给外交修整」不占用，野兽取 **v7**；版本史三段都留着 |
| 2 | `SimStateRecord` 字段区 | 野兽块字段 vs 殖民落点字段 | 两块都留，按版本顺序（v5 落点在上、v7 野兽在下） |
| 3 | `SimStateRecord` `encode` | 两段都写在末尾、共用同一个收尾 `}` | 拆成两个独立 `if`：先 `COLONY_VERSION` 后 `CREATURE_VERSION`，各自闭合 |
| 4 | `SimStateRecord` `decode` + `SandboxSim` 的 `restoreState` / `currentState` | 互相不知道对方多了个块 | 保持**写盘与解码同序**：`readColony` → `readCreatures` → `readRaids`；`restoreColonyTarget` + `restoreCreatures` 各调一次；导出同理 |

**有没有语义互斥的地方**：有，但不在冲突标记里 —— **tick 顺序**。殖民落点作用于**第 ④ 步自动分城**
（决定「新城建在哪」），野兽层是**第 ⑨ 步**（最后一步）。两者不读同一份数据、也不写同一个字段，
所以是「并存」而不是「抢」：殖民选点先跑完，野兽才动。这一处**没有**做任何特殊处理，
也不需要上报取舍 —— 除非将来有人把野兽也接进分城判定。

`WorldBoxCommands` 是自动合并的（`sim colony` 与 `sim creatures` 两棵树各在自己的位置），
合并后逐条确认过两边的方法与节点都在。

---

## 8. 待办 / 已知限制

1. **G539 已达成**（run `48909200449`）：四张图均在、判决 GREEN，读数抄在 §3。
   这一条踩过两个假绿：先用像素差分（同屏真身 0 也算绿）、后是取景对了但读数键名
   对不上导致“相机 9999 格”。两条规矩已写进 §3，下一轮不会再出现假绿。
   已知限制：证明的是**几何投影**（回读相机 + 目标实坐标 + 同屏真身数），
   不是逐像素认出“这就是那只羊”。要逐像素得人工回看图，而主人不许回看。
2. 强盗袭城的触发是**最小触发器**（定时 + 间隔），纪元系统按 ADR 明确不做。
3. 野兽真身的位置是每 20 tick 一次性 `moveTo`（模拟层一 tick 是一天），视觉上是「跳一下」而不是平滑走；
   要平滑得在实体层做插值，属于表现层，本批按 ① 档接受。
4. 野兽死亡时真身是直接 `discard()`（无死亡动画）；事件日志有记录，视觉上的死亡表现留给后续批次。
5. **补种密度没在真机长局里量过**：GameTest 跑的是 200 天的短局、且用例里多数把补种关掉了。
   默认 2 头/天/物种 + 128 上限的长期手感要等第一次真机长局再标定。
6. **`/worldbox sim creatures spawn` 不带坐标时的落点不对**（实测散在棋盘四角）：命令取的是
   `source.getPosition()`，在 `execute as @a at @s` 下拿到的不是玩家位置。调试命令用着不顺手，
   但不影响模拟与 GameTest（那些都显式给坐标或直接用 `add`）。

### 一个需要主人知道的取舍：野兽表「默认惰性」

`CreatureLedger` 的默认值是不补种、不自动袭城，由 `SimHost#shell` 按 `Config` 打开（配置默认是开的，
所以**进游戏的世界里有野兽**）。这么做是因为一批既有单测直接 `new SandboxSim(...)` 推天数、
断言的是「没有野兽这一层时」的确定性基线（驻军数、粮库上限、tick 开销）：
默认就补种会让那些基线被野兽咬人改掉 —— 那不是回归，是把别的门禁的判据换掉了。
第一次接上去时确实红了 4 条（`PopulationCapTest` 两条、`SandboxSimTest.perf`、`WarBaselineUnchangedTest`），
改成默认惰性之后它们全部回到基线，而野兽能力本身一句没减（用例都显式开）。
