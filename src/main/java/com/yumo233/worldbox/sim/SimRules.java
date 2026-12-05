package com.yumo233.worldbox.sim;

/**
 * 模拟核心的全部数值规则（v0）。这里是公式，不是状态。
 *
 * <p>规则书见工单 {@code worldbox-m2-sim-core.md} §「数值规则」。想调平衡性只改这个类，
 * 别去 {@link SandboxSim} 里找魔法数字。所有常量都是 {@code static final}，编译期常量，
 * 不参与随机、不读时钟，所以同一 seed 的两次运行逐字段相同。</p>
 *
 * <p>注意：M2 的这些数字是「先跑通」的 v0，平衡性留给后续调；REPORT 里会给调整建议。</p>
 */
public final class SimRules {

    private SimRules() {
    }

    // ---------------------------------------------------------------- 粮食

    /** 每人每天产多少粮（土地肥力 1.0 时）。 */
    public static final double FOOD_PER_CAPITA = 1.0d;

    /** 每人每天吃多少粮。产出大于消耗，所以正常情况下人口会一直涨。 */
    public static final double FOOD_CONSUMPTION_PER_CAPITA = 0.8d;

    /** 新城的初始存粮 = 人口 × 这个天数，够它撑过开局。 */
    public static final int START_FOOD_DAYS = 5;

    // ---------------------------------------------------------------- 人口 / 幸福 / 科技

    /** 人口增长率：每天涨 {@code ceil(pop * 0.01 * happiness / 100)}。 */
    public static final double GROWTH_RATE = 0.01d;

    /** 饥荒时每天减 {@code max(1, pop / FAMINE_DIVISOR)}，但不会低于 1。 */
    public static final int FAMINE_DIVISOR = 50;

    // ---------------------------------------------------------------- 人口承载 / 粮库

    /**
     * 人口承载基数：粮食产出 1.0 的城最多住这么多人。
     *
     * <p>取 1200 的理由：4 级大城门槛是 {@link #TIER4_POPULATION} = 800，承载上限在门槛之上再留
     * 1.5 倍（800 × 1.5 = 1200），既保证正常经营能顺利升到 4 级、又让大城有继续成长的余地；
     * 同时 1200 × 128 城（1024 棋盘上限）≈ 15.4 万，比改前十分钟自跑的 1.98 亿小三个数量级，
     * 长跑不会再把内存和存档撑爆。</p>
     */
    public static final int CAPACITY_BASE = 1200;

    /**
     * 人口承载下限：再贫瘠的地（{@code yield} 接近 0）也至少能住 200 人。
     * 200 正好是 3 级城邦门槛 {@link #TIER3_POPULATION}，避免低产地一建城就永远卡在 2 级。
     */
    public static final int CAPACITY_MIN = 200;

    /**
     * 粮库上限：存粮最多 = 人口 × 这个天数。
     *
     * <p>改前 {@code city.food} 无上限且净结余恒为正，十分钟自跑就堆出天文数字。留 30 天口粮
     * 够撑过一场 25 天的跨图行军（默认城距 100 格、4 格/天）加战后恢复，多余存粮直接封顶，
     * 既防溢出也不改变「粮够就涨人」的手感。</p>
     */
    public static final int FOOD_STORE_MAX_DAYS = 30;

    /**
     * 超承载时每天回落超载部分的 2%。
     *
     * <p>只用来消化旧存档 / 战斗结算留下的超载存量：每天回落 2% 意味着超载部分约 35 天减半、
     * 约 7 天回落 13%，肉眼可见但不至于一夜之间把城打空。</p>
     */
    public static final double OVERCAPACITY_SHRINK = 0.02d;

    /** 粮足时幸福 +1。 */
    public static final int HAPPINESS_FOOD_GAIN = 1;

    /** 饥荒时幸福 -2。 */
    public static final int HAPPINESS_FAMINE_LOSS = -2;

    /** 有战争时幸福 -1（这里指「本方正与某国处于 WAR」。 */
    public static final int HAPPINESS_WAR_LOSS = -1;

    /** 幸福度上限 / 下限。 */
    public static final int HAPPINESS_MIN = 0;
    public static final int HAPPINESS_MAX = 100;

    /** 科技每天涨 {@code happiness / 20}（整数除法）。 */
    public static final int TECH_PER_HAPPINESS = 20;

    /** 科技达到这个值以后粮食产出 +10%。v0 只做一处体现。 */
    public static final int TECH_FOOD_THRESHOLD = 100;

    /** 科技达标后的粮食加成。 */
    public static final double TECH_FOOD_BONUS = 0.10d;

    // ---------------------------------------------------------------- 城市等级

