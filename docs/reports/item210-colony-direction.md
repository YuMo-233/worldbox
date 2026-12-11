# Item 210 — 殖民落点（玩家指定扩张方向）

## 一、结论先说

本单做的是**落点式殖民（A 方案）**：玩家在沙盘上指定「下一座新城往哪儿长」，自动分城那一套触发条件
（人口 ≥ 50、冷却 20 天、每 5 天检查、城数上限、粮库门槛）**一个字没动**，只改「搜索半径内选哪一点」。

- 落点**合法** → 下一次真的分城就落在玩家点的那个点上。
- 落点**非法** → 记下拒绝原因，退回原来的自动选点。**不卡住分城。**
- 落点**用掉一次即清空**，下一次回到纯自动。
- 没有落点（含 v4 及更早的老档）→ 行为与改造前**逐位一致**。

## 二、为什么选 A（三个方案的取舍）

| 方案 | 玩家感 | 改动量 | 判定 |
|---|---|---|---|
| **A 落点式**：圈一块地，下一座新城往那边长 | 强（「是我让它长过去的」） | 最小：只在「选点」这一步加一层偏好，触发条件全不动 | **选它** |
| B 排队式：点「在这里建城」进队列，到条件派 | 中 | 要引入殖民队列、名额上限、新状态与新存档段，还得处理队列与冷却/上限的冲突 | 不做 |
| C 只给方向偏好：东/南/西/北/随机 | 最弱（玩家只输了个枚举，看不到「我点的那块地」） | 小 | 不做 |

选 A 的决定性理由：**它复用现有分城链路，把「玩家意志」只注入到「选哪一点」这一个环节**，
所以不可能破坏已经调好的节奏（人口/冷却/上限/粮库），也不会引入新的可持久化状态机。
B 的问题不在工作量，而在于它会与现有的冷却、城数上限、粮库门槛各自产生一套新规则，
本轮做不干净；C 的玩家感最弱，做了也解决不了「玩家不能指定扩张方向」的体感。

## 三、实现

### 3.1 模拟核心（`sim/SandboxSim.java`）

- 新状态 `colonyTarget`（`ColonyTarget(polityId, x, z, setDay)`，`null` = 没有落点）。
  只对**指定王国名下的城**生效，别的王国分城不受影响。
- `setColonyTarget(polityId, x, z)` / `clearColonyTarget()`：**只校验棋盘范围与王国存在**。
  地形、间距、分城半径这些判据留到「真的分城那一步」再判 —— 这样玩家点错了不会当场被拒，
  而是分城时自动退回并**把原因写进诊断读数**。
- `updateExpansion()` 里原来的 `findExpansionSite(city)` 换成 `chooseExpansionSite(city)`：
  - 有落点且属于本城王国 → 用 `colonyRejectReason()` 判一次（棋盘内 / 地形可建 / 不与已有城重叠 /
    在 `territoryRadius × EXPAND_RADIUS_FACTOR` 半径内），判过就用落点；
  - 判不过 → 记 `lastColonyReject` + 日期，再走原来的 `findExpansionSite`；
  - 真的在落点上把城立起来之后 → `colonyTarget = null`（一次性）。
  - **判据只有一份**：落点与自动选点共用 `isSiteLegal` / `tooCloseToOtherCity` / 半径公式，
    不存在「玩家一套、自动一套」的双口径。

### 3.2 存盘（`net/SimStateRecord.java`）

存档格式 **v4 → v5**，在**末尾**追加一个落点块（王国 / x / z / 设定日），读侧按 `dataVersion` 设门禁：

- v5 档：落点原样读回（归属王国不存在的按「没有落点」处理，防手改档）；
- **v2~v4 老档：没有这一段，一律「没有落点」= 维持原来的自动选点**，不报错、不整份作废。

### 3.3 指令（`command/WorldBoxCommands.java`）

```
/worldbox sim colony                     # 诊断读数：当前落点 / 上次分城是自动还是按落点 / 拒绝原因
/worldbox sim colony set <x> <z> [王国]  # 指定落点（不传王国号 = 玩家王国优先，其次第一个王国）
/worldbox sim colony clear               # 取消落点，恢复纯自动选点
```

诊断读数一行三段的样例：

```
落点：208,128（国#1，第5天设） · 上次分城：按落点 · 落点拒绝原因：无
落点：138,128（国#1，第5天设） · 上次分城：自动 · 落点拒绝原因：(138,128) 离已有城太近（要求 ≥ 60 格）（第6天，已退回自动选点）
```

## 四、本单不做的

1. **跨海殖民**：原版同岛没地就派运输船跨海。我们没有海也没有船
   （`docs/adr/0008-ocean-and-lod-seam.md` 只做了远景海面），所以这一半不做。
2. **「每超 1 村全国 -25 忠诚」的铺城制衡**：那是原版口径；我们现有的城等级 / 人口承载上限
   （`SimRules.capacityFor`）已经是一套制衡，本轮不叠加第二套。
