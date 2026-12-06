# Item 110 · 居民个体化 A1：名册是真相（2026-12-06）

## 0. 一句话结论

模拟里真的有了一群人：每座城有一份名册，居民有编号、名字、职业、出生日；`city.population` 从独立变量降级成名册长度的缓存，tick 结束时两者一定相等。存档升到 v4，v3 老档读进来按人口一次性补齐名册。玩家在游戏里看不到任何变化——渲染、走动、寻路、逐个战斗都留给 A2/A3。

---

## 1. 改了什么

### 新增

| 文件 | 内容 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/sim/Resident.java` | 居民对象：`final int id`、`final int cityId`、`String name`、`ResidentDuty duty`、`final long bornDay`；`describe()` 输出 `#id 名字 生于第N天`。 |
| `src/main/java/com/yumo233/worldbox/sim/ResidentDuty.java` | 职业枚举 `CITIZEN / SOLDIER / KING / LEADER`，A1 只产生 `CITIZEN`；`fromOrdinal` 越界回落。枚举只能追加，不能插队。 |
| `src/main/java/com/yumo233/worldbox/sim/ResidentNames.java` | `static String name(long worldSeed, int cityId, int serial)`：纯函数，80 个姓 + 80 个名字字符，SplitMix64 级联哈希取字，两字/三字中文名，性别种族无关。 |
| `src/test/java/com/yumo233/worldbox/sim/ResidentLedgerTest.java` | 8 条账本单测（见 §5）。 |
| `src/main/java/com/yumo233/worldbox/gametest/ResidentCommandsGameTest.java` | G200 的命令读数用例：真跑 `/worldbox sim residents`、`sim city list`、`sim tick 10`、`sim residents 9999`，把命令吐出来的行抄进日志并断言对账。 |

### 修改

- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`
  - 新增 `Map<Integer, List<Resident>> residentsByCity` 与 `nextResidentId`；`resetToEmpty()` 一并清空。
  - 名册变动只走三个私有入口（集中在「居民名册」一节）：
    - `addResidents(cityId, count)`：出生 / 建城；
    - `removeResidents(cityId, count, reason)`：饥荒 / 超容 / 战死 / 分城迁出 / 对账，从尾部删，至少留 1 人；
    - `transferResidents(fromCityId, toCityId)`：整批换城（因 `cityId` 是 final，用同 id/名/生日/职业重建）。
    - 三者最后都调 `syncPopulation(cityId)`，把 `city.population` 写成 `max(1, 名册长度)`。
  - 所有原先直接改 `population` 的结算点改成「先算人数增减 → 落名册 → 同步」：增长、饥荒、超容回落、守方平民伤亡、分城迁出。
  - `foundCityInternal` 建完城立刻 `addResidents(id, pop)`。
  - `updateCityDaily` 开头对账：名册长度和 `city.population` 不一致时，用 `addResidents` / `removeResidents` 把名册对平（见 §3）。
  - `residentsOf(cityId)` 返回不可变视图；另有 `residentCount()`、`maxResidentId()`、`nextResidentId()`。
  - `restoreState` 增加 `restoreResidents`：v4 按记录灌名册，未知城的记录丢弃；随后按每城 `population` 补齐缺额；`nextResidentId = 已用最大 id + 1`。v3/v2 走同一段补齐逻辑。
  - `currentState()` 导出 `List<SimStateRecord.ResidentRecord>`。
- `src/main/java/com/yumo233/worldbox/net/SimStateRecord.java`
  - `DATA_VERSION = 4`，新增 `RESIDENT_VERSION = 4`、`MAX_RESIDENTS = 200_000`、居民名字上限 64 字节。
  - 块顺序：王国 → 城 → 军队 → 外交 → 居民（最后）。居民块：`count`(varint) + 每条 `id`(int)、`cityId`(int)、`name`(UTF-8, ≤64)、`duty`(byte)、`bornDay`(varlong)。count 超 `MAX_RESIDENTS` 整份丢弃。
  - 新增 `writeVarInt/readVarInt`、`writeVarLong/readVarLong` 与 64 字节上限的 `writeString/readString` 重载。
  - `summary()` 未动（既有测试逐字断言）。
- `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java`
  - `gated("sim")` 下新增 `residents` 节点（无参打全局，带 `cityId` 打单城）。
  - 全局：`第N天 · 居民N人 · 城N座 · 平均每城X人 · 最大编号#N`。
  - 单城：`城#N 名字 · 人口N · 居民N人` + 前 10 行 `#id 名字 生于第N天`；城不存在回 `没有城 #N，用 /worldbox sim city list 看现有城`，不抛异常。

### 文档

- `CONTEXT.md` 新增词条 **名册**（人口是名册的长度；_Avoid_: 人口表、列表）。
- `docs/adr/0002-one-world-two-look.md`：「个体全无」→「无模拟个体；可有表现层纸片」（只改这一句）。
- `docs/adr/0019-population-capacity.md`：开头加注记「人口自 ADR 0018 起是名册长度，本节公式不变」。

