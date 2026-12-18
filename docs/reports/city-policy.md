# worldbox 城策三选一（服务端第一批）· 交活报告

分支：`YuMo-233/city-policy`（基于 master `1d0a977`「词表：加「城策」」）
门禁文件：仓库根 `GATES.md` 已追加「城策三选一门禁（G140 ~ G149，2026-12-06）」一节，每条带实测命令与输出。

## 一、做了什么

每座城挂一个城策，三选一互斥：征兵 `muster` / 扩张 `expand`（默认）/ 守城 `defend`。
城策只是模拟里的一组权重，不是另起一套玩法；「能一键改回、不用确认」的小动作。

| 城策 | 驻军系数 | 粮食消耗系数 | 人口增长系数 | 自动分城 | 自动出兵 | 城防系数 |
|---|---|---|---|---|---|---|
| `muster` 征兵 | ×1.5 | ×1.10 | ×0.90 | 冷却 ×2（40 天） | 照常 | ×1.0 |
| `expand` 扩张 | ×1.0 | ×1.0 | ×1.0 | 照常（20 天） | 照常 | ×1.0 |
| `defend` 守城 | ×1.2 | ×0.95 | ×0.95 | 关闭（永不自动分城） | 跳过（AI 不从这里出兵） | ×1.15 |

数值与工单表完全一致，没有微调。表内冷却天数是第一批读数；实际冷却见第三节。

## 二、改动文件清单

新增：

- `src/main/java/com/yumo233/worldbox/sim/CityPolicy.java`：枚举 `MUSTER("muster","征兵")` / `EXPAND("expand","扩张")` / `DEFEND("defend","守城")`，`DEFAULT = EXPAND`，带 `id()`、`displayName()`、`fromId(String)`（trim + 转小写，未知返回 `null`）、`fromIdOrDefault(String)`、`orDefault(CityPolicy)`、`idList()`。
- `src/main/java/com/yumo233/worldbox/command/CityPolicyCommands.java`：`/worldbox city policy <城号> <muster|expand|defend>`，权限与既有 god 指令同一套（`GodPermissions.allowed` → `GodTools.DENY_MESSAGE`）。
- `src/main/java/com/yumo233/worldbox/gametest/CityPolicyGameTest.java`：G143~G147 五条 GameTest。
- `src/test/java/com/yumo233/worldbox/sim/CityPolicyTest.java`：18 条 JUnit（词表、系数、默认档位保真、驻军、分城、出兵、战斗、存档往返与 v2 兼容、指令服务层、错误分支）。

修改：

