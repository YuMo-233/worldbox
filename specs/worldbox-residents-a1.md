# 工单 · 居民个体化 A1：名册是真相

- 单号：Item 110（分期 A1）
- 设计依据：`docs/adr/0018-resident-individuals.md`、调研 `docs/reports/worldbox-units-research.md`
- 起点：`origin/master`（含 `8dec30b 合并单位实现调研`）
- 分支：`YuMo/residents-a1`，不开 PR，做完推到 origin 并报分支名
- 工作区：新开

## 一、这一期只做地基，画面不许变

做完这单，玩家在游戏里看不到任何变化：还是那些房子、那些名牌、那样打架。唯一变化是模拟里**真的有了一群人**，有名字、有编号、有出生日，人口数不再是独立变量而是「名册里活人的个数」。

这一期**不做**：渲染（纸片/实体/皮肤/盔甲）、走动、寻路、逐个体战斗。这些是 A2/A3，别顺手做。

## 二、数据模型

新增 `src/main/java/com/yumo233/worldbox/sim/Resident.java`：

- `final int id` —— 居民编号，1 起自增，世界生命周期内不复用（死人也不回收）。
- `final int cityId` —— 所属城。城破易主时整批改归属（见 §四）。
- `String name` —— 显示名，中文，确定性生成。
- `ResidentDuty duty` —— 职业枚举，A1 只有 `CITIZEN`；A3 会加 `SOLDIER` / `KING` / `LEADER`，本期就把枚举和字段留好，只允许 `CITIZEN`。
- `final long bornDay` —— 出生那天的 `sim.day()`。

新增 `src/main/java/com/yumo233/worldbox/sim/ResidentNames.java`：确定性名字生成。

- `static String name(long worldSeed, int cityId, int serial)`，纯函数、无全局状态、同样入参永远同样输出。
- 两字/三字中文名，从两张内置字符表里按哈希取，性别/种族无关（A1 不分）。
- 单测必须覆盖：同参数重复调用相同；不同 `cityId` 或 `serial` 至少 90% 不同（同城 100 个名字内允许极少数重名）。

## 三、名册放进 SandboxSim

`SandboxSim` 新增：

- `private final Int2ObjectMap<List<Resident>> residentsByCity`（或等价结构），以及 `private int nextResidentId = 1`。
- `List<Resident> residentsOf(int cityId)` —— 只读视图（返回副本或不可变包装，别把内部 list 漏出去）。
- 名册变动只有三个入口，全部集中在一个私有方法里：`addResidents(city, count)`（出生/建城）、`removeResidents(city, count, 原因)`（饥荒/超容/战死）、`transferResidents(fromCity, toCity)`（城破易主）。

**人口是名册长度**：

- `City.population` 字段保留（大量规则读它），但**只能由名册同步写**：`city.population = Math.max(1, roster.size())`。
- 现有每日结算里所有 `city.population += gain` / `-= loss` / 超容回落，全改成先算人数增减、再落到名册、最后同步 `population`。
- 唯一的底线：**名册为空时允许 `population` 为 1 但名册 0 人**（`City` 构造与旧档补齐的瞬间），同步方法负责在下一秒补出那 1 个人，别让 `population` 和名册长期不一致。
- 新增不变量，写进单测：`sim.tick()` 结束后，任意城 `city.population == residentsOf(cityId).size()`（允许最小 1 的例外只在名册为空时）。

## 四、旧存档与建城

- `SimStateRecord` 升 `DATA_VERSION = 4`，块顺序：王国 → 城 → 军队 → 外交 → **居民**（放最后）。
- 居民块：`count`（varint）+ 每条 `id, cityId, name(utf, 上限 64 字节), duty(byte), bornDay(varint)`；`MAX_RESIDENTS = 200_000`，超了整份丢弃（同现有 `MAX_CITIES` 的处理）。
- **v3 老档仍能读**：读到 v3 时按每城 `population` 用 `ResidentNames.name(seed, cityId, i)` 一次性补齐，`bornDay = day - (i % 20)`（随便但确定），读进来就和 v4 一样。
- `SandboxSim.currentState()` / `restoreState(...)` 带上居民；`restoreState` 要把 `nextResidentId` 恢复成「已用最大 id + 1」，别重启后撞 id。
- `SimSnapshot` **本期不动版本、不加字段**（A2 才下发活跃个体）。如果因为编译被迫动，只许加不改语义。

## 五、命令

`/worldbox sim` 下新增：

- `/worldbox sim residents` —— 打全局：居民总数、城数、平均每城、当前最大 id。
- `/worldbox sim residents <cityId>` —— 打该城人口、前 10 个居民「id 名字 生于第几天」，城不存在回一行拒绝文案（跟现有 `sim city list` 同一套中文文风，别用异常）。
- 挂在 `WorldBoxCommands` 的 `gated("sim")` 节点里，写法照 `sim city list`。

## 六、文档

- `CONTEXT.md` 加词条 **名册**（一座城当前活着的居民的清单；人口是它的长度；_Avoid_: 人口表、列表）。
- `docs/adr/0002-one-world-two-look.md` 里「个体全无」改成「无模拟个体；可有表现层纸片」——**只改这一句**，别动别的。
- `docs/adr/0008-population-capacity.md` 开头加一行注记：人口自 ADR 0018 起是名册长度，本节公式不变。
- 报告 `docs/reports/item110-residents-a1.md`：改了什么、不变量怎么保证、门禁读数（真实命令输出，不许编）。

## 七、门禁（GATES.md 新节，前缀 `G200`，编号 G200-1 ~ G200-8）

跑之前先 `C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd acquire --holder residents-a1 --kind headless --hold 120`（GameTest 前），完事 `release`。机器只允许一个窗口/两个 headless，拿不到就等，不许硬起。

1. **G200-1** `./gradlew build --console=plain` 成功。
2. **G200-2** `./gradlew test --no-build-cache --rerun-tasks --console=plain` 全绿（不许用 `cleanTest test`，会从缓存秒还原）。
3. **G200-3** 新增单测 `ResidentLedgerTest` 至少 6 条：名字确定性、名字差异率、出生加人、饥荒减人、`tick` 后人口 == 名册长度、存盘往返（含 `nextResidentId` 不撞）。
4. **G200-4** 存盘兼容：新写一条用例证明 **v3 字节流能读进来并且补齐名册**（造一份 v3 数据，或对 `encode` 后手工降 version 再 decode，二选一，说明白怎么造的）。
5. **G200-5** `./gradlew runGameTestServer --console=plain` 1024 档全过（跑完 `run/config/worldbox-common.toml` 还原 `size = 1024`）。
6. **G200-6** 同上 512 档全过，跑完还原。
7. **G200-7** 实机/服务端命令读数：`/worldbox sim residents` 打出总人数；`/worldbox sim city list` 里每城人口之和 == 总人数；`sim tick 10` 后再打一次，仍相等（把真实输出贴进报告）。
8. **G200-8** `/worldbox sim residents 9999`（不存在的城）回一行中文拒绝、不抛异常（贴输出）。

## 八、边界

- 不许改 `SimRules` 的数值（增长/承载/兵役全照旧），这单只换数据落点。
- 不许改客户端渲染、`SimSnapshot` 协议语义、AUI 页面。
- 不许动 `far_mesh_height_matches_terrain`、`game_place_*` 等既有用例来「让它过」；它们红了就是回归，先修自己。
- 有疑问先在报告里写清楚，别猜着改规则。