### 没动的

- `SimRules` 的数值一个没改（增长、承载、兵役、饥荒除数照旧）。
- `SimSnapshot` 版本与字段未动（A2 才下发活跃个体）。
- 客户端渲染、AUI 页面、既有 GameTest 用例（含 `far_mesh_height_matches_terrain`、`game_place_*`）都没动。

---

## 2. 人口 = 名册长度

`city.population` 仍是公开字段（大量规则读它），但语义变成缓存：

- 建城：`City` 先按 `max(1, population)` 落地，紧接着 `addResidents(id, pop)` 把名册灌满，两边相等。
- 增长：`addResidents(cityId, gain)`。
- 饥荒 / 超容：`removeResidents(cityId, loss, "饥荒" / "超容")`，至少留 1 人。
- 战死：守方平民伤亡 `removeResidents(target.id, civilianLoss, "战死")`。
- 分城迁出：`removeResidents(city.id, migrants, "分城迁出")`；新城 `foundCityInternal(..., migrants, ...)` 用同一份人数加人。
- 发号：`nextResidentId` 只增不减，死人编号不回收；读档时恢复成「已用最大 id + 1」。

---

## 3. 对账：为什么允许外部写 `population`

老代码和既有用例里仍有直接写 `city.population` 的地方（例如 `DiplomacyGameTest` 把乙城削到 20 人口来压兵力）。这一期不修改这些用例，所以把兼容做进模拟本体：

`updateCityDaily` 每天开头先对账——

- 名册比人口少：`addResidents(cityId, population - 名册长度)`；
- 名册比人口多：`removeResidents(cityId, 名册长度 - population, "对账")`（至少留 1 人）。

对完账之后，当天所有增减都落在名册上，tick 结束时 `population == residentsOf(cityId).size()`。这同时覆盖了「名册为空但人口 ≥ 1」的瞬间（City 刚构造、旧档刚补齐）。

---

## 4. 旧存档

读到 v3（以及 v2）时没有居民块，`restoreResidents` 按每城 `CityRecord.population` 一次性补齐：

- 名字：`ResidentNames.name(seed, cityId, i)`，`i` 从 0 起；
- 出生日：`max(0, day - (i % 20))`（不早于第 0 天）；
- 职业：`CITIZEN`；
- 编号：按城顺序连续发号，`nextResidentId` 收尾为「最大 id + 1」。

补齐后与 v4 档行为一致，下一次 `currentState()` 就以 v4 格式落盘。

---

## 5. 不变量与单测

`ResidentLedgerTest`（8 条）：

1. `name_is_deterministic_for_same_arguments` —— 同参数重复调用同名，长度 2 或 3。
2. `names_are_at_least_90_percent_distinct_across_city_and_serial` —— 100 个城 / 100 个序号 / 100 个种子，各自至少 90% 不同；相邻序号不同名。
3. `founding_a_city_spawns_one_resident_per_population` —— 400 人口建城 → 400 人、编号 1..400 连续、职务全是 `CITIZEN`、生日 = 建城当天、名字与 `ResidentNames` 一致；0 人口建城也落 1 人。
4. `famine_removes_residents_and_never_reuses_ids` —— 500 人饿一天减 10 人、活人编号只剩 1..490、`nextResidentId` 仍是 501；1 人的城挨饥荒仍是 1 人。
5. `every_tick_keeps_population_equal_to_roster_size` —— 3 座城连跑 30 天，每天每城 `population == 名册长度`，总人口 == 各城之和。
6. `save_round_trip_keeps_roster_and_next_id` —— 存盘往返后人数、每城名册、`nextResidentId`、最大编号一致；恢复后建新城，新编号全部大于旧最大编号且不撞。
7. `v3_stream_is_read_and_roster_is_backfilled` —— G200-4：v3 字节流能读、按人口补齐、名字/生日/职务/编号全对，补齐后 tick 10 天不变量仍成立。
8. `residents_of_is_a_copy` —— 对外只给不可变视图，改不动内部名册；不存在的城返回空表。

**v3 字节流的造法**：正常跑出一个 v4 状态，把 `dataVersion` 改成 3 再 `encode()`——编码器按版本号跳过居民块，产出的就是一份没有居民块的 v3 字节流；再 `decode()` 读回并断言 `residents` 为空，然后交给 `restoreState` 补齐。

---

## 6. 门禁读数（真实命令输出）

### G200-1 构建

```
$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 1s
7 actionable tasks: 1 executed, 6 up-to-date
```

（紧接 G200-2 之后跑，大部分任务复用上一次结果；改动前的首次构建为 `BUILD SUCCESSFUL in 11s`。）

### G200-2 单测全量重跑