    /** 人口 &lt; 50 → 1 级部落。 */
    public static final int TIER2_POPULATION = 50;
    /** 人口 &lt; 200 → 2 级村镇。 */
    public static final int TIER3_POPULATION = 200;
    /** 人口 &lt; 800 → 3 级城邦；≥ 800 → 4 级大城。 */
    public static final int TIER4_POPULATION = 800;

    /** 城墙数 = tier - 1（2 级 1 道、3 级 2 道、4 级 3 道），M3 拿它盖墙。 */
    public static final int MAX_WALLS = 3;

    /**
     * 每级城市的疆域半径（格）。契约 {@code territoryRadius(cityId)} 返回它；
     * 自动分城在 {@code territoryRadius * EXPAND_RADIUS_FACTOR} 内找位置。
     */
    private static final int[] TERRITORY_RADIUS = {0, 40, 60, 90, 130};

    /** 自动分城的搜索半径 = 疆域半径 × 3。 */
    public static final int EXPAND_RADIUS_FACTOR = 3;

    // ---------------------------------------------------------------- 扩张

    /** 建城允许的地面最大坡度（格）：四邻高度差必须 &lt; 3 才算平地。 */
    public static final int MAX_SLOPE_STEP = 3;

    /** 人口到多少才允许自动分城。 */
    public static final int EXPAND_MIN_POPULATION = TIER2_POPULATION;

    /** 新城拿走母城人口的百分之多少（15%）。 */
    public static final int EXPAND_SHARE_PERCENT = 15;

    /** 同一座城分城后的冷却天数。 */
    public static final int EXPAND_COOLDOWN_DAYS = 20;

    /**
     * 自动分城每几天检查一次：{@code (day + cityId) % EXPAND_CHECK_PERIOD == 0}。
     * 打散检查日 + 受 {@link #EXPAND_COOLDOWN_DAYS} 限制，避免同一天全世界的城一起爆新城。
     */
    public static final int EXPAND_CHECK_PERIOD = 5;

    /** 新城选址搜索的射线数（每圈 16 个方向）。 */
    public static final int EXPAND_DIRECTIONS = 16;

    /** 新城选址时每圈往外的步长（格）；太密会擦到母城，间距检查兜底。 */
    public static final int EXPAND_RING_STEP = 8;

    /** 每座城（含 AI）都要留的最低存粮天数，低于它就不分城。 */
    public static final int EXPAND_MIN_FOOD_DAYS = 2;

    // ---------------------------------------------------------------- 驻军 / 军队 / 战斗

    /** 驻军 = 人口 / 10（向下取整），City.troops 由模拟核心每天重算。 */
    public static final int GARRISON_PER_POPULATION = 10;

    /**
     * 军队每天走几格（默认 4）。行军天数 ≈ Chebyshev 城距 / marchSpeed，向上取整。
     * 100 格的默认城距 → 25 天；1× 速约 50 秒、4× 速约 12 秒，既有过程又不磨人。
     */
    public static final int MARCH_SPEED_DEFAULT = 4;

    /** 行军速度下限（格/天）。 */
    public static final int MARCH_SPEED_MIN = 1;

    /**
     * 行军速度上限（格/天）。取 32 是为了覆盖对局规则里的 {@code marchSpeedBlocksPerDay}
     * （1~32）整段；配置项 {@code sim.marchSpeed} 仍然只开到 16。
     */
    public static final int MARCH_SPEED_MAX = 32;

    /** 城墙防御加成：每个城墙 +30%。 */
    public static final double WALL_DEFENSE_BONUS = 0.3d;

    /** 攻击力的随机扰动幅度（±20%），用 {@code new Random(seed ^ day ^ x ^ z)} 算。 */
    public static final double COMBAT_JITTER = 0.20d;

    /** 至少这么多兵才能下攻击令（不然派 1 个人出去是送死，也容易刷小军队）。 */
    public static final int ATTACK_MIN_STRENGTH = 5;

    /**
     * 守城方每阵亡 1 个兵，城里跟着死几个百姓（人被抽去当兵、打没了，户口跟着掉）。
     * 契约 §6 的 warAndBattle 要求「败方人口减少」，战斗结算里就靠这个数落人口。
     */
    public static final int CIVILIAN_LOSS_PER_SOLDIER = 3;

    // ---------------------------------------------------------------- AI 外交 / 战争

    /** AI 外交每几天看一次世界局势。 */
    public static final int AI_DIPLOMACY_PERIOD = 5;

    /**
     * 兵力差到这个倍数（并且接壤）才会紧张。M6b 从 2.0 降到 1.4：三国开局人口 58/124/191，
     * 三城驻军 5 / 12 / 19，2.0 倍只有最强对最弱够格（19 ≥ 5 × 2），1.4 倍让中等国
     * 对最弱也够格（12 ≥ 5 × 1.4 = 7），三国之间才有更多组合能进 TENSION。
     */
    public static final double AI_TENSION_TROOP_RATIO = 1.4d;