- `src/main/java/com/yumo233/worldbox/sim/City.java`：新增 `public CityPolicy policy = CityPolicy.DEFAULT;`，构造显式置默认，深拷贝构造复制 `policy`，`describe()` 末尾追加「 策<中文名>」。
- `src/main/java/com/yumo233/worldbox/sim/SimRules.java`：城策常量（`CITY_POLICY_GARRISON_MUSTER=1.5` / `..._DEFEND=1.2`、`CITY_POLICY_FOOD_MUSTER=1.10` / `..._DEFEND=0.95`、`CITY_POLICY_GROWTH_MUSTER=0.90` / `..._DEFEND=0.95`、`CITY_POLICY_DEFENSE_DEFEND=1.15`、`CITY_POLICY_MUSTER_COOLDOWN_FACTOR=2`）与查表方法 `garrisonMultiplier`、`foodConsumptionMultiplier`、`growthMultiplier`、`defenseMultiplier`、`garrisonForPopulation(int, CityPolicy)`、`allowsAutoExpand`、`allowsAutoAttack`、`expandCooldownDays`。
- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`：五处生效点（见第三节）、`setCityPolicy(int, CityPolicy)`（立刻按 tick 同公式重算驻军并扣掉在外部队占用）、`currentState/restoreState` 接政策字段。
- `src/main/java/com/yumo233/worldbox/sim/SimControl.java`：接口新增 `void setCityPolicy(int cityId, CityPolicy policy);`。
- `src/main/java/com/yumo233/worldbox/net/SimStateRecord.java`：`DATA_VERSION` 2→3，`CityRecord` 末尾加 `String policy`（保留 13 参兼容构造，`policyId()` 空值回 `expand`），encode 在 `foundedDay` 后按版本写政策词，decode 按版本读、v2 老档每城补 `expand`；版本闸门接受 2 和 3，其余拒绝。
- `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java`：根链 god 节点后挂 `.then(gated(CityPolicyCommands.node()))`。
- `GATES.md`：追加 G140 ~ G149 一节。

未碰 `client/`、`sandbox/`、`game/`、`god/`、`view/`、`far/`、`diplomacy/`。

## 三、五处生效点（按现有代码形状）

1. **驻军**：`SandboxSim.tick()` 每日重算处 `city.troops = Math.max(0, SimRules.garrisonForPopulation(city.population, city.policy) - outStrength...)`。`garrisonForPopulation(int)` 旧单参方法保留原样（纯 `pop / GARRISON_PER_POPULATION`），新双参方法在系数 ≠ 1.0 时 `Math.round(base × mult)`，`expand` 档直接走整数除，保证逐位不变。
2. **粮食 / 人口**：`updateCityDaily` 里 `consumed = (int)Math.floor(pop × FOOD_CONSUMPTION_PER_CAPITA × foodConsumptionMultiplier(policy))`；增长 `gain = (int)Math.ceil(... × growthMultiplier(policy))`。饿死分支不受影响。
3. **自动分城**：`updateExpansion` 循环体最前 `if (!SimRules.allowsAutoExpand(city.policy)) { expandRequested.remove(city.id); continue; }`（`defend` 直接跳过，玩家显式 `orderExpand` 也关）；冷却判定改用 `SimRules.expandCooldownDays(city.policy)`（`muster` 返回 `EXPAND_COOLDOWN_DAYS × 2 = 40`）。
   - 实际冷却先按城策取基础值（`expand` 为 200 天，`muster` 为 400 天），再按所属国国策修正（霸主 ×80%、守成 ×125%、其余不变），最后按难度修正（太平 ×100%、争雄 ×75%、乱世 ×50%）。各步按整数天计算；`defend` 仍不分城。
4. **自动出兵**：`updateAiArmies` 选源循环里，在 `MAX_ARMIES_PER_CITY` 检查前加 `if (!SimRules.allowsAutoAttack(c.policy)) continue;`（`defend` 城不当 AI 出兵源；玩家显式 `orderAttack` 仍允许）。
5. **城防**：`resolveBattle` 里 `defense = target.troops × (1 + WALL_DEFENSE_BONUS × walls) × defendJitter × defenderBonuses.defenseMultiplier()` 之后再乘 `SimRules.defenseMultiplier(target.policy)`——即 jitter 与联盟加成之后，顺序没打乱。

**随机数**：`SimRules.mix(seed, day, x, z)` 的所有调用点、参数顺序、消耗次数一字未动，多人联机逐位确定性保持不变。

## 四、存档 v3 与 v2 兼容

- `DATA_VERSION = 3`；新档每城在 `foundedDay` 后多写一个字符串（`muster`/`expand`/`defend`）。
- 读 v2 老档：版本闸门允许 2，城块不读政策词，每城补 `DEFAULT_CITY_POLICY = "expand"`，不报错。
- 读 v1：仍按 `UnsupportedVersionException` 拒绝（与改造前行为一致）。
- 测试证据：`CityPolicyTest` 与 G146 GameTest 都覆盖「v3 存 MUSTER → restore 后 MUSTER」「伪装 v2 档 → decode 得 expand、restore 后 EXPAND」。

## 五、指令

`/worldbox city policy <城号> <muster|expand|defend>`

- 成功：「城 #7「XX」城策改成 征兵（兵 10 → 15）」——驻军数字当场重算，顺手给玩家看变化。
- 城号不存在：「没有 7 号城（先 /worldbox sim city list 看看）」。
- 政策词错：「城策只认 muster / expand / defend，收到「xyz」」。
- 权限不足：`GodTools.DENY_MESSAGE` =「只有裁判能动这个世界」。
- 城列表：`simCityList` 用的 `City.describe()` 已带「 策扩张」，列表自动显示政策，没另加新列表指令。

## 六、门禁读数（原始数字）

| 门禁 | 实测 |
|---|---|
| G140 build | `BUILD SUCCESSFUL in 10s` |
| G140 test --rerun-tasks | `BUILD SUCCESSFUL in 14s`；聚合 `build/test-results/test/*.xml`：39 个 XML、**tests=302 skipped=0 failures=0 errors=0**（基线 284 + 本批 18） |
| G141 runGameTestServer | `All 75 required tests passed :)`（基线 70 + 本批 5）、`75 GAME TESTS COMPLETE IN 48.26 s`、`failed at` 计数 0、`BUILD SUCCESSFUL in 1m 12s`、退出码 0（日志在 `build/gametest.log`；同日首跑同样 75 条全过：45.97 s / 1m 5s） |
| G142 基线不动 | 既有 70 条 GameTest 一条断言未改；`git status` 里 gametest 只有新增文件；75 = 70 + 5 全绿 |
| G143 muster 驻军 | 100 人城：`expand=10`、`muster=15`、`defend=12`；`|15 - 10×1.5| = 0 ≤ 1`；tick 后仍 15 |
| G144 defend 不出兵 | 同局面（300 人城 36 兵、WAR、3 天）：`defend` 派 **0** 支、`expand` 派 **1** 支（对照） |
| G145 expand 基线 | 四系数均 `== 1.0`；人口 0..500 全区间 `garrisonForPopulation(pop, EXPAND) == garrisonForPopulation(pop)`；新建城默认 `EXPAND` |
| G146 存读档 | v3 restore 后 MUSTER、驻军 18；v2 伪装档 decode 得 `expand`、restore 后 EXPAND、老驻军 14 原样保留、tick 后 12；v1 被拒 |
| G147 指令往返 | 改 `muster` 回「城策改成 征兵（兵 10 → 15）」、读回 MUSTER；`999` → 「没有 999 号城」；`xyz` → 列出三个合法值；permission 0 → DENY_MESSAGE 且城策不变 |
| G148 sim 包无 MC import | `grep -rn "import net.minecraft"` 对 6 个相关文件 → 退出码 1，0 命中 |
| G149 改动范围 | 只含 `sim/`、`command/`、`net/SimStateRecord.java`、`src/test/`、`gametest/`、`GATES.md`、本报告 |

## 七、我做的判断（工单没写死的地方）

1. **`fromId` 未知 id 返回 `null`**（而不是抛异常）：指令层要拿它区分「政策词错」并给友好提示；真正的非法状态在 `SimControl.setCityPolicy` 里抛 `IllegalArgumentException`。
2. **多加了 `fromIdOrDefault` / `orDefault`**：存档和 `describe()` 里城市政策理论上可能为 `null`（老档、手搓状态），统一兜底成 `EXPAND`，避免 NPE；枚举字段本身默认 `DEFAULT`。
3. **`garrisonForPopulation(int)` 单参重载保留**：既有测试和外部调用大量使用，保留原签名并确保和 `(pop, EXPAND)` 逐位一致；双参方法系数为 1.0 时直接返回整数除结果，不走 `Math.round`。
4. **`setCityPolicy` 立刻重算驻军**：只改枚举的话，玩家改完要等第二天 tick 才看到兵数变化，指令回话「兵 10 → 15」就不成立；所以照 tick 同公式立即结算，并扣掉该城在外部队的占用（`outStrength`），防止重复计算。
5. **`defend` 连玩家显式 `orderExpand` 也关**：工单说「自动分城关闭」；我把玩家一次性 `expand` 指令也算作「分城」一并挡住（`defend` 是守城姿态），但保留了玩家显式 `orderAttack`（工单明确要求允许强攻）。若后续希望 `defend` 城仍能手动分城，改 `allowsAutoExpand` 的调用位置即可（把 `expandRequested` 的请求分支放在判断之前）。
6. **`CityPolicyCommands.apply` 返回 `Outcome` record**：指令入口和测试共用同一段逻辑，测试可以断言具体消息与前后驻军数，不用解析聊天组件。
7. **v2 老档驻军不在 restore 时重算**：`restoreState` 只恢复存档里的 `troops/tier/walls`，政策补 `expand` 后第一次 tick 才按新公式重算；这保持了「restore 不改存档数字」的既有语义（G146 测试也按此断言）。
8. **报告路径**：按仓库惯例放 `docs/reports/city-policy.md`（工单只说「报告文件」，G149 允许）。

## 八、没做的事

- 没碰 `client/` 任何文件（渲染/HUD/像素精灵/领土都不在本批）。
- 没改任何既有 GameTest 断言。
- 没动外交、联盟、对局框架。
- 没跑客户端窗口；本批全是服务端逻辑，只跑 GameTest。
- 没 push、没开 PR。