```
$ ./gradlew test --no-build-cache --rerun-tasks --console=plain
BUILD SUCCESSFUL in 15s
```

319 个用例全过、0 失败（`build/test-results/test/TEST-*.xml` 合计 319，`PASSED` 319 行，`FAILED` 0 行）。

### G200-3 / G200-4

见 §5：`ResidentLedgerTest` 8 条全 PASSED，其中第 7 条就是 v3 兼容用例。

### G200-5 / G200-6 GameTest

```
$ ./gradlew runGameTestServer --console=plain   # size = 1024
========= 81 GAME TESTS COMPLETE IN 1.189 min ======================
All 81 required tests passed :)

$ # 把 run/config/worldbox-common.toml 第 19 行改成 size = 512
$ ./gradlew runGameTestServer --console=plain   # size = 512
========= 81 GAME TESTS COMPLETE IN 38.58 s ======================
All 81 required tests passed :)
```

跑完已把 `run/config/worldbox-common.toml` 还原成 `size = 1024`。两档都含新增的 `g200_resident_command_readings`（PASS），既有的 `far_mesh_height_matches_terrain`、`game_place_*`、`diplo_*` 全绿。

### G200-7 命令读数（1024 档，服务端真实输出）

```
[g200] sim residents: 第0天 · 居民60人 · 城3座 · 平均每城20.0人 · 最大编号#60
[g200] sim city list: 第0天 · 共3座城
[g200] sim city list: #1 云起城 国1 @512,512 人口20 等级1 粮100 幸福50 科技0 兵2 墙0 策扩张
[g200] sim city list: #2 黄沙堡2 国2 @612,512 人口20 等级1 粮100 幸福50 科技0 兵2 墙0 策扩张
[g200] sim city list: #3 苍岭港3 国3 @612,612 人口20 等级1 粮100 幸福50 科技0 兵2 墙0 策扩张
[g200] sim residents 1: 城#1 云起城 · 人口20 · 居民20人
[g200] sim residents 1: #1 任丹 生于第0天
[g200] sim residents 1: #2 方亮萍 生于第0天
[g200] sim residents 1: #3 安建 生于第0天
[g200] sim residents 1: #4 秦明艳 生于第0天
[g200] sim residents 1: #5 蒋静 生于第0天
[g200] sim residents 1: #6 杨刚 生于第0天
[g200] sim residents 1: #7 王博 生于第0天
[g200] sim residents 1: #8 金和秀 生于第0天
[g200] sim residents 1: #9 朱勇辉 生于第0天
[g200] sim residents 1: #10 任清 生于第0天
[g200] sim tick 10: 推进 10 天 → 第10天（城3座，军0支，耗时 0 ms）
[g200] sim residents (after tick 10): 第10天 · 居民90人 · 城3座 · 平均每城30.0人 · 最大编号#90
[g200] sim city list (after tick 10): 第10天 · 共3座城
[g200] sim city list (after tick 10): #1 云起城 国1 @512,512 人口30 等级1 粮153 幸福60 科技21 兵3 墙0 策扩张
[g200] sim city list (after tick 10): #2 黄沙堡2 国2 @612,512 人口30 等级1 粮153 幸福60 科技21 兵3 墙0 策扩张
[g200] sim city list (after tick 10): #3 苍岭港3 国3 @612,612 人口30 等级1 粮153 幸福60 科技21 兵3 墙0 策扩张
[g200] sim residents 9999: 没有城 #9999，用 /worldbox sim city list 看现有城
```

对账：tick 前 `20+20+20 = 60` == 总人数 60；tick 10 天后 `30+30+30 = 90` == 总人数 90。512 档读数相同（第 0 天 60 人 → 第 10 天 90 人）。

### G200-8 不存在的城

```
[g200] sim residents 9999: 没有城 #9999，用 /worldbox sim city list 看现有城
```

只回一行中文，不抛异常（用例断言了「恰好一行」且包含指路文案）。

---

## 7. 需要说明的两点

1. **`transferResidents` 当前没有 tick 内的调用点。** `captureCity` 是城对象原地换 `polityId`，城 id 不变，居民不需要换城。这个方法按 ADR 0018 的「城破易主时整批改归属」先实现并编译保留，A2/A3 引入真正的城间迁移时直接接上；本期由单测和代码审阅保证形状正确，不伪造调用点。
2. **名册是真相，但不是唯一写入口。** 为了让既有玩法代码与既有测试里直接写 `city.population` 的地方继续能工作，`updateCityDaily` 开头做一次对账（§3）。这不是绕过名册，而是把外部写入在当天落成真实人口增减；tick 结束时仍严格满足 `population == 名册长度`。

---

## 8. 后续（A2 / A3，不在本期）

- A2：`SimSnapshot` 下发活跃个体、纸片渲染、镜头分层。
- A3：`SOLDIER / KING / LEADER` 职业落地、逐个体战斗、走动与寻路。