3. **殖民者 / 家属的实体表现**：新城的人口照旧走名册 `removeResidents` + `foundCityInternal`，
   不新增「派 6~12 定居者 + 家属」的实体行为（那是居民行为层的事，与本单边界冲突）。
4. **HUD 画落点标记**：本单是逻辑活，不出图；落点只进状态与诊断读数。

## 五、边界（没越线）

只碰了 `sim/SandboxSim.java`、`net/SimStateRecord.java`、`command/WorldBoxCommands.java` 与本单新增的两个测试。
**没动** `client/ui/GOD*`、`entity/AbstractResident*`、GodPanel 与居民行为层的任何文件。
`SimRules` 的所有常量一个没改。

## 六、验证

见 `GATES.md` 本轮段 G514~G518。两处证据：

- 单测 `src/test/java/com/yumo233/worldbox/sim/ColonySiteTest.java`（12 例）；
- GameTest `src/main/java/com/yumo233/worldbox/gametest/ColonySiteGameTest.java`（3 例，
  对应 `PASS colony_target_founds_city_there` / `PASS colony_illegal_target_falls_back_to_auto` /
  `PASS colony_command_roundtrip`）。

判据阈值未动：本单不引入新的平衡常数。

### 云端实测（`build.yml` 一次 run 同时跑 512 / 1024 两档 GameTest）

```
# build job（编译 + 全部单测 + 打包；Gradle 只在失败时打印用例总数，成功时只打 BUILD SUCCESSFUL）
BUILD SUCCESSFUL in 39s
ColonySiteTest > colony_target_founds_the_city_exactly_there() PASSED
ColonySiteTest > later_expansion_after_target_used_goes_back_to_auto() PASSED
ColonySiteTest > illegal_target_too_close_falls_back_to_auto() PASSED
ColonySiteTest > illegal_target_on_water_falls_back_to_auto() PASSED
ColonySiteTest > target_outside_expansion_radius_falls_back_to_auto() PASSED
ColonySiteTest > target_for_another_polity_is_ignored() PASSED
ColonySiteTest > set_target_rejects_out_of_board_and_unknown_polity() PASSED
ColonySiteTest > clear_target_restores_pure_auto_expansion() PASSED
ColonySiteTest > fresh_sim_has_no_target_and_no_expansion_history() PASSED
ColonySiteTest > target_survives_save_and_load() PASSED
ColonySiteTest > old_save_without_colony_block_restores_as_no_target() PASSED
ColonySiteTest > reset_clears_target() PASSED

# game-test · sandbox.size=512
[worldbox-gametest] PASS colony_target_founds_city_there
[worldbox-gametest] PASS colony_illegal_target_falls_back_to_auto
[worldbox-gametest] PASS colony_command_roundtrip
========= 116 GAME TESTS COMPLETE IN 2.810 min ======================
All 116 required tests passed :)
PASS 行数：74

# game-test · sandbox.size=1024
[worldbox-gametest] PASS colony_command_roundtrip
[worldbox-gametest] PASS colony_illegal_target_falls_back_to_auto
[worldbox-gametest] PASS colony_target_founds_city_there
========= 116 GAME TESTS COMPLETE IN 7.405 min ======================
All 116 required tests passed :)
PASS 行数：74
```

`/worldbox sim colony` 的实测读数（1024 档，G516 那条用例打的）：

```
落点：无（维持自动选点） · 上次分城：还没分过城 · 落点拒绝原因：无
下一座新城落点：208,128（国#1） · 分城按原来的条件照旧触发，只改往哪长 · 用掉一次即清空
落点：208,128（国#1，第0天设） · 上次分城：还没分过城 · 落点拒绝原因：无
落点：无（维持自动选点） · 上次分城：按落点 · 落点拒绝原因：无
本来就没有落点
落点：133,128（国#1，第1天设） · 上次分城：自动 · 落点拒绝原因：(133,128) 地形不可建城（水 / 坡太陡）（第23天，已退回自动选点）
```

### 两条必验用例的实测一句话

- **落点 → 建城**：人口 200 的 3 级母城下分城令、落点钉在 (208,128)，走一天后新城正好在 (208,128)，
  `上次分城：按落点`，落点随即清空。
- **非法落点 → 退回自动**：落点离母城 10 格（< 间距 60）或落在水里，一天后照样分出一座城，
  但不在落点上，`上次分城：自动`，拒绝原因写明「太近」/「地形不可建城」，落点不被消耗。

### 一处实测已知差异（不是缺陷）

G516 那条用例在**真沙盘地形**上跑，落点 (133,128) 在真高度图上先被判「地形不可建城」，
所以拒绝原因显示的是地形而不是「太近」——地形检查排在间距检查之前，两条都在同一套判据里；
「太近」那条由单测 `illegal_target_too_close_falls_back_to_auto` 在 allLand 地形上单独锁死。