    /** 接壤判定半径 = 两城疆域半径之和 + 这个余量（格）。 */
    public static final int AI_BORDER_MARGIN = 0;

    /** 兵力小于这个数时 AI 不主动找事。 */
    public static final int AI_ATTACK_MIN_TROOPS = 10;

    /** 进了 TENSION 之后最少几天宣战。 */
    public static final int AI_WAR_DELAY_MIN = 3;

    /** 进了 TENSION 之后最多几天宣战（实际天数 = MIN + 0..RANGE-1）。 */
    public static final int AI_WAR_DELAY_RANGE = 12;

    /** 一支 AI 军队出征一次后，这个王国多少天内不再出兵。 */
    public static final int AI_ATTACK_COOLDOWN_DAYS = 30;

    /** 每座城最多同时有多少支军队在外（防止每天派一支出门把军队表刷爆）。 */
    public static final int MAX_ARMIES_PER_CITY = 1;

    // ---------------------------------------------------------------- 速度

    /**
     * 速度档位 → 每模拟日的毫秒数（按 20 TPS 折算）。契约：
     * 0=∞（暂停，不自动推进）、1=2000ms、2=1000ms、4=500ms、8=250ms。
     *
     * <p>真正推进用的是 tick 账本（{@link com.yumo233.worldbox.sim.SandboxSim#TICKS_PER_DAY_AT_1X}）：
     * 1× 每 40 个服务端 tick 过一天，8× 每 5 个 tick 过一天。毫秒数只用于 HUD 倒计时和指令反馈，
     * 服务器掉 TPS 时时间会跟着 tick 变慢，不会凭空追帧。</p>
     */
    public static final long SPEED_PAUSED = 0L;
    public static final long SPEED_1_MILLIS = 2000L;
    public static final long SPEED_2_MILLIS = 1000L;
    public static final long SPEED_4_MILLIS = 500L;
    public static final long SPEED_8_MILLIS = 250L;

    // ---------------------------------------------------------------- 工具方法

    /**
     * 粮食产出 → 人口承载上限：{@code clamp(round(CAPACITY_BASE * yield), CAPACITY_MIN, CAPACITY_BASE * 2)}。
     *
     * <p>用整数承载值（四舍五入）而不是浮点比较，避免「刚好等于上限」时因浮点误差在
     * 涨/不涨之间抖动。{@code yield <= 0} 的荒地按 {@link #CAPACITY_MIN} 算。</p>
     */
    public static int capacityFor(double yield) {
        if (!(yield > 0.0d)) {
            return CAPACITY_MIN;
        }
        long scaled = Math.round(CAPACITY_BASE * yield);
        long max = (long) CAPACITY_BASE * 2L;
        if (scaled <= CAPACITY_MIN) {
            return CAPACITY_MIN;
        }
        return (int) Math.min(scaled, max);
    }

    /** 人口 → 城市等级。单调，边界值照工单。 */
    public static int tierForPopulation(int population) {
        if (population < TIER2_POPULATION) {
            return 1;
        }
        if (population < TIER3_POPULATION) {
            return 2;
        }
        if (population < TIER4_POPULATION) {
            return 3;
        }
        return 4;
    }

    /** 城市等级 → 疆域半径（格）。越界返回 0。 */
    public static int territoryRadiusForTier(int tier) {
        if (tier < 0 || tier >= TERRITORY_RADIUS.length) {
            return 0;
        }
        return TERRITORY_RADIUS[tier];
    }

    /** 城市等级 → 城墙道数（1 级 0 道，封顶 3）。 */
    public static int wallsForTier(int tier) {
        return Math.min(MAX_WALLS, Math.max(0, tier - 1));
    }

    /** 把幸福度夹在 0..100。 */
    public static int clampHappiness(int value) {
        if (value < HAPPINESS_MIN) {
            return HAPPINESS_MIN;
        }
        if (value > HAPPINESS_MAX) {
            return HAPPINESS_MAX;
        }
        return value;
    }

    /** 驻军数：人口 / 10，至少 0。 */
    public static int garrisonForPopulation(int population) {
        return Math.max(0, population / GARRISON_PER_POPULATION);
    }

