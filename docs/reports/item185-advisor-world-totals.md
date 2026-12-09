# Item 185：参谋上下文补世界合计与各国人口

一句话：`AdvisorContext` 现在给参谋一份世界合计（城 / 人 / 国）和各国人口；数字全部由 `SimSnapshot.cities()` 现算，协议与 `SimSnapshot` 未动。

## 关键数字

| 项 | 改前 | 改后 |
|---|---|---|
| 上下文总字数上限 | 1200 | 1400 |
| 世界合计行 | 无 | `世界：共 4 座城、700 人、3 个国；我占 2 座、200 人` |
| 自己行 | `我是「我方」(#1)：2 城，总兵 20，粮 100` | `我是「我方」(#1)：2 城，人口 200，总兵 20，粮 100` |
| 各国行 | `各国：#2 黄沙联盟，城 2，兵 55 和平` | `各国：#2 黄沙联盟，城 2，人 500，兵 55 和平` |

## 改了什么

- `src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java`
  - `MAX_CHARS` 1200 → 1400。
  - 第一段后新增世界合计行：城数取 `snapshot.cities().size()`，人口取各城 `population` 之和，国数取 `snapshot.polities().size()`，「我占」取自己的城数与人口。
  - 自己行加 `人口 X`（自己所有城 population 之和）。
  - 各国行加 `人 X`（按 `CityInfo.polityId` 分组求和）。
  - 超长处理从一次性硬截断改为分步收缩：先逐条砍「最近事件」里最旧的，事件全砍完仍超长再逐条砍城明细（砍掉的城仍并进「另 N 座：总人口 X 总兵 Y」折叠行），最后才 `clamp` 兜底。
  - 空快照 / 找不到自己的王国仍返回 `NOT_IN_GAME`，行为不变。
- `src/test/java/com/yumo233/worldbox/advisor/AdvisorContextTest.java`
  - 新增 4 个用例：世界城数 / 人口 = 各城之和；某国人口 = 该国各城之和；10 国 40 城上下文 ≤ 1400 字且最旧事件先被砍；城名超长时砍城明细并保留「另 N 座」折叠行。

## 测试与门禁

- G433：`./gradlew build --console=plain` → exit 0，`BUILD SUCCESSFUL`。
- G434：`./gradlew test --rerun-tasks --console=plain` → exit 0，`BUILD SUCCESSFUL in 35s`；`files=90 tests=617 failures=0 errors=0 skipped=0`。
- G435：`AdvisorContextTest.worldTotalsComeFromCities` 用 `cities.size()` 与逐城 `population` 求和断言 `世界：共 … 座城、… 人`。
- G436：`AdvisorContextTest.polityPopulationSumsThatPolitysCities` 用 `polityId == 2` 的城求和断言 `各国：#2 …，人 …`。
- G437：`AdvisorContextTest.tenPolitiesFortyCitiesStayUnderLimit` 断言 10 国 40 城的 `text.length() <= 1400`。
- G438：`git diff --name-only` 仅两个文件：`src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java`、`src/test/java/com/yumo233/worldbox/advisor/AdvisorContextTest.java`；无 `SimSnapshot.java` 改动。

## 备注

- 未改 `SimSnapshot` / 协议（版本仍 v7）。
- `AdvisorClient.detailText()` 的 `query_world` 详细版不在本单范围，未改动。
