# Item 301：按地形分档修正经济数值（肥力 / 承载 / 幸福 / 科技）

## 改了什么（4 处，无新系统、无 ADR、无判据脚本改动）

| 文件 | 改动 | 数值依据 |
|---|---|---|
| `sim/SimRules.java` | 新增 `terrainFoodYield(int heightAboveSea)`（5 档）与 `happinessCapFor(double yield)` | 肥力只看高度图里现成的 `topSolidAt - seaLevel`，不新造噪声，全部落 0.6~1.4：0~3→1.4、4~12→1.15、13~24→1.0、25~40→0.8、>40→0.6；水列沿用 1.0 |
| `sim/SimHost.java` | `HeightmapTerrain.foodYield(x,z)` 从恒 1.0 改为读高度图 | `SimRules.terrainFoodYield(map.topSolidAt(x,z) - map.seaLevel())`，盘外取 1.0 |
| `sim/SandboxSim.java` | ① `updateCityDaily` 幸福 = `min(happinessCapFor(yield), clampHappiness(...))`；② 科技 = `min(techFoodThreshold, tech + happiness/20)` | ① 上限 `round(100*yield)` 夹 55~100（yield≤0 取 0）：1.0+ 封顶 100，0.8→80，0.6→60，再叠缺粮掉到 0。② 封顶值就是解锁 +10% 粮产的阈值（默认 100），科技从此有用途 |
| `sim/SandboxSim.java` | 新增只读 `foodYieldAt(x,z)` | 给测试/界面按所在格肥力换算承载，非新系统 |

`capacityFor` **没动**：`round(1200*yield)` 夹 200~2400 → 最高档 1.4 → 1680（正好 ≤1.4 倍基准 1200）。
`FOOD_PER_CAPITA`(1.0) / `FOOD_CONSUMPTION_PER_CAPITA`(0.8) **没动**：肥力 <0.8 的城必然净亏 → 粮库见底 → 饥荒与 `HAPPINESS_FAMINE_LOSS` 真触发；肥力 1.4 的城有富余 → 城市分化。

## 同步改掉的旧断言（按新规则换算，不是放宽）

- `test/.../WarBaselineUnchangedTest.java`：只有「科技」一列变（4 座城第 200 天都顶在 100），人口/粮食/驻军/幸福/档次/墙逐位不变（全陆地形 yield=1.0、幸福仍封顶 100）。
- `gametest/PopulationCapGameTest.java`：全图单城上限按最高肥力档 `capacityFor(1.4)`（1680）卡。
- `gametest/DiplomacyGameTest.java` G96 / G514：上缴段原写死人口 1200 / 粮 36000 / 粮 7200 / 兵 12，改成先按附庸城 `foodYieldAt` 算 `capacityFor` 再断言 20% 粮、10% 兵的比例；每天 tick 前把人口钉在承载、粮食给爆仓值让「最多存 30 天」压回，读数只由承载决定。

## 数值对照（同种子、同剧本，数字全部取自命令输出）

探针：`src/test/java/com/yumo233/worldbox/sim/EconomySnapshotProbeTest.java`（只打印不断言）。
剧本：`SIZE=256`、`SEED=301301`，5 格台地（x=32/88/144/200/244，z=128，高出海面 2/8/18/32/50 格），各建 200 人城，跑 400 天；
「改前」跑在分支 `item301-probe-before`（探针 `probeYield` 恒返回 1.0，等价于旧 `HeightmapTerrain.foodYield`），「改后」跑在 PR 分支 `item301-economy`。

### 生成命令（原样）

```
# 改前 / 改后跑的是同一个测试类，同一套命令
./gradlew test --tests "*EconomySnapshotProbeTest*"
# 云端（本机不起 JVM）：分支 dispatch 后从 build job 日志里取
gh workflow run build.yml --ref item301-probe-before
gh workflow run build.yml --ref item301-economy
jid=$(gh run view <run-id> --json jobs --jq '.jobs[]|select(.name=="build")|.databaseId')
gh api repos/YuMo-233/worldbox/actions/jobs/$jid/logs --allow-escape-sequences | grep -a 'economy-probe'
```

### 改前（run 49459231710，build job 152251874422）

五档地形在旧代码下读数完全一样（肥力恒 1.0）：

| 天 | 肥力 | 承载 | 幸福 | 科技 | 粮食 | 人口 |
|---|---|---|---|---|---|---|
| 50 | 1.00 | 1200 | 100 | 163 | 3839 | 297 |
| 200 | 1.00 | 1200 | 100 | 913 | 22410 | 747 |
| 400 | 1.00 | 1200 | 100 | 1913 | 34560 | 1152 |

### 改后（run 49459249371，build job 152251927319）

