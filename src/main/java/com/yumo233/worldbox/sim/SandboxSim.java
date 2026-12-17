package com.yumo233.worldbox.sim;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 沙盘模拟核心（M2）。纯 Java，一行 {@code net.minecraft} 都不 import，单元测试直接 new。
 *
 * <p>契约见 {@code specs/worldbox-sim-api.md}。这个类实现的规则：时间流逝、粮食、人口增长、
 * 幸福、科技、城市升级、自动分城、驻军、出兵、行军、战斗结算、城池易主、AI 外交与宣战。</p>
 *
 * <h2>线程</h2>
 * <p>所有写操作只在服务端主线程发生（{@code ServerTickEvent.Post} 里调 {@link #tick()}，
 * 指令线程也是主线程）。别的线程要读，先 {@link #snapshot()}。</p>
 *
 * <h2>确定性</h2>
 * <p>同 seed + 同指令 + 同 tick 数 → 状态逐字段相同。为此：</p>
 * <ul>
 *   <li>不用无种子的全局随机源，随机数一律 {@code new Random(mix(seed, day, x, z))}；</li>
 *   <li>不读系统时钟做决策（时钟只用于 {@link #nextTickInMillis()} 的倒计时显示）；</li>
 *   <li>所有集合都是 {@link LinkedHashMap}，遍历顺序 = 插入顺序 = id 升序。</li>
 * </ul>
 *
 * <h2>性能</h2>
 * <p>64 城 8 军队 1000 tick 的平均 {@code tick()} 见 {@code SandboxSimTest#perf}。设计上每天
 * 只做「遍历城 × 常数次算术 + 遍历军队 × 常数次算术」，不分配大对象。</p>
 */
public final class SandboxSim implements SimView, SimControl {

    // ---------------------------------------------------------------- 不可变配置

    private final long seed;
    private final int size;
    private final SimTerrain terrain;

    // ---------------------------------------------------------------- 状态

    private long day;
    private int speed;

    /**
     * 速度节拍器账本：攒够 {@link #TICKS_PER_DAY_AT_1X} 就推一天。
     * 每次服务端 tick 由 {@link #pollAdvance()} 加 {@link #speed}，与墙钟无关 ——
     * 服务器掉 TPS 时时间跟着慢，不会一口气追好几天的帧。换速度档时清零，避免旧档的零头串味。
     */
    private int advanceUnits;

    /** 还没补完的跳跃天数（{@code /worldbox time jump} 大跳排队用）。不进存档：重开一局就作废。 */
    private int pendingJumpDays;

    /** 城：插入顺序 = id 升序，遍历即确定性。key 是城 id。 */
    private final Map<Integer, City> cities = new LinkedHashMap<>();

    /** 军队：同上。 */
    private final Map<Integer, Army> armies = new LinkedHashMap<>();

    /** 王国：同上。 */
    private final Map<Integer, Polity> polities = new LinkedHashMap<>();

    /** 关系表：key = {@link SimRules#stanceKey(int, int)}。 */
    private final Map<Long, Stance> stances = new LinkedHashMap<>();

    /** 进入 TENSION 的那一天，用来算几天后宣战。 */
    private final Map<Long, Long> tensionSince = new LinkedHashMap<>();

    /** 进 TENSION 时抽好的宣战延迟天数（确定性，抽一次就定死）。 */
    private final Map<Long, Integer> warDelay = new LinkedHashMap<>();

    /**
     * 战后兵力欠账：城 id → 还没补回来的兵数（Item 310）。
     *
     * <p>阵亡不再是「第二天人口重算顺手补满」，而是记一笔欠账，每天只补回
     * {@link SimRules#MANPOWER_RECOVERY_PERCENT}%。不存盘（本单不动存档格式）：读档按已恢复处理。</p>
     */
    private final Map<Integer, Integer> manpowerDebt = new LinkedHashMap<>();

    /**
     * 战争进程账：{@link SimRules#stanceKey} → {@link WarState}（Item 310）。
     *
     * <p>一场仗打完不再无条件停战，要看这账本有没有打到「征服 / 守方投降 / 攻方打不动 / 僵持」。
     * 结束之后留着（停战期内可查结局），停战到期或灭国时清掉。不存盘。</p>
     */
    private final Map<Long, WarState> warStates = new LinkedHashMap<>();

    /**
     * 事件日志（item 97）：最近 {@link EventLog#MAX_EVENTS} 条，同步给客户端看。
     * 只在主线程写；别的线程先 {@link #snapshot()}。
     */
    private final EventLog events = new EventLog();

    /** 外交台账（item 99）：同盟 + 停战冷却。 */
    private final DiplomacyOffice diplomacy = new DiplomacyOffice();

    /** 是否允许 AI 向玩家王国宣战（默认 true；false = ADR 0020 v1 的硬关）。 */
    private boolean aiCanDeclareWarOnPlayer = true;

    /**
     * 结盟读数落日志的出口。默认空实现——纯 Java 单测里没人注入，一行都不打；
     * MC 侧的 {@code SimHost} 会把它接到 {@code LOGGER} 上。
     */
    private java.util.function.Consumer<String> allianceLog = line -> { };

    /**
     * 待结算的灭国：政体 id → {@code {凶手政体 id, x, z}}。
     * 攻城发生在 {@link #updateArmies()} 的遍历里，不能当场删集合，攒到这里统一处理。
     */
    private final Map<Integer, int[]> pendingEliminations = new LinkedHashMap<>();

    /**
     * item 302：这一局的终局，{@code null} = 还没打完。产生后不再变（冻结），随存档落盘。
     */
    private SimEnding ending;

    /**
     * item 302：5 条成就的解锁状态，顺序固定见 {@link SimAchievement#IDS}。
     * 只记第一次解锁，之后条件不成立也不回退。
     */
    private final SimAchievement[] achievements = newAchievements();

    /**
     * 对局的天数上限（item 302 的 TIME_UP 判定）；{@code 0} = 不限。
     *
     * <p>这是<b>规则</b>不是状态，不进存档：{@code SimHost} 每次推进前从
     * {@code SimRuleSet#maxGameDays()} 现读灌进来（和备战天数一个套路），
     * 纯 Java 单测自己 {@link #setMaxGameDays(int)}。</p>
     */
    private int maxGameDays = SimRules.GAME_DAYS_UNLIMITED;

    /** 每座城上次分城是哪天，用来算冷却。 */
    private final Map<Integer, Long> lastExpandDay = new LinkedHashMap<>();

    /** 每个王国上次出兵是哪天。 */
    private final Map<Integer, Long> lastAttackDay = new LinkedHashMap<>();

    /** 被 {@link #orderExpand(int)} 点过名的城，优先在下次检查日分城。 */
    private final Set<Integer> expandRequested = new java.util.LinkedHashSet<>();

    /**
     * 玩家指定的「下一座新城落点」（item 210，A 落点式）。{@code null} = 没指定，走原来的自动选点。
     *
     * <p>只改「往哪长」，不动自动分城的任何触发条件（人口门槛 / 冷却 / 检查周期 / 城数上限）。
     * 落点只对 {@code polityId} 名下的城生效；被真的用掉一次后清空（一次性）。</p>
     */
    private ColonyTarget colonyTarget;

    /** 上一次真的把城分出去时，落点是玩家点的那一个还是自动找的。诊断读数用，不进存档。 */
    private ColonyChoice lastExpansionChoice = ColonyChoice.NONE;

    /** 上一次落点被拒的原因（人话）。没被拒过 / 已经成功用掉过 = 空串。诊断读数用，不进存档。 */
    private String lastColonyReject = "";

    /** 上一次落点被拒是第几天（0 = 没被拒过）。诊断读数用，不进存档。 */
    private long lastColonyRejectDay;

    /**
     * 一次分城选址的结果：坐标 + 这一点是怎么选出来的。
     *
     * <p>{@code site} 沿用 {@code {x, z}} 二元数组，和 {@link #findExpansionSite(City)} 同一个形状。</p>
     */
    private record SiteChoice(int[] site, ColonyChoice source) {
    }

    /** 积累的生长事件，{@link #drainGrowth()} 取走即清。 */
    private final List<CityGrowth> growthQueue = new ArrayList<>();

    /** 积累的战斗结果，{@link #drainBattles()} 取走即清。 */
    private final List<Battle> battleQueue = new ArrayList<>();

    /**
     * 战斗历史（最近 {@link #BATTLE_HISTORY_LIMIT} 场），只读调试用。
     * 和 {@link #battleQueue} 互不影响：队列是「待消费」，历史是「留个底」，调试指令抄日志用。
     */
    private final List<Battle> battleHistory = new ArrayList<>();

    /** 从开局到现在一共打过多少场（不受历史截断影响）。 */
    private int battleTotal = 0;

    private int nextCityId = 1;
    private int nextArmyId = 1;
    private int nextPolityId = 1;

    /**
     * 居民名册：城 id → 该城活着的居民（插入顺序 = 出生顺序）。
     *
     * <p>这是人口的<b>真身</b>：{@link City#population} 只是名册长度的缓存，只能由
     * {@link #syncPopulation(int)} 写。名册变动只有三个入口 —— {@link #addResidents}、
     * {@link #removeResidents}、{@link #transferResidents}。</p>
     */
    private final Map<Integer, List<Resident>> residentsByCity = new LinkedHashMap<>();

    /** 下一个居民编号。1 起自增，世界生命周期内不复用（死人也不回收）。 */
    private int nextResidentId = 1;

    /**
     * 野兽表（ADR 0024）：羊 / 狼 / 袭城强盗共用一张表，由模拟层独家持有。
     *
     * <p>它<b>不是</b>名册的一部分：野兽不进 {@code residentsByCity}、不进
     * {@link City#population}、不参与任何外交与战争规则。编号空间也与居民分开
     * （{@link CreatureLedger#nextId()} 独立自增）。</p>
     */
    private final CreatureLedger creatures = new CreatureLedger();

    /** 野兽层的 tick 序号，用来算「每 N tick 决策一次」。不落盘：读档后从 0 重数不影响结果。 */
    private long creatureTicks = 0L;

    /** 新城间距（格），默认 {@link #DEFAULT_SETTLE_MIN_DISTANCE}。 */
    private int settleMinDistance = DEFAULT_SETTLE_MIN_DISTANCE;

    /**
     * 军队每天走几格，默认 {@link SimRules#MARCH_SPEED_DEFAULT}（4）。
     * {@code SimHost} 会用 {@code Config.SIM_MARCH_SPEED} 覆盖它。
     */
    private int marchSpeed = SimRules.MARCH_SPEED_DEFAULT;

    /**
     * 粮食 +10% 的科技阈值。默认取 {@link SimRules#TECH_FOOD_THRESHOLD}，
     * {@code SimHost} 会用 {@code Config.SIM_TECH_FOOD_THRESHOLD} 覆盖它。
     */
    private int techFoodThreshold = SimRules.TECH_FOOD_THRESHOLD;

    /** 玩家王国 id，0 表示还没定。AI 之间才会自动宣战，玩家王国默认不被打。 */
    private int playerPolityId;

    /**
     * 每个玩家 UUID 名下的王国 id（Item 65 只加字段，不参与任何模拟决策）。
     * 名牌要按玩家 UUID 拉皮肤，多人时各自有各自的国，不能只有 {@link #playerPolityId} 一个。
     */
    private final Map<String, Integer> playerPolities = new LinkedHashMap<>();

    /** 上一次自动推进的系统时刻（毫秒），只给界面倒计时用，不参与任何决策。 */
    private long lastAdvanceMillis = System.currentTimeMillis();

    /** 契约里的默认新城间距。配置项 {@code sim.settleMinDistance} 的默认值也用它。 */
    public static final int DEFAULT_SETTLE_MIN_DISTANCE = 100;

    /**
     * 模拟层允许的新城间距范围。比配置项（{@code sim.settleMinDistance}，20~500）宽，
     * 是为了让对局规则里的 {@code settleMinDistance}（16~512）整段都能热生效。
     */
    public static final int MIN_SETTLE_DISTANCE = 16;
    public static final int MAX_SETTLE_DISTANCE = 512;

    /** 战斗历史保留多少场（只影响调试打印，不影响模拟结果）。 */
    public static final int BATTLE_HISTORY_LIMIT = 64;

    /**
     * 1× 速度下过一个模拟日要攒多少个服务端 tick。20 TPS × 2 秒 = 40。
     *
     * <p>速度 N 每天攒 N 个单位，所以 2× = 20 tick、4× = 10 tick、8× = 5 tick 过一天；
     * 同样 N 个 tick，8× 推进的模拟日数正好是 1× 的 8 倍。改这个常数等于整体改节奏。</p>
     */
    public static final int TICKS_PER_DAY_AT_1X = 40;

    // ---------------------------------------------------------------- 构造

    /**
     * 契约构造：到处都能建城的平地（测试与调试用）。
     *
     * @param seed 世界 seed，同 seed 必须得到同一套结果
     * @param size 沙盘边长（格）
     */
    public SandboxSim(long seed, int size) {
        this(seed, size, SimTerrain.allLand());
    }

    /**
     * 带地形依赖的构造。真实地形由 {@code SimHost} 从 {@code SandboxHeightmap} 派生，
     * 测试里给 {@link SimTerrain#allLand()} 或自定义假地形。
     */
    public SandboxSim(long seed, int size, SimTerrain terrain) {
        if (size <= 0) {
            throw new IllegalArgumentException("沙盘边长必须 > 0，收到 " + size);
        }
        this.seed = seed;
        this.size = size;
        this.terrain = terrain == null ? SimTerrain.allLand() : terrain;
        this.speed = 0;
        this.day = 0L;
        this.playerPolityId = 0;
    }

    /** 某格的地形肥力（{@link SimTerrain#foodYield} 的只读视图）：承载上限与 HUD 都按它换算。 */
    public double foodYieldAt(int x, int z) {
        return terrain.foodYield(x, z);
    }

    // ---------------------------------------------------------------- SimView

    @Override
    public long day() {
        return day;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public int speed() {
        return speed;
    }

    @Override
    public Collection<City> cities() {
        return Collections.unmodifiableCollection(cities.values());
    }

    @Override
    public Collection<Army> armies() {
        return Collections.unmodifiableCollection(armies.values());
    }

    @Override
    public Collection<Polity> polities() {
        return Collections.unmodifiableCollection(polities.values());
    }

    @Override
    public City city(int cityId) {
        return cities.get(cityId);
    }

    @Override
    public Army army(int armyId) {
        return armies.get(armyId);
    }

    @Override
    public Polity polity(int polityId) {
        return polities.get(polityId);
    }

    @Override
    public Stance stance(int polityA, int polityB) {
        if (polityA == polityB) {
            return Stance.ALLIANCE;
        }
        if (!polities.containsKey(polityA) || !polities.containsKey(polityB)) {
            return Stance.PEACE;
        }
        Stance s = stances.get(SimRules.stanceKey(polityA, polityB));
        return s == null ? Stance.PEACE : s;
    }

    /**
     * item 104：当前处于 {@link Stance#WAR} 的王国对，按 (a,b) 升序。
     *
     * <p>直接遍历外交表，不搞 {@code polities × polities} 的两两查询 —— 1024 个王国时那是百万次。</p>
     */
    @Override
    public List<War> wars() {
        return warsOf(stances);
    }

    /** 从一个「关系键 → 关系」的表里挑出所有 WAR 对（快照对象与本体共用）。 */
    static List<War> warsOf(Map<Long, Stance> table) {
        List<War> wars = new ArrayList<>();
        for (Map.Entry<Long, Stance> entry : table.entrySet()) {
            if (entry.getValue() != Stance.WAR) {
                continue;
            }
            long key = entry.getKey();
            int low = (int) (key >>> 32);
            int high = (int) (key & 0xFFFFFFFFL);
            wars.add(new War(low, high));
        }
        wars.sort((left, right) -> left.polityA() != right.polityA()
                ? Integer.compare(left.polityA(), right.polityA())
                : Integer.compare(left.polityB(), right.polityB()));
        return List.copyOf(wars);
    }

    @Override
    public int territoryRadius(int cityId) {
        City city = cities.get(cityId);
        return city == null ? 0 : city.territoryRadius();
    }

    @Override
    public long nextTickInMillis() {
        long period = speedPeriodMillis(speed);
        if (period == SimRules.SPEED_PAUSED) {
            return Long.MAX_VALUE;
        }
        long remaining = period - (System.currentTimeMillis() - lastAdvanceMillis);
        return Math.max(0L, remaining);
    }

    /**
     * 整份状态的深拷贝。深拷贝之后的集合是新的 {@link LinkedHashMap}，
     * 主线程继续改原来的对象也不会影响它。
     */
    @Override
    public SimView snapshot() {
        return new Snap(this);
    }

    // M6：三个 id 计数器要能被存档写出去（契约 §四.1 允许 SimView 加这类只读探针）

    @Override
    public int nextCityId() {
        return nextCityId;
    }

    @Override
    public int nextArmyId() {
        return nextArmyId;
    }

    @Override
    public int nextPolityId() {
        return nextPolityId;
    }

    // ---------------------------------------------------------------- item 97/98 只读探针

    /** 最近 {@code n} 条事件，按时间正序（最早的在最前）。 */
    @Override
    public List<SimEvent> recentEvents(int n) {
        return events.recent(n);
    }

    /** 从开局到现在一共产生过多少条事件（含已被环形缓冲挤掉的）。 */
    @Override
    public long eventCount() {
        return events.addedCount();
    }

    /** 这个王国所属同盟的等级，没入盟返回 0（界面显示「无」）。 */
    @Override
    public int allianceLevel(int polityId) {
        return diplomacy.allianceLevel(polityId);
    }

    /** 这个王国所属的联盟 id（v10 快照带它），没入盟返回 0。 */
    @Override
    public int allianceId(int polityId) {
        Alliance alliance = diplomacy.allianceOf(polityId);
        return alliance == null ? 0 : alliance.id;
    }

    /** 当前所有联盟的名册（id + 真名 + 盟色），联盟图层的取色与图例名都用它。 */
    @Override
    public List<SimView.AllianceColor> alliances() {
        List<SimView.AllianceColor> out = new ArrayList<>();
        for (Alliance alliance : diplomacy.alliances()) {
            out.add(new SimView.AllianceColor(alliance.id, alliance.name, alliance.colorArgb));
        }
        return out;
    }

    /** 外交台账（只读，测试与调试用）。 */
    public DiplomacyOffice diplomacy() {
        return diplomacy;
    }

    // ---------------------------------------------------------------- item 302 终局与成就

    /** 这一局的终局，{@code null} = 还没打完。产生后冻结，随存档落盘。 */
    @Override
    public SimEnding ending() {
        return ending;
    }

    /** 5 条成就的解锁状态，顺序固定见 {@link SimAchievement#IDS}。 */
    @Override
    public List<SimAchievement> achievements() {
        return List.of(achievements);
    }

    /** 对局天数上限（{@code 0} = 不限）。规则层由 {@code SimHost} 灌进来，测试可以直接设。 */
    public int maxGameDays() {
        return maxGameDays;
    }

    /** 设对局天数上限。{@code <= 0} 一律按「不限」（{@link SimRules#GAME_DAYS_UNLIMITED}）。 */
    public void setMaxGameDays(int maxGameDays) {
        this.maxGameDays = Math.max(0, maxGameDays);
    }

    // ---------------------------------------------------------------- SimControl

    @Override
    public int foundPolity(String name, int colorArgb) {
        int id = nextPolityId++;
        Polity polity = new Polity(id, name, colorArgb, 0);
        polities.put(id, polity);
        return id;
    }

    @Override
    public int foundCity(int polityId, int x, int z, int population, String name) {
        return foundCityInternal(polityId, x, z, population, name, true);
    }

    @Override
    public void orderExpand(int cityId) {
        requireCity(cityId);
        expandRequested.add(cityId);
    }

    // ---------------------------------------------------------------- 殖民落点（item 210）

    /** 记下「下一座新城往这儿长」。{@code polityId} 名下哪座城先到分城条件，就由它去这个点。 */
    public record ColonyTarget(int polityId, int x, int z, long setDay) {
    }

    /** 上一次分城的选点来源。诊断读数用。 */
    public enum ColonyChoice {
        /** 还没分过城。 */
        NONE("还没分过城"),
        /** 按原来的自动选点找的位置。 */
        AUTO("自动"),
        /** 用玩家指定的落点。 */
        COLONY("按落点");

        private final String displayName;

        ColonyChoice(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    /**
     * 指定下一座新城的落点（item 210 A 方案）。
     *
     * <p>只接受棋盘内的坐标；地形能不能建、离别的城够不够远、在不在分城半径内，都在<b>真的分城那一步</b>
     * 再判 —— 判不过就退回自动选点，绝不因此卡住分城（见 {@link #updateExpansion()}）。</p>
     *
     * @throws IllegalArgumentException 坐标出界 / 王国不存在
     */
    public void setColonyTarget(int polityId, int x, int z) {
        if (polities.get(polityId) == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= size || z >= size) {
            throw new IllegalArgumentException("落点 " + x + "," + z + " 超出沙盘范围 0.." + (size - 1));
        }
        colonyTarget = new ColonyTarget(polityId, x, z, day);
    }

    /** 取消落点。没有落点时调用是空操作。 */
    public void clearColonyTarget() {
        colonyTarget = null;
    }

    /** 当前落点；没有返回 {@code null}。 */
    public ColonyTarget colonyTarget() {
        return colonyTarget;
    }

    /** 上一次分城的选点来源（{@link ColonyChoice#NONE} = 还没分过城）。 */
    public ColonyChoice lastExpansionChoice() {
        return lastExpansionChoice;
    }

    /** 上一次落点被拒的原因；没被拒过 / 已经成功用掉过 = 空串。 */
    public String lastColonyReject() {
        return lastColonyReject;
    }

    /** 上一次落点被拒是第几天；0 = 没被拒过。 */
    public long lastColonyRejectDay() {
        return lastColonyRejectDay;
    }

    /**
     * 这个落点现在合不合法。{@code null} = 合法。
     *
     * <p>判据和自动选点完全同一套（{@link #isSiteLegal} / {@link #tooCloseToOtherCity} /
     * 分城半径），所以「玩家点的地方」与「自动能找的地方」共用一条规则，不会出现两套口径。</p>
     */
    private String colonyRejectReason(City city, int x, int z) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return "(" + x + "," + z + ") 超出沙盘 " + size + "×" + size;
        }
        if (!terrain.isSettleable(x, z)) {
            return "(" + x + "," + z + ") 地形不可建城（水 / 坡太陡）";
        }
        if (tooCloseToOtherCity(x, z)) {
            return "(" + x + "," + z + ") 离已有城太近（要求 ≥ " + settleMinDistance + " 格）";
        }
        int maxRadius = city.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR;
        if (maxRadius <= 0
                || squaredDistance(x, z, city.x, city.z) > (long) maxRadius * maxRadius) {
            return "(" + x + "," + z + ") 在城 #" + city.id + " 的分城半径外（上限 " + maxRadius + " 格）";
        }
        return null;
    }

    /**
     * 改城策。只换一个枚举，并立刻按新系数重算一次驻军（跟 tick 里同一个公式、同样扣掉在外行军的兵），
     * 这样指令回话里报的兵数就是改完后的真值，不用等下一次每日结算。
     *
     * @throws IllegalArgumentException 城不存在 / 政策为 {@code null}
     */
    public void setCityPolicy(int cityId, CityPolicy policy) {
        if (policy == null) {
            throw new IllegalArgumentException("城策不能为空");
        }
        City city = requireCity(cityId);
        city.policy = policy;
        int outStrength = 0;
        for (Army army : armies.values()) {
            if (army.homeCityId == city.id) {
                outStrength += army.strength;
            }
        }
        city.troops = SimRules.garrisonWithTribute(
                SimRules.garrisonForPopulation(city.population, policy), city.tributeDelta, outStrength);
    }

    @Override
    public void orderAttack(int cityId, int targetCityId) {
        City from = requireCity(cityId);
        City target = requireCity(targetCityId);
        if (from.id == target.id) {
            throw new IllegalArgumentException("不能打自己：城 #" + cityId);
        }
        if (from.polityId == target.polityId) {
            throw new IllegalArgumentException("同国不相攻：城 #" + cityId + " 与 #" + targetCityId
                    + " 都属于国 " + from.polityId);
        }
        if (countArmiesFrom(cityId) >= SimRules.MAX_ARMIES_PER_CITY) {
            throw new IllegalArgumentException("城 #" + cityId + " 已经有军队在外了");
        }
        if (isInTruce(from.polityId, target.polityId)) {
            throw new IllegalArgumentException("王国 " + from.polityId + " 与 " + target.polityId
                    + " 还在停战期（第 " + diplomacy.truceUntilDay(from.polityId, target.polityId)
                    + " 天才结束），不能出兵");
        }
        if (from.troops < SimRules.ATTACK_MIN_STRENGTH) {
            throw new IllegalArgumentException("城 #" + cityId + " 驻军只有 " + from.troops
                    + "，少于出兵下限 " + SimRules.ATTACK_MIN_STRENGTH);
        }
        Army army = new Army(nextArmyId++, from.polityId, from.id, from.x, from.z,
                from.troops, targetCityId);
        armies.put(army.id, army);
        from.troops = 0;
        lastAttackDay.put(from.polityId, day);
    }

    @Override
    public int spawnArmy(int cityId, int strength) {
        City from = requireCity(cityId);
        if (strength <= 0) {
            throw new IllegalArgumentException("兵力必须 > 0，收到 " + strength);
        }
        if (strength > from.troops) {
            throw new IllegalArgumentException("城 #" + cityId + " 只有 " + from.troops
                    + " 兵，抽不出 " + strength);
        }
        Army army = new Army(nextArmyId++, from.polityId, from.id, from.x, from.z, strength, 0);
        armies.put(army.id, army);
        from.troops -= strength;
        return army.id;
    }

    /**
     * 给一支已经在外的军队换目标（AI 参谋的「调兵」用）。
     *
     * <p>跟 {@link #orderAttack(int, int)} 的区别：这里不新拉队伍、不动城里驻军，只改方向，
     * 所以城里有没有兵、有没有军队在外都不影响。{@code targetCityId == 0} 表示原地驻守
     * （清掉目标，下一 tick 起不再走路）。</p>
     *
     * @throws IllegalArgumentException 军队不存在 / 目标城不存在 / 目标是自己的城 / 还在停战期
     */
    public void orderArmy(int armyId, int targetCityId) {
        Army army = army(armyId);
        if (army == null) {
            throw new IllegalArgumentException("军队 #" + armyId + " 不存在");
        }
        if (targetCityId == 0) {
            army.targetCityId = 0;
            army.marching = false;
            return;
        }
        City target = requireCity(targetCityId);
        if (target.polityId == army.polityId) {
            throw new IllegalArgumentException("同国不相攻：军队 #" + armyId + " 属于国 " + army.polityId
                    + "，城 #" + targetCityId + " 也是自己的");
        }
        if (isInTruce(army.polityId, target.polityId)) {
            throw new IllegalArgumentException("王国 " + army.polityId + " 与 " + target.polityId
                    + " 还在停战期（第 " + diplomacy.truceUntilDay(army.polityId, target.polityId)
                    + " 天才结束），不能出兵");
        }
        army.targetCityId = targetCityId;
        army.marching = true;
    }

    @Override
    public void setSpeed(int speed) {
        if (speedPeriodMillis(speed) < 0L) {
            throw new IllegalArgumentException("速度只能是 0 / 1 / 2 / 4 / 8，收到 " + speed);
        }
        this.speed = speed;
        this.advanceUnits = 0;
        this.lastAdvanceMillis = System.currentTimeMillis();
    }

    @Override
    public List<CityGrowth> drainGrowth() {
        if (growthQueue.isEmpty()) {
            return List.of();
        }
        List<CityGrowth> out = new ArrayList<>(growthQueue);
        growthQueue.clear();
        return out;
    }

    @Override
    public List<Battle> drainBattles() {
        if (battleQueue.isEmpty()) {
            return List.of();
        }
        List<Battle> out = new ArrayList<>(battleQueue);
        battleQueue.clear();
        return out;
    }

    // ---------------------------------------------------------------- M6 存档三口子

    /**
     * 清成空局：一个王国、一座城、一支军队都不剩，day 和 speed 归零。
     *
     * <p>地形和种子是 {@code final}，不动 —— 高度图由世界 seed 决定，重进必然一致；
     * 关系表、冷却表、事件队列一并清掉，否则读档后会带着上一局的战争状态。
     */
    @Override
    public void resetToEmpty() {
        cities.clear();
        armies.clear();
        polities.clear();
        stances.clear();
        tensionSince.clear();
        warDelay.clear();
        lastExpandDay.clear();
        lastAttackDay.clear();
        expandRequested.clear();
        colonyTarget = null;
        lastExpansionChoice = ColonyChoice.NONE;
        lastColonyReject = "";
        lastColonyRejectDay = 0;
        growthQueue.clear();
        battleQueue.clear();
        battleHistory.clear();
        events.clear();
        diplomacy.clear();
       pendingEliminations.clear();
        manpowerDebt.clear();
        warStates.clear();
       ending = null;
        System.arraycopy(newAchievements(), 0, achievements, 0, SimAchievement.COUNT);
        battleTotal = 0;
        nextCityId = 1;
        nextArmyId = 1;
        nextPolityId = 1;
        residentsByCity.clear();
        nextResidentId = 1;
        creatures.clear();
        creatureTicks = 0L;
        day = 0L;
        speed = 0;
        advanceUnits = 0;
        pendingJumpDays = 0;
        playerPolityId = 0;
        lastAdvanceMillis = System.currentTimeMillis();
        diplomacy.clear();
    }

    /**
     * 撤回一个王国（Item 325）：和灭国结算 {@link #flushEliminations()} 清的东西一样
     * （军队、关系、外交台账、玩家绑定、冷却），区别是不发 POLITY_DESTROYED、不解成就，
     * 因为玩家只是撤回自己还没开跑的落点。
     */
    @Override
    public boolean removePolity(int polityId) {
        Polity polity = polities.get(polityId);
        if (polity == null) {
            return false;
        }
        List<Integer> goneCities = new ArrayList<>(polity.cityIds);
        for (int cityId : goneCities) {
            cities.remove(cityId);
            residentsByCity.remove(cityId);
            lastExpandDay.remove(cityId);
            expandRequested.remove(cityId);
        }
        for (int otherId : new ArrayList<>(polities.keySet())) {
            if (otherId != polityId) {
                polities.get(otherId).cityIds.removeAll(goneCities);
            }
        }
        growthQueue.removeIf(growth -> goneCities.contains(growth.cityId()));
        for (Army army : new ArrayList<>(armies.values())) {
            if (army.polityId == polityId) {
                armies.remove(army.id);
            }
        }
        for (long key : new ArrayList<>(stances.keySet())) {
            int low = DiplomacyOffice.lowIdOf(key);
            int high = DiplomacyOffice.highIdOf(key);
            if (low == polityId || high == polityId) {
                stances.remove(key);
                tensionSince.remove(key);
                warDelay.remove(key);
            }
        }
        diplomacy.clearTrucesFor(polityId);
        diplomacy.removePolity(polityId);
        playerPolities.values().removeIf(bound -> bound == polityId);
        if (playerPolityId == polityId) {
            playerPolityId = 0;
        }
        lastAttackDay.remove(polityId);
        pendingEliminations.remove(polityId);
        if (colonyTarget != null && colonyTarget.polityId() == polityId) {
            colonyTarget = null;
        }
        battleQueue.removeIf(battle -> battle.attackerPolityId() == polityId
                || battle.defenderPolityId() == polityId);
        polity.cityIds.clear();
        polities.remove(polityId);
        return true;
    }

    /**
     * 按快照整体恢复。先 {@link #resetToEmpty()}，再原样建回王国/城/军队。
     *
     * <p>城的 {@code tier} / {@code walls} / {@code troops} 在 {@link City} 的构造里是按人口重算的，
     * 存档记的是当时的值，所以建完还要按快照覆盖回去 —— 不然一座正在施工的城重进后会莫名其妙变级。
     * 王国的 {@code cityIds} 从城的归属重新拼。
     */
    @Override
    public void restoreState(SimStateRecord state) {
        if (state == null) {
            resetToEmpty();
            return;
        }
        // v2（外交第一批）存档照样能灌：城策字段缺了按 expand 补，见 CityRecord.policyId()。
        if (state.dataVersion < 2
                || state.dataVersion > SimStateRecord.DATA_VERSION) {
            throw new IllegalArgumentException("存档版本 " + state.dataVersion + " 不认识（当前 "
                    + SimStateRecord.DATA_VERSION + "）");
        }
        resetToEmpty();

        this.day = Math.max(0L, state.day);
        if (speedPeriodMillis(state.speed) >= 0L) {
            this.speed = state.speed;
        }
        this.settleMinDistance = clamp(state.settleMinDistance, MIN_SETTLE_DISTANCE, MAX_SETTLE_DISTANCE);
        this.marchSpeed = Math.max(SimRules.MARCH_SPEED_MIN, state.marchSpeedBlocksPerDay);
        this.techFoodThreshold = Math.max(1, state.techFoodThreshold);
        this.playerPolityId = state.playerPolityId;

        for (SimStateRecord.PolityRecord record : state.polities) {
            Polity polity = new Polity(record.id(), record.name(), record.colorArgb(), record.capitalCityId());
            polity.renown = Math.max(0, Math.min(SimRules.RENOWN_MAX, record.renown()));
            polity.vassalOf = Math.max(0, record.vassalOf());
            polities.put(polity.id, polity);
        }

        for (SimStateRecord.CityRecord record : state.cities) {
            int x = clamp(record.x(), 0, size - 1);
            int z = clamp(record.z(), 0, size - 1);
            City city = new City(record.id(), record.polityId(), x, z, record.name(),
                    record.population(), record.food(), record.happiness(), record.tech(),
                    record.foundedDay());
            city.troops = Math.max(0, record.troops());
            city.tier = clamp(record.tier(), 1, 4);
            city.walls = Math.max(0, Math.min(SimRules.MAX_WALLS, record.walls()));
            // v2 老档没有政策字段（policyId() 回 expand），读不出来也按默认档补，不报错。
            city.policy = CityPolicy.fromIdOrDefault(record.policyId());
            // v5 之前没有上缴扣减，record 侧已补 0。
            city.tributeDelta = record.tributeDelta();
            // v8 之前没有增长余量，record 侧已补 0；坏档也不能让余量超过一天的量。
            city.growthResidue = Math.max(0.0d, Math.min(0.999d, record.growthResidue()));
            cities.put(city.id, city);
            Polity owner = polities.get(city.polityId);
            if (owner != null) {
                owner.cityIds.add(city.id);
                if (owner.capitalCityId == 0) {
                    owner.capitalCityId = city.id;
                }
            }
        }

        for (SimStateRecord.ArmyRecord record : state.armies) {
            Army army = new Army(record.id(), record.polityId(), record.homeCityId(),
                    record.x(), record.z(), record.strength(), record.targetCityId());
            army.marching = record.marching();
            armies.put(army.id, army);
        }

        // next*Id 必须用存档值，且不能小于现有最大 id + 1（防止手改档把 id 撞了）
        this.nextCityId = Math.max(state.nextCityId, maxId(cities.keySet()));
        this.nextArmyId = Math.max(state.nextArmyId, maxId(armies.keySet()));
        this.nextPolityId = Math.max(state.nextPolityId, maxId(polities.keySet()));
        restoreDiplomacy(state);
        restoreResidents(state);
        restoreColonyTarget(state);
        restoreCreatures(state);
        restoreEnding(state);
        recomputePolityTroops();
        this.lastAdvanceMillis = System.currentTimeMillis();
    }
    /** 每座城给排行榜加多少分（item 302：分数 = 总人口 + 城数 × 这个数）。 */
    public static final int SCORE_PER_CITY = 100;

    /** 大城成就的门槛：人口达到它算「大城」。 */
    public static final int GREAT_CITY_POPULATION = 1000;

    /** 编年史带多少条（item 302：取最近这段，和界面日志一个口径）。 */
    private static final int CHRONICLE_ROWS = 60;

    /** 初始化 5 条成就（全部未解锁）。 */
    private static SimAchievement[] newAchievements() {
        SimAchievement[] out = new SimAchievement[SimAchievement.COUNT];
        for (int i = 0; i < out.length; i++) {
            out[i] = new SimAchievement(SimAchievement.IDS.get(i), false, 0L);
        }
        return out;
    }

    /** 成就在固定顺序里的位置；不认识的 id 直接报出来，不静默吞掉。 */
    private static int achievementIndex(String id) {
        int index = SimAchievement.IDS.indexOf(id);
        if (index < 0) {
            throw new IllegalArgumentException("没有这条成就：" + id);
        }
        return index;
    }

    /** 记一次成就解锁（只记第一次；已经解锁的不改，包括解锁日）。 */
    private void unlockAchievement(String id) {
        int index = achievementIndex(id);
        if (!achievements[index].unlocked()) {
            achievements[index] = new SimAchievement(id, true, day);
        }
    }

    /**
     * 每天扫一次的成就（item 302）：人口大城、第一个联盟。
     *
     * <p>只扫未解锁的两条：已解锁的直接跳过，不再回头遍历城 / 联盟。</p>
     */
    private void updateAchievements() {
        if (!achievements[achievementIndex(SimAchievement.GREAT_CITY)].unlocked()) {
            for (City city : cities.values()) {
                if (city.population >= GREAT_CITY_POPULATION) {
                    unlockAchievement(SimAchievement.GREAT_CITY);
                    break;
                }
            }
        }
        if (!achievements[achievementIndex(SimAchievement.FIRST_ALLIANCE)].unlocked()
                && !diplomacy.alliances().isEmpty()) {
            unlockAchievement(SimAchievement.FIRST_ALLIANCE);
        }
    }

    /**
     * 终局判定（item 302）：存活政体只剩 1 个 → {@link SimEnding.Kind#LAST_POLITY}；
     * 走满天数上限 → {@link SimEnding.Kind#TIME_UP}。产生后冻结，并把时间按停（速度 0）。
     *
     * <p>两种条件同一天成立时按 LAST_POLITY 算：只剩一个王国是「打完了」，
     * 比「时间到了」更贴近玩家看到的结果，也让 TIME_UP 的语义留在多人对局的倒计时上。</p>
     */
    private void evaluateEnding() {
        if (ending != null) {
            return;
        }
        List<SimEnding.ScoreRow> board = scoreboard();
        if (polities.size() == 1) {
            int survivorId = polities.keySet().iterator().next();
            SimEvent lastKill = lastPolityDestroyed();
            ending = new SimEnding(SimEnding.Kind.LAST_POLITY, day, survivorId,
                    polityName(survivorId),
                    lastKill == null ? 0 : lastKill.polityId(), killedName(lastKill),
                    board.isEmpty() ? 0 : board.get(0).score(), board, chronicle());
            unlockAchievement(SimAchievement.WORLD_UNITED);
            setSpeed(0);
        } else if (maxGameDays > 0 && day >= maxGameDays) {
            int winnerId = board.isEmpty() ? 0 : board.get(0).polityId();
            int rivalId = board.size() >= 2 ? board.get(1).polityId() : 0;
            ending = new SimEnding(SimEnding.Kind.TIME_UP, day, winnerId, nameOrEmpty(winnerId),
                    rivalId, nameOrEmpty(rivalId),
                    board.isEmpty() ? 0 : board.get(0).score(), board, chronicle());
            unlockAchievement(SimAchievement.TIME_SURVIVOR);
            setSpeed(0);
        }
    }

    /**
     * 排行榜（item 302）：分数 = 总人口 + 城数 × {@link #SCORE_PER_CITY}。
     *
     * <p>排序定死：分数降序 → 人口降序 → 王国 id 升序；名次从 1 起。
     * 同分不并列 —— 名次必须唯一，否则界面上两套口径。</p>
     */
    private List<SimEnding.ScoreRow> scoreboard() {
        List<int[]> rows = new ArrayList<>(polities.size());
        for (Polity polity : polities.values()) {
            int population = 0;
            for (int cityId : polity.cityIds) {
                City city = cities.get(cityId);
                if (city != null) {
                    population += city.population;
                }
            }
            rows.add(new int[]{polity.id, population, polity.cityIds.size()});
        }
        rows.sort((a, b) -> {
            int scoreA = scoreOf(a[1], a[2]);
            int scoreB = scoreOf(b[1], b[2]);
            if (scoreA != scoreB) {
                return Integer.compare(scoreB, scoreA);
            }
            if (a[1] != b[1]) {
                return Integer.compare(b[1], a[1]);
            }
            return Integer.compare(a[0], b[0]);
        });
        List<SimEnding.ScoreRow> out = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            int[] row = rows.get(i);
            out.add(new SimEnding.ScoreRow(i + 1, row[0], polityName(row[0]),
                    scoreOf(row[1], row[2]), row[1], row[2]));
        }
        return out;
    }

    /** 一行的分数：总人口 + 城数 × {@link #SCORE_PER_CITY}。 */
    private static int scoreOf(int population, int cityCount) {
        return population + cityCount * SCORE_PER_CITY;
    }

    /**
     * 编年史（item 302）：事件日志里最近 {@link #CHRONICLE_ROWS} 条，按时间正序。
     *
     * <p>{@code kind} 直接存 {@link SimEventKind} 的 ordinal，不新造类型；
     * 王国名查不到（已经灭国）填 {@code "—"}，不编。</p>
     */
    private List<SimEnding.ChronicleRow> chronicle() {
        List<SimEvent> recent = events.recent(CHRONICLE_ROWS);
        List<SimEnding.ChronicleRow> out = new ArrayList<>(recent.size());
        for (SimEvent event : recent) {
            out.add(new SimEnding.ChronicleRow(event.day(), event.kind().ordinal(),
                    event.polityId(), nameOrDash(event.polityId())));
        }
        return out;
    }

    /** 最近一条灭国事件（灭国一定在日志末尾，倒着扫一次就够）。 */
    private SimEvent lastPolityDestroyed() {
        List<SimEvent> recent = events.recent(EventLog.MAX_EVENTS);
        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i).kind() == SimEventKind.POLITY_DESTROYED) {
                return recent.get(i);
            }
        }
        return null;
    }

    /** 灭国事件里被灭方的名字（{@code flushEliminations} 记的第 0 个参数）；读不到给空串。 */
    private static String killedName(SimEvent event) {
        if (event == null) {
            return "";
        }
        Object[] params = event.params();
        return params.length > 0 && params[0] != null ? String.valueOf(params[0]) : "";
    }

    /** 王国名，id 是 0（没这一项）时给空串。 */
    private String nameOrEmpty(int polityId) {
        return polityId <= 0 ? "" : polityName(polityId);
    }

    /** 王国名，查不到（已经灭国）给 {@code "—"}，不许编。 */
    private String nameOrDash(int polityId) {
        Polity polity = polities.get(polityId);
        return polity == null ? "—" : polity.name;
    }

    /** 把终局与成就摊平进存档（v9 块，放最后）。 */
    private void exportEnding(SimStateRecord state) {
        if (ending == null) {
            state.endingKind = -1;
        } else {
            state.endingKind = ending.kind().ordinal();
            state.endingDay = ending.day();
            state.endingVictorPolityId = ending.victorPolityId();
            state.endingVictorName = ending.victorName();
            state.endingLastRivalPolityId = ending.lastRivalPolityId();
            state.endingLastRivalName = ending.lastRivalName();
            state.endingTopScore = ending.topScore();
            List<SimStateRecord.ScoreRowRecord> rows =
                    new ArrayList<>(ending.scoreboard().size());
            for (SimEnding.ScoreRow row : ending.scoreboard()) {
                rows.add(new SimStateRecord.ScoreRowRecord(row.rank(), row.polityId(), row.name(),
                        row.score(), row.population(), row.cityCount()));
            }
            state.scoreboard = rows;
            List<SimStateRecord.ChronicleRowRecord> lines =
                    new ArrayList<>(ending.chronicle().size());
            for (SimEnding.ChronicleRow row : ending.chronicle()) {
                lines.add(new SimStateRecord.ChronicleRowRecord(row.day(), row.kind(),
                        row.polityId(), row.name()));
            }
            state.chronicle = lines;
        }
        state.achievements = new ArrayList<>(SimAchievement.COUNT);
        for (SimAchievement achievement : achievements) {
            state.achievements.add(new SimStateRecord.AchievementRecord(
                    achievement.id(), achievement.unlocked(), achievement.unlockedDay()));
        }
    }

    /**
     * 灌回终局与成就（v9）。
     *
     * <p>v8 及以前的存档没有这一段：终局按「还没打完」处理，5 条成就全未解锁。
     * 手改档写了不认识的成就 id / 越界的终局类型，按「这条不要」处理，不影响整份存档。</p>
     */
    private void restoreEnding(SimStateRecord state) {
        if (state.dataVersion < SimStateRecord.ENDING_VERSION) {
            ending = null;
            return;
        }
        if (state.achievements != null) {
            for (SimStateRecord.AchievementRecord record : state.achievements) {
                int index = SimAchievement.IDS.indexOf(record.id());
                if (index < 0) {
                    continue;
                }
                achievements[index] = new SimAchievement(record.id(), record.unlocked(),
                        record.unlockedDay());
            }
        }
        SimEnding.Kind[] kinds = SimEnding.Kind.values();
        if (state.endingKind < 0 || state.endingKind >= kinds.length) {
            ending = null;
            return;
        }
        List<SimEnding.ScoreRow> board = new ArrayList<>();
        if (state.scoreboard != null) {
            for (SimStateRecord.ScoreRowRecord row : state.scoreboard) {
                board.add(new SimEnding.ScoreRow(row.rank(), row.polityId(), row.name(), row.score(),
                        row.population(), row.cityCount()));
            }
        }
        List<SimEnding.ChronicleRow> lines = new ArrayList<>();
        if (state.chronicle != null) {
            for (SimStateRecord.ChronicleRowRecord row : state.chronicle) {
                lines.add(new SimEnding.ChronicleRow(row.day(), row.kind(), row.polityId(), row.name()));
            }
        }
        ending = new SimEnding(kinds[state.endingKind], state.endingDay, state.endingVictorPolityId,
                state.endingVictorName, state.endingLastRivalPolityId, state.endingLastRivalName,
                state.endingTopScore, board, lines);
    }


    /**
     * 把存档里的落点灌回来。老档（v4 及以前）没有这一段，读出来 {@code colonyPolityId <= 0}，
     * 按「没有落点」处理 = 维持原来的自动选点。
     */
    private void restoreColonyTarget(SimStateRecord state) {
        if (state.colonyPolityId <= 0) {
            colonyTarget = null;
            return;
        }
        // 坐标裁剪进棋盘：手改档写了 99999 也不该让分城去越界点上建城。
        colonyTarget = new ColonyTarget(state.colonyPolityId,
                clamp(state.colonyX, 0, size - 1), clamp(state.colonyZ, 0, size - 1), state.colonySetDay);
    }

    /** 把存档里的外交切片灌回 {@link #diplomacy}。ordinal 越界的条目直接丢（手改档不该炸整个存档）。 */
    private void restoreDiplomacy(SimStateRecord state) {
        List<DiplomacyMail> mails = new ArrayList<>();
        if (state.mails != null) {
            MailType[] types = MailType.values();
            MailStatus[] statuses = MailStatus.values();
            for (SimStateRecord.MailRecord record : state.mails) {
                if (record.typeOrdinal() < 0 || record.typeOrdinal() >= types.length) {
                    continue;
                }
                if (record.statusOrdinal() < 0 || record.statusOrdinal() >= statuses.length) {
                    continue;
                }
                mails.add(new DiplomacyMail(record.id(), record.fromPolityId(), record.toPolityId(),
                        types[record.typeOrdinal()], record.createdDay(), statuses[record.statusOrdinal()],
                        record.counterId(), record.note()));
            }
        }
        List<Alliance> alliances = new ArrayList<>();
        if (state.alliances != null) {
            for (SimStateRecord.AllianceRecord record : state.alliances) {
                Alliance alliance = new Alliance(record.id(), record.name(), record.colorArgb(), record.foundedDay());
                if (record.memberPolityIds() != null) {
                    for (Integer member : record.memberPolityIds()) {
                        if (member != null && member > 0) {
                            alliance.memberPolityIds.add(member);
                        }
                    }
                }
                alliance.level = Math.max(1, Math.min(SimRules.ALLIANCE_MAX_LEVEL, record.level()));
                alliances.add(alliance);
            }
        }
        Map<Long, Long> warStart = new LinkedHashMap<>();
        Map<Long, Long> cooldown = new LinkedHashMap<>();
        if (state.diploTimers != null) {
            for (SimStateRecord.DiploTimerRecord record : state.diploTimers) {
                if (record.warStartDay() >= 0L) {
                    warStart.put(record.stanceKey(), record.warStartDay());
                }
                if (record.peaceCooldownUntil() >= 0L) {
                    cooldown.put(record.stanceKey(), record.peaceCooldownUntil());
                }
            }
        }
        Map<Integer, Long> tributes = new LinkedHashMap<>();
        if (state.tributes != null) {
            for (SimStateRecord.VassalTributeRecord record : state.tributes) {
                tributes.put(record.vassalPolityId(), record.lastTributeDay());
            }
        }
        diplomacy.restore(mails, state.nextMailId, alliances, state.nextAllianceId,
                warStart, cooldown, tributes, state.warPrepDays);
    }

    /** 导出当前状态。导的是「现在」，不是开局参数。 */
    @Override
    public SimStateRecord currentState() {
        List<SimStateRecord.PolityRecord> polityRecords = new ArrayList<>(polities.size());
        for (Polity polity : polities.values()) {
            polityRecords.add(new SimStateRecord.PolityRecord(
                    polity.id, polity.name, polity.colorArgb, polity.capitalCityId,
                    polity.renown, polity.vassalOf));
        }
        List<SimStateRecord.CityRecord> cityRecords = new ArrayList<>(cities.size());
        for (City city : cities.values()) {
            cityRecords.add(new SimStateRecord.CityRecord(
                    city.id, city.polityId, city.x, city.z, city.name, city.population, city.food,
                    city.troops, city.happiness, city.tech, city.tier, city.walls, city.foundedDay,
                    CityPolicy.orDefault(city.policy).id(), city.tributeDelta, city.growthResidue));
        }
        List<SimStateRecord.ArmyRecord> armyRecords = new ArrayList<>(armies.size());
        for (Army army : armies.values()) {
            armyRecords.add(new SimStateRecord.ArmyRecord(
                    army.id, army.polityId, army.homeCityId, army.x, army.z, army.strength,
                    army.targetCityId, army.marching));
        }
        List<SimStateRecord.ResidentRecord> residentRecords =
                new ArrayList<>(residentCount());
        for (List<Resident> roster : residentsByCity.values()) {
            for (Resident resident : roster) {
                residentRecords.add(new SimStateRecord.ResidentRecord(
                        resident.id, resident.cityId, resident.name, resident.duty.ordinal(),
                        resident.bornDay));
            }
        }
        SimStateRecord state = new SimStateRecord(
                SimStateRecord.DATA_VERSION,
                seed, day, speed, settleMinDistance, marchSpeed, techFoodThreshold, playerPolityId,
                nextCityId, nextArmyId, nextPolityId, polityRecords, cityRecords, armyRecords);
        exportDiplomacy(state);
        state.residents = residentRecords;
        // 顺序与 SimStateRecord#encode 一致：先 v5 的殖民落点，再 v7 的野兽表与袭城表。
        exportColonyTarget(state);
        exportCreatures(state);
        // 顺序与 SimStateRecord#encode 一致：终局 + 成就是 v9 的最后一块。
        exportEnding(state);
        return state;
    }

    /** 把落点摊平进存档；没有落点写 0，读档那边按「没有落点」处理。 */
    private void exportColonyTarget(SimStateRecord state) {
        ColonyTarget target = colonyTarget;
        state.colonyPolityId = target == null ? 0 : target.polityId();
        state.colonyX = target == null ? 0 : target.x();
        state.colonyZ = target == null ? 0 : target.z();
        state.colonySetDay = target == null ? 0L : target.setDay();
    }

    /** 把野兽表与袭城表摊平进存档（v7 块，放最后）。 */
    private void exportCreatures(SimStateRecord state) {
        List<SimStateRecord.CreatureRecord> creaturesRecords =
                new ArrayList<>(creatures.count());
        for (Creature creature : creatures.all()) {
            creaturesRecords.add(new SimStateRecord.CreatureRecord(
                    creature.id, creature.species.key(), creature.x, creature.z, creature.health,
                    creature.state.ordinal(), creature.targetCreatureId, creature.targetCityId,
                    creature.bornDay));
        }
        state.creatures = creaturesRecords;

        List<SimStateRecord.RaidRecord> raidRecords =
                new ArrayList<>(creatures.raids().size());
        for (CreatureRaid raid : creatures.raids()) {
            raidRecords.add(new SimStateRecord.RaidRecord(
                    raid.id, raid.targetCityId, raid.startDay, raid.remaining,
                    raid.stage.ordinal(), raid.outcome.ordinal()));
        }
        state.raids = raidRecords;
        state.nextCreatureId = creatures.nextId();
        state.nextRaidId = creatures.nextRaidId();
    }

    /**
     * 灌野兽表与袭城表（v7）。v5 及更早的存档没有这两块，读进来就是「世界里还没有野兽」，
     * 不抛异常 —— 老档照常能玩。
     */
    private void restoreCreatures(SimStateRecord state) {
        if (state.dataVersion < SimStateRecord.CREATURE_VERSION) {
            return;
        }
        if (state.creatures != null) {
            for (SimStateRecord.CreatureRecord record : state.creatures) {
                creatures.restoreCreature(record.id(),
                        CreatureSpecies.byKey(record.speciesKey()),
                        record.x(), record.z(), record.health(),
                        CreatureState.fromOrdinal(record.stateOrdinal()),
                        record.targetCreatureId(), record.targetCityId(), record.bornDay());
            }
        }
        if (state.raids != null) {
            for (SimStateRecord.RaidRecord record : state.raids) {
                creatures.restoreRaid(record.id(), record.targetCityId(), record.startDay(),
                        record.remaining(),
                        CreatureRaid.RaidStage.fromOrdinal(record.stageOrdinal()),
                        CreatureRaid.RaidOutcome.fromOrdinal(record.outcomeOrdinal()));
            }
        }
        creatures.ensureNextId(state.nextCreatureId);
        creatures.ensureNextRaidId(state.nextRaidId);
    }

    /** 把 {@link #diplomacy} 的账本摊平进存档。 */
    private void exportDiplomacy(SimStateRecord state) {
        state.nextMailId = diplomacy.nextMailId();
        state.nextAllianceId = diplomacy.nextAllianceId();
        state.warPrepDays = diplomacy.warPrepDays();

        List<SimStateRecord.MailRecord> mails = new ArrayList<>();
        for (DiplomacyMail mail : diplomacy.mailList()) {
            mails.add(new SimStateRecord.MailRecord(mail.id, mail.fromPolityId,
                    mail.toPolityId, mail.type.ordinal(), mail.createdDay, mail.status.ordinal(),
                    mail.counterId, mail.note));
        }
        state.mails = mails;

        List<SimStateRecord.AllianceRecord> alliances = new ArrayList<>();
        for (Alliance alliance : diplomacy.allianceList()) {
            alliances.add(new SimStateRecord.AllianceRecord(alliance.id,
                    alliance.name, alliance.colorArgb, alliance.foundedDay, alliance.level,
                    new ArrayList<>(alliance.memberPolityIds)));
        }
        state.alliances = alliances;

        // 备战倒计时和停战冷却共用一张 key 表，一条记录带两个「没有就是 -1」的日号
        Map<Long, Long> warStart = diplomacy.warStartDayView();
        Map<Long, Long> cooldown = diplomacy.peaceCooldownView();
        java.util.Set<Long> keys = new java.util.LinkedHashSet<>(warStart.keySet());
        keys.addAll(cooldown.keySet());
        List<SimStateRecord.DiploTimerRecord> timers = new ArrayList<>(keys.size());
        for (Long key : keys) {
            timers.add(new SimStateRecord.DiploTimerRecord(key,
                    warStart.getOrDefault(key, -1L), cooldown.getOrDefault(key, -1L)));
        }
        state.diploTimers = timers;

        List<SimStateRecord.VassalTributeRecord> tributes = new ArrayList<>();
        for (Map.Entry<Integer, Long> entry : diplomacy.lastTributeDayView().entrySet()) {
            tributes.add(new SimStateRecord.VassalTributeRecord(entry.getKey(), entry.getValue()));
        }
        state.tributes = tributes;
    }

    /** 集合里最大的 id；空集合返回 1（下一个可用 id）。 */
    private static int maxId(java.util.Collection<Integer> ids) {
        int max = 0;
        for (int id : ids) {
            if (id > max) {
                max = id;
            }
        }
        return max + 1;
    }

    // ---------------------------------------------------------------- 居民名册（ADR 0018）

    /** 活跃半径（格）：沙盘里每个玩家周围这么多格内的居民才发给客户端（ADR 0018）。 */
    public static final double ACTIVE_RADIUS = 96.0;

    /**
     * 一个世界平面坐标点（格，双精度）。
     *
     * <p>只给 {@link #activeResidents} 当入参用 —— sim 层不 import Minecraft 的 {@code Vec3}，
     * 单测可以直接 new。</p>
     */
    public record Spot(double x, double z) {}

    /** 一个活跃居民连同它这一档的世界坐标（格）。 */
    public record ResidentSpot(Resident resident, double x, double z) {}

    /** 某城当前活着的居民，按出生顺序。返回只读副本 —— 调用方改不到内部名册。 */
    public List<Resident> residentsOf(int cityId) {
        List<Resident> roster = residentsByCity.get(cityId);
        return roster == null ? List.of() : List.copyOf(roster);
    }

    /** 全局居民总数 = 所有城名册长度之和。 */
    public int residentCount() {
        int total = 0;
        for (List<Resident> roster : residentsByCity.values()) {
            total += roster.size();
        }
        return total;
    }

    /** 名册里最大的居民编号；一个居民都没有时返回 0。诊断命令用。 */
    public int maxResidentId() {
        int max = 0;
        for (List<Resident> roster : residentsByCity.values()) {
            for (Resident resident : roster) {
                if (resident.id > max) {
                    max = resident.id;
                }
            }
        }
        return max;
    }

    /** 下一个居民编号（编号只增不复用）。测试与诊断用。 */
    int nextResidentId() {
        return nextResidentId;
    }

    /**
     * 按编号查一个还活着的居民；查不到返回 null（已经死了、或者 {@code /summon} 出来的散兵不在名册里）。
     * 死亡记账（{@code LivingDeathEvent}）和 {@code /worldbox residents info} 都从这里查。
     */
    public Resident resident(int residentId) {
        for (List<Resident> roster : residentsByCity.values()) {
            for (Resident resident : roster) {
                if (resident.id == residentId) {
                    return resident;
                }
            }
        }
        return null;
    }

    /**
     * 名册入口 ② 的按编号版本：某个居民死了，从名册里把他一个人摘掉，人口同步减 1。
     * 返回摘掉的那条；本来就不在名册里（例如 {@code /summon} 出来的散兵）返回 null。
     *
     * <p>和 {@link #removeResidents} 的区别：死亡是「特定一个人」没了，不是从尾部批量减；
     * 名册的 id 顺序保持原样，不会把后面的居民顶上来。</p>
     */
    public Resident removeResident(int residentId) {
        for (Map.Entry<Integer, List<Resident>> entry : residentsByCity.entrySet()) {
            List<Resident> roster = entry.getValue();
            for (int i = 0; i < roster.size(); i++) {
                if (roster.get(i).id == residentId) {
                    Resident removed = roster.remove(i);
                    syncPopulation(entry.getKey());
                    return removed;
                }
            }
        }
        return null;
    }

    /**
     * 名册入口 ① 的公开版本：给某城刷 {@code count} 个新居民，返回实际加了几个人。
     *
     * <p>{@code /worldbox residents spawn <n>} 走这里：新居民一律 {@link ResidentDuty#CITIZEN}，
     * 编号从 {@link #nextResidentId} 发；实体层的真实体要等下一轮活跃集扫描才生成（1 秒内）。</p>
     */
    public int spawnResidents(int cityId, int count) {
        if (count <= 0) {
            return 0;
        }
        int before = rosterSize(cityId);
        addResidents(cityId, count);
        return Math.max(0, rosterSize(cityId) - before);
    }

    /**
     * 按驻军数把每城名册<b>前 N 个（id 升序）</b>标成 {@link ResidentDuty#SOLDIER}，其余 {@link ResidentDuty#CITIZEN}。
     *
     * <p>判据是 {@link City#troops}（tick ② 重算过的驻军数，已经扣掉在外行军的兵）。<b>幂等</b>：
     * 同一天算几次结果都一样 —— 谁当兵只由「驻军数 + id 排序」决定，和上次是什么职业无关，
     * 所以不会出现「一天里兵越算越多」。</p>
     *
     * <p>名册平时就是 id 升序（出生追加、尾部删除），但读档 / 迁移后不保证，这里先判有序、
     * 无序才拷一份排序：日常路径不分配。</p>
     */
    void syncResidentDuties() {
        for (City city : cities.values()) {
            syncDuties(city);
        }
    }

    /** 单城版（{@code updateCityDaily} 里用，别在城循环里再套一层全城循环）。 */
    private void syncDuties(City city) {
        List<Resident> roster = residentsByCity.get(city.id);
        if (roster == null || roster.isEmpty()) {
            return;
        }
        int soldiers = Math.max(0, Math.min(city.troops, roster.size()));
        if (isSortedById(roster)) {
            applyDuties(roster, soldiers);
        } else {
            List<Resident> sorted = new ArrayList<>(roster);
            sorted.sort(java.util.Comparator.comparingInt(r -> r.id));
            applyDuties(sorted, soldiers);
        }
    }

    private static void applyDuties(List<Resident> roster, int soldiers) {
        for (int i = 0; i < roster.size(); i++) {
            ResidentDuty want = i < soldiers ? ResidentDuty.SOLDIER : ResidentDuty.CITIZEN;
            if (roster.get(i).duty != want) {
                roster.get(i).duty = want;
            }
        }
    }

    private static boolean isSortedById(List<Resident> roster) {
        for (int i = 1; i < roster.size(); i++) {
            if (roster.get(i).id < roster.get(i - 1).id) {
                return false;
            }
        }
        return true;
    }

    /**
     * 以每个玩家为圆心、{@code radius} 格内的居民<b>并集</b>，按 id 升序，最多 {@code limit} 个。
     *
     * <p>位置由 {@link ResidentPlacement} 从城中心撒出来（离城中心最多 12 格），所以先用
     * 「玩家到城中心 ≤ radius + 12」筛城，再逐个居民算精确距离 —— 城多的时候省掉大部分算术。
     * <b>没有玩家 → 空集</b>：沙盘里没人看的时候一份居民都不发，不退化成全图全量。</p>
     */
    List<Resident> activeResidents(java.util.Collection<Spot> centers, double radius, int limit) {
        List<ResidentSpot> spots = activeResidentSpots(centers, radius, limit);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<Resident> out = new ArrayList<>(spots.size());
        for (ResidentSpot spot : spots) {
            out.add(spot.resident());
        }
        return List.copyOf(out);
    }

    /** 活跃居民 + 世界坐标（格）。{@code activeResidents} 的带坐标版，下发快照用。 */
    public List<ResidentSpot> activeResidentSpots(java.util.Collection<Spot> centers, double radius, int limit) {
        if (centers == null || centers.isEmpty() || limit <= 0) {
            return List.of();
        }
        double reach = Math.max(0.0, radius) + ResidentPlacement.MAX_OFFSET;
        double reachSq = reach * reach;
        double radiusSq = Math.max(0.0, radius) * Math.max(0.0, radius);
        java.util.TreeMap<Integer, ResidentSpot> hit = new java.util.TreeMap<>();
        for (City city : cities.values()) {
            if (!anyWithin(centers, city.x, city.z, reachSq)) {
                continue;
            }
            List<Resident> roster = residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            for (Resident resident : roster) {
                double rx = ResidentPlacement.x(city.id, resident.id, city.x, territory);
                double rz = ResidentPlacement.z(city.id, resident.id, city.z, territory);
                if (anyWithin(centers, rx, rz, radiusSq)) {
                    hit.putIfAbsent(resident.id, new ResidentSpot(resident, rx, rz));
                }
            }
        }
        if (hit.isEmpty()) {
            return List.of();
        }
        List<ResidentSpot> out = new ArrayList<>(hit.values());
        if (out.size() > limit) {
            out = out.subList(0, limit);
        }
        return List.copyOf(out);
    }

    /**
     * 全盘居民抽样：按城 id 升序，每座城取名册里 id 最小的 {@code perCity} 个人，总数不超过 {@code limit}。
     *
     * <p>给俯瞰段用。{@link #activeResidentSpots} 只认玩家周围 {@code ACTIVE_RADIUS} 格，镜头拉到正交俯瞰
     * 时画面覆盖整张盘、活跃集那圈外空无一人，读出来就是「整张地图只有中央一两个人」——
     * 那不是名册空了，是取数口径只取了身边。这里不做距离筛选：名册本身就是全量的，
     * 每座城抽一批人出来，俯瞰画面里才看得到一簇一簇的居民点。</p>
     *
     * <p>取 id 最小的前 N 个（不是随机）：同一局里两次抽出来的是同一批人，快照指纹稳定，不会每帧抖。
     * 位置仍走 {@link ResidentPlacement}，跟活跃集同源。</p>
     */
    public List<ResidentSpot> boardResidentSpots(int perCity, int limit) {
        if (perCity <= 0 || limit <= 0 || cities.isEmpty()) {
            return List.of();
        }
        List<Integer> cityIds = new ArrayList<>(cities.keySet());
        cityIds.sort(java.util.Comparator.naturalOrder());
        List<ResidentSpot> out = new ArrayList<>(Math.min(limit, cityIds.size() * perCity));
        for (int cityId : cityIds) {
            if (out.size() >= limit) {
                break;
            }
            City city = cities.get(cityId);
            List<Resident> roster = residentsByCity.get(cityId);
            if (city == null || roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            int take = 0;
            for (Resident resident : roster) {
                if (take >= perCity || out.size() >= limit) {
                    break;
                }
                out.add(new ResidentSpot(resident,
                        ResidentPlacement.x(cityId, resident.id, city.x, territory),
                        ResidentPlacement.z(cityId, resident.id, city.z, territory)));
                take++;
            }
        }
        return List.copyOf(out);
    }

    private static boolean anyWithin(java.util.Collection<Spot> centers, double x, double z, double distanceSq) {
        for (Spot spot : centers) {
            double dx = spot.x() - x;
            double dz = spot.z() - z;
            if (dx * dx + dz * dz <= distanceSq) {
                return true;
            }
        }
        return false;
    }

    /**
     * 灌居民名册。v4 按条目原样建（未知城的孤儿记录直接丢）；v3 及更早没有居民块，
     * 按每城 {@code population} 用 {@link ResidentNames} 一次性补齐，读进来就和 v4 一样。
     *
     * <p>补齐之后 {@link #nextResidentId} 定在「已用最大编号 + 1」，重进后出生的人不会和老人撞号。</p>
     */
    private void restoreResidents(SimStateRecord state) {
        boolean hasBlock = state.dataVersion >= SimStateRecord.RESIDENT_VERSION;
        if (hasBlock && state.residents != null) {
            for (SimStateRecord.ResidentRecord record : state.residents) {
                if (!cities.containsKey(record.cityId())) {
                    continue; // 城没了的孤儿记录：名册里挂一个没人认领的城没有意义
                }
                residentsByCity.computeIfAbsent(record.cityId(), id -> new ArrayList<>())
                        .add(new Resident(record.id(), record.cityId(), record.name(),
                                ResidentDuty.fromOrdinal(record.dutyOrdinal()), record.bornDay()));
            }
            this.nextResidentId = Math.max(1, maxResidentId() + 1);
        }
        // v3 老档、以及「v4 但某城名册空着」（手改档 / 空局）都从人口补齐；
        // 出生日取 day - (序号 % 20)，同一份档每次读出来的生日一样。
        for (City city : cities.values()) {
            int missing = Math.max(1, city.population) - rosterSize(city.id);
            if (missing > 0) {
                backfillResidents(city.id, missing);
            }
            syncPopulation(city.id);
        }
        this.nextResidentId = Math.max(this.nextResidentId, maxResidentId() + 1);
    }

    /** 按人数补齐一座城的空名册（旧档迁移用）。名字用 0 起的城内序号算，生日取 {@code day - (序号 % 20)}。 */
    private void backfillResidents(int cityId, int count) {
        if (count <= 0 || !cities.containsKey(cityId)) {
            return;
        }
        List<Resident> roster = residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int serial = roster.size();
            int id = nextResidentId++;
            long born = Math.max(0L, day - (serial % 20));
            roster.add(new Resident(id, cityId, ResidentNames.name(seed, cityId, serial),
                    ResidentDuty.CITIZEN, born));
        }
    }

    /**
     * 名册入口 ①：出生 / 建城。给某城添 {@code count} 个新居民，编号从 {@link #nextResidentId} 一路发。
     *
     * <p>名字按 {@code (seed, cityId, 居民编号)} 现算；生日是今天。新居民一律 {@link ResidentDuty#CITIZEN}。</p>
     */
    private void addResidents(int cityId, int count) {
        if (count <= 0 || !cities.containsKey(cityId)) {
            return;
        }
        List<Resident> roster = residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int id = nextResidentId++;
            roster.add(new Resident(id, cityId, ResidentNames.name(seed, cityId, id),
                    ResidentDuty.CITIZEN, day));
        }
        syncPopulation(cityId);
    }

    /**
     * 名册入口 ②：饥荒 / 超容 / 战死 / 分城迁出。从名册尾部（最新出生的人）开始减，
     * 至少留 1 个人，和 {@link City#population} 的老下限一致。
     *
     * <p>{@code reason} 只用于可读性 / 调试 —— A1 不按死因记账，A3 做家族与战史时在这儿分账。</p>
     */
    private void removeResidents(int cityId, int count, String reason) {
        List<Resident> roster = residentsByCity.get(cityId);
        if (roster == null || count <= 0) {
            syncPopulation(cityId);
            return;
        }
        int removable = Math.min(count, Math.max(0, roster.size() - 1));
        for (int i = 0; i < removable; i++) {
            roster.remove(roster.size() - 1);
        }
        syncPopulation(cityId);
    }

    /**
     * 名册入口 ③：城破易主，整批改归属。{@link Resident#cityId} 是 final，所以用同 id / 同名字 /
     * 同生日 / 同职业重建一个只换城的副本 —— 居民编号和历史（生日）原样保留，不会因为换城
     * 变成「另一个人」。
     *
     * <p>当前 A1 的 {@code captureCity} 是城对象原地换 {@code polityId}，城 id 不变，
     * 所以 tick 里没有跨城迁移的调用点；这个入口按设计留好，A2 / A3 处理屠城幸存者、
     * 难民潮时直接用。</p>
     */
    private void transferResidents(int fromCityId, int toCityId) {
        if (fromCityId == toCityId || !cities.containsKey(toCityId)) {
            return;
        }
        List<Resident> from = residentsByCity.get(fromCityId);
        if (from == null || from.isEmpty()) {
            syncPopulation(fromCityId);
            syncPopulation(toCityId);
            return;
        }
        List<Resident> to = residentsByCity.computeIfAbsent(toCityId, id -> new ArrayList<>());
        for (Resident resident : from) {
            to.add(new Resident(resident.id, toCityId, resident.name, resident.duty, resident.bornDay));
        }
        from.clear();
        syncPopulation(fromCityId);
        syncPopulation(toCityId);
    }

    /** 人口只能由名册同步写：{@code population = max(1, 名册人数)}。 */
    private void syncPopulation(int cityId) {
        City city = cities.get(cityId);
        if (city == null) {
            return;
        }
        List<Resident> roster = residentsByCity.get(cityId);
        city.population = Math.max(1, roster == null ? 0 : roster.size());
    }

    /** 名册人数；没有名册返回 0。内部用，不拷贝。 */
    private int rosterSize(int cityId) {
        List<Resident> roster = residentsByCity.get(cityId);
        return roster == null ? 0 : roster.size();
    }

    // ---------------------------------------------------------------- 野兽层（ADR 0024）

    /** 野兽表（羊 / 狼 / 袭城强盗）。生成、决策、袭城都从这一张表走。 */
    public CreatureLedger creatures() {
        return creatures;
    }

    /**
     * 野兽咬死一个居民（ADR 0024 第 3 节：落名册，同步人口）。
     *
     * <p>走名册的唯一入口 {@link #removeResidents}，**不许**任何代码绕过它直接改
     * {@code city.population}。咬到士兵时一并扣该城驻军，让「兵死了但兵还在」不发生。</p>
     *
     * @param damage 这次命中的伤害；够不上 {@link SimRules#RESIDENT_HIT_POINTS} 就不算咬死
     * @return 被咬死的那个居民；咬不死（伤害不够 / 城里只剩最后一个人）返回 {@code null}
     */
    public Resident biteResident(int cityId, float damage) {
        if (damage < SimRules.RESIDENT_HIT_POINTS) {
            return null;
        }
        List<Resident> roster = residentsByCity.get(cityId);
        if (roster == null || roster.size() <= 1) {
            return null; // 名册底线：城再空也留一个人
        }
        Resident victim = roster.get(roster.size() - 1);
        removeResidents(cityId, 1, "被野兽咬死");
        City city = cities.get(cityId);
        if (city != null && victim.duty == ResidentDuty.SOLDIER) {
            city.troops = Math.max(0, city.troops - 1);
        }
        return victim;
    }

    /**
     * 驻军打死一个士兵（野兽 / 强盗的击杀是要付代价的：ADR 0024 第 3 节）。
     *
     * <p>同样走名册入口（{@link #removeResident}，它内部调 {@code syncPopulation}），
     * 再按被杀者的军人身份扣该城驻军。</p>
     *
     * @return 被杀的士兵；城没兵或名册里没有士兵时返回 {@code null}
     */
    public Resident killSoldier(int cityId) {
        City city = cities.get(cityId);
        if (city == null || city.troops <= 0) {
            return null;
        }
        List<Resident> roster = residentsByCity.get(cityId);
        if (roster == null) {
            return null;
        }
        for (Resident resident : roster) {
            if (resident.duty != ResidentDuty.SOLDIER) {
                continue;
            }
            Resident victim = removeResident(resident.id);
            if (victim != null) {
                city.troops = Math.max(0, city.troops - 1);
                return victim;
            }
        }
        return null;
    }

    /**
     * 离 {@code (x, z)} 最近、且在 {@code radius} 格内的居民（含他的固定撒点坐标）。
     *
     * <p>位置照 {@link ResidentPlacement} 的口径从城中心撒出来，跟
     * {@link #activeResidentSpots} 是同一套数，所以「野兽看到的」和「发给客户端的」是同一处。</p>
     */
    public ResidentSpot nearestResident(double x, double z, double radius) {
        double radiusSq = Math.max(0.0d, radius) * Math.max(0.0d, radius);
        // 先用城中心筛一遍：居民离城中心最多 ResidentPlacement.MAX_OFFSET，够不着整座城就不用逐个算。
        double reach = Math.max(0.0d, radius) + ResidentPlacement.MAX_OFFSET;
        double reachSq = reach * reach;
        ResidentSpot best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : cities.values()) {
            double cityDx = city.x - x;
            double cityDz = city.z - z;
            if (cityDx * cityDx + cityDz * cityDz > reachSq) {
                continue;
            }
            List<Resident> roster = residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            for (Resident resident : roster) {
                double rx = ResidentPlacement.x(city.id, resident.id, city.x, territory);
                double rz = ResidentPlacement.z(city.id, resident.id, city.z, territory);
                double dx = rx - x;
                double dz = rz - z;
                double distSq = dx * dx + dz * dz;
                if (distSq > radiusSq) {
                    continue;
                }
                if (distSq < bestSq) {
                    bestSq = distSq;
                    best = new ResidentSpot(resident, rx, rz);
                }
            }
        }
        return best;
    }

    /** 离 {@code (x, z)} 最近、且在 {@code radius} 格内的城；没有返回 {@code null}。 */
    public City nearestCity(double x, double z, double radius) {
        double radiusSq = Math.max(0.0d, radius) * Math.max(0.0d, radius);
        City best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : cities.values()) {
            double dx = city.x - x;
            double dz = city.z - z;
            double distSq = dx * dx + dz * dz;
            if (distSq <= radiusSq && distSq < bestSq) {
                bestSq = distSq;
                best = city;
            }
        }
        return best;
    }

    /** 补种：一天、一个物种一条，别每头一条刷屏。 */
    public void emitCreatureSpawned(CreatureSpecies species, int count) {
        emit(SimEventKind.CREATURE_SPAWNED, 0, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_CREATURE_SPAWNED, speciesKey(species), count);
    }

    /** 野兽死亡（被士兵 / 被同类吃掉）。坐标用世界格（浮点），写进事件时取整。 */
    public void emitCreatureKilled(Creature creature, String cause, double x, double z) {
        emit(SimEventKind.CREATURE_KILLED, 0, 0, floor(x), floor(z),
                SimEvent.KEY_CREATURE_KILLED, speciesKey(creature.species), cause);
    }

    /** 世界格坐标取整成事件里的格坐标。 */
    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    /** 野兽咬死了居民：带城与被咬者名字。 */
    public void emitCreatureKilledResident(Creature creature, Resident victim) {
        emit(SimEventKind.CREATURE_KILLED_RESIDENT, cityPolity(victim.cityId), 0,
                cityX(victim.cityId), cityZ(victim.cityId),
                SimEvent.KEY_CREATURE_KILLED_RESIDENT, speciesKey(creature.species), victim.name,
                cityName(victim.cityId));
    }

    /** 野兽种类的语言键（item 296：日志参数传键，客户端翻成人话）。 */
    static String speciesKey(CreatureSpecies species) {
        return "worldbox.species." + species.key();
    }

    /** 袭城结果的语言键（击退 / 被抢 / 没打起来）。 */
    static String raidOutcomeKey(CreatureRaid.RaidOutcome outcome) {
        return "worldbox.raid.outcome." + outcome.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** 强盗袭城预警：城被点了名，队伍还没到（{@link SimRules#CREATURE_RAID_WARN_DAYS} 天后才上路）。 */
    public void emitRaidWarned(CreatureRaid raid, City city) {
        emit(SimEventKind.RAID_WARNED, cityPolity(city.id), 0, city.x, city.z,
                SimEvent.KEY_RAID_WARNED, city.name, SimRules.CREATURE_RAID_WARN_DAYS);
    }

    /** 强盗袭城开始（队伍上路了）。 */
    public void emitRaidStarted(CreatureRaid raid, City city) {
        emit(SimEventKind.RAID_STARTED, cityPolity(city.id), 0, city.x, city.z,
                SimEvent.KEY_RAID_STARTED, city.name, raid.remaining);
    }

    /** 强盗袭城结束（结果：击退 / 被抢）。城已不在时坐标记成不适用。 */
    public void emitRaidEnded(CreatureRaid raid, City city) {
        emit(SimEventKind.RAID_ENDED, city == null ? 0 : cityPolity(city.id), 0,
                city == null ? SimEvent.NO_POS : city.x,
                city == null ? SimEvent.NO_POS : city.z,
                SimEvent.KEY_RAID_ENDED, city == null ? "worldbox.log.no_city" : city.name,
                raidOutcomeKey(raid.outcome));
    }

    /** 强盗在袭城里打死居民：仍走「野兽咬死居民」这一条记账。 */
    public void emitRaidResidentKilled(CreatureRaid raid, Resident victim, City city) {
        emit(SimEventKind.CREATURE_KILLED_RESIDENT, cityPolity(victim.cityId), 0, city.x, city.z,
                SimEvent.KEY_CREATURE_KILLED_RESIDENT, speciesKey(CreatureSpecies.BANDIT), victim.name,
                city.name);
    }

    // ---------------------------------------------------------------- 天灾（Item 317）

    /**
     * 天灾死亡（Item 317）：受灾城里死一批人。
     *
     * <p>跟 {@link #biteResident} 同一条名册口径 —— 从名册尾部（最新出生的）开始减、
     * 城再空也至少留一个人、人口只由 {@link #syncPopulation} 写。死掉的若是士兵，
     * <b>当场</b>扣该城驻军：每日重算虽然会按人口把差额补回来，但那要等到第二天，
     * 中间这段时间就是「兵死了兵还在」。</p>
     *
     * <p>不走 {@link #removeResidents} 是因为它不告诉调用方死的是谁、什么职务，
     * 而天灾要按职务扣驻军、还要把死者记进死亡账本。</p>
     *
     * @param count 想死几个；超过名册底线（只剩 1 人）的部分被截断
     * @return 真的死了的那几个（摘的顺序），调用方拿去记死亡账本；一个都没死返回空表
     */
    public List<Resident> disasterDeaths(int cityId, int count) {
        List<Resident> roster = residentsByCity.get(cityId);
        City city = cities.get(cityId);
        if (roster == null || city == null || count <= 0) {
            return List.of();
        }
        int removable = Math.min(count, Math.max(0, roster.size() - 1));
        if (removable <= 0) {
            return List.of();
        }
        List<Resident> dead = new ArrayList<>(removable);
        int soldiers = 0;
        for (int i = 0; i < removable; i++) {
            Resident victim = roster.remove(roster.size() - 1);
            dead.add(victim);
            if (victim.duty == ResidentDuty.SOLDIER) {
                soldiers++;
            }
        }
        if (soldiers > 0) {
            city.troops = Math.max(0, city.troops - soldiers);
        }
        syncPopulation(cityId);
        return dead;
    }

    /** 火灾记账（Item 317）：半径 {@code radius}、死 {@code deaths} 人、烧掉 {@code burnt} 格可燃方块。 */
    public void emitDisasterFire(int polityId, int x, int z, int radius, int deaths, int burnt) {
        emit(SimEventKind.DISASTER_FIRE, polityId, 0, x, z, SimEvent.KEY_DISASTER_FIRE,
                radius, deaths, burnt);
    }

    /** 地震记账（Item 317）：半径 / 强度 / 死亡人数 / 震毁的建筑格数。 */
    public void emitDisasterQuake(int polityId, int x, int z, int radius, int strength,
                                  int deaths, int buildings) {
        emit(SimEventKind.DISASTER_QUAKE, polityId, 0, x, z, SimEvent.KEY_DISASTER_QUAKE,
                radius, strength, deaths, buildings);
    }

    /** 瘟疫记账（Item 317）：这一天死 {@code deaths} 人、还有 {@code sick} 人在病中（跨城合计，不给坐标）。 */
    public void emitDisasterPlague(int deaths, int sick) {
        emit(SimEventKind.DISASTER_PLAGUE, 0, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_DISASTER_PLAGUE, deaths, sick);
    }

    /** 城所属王国的编号（城不在了给 0）：事件的 polityId 一栏要填它，别把城号当王国号。 */
    private int cityPolity(int cityId) {
        City city = cities.get(cityId);
        return city == null ? 0 : city.polityId;
    }

    /** 城坐标（城不在了给 0，事件里至少不会是坏数）。 */
    private int cityX(int cityId) {
        City city = cities.get(cityId);
        return city == null ? 0 : city.x;
    }

    /** 城坐标（城不在了给 0）。 */
    private int cityZ(int cityId) {
        City city = cities.get(cityId);
        return city == null ? 0 : city.z;
    }

    /** 城名（城不在了给空串，文案里就是「空城」）。 */
    private String cityName(int cityId) {
        City city = cities.get(cityId);
        return city == null ? "空城" : city.name;
    }

    /** 从开局到现在一共打过多少场仗（含已从 {@link #drainBattles()} 取走的）。 */
    public int battleTotal() {
        return battleTotal;
    }

    /**
     * 最近 {@link #BATTLE_HISTORY_LIMIT} 场战斗，最早的在前。**只读副本，取走不清空**，
     * 给调试指令抄日志用；需要「消费一次」的语义请用 {@link #drainBattles()}。
     */
    List<Battle> battleHistory() {
        return List.copyOf(battleHistory);
    }

    // ---------------------------------------------------------------- 契约外的小工具

    /** 玩家王国 id，0 表示还没定。AI 之间才会自动宣战，玩家王国默认不被打。 */
    public int playerPolityId() {
        return playerPolityId;
    }

    /**
     * 直接改两国关系（调试指令 / 测试 / M3 的玩家外交都走它）。写入是对称的：
     * {@code setStance(a,b,WAR)} 之后 {@code stance(b,a)} 也是 WAR。
     *
     * <p>契约 §「SimControl」没有这个方法（AI 自己走 {@code TENSION → WAR}），但测试要「两城宣战」，
     * 调试也要能手搓战争，所以放在契约外，见 REPORT。</p>
     *
     * @throws IllegalArgumentException 王国不存在，或把某国跟自己设成非 ALLIANCE
     */
    public void setStance(int polityA, int polityB, Stance stance) {
        if (polityA == polityB) {
            if (stance != Stance.ALLIANCE) {
                throw new IllegalArgumentException("自己跟自己只能是 ALLIANCE，收到 " + stance);
            }
            return;
        }
        if (!polities.containsKey(polityA) || !polities.containsKey(polityB)) {
            throw new IllegalArgumentException("王国 #" + polityA + " 或 #" + polityB + " 不存在");
        }
        long key = SimRules.stanceKey(polityA, polityB);
        Stance before = stances.getOrDefault(key, Stance.PEACE);
        if (stance == Stance.PEACE) {
            // PEACE 是默认值，直接删掉省内存
            stances.remove(key);
            tensionSince.remove(key);
            warDelay.remove(key);
        } else {
            stances.put(key, stance);
        }
        // item 97：关系变化留一条事件（只有「真的变了」才记，反复设同一个值不会刷屏）
           if (stance == Stance.WAR && before != Stance.WAR) {
               emit(SimEventKind.WAR_DECLARED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                       SimEvent.KEY_WAR_DECLARED, polityName(polityA), polityName(polityB));
                beginWarLedger(key);
           } else if (before == Stance.WAR && stance != Stance.WAR) {
            emit(SimEventKind.WAR_ENDED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                    SimEvent.KEY_WAR_ENDED, polityName(polityA), polityName(polityB));
        }
        if (stance == Stance.ALLIANCE) {
            diplomacy.formAlliance(polityA, polityB, day, polityName(polityA),
                    polities.get(polityA).colorArgb);
            emit(SimEventKind.ALLIANCE_FORMED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                    SimEvent.KEY_ALLIANCE_FORMED, polityName(polityA), polityName(polityB));
        }
    }

    /** 指定哪个王国是玩家的。设了之后它不会被 AI 自动宣战。 */
    public void setPlayerPolity(int polityId) {
        if (polityId != 0 && !polities.containsKey(polityId)) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        this.playerPolityId = polityId;
    }

    /**
     * 这个玩家 UUID 名下的王国 id，0 表示还没有。
     *
     * <p>Item 65 加的只读查询：名牌拿它去找玩家皮肤，模拟逻辑不看它。</p>
     */
    public int playerPolityId(String playerUuid) {
        if (playerUuid == null || playerUuid.isBlank()) {
            return 0;
        }
        Integer id = playerPolities.get(playerUuid);
        return id == null ? 0 : id;
    }

    /**
     * 把这个王国记到某个玩家 UUID 名下，同时把王国自己的 {@code playerUuid} 写上，
     * 这样快照里的王国就带着「哪块皮肤」。不改变 {@link #playerPolityId()}。
     */
    public void bindPlayerPolity(String playerUuid, int polityId) {
        if (playerUuid == null || playerUuid.isBlank()) {
            return;
        }
        Polity polity = polities.get(polityId);
        if (polity == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        playerPolities.put(playerUuid, polityId);
        polity.playerUuid = playerUuid;
    }

    /** 新城间距（格），契约要求做成配置项。 */
    public int settleMinDistance() {
        return settleMinDistance;
    }

    @Override
    public void setSettleMinDistance(int blocks) {
        if (blocks < MIN_SETTLE_DISTANCE || blocks > MAX_SETTLE_DISTANCE) {
            throw new IllegalArgumentException("新城间距必须在 " + MIN_SETTLE_DISTANCE + "~"
                    + MAX_SETTLE_DISTANCE + " 格之间，收到 " + blocks);
        }
        this.settleMinDistance = blocks;
    }

    /** 军队每天走几格（格/天），默认 {@link SimRules#MARCH_SPEED_DEFAULT}。 */
    @Override
    public int marchSpeed() {
        return marchSpeed;
    }

    /**
     * 设军队每天走几格（格/天）。配置项 {@code sim.marchSpeedBlocksPerDay} 改的就是它。
     * 行军天数 ≈ Chebyshev 城距 / 本值（向上取整），所以调大了接敌更快。
     *
     * @throws IllegalArgumentException 不在 {@link SimRules#MARCH_SPEED_MIN} ~
     *                                  {@link SimRules#MARCH_SPEED_MAX} 之间
     */
    public void setMarchSpeed(int blocksPerDay) {
        if (blocksPerDay < SimRules.MARCH_SPEED_MIN || blocksPerDay > SimRules.MARCH_SPEED_MAX) {
            throw new IllegalArgumentException("行军速度必须在 " + SimRules.MARCH_SPEED_MIN + "~"
                    + SimRules.MARCH_SPEED_MAX + " 格/天之间，收到 " + blocksPerDay);
        }
        this.marchSpeed = blocksPerDay;
    }

    /** 这个世界 seed（{@code SimHost} 用它派生同存档一致的 seed）。 */
    public long seed() {
        return seed;
    }

    /**
     * 粮食 +10% 的科技阈值。{@code SimHost} 从 {@code Config.SIM_TECH_FOOD_THRESHOLD} 读来覆盖默认值；
     * 测试不碰它就用 {@link SimRules#TECH_FOOD_THRESHOLD}。
     */
    void setTechFoodThreshold(int threshold) {
        if (threshold < 1) {
            throw new IllegalArgumentException("科技阈值必须 &gt;= 1，收到 " + threshold);
        }
        this.techFoodThreshold = threshold;
    }

    /** 当前的科技阈值，调试面板与测试用。 */
    public int techFoodThreshold() {
        return techFoodThreshold;
    }

    /**
     * 这个格子能不能建城（出界 / 水 / 坡太陡 / 已经有城都给 false）。{@code SimHost} 开局选址用。
     */
    public boolean isSettleable(int x, int z) {
        if (!isSiteLegal(x, z)) {
            return false;
        }
        for (City existing : cities.values()) {
            if (existing.x == x && existing.z == z) {
                return false;
            }
        }
        return true;
    }

    /**
     * 建城但跳过间距检查。只给 {@code SimHost} 放开局第一座城用（那时还没有别的城可以比距离）；
     * 其余所有建城都必须走 {@link #foundCity(int, int, int, int, String)}。
     */
    public int foundCityForce(int polityId, int x, int z, int population, String name) {
        return foundCityInternal(polityId, x, z, population, name, false);
    }

    /**
     * 自动推进的节拍器：每调一次代表过了一个服务端 tick，按当前速度往账本里攒单位；
     * 攒够 {@link #TICKS_PER_DAY_AT_1X} 就返回 {@code true}（调用方随后 {@link #tick()} 推一天）。
     * 暂停（速度 0）时永远返回 {@code false}，并把零头清掉。
     *
     * <p>之所以用 tick 账本而不是墙钟：同样 N 个 tick，8× 推进的日数正好是 1× 的 8 倍，
     * 单测能钉死；服务器掉 TPS 时也不会为了追墙钟一口气连推好几天。</p>
     */
    public boolean pollAdvance() {
        if (speed <= 0) {
            advanceUnits = 0;
            return false;
        }
        advanceUnits += speed;
        if (advanceUnits < TICKS_PER_DAY_AT_1X) {
            return false;
        }
        // 最高 8× 时 advanceUnits 最多 47，减一次就落到 0..7，一 tick 最多推一天。
        advanceUnits -= TICKS_PER_DAY_AT_1X;
        return true;
    }

    /**
     * 给定速度档和 tick 数，算出应推进的模拟日数（向下取整）。与 {@link #pollAdvance()}
     * 的账本口径一致：从零开始数，每 {@link #TICKS_PER_DAY_AT_1X} 个「单位」一天，
     * 每 tick 加 {@code speed} 个单位。
     *
     * <p>{@code daysForTicks(8, n) == 8 * daysForTicks(1, n)}（n 是 40 的整数倍时严格成立）。</p>
     */
    static int daysForTicks(int speed, long ticks) {
        if (speed <= 0 || ticks <= 0L) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, ticks * (long) speed / TICKS_PER_DAY_AT_1X);
    }

    /** 还没补完的跳跃天数（{@code /worldbox time jump} 大跳排队那部分）。 */
    public int pendingJumpDays() {
        return pendingJumpDays;
    }

    /** 往跳跃队列里追加天数（只加，不立刻推）。 */
    void enqueueJumpDays(int days) {
        if (days <= 0) {
            return;
        }
        long sum = (long) pendingJumpDays + days;
        pendingJumpDays = (int) Math.min(Integer.MAX_VALUE, sum);
    }

    /**
     * 从跳跃队列里取走最多 {@code maxDays} 天，返回实际取走的数量；调用方负责真的推进这些天。
     * 先取后推：推到一半抛异常也不会把同一批天数再推一次。
     */
    int takeJumpDays(int maxDays) {
        int take = Math.min(Math.max(0, maxDays), pendingJumpDays);
        pendingJumpDays -= take;
        return take;
    }

    // ---------------------------------------------------------------- 主循环

    /**
     * 推进一天。只在服务端主线程调（{@code ServerTickEvent.Post}）。一天 = 一 tick。
     *
     * <p>顺序固定：①每座城结算粮食/人口/幸福/科技/等级 → ②重算驻军 → ③军队行军与战斗 →
     * ④自动分城 → ⑤AI 外交与宣战 → ⑥AI 出兵。顺序固定是为了确定性。</p>
     */
    public void tick() {
        day++;
        lastAdvanceMillis = System.currentTimeMillis();

        // ⓪ 停战到期回 PEACE（item 99）；放在城市结算之前，免得幸福还按 WAR 算一天
        updateTruces();
        // ⓪b 战争超时（item 310）：拖太久还没打出结果就按僵持和谈收场，别让两国永远挂在 WAR
        expireWars();

        // ① 城市日常结算
        for (City city : cities.values()) {
            updateCityDaily(city);
        }

        // ② 驻军重算（要扣掉在外行军的兵，避免一支兵算两次）
        Map<Integer, Integer> outStrength = new LinkedHashMap<>();
        for (Army army : armies.values()) {
            outStrength.merge(army.homeCityId, army.strength, Integer::sum);
        }
        for (City city : cities.values()) {
            int garrison = SimRules.garrisonForPopulation(city.population, city.policy);
            int full = SimRules.garrisonWithTribute(garrison, city.tributeDelta,
                    outStrength.getOrDefault(city.id, 0));
            // item 310：满编不再是「今天就有」——阵亡记的欠账一天只补一部分
            city.troops = replenishTroops(city.id, full);
        }

        // ②-b 兵民分工：这次同步用的是当天最终的驻军数（① 里那次是拿昨天的数定的），
        // 只重排职业、不动人口，幂等。
        syncResidentDuties();

        // ③ 军队行军 / 战斗
        updateArmies();

        // ③b 灭国结算（item 99）：战斗里只登记，出了遍历再删集合，避免 ConcurrentModificationException
        flushEliminations();

        // ④ 自动分城
        updateExpansion();

        // ⑤ AI 外交
        if (day % SimRules.AI_DIPLOMACY_PERIOD == 0L) {
            updateAiDiplomacy();
        }

        // ⑤b 信箱外交：备战倒计时转 WAR、联盟涨级、附庸上缴、信件过期、声望自然增长。
        // 独立于 ⑤，两边写的是不同的表（AI 只认自己写过的 tensionSince，见 DiplomacyOffice 的类注释）。
        diplomacy.dailyTick(this);

        // ⑥ AI 出兵
        updateAiArmies();

        // ⑦ 王国兵力汇总（给界面与外交判定用）
        recomputePolityTroops();

        // ⑧ 粮库收口：战斗的平民伤亡（③）和自动分城的迁出（④）都会在当日城市结算之后改人口，
        // 统一按 tick 结束时的人口再压一次「最多存 30 天口粮」——否则 G-POP-2 的
        // city.food <= population * FOOD_STORE_MAX_DAYS 会在战后那一天瞬间破掉。
        for (City city : cities.values()) {
            long foodLimit = (long) city.population * SimRules.FOOD_STORE_MAX_DAYS;
            if (city.food > foodLimit) {
                city.food = (int) Math.min(foodLimit, Integer.MAX_VALUE);
            }
        }

        // ⑨ 野兽层（ADR 0024）：插在最后。① 的名字对账、② 的驻军重算、⑧ 的粮库收口都跑完了，
        // 野兽的伤亡才改名册，同一天里两处不会互相覆盖。顺序固定是为了确定性，不许往前挪。
        creatureTicks++;
        creatures.tick(this, creatureTicks);

        // ⑩ 成就与终局（item 302）：放最后 —— 人口、联盟、灭国都结算完了，
        // 同一天里不会判到半截状态。
        updateAchievements();
        evaluateEnding();
    }

    // ---------------------------------------------------------------- ① 城市日常

    private void updateCityDaily(City city) {
        // 名册是人口的真身：City 刚构造 / 手改档 / 外部直接写 population 时，先按人口缓存把名册对平。
        // 对完账之后，今天的每一次「人口增减」都落在名册上，tick 结束时两者一定相等。
        int rosterBefore = rosterSize(city.id);
        if (rosterBefore != city.population) {
            if (rosterBefore < city.population) {
                addResidents(city.id, city.population - rosterBefore);
            } else {
                removeResidents(city.id, rosterBefore - city.population, "对账");
            }
        }
        int popBefore = city.population;
        int tierBefore = city.tier;

        // --- 粮食：产出 - 消耗，净结余进库存
        double yield = terrain.foodYield(city.x, city.z);
        double perCapita = SimRules.FOOD_PER_CAPITA * yield;
        if (city.tech >= techFoodThreshold) {
            perCapita *= 1.0d + SimRules.TECH_FOOD_BONUS;
        }
        int produced = (int) Math.floor(city.population * perCapita);
        // 城策只在这里乘一个系数；扩张档系数 1.0，乘 1.0 在 IEEE 下逐位不变。
        int consumed = (int) Math.floor(city.population * SimRules.FOOD_CONSUMPTION_PER_CAPITA
                * SimRules.foodConsumptionMultiplier(city.policy));
        // 用 long 累加：旧存档的 food 可能已接近 int 上限，直接 += 会溢出成负数触发假饥荒。
        long foodAfter = (long) city.food + produced - consumed;
        city.food = (int) Math.max(Integer.MIN_VALUE, Math.min(foodAfter, Integer.MAX_VALUE));

        // --- 战争标记：本国与任何别国处于 WAR
        boolean atWar = isAtWar(city.polityId);

        // --- 人口：logistic 增长，承载上限按地形肥力算
        int capacity = SimRules.capacityFor(yield);
        if (city.food > 0) {
            double room = 1.0d - (double) city.population / capacity;
            int gain;
            if (room <= 0.0d) {
                gain = 0;
                city.growthResidue = 0.0d;
            } else {
                double perDay = city.population * SimRules.GROWTH_RATE
                        * city.happiness / 100.0d * room
                        * SimRules.growthMultiplier(city.policy);
                if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                    // 拓荒期：人口还没到分城门槛的新城，保留「每天至少 1 人」的起步条款。
                    // 只按比例涨的话，十来人的殖民地一天连 0.1 人都不到，永远长不到 50 人，
                    // 分城链就断在第一代、全图铺不开。零头清零，免得拓荒期攒下的余量在越线
                    // 那天额外跳一人。
                    gain = Math.max(1, (int) Math.ceil(perDay));
                    city.growthResidue = 0.0d;
                } else {
                    // 成年城：按连续速率攒零头（见 City#growthResidue）。人口越多涨得越快这条
                    // 关系必须留住，否则开局的兵力差会被「人人每天 +1」拉平。
                    city.growthResidue += perDay;
                    gain = (int) Math.floor(city.growthResidue);
                    city.growthResidue -= gain;
                }
            }
            addResidents(city.id, Math.max(0, gain));
        } else {
            int loss = Math.max(1, city.population / SimRules.FAMINE_DIVISOR);
            removeResidents(city.id, loss, "饥荒");
        }

        // --- 超承载回流：旧存档 / 战斗 / 分城后的存量每天回落一点
        if (city.population > capacity) {
            int over = city.population - capacity;
            int back = Math.max(1, (int) Math.ceil(over * SimRules.OVERCAPACITY_SHRINK));
            removeResidents(city.id, back, "超容");
        }

        // --- 人口里程碑（item 97）：100 / 500 / 1000，只报「往上跨过」的那一次
        notePopulationMilestones(city, popBefore);

        // --- 粮库上限：最多存这么多天的口粮（population 用更新后的当日值；food 仍可为负）
        long foodLimit = (long) city.population * SimRules.FOOD_STORE_MAX_DAYS;
        if (city.food > foodLimit) {
            city.food = (int) Math.min(foodLimit, Integer.MAX_VALUE);
        }

        // --- 幸福
        int happiness = city.happiness;
        if (city.food > 0) {
            happiness += SimRules.HAPPINESS_FOOD_GAIN;
        } else {
            happiness += SimRules.HAPPINESS_FAMINE_LOSS;
        }
        if (atWar) {
            happiness += SimRules.HAPPINESS_WAR_LOSS;
        }
        // 幸福上限跟肥力走：地产越好封顶越高，贫瘠地 60~80、缺粮再往下掉到 0。
        city.happiness = Math.min(SimRules.happinessCapFor(yield), SimRules.clampHappiness(happiness));

        // --- 科技：攒到「粮食 +10%」的阈值就封顶（阈值可配，默认 100），不再无限上涨。
        //     封顶值 = 阈值，科技正好停在解锁 +10% 粮产那一点上：从此有用途，也不再是纯累加的读数。
        //     增量按天攒整数点（满幸福每 TECH_DAYS_PER_POINT 天 1 点、幸福不满格按比例放慢），
        //     阈值 100 就是满幸福 2000 天到顶：单局 7200 天里科技线占三成，不再是开局的零头。
        int techCap = Math.max(0, techFoodThreshold);
        long cityAge = day - city.foundedDay;
        if (cityAge > 0L && cityAge % SimRules.techDaysPerPoint(city.happiness) == 0L) {
            city.tech = Math.min(techCap, city.tech + 1);
        }

        // --- 等级 / 城墙
        city.tier = SimRules.tierForPopulation(city.population);
        city.walls = SimRules.wallsForTier(city.tier);

        if (city.tier != tierBefore) {
            growthQueue.add(new CityGrowth(city.id, popBefore, city.population, tierBefore, city.tier));
        }

        // --- 兵民分工：人口 / 兵源算完后按 id 升序重排职业（幂等）。
        // 这里读到的是昨天的驻军数，tick ② 重算驻军后还会再同步一次 —— 那次才是当天的最终值；
        // 但直接调 updateCityDaily 的地方（测试 / 手动结算）也能立刻拿到一致的职业。
        syncDuties(city);
    }

    // ---------------------------------------------------------------- ③ 军队

    private void updateArmies() {
        if (armies.isEmpty()) {
            return;
        }
        // 先收集要删的 id，避免遍历中改 map（确定性：按 id 升序删）
        List<Integer> dead = null;
        for (Army army : armies.values()) {
            if (army.strength <= 0) {
                if (dead == null) {
                    dead = new ArrayList<>();
                }
                dead.add(army.id);
                continue;
            }
            if (army.targetCityId == 0) {
                continue; // 原地待命
            }
            City target = cities.get(army.targetCityId);
            if (target == null) {
                army.targetCityId = 0;
                army.marching = false;
                continue;
            }
            if (army.x == target.x && army.z == target.z) {
                army.marching = false;
                resolveBattle(army, target);
                if (army.strength <= 0) {
                    if (dead == null) {
                        dead = new ArrayList<>();
                    }
                    dead.add(army.id);
                }
                continue;
            }
            // 行军：Chebyshev 距离，一天最多走 marchSpeed 格（斜着也算一格）。
            // 一天只打一仗：到城下就结算并停下，剩下的步子留到明天（接敌天数 ≈ 城距 / 速度）。
            for (int step = 0; step < marchSpeed && army.strength > 0; step++) {
                army.marching = true;
                army.x += Integer.signum(target.x - army.x);
                army.z += Integer.signum(target.z - army.z);
                if (army.x == target.x && army.z == target.z) {
                    army.marching = false;
                    resolveBattle(army, target);
                    break;
                }
            }
            if (army.strength <= 0) {
                if (dead == null) {
                    dead = new ArrayList<>();
                }
                dead.add(army.id);
            }
        }
        if (dead != null) {
            for (int id : dead) {
                armies.remove(id);
            }
        }
    }

    /**
     * 一场战斗的结算。攻方 = 军队，守方 = 城的驻军（城墙加成 30%/道）。
     * 扰动取自 {@code new Random(SimRules.mix(seed, day, x, z))}，同一天同一格结果固定。
     *
     * <p><b>联盟等级加成（外交第二批）</b>：3 级护甲乘守方 {@code defense}、4 级伤害乘攻方
     * {@code attack}、5 级单位等级按 {@link SimRules#ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS} 折算攻守双方战力；
     * 攻守各按自己所在联盟的等级取，不在任何联盟里走 {@link AllianceBonuses#NONE}（乘 1.0）。
     * 顺序固定为「先算 jitter，再乘联盟加成」，jitter 是 ±{@link SimRules#COMBAT_JITTER} 随机补正，
     * 乘在加成之上不影响同 seed 同天同格的可复现性。</p>
     */
    private void resolveBattle(Army army, City target) {
        int attackerPolity = army.polityId;
        int defenderPolity = target.polityId;
        if (attackerPolity == defenderPolity) {
            // 城已经是自己的了（战役途中被友军拿下）：军队并入守军，解散
            target.troops += army.strength;
            army.strength = 0;
            return;
        }

        // 攻守各取自己所在联盟的等级加成；没联盟就是 NONE（乘 1.0，结果与接线前一位不差）
        AllianceBonuses attackerBonuses = allianceBonusesOf(attackerPolity);
        AllianceBonuses defenderBonuses = allianceBonusesOf(defenderPolity);

        Random rng = new Random(SimRules.mix(seed, day, target.x, target.z));

        double attackJitter = 1.0d + (rng.nextDouble() * 2.0d - 1.0d) * SimRules.COMBAT_JITTER;
        double defendJitter = 1.0d + (rng.nextDouble() * 2.0d - 1.0d) * SimRules.COMBAT_JITTER;

        // 顺序固定：先 jitter、再乘联盟加成；NONE 时两个乘数都是 1.0，等价于旧公式
        double attack = army.strength * attackJitter * attackerBonuses.attackMultiplier();
        double defense = target.troops * (1.0d + SimRules.WALL_DEFENSE_BONUS * target.walls)
                * defendJitter * defenderBonuses.defenseMultiplier()
                * SimRules.defenseMultiplier(target.policy);

        int attackerLosses;
        int defenderLosses;
        if (attack >= defense) {
            // 攻方占优：守方损失按攻守比例放大，攻方按比例减少
            double share = attack + defense <= 0.0d ? 1.0d : defense / (attack + defense);
            attackerLosses = (int) Math.round(army.strength * share * 0.5d);
            defenderLosses = target.troops;
        } else {
            double share = attack + defense <= 0.0d ? 0.0d : attack / (attack + defense);
            attackerLosses = army.strength;
            defenderLosses = (int) Math.round(target.troops * share * 0.5d);
        }
        // 至少掉 1 兵、至多掉光
        attackerLosses = clamp(attackerLosses, 0, army.strength);
        defenderLosses = clamp(defenderLosses, 0, target.troops);

        army.strength -= attackerLosses;
        target.troops -= defenderLosses;

        // item 310：阵亡的兵不再「第二天按人口白捡回来」——记成欠账，每天只补一小部分。
        // 攻方记在出发城，守方记在被攻的城；城池易主前记，跟着城一起走。
        addManpowerDebt(army.homeCityId, attackerLosses);
        addManpowerDebt(target.id, defenderLosses);

        // 守城兵是从百姓里抽的：阵亡的兵带走一批人口（契约 §6 要求「败方人口减少」）。
        // 人口掉了 tier/walls 要立刻跟着重算，不然不变量 4（tier 与人口映射恒定）会短暂破掉。
        if (defenderLosses > 0) {
            int popBefore = target.population;
            int tierBefore = target.tier;
            int civilianLoss = Math.max(1, defenderLosses * SimRules.CIVILIAN_LOSS_PER_SOLDIER);
            removeResidents(target.id, civilianLoss, "战死");
            target.tier = SimRules.tierForPopulation(target.population);
            target.walls = SimRules.wallsForTier(target.tier);
            if (target.tier != tierBefore) {
                growthQueue.add(new CityGrowth(target.id, popBefore, target.population,
                        tierBefore, target.tier));
            }
        }

        boolean captured = target.troops <= 0 && army.strength > 0;
        if (captured) {
            captureCity(target, army);
            emit(SimEventKind.CITY_CAPTURED, attackerPolity, defenderPolity, target.x, target.z,
                    SimEvent.KEY_CITY_CAPTURED,
                    target.name, polityName(attackerPolity), polityName(defenderPolity));
        }
        Battle battle = new Battle(attackerPolity, defenderPolity, target.x, target.z,
                attackerLosses, defenderLosses, captured);
        battleQueue.add(battle);
        // item 104：发一条战斗事件，客户端拿它在战场上撒 10 秒血迹（破城再补一簇火）
        emit(SimEventKind.BATTLE, attackerPolity, defenderPolity, target.x, target.z,
                SimEvent.KEY_BATTLE, attackerLosses, defenderLosses, captured ? "1" : "0");
        // 历史只留最近若干场，调试指令抄日志用；不影响队列语义
        battleTotal++;
        if (battleHistory.size() >= BATTLE_HISTORY_LIMIT) {
            battleHistory.remove(0);
        }
        battleHistory.add(battle);

        // item 310：一场仗打完不自动停战 —— 战争按「征服 / 守方投降 / 攻方打不动 / 僵持」多回合推进
        settleBattleWar(attackerPolity, defenderPolity, captured,
                attackerLosses, defenderLosses,
                army.strength + attackerLosses, target.troops + defenderLosses);
    }

    /**
     * 取某王国所在联盟的等级加成；不在任何联盟里返回 {@link AllianceBonuses#NONE}。
     *
     * <p>只认「联盟成员」这一条路：没联盟的王国 {@code allianceOf} 返回 {@code null}，
     * 这里直接落到 {@code NONE}，绝不 NPE。联盟等级升级后下一场战斗立刻生效（不缓存）。</p>
     */
    private AllianceBonuses allianceBonusesOf(int polityId) {
        Alliance alliance = diplomacy.allianceOf(polityId);
        return alliance == null ? AllianceBonuses.NONE : alliance.allianceBonuses();
    }

    /** 城池易主：改归属、搬 cityIds、必要时换首都，攻方余兵并入守军，军队解散。 */
    private void captureCity(City city, Army army) {
        int oldPolity = city.polityId;
        int newPolity = army.polityId;

        Polity oldOwner = polities.get(oldPolity);
        if (oldOwner != null) {
            oldOwner.cityIds.remove(city.id);
            if (oldOwner.capitalCityId == city.id) {
                oldOwner.capitalCityId = oldOwner.cityIds.isEmpty()
                        ? 0 : oldOwner.cityIds.iterator().next();
            }
            // item 99：最后一个城也没了 → 登记灭国，出了战斗遍历再统一收拾
            if (oldOwner.cityIds.isEmpty()) {
                pendingEliminations.put(oldPolity, new int[]{newPolity, city.x, city.z});
            }
        }

        city.polityId = newPolity;
        city.troops = army.strength;
        Polity newOwner = polities.get(newPolity);
        if (newOwner != null) {
            newOwner.cityIds.add(city.id);
            if (newOwner.capitalCityId == 0) {
                newOwner.capitalCityId = city.id;
            }
        }
        // 余兵并入守军后军队解散
        army.strength = 0;
    }

    // ---------------------------------------------------------------- ④ 自动分城

    private void updateExpansion() {
        int cap = maxCities();
        if (cities.size() >= cap) {
            return;
        }
        // 快照一份 id 列表：分城会往 cities 里加东西，不能边遍历边加
        List<City> candidates = new ArrayList<>(cities.values());
        for (City city : candidates) {
            // 守城档永不自动分城；顺手把之前排进来的分城令也撤掉，免得以后改成扩张时突然补一次旧账。
            if (!SimRules.allowsAutoExpand(city.policy)) {
                expandRequested.remove(city.id);
                continue;
            }
            if (cities.size() >= cap) {
                return;
            }
            boolean requested = expandRequested.contains(city.id);
            if (!requested) {
                if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                    continue;
                }
                if ((day + city.id) % SimRules.EXPAND_CHECK_PERIOD != 0L) {
                    continue;
                }
            }
            if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                continue;
            }
            if (city.food < city.population * SimRules.EXPAND_MIN_FOOD_DAYS) {
                continue;
            }
            Long last = lastExpandDay.get(city.id);
            if (last != null && day - last < SimRules.expandCooldownDays(city.policy)) {
                continue;
            }
            SiteChoice choice = chooseExpansionSite(city);
            if (choice == null) {
                expandRequested.remove(city.id);
                continue; // 找不到合法点就跳过这天，别死循环
            }
            int[] site = choice.site();
            ColonyChoice source = choice.source();
            int migrants = Math.max(1, city.population * SimRules.EXPAND_SHARE_PERCENT / 100);
            migrants = Math.min(migrants, Math.max(1, city.population - 1));
            removeResidents(city.id, migrants, "分城迁出");
            int newId = foundCityInternal(city.polityId, site[0], site[1], migrants,
                    SimRules.cityName(seed, nextCityId), false);
            City newCity = cities.get(newId);
            growthQueue.add(new CityGrowth(newId, 0, newCity.population, 0, newCity.tier));
            lastExpandDay.put(city.id, day);
            expandRequested.remove(city.id);
            lastExpansionChoice = source;
            // 落点是一次性的：真的在落点上把城立起来了就清空，下一次恢复自动选点。
            if (source == ColonyChoice.COLONY) {
                colonyTarget = null;
            }
        }
    }

    /**
     * 给这座城挑这次分城的地点：有落点且落点合法就用落点，否则退回自动选点。
     *
     * <p>规则只有这一份：落点与自动选点共用 {@link #colonyRejectReason} / {@link #findExpansionSite}
     * 里的同一套判据。落点非法时<b>不返回 null</b>（那样会卡住分城），而是记下原因再走自动选点。</p>
     *
     * @return 选好的点与来源；连自动选点也找不到合法位置时返回 {@code null}
     */
    private SiteChoice chooseExpansionSite(City city) {
        ColonyTarget target = colonyTarget;
        if (target != null && target.polityId() == city.polityId) {
            String reject = colonyRejectReason(city, target.x(), target.z());
            if (reject == null) {
                return new SiteChoice(new int[]{target.x(), target.z()}, ColonyChoice.COLONY);
            }
            // 落点非法：记下原因供 /worldbox sim colony 读，然后照旧自动选点 —— 分城不许因此卡住。
            lastColonyReject = reject;
            lastColonyRejectDay = day;
            int[] fallback = findExpansionSite(city);
            return fallback == null ? null : new SiteChoice(fallback, ColonyChoice.AUTO);
        }
        int[] auto = findExpansionSite(city);
        return auto == null ? null : new SiteChoice(auto, ColonyChoice.AUTO);
    }

    /**
     * 在母城周围找一块地：距母城 &ge; {@code settleMinDistance}、距任何别的城也
     * &ge; {@code settleMinDistance}、在 {@code territoryRadius * 3} 半径内、地形可建。
     *
     * <p>扫描顺序完全确定（半径从小到大、方向 0..15），所以同 seed 结果一致。</p>
     *
     * @return {@code {x, z}}，找不到返回 {@code null}
     */
    private int[] findExpansionSite(City city) {
        int maxRadius = city.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR;
        if (maxRadius <= 0) {
            return null;
        }
        int minRadius = settleMinDistance;
        for (int radius = minRadius; radius <= maxRadius; radius += SimRules.EXPAND_RING_STEP) {
            for (int d = 0; d < SimRules.EXPAND_DIRECTIONS; d++) {
                double angle = (Math.PI * 2.0d) * d / SimRules.EXPAND_DIRECTIONS;
                int x = city.x + (int) Math.round(Math.cos(angle) * radius);
                int z = city.z + (int) Math.round(Math.sin(angle) * radius);
                if (!isSiteLegal(x, z)) {
                    continue;
                }
                if (squaredDistance(x, z, city.x, city.z) < (long) settleMinDistance * settleMinDistance) {
                    continue;
                }
                if (tooCloseToOtherCity(x, z)) {
                    continue;
                }
                return new int[]{x, z};
            }
        }
        return null;
    }

    private boolean isSiteLegal(int x, int z) {
        return x >= 0 && z >= 0 && x < size && z < size && terrain.isSettleable(x, z);
    }

    /** 城间距检查：与任何已有城（含被攻陷的）距离都 &ge; {@code settleMinDistance}。 */
    private boolean tooCloseToOtherCity(int x, int z) {
        long minSq = (long) settleMinDistance * settleMinDistance;
        for (City other : cities.values()) {
            if (squaredDistance(x, z, other.x, other.z) < minSq) {
                return true;
            }
        }
        return false;
    }

    private static long squaredDistance(int x1, int z1, int x2, int z2) {
        long dx = x1 - x2;
        long dz = z1 - z2;
        return dx * dx + dz * dz;
    }

    /**
     * 城数上限：{@code max(16, size² / 8192)}。1024 沙盘 = 128 座，256 测试盘 = 16 座。
     * 上限是为了让「自动分城」不会把整个棋盘铺满、也压住 tick 的耗时分母。
     */
    public int maxCities() {
        return Math.max(16, (int) ((long) size * size / 8192L));
    }

    // ---------------------------------------------------------------- ⑤ AI 外交

    /**
     * AI 外交：每 {@link SimRules#AI_DIPLOMACY_PERIOD} 天看一次世界局势，对每一对王国做两件事：
     * <ul>
     *   <li>都不是玩家：疆域接壤 + {@link #canPressWar}（item 311：能派出去的兵打得过对方的
     *       目标城实际防御）→ 进 TENSION，并抽一个 3..14 天的宣战倒计时；倒计时到点时按最新
     *       城防再核一遍，还打得动才变 WAR；反过来「接壤 + 两边谁都打不动谁 + 双方声望都过
     *       {@link SimRules#AI_ALLIANCE_RENOWN_MIN}」→ 直接结盟。</li>
     *   <li>有一方是玩家：AI 声望够就往玩家信箱里递一封结盟信（{@link MailType#ALLIANCE}），
     *       玩家答复「接受」才真的结盟。</li>
     * </ul>
     */
    private void updateAiDiplomacy() {
        List<Polity> all = new ArrayList<>(polities.values());
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Polity a = all.get(i);
                Polity b = all.get(j);
                boolean playerPair = isPlayerPolity(a.id) || isPlayerPolity(b.id);
                if (playerPair) {
                    proposeAllianceToPlayer(a, b);
                    if (!aiCanDeclareWarOnPlayer) {
                        continue; // 开关关：恢复 ADR 0020 v1，AI 不向玩家宣战
                    }
                }
                long key = SimRules.stanceKey(a.id, b.id);
                Stance cur = stances.getOrDefault(key, Stance.PEACE);
                if (cur == Stance.WAR || cur == Stance.ALLIANCE || cur == Stance.VASSAL) {
                    continue;
                }
                if (cur == Stance.TENSION) {
                    if (diplomacy.inTruce(a.id, b.id, day)) {
                        continue; // item 99：停战期不能推进到宣战
                    }
                    Long since = tensionSince.get(key);
                    int delay = warDelay.getOrDefault(key, SimRules.AI_WAR_DELAY_MIN);
                    if (since != null && day - since >= delay) {
                        if (!canPressWar(a, b) && !canPressWar(b, a)) {
                            // item 311：备战期间对方城防涨上来（升墙 / 改守城档）或自己派不出兵了 → 退回和平
                            stances.remove(key);
                            tensionSince.remove(key);
                            warDelay.remove(key);
                            continue;
                        }
                        enterWar(a.id, b.id);
                        tensionSince.remove(key);
                        warDelay.remove(key);
                        // 宣战当天不动手：两边都得先集结，出兵冷却从宣战日重新算
                        lastAttackDay.put(a.id, day);
                        lastAttackDay.put(b.id, day);
                    }
                    continue;
                }
                // PEACE / TRUCE：看要不要紧张（item 99：停战期不能发起）
                if (diplomacy.inTruce(a.id, b.id, day)) {
                    continue;
                }
                if (!playerPair && tryFormAlliance(a, b)) {
                    continue; // 关系够好就直接结盟，不再往紧张那条路上走
                }
                if (a.cityIds.isEmpty() || b.cityIds.isEmpty()) {
                    continue;
                }
                if (!bordersEachOther(a, b)) {
                    continue;
                }
                // item 311：不再拿两国总兵力比定紧张，改看「能派出去的兵 vs 目标城实际防御」
                if (!canPressWar(a, b) && !canPressWar(b, a)) {
                    continue;
                }
                stances.put(key, Stance.TENSION);
                tensionSince.put(key, day);
                long h = SimRules.mix(seed, day, a.id, b.id);
                int delay = SimRules.AI_WAR_DELAY_MIN
                        + (int) Math.floorMod(h, SimRules.AI_WAR_DELAY_RANGE);
                warDelay.put(key, delay);
            }
        }
    }

    /** 结盟读数接日志用（{@code null} = 关掉）。 */
    void setAllianceLog(java.util.function.Consumer<String> sink) {
        allianceLog = sink == null ? line -> { } : sink;
    }

    /**
     * 联盟成形时记一行读数：{@code a} / {@code b} 是两个政体名，{@code via} 是它怎么成的——
     * {@code ai} = AI 自己按声望+兵力判断出来的，{@code respond} = 有人回了那封外交信。
     * 判据拿这一行分辨「联盟是世界模型结的」还是「场景脚本硬塞的」（硬塞走的是 {@link #setStance} 直调，
     * 不经过这两个入口）。
     */
    public void recordAllianceFormed(String a, String b, String via) {
        allianceLog.accept(String.format("[alliance] formed a=%s b=%s via=%s day=%d", a, b, via, day));
    }


    /**
     * AI↔AI 结盟：两个非玩家王国、接壤、声望都过 {@link SimRules#AI_ALLIANCE_RENOWN_MIN}、
     * 而且两边按 {@link #canPressWar}（item 311：能派出去的兵 vs 目标城实际防御）谁都打不动谁时，
     * 直接进 {@link Stance#ALLIANCE}。
     *
     * <p>拿「谁都打不动谁」当「关系够好」的判据，是因为本模拟里两国的关系只有声望和兵力两个
     * 可观测量（{@code Polity} 没有逐国好感度）。取 TENSION 的反面有两个好处：同一对王国不可能
     * 又想打又结盟；以后调平衡只改 {@link SimRules#AI_WAR_FORCE_RATIO} 一处，两边一起动。</p>
     *
     * <p>写入走 {@link #setStance}，所以 {@code DiplomacyOffice.formAlliance} 与
     * {@code SimEventKind.ALLIANCE_FORMED} 都是现成那条路，不另开一条。</p>
     *
     * @return 结成联盟返回 {@code true}（调用方就不必再看紧张那条路了）
     */
    private boolean tryFormAlliance(Polity a, Polity b) {
        if (a.renown < SimRules.AI_ALLIANCE_RENOWN_MIN || b.renown < SimRules.AI_ALLIANCE_RENOWN_MIN) {
            return false;
        }
        if (a.cityIds.isEmpty() || b.cityIds.isEmpty() || !bordersEachOther(a, b)) {
            return false;
        }
        // 已经在联盟里的国家不自动再拉人：自动合并会把第三国一夜之间塞进别人的盟，那一步留给人自己谈
        if (diplomacy.allianceOf(a.id) != null || diplomacy.allianceOf(b.id) != null) {
            return false;
        }
        // item 311：取 TENSION 的反面 —— 任一方按「能派出去的兵 vs 目标城实际防御」打得动对面，
        // 就是紧张 / 宣战那条路的事，不自动结盟
        if (canPressWar(a, b) || canPressWar(b, a)) {
            return false;
        }
        setStance(a.id, b.id, Stance.ALLIANCE);
        recordAllianceFormed(a.name, b.name, "ai");
        return true;
    }

    /**
     * AI↔玩家结盟：AI 不直接改关系，而是往玩家信箱里递一封 {@link MailType#ALLIANCE} 信；
     * 玩家 {@code /worldbox diplo respond &lt;id&gt; accept} 才真的结盟（走 {@code DiplomacyOffice.accept}）。
     *
     * <p>只从“干干净净的和平”里递信：已经有 TENSION / WAR / TRUCE / 联盟 / 附庸关系的都不提。
     * 同一对王国有一封在路上时 {@code sendRequest} 自己会挡；被拒了也不每五天再递一次，
     * 而是等上一封过期（{@link SimRules#MAIL_EXPIRE_DAYS}）才重提，免得拒绝变成刷屏。</p>
     */
    private void proposeAllianceToPlayer(Polity a, Polity b) {
        boolean playerIsA = isPlayerPolity(a.id);
        Polity ai = playerIsA ? b : a;
        Polity playerPolity = playerIsA ? a : b;
        if (ai.renown < SimRules.AI_ALLIANCE_RENOWN_MIN || ai.cityIds.isEmpty()) {
            return;
        }
        if (stances.getOrDefault(SimRules.stanceKey(playerPolity.id, ai.id), Stance.PEACE) != Stance.PEACE) {
            return;
        }
        if (diplomacy.inTruce(playerPolity.id, ai.id, day)) {
            return;
        }
        long lastOffer = Long.MIN_VALUE;
        for (DiplomacyMail offer : diplomacy.outbox(ai.id)) {
            if (offer.type == MailType.ALLIANCE && offer.toPolityId == playerPolity.id
                    && offer.createdDay > lastOffer) {
                lastOffer = offer.createdDay;
            }
        }
        if (lastOffer != Long.MIN_VALUE && day - lastOffer < SimRules.MAIL_EXPIRE_DAYS) {
            return; // 上一封还没过期：被拒了也等它过期再递，不每五天催一次
        }

        if (diplomacy.allianceOf(ai.id) != null) {
            return; // 已经在联盟里了，别把玩家自动卷进去
        }
        diplomacy.send(this, ai.id, playerPolity.id, MailType.ALLIANCE, "");
    }

    /** 疆域接壤：任意一对城，距离 &le; 两城疆域半径之和（+ 余量）。 */
    private boolean bordersEachOther(Polity a, Polity b) {
        for (int cityA : a.cityIds) {
            City ca = cities.get(cityA);
            if (ca == null) {
                continue;
            }
            for (int cityB : b.cityIds) {
                City cb = cities.get(cityB);
                if (cb == null) {
                    continue;
                }
                long reach = (long) ca.territoryRadius() + cb.territoryRadius()
                        + SimRules.AI_BORDER_MARGIN;
                if (squaredDistance(ca.x, ca.z, cb.x, cb.z) <= reach * reach) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 这座城现在能派出去的最大兵力（item 311）。守城档不自动出兵、兵不到
     * {@link SimRules#ATTACK_MIN_STRENGTH}、已经有军队在外占满 {@link SimRules#MAX_ARMIES_PER_CITY}
     * 的城都算派不出人，返回 0。
     */
    private int dispatchableTroops(City city) {
        if (city == null) {
            return 0;
        }
        if (!SimRules.allowsAutoAttack(city.policy)) {
            return 0;
        }
        if (city.troops < SimRules.ATTACK_MIN_STRENGTH) {
            return 0;
        }
        if (countArmiesFrom(city.id) >= SimRules.MAX_ARMIES_PER_CITY) {
            return 0;
        }
        return city.troops;
    }

    /**
     * 目标城的实际防御（item 311）：驻军 × 城墙加成 × 城策系数 × 守方联盟护甲，口径与
     * {@link #resolveBattle} 里 defense 那几项一致，只是不含 ±{@link SimRules#COMBAT_JITTER}
     * 的随机扰动。0 兵城防御为 0。
     */
    private double cityDefense(City city) {
        if (city == null || city.troops <= 0) {
            return 0.0d;
        }
        return city.troops
                * (1.0d + SimRules.WALL_DEFENSE_BONUS * city.walls)
                * SimRules.defenseMultiplier(city.policy)
                * allianceBonusesOf(city.polityId).defenseMultiplier();
    }

    /**
     * item 311：这个王国按「能派出去的兵 vs 目标城实际防御」打不打得动对面。
     *
     * <p>能派出去的兵 = 全王国最强的一支可出征驻军（与 {@link #updateAiArmies} 同口径：守城档、
     * 兵不足 {@link SimRules#ATTACK_MIN_STRENGTH}、已有军队在外的城跳过），再乘攻方联盟伤害加成。
     * 目标城 = 对方任意一座城，实际防御见 {@link #cityDefense}。能压过
     * {@link SimRules#AI_WAR_FORCE_RATIO} 倍就算打得动。</p>
     *
     * <p>另外要求王国总兵力过 {@link SimRules#AI_ATTACK_MIN_TROOPS}，不然宣了战也出不了兵
     * （{@link #updateAiArmies} 第一道门就是它）。</p>
     */
    private boolean canPressWar(Polity attacker, Polity defender) {
        if (attacker == null || defender == null) {
            return false;
        }
        if (attacker.totalTroops() < SimRules.AI_ATTACK_MIN_TROOPS) {
            return false;
        }
        int best = 0;
        for (int id : attacker.cityIds) {
            best = Math.max(best, dispatchableTroops(cities.get(id)));
        }
        if (best <= 0) {
            return false;
        }
        double attack = best * allianceBonusesOf(attacker.id).attackMultiplier();
        for (int id : defender.cityIds) {
            City target = cities.get(id);
            if (target == null) {
                continue;
            }
            if (attack >= cityDefense(target) * SimRules.AI_WAR_FORCE_RATIO) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- ⑥ AI 出兵

    /** 处于 WAR 的 AI 王国，如果兵力够、冷却过了，就派最强的城去打最近的敌城。 */
    private void updateAiArmies() {
        for (Polity polity : polities.values()) {
            if (isPlayerPolity(polity.id)) {
                continue;
            }
            if (polity.totalTroops() < SimRules.AI_ATTACK_MIN_TROOPS) {
                continue;
            }
            Long lastAttack = lastAttackDay.get(polity.id);
            if (lastAttack != null && day - lastAttack < SimRules.AI_ATTACK_COOLDOWN_DAYS) {
                continue;
            }
            // 找最强的城
            City source = null;
            for (int id : polity.cityIds) {
                City c = cities.get(id);
                if (c == null || c.troops < SimRules.ATTACK_MIN_STRENGTH) {
                    continue;
                }
                if (!SimRules.allowsAutoAttack(c.policy)) {
                    continue; // 守城档：AI 不从这座城自动出兵（玩家显式下令仍可）
                }
                if (countArmiesFrom(c.id) >= SimRules.MAX_ARMIES_PER_CITY) {
                    continue;
                }
                if (source == null || c.troops > source.troops) {
                    source = c;
                }
            }
            if (source == null) {
                continue;
            }
            // 找最近的敌城
            City target = null;
            long bestDist = Long.MAX_VALUE;
            for (Polity other : polities.values()) {
                if (other.id == polity.id) {
                    continue;
                }
                if (stance(polity.id, other.id) != Stance.WAR) {
                    continue;
                }
                for (int id : other.cityIds) {
                    City c = cities.get(id);
                    if (c == null) {
                        continue;
                    }
                    long d = squaredDistance(source.x, source.z, c.x, c.z);
                    if (d < bestDist) {
                        bestDist = d;
                        target = c;
                    }
                }
            }
            if (target == null) {
                continue;
            }
            Army army = new Army(nextArmyId++, source.polityId, source.id, source.x, source.z,
                    source.troops, target.id);
            armies.put(army.id, army);
            source.troops = 0;
            lastAttackDay.put(polity.id, day);
        }
    }

    // ---------------------------------------------------------------- 内部工具

    private void recomputePolityTroops() {
        for (Polity polity : polities.values()) {
            polity.troops = 0;
        }
        for (City city : cities.values()) {
            Polity owner = polities.get(city.polityId);
            if (owner != null) {
                owner.troops += city.troops;
            }
        }
    }

    private boolean isAtWar(int polityId) {
        if (polityId == 0) {
            return false;
        }
        for (Polity other : polities.values()) {
            if (other.id == polityId) {
                continue;
            }
            if (stance(polityId, other.id) == Stance.WAR) {
                return true;
            }
        }
        return false;
    }

    private boolean isPlayerPolity(int polityId) {
        return playerPolityId != 0 && playerPolityId == polityId;
    }

    private int countArmiesFrom(int cityId) {
        int n = 0;
        for (Army army : armies.values()) {
            if (army.homeCityId == cityId) {
                n++;
            }
        }
        return n;
    }

    private City requireCity(int cityId) {
        City city = cities.get(cityId);
        if (city == null) {
            throw new IllegalArgumentException("城 #" + cityId + " 不存在");
        }
        return city;
    }

    /**
     * 建城的唯一入口。{@code enforceSpacing} 为 true 时检查新城间距与地形；
     * 开局布局（{@code SimHost}）先用 false 放第一座城，之后都走 true。
     */
    private int foundCityInternal(int polityId, int x, int z, int population, String name,
                                  boolean enforceSpacing) {
        Polity polity = polities.get(polityId);
        if (polity == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= size || z >= size) {
            throw new IllegalArgumentException("坐标 " + x + "," + z + " 超出沙盘范围 0.." + (size - 1));
        }
        for (City existing : cities.values()) {
            if (existing.x == x && existing.z == z) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 已经有城 #" + existing.id);
            }
        }
        if (enforceSpacing) {
            if (!terrain.isSettleable(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 不是可建城的地形（水 / 坡太陡）");
            }
            if (tooCloseToOtherCity(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 离别的城太近，新城间距要求 "
                        + settleMinDistance + " 格");
            }
        }

        int pop = Math.max(1, population);
        int id = nextCityId++;
        String cityName = (name == null || name.isBlank()) ? SimRules.cityName(seed, id) : name;
        City city = new City(id, polityId, x, z, cityName, pop,
                pop * SimRules.START_FOOD_DAYS, HAPPINESS_START, 0, day);
        cities.put(id, city);
        polity.cityIds.add(id);
        if (polity.capitalCityId == 0) {
            polity.capitalCityId = id;
        }
        // 建城即有人：名册一次性落位，之后的出生 / 死亡都走 addResidents / removeResidents
        addResidents(id, pop);
        // item 97：建城（含自动分城）都在这儿记账，事件顺序 = 建城顺序
        emit(SimEventKind.CITY_FOUNDED, polityId, 0, x, z, SimEvent.KEY_CITY_FOUNDED,
                cityName, polity.name);
        return id;
    }

    // ---------------------------------------------------------------- item 97/98/99 对外 API

    /**
     * 让两个王国结盟（item 97）：写进 {@link DiplomacyOffice}、留一条 {@code ALLIANCE_FORMED}。
     * 重复调用只是复用已有同盟，不重复记事件。
     *
     * @return 同盟 id
     * @throws IllegalArgumentException 王国不存在或自己跟自己结盟
     */
    public int formAlliance(int polityA, int polityB) {
        if (!polities.containsKey(polityA) || !polities.containsKey(polityB)) {
            throw new IllegalArgumentException("王国 #" + polityA + " 或 #" + polityB + " 不存在");
        }
        if (polityA == polityB) {
            throw new IllegalArgumentException("自己跟自己不用结盟：" + polityA);
        }
        Alliance alliance = diplomacy.formAlliance(polityA, polityB, day,
                polityName(polityA), polities.get(polityA) == null ? 0 : polities.get(polityA).colorArgb);
        emit(SimEventKind.ALLIANCE_FORMED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_ALLIANCE_FORMED, polityName(polityA), polityName(polityB));
        return alliance.id;
    }

    /**
     * 同盟升一级，满级（{@link DiplomacyOffice#MAX_ALLIANCE_LEVEL}）或没入盟返回 {@code false}。
     * 升成功记一条 {@code ALLIANCE_LEVEL_UP}。
     */
    boolean raiseAllianceLevel(int polityId) {
        if (!diplomacy.raiseAllianceLevel(polityId)) {
            return false;
        }
        emit(SimEventKind.ALLIANCE_LEVEL_UP, polityId, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_ALLIANCE_LEVEL_UP, polityName(polityId), diplomacy.allianceLevel(polityId));
        return true;
    }

    /**
     * AI 能不能主动向玩家王国宣战。
     *
     * <p>默认 {@code true}：玩家王国也按「接壤 + 兵力差」的门槛走，与 AI 之间没有另一套规则。
     * 关掉后（{@code false}）恢复 ADR 0020 v1 的硬关：AI 只给玩家递结盟信，不会把玩家拖进战争。</p>
     */
    public boolean aiCanDeclareWarOnPlayer() {
        return aiCanDeclareWarOnPlayer;
    }

    public void setAiCanDeclareWarOnPlayer(boolean allowed) {
        this.aiCanDeclareWarOnPlayer = allowed;
    }

    /**
     * 这一对王国现在还能不能开战（item 99）：停战期、已经是战争、同盟、附庸都算不能。
     * AI 外交与指令层都走它，规则只有这一份。
     */
    public boolean canDeclareWar(int polityA, int polityB) {
        if (polityA == polityB) {
            return false;
        }
        if (!polities.containsKey(polityA) || !polities.containsKey(polityB)) {
            return false;
        }
        Stance current = stance(polityA, polityB);
        if (current == Stance.WAR || current == Stance.ALLIANCE || current == Stance.VASSAL) {
            return false;
        }
        return !diplomacy.inTruce(polityA, polityB, day);
    }

    /**
     * 按正规流程宣战：停战期直接拒绝。
     *
     * @return 宣战成功返回 {@code true}，被停战挡下返回 {@code false}
     */
    public boolean declareWar(int polityA, int polityB) {
        if (!canDeclareWar(polityA, polityB)) {
            return false;
        }
        enterWar(polityA, polityB);
        return true;
    }

    /** 这对王国现在是不是在停战期（item 99）。 */
    public boolean isInTruce(int polityA, int polityB) {
        return diplomacy.inTruce(polityA, polityB, day);
    }

    /** 停战还有几天到期（0 = 没停战）。 */
    @Override
    public int truceDaysLeft(int polityA, int polityB) {
        long until = diplomacy.truceUntilDay(polityA, polityB);
        return until <= 0L ? 0 : (int) Math.max(0L, until - day);
    }

    // ---------------------------------------------------------------- item 97/99 内部

    /** 进入 WAR 并记一条 {@code WAR_DECLARED}（重复调用不重复记）。 */
    private void enterWar(int polityA, int polityB) {
        long key = SimRules.stanceKey(polityA, polityB);
        if (stances.getOrDefault(key, Stance.PEACE) == Stance.WAR) {
            return;
        }
        stances.put(key, Stance.WAR);
        emit(SimEventKind.WAR_DECLARED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_WAR_DECLARED, polityName(polityA), polityName(polityB));
        beginWarLedger(key);
    }

    /**
     * 一场攻城结束：两国进 {@link DiplomacyOffice#PEACE_COOLDOWN_DAYS} 天停战。
     * 原本在打仗的，同时记一条 {@code WAR_ENDED}。
     */
    private void startTruceBetween(int polityA, int polityB) {
        if (polityA == polityB || polityA <= 0 || polityB <= 0) {
            return;
        }
        long key = SimRules.stanceKey(polityA, polityB);
        Stance before = stances.getOrDefault(key, Stance.PEACE);
        diplomacy.startTruce(polityA, polityB, day);
        stances.put(key, Stance.TRUCE);
        tensionSince.remove(key);
        warDelay.remove(key);
        if (before == Stance.WAR) {
            emit(SimEventKind.WAR_ENDED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                    SimEvent.KEY_WAR_ENDED, polityName(polityA), polityName(polityB));
        }
    }

    /** 停战到期回 PEACE（关系表里还是 TRUCE 的那些）。 */
    private void updateTruces() {
        for (long key : diplomacy.takeExpiredTruces(day)) {
            if (stances.getOrDefault(key, Stance.PEACE) == Stance.TRUCE) {
                stances.remove(key);
            }
            // item 310：停战到期 = 上一场战争的账作废，再打从零记账
            warStates.remove(key);
        }
    }

    // ---------------------------------------------------------------- item 310 战争的回合与代价

    /**
     * 今天的实际驻军：从满编里扣掉「战后兵力欠账」，再把欠账按
     * {@link SimRules#MANPOWER_RECOVERY_PERCENT}% 补掉一部分。
     *
     * <p>顺序是「先算今天的兵、再还一部分账」，所以掉兵之后绝不会次日回满：今天掉了 40 兵，
     * 明天只多出满编的 8%（至少 1 人）。欠账最多压掉满编的一半
     * （{@link SimRules#MANPOWER_DEBT_CAP_PERCENT}），免得全灭一支军队就把城的守兵清零。</p>
     */
    private int replenishTroops(int cityId, int full) {
        int debt = manpowerDebt.getOrDefault(cityId, 0);
        if (debt <= 0) {
            return full;
        }
        int recovered = Math.max(1, full * SimRules.MANPOWER_RECOVERY_PERCENT / 100);
        int left = Math.max(0, debt - recovered);
        if (left == 0) {
            manpowerDebt.remove(cityId);
        } else {
            manpowerDebt.put(cityId, left);
        }
        int applied = Math.min(debt, full * SimRules.MANPOWER_DEBT_CAP_PERCENT / 100);
        int troops = full - applied;
        // 有人驻扎的城至少留 1 个守兵：代价体现在「回不满」，不是「当场变空城」
        return full > 0 ? Math.max(1, troops) : Math.max(0, troops);
    }

   /** 给某座城记一笔兵力欠账（实战阵亡、战败裁军都走这里）。 */
    private void addManpowerDebt(int cityId, int amount) {
        if (amount <= 0 || !cities.containsKey(cityId)) {
            return;
        }
        manpowerDebt.merge(cityId, amount, Integer::sum);
    }

    /**
     * 开战给这场战争开账（item 310）；已经开着就什么都不做。
     *
     * <p>宣战有三条路（AI 的 {@code enterWar}、外交院的 {@code setStance}、测试直接 {@code setStance}），
     * 都落到这里，保证「战争从宣战那天开始算超时」而不是从第一仗才算。</p>
     */
    private void beginWarLedger(long key) {
        if (stances.getOrDefault(key, Stance.PEACE) != Stance.WAR) {
            return;
        }
        WarState existing = warStates.get(key);
        if (existing == null || !existing.ongoing()) {
            warStates.put(key, new WarState(day));
        }
    }

    /**
     * 一场仗打完，推进这场战争的进程账；打到结束条件才停战 + 赔款。
     *
     * <p>结束条件按优先级：</p>
     * <ol>
     *   <li>攻方拿下城 → {@link WarState.Outcome#CONQUEST}（征服目标达成，攻方胜）；</li>
     *   <li>守方累计战损 ≥ 开战兵力 × {@link SimRules#WAR_SURRENDER_PERCENT}% → 守方投降，攻方胜；</li>
     *   <li>攻方累计战损 ≥ 开战兵力 × {@link SimRules#WAR_ATTACKER_BREAK_PERCENT}% → 攻方打不动，守方胜；</li>
     *   <li>打满 {@link SimRules#WAR_MAX_BATTLES} 仗 → 僵持和谈，谁都不赔。</li>
     * </ol>
     *
     * @param attackerLosses 这一仗攻方的阵亡
     * @param defenderLosses 这一仗守方的阵亡
     * @param preAttack      这一仗开打前攻方的兵力（首仗拿它当「开战兵力」基准）
     * @param preDefend      这一仗开打前守方的驻军（同上）
     */
    private void settleBattleWar(int attackerPolity, int defenderPolity, boolean captured,
                                 int attackerLosses, int defenderLosses,
                                 int preAttack, int preDefend) {
        long key = SimRules.stanceKey(attackerPolity, defenderPolity);
        if (stances.getOrDefault(key, Stance.PEACE) != Stance.WAR) {
            return; // 战争已经了结（同一 tick 里先被别的仗收场 / 一方已灭国）：不再记账
        }
        WarState state = warStates.computeIfAbsent(key, ignored -> new WarState(day));
        if (state.outcome != WarState.Outcome.ONGOING) {
            return;
        }
        state.battles++;
        if (state.battles == 1) {
            state.attackerStrength = Math.max(1, preAttack);
            state.defenderStrength = Math.max(1, preDefend);
        }
        state.attackerLosses += Math.max(0, attackerLosses);
        state.defenderLosses += Math.max(0, defenderLosses);
        if (captured) {
            state.citiesTaken++;
        }

        if (captured) {
            endWar(key, state, WarState.Outcome.CONQUEST, attackerPolity, defenderPolity);
            return;
        }
        if ((long) state.defenderLosses * 100L
                >= (long) state.defenderStrength * SimRules.WAR_SURRENDER_PERCENT) {
            endWar(key, state, WarState.Outcome.SURRENDER, attackerPolity, defenderPolity);
            return;
        }
        if ((long) state.attackerLosses * 100L
                >= (long) state.attackerStrength * SimRules.WAR_ATTACKER_BREAK_PERCENT) {
            endWar(key, state, WarState.Outcome.ATTACKER_BROKEN, defenderPolity, attackerPolity);
            return;
        }
        if (state.battles >= SimRules.WAR_MAX_BATTLES) {
            endWar(key, state, WarState.Outcome.STALEMATE, 0, 0);
        }
    }

    /**
     * 给这场战争收场：记结局、进停战（战争真的结束才开始算停战）、胜方拿赔款。
     *
     * @param winner 胜方王国 id；僵持和谈传 0
     * @param loser  败方王国 id；僵持和谈传 0
     */
    private void endWar(long key, WarState state, WarState.Outcome outcome, int winner, int loser) {
        state.outcome = outcome;
        state.endDay = day;
        state.winnerPolityId = winner;
        if (winner > 0 && loser > 0) {
            settleReparations(state, winner, loser);
        }
        startTruceBetween(DiplomacyOffice.lowIdOf(key), DiplomacyOffice.highIdOf(key));
    }

    /**
     * 战败赔款（item 310）：败方每座城把 {@link SimRules#WAR_REPARATION_FOOD_PERCENT}% 的粮食
     * 交给胜方都城，记一笔相当于当前驻军 {@link SimRules#WAR_REPARATION_TROOP_PERCENT}% 的兵力欠账，
     * 并掉 {@link SimRules#WAR_REPARATION_HAPPINESS_LOSS} 点幸福；胜方各城涨
     * {@link SimRules#WAR_VICTORY_HAPPINESS_GAIN} 点幸福。
     */
    private void settleReparations(WarState state, int winner, int loser) {
        Polity winnerPolity = polities.get(winner);
        Polity loserPolity = polities.get(loser);
        if (winnerPolity == null || loserPolity == null || winnerPolity.cityIds.isEmpty()) {
            return;
        }
        int totalFood = 0;
        int totalDebt = 0;
        for (int cityId : new ArrayList<>(loserPolity.cityIds)) {
            City city = cities.get(cityId);
            if (city == null) {
                continue;
            }
            int paid = Math.max(0, city.food) * SimRules.WAR_REPARATION_FOOD_PERCENT / 100;
            city.food -= paid;
            totalFood += paid;
            int debt = Math.max(0, city.troops) * SimRules.WAR_REPARATION_TROOP_PERCENT / 100;
            addManpowerDebt(cityId, debt);
            totalDebt += debt;
            city.happiness = SimRules.clampHappiness(
                    city.happiness - SimRules.WAR_REPARATION_HAPPINESS_LOSS);
        }
        if (totalFood > 0) {
            int seatId = winnerPolity.capitalCityId != 0
                    ? winnerPolity.capitalCityId : winnerPolity.cityIds.iterator().next();
            City seat = cities.get(seatId);
            if (seat != null) {
                seat.food += totalFood;
            }
        }
        for (int cityId : winnerPolity.cityIds) {
            City city = cities.get(cityId);
            if (city != null) {
                city.happiness = SimRules.clampHappiness(
                        city.happiness + SimRules.WAR_VICTORY_HAPPINESS_GAIN);
            }
        }
        state.reparationsFood = totalFood;
        state.reparationsTroops = totalDebt;
    }

    /**
     * 战争超时（item 310）：拖过 {@link SimRules#WAR_MAX_DAYS} 天还没分出胜负 →
     * 僵持和谈，两国进停战，谁都不赔。放在 tick ⓪，免得两国永远挂在 WAR 上不打不和。
     */
    private void expireWars() {
        if (warStates.isEmpty()) {
            return;
        }
        List<Long> stale = null;
        for (Map.Entry<Long, WarState> entry : warStates.entrySet()) {
            WarState state = entry.getValue();
            if (!state.ongoing()) {
                continue;
            }
            if (stances.getOrDefault(entry.getKey(), Stance.PEACE) != Stance.WAR) {
                continue;
            }
            if (day - state.startDay >= SimRules.WAR_MAX_DAYS) {
                if (stale == null) {
                    stale = new ArrayList<>();
                }
                stale.add(entry.getKey());
            }
        }
        if (stale == null) {
            return;
        }
        for (long key : stale) {
            WarState state = warStates.get(key);
            if (state != null) {
                endWar(key, state, WarState.Outcome.STALEMATE, 0, 0);
            }
        }
    }

    /** 某场战争的进程账（item 310）；没打过 / 停战已到期返回 {@code null}。 */
    @Override
    public WarState warState(int polityA, int polityB) {
        if (polityA == polityB || polityA <= 0 || polityB <= 0) {
            return null;
        }
        return warStates.get(SimRules.stanceKey(polityA, polityB));
    }

    /** 某城还没补回的兵力欠账（item 310）；0 表示满编。 */
    @Override
    public int manpowerDebtOf(int cityId) {
        return manpowerDebt.getOrDefault(cityId, 0);
    }

    /**
     * 灭国结算（item 99）：把王国连同它的军队、关系、同盟位置、玩家绑定一起清掉，
     * 再记一条 {@code POLITY_DESTROYED}。id 计数器不回退（{@link #nextPolityId} 只增不减）。
     *
     * <p>只处理「一个城都不剩」的王国；在 {@link #updateArmies()} 之后调用，
     * 因为攻城是在那个遍历里发生的，当场删集合会炸。</p>
     */
    private void flushEliminations() {
        if (pendingEliminations.isEmpty()) {
            return;
        }
        List<Integer> ids = new ArrayList<>(pendingEliminations.keySet());
        List<int[]> doomed = new ArrayList<>(pendingEliminations.values());
        pendingEliminations.clear();
        for (int i = 0; i < ids.size(); i++) {
            int id = ids.get(i);
            int killerId = doomed.get(i)[0];
            int x = doomed.get(i)[1];
            int z = doomed.get(i)[2];
            Polity polity = polities.get(id);
            if (polity == null || !polity.cityIds.isEmpty()) {
                continue; // 不存在 / 还有城：不动
            }
            // 1) 它的军队全部解散
            List<Integer> goneArmies = null;
            for (Army army : armies.values()) {
                if (army.polityId == id) {
                    if (goneArmies == null) {
                        goneArmies = new ArrayList<>();
                    }
                    goneArmies.add(army.id);
                }
            }
            if (goneArmies != null) {
                for (int armyId : goneArmies) {
                    armies.remove(armyId);
                }
            }
            // 2) 关系表：跟它有关的条目全清，还在打仗的补一条 WAR_ENDED
            for (long key : new ArrayList<>(stances.keySet())) {
                int low = DiplomacyOffice.lowIdOf(key);
                int high = DiplomacyOffice.highIdOf(key);
                if (low != id && high != id) {
                    continue;
                }
                int other = low == id ? high : low;
                if (stances.get(key) == Stance.WAR) {
                    emit(SimEventKind.WAR_ENDED, other, id, SimEvent.NO_POS, SimEvent.NO_POS,
                            SimEvent.KEY_WAR_ENDED, polityName(other), polity.name);
                }
               stances.remove(key);
               tensionSince.remove(key);
               warDelay.remove(key);
                warStates.remove(key);
           }
           // 3) 外交台账：停战记录 + 所有同盟里的位置
            diplomacy.clearTrucesFor(id);
            diplomacy.removePolity(id);
            // 4) 玩家绑定与冷却
            playerPolities.values().removeIf(bound -> bound == id);
            if (playerPolityId == id) {
                playerPolityId = 0;
            }
            lastAttackDay.remove(id);
            polities.remove(id);
            // 5) 公告（id 计数器不回退，下一个王国照样往后发号）
            emit(SimEventKind.POLITY_DESTROYED, id, killerId, x, z,
                    SimEvent.KEY_POLITY_DESTROYED, polity.name,
                    killerId > 0 ? polityName(killerId) : "不明军队");

            // item 302：亲手灭国的成就只记第一次（凶手 id > 0 才算「亲手」）
            if (killerId > 0) {
                unlockAchievement(SimAchievement.WAR_VICTOR);
            }
        }
    }

    /** 人口跨过 100 / 500 / 1000 时记一条里程碑（只记往上跨的那一次）。 */
    private void notePopulationMilestones(City city, int populationBefore) {
        for (int milestone : POPULATION_MILESTONES) {
            if (populationBefore < milestone && city.population >= milestone) {
                emit(SimEventKind.POPULATION_MILESTONE, city.polityId, 0, city.x, city.z,
                        SimEvent.KEY_POPULATION_MILESTONE, city.name, milestone);
            }
        }
    }

    /** 记一条事件。只有主线程会调（{@link #tick()} 与指令）。 */
    private void emit(SimEventKind kind, int polityId, int otherPolityId, int x, int z,
                      String messageKey, Object... params) {
        events.add(new SimEvent(day, kind, polityId, otherPolityId, x, z, messageKey, params));
    }

    /** 王国名，找不到给个能认出来的占位。 */
    private String polityName(int polityId) {
        Polity polity = polities.get(polityId);
        return polity == null ? "王国#" + polityId : polity.name;
    }

    /** 人口里程碑档位（item 97）。 */
    private static final int[] POPULATION_MILESTONES = {100, 500, 1000};

    /** 新城的初始幸福度。取中间值，粮足每天 +1，约 50 天满。 */
    private static final int HAPPINESS_START = 50;

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }

    /** 速度档位 → 毫秒周期（按 20 TPS 折算，只给倒计时/文案用）。-1 表示非法值。 */
    public static long speedPeriodMillis(int speed) {
        return switch (speed) {
            case 0 -> SimRules.SPEED_PAUSED;
            case 1 -> SimRules.SPEED_1_MILLIS;
            case 2 -> SimRules.SPEED_2_MILLIS;
            case 4 -> SimRules.SPEED_4_MILLIS;
            case 8 -> SimRules.SPEED_8_MILLIS;
            default -> -1L;
        };
    }

    // ---------------------------------------------------------------- 快照

    /**
     * {@link #snapshot()} 的产物：把所有集合深拷贝一份，之后主线程怎么改都不影响它。
     * 它本身不参与 tick，只实现 {@link SimView}。
     */
    private static final class Snap implements SimView {

        private final long day;
        private final int size;
        private final int speed;
        private final Map<Integer, City> cities = new LinkedHashMap<>();
        private final Map<Integer, Army> armies = new LinkedHashMap<>();
        private final Map<Integer, Polity> polities = new LinkedHashMap<>();
        private final Map<Long, Stance> stances = new LinkedHashMap<>();
        private final long nextTickInMillis;
        private final int settleMinDistance;
        /** 最近事件（正序，最多 {@link EventLog#MAX_EVENTS} 条）。 */
        private final List<SimEvent> events;
        /** 历史事件总条数，网络层拿它算每条事件的序号。 */
        private final long eventsAdded;
        /** 王国 id → 同盟等级（0 = 没入盟）。 */
        private final Map<Integer, Integer> allianceLevels = new LinkedHashMap<>();
        /** 王国 id → 联盟 id（0 = 没入盟）。v10 带上，客户端拿它查联盟真色。 */
        private final Map<Integer, Integer> allianceIds = new LinkedHashMap<>();
        /** 联盟取色表（v10）：盟 id → 服务端结盟时定下的颜色。 */
        private final List<SimView.AllianceColor> alliances;
        /** 军队每天走几格。 */
        private final int marchSpeed;
        /** 这一局的终局（item 302）：{@code null} = 还没打完。 */
        private final SimEnding ending;
        /** 5 条成就的解锁状态，顺序固定见 {@link SimAchievement#IDS}。 */
        private final List<SimAchievement> achievements;

        Snap(SandboxSim sim) {
            this.day = sim.day;
            this.size = sim.size;
            this.speed = sim.speed;
            this.marchSpeed = sim.marchSpeed;
            this.nextTickInMillis = sim.nextTickInMillis();
            this.settleMinDistance = sim.settleMinDistance;
            for (Map.Entry<Integer, City> e : sim.cities.entrySet()) {
                this.cities.put(e.getKey(), new City(e.getValue()));
            }
            for (Map.Entry<Integer, Army> e : sim.armies.entrySet()) {
                this.armies.put(e.getKey(), new Army(e.getValue()));
            }
            for (Map.Entry<Integer, Polity> e : sim.polities.entrySet()) {
                this.polities.put(e.getKey(), new Polity(e.getValue()));
                this.allianceLevels.put(e.getKey(), sim.diplomacy.allianceLevel(e.getKey()));
                this.allianceIds.put(e.getKey(), sim.allianceId(e.getKey()));
            }
            this.stances.putAll(sim.stances);
            this.events = sim.events.recent(EventLog.MAX_EVENTS);
            this.eventsAdded = sim.events.addedCount();
            this.alliances = List.copyOf(sim.alliances());
            // item 302：终局与成就也冻结一份（SimEnding 内部列表已不可变，直接引用不会串）
            this.ending = sim.ending;
            this.achievements = List.copyOf(sim.achievements());
        }

        @Override
        public long day() {
            return day;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public int speed() {
            return speed;
        }

        @Override
        public Collection<City> cities() {
            return Collections.unmodifiableCollection(cities.values());
        }

        @Override
        public Collection<Army> armies() {
            return Collections.unmodifiableCollection(armies.values());
        }

        @Override
        public Collection<Polity> polities() {
            return Collections.unmodifiableCollection(polities.values());
        }

        @Override
        public City city(int cityId) {
            return cities.get(cityId);
        }

        @Override
        public Army army(int armyId) {
            return armies.get(armyId);
        }

        @Override
        public Polity polity(int polityId) {
            return polities.get(polityId);
        }

        @Override
        public Stance stance(int polityA, int polityB) {
            if (polityA == polityB) {
                return Stance.ALLIANCE;
            }
            Stance s = stances.get(SimRules.stanceKey(polityA, polityB));
            return s == null ? Stance.PEACE : s;
        }

        @Override
        public List<War> wars() {
            return warsOf(stances);
        }

        @Override
        public int territoryRadius(int cityId) {
            City city = cities.get(cityId);
            return city == null ? 0 : city.territoryRadius();
        }

        @Override
        public long nextTickInMillis() {
            return nextTickInMillis;
        }

        @Override
        public SimView snapshot() {
            return this; // 已经是一份独立拷贝了
        }

        @Override
        public List<SimEvent> recentEvents(int n) {
            if (n <= 0 || events.isEmpty()) {
                return List.of();
            }
            int from = Math.max(0, events.size() - n);
            return List.copyOf(events.subList(from, events.size()));
        }

        @Override
        public long eventCount() {
            return eventsAdded;
        }

        @Override
        public int allianceLevel(int polityId) {
            Integer level = allianceLevels.get(polityId);
            return level == null ? 0 : level;
        }

        @Override
        public int allianceId(int polityId) {
            Integer id = allianceIds.get(polityId);
            return id == null ? 0 : id;
        }

        @Override
        public List<AllianceColor> alliances() {
            return alliances;
        }

        @Override
        public int marchSpeed() {
            return marchSpeed;
        }

        @Override
        public SimEnding ending() {
            return ending;
        }

        @Override
        public List<SimAchievement> achievements() {
            return achievements;
        }

        /** 快照自己的新城间距，测试与调试面板用。 */
        public int settleMinDistance() {
            return settleMinDistance;
        }
    }
}
