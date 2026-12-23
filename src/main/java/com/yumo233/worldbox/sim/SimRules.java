package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.SandboxSim;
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

    // ---------------------------------------------------------------- 单局时长 / 天数口径

    /**
     * 一局多长按<b>天</b>算，不按现实分钟算：{@code 1 年 = 360 天}。
     *
     * <p>界面和机制共用这一把尺（{@code /worldbox time jump 1y} 走的是另一条既有指令口径
     * {@code TimeJump.DAYS_PER_YEAR = 365}，那条带自己的单测，不在这里统一）。</p>
     */
    public static final int DAYS_PER_YEAR = 360;

    /**
     * 1 天在 1× 速度下走多久（秒）：{@code SandboxSim.TICKS_PER_DAY_AT_1X = 40} 个 tick，
     * 每 tick 50 ms，合 2000 ms。这条是下面所有换算的唯一出处，改它等于改整局的真实长度。
     */
    public static final int SECONDS_PER_DAY_AT_1X = 2;

    /** 默认单局多少年 / 多少天：20 年 = 7200 天（1× 下 240 现实分钟，4× 下 60 分钟）。 */
    public static final int GAME_YEARS_DEFAULT = 20;
    public static final int GAME_DAYS_DEFAULT = GAME_YEARS_DEFAULT * DAYS_PER_YEAR;

    /** 单局天数取这个值表示「不限时」。 */
    public static final int GAME_DAYS_UNLIMITED = 0;

    /**
     * 这局能跑多少天，换成跑完它要花的现实分钟：{@code 现实分钟 = 天数 × 2 ÷ 速度倍率 ÷ 60}。
     *
     * <p>速度是「一单位游戏时间换多少现实时间」，所以越快一局耗的现实时间越短，天数不变。
     * 不限时（{@code days <= 0}）或速度不在有效档（0 = 暂停）时返回 0：那不是「0 分钟」，
     * 是「换算不出来」，调用方按 {@link #GAME_DAYS_UNLIMITED} 与速度自己挑文案。</p>
     */
    public static long minutesForDays(long days, int speed) {
        if (days <= 0L || speed <= 0) {
            return 0L;
        }
        return Math.round((double) days * SECONDS_PER_DAY_AT_1X / speed / 60.0d);
    }

    /** 反算：{@code 天数 = 现实分钟 × 60 × 速度倍率 ÷ 2}（与 {@link #minutesForDays} 互逆）。 */
    static long daysForMinutes(long minutes, int speed) {
        if (minutes <= 0L || speed <= 0) {
            return 0L;
        }
        return minutes * 60L * speed / SECONDS_PER_DAY_AT_1X;
    }

    /** 天数折整年（余数由调用方按天显示）。 */
    public static long yearsForDays(long days) {
        return Math.max(0L, days) / DAYS_PER_YEAR;
    }

    /** 整年折天数。 */
    static long daysForYears(long years) {
        return Math.max(0L, years) * DAYS_PER_YEAR;
    }

    // ---------------------------------------------------------------- 粮食

    /** 每人每天产多少粮（土地肥力 1.0 时）。 */
    public static final double FOOD_PER_CAPITA = 1.0d;

    /** 每人每天吃多少粮。产出大于消耗，所以正常情况下人口会一直涨。 */
    public static final double FOOD_CONSUMPTION_PER_CAPITA = 0.8d;

    /** 新城的初始存粮 = 人口 × 这个天数，够它撑过开局。 */
    public static final int START_FOOD_DAYS = 5;

    // ---------------------------------------------------------------- 人口 / 幸福 / 科技

    /**
     * 人口增长率：每天涨 {@code ceil(pop * rate * happiness / 100 * 剩余承载比例)}。
     *
     * <p>日增量是 {@code pop * rate * happiness / 100 * 剩余承载比例 * 城策系数}：满幸福、
     * 承载还剩一半的城，每天涨 {@code pop * rate * 0.5} 人。取 0.004 是按单局 7200 天重定的：
     * 一座 192 人的都城长到承载（约 1380）落在第 1150 天前后，加上分城把新城摊开，全图长到承载
     * 落在第 5000 天上下 —— 成长铺满整局。</p>
     *
     * <p><b>为什么不能每天向上取整</b>：{@code ceil} 对任何正数都得 1，于是所有城在人口 &lt; 1000 的
     * 整段里都是「每天一样涨 1 人」，开局的 3 倍兵力差被线性追平（第 152 天只剩 1.38 倍，满载只剩
     * 承载之比），三国永远够不到 {@code AI_TENSION_TROOP_RATIO}。现在把不足 1 人的零头攒进
     * {@code City#growthResidue}，攒够一天才 +1，比例就守住了。人口低于
     * {@link #EXPAND_MIN_POPULATION} 的新城例外：那是拓荒期，见
     * {@code SandboxSim#updateCityDaily}。</p>
     */
    public static final double GROWTH_RATE = 0.004d;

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

    /**
     * 科技每多少天涨 1 点（幸福满格时；不满格按比例放慢，见 {@link #techDaysPerPoint(int)}）。
     *
     * <p>改前是「每天涨 {@code happiness / 20} 点」，幸福 100 时一天 5 点，
     * {@link #TECH_FOOD_THRESHOLD} 20 天就摸到 —— 单局 7200 天里只占 0.3%。改成按天攒整数点后，
     * 满幸福 20 天 1 点、100 点共 2000 天到顶（约一局的三成），科技线才铺得开。
     * 仍然攒整数点是因为 {@code City.tech} 存盘是 int（见 {@link SimStateRecord}），
     * 按 0.05 点/天累加就得动存档格式。</p>
     */
    public static final int TECH_DAYS_PER_POINT = 20;

    /** 幸福不满格时科技慢多少：满格 20 天 1 点，幸福一半就是 40 天 1 点。 */
    public static int techDaysPerPoint(int happiness) {
        int h = Math.max(1, Math.min(HAPPINESS_MAX, happiness));
        return Math.max(1, TECH_DAYS_PER_POINT * HAPPINESS_MAX / h);
    }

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

    /**
     * 同一座城分城后的冷却天数。
     *
     * <p>单局拉到 7200 天后，分城冷却不能停在旧的 20 天（那会让全图第 575 天就塞满），
     * 但也不能按同一比例一路放大：三国开局里，两国的疆域要铺到相接才可能进入 TENSION，
     * 而兵力差大只在成长早段成立（满载后三城承载只差 1.22 倍，永远够不到 1.4 倍门槛）。
     * 保持 200 天：兵力比靠 {@link #GROWTH_RATE} 的连续增长守住（现在接触时还有 2 倍以上），
     * 不用再靠「把世界铺得更快」去赶在人口被拉平之前接壤 —— 那条路代价大收益小，还会让全图
     * 早早铺满。</p>
     */
    public static final int EXPAND_COOLDOWN_DAYS = 200;

    /**
     * 自动分城每几天检查一次：{@code (day + cityId) % EXPAND_CHECK_PERIOD == 0}。
     * 打散检查日 + 受 {@link #EXPAND_COOLDOWN_DAYS} 限制，避免同一天全世界的城一起爆新城。
     */
    public static final int EXPAND_CHECK_PERIOD = 50;

    /** 新城选址搜索的射线数（每圈 16 个方向）。 */
    public static final int EXPAND_DIRECTIONS = 16;

    /** 新城选址时每圈往外的步长（格）；太密会擦到母城，间距检查兜底。 */
    public static final int EXPAND_RING_STEP = 8;

    /** 每座城（含 AI）都要留的最低存粮天数，低于它就不分城。 */
    public static final int EXPAND_MIN_FOOD_DAYS = 2;

    // ---------------------------------------------------------------- 城策（G140 批）
    // 每座城三选一（城策），只动一组系数，不动任何公式形状。默认档 EXPAND 全是 1.0，
    // 所以改造前的七十条 GameTest 数值一个不变；另外两档才改数。

    /** 征兵：驻军系数 ×1.5。 */
    public static final double CITY_POLICY_GARRISON_MUSTER = 1.5d;
    /** 扩张：默认档，驻军系数 ×1.0。 */
    public static final double CITY_POLICY_GARRISON_EXPAND = 1.0d;
    /** 守城：驻军系数 ×1.2。 */
    public static final double CITY_POLICY_GARRISON_DEFEND = 1.2d;

    /** 征兵：粮食消耗系数 ×1.10（养兵多吃一点）。 */
    public static final double CITY_POLICY_FOOD_MUSTER = 1.10d;
    /** 扩张：默认档，粮食消耗系数 ×1.0。 */
    public static final double CITY_POLICY_FOOD_EXPAND = 1.0d;
    /** 守城：粮食消耗系数 ×0.95。 */
    public static final double CITY_POLICY_FOOD_DEFEND = 0.95d;

    /** 征兵：人口增长系数 ×0.90（人当兵去了，生得慢）。 */
    public static final double CITY_POLICY_GROWTH_MUSTER = 0.90d;
    /** 扩张：默认档，人口增长系数 ×1.0。 */
    public static final double CITY_POLICY_GROWTH_EXPAND = 1.0d;
    /** 守城：人口增长系数 ×0.95。 */
    public static final double CITY_POLICY_GROWTH_DEFEND = 0.95d;

    /** 征兵：城防系数 ×1.0。 */
    public static final double CITY_POLICY_DEFENSE_MUSTER = 1.0d;
    /** 扩张：默认档，城防系数 ×1.0。 */
    public static final double CITY_POLICY_DEFENSE_EXPAND = 1.0d;
    /** 守城：城防系数 ×1.15。 */
    public static final double CITY_POLICY_DEFENSE_DEFEND = 1.15d;

    /** 征兵档的自动分城冷却倍数（{@link #EXPAND_COOLDOWN_DAYS} 的两倍）。 */
    public static final int CITY_POLICY_MUSTER_COOLDOWN_FACTOR = 2;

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

    /** Item 373：两封急报之间至少隔这么多天，免得刷屏。 */
    public static final long STRATEGIC_ALERT_COOLDOWN_DAYS = 7L;

    /** Item 373：急报生效窗口天数（含当天），窗口内守城方城防打折。 */
    public static final int STRATEGIC_ALERT_WINDOW_DAYS = 5;

    /** Item 373：急报窗口内守城方城防系数（0.5 = 城防减半，攻方更容易破城）。 */
    public static final double STRATEGIC_ALERT_DEFENSE_FACTOR = 0.5d;

    /** Item 373：急报候选的最低价值，低于这个数不值得报。 */
    public static final int STRATEGIC_ALERT_MIN_VALUE = 40;

    /** Item 373：驻军低于这个数的城算「弱城」，值得报。 */
    public static final int STRATEGIC_ALERT_WEAK_TROOPS = 20;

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
     * 旧的开战门槛（两国总兵力比，1.4）。item 311 起 AI 宣战判定已改成
     * {@link #AI_WAR_FORCE_RATIO}（「能派出去的兵 vs 目标城实际防御」），总兵力比不再参与
     * TENSION / 宣战判定；常量保留是为旧文档与对局说明里引用到的 1.4 这个数。
     */
    public static final double AI_TENSION_TROOP_RATIO = 1.4d;

    /**
     * 开战门槛（item 311）：能派出去的兵（单城可出征兵力 × 攻方联盟伤害加成）要达到目标城
     * 实际防御（驻军 × 城墙 × 城策 × 守方联盟护甲，与 resolveBattle 同一口径、不含随机扰动）
     * 的多少倍，AI 才会把这一对王国推进 TENSION。取 1.0 = 打得过才开战；打不过就老实呆着，
     * 不再只看「两国各自凑一凑谁总兵力多」的纸面账。
     */
    public static final double AI_WAR_FORCE_RATIO = 1.0d;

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

    /**
     * AI 之间自动结盟的声望门槛。比递结盟信的 {@link #ALLIANCE_RENOWN_MIN}（60）高 20：
     * AI 结盟没有「提议 → 答复」这一步，判出来就是既成事实，所以要比玩家发信更硬的信任才给。
     * 声望每天自然涨 {@link #RENOWN_PER_DAY} 点，80 等于「开局起没打过仗、没背叛过」的最早第
     * 80 天；背叛一次扣 {@link #BETRAY_RENOWN_PENALTY}，等于毁约方要再等 20 天才有资格再结盟。
     */
    public static final int AI_ALLIANCE_RENOWN_MIN = 80;

    // ---------------------------------------------------------------- 外交：信箱 / 联盟 / 附庸

    /**
     * 宣战门槛（renown &ge; 这个数）。原版 war plot 也是 50 声望起步。
     * 多人对局没有「声望自然涨」的 UI，所以这里每天补一点（见 {@link #RENOWN_PER_DAY}），
     * 让一个新部落大约一两周后摸得到宣战门槛。
     */
    public static final int WAR_RENOWN_MIN = 50;

    /** 结盟门槛（renown &ge; 这个数）。原版 alliance plot 是 60。 */
    public static final int ALLIANCE_RENOWN_MIN = 60;

    /** 背盟 / 造反扣的声望（原版里背叛同盟也会掉名望）。 */
    public static final int BETRAY_RENOWN_PENALTY = 20;

    /**
     * 每天自然涨的声望。取 1 是为了让 0 声望的新国在第 50 天摸到宣战门槛、
     * 第 60 天摸到结盟门槛；调平衡只改这一个数。
     */
    public static final int RENOWN_PER_DAY = 1;

    /** 声望上限（renown 存盘是 int，给个天花板防溢出）。 */
    public static final int RENOWN_MAX = 100;

    /**
     * 联盟每存在多少天升一级。原版没写数值（它按在线时长给的），这里取 20 天，5 级封顶 100 天。
     *
     * <p>口径：一局是 {@link #GAME_DAYS_DEFAULT} 天（20 年），不是「60 分钟」——改前这里写
     * 「maxGameMinutes=60 ≈ 60 天」是把现实分钟当成了天数，按 1 天 = 2 秒的折算，60 分钟
     * 在 1× 下是 1800 天、4× 下是 7200 天，没有一档是 60 天。天数常量本轮不按它重定
     * （联盟升级、停战、备战、上缴这些外交窗口归外交那一条线），只把算错的标定改对。</p>
     */
    public static final int ALLIANCE_LEVEL_UP_DAYS = 20;

    /** 联盟等级上限。 */
    public static final int ALLIANCE_MAX_LEVEL = 5;

    /** 联盟共同参战门槛：一侧联盟等级 < 2 时盟友不自动跟进宣战（Item 318）。 */
    public static final int ALLY_WAR_FOLLOW_MIN_LEVEL = 2;

    /** 1 级：兵上限 +5（原版 MAX_WARRIORS 上限 +5）。 */
    public static final int ALLIANCE_WARRIOR_BONUS_1 = 5;

    /** 2 级：塔上限 +1（原版 TOWER_LIMIT +1）。 */
    public static final int ALLIANCE_TOWER_BONUS_2 = 1;

    /** 3 级：护甲 +10%（原版 ARMOR +10%）。 */
    public static final double ALLIANCE_ARMOR_BONUS_3 = 0.10d;

    /** 4 级：伤害 +10%（原版 DAMAGE +10%）。 */
    public static final double ALLIANCE_DAMAGE_BONUS_4 = 0.10d;

    /** 5 级：单位等级 +1（原版 UNIT_LEVEL +1）。 */
    public static final int ALLIANCE_UNIT_LEVEL_5 = 1;

    /**
     * 5 级联盟「单位等级 +1」在战斗里的战力折算：每级单位等级 +10% 战力。
     *
     * <p><b>原版单位等级无对应物，这里按战力折算，是我们的映射不是原版数值。</b>
     * 原版的单位等级改的是单位面板的成长，本模拟没有「单位等级」这一层，只能折算成
     * 攻守双方各乘 {@code 1 + 本常量 × unitLevel}。取 10% 是与 3 级护甲 / 4 级伤害同一量级，
     * 让玩家感觉得到、又不至于让 5 级联盟一边倒。</p>
     */
    public static final double ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS = 0.10d;

    /** 附庸每多少天上缴一次。取 30 = 一个月一缴，够频让玩家看得见、又不至于天天刷公告。 */
    public static final int VASSAL_TRIBUTE_DAYS = 30;

    /** 附庸上缴：粮食比例。 */
    public static final int VASSAL_TRIBUTE_FOOD_PERCENT = 20;

    /** 附庸上缴：兵力比例。 */
    public static final int VASSAL_TRIBUTE_TROOPS_PERCENT = 10;

    /**
     * 附庸上缴的兵「真扣」的上限：累计扣减最多吃掉当天基准驻军（人口 / 10）的 50%。
     *
     * <p>上缴扣减写进 {@code City.tributeDelta}，之后每天驻军重算都减它。没有上限的话附庸每
     * 30 天再交 10%，几轮下来驻军归零、附庸彻底丧失防务；留一半底线，让附庸被解放后还能重新
     * 长回军队（人口在长，扣减是固定数，比例会越来越小）。</p>
     */
    public static final int VASSAL_TRIBUTE_TROOPS_CAP_PERCENT = 50;

    /** 联盟名最大长度（字符，不是字节）。和状态包 {@code DiplomacyViewPayload.NAME_LIMIT} 对齐。 */
    public static final int MAX_ALLIANCE_NAME_CHARS = 24;

    /**
     * 城名最大长度（字符，不是字节）。政令级改名（Item 538）用它卡上限：
     * 存盘按字节 128 截（{@code SimStateRecord.MAX_NAME_BYTES}），16 个汉字 = 48 字节，
     * 离上限还很远，读档不会因为改名而读不出来。
     */
    public static final int MAX_CITY_NAME_CHARS = 16;

    /** 国号最大长度（字符，不是字节）。同样按 16 字卡上限，理由见 {@link #MAX_CITY_NAME_CHARS}。 */
    public static final int MAX_POLITY_NAME_CHARS = 16;

    /**
     * 要求附庸时的兵力门槛：对方总兵力必须 &le; 自己总兵力的这个倍数。
     * 取 0.5 对应工单「对方总兵力 ≤ 自己总兵力的 50%」。
     */
    public static final double VASSAL_STRENGTH_RATIO = 0.5d;

    /** 接受求和后多少天内双方不能再互相宣战（停战冷却）。取 10 天 ≈ 一旬。 */
    public static final int PEACE_COOLDOWN_DAYS = 10;

    /**
     * 备战倒计时默认天数，也就是对局规则 {@code warPrepDays} 的默认值。
     * 原版没有固定准备期（它用不公开的 plot 进度代替），多人要的是确定倒计时。
     * 对局规则里允许 3~7 天，这里是模拟层的兜底默认。
     */
    public static final int WAR_PREP_DAYS_DEFAULT = 5;

    /** 备战倒计时的下限 / 上限（和 GameRules.warPrepDays 的范围一致）。 */
    public static final int WAR_PREP_DAYS_MIN = 3;
    public static final int WAR_PREP_DAYS_MAX = 7;

    /** Item 402：隘口守关加成（乘在守方 defense 上，山道只容一队人）。 */
    public static final double PASS_DEFENSE_BONUS = 0.5d;

    /** Item 402：都城陷落时，同国其余每座城一次掉多少幸福。 */
    public static final int CAPITAL_FALL_HAPPINESS_LOSS = 15;

    /** Item 402：三档难度（太平 / 争雄 / 乱世）。0 为默认最软档，基线数值逐位不变。 */
    public static final int DIFFICULTY_SOFT = 0;
    public static final int DIFFICULTY_BALANCED = 1;
    public static final int DIFFICULTY_HARD = 2;
    public static final int DIFFICULTY_COUNT = 3;

    /**
     * 待回复的信多少天后过期（PENDING → EXPIRED）。
     * 取 30：够长，玩家不会因为几天不上线就错过求和 / 结盟请求。
     */
    public static final int MAIL_EXPIRE_DAYS = 30;

    /**
     * 玩家可见的接受 / 拒绝 / 响应窗口：按真实服务端 tick 计，与游戏速度无关（Item 312）。
     * 1800 tick @ 20 TPS = 90 秒，1× / 4× / 8× 下都是这么多秒。
     * {@link #MAIL_EXPIRE_DAYS} 只管 AI 内部节流，不再决定信件作废。
     */
    public static final int REPLY_WINDOW_TICKS = 1800;

    /** 备注最多几个字符（存盘用 {@link #MAX_NAME_BYTES} 限制字节数，这里再卡字符数防超长中文）。 */
    public static final int MAX_MAIL_NOTE_CHARS = 32;

    // ---------------------------------------------------------------- 速度

    /**
     * 速度档位 → 每模拟日的毫秒数（按 20 TPS 折算）。契约：
     * 0=∞（暂停，不自动推进）、1=2000ms、2=1000ms、4=500ms、8=250ms。
     *
     * <p>真正推进用的是 tick 账本（{@link com.yumo233.worldbox.sim.internal.SandboxSim#TICKS_PER_DAY_AT_1X}）：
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

    /** 肥力档数（5 档）：低地 / 缓坡 / 平原 / 高地 / 高山。 */
    public static final int FOOD_YIELD_TIERS = 5;

    /**
     * 地形肥力：只读「城市所在格高出海平面几格」（{@code topSolidAt - seaLevel}，高度图里现成
     * 可复算的量，不新造噪声），按高度分档，全部落在 {@code 0.6 ~ 1.4}。
     *
     * <ul>
     *   <li>0~3 格：低洼近水 → 1.4（最肥）</li>
     *   <li>4~12 格：缓坡 → 1.15</li>
     *   <li>13~24 格：基准平原 → 1.0</li>
     *   <li>25~40 格：高地 → 0.8</li>
     *   <li>&gt; 40 格：高山 → 0.6（贫瘠）</li>
     * </ul>
     *
     * <p>水列（{@code heightAboveSea < 0}）按基准 1.0：正常建城要陆地，走不到这里；只有强制建城
     * 才可能落在水列，沿用 v0 的 1.0，避免旧存档与测试凭空闹饥荒。</p>
     */
    static double terrainFoodYield(int heightAboveSea) {
        if (heightAboveSea < 0) {
            return 1.0d;
        }
        if (heightAboveSea <= 3) {
            return 1.4d;
        }
        if (heightAboveSea <= 12) {
            return 1.15d;
        }
        if (heightAboveSea <= 24) {
            return 1.0d;
        }
        if (heightAboveSea <= 40) {
            return 0.8d;
        }
        return 0.6d;
    }

    /**
     * 幸福度上限跟肥力走：{@code clamp(round(100 * yield), 55, 100)}。
     *
     * <p>肥力 1.0 及以上的地封顶 100（和改动前一致）；0.8 → 80、0.6 → 60，贫瘠地再叠缺粮往下掉，
     * 到 0。同一张图上不同城的幸福读数因此不同：地产好就顶到 100，地产差就压着。</p>
     */
    public static int happinessCapFor(double yield) {
        if (!(yield > 0.0d)) {
            return HAPPINESS_MIN;
        }
        int cap = (int) Math.round(100.0d * yield);
        if (cap < HAPPINESS_MIN) {
            return HAPPINESS_MIN;
        }
        if (cap > HAPPINESS_MAX) {
            return HAPPINESS_MAX;
        }
        return cap;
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
    static int territoryRadiusForTier(int tier) {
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

    /**
     * 当天实际驻军 = 基准驻军 + 上缴折算 − 在外行军的兵，不低于 0。
     *
     * <p>{@code tributeDelta} 是 {@code City.tributeDelta}：附庸城上缴出去、被宗主扣住的兵，
     * 负数；宗主都城收到的那部分，正数。附庸一侧会被 {@link #VASSAL_TRIBUTE_TROOPS_CAP_PERCENT}
     * 封顶，保证扣完还剩一半基准驻军。上缴扣减跟着这个公式走，所以「交出去的兵」不会第二天
     * 又被人口重算补回来。</p>
     */
    public static int garrisonWithTribute(int baseGarrison, int tributeDelta, int outStrength) {
        int capped = Math.max(tributeDelta, -(baseGarrison * VASSAL_TRIBUTE_TROOPS_CAP_PERCENT / 100));
        return Math.max(0, baseGarrison + capped - outStrength);
    }

    // ---------------------------------------------------------------- 城策查表

    /** 城策 → 驻军系数。{@code null} 当默认档。 */
    public static double garrisonMultiplier(CityPolicy policy) {
        switch (CityPolicy.orDefault(policy)) {
            case MUSTER:
                return CITY_POLICY_GARRISON_MUSTER;
            case DEFEND:
                return CITY_POLICY_GARRISON_DEFEND;
            case EXPAND:
            default:
                return CITY_POLICY_GARRISON_EXPAND;
        }
    }

    /** 城策 → 粮食消耗系数。{@code null} 当默认档。 */
    public static double foodConsumptionMultiplier(CityPolicy policy) {
        switch (CityPolicy.orDefault(policy)) {
            case MUSTER:
                return CITY_POLICY_FOOD_MUSTER;
            case DEFEND:
                return CITY_POLICY_FOOD_DEFEND;
            case EXPAND:
            default:
                return CITY_POLICY_FOOD_EXPAND;
        }
    }

    /** 城策 → 人口增长系数。{@code null} 当默认档。 */
    public static double growthMultiplier(CityPolicy policy) {
        switch (CityPolicy.orDefault(policy)) {
            case MUSTER:
                return CITY_POLICY_GROWTH_MUSTER;
            case DEFEND:
                return CITY_POLICY_GROWTH_DEFEND;
            case EXPAND:
            default:
                return CITY_POLICY_GROWTH_EXPAND;
        }
    }

    /** 城策 → 城防系数（战斗里乘在 defense 上）。{@code null} 当默认档。 */
    public static double defenseMultiplier(CityPolicy policy) {
        switch (CityPolicy.orDefault(policy)) {
            case MUSTER:
                return CITY_POLICY_DEFENSE_MUSTER;
            case DEFEND:
                return CITY_POLICY_DEFENSE_DEFEND;
            case EXPAND:
            default:
                return CITY_POLICY_DEFENSE_EXPAND;
        }
    }

    /**
     * 按城策算驻军。
     *
     * <p>默认档直接返回 {@link #garrisonForPopulation(int)} 的整数除结果，一位不差；
     * 另外两档在「先按人口地板除、再乘系数」上取整——这样系数就是字面意义的倍数。</p>
     */
    public static int garrisonForPopulation(int population, CityPolicy policy) {
        int base = garrisonForPopulation(population);
        double multiplier = garrisonMultiplier(policy);
        if (multiplier == 1.0d) {
            return base;
        }
        return Math.max(0, (int) Math.round(base * multiplier));
    }

    /** 这座城允不允许自动分城（守城档关闭）。 */
    public static boolean allowsAutoExpand(CityPolicy policy) {
        return CityPolicy.orDefault(policy) != CityPolicy.DEFEND;
    }

    /** AI 允不允许从这座城自动出兵（守城档跳过）。玩家显式下令不受这条限制。 */
    public static boolean allowsAutoAttack(CityPolicy policy) {
        return CityPolicy.orDefault(policy) != CityPolicy.DEFEND;
    }

    /** 自动分城冷却天数：征兵档放宽到两倍，其它照旧。 */
    public static int expandCooldownDays(CityPolicy policy) {
        if (CityPolicy.orDefault(policy) == CityPolicy.MUSTER) {
            return EXPAND_COOLDOWN_DAYS * CITY_POLICY_MUSTER_COOLDOWN_FACTOR;
        }
        return EXPAND_COOLDOWN_DAYS;
    }

    /** Item 402：这一格是不是隘口 —— 能建城，且横向或纵向两侧都被不可建地形夹住。 */
    public static boolean isPassTile(SimTerrain terrain, int x, int z) {
        if (terrain == null || !terrain.isSettleable(x, z)) {
            return false;
        }
        boolean blockedX = !terrain.isSettleable(x - 1, z) && !terrain.isSettleable(x + 1, z);
        boolean blockedZ = !terrain.isSettleable(x, z - 1) && !terrain.isSettleable(x, z + 1);
        return blockedX || blockedZ;
    }

    /** Item 402：难度档夹到 0..2。 */
    static int clampDifficulty(int difficulty) {
        if (difficulty < DIFFICULTY_SOFT) {
            return DIFFICULTY_SOFT;
        }
        if (difficulty > DIFFICULTY_HARD) {
            return DIFFICULTY_HARD;
        }
        return difficulty;
    }

    /** Item 402：难度对 AI 宣战兵力门槛的影响（太平 1.0 / 争雄 0.75 / 乱世 0.5）。 */
    public static double difficultyWarForceRatio(int difficulty) {
        switch (clampDifficulty(difficulty)) {
            case DIFFICULTY_BALANCED:
                return 0.75d;
            case DIFFICULTY_HARD:
                return 0.5d;
            default:
                return 1.0d;
        }
    }

    /** Item 402：难度对自动分城冷却的影响（太平 100% / 争雄 75% / 乱世 50%）。 */
    public static int difficultyExpandCooldownDays(int base, int difficulty) {
        switch (clampDifficulty(difficulty)) {
            case DIFFICULTY_BALANCED:
                return Math.max(1, base * 3 / 4);
            case DIFFICULTY_HARD:
                return Math.max(1, base / 2);
            default:
                return base;
        }
    }

    /** Item 402：难度对备战期的影响（太平照规则值 / 争雄 -1 天 / 乱世 -2 天，夹在 3~7）。 */
    public static int difficultyWarPrepDays(int base, int difficulty) {
        int prep = base;
        switch (clampDifficulty(difficulty)) {
            case DIFFICULTY_BALANCED:
                prep = base - 1;
                break;
            case DIFFICULTY_HARD:
                prep = base - 2;
                break;
            default:
                break;
        }
        return Math.max(WAR_PREP_DAYS_MIN, Math.min(WAR_PREP_DAYS_MAX, prep));
    }

    /** Item 402：国策人格对宣战门槛的影响（仁君 1.0 / 霸主 0.8 / 守成 1.25 / 外交家 1.2）。 */
    public static double doctrineWarForceRatio(String doctrine) {
        if (Polity.DOCTRINE_HEGEMON.equals(doctrine)) {
            return 0.8d;
        }
        if (Polity.DOCTRINE_GUARDIAN.equals(doctrine)) {
            return 1.25d;
        }
        if (Polity.DOCTRINE_DIPLOMAT.equals(doctrine)) {
            return 1.2d;
        }
        return 1.0d;
    }

    /** Item 402：国策人格对扩张冷却的影响（霸主 80% / 守成 125% / 其余不变）。 */
    public static int doctrineExpandCooldownDays(int base, String doctrine) {
        if (Polity.DOCTRINE_HEGEMON.equals(doctrine)) {
            return Math.max(1, base * 4 / 5);
        }
        if (Polity.DOCTRINE_GUARDIAN.equals(doctrine)) {
            return base + base / 4;
        }
        return base;
    }

    /** Item 402：国策人格对自动结盟声望门槛的影响（外交家 -20，其余不变）。 */
    public static int doctrineAllianceRenownMin(String doctrine) {
        if (Polity.DOCTRINE_DIPLOMAT.equals(doctrine)) {
            return Math.max(0, AI_ALLIANCE_RENOWN_MIN - 20);
        }
        return AI_ALLIANCE_RENOWN_MIN;
    }

    /** Item 402：国策人格的宣战措辞前缀；默认仁君返回空串，保持旧公告逐字不变。 */
    public static String doctrineWarCry(String doctrine) {
        if (Polity.DOCTRINE_HEGEMON.equals(doctrine)) {
            return "【霸主】顺我者昌；";
        }
        if (Polity.DOCTRINE_GUARDIAN.equals(doctrine)) {
            return "【守成】守土而已；";
        }
        if (Polity.DOCTRINE_DIPLOMAT.equals(doctrine)) {
            return "【外交家】兵者不得已；";
        }
        return "";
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

    // ---------------------------------------------------------------- 野兽层（ADR 0024）

    /*
     * 数值全部是我们自定的：公开材料里没有任何可用的原版数字（见 docs/reports/creatures-research.md §7），
     * 校准靠本机与云端实测。改大 / 改小的手感写在 Config 的注释里。
     */

    /** 野兽表上限（全局）。表本身一条只有几十字节，设上限只为防「无限繁殖」把表撑爆。 */
    public static final int CREATURE_ROSTER_CAP = 128;

    /** 同屏真身上限。落在主人要的「几十个以内」。 */
    public static final int CREATURE_ENTITY_CAP = 48;

    /** 真身活跃半径（格）。比居民的 96 格更小：野兽的价值是「在镜头附近看得见」。 */
    public static final double CREATURE_ENTITY_RADIUS = 64.0d;

    /** 个体决策间隔（tick）。居民是每 4 tick，野兽慢一倍够用。 */
    public static final int CREATURE_AI_PERIOD_TICKS = 8;

    /** 羊与狼每天最多补种几头（替代繁殖链的最便宜做法）。 */
    public static final int CREATURE_RESPAWN_PER_DAY = 2;

    /**
     * 野兽一次命中扣多少血。与战斗结算共用同一个数值来源（本类）：
     * 既有战斗按兵力比例结算伤亡、没有「单次命中」这个量，所以这里定一个，
     * 但走的仍是「扣到 &le; 0 即死」这一条最小路径（{@link #applyHit}），不另立结算器。
     */
    public static final float CREATURE_HIT_DAMAGE = 5.0F;

    /** 一个居民要承受多少点命中伤害才算被咬死（居民在名册里没有血条，这里只当折算口径）。 */
    public static final float RESIDENT_HIT_POINTS = 5.0F;

    /** 咬 / 砍的射程（格）。 */
    public static final double CREATURE_BITE_RANGE = 4.0d;

    /** 野兽的视野半径（格）：找猎物、找居民都看它。 */
    public static final double CREATURE_SIGHT_RADIUS = 16.0d;

    /** 驻军会出手打门口野兽的半径（格）。 */
    public static final double CREATURE_CITY_DEFENSE_RADIUS = 12.0d;

    /**
     * 速度表的「格/天」换算成实体 {@code MOVEMENT_SPEED}（格/tick）用的除数。
     *
     * <p>只给实体层算属性基准用；模拟层一个 tick 就是一天，直接按格/天走（见
     * {@code CreatureLedger#move}）。</p>
     */
    public static final double CREATURE_TICKS_PER_SECOND = 20.0d;

    /** 强盗行军的移动倍率：比游荡快，才像「打过来」。 */
    public static final double CREATURE_MARCH_SPEED_FACTOR = 8.0d;

    /** 补种撒点离城中心的距离区间（格）。 */
    public static final double CREATURE_SPAWN_RING_MIN = 16.0d;
    public static final double CREATURE_SPAWN_RING_MAX = 40.0d;

    /** 受伤到这个血量比例以下就抽「逃开」。 */
    public static final double CREATURE_FLEE_HEALTH_RATIO = 0.35d;

    /** 决策权重（同层之间比大小；层：FLEE 3 &gt; HUNT 2 &gt; IDLE/WANDER 0）。 */
    public static final double CREATURE_WEIGHT_IDLE = 0.5d;
    public static final double CREATURE_WEIGHT_WANDER = 1.0d;
    public static final double CREATURE_WEIGHT_HUNT = 2.0d;
    public static final double CREATURE_WEIGHT_FLEE = 2.0d;

    /** 第一次袭城最早在第几天。 */
    public static final int CREATURE_RAID_MIN_DAY = 30;

    /** 两次袭城之间的最小间隔（天）。 */
    public static final int CREATURE_RAID_INTERVAL_DAYS = 60;

    /** 一次袭城的强盗队规模。 */
    public static final int CREATURE_RAID_SIZE = 6;

    /** 强盗队伍在入场点周围的散布半径（格）。 */
    public static final double CREATURE_RAID_SPREAD = 4.0d;

    /** 强盗进到这个半径内就算「抵达城下」，切 ENGAGED（格）。 */
    public static final double CREATURE_RAID_ENGAGE_RADIUS = 10.0d;

    /**
     * 袭城预警提前量（天）：先报「强盗要来」，这么多天后队伍才从棋盘边缘出现。
     *
     * <p>没有这段提前量，玩家第一次知道有袭城就是强盗已经站在城下 —— 等于没预警。
     * 预警期的袭城记录停在 {@code MUSTERING}，场上一个强盗都没有。</p>
     */
    public static final int CREATURE_RAID_WARN_DAYS = 8;

    /**
     * 「被抢」的门槛：强盗剩余人数比驻军多出这么多，城就守不住（守军被清空、城被抢，不换旗）。
     *
     * <p>旧判据是「人口 &le; 1 且驻军 = 0」，而驻军每天按人口重算、名册底线永远留 1 个人，
     * 这个组合凑不到 —— 「被抢」结局因此永远不会发生。改成比人数：驻军 6 扛得住 6 个强盗，
     * 驻军 5 扛不住。</p>
     */
    public static final int CREATURE_RAID_SACK_ADVANTAGE = 1;

    /**
     * 同一条最小伤害路径：扣血，血 &le; 0 就是死。
     *
     * <p>野兽咬野兽、野兽咬居民、驻军砍野兽三处都走这一个方法，谁都不许另写一套减法。</p>
     */
    public static float applyHit(float hitPoints, float damage) {
        return Math.max(0.0F, hitPoints - Math.max(0.0F, damage));
    }

    // ---------------------------------------------------------------- Item 310 战争的回合 / 投降 / 赔款

    /**
     * 攻方累计战损达到「开战兵力」的这个百分比，就判定攻方打不动了 —— 守方胜，攻方赔款。
     *
     * <p>这条是「攻方零代价」的对症药：攻方把 {@code 1.2} 倍开战兵力送光还没拿下城，就必须收兵；
     * 以前打不掉就白打，现在打不掉要赔。</p>
     */
    public static final int WAR_ATTACKER_BREAK_PERCENT = 120;

    /** 守方累计战损达到开战兵力的这个百分比，守方投降 —— 攻方胜，守方赔款。 */
    public static final int WAR_SURRENDER_PERCENT = 150;

    /** 一场战争最长天数；打满还没分出胜负就走僵持和谈（谁都不赔），免得两国永远挂着 WAR。 */
    public static final int WAR_MAX_DAYS = 120;

    /** 单场战争最多几仗；到上限同样按僵持和谈收场（AI 反复添油也不许无限打）。 */
    public static final int WAR_MAX_BATTLES = 6;

    /** 战败赔款：败方每座城把粮食的这个百分比交给胜方都城。 */
    public static final int WAR_REPARATION_FOOD_PERCENT = 20;

    /** 战败赔款：败方每座城按当前驻军的这个百分比记「动员枯竭」兵力欠账。 */
    public static final int WAR_REPARATION_TROOP_PERCENT = 25;

    /** 战败赔款：败方每座城扣多少幸福。 */
    public static final int WAR_REPARATION_HAPPINESS_LOSS = 10;

    /** 打赢一方每座城涨多少幸福。 */
    public static final int WAR_VICTORY_HAPPINESS_GAIN = 5;

    /**
     * 战后兵力欠账每天补回「满编驻军」的百分之几（至少 1 人）。
     *
     * <p>以前是每天按人口重算直接回满，等于打仗不掉兵。现在阵亡变成欠账：一天只补 8%，
     * 掉一半兵要一周左右才回来，败方尤其明显。</p>
     */
    public static final int MANPOWER_RECOVERY_PERCENT = 8;

    /**
     * 兵力欠账最多能压掉满编驻军的百分之几。
     *
     * <p>不设上限的话，一支军队全灭会让出发城直接掉到 1 个守兵、变成别人随手可摘的空城，
     * 惩罚过头；压到一半既有实感（半个城的兵凭空没了、要慢慢长回来），又不至于把城送人。</p>
     */
    public static final int MANPOWER_DEBT_CAP_PERCENT = 50;

    // ---------------------------------------------------------------- Item 493 天灾自动调度 / 新物种

    /** 天灾自动调度默认开关：让灾害随季节 / 概率自己来（落地仍走 {@code god/DisasterService}）。 */
    public static final boolean DISASTER_AUTO_ENABLED = true;
    /** 第几天开始可能自动来灾。 */
    public static final long DISASTER_AUTO_MIN_DAY = 20L;
    /** 多久抽一次签（天）。 */
    public static final int DISASTER_AUTO_CHECK_PERIOD_DAYS = 5;
    /** 每次抽签的中签百分比（0..100）。 */
    public static final int DISASTER_AUTO_BASE_PERCENT = 20;
    /** 受灾城至少要有多少人口才参与抽签（人太少的城不挨灾，看着没意思）。 */
    public static final int DISASTER_AUTO_MIN_CITY_POP = 12;
    /** 同一座城两次受灾之间的冷却（天）。 */
    public static final long DISASTER_AUTO_COOLDOWN_DAYS = 10L;
    /** 一个日历年最多自动来几场灾。 */
    public static final int DISASTER_AUTO_MAX_PER_YEAR = 6;
    /** 蝗虫啃一口粮库的概率（每 tick、且在啃的半径内）。 */
    public static final double CREATURE_LOCUST_EAT_CHANCE = 0.35d;
    /** 蝗虫啃粮的有效半径（格）：超出这个距离就不啃了。 */
    public static final double CREATURE_LOCUST_EAT_RADIUS = 48.0d;
}