| 天 | 城 (x) | 肥力 | 承载 | 幸福 | 科技 | 粮食 | 人口 |
|---|---|---|---|---|---|---|---|
| 50 | x=32 | 1.40 | 1680 | 100 | 100 | 8925 | 305 |
| 50 | x=88 | 1.15 | 1380 | 100 | 100 | 5734 | 302 |
| 50 | x=144 | 1.00 | 1200 | 100 | 100 | 3839 | 297 |
| 50 | x=200 | 0.80 | 960 | 80 | 100 | 1326 | 289 |
| 50 | x=244 | 0.60 | 720 | 6 | 90 | -937 | 140 |
| 200 | x=32 | 1.40 | 1680 | 100 | 100 | 27900 | 930 |
| 200 | x=88 | 1.15 | 1380 | 100 | 100 | 25650 | 855 |
| 200 | x=144 | 1.00 | 1200 | 100 | 100 | 22410 | 747 |
| 200 | x=200 | 0.80 | 960 | 80 | 100 | 6570 | 589 |
| 200 | x=244 | 0.60 | 720 | 0 | 90 | -2411 | 1 |
| 400 | x=32 | 1.40 | 1680 | 100 | 100 | 47160 | 1572 |
| 400 | x=88 | 1.15 | 1380 | 100 | 100 | 39540 | 1318 |
| 400 | x=144 | 1.00 | 1200 | 100 | 100 | 34560 | 1152 |
| 400 | x=200 | 0.80 | 960 | 80 | 100 | 18856 | 901 |
| 400 | x=244 | 0.60 | 720 | 0 | 90 | -2411 | 1 |

读法：
- **肥力**：5 档 1.4 / 1.15 / 1.0 / 0.8 / 0.6，全在 0.6~1.4。
- **承载**：`capacityFor` 跟着肥力走 1680 / 1380 / 1200 / 960 / 720，最高档 = 1.4×1200。
- **幸福**：不再是全图 100 —— 肥力 0.8 的城压到 80，肥力 0.6 的城缺粮一路掉到 0（第 50 天 6，第 200 天起 0）。
- **科技**：全部封顶 100（第 50 天就到），不再像改前那样第 400 天飙到 1913；饥饿的 0.6 城停在 90。
- **粮食**：0.6 城净亏（产出 0.6/人 < 消耗 0.8/人），粮库转负、人口塌到 1、幸福 0 —— 饥荒路径真走到；1.4 城 400 天人口 1572（改前同城只有 1152），城与城拉开差距。

### G150 和平基线（全陆地形，脚本同 `WarBaselineUnchangedTest`）

改前（run 49459231710）：`pop=575 food=17250 troops=57 happiness=100 tech=913 tier=3 walls=2`，`redTroops=91 blueTroops=92`，`battles=0`。
改后（run 49459249371）：同样的 4 座城 `pop=575 food=17250 troops=57 happiness=100 tech=100 tier=3 walls=2`，`redTroops=91 blueTroops=92`，`battles=0`。
→ 只有科技一列被「封顶 100」改掉，其余逐位不变。

## 红线自查

```
$ python tools/sim_surface_report.py --repo-root .
reverse_edge_count: 0
reverse_edge_count_fqn_inclusive: 4
fqn_reference_count: 1
fqn_javadoc_reference_count: 2
```
与改动前基线一致；未碰 GodPanel / god.html / SandboxInputHandler / SandboxCameraController；无新增 sim 对外部包的 import 或 FQN。

## 云端验证（本机未起 JVM，全走 GitHub Actions）

| 分支 | commit | run | 事件 | 状态 | 结论 |
|---|---|---|---|---|---|
| `item301-probe-before`（改前读数） | `0747f2ed` | [49459231710](https://github.com/YuMo-233/worldbox/actions/runs/49459231710) | workflow_dispatch | completed | **success**（build: success、game-test: success） |
| `item301-economy`（改后读数 + PR #143） | `5d3e26ec` | [49459249371](https://github.com/YuMo-233/worldbox/actions/runs/49459249371) | pull_request | completed | **success**（build: success、game-test: success） |

原文：

```
$ gh run view 49459249371 --json status,conclusion,jobs --jq '.status+" "+(.conclusion//"")+" "+([.jobs[]|.name+":"+(.conclusion//.status)]|join(","))'
completed success build:success,game-test:success
$ gh run view 49459231710 --json status,conclusion,jobs --jq '.status+" "+(.conclusion//"")+" "+([.jobs[]|.name+":"+(.conclusion//.status)]|join(","))'
completed success build:success,game-test:success
```

game-test 两步都是 success：`GameTest sandbox.size=512`、`GameTest sandbox.size=1024`。build job 里 `gradlew test` 全绿（日志 `FAILED` 计数 0），含改后的 WarBaseline、PopulationCap、Diplomacy 用例。

PR #143 状态：`MERGEABLE CLEAN`。
