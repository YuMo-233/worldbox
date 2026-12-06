# ADR 0008 · 人口用 logistic 增长 + 承载上限，粮库按 30 天封顶

> 注记（ADR 0018 之后）：人口自 ADR 0018 起是名册长度（名册里活人的个数），本节公式不变。

- 状态：已采纳 2026-12-05
- 相关：工单 `C:/Users/Administrator/.orca/bots/bot/specs/worldbox-population-cap.md`（看板 Item #74）、`GATES.md` 的 G-POP-1~6
- 上下文文件：`src/main/java/com/yumo233/worldbox/sim/SimRules.java`、`src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`
- 编号说明：仓库里 `0008` 已被 `0008-ocean-and-lod-seam.md` 占用；本文件按工单指定文件名落盘，合入时请统一改号。

## 背景

M6-9 十分钟自跑（`/worldbox setup three 12345` + `sim speed 4`，1024 棋盘）跑到第 1154 天：
98 座城、全图 198,570,061 人、单城最高 7,562,068 人。根因不是某个 bug，而是两条正反馈都没有刹车：

1. **人口纯指数**：`SandboxSim.updateCityDaily` 在 `food > 0` 时执行
   `population += ceil(population × GROWTH_RATE(0.01) × happiness/100)`，人口没有任何上限，
   `60 × 1.01^1154 ≈ 6.2M` 与实测吻合。
2. **粮库只增不减**：产出 `floor(population × 1.0 × yield)` 恒大于消耗 `floor(population × 0.8)`，
   `yield` 又恒为 1.0，于是 `city.food` 无限累积，「缺粮」这个负反馈永远不会触发。

只把人口硬砍到某个数字会带来两个问题：新建城会瞬间撞墙、曲线在墙前突然折断；
旧存档里已经几百万人的城又会在读档后表现异常。粮库不封顶则战斗/迁徙等一次性消耗
永远被无限库存吸收，经济没有压力。

## 决定

### 1. 增长改成 logistic，承载上限由地形肥力决定

`SimRules` 新增：

```java
CAPACITY_BASE = 1200;          // yield = 1.0 的城最多 1200 人
CAPACITY_MIN = 200;            // 不产粮/负肥力的城也留 200 人
FOOD_STORE_MAX_DAYS = 30;      // 粮库最多存 30 天口粮
OVERCAPACITY_SHRINK = 0.02;    // 超载部分每天回落 2%

static int capacityFor(double yield) {
    // round(CAPACITY_BASE × yield) 后夹在 [CAPACITY_MIN, CAPACITY_BASE × 2]
    // yield <= 0 或 NaN 一律返回 CAPACITY_MIN
}
```

`updateCityDaily` 的增长项乘剩余空间：

```java
double room = 1.0 - (double) population / capacity;
int gain = room <= 0 ? 0 : (int) Math.ceil(population * GROWTH_RATE * happiness / 100.0 * room);
```

人口超过承载时（多半来自旧存档或读档），每天回落的量是超载部分的 `OVERCAPACITY_SHRINK`：

```java
int over = population - capacity;
int back = Math.max(1, (int) Math.ceil(over * OVERCAPACITY_SHRINK));
population = Math.max(1, population - back);
```

它放在增长之后、tier 重算之前，所以同一个 tick 里 tier 看到的是回落后的入口。

### 2. 粮库按「人口 × 30 天」封顶

`city.food += produced - consumed` 之后：

```java
if (city.food > population * FOOD_STORE_MAX_DAYS) {
    city.food = population * FOOD_STORE_MAX_DAYS;
}
```

用的是当日更新后的人口。`food` 仍可为负，`food <= 0` 的饥荒逻辑（按 `FAMINE_DIVISOR = 50` 掉人）原样保留。

## 为什么是 1200 / 200 / 30 / 2%

- **1200**：tier4 门槛是 800，`1200 = 800 × 1.5`，给大城留出 50% 的继续增长空间，
  又让单城规模停在「城市」而不是「国家」。1024 棋盘 `maxCities() = 128`，
  全图理论上限 `128 × 1200 = 153,600`，比原来的 1.98 亿小三个数量级，也仍然是一个像样的世界。
- **200**：等于 tier3 门槛。不产粮的荒漠也能维持一个 200 人的据点，但永远长不成大城——
  地形差异第一次真正影响人口上限。
- **30 天**：一个月口粮是常见的战略缓冲，足够扛过一次战损或连续坏收成，又不至于让库存无限膨胀。
- **2%/天**：超载量约 35 天减半（`0.98^35 ≈ 0.49`）。旧存档里几百万人的城会在几百天内平滑回落到 1200，
  而不是读档当天腰斩；同时每天至少回退 1 人，不会出现「超 1 人永远卡住」。

## 代价与限制

- 前期手感略慢：60 → 800 从原来的约 260 天变成 305 天（`GROWTH_RATE` 不变，但接近承载时 room 变小）。
  仍在 G-POP-3 的 150–600 天窗口内。
- 城不再无限长大，后期地图的「人口奇观」消失；这是刻意的取舍。
- 承载上限目前只由 `yield` 决定，没有把科技、粮食库存、战争纳入。要加就在 `capacityFor` 的调用点扩展。
- 不改存档格式：capacity 是派生值，不写入 `SimStateRecord`，旧存档读入后由超载回流自然收敛。
- 没加 `sim.capacityBase` 配置项：工单标为可选，当前先固定 1200，避免多一个要维护的配置面。

## 否决的方案

- **只给人口硬 cap**：曲线在 cap 前突然折断，新建城立刻撞墙，体感差。
- **只封粮库、不封人口**：粮库封顶后净结余仍为正，人口还是指数增长，只是慢一点；治标不治本。
- **让人口随粮食库存波动（Malthus 式）**：要重做饥荒/幸福/战斗的耦合，改动面远超本工单，且容易引入振荡。
- **按城数分摊全局人口上限**：城一多每城上限就被稀释，会出现「建新城导致老城掉人」的反直觉行为。