    /** 关系表的 key：把无序的两个王国 id 压成一个 long，保证 {@code stance(a,b)==stance(b,a)}。 */
    public static long stanceKey(int polityA, int polityB) {
        int low = Math.min(polityA, polityB);
        int high = Math.max(polityA, polityB);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    /** 城名生成：确定性、纯字符串拼接，不参与任何逻辑。 */
    private static final String[] CITY_PREFIX = {
            "青石", "白泉", "黑松", "赤岩", "金沙", "霜谷", "雾港", "雷鸣",
            "绿野", "铁炉", "云杉", "白鹭", "黄沙", "铜锣", "银杉", "苍岭"
    };
    private static final String[] CITY_SUFFIX = {"城", "镇", "堡", "寨", "港", "集"};

    /** 王国名前缀 / 后缀。 */
    private static final String[] POLITY_PREFIX = {
            "赤岩", "霜谷", "黑松", "绿野", "铁炉", "云杉", "白鹭", "黄沙",
            "苍岭", "铜锣", "银杉", "青石", "雾港", "雷鸣"
    };
    private static final String[] POLITY_SUFFIX = {"王国", "联盟", "汗国", "部落"};

    /** 由 seed 和 id 派生一个固定的城名。 */
    public static String cityName(long seed, int id) {
        long h = seed * 0x9E3779B97F4A7C15L + id * 0x100000001B3L;
        String prefix = CITY_PREFIX[(int) Math.floorMod(h, CITY_PREFIX.length)];
        String suffix = CITY_SUFFIX[(int) Math.floorMod(h >>> 17, CITY_SUFFIX.length)];
        int number = (int) Math.floorMod(h >>> 40, 10);
        return number == 0 ? prefix + suffix : prefix + suffix + number;
    }

    /** 由 seed 和 id 派生一个固定的王国名。 */
    public static String polityName(long seed, int id) {
        long h = seed * 0xC2B2AE3D27D4EB4FL + id * 0x165667B19E3779F9L;
        String prefix = POLITY_PREFIX[(int) Math.floorMod(h, POLITY_PREFIX.length)];
        String suffix = POLITY_SUFFIX[(int) Math.floorMod(h >>> 21, POLITY_SUFFIX.length)];
        return prefix + suffix;
    }

    /** 由 (seed, day, x, z) 派生一个稳定的伪随机 long，战斗扰动 / 宣战天数都用它。 */
    public static long mix(long seed, long day, int x, int z) {
        long h = seed ^ (day * 0x9E3779B97F4A7C15L) ^ ((long) x * 0xC2B2AE3D27D4EB4FL)
                ^ ((long) z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    // ---------------------------------------------------------------- 三国开局

    /**
     * 三国开局的三档人口基准：58（tier2 下限 +8）/ 124（中位）/ 191（tier3 门槛 -9）。
     * 三档差得够开：抖 ±8 后最弱 50、最强 199，驻军 5 vs 19，最强/最弱兵力比 ≥ 3。
     */
    private static final int[] SETUP_THREE_POPULATION_BASE = {58, 124, 191};

    /** 三档人口各自的种子抖动幅度（±8 人）；基准 ±8 后仍严格落在 [50, 200)。 */
    private static final int SETUP_THREE_POPULATION_JITTER = 8;

    /**
     * 三国开局的三座城人口：弱 / 中 / 强三档（58 / 124 / 191），各自按种子抖 ±8 人，
     * 再按种子循环挪位到三个方位。
     *
     * <p>约束（M6b）：三个值互不相同；全部落在
     * {@code [TIER2_POPULATION, TIER3_POPULATION)} = {@code [50, 200)}；
     * 最强与最弱的兵力比 &ge; 1.5；至少一国总兵力 &ge; {@link #AI_ATTACK_MIN_TROOPS}。
     * 全程只用 {@link #mix}，同 seed 永远同一组值，不碰时钟和 {@code Math.random}。</p>
     *
     * <p>为什么只抽「中强弱」和「强弱中」两种排列，不抽「弱中强」：
     * 实测「弱中强」（弱国占 1 号落点、强国占 2 号落点）300 天一次都没紧张起来
     * （强国在左上角往东推，够不着另外两家）；另外两种 200 个种子全部打起来了。
     * 两种轮换既保住「每局强弱站的位置不一样」，又不会抽到那个死局。</p>
     */
    public static int[] setupThreePopulations(long seed) {
        int[] values = new int[SETUP_THREE_POPULATION_BASE.length];
        for (int i = 0; i < values.length; i++) {
            long h = mix(seed, 0x5E7A11L, i, 0);
            int jitter = (int) Math.floorMod(h, (long) (SETUP_THREE_POPULATION_JITTER * 2 + 1))
                    - SETUP_THREE_POPULATION_JITTER;
            values[i] = SETUP_THREE_POPULATION_BASE[i] + jitter;
        }
        // 按种子挑一个循环挪位：1 = 中强弱，2 = 强弱中。
        // 不抽「弱中强」：弱国站在 1 号落点（棋盘正中偏右）那组实测常常 300 天也打不起来。
        int rotation = 1 + (int) Math.floorMod(mix(seed, 0x5E7B22L, 0, 0), 2L);
        int[] out = new int[values.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = values[(i + rotation) % values.length];
        }
        return out;
    }
}
