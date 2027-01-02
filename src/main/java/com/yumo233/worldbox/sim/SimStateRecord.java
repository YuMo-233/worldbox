package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.GrainShipment;
import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.RealmDecisionStore;
import com.yumo233.worldbox.sim.internal.RealmDecisions;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 存档快照：整个模拟核心的可落盘状态。纯数据（record + 基本类型），不引用任何 MC 类型，
 * 可以在 JUnit 里直接跑编解码往返。
 *
 * <p>工单 §二.3 定的字段就是这一份，别加别减：读档只恢复「模拟层面」的东西，
 * 方块由建造器按新表从头铺，所以这里没有任何 {@code CityBuilder} 的中间态。
 *
 * <p>{@link #dataVersion} 认不出来就整份丢弃（{@link #decode} 抛
 * {@link UnsupportedVersionException}），调用方记日志后当没存档处理，不许崩。
 */
public final class SimStateRecord {

    /**
     * 当前存档格式版本。改字段就 +1，v2 及之后的旧档按各自版本读取。
     *
     * <p>版本史：</p>
     * <ul>
     *   <li>v1：对局框架第一批 —— 王国 / 城 / 军队。</li>
     *   <li>v2：外交第一批 —— 王国加 {@code renown} / {@code vassalOf}；末尾追加外交信箱
     *       （信 / 联盟 / 备战倒计时 / 停战冷却 / 附庸上缴账本）。</li>
     *   <li>v3：城策 —— 每座城的城策词（{@code muster} / {@code expand} / {@code defend}），
     *       写在城块的 {@code foundedDay} 之后。<b>v2 老档仍然能读</b>，城策一律补成 {@code expand}；
     *       v1 没有兼容包袱，继续整份作废。</li>
     *   <li>v4：居民名册 —— 末尾追加居民块（编号 / 所属城 / 名字 / 职业 / 生日）。
     *       <b>v2 / v3 老档仍然能读</b>，按每城 {@code population} 用 {@code ResidentNames}
     *       一次性补齐；没有居民块的档读进来和 v4 看到的世界一样。</li>
     *   <li>v5：殖民落点 —— 末尾追加一个落点块（王国 / x / z / 设定日）。
     *       <b>v2~v4 老档仍然能读</b>，落点一律为空 = 维持原来的自动选点。</li>
     *   <li>v6：附庸上缴扣减 —— 城块在 {@code policy} 之后多一个 {@code tributeDelta}
     *       （附庸交出去的兵，负数；宗主都城收到的，正数）。<b>v2 ~ v5 老档仍然能读</b>，
     *       一律补 0，也就是「还没缴过」。</li>
     *   <li>v7：野兽层 —— 末尾追加「野兽块」与「袭城块」（ADR 0024）。
     *       <b>v2~v6 老档仍然能读</b>，野兽表与袭城表留空（世界里就是还没有野兽）。</li>
     *   <li>v8：人口增长余量 —— 城块在 {@code tributeDelta} 之后多一个 {@code growthResidue}
     *       （{@link com.yumo233.worldbox.sim.City#growthResidue}，不足 1 人的零头）。
     *       <b>v2~v7 老档仍然能读</b>，一律补 0（＝那天刚好没有零头）。</li>
     *   <li>v9：追加终局块（类型 / 日 / 胜者 / 宿敌 / 最高分 / 排行榜 / 编年史）与旧成就块。
     *       <b>v2~v8 老档仍然能读</b>，终局按「还没打完」。</li>
     *   <li>v10：保存军队增援意图、外交关系、战争进度与空缺王位的前任姓名。</li>
     *   <li>v11：档尾追加下一个居民编号，避免最高编号的居民死后读档复用其编号。</li>
     *   <li>v12：档尾追加备战军令、出兵目标归属、各国分城落点与分城冷却。</li>
     *   <li>v13：把已确认计划和条件命令与当日队伍一起保存，旧档默认没有待办。</li>
     *   <li>v14：未结束的对局也保存王国年表，旧档从恢复后开始记录。</li>
     *   <li>v15：备战计时器保存进攻方，含同盟和附庸跟战。旧档可从宣战信恢复直接进攻方。</li>
     *   <li>v16：档尾保存尚未夺回的故都编号。旧档从下一次失都开始追踪。</li>
     *   <li>v17：城块保存独立的发展方向。旧档按均衡发展。</li>
     *   <li>v18：城块保存木、石、煤、铁和钻石库存。旧模拟档按新城初始库存读取。</li>
     *   <li>v19：居民块保存双亲编号与最近生育日。旧档居民按初始成年人读取。</li>
     *   <li>v20：移除成就块。读取 v9~v19 时跳过旧成就块，再读后续数据。</li>
     *   <li>v21：居民块保存可遗传外观。旧档按居民编号生成稳定缺省。</li>
     *   <li>v22：开拓队保存剩余等待毫秒与已预警的王国。旧档按正常行军、未预警读取。</li>
     *   <li>v23：档尾追加委托与野外小队回报。</li>
     *   <li>v24：档尾追加近 30 个模拟日的城市账目。旧档从下一次日结开始记录。</li>
     *   <li>v27：开拓队保存迁出居民的身份、发起方式和原因。</li>
     *   <li>v28：档尾保存暂停派出开拓队的王国。旧档默认未暂停。</li>
     *   <li>v29：档尾追加民生工单账本。旧档默认账本为空。</li>
     *   <li>v30：档尾追加试玩住宅、缺房进度与在途迁居。旧档默认尚未核对住宅，也没有在途迁居。</li>
     *   <li>v31：档尾追加王国决策、兵役欠账、口粮账与交战记录。</li>
     *   <li>v32：档尾追加野兽决策相位和牧群归属、出兵和急报计时、分城请求、自动灾害进度、居民伤病与传承、在途粮运和开拓航迹。</li>
     * </ul>
     *
     * <p><b>为什么野兽块取 v7 而不是 v5</b>：存档版本号是「谁先合谁占号」的资源 ——
     * v5 已被殖民落点占用、v6 已被附庸上缴扣减占用，野兽层让号取 v7，不插队。
     * 抢号会让别的分支的老档读成错位的块。</p>
     */
    public static final int WORLD_PROGRESS_VERSION = 32;
    public static final int RAID_PROGRESS_VERSION = 33;
    public static final int DATA_VERSION = RAID_PROGRESS_VERSION;
    public static final int REALM_VERSION = 31;
    public static final int TRIAL_LIFE_VERSION = 30;
    public static final int CIVIC_JOBS_VERSION = 29;
    public static final int MAX_CIVIC_JOBS_BYTES = 4 * 1024 * 1024;
    /** 没有民生扩展数据的普通沙盘使用原版可读的格式。 */
    public static final int SANDBOX_VERSION = 28;
    private static final int EXPANSION_PAUSE_VERSION = SANDBOX_VERSION;
    private static final byte[] EMPTY_CIVIC_BOOK = new CivicBook().encode();
    public final java.util.Set<Integer> expansionPauses = new java.util.LinkedHashSet<>();
    public static final int COLONY_RESIDENT_VERSION = 27;
    private static final int MAX_COLONY_REASON_BYTES = 1024;
    private static final int TRIAL_CLOCK_VERSION = 26;
    public int trialTime = -1;
    public static final int FOOD_DELIVERY_VERSION = 25;
    public record FoodDelivery(int cityId, int owner, int crops, int game) {}
    public List<FoodDelivery> deliveries = new ArrayList<>();
    public static final int CITY_TREND_VERSION = 24;
    private static final int MISSION_VERSION = 23;
    private static final int MAX_MISSION_REPORT_BYTES = 1024;
    private static final int FIELD_ORDER_VERSION = 23;
    public static final int FRONTIER_EXPEDITION_VERSION = 22;
    private static final int RESIDENT_APPEARANCE_VERSION = 21;
    private static final int NO_ACHIEVEMENTS_VERSION = 20;
    private static final int RESIDENT_FAMILY_VERSION = 19;
    public static final int CITY_STOCK_VERSION = 18;
    private static final int DEVELOPMENT_FOCUS_VERSION = 17;
    public static final int LOST_CAPITAL_VERSION = 16;
    private static final int WAR_DIRECTION_VERSION = 15;
    private static final int LIVE_CHRONICLE_VERSION = 14;
    private static final int ADVISOR_VERSION = 13;
    public static final int MAX_ADVISOR_BYTES = 4 * 1024 * 1024;
    public static final int EMPEROR_ORDERS_VERSION = 12;
    public static final int RESIDENT_CURSOR_VERSION = 11;
    public static final int CAMPAIGN_VERSION = 10;

    /** 从这一版起包含终局块。v2~v8 老档没有这一段。 */
    public static final int ENDING_VERSION = 9;

    /** 从这一版起，末尾带居民块。v2 / v3 老档没有这一段。 */
    public static final int RESIDENT_VERSION = 4;

    /** 从这一版起，末尾带殖民落点块。v2~v4 老档没有这一段（落点为空）。 */
    public static final int COLONY_VERSION = 5;

    /** 从这一版起，末尾带野兽块与袭城块。v2~v5 老档没有这一段。 */
    public static final int CREATURE_VERSION = 7;

    /** 从这一版起，城块带上城策词。v2 老档没有这一段。 */
    public static final int CITY_POLICY_VERSION = 3;

    /** 从这一版起，城块末尾带上附庸上缴扣减。v2 ~ v5 老档没有这一段。 */
    public static final int CITY_TRIBUTE_VERSION = 6;

    /** 从这一版起，城块末尾带上人口增长的小数余量。v2 ~ v7 老档没有这一段（补 0）。 */
    public static final int CITY_GROWTH_VERSION = 8;

    /** 老档 / 读不出来时的城策词（与 {@code sim.CityPolicy.EXPAND.id()} 同字）。 */
    public static final String DEFAULT_CITY_POLICY = "expand";

    private static final int MAGIC = 0x57425A31;
    private static final int MAX_CITIES = 4096;
    private static final int MAX_ARMIES = 4096;
    private static final int MAX_POLITIES = 1024;
    private static final int MAX_MAILS = 4096;
    private static final int MAX_ALLIANCES = 1024;
    private static final int MAX_DIPLO_TIMERS = 8192;
    private static final int MAX_TRIBUTES = 1024;
    private static final int MAX_NAME_BYTES = 128;
    /** 居民条数上限。超了整份存档作废（和 {@code MAX_CITIES} 同一套处理），别让坏档吃光内存。 */
    public static final int MAX_RESIDENTS = 200_000;
    /** 居民名长度上限（字节，UTF-8）。中文名最多三字 = 9 字节，64 留足余量。 */
    private static final int MAX_RESIDENT_NAME_BYTES = 64;
    /** 野兽条数上限。超了整份存档作废（和 {@code MAX_CITIES} 同一套处理）。 */
    public static final int MAX_CREATURES = 4096;
    /** 袭城记录条数上限。 */
    public static final int MAX_RAIDS = 256;
    /** 终局编年史条数上限（v9）。 */
    private static final int MAX_CHRONICLE = 512;
    private static final int MAX_LEGACY_ACHIEVEMENTS = 64;
    private static final int MAX_LEGACY_ACHIEVEMENT_ID_BYTES = 32;
    /** 物种键长度上限（字节，UTF-8）。{@code bandit} 这类键最长 6 字节，32 留足余量。 */
    private static final int MAX_SPECIES_KEY_BYTES = 32;
    private static final int MAX_PENDING_DISASTERS = 4096;
    private static final int MAX_DISASTER_KIND_BYTES = 32;
    private static final int MAX_VOYAGE_STEPS = SandboxSim.MAX_SETTLE_DISTANCE * 3 / 2;

    // 字段全部 public 且非 final + 有无参构造：Gson 能直接灌（工单 §二.3 要的「Gson 友好纯数据」），
    // 同时手写字节流留给 SavedData 落盘和单测往返用。
    public int dataVersion;
    public long seed;
    public long day;
    public int speed;
    public int settleMinDistance;
    public int marchSpeedBlocksPerDay;
    public int techFoodThreshold;
    public int playerPolityId;
    public int nextCityId;
    public int nextArmyId;
    public int nextPolityId;
    public List<PolityRecord> polities;
    public List<CityRecord> cities;
    public List<ArmyRecord> armies;

    // ---- v2（外交第一批）追加 ----
    /** 下一封信的 id。不存下来的话重开一局会和旧信撞号。 */
    public long nextMailId = 1L;
    /** 下一个联盟 id。 */
    public int nextAllianceId = 1;
    /** 备战期天数（{@code GameRules.warPrepDays} 的模拟层副本）。默认 5 见 {@code SimRules.WAR_PREP_DAYS_DEFAULT}。 */
    public int warPrepDays = 5;
    public List<MailRecord> mails = new ArrayList<>();
    public List<AllianceRecord> alliances = new ArrayList<>();
    public List<DiploTimerRecord> diploTimers = new ArrayList<>();
    public List<VassalTributeRecord> tributes = new ArrayList<>();
    public List<RelationRecord> relations = new ArrayList<>();
    public List<ConflictRecord> conflicts = new ArrayList<>();
    public List<VacancyRecord> vacancies = new ArrayList<>();

    public record RelationRecord(long pair, String stance, long tensionSince, int warDelay) {}
    public List<PlayerRecord> players = new ArrayList<>();
    public record PlayerRecord(String uuid, int polityId) {}
    public record ConflictRecord(long pair, long start, long end, String outcome,
                                 int battles, int attackerStrength, int defenderStrength,
                                 int attackerLosses, int defenderLosses, int citiesTaken,
                                 int winnerPolityId, int reparationsFood, int reparationsTroops) {}
    public record VacancyRecord(int polityId, String previousName) {}

    /** 王国仍然存活、故都仍在敌手时，每国最多保留一座故都。 */
    public List<LostCapitalRecord> lostCapitals = new ArrayList<>();
    public record LostCapitalRecord(int polityId, int cityId) {}

    // ---- v4（居民名册）追加 ----
    /** 全世界活着的居民。顺序 = 城创建顺序 + 城内出生顺序，编码逐字节确定。 */
    public List<ResidentRecord> residents = new ArrayList<>();

    /** 下一个尚未分配的居民编号。v2~v10 从名册推算。 */
    public int nextResidentId = 1;

    // ---- v5（殖民落点）追加 ----
    /**
     * 下一座新城的落点归属王国；{@code <= 0} 表示没有落点（v2~v4 老档一律如此）。
     * 没有落点时 {@link #colonyX} / {@link #colonyZ} / {@link #colonySetDay} 无意义。
     */
    public int colonyPolityId;
    public int colonyX;
    public int colonyZ;
    public long colonySetDay;

    public List<PendingAttackRecord> pendingAttacks = new ArrayList<>();
    public List<ArmyTargetRecord> armyTargets = new ArrayList<>();
    public List<ColonyTargetRecord> colonyTargets = new ArrayList<>();
    public List<ExpansionDayRecord> expansionDays = new ArrayList<>();
    public List<ColonyExpeditionRecord> colonyExpeditions = new ArrayList<>();
    public List<Mission> missions = new ArrayList<>();
    public List<FieldOrder.Report> fieldReports = new ArrayList<>();
    public List<CityTrendRecord> cityTrends = new ArrayList<>();

    public record CityTrendRecord(int cityId, int pendingExpansionPolityId, List<CityTrendDayRecord> days) {
        public CityTrendRecord {
            days = List.copyOf(days);
        }
    }

    public record CityTrendDayRecord(int polityId, CityTrend.Day value) {}
    public int nextMissionId = 1;
    public long missionRevision;
    /** 参谋负责读写的已确认命令，模拟本身不解释。 */
    public byte[] advisorOrders = new byte[0];
    /** 民生工单账本自行读写的内容。 */
    public byte[] civicJobs = new byte[0];
    public TrialLifeState.Snapshot trialLife = TrialLifeState.Snapshot.EMPTY;
    public RealmDecisions.Snapshot realmDecisions = RealmDecisions.Snapshot.EMPTY;
    public byte[] meals = new byte[0];
    public List<Engagement> engagements = new ArrayList<>();
    public final java.util.Map<Integer, Integer> manpowerDebt = new java.util.LinkedHashMap<>();
    public WorldProgress worldProgress = WorldProgress.EMPTY;
    /** 只记录偏离初始状态的居民，城内与在途居民共用编号空间。 */
    public final Map<Integer, ResidentProgress> residentProgress = new LinkedHashMap<>();
    public List<GrainShipment> grainShipments = List.of();
    public final Map<Integer, List<VoyagePoint>> colonyVoyages = new LinkedHashMap<>();

    public record ResidentProgress(float hazardHealth, long socialCode) {}
    public record VoyagePoint(int x, int z) {}

    public record WorldProgress(long creatureTicks, Map<Integer, Long> lastAttackDays,
                                int alertCityId, long alertUntilDay, long lastAlertDay,
                                Set<Integer> expansionRequests, DisasterProgress disasters) {
        public static final WorldProgress EMPTY = new WorldProgress(0, Map.of(), 0, -1, Long.MIN_VALUE,
                Set.of(), DisasterProgress.EMPTY);

        public WorldProgress {
            lastAttackDays = Collections.unmodifiableMap(new LinkedHashMap<>(lastAttackDays));
            expansionRequests = Collections.unmodifiableSet(new LinkedHashSet<>(expansionRequests));
        }
    }

    public record DisasterProgress(long lastCheckDay, Map<Integer, Long> lastHitDays,
                                   int triggeredThisYear, List<AutoDisaster> pending) {
        public static final DisasterProgress EMPTY = new DisasterProgress(Long.MIN_VALUE, Map.of(), 0, List.of());

        public DisasterProgress {
            lastHitDays = Collections.unmodifiableMap(new LinkedHashMap<>(lastHitDays));
            pending = List.copyOf(pending);
        }
    }

    /** 兵力已记在军队和城防里。这里只留战场绑定和战前数，恢复时不再次扣损。 */
    public record Engagement(int army, int enemy, int city, int owner, int x, int z, int attack, int defense) {}

    /** 选实时快照的写入版本。显式指定版本的历史存档仍按该版本编码。 */
    public void captureLife(int trialTime, CivicBook civic, TrialLifeState.Snapshot life) {
        this.trialTime = trialTime;
        trialLife = life;
        byte[] book = civic.encode();
        // 新账本也会编码内部版本、编号游标和空表。游标变化后仍须完整保留。
        boolean hasLife = trialTime >= 0 || !life.equals(TrialLifeState.Snapshot.EMPTY)
                || !Arrays.equals(book, EMPTY_CIVIC_BOOK);
        dataVersion = hasLife ? TRIAL_LIFE_VERSION : SANDBOX_VERSION;
        civicJobs = hasLife ? book : new byte[0];
    }

    public record PendingAttackRecord(int selfPolityId, int targetPolityId, int targetCityId, long warStartDay) {}
    public record ArmyTargetRecord(int armyId, int targetPolityId) {}
    public record ColonyTargetRecord(int polityId, int x, int z, long setDay) {}
    public record ExpansionDayRecord(int cityId, long day, boolean newColony) {}
    public record ColonyExpeditionRecord(int armyId, int homeX, int homeZ, int radius, int x, int z,
                                         int population, int food, boolean returning, int remainingSteps,
                                         long waitMillis, List<Integer> warnedPolities,
                                         List<ResidentRecord> residents, boolean autonomous, String reason) {
        public ColonyExpeditionRecord {
            warnedPolities = warnedPolities == null ? List.of() : warnedPolities.stream()
                    .filter(id -> id != null && id > 0).distinct().sorted().toList();
            residents = List.copyOf(residents);
            reason = reason == null ? "" : reason;
            if ((autonomous || !residents.isEmpty()) && residents.size() != population) {
                throw new IllegalArgumentException("开拓队队员数量与迁出人口不符");
            }
        }

        public ColonyExpeditionRecord(int armyId, int homeX, int homeZ, int radius, int x, int z,
                                      int population, int food, boolean returning, int remainingSteps,
                                      long waitMillis, List<Integer> warnedPolities) {
            this(armyId, homeX, homeZ, radius, x, z, population, food, returning, remainingSteps,
                    waitMillis, warnedPolities, List.of(), false, "");
        }

        public ColonyExpeditionRecord(int armyId, int homeX, int homeZ, int radius, int x, int z,
                                      int population, int food, boolean returning, int remainingSteps) {
            this(armyId, homeX, homeZ, radius, x, z, population, food, returning, remainingSteps, 0L, List.of());
        }
    }

    // ---- v7（野兽层）追加 ----
    /**
     * 野兽表。顺序 = 编号升序，编码逐字节确定。
     * 强盗与羊 / 狼同在这张表里（实现上共用一张表，语义上强盗是「袭城」不是「野兽」）。
     */
    public List<CreatureRecord> creatures = new ArrayList<>();

    /** 袭城记录。 */
    public List<RaidRecord> raids = new ArrayList<>();

    /** 下一头野兽的编号。不存下来重开一局会和旧 id 撞号。 */
    public int nextCreatureId = 1;

    /** 下一场袭城的编号。 */
    public int nextRaidId = 1;

    // ---- v9 终局 ----
    /**
     * 终局类型：{@code SimEnding.Kind} 的 ordinal；{@code -1} = 还没打完（v2~v8 老档一律如此）。
     * 下面的胜者与积分榜只在 {@code endingKind >= 0} 时有意义。
     */
    public int endingKind = -1;
    public long endingDay;
    public int endingVictorPolityId;
    public String endingVictorName = "";
    public int endingLastRivalPolityId;
    public String endingLastRivalName = "";
    public int endingTopScore;
    /** 终局排行榜（名次 / 王国 / 名 / 分 / 人口 / 城数），顺序就是名次顺序。 */
    public List<ScoreRowRecord> scoreboard = new ArrayList<>();
    /** 王国年表（日 / 事件类型 ordinal / 王国 id / 王国名），时间正序。 */
    public List<ChronicleRowRecord> chronicle = new ArrayList<>();

    /** Gson 用。 */
    public SimStateRecord() {
        this.dataVersion = DATA_VERSION;
        this.polities = new ArrayList<>();
        this.cities = new ArrayList<>();
        this.armies = new ArrayList<>();
    }

    public SimStateRecord(int dataVersion, long seed, long day, int speed, int settleMinDistance,
                          int marchSpeedBlocksPerDay, int techFoodThreshold, int playerPolityId,
                          int nextCityId, int nextArmyId, int nextPolityId,
                          List<PolityRecord> polities, List<CityRecord> cities, List<ArmyRecord> armies) {
        this.dataVersion = dataVersion;
        this.seed = seed;
        this.day = day;
        this.speed = speed;
        this.settleMinDistance = settleMinDistance;
        this.marchSpeedBlocksPerDay = marchSpeedBlocksPerDay;
        this.techFoodThreshold = techFoodThreshold;
        this.playerPolityId = playerPolityId;
        this.nextCityId = nextCityId;
        this.nextArmyId = nextArmyId;
        this.nextPolityId = nextPolityId;
        this.polities = new ArrayList<>(polities == null ? List.of() : polities);
        this.cities = new ArrayList<>(cities == null ? List.of() : cities);
        this.armies = new ArrayList<>(armies == null ? List.of() : armies);
    }

    /**
     * 王国。
     *
     * <p>{@code renown} / {@code vassalOf} 是 v2（外交第一批）加的。老的 4 参构造保留，
     * 当成「声望 0、不是附庸」，免得所有既有调用点都得改。</p>
     */
    public record PolityRecord(int id, String name, int colorArgb, int capitalCityId, int renown, int vassalOf) {

        public PolityRecord(int id, String name, int colorArgb, int capitalCityId) {
            this(id, name, colorArgb, capitalCityId, 0, 0);
        }
    }

    /**
     * 城。
     *
     * <p>{@code policy} 是 v3 加的城策词（{@code muster} / {@code expand} / {@code defend}）。
     * 老的 13 参构造保留 = 「默认档（expand）」，既有的构造点一行都不用改。</p>
     *
     * <p>{@code tributeDelta} 是 v6 加的附庸上缴扣减（见 {@code City.tributeDelta}），
     * 老构造补 0。</p>
     *
     * <p>{@code growthResidue} 是 v8 加的人口增长余量（见 {@code City.growthResidue}），
     * 老构造补 0。它必须真的存下来：读档后第一天的日增量和存档前必须接得上。</p>
     */
    public record CityRecord(int id, int polityId, int x, int z, String name, int population,
                             int food, int troops, int happiness, int tech, int tier, int walls,
                             long foundedDay, String policy, int tributeDelta,
                             double growthResidue, DevelopmentFocus developmentFocus,
                             int wood, int stone, int coal, int iron, int diamond) {

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay, String policy, int tributeDelta,
                          double growthResidue, DevelopmentFocus developmentFocus) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, policy, tributeDelta, growthResidue, developmentFocus,
                    City.INITIAL_WOOD, City.INITIAL_STONE, 0, 0, 0);
        }

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay, String policy, int tributeDelta, double growthResidue) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, policy, tributeDelta, growthResidue, DevelopmentFocus.BALANCED);
        }

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay, String policy, int tributeDelta) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, policy, tributeDelta, 0.0d);
        }

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay, String policy) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, policy, 0, 0.0d);
        }

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, DEFAULT_CITY_POLICY, 0, 0.0d);
        }

        /** 存档用的政策词；{@code null} / 空串一律当默认档。 */
        public String policyId() {
            return policy == null || policy.isEmpty() ? DEFAULT_CITY_POLICY : policy;
        }
    }

    /** 军队。 */
    public record ArmyRecord(int id, int polityId, int homeCityId, int x, int z, int strength,
                             int targetCityId, boolean marching, boolean reinforcing) {
        public ArmyRecord(int id, int polityId, int homeCityId, int x, int z, int strength,
                          int targetCityId, boolean marching) {
            this(id, polityId, homeCityId, x, z, strength, targetCityId, marching, false);
        }
    }

    /** 一封信。类型 / 状态存 ordinal，省字节也省得写两套名字映射。 */
    public record MailRecord(long id, int fromPolityId, int toPolityId, int typeOrdinal, long createdDay,
                             int statusOrdinal, long counterId, String note) {
    }

    /** 一个联盟。成员表按入盟顺序存。 */
    public record AllianceRecord(int id, String name, int colorArgb, long foundedDay, int level,
                                 List<Integer> memberPolityIds) {
    }

    /**
     * 一对国家的两个外交计时器，合成一条存：{@code warStartDay}（备战到期日）和
     * {@code peaceCooldownUntil}（停战冷却结束日）。没有的都写 -1，旧档未记进攻方时用 0。
     */
    public record DiploTimerRecord(long stanceKey, long warStartDay, long peaceCooldownUntil, int attacker) {
        public DiploTimerRecord(long stanceKey, long warStartDay, long peaceCooldownUntil) {
            this(stanceKey, warStartDay, peaceCooldownUntil, 0);
        }
    }

    /** 附庸的上缴账本：上次上缴是哪天。 */
    public record VassalTributeRecord(int vassalPolityId, long lastTributeDay) {
    }

    /**
     * 一个居民。v19 起保存双亲编号（0 表示初始成年人）和最近生育日（-1 表示从未生育）。
     *
     * <p>{@code dutyOrdinal} 存 {@code ResidentDuty} 的 ordinal；读取时越界落回 {@code CITIZEN}，
     * 不让手改档炸掉整份存档。</p>
     */
    public record ResidentRecord(int id, int cityId, String name, int dutyOrdinal, long bornDay,
                                 int parentA, int parentB, long lastBirthDay, int appearanceCode) {
        public ResidentRecord(int id, int cityId, String name, int dutyOrdinal, long bornDay,
                              int parentA, int parentB, long lastBirthDay) {
            this(id, cityId, name, dutyOrdinal, bornDay, parentA, parentB, lastBirthDay, 0);
        }

        public ResidentRecord(int id, int cityId, String name, int dutyOrdinal, long bornDay) {
            this(id, cityId, name, dutyOrdinal, bornDay, 0, 0, -1L);
        }
    }

    /**
     * 一头野兽（v5）。
     *
     * <p>{@code x} / {@code z} 直接存 double：位置是模拟层的权威值，×100 取整会引入每步都在变的
     * 量化误差，而一条野兽才多 8 字节，整表 128 条也就 1 KB，不值得省。</p>
     *
     * <p>{@code stateOrdinal} 存 {@code CreatureState} 的 ordinal，{@code speciesKey} 是物种表键；
     * 两者越界 / 不认识时由读档侧落回默认值，不让手改档炸掉整份存档。</p>
     */
    public record CreatureRecord(int id, String speciesKey, double x, double z, float health,
                                 int stateOrdinal, int targetCreatureId, int targetCityId,
                                 long bornDay, int herdCityId) {
        public CreatureRecord(int id, String speciesKey, double x, double z, float health,
                              int stateOrdinal, int targetCreatureId, int targetCityId, long bornDay) {
            this(id, speciesKey, x, z, health, stateOrdinal, targetCreatureId, targetCityId, bornDay, 0);
        }

        private CreatureRecord withHerdCity(int cityId) {
            return new CreatureRecord(id, speciesKey, x, z, health, stateOrdinal, targetCreatureId,
                    targetCityId, bornDay, cityId);
        }
    }

    /** 一场袭城（v7 起，v33 保存撤退时间和结局读数）。阶段与结果都存 ordinal。 */
    public record RaidRecord(int id, int targetCityId, long startDay, int remaining,
                             int stageOrdinal, int outcomeOrdinal, long retreatDay,
                             int foodStolen, int banditDeaths, int residentDeaths, int survivors) {
        public RaidRecord(int id, int targetCityId, long startDay, int remaining,
                          int stageOrdinal, int outcomeOrdinal) {
            this(id, targetCityId, startDay, remaining, stageOrdinal, outcomeOrdinal, -1, -1, -1, -1, -1);
        }
    }

    /** 终局排行榜的一行（v9，item 302）。 */
    public record ScoreRowRecord(int rank, int polityId, String name, int score,
                                 int population, int cityCount) {
    }

    /** 终局编年史的一行（v9，item 302）；{@code kind} 是 {@code SimEventKind} 的 ordinal。 */
    public record ChronicleRowRecord(long day, int kind, int polityId, String name) {
    }

    /** dataVersion 不是 {@link #DATA_VERSION}。调用方接住它、记日志、当没有存档。 */
    public static final class UnsupportedVersionException extends RuntimeException {
        public UnsupportedVersionException(String message) {
            super(message);
        }
    }

    public int cityCount() {
        return cities.size();
    }

    int armyCount() {
        return armies.size();
    }

    // ---------------------------------------------------------------- 编解码

    /** 自写字节流：紧凑、确定性、不靠反射。存档直接塞进 SavedData 的一个 byte[]。 */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + cities.size() * 48 + armies.size() * 32);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(dataVersion);
            out.writeLong(seed);
            out.writeLong(day);
            out.writeInt(speed);
            out.writeInt(settleMinDistance);
            out.writeInt(marchSpeedBlocksPerDay);
            out.writeInt(techFoodThreshold);
            out.writeInt(playerPolityId);
            out.writeInt(nextCityId);
            out.writeInt(nextArmyId);
            out.writeInt(nextPolityId);
            out.writeInt(polities.size());
            for (PolityRecord polity : polities) {
                out.writeInt(polity.id());
                writeString(out, polity.name());
                out.writeInt(polity.colorArgb());
                out.writeInt(polity.capitalCityId());
                out.writeInt(polity.renown());
                out.writeInt(polity.vassalOf());
            }
            out.writeInt(cities.size());
            for (CityRecord city : cities) {
                out.writeInt(city.id());
                out.writeInt(city.polityId());
                out.writeInt(city.x());
                out.writeInt(city.z());
                writeString(out, city.name());
                out.writeInt(city.population());
                out.writeInt(city.food());
                out.writeInt(city.troops());
                out.writeInt(city.happiness());
                out.writeInt(city.tech());
                out.writeInt(city.tier());
                out.writeInt(city.walls());
                out.writeLong(city.foundedDay());
                if (dataVersion >= CITY_POLICY_VERSION) {
                    writeString(out, city.policyId());
                }
                if (dataVersion >= CITY_TRIBUTE_VERSION) {
                    out.writeInt(city.tributeDelta());
                }
                if (dataVersion >= CITY_GROWTH_VERSION) {
                    out.writeDouble(city.growthResidue());
                }
                if (dataVersion >= DEVELOPMENT_FOCUS_VERSION) {
                    writeString(out, city.developmentFocus().name());
                }
                if (dataVersion >= CITY_STOCK_VERSION) {
                    out.writeInt(city.wood());
                    out.writeInt(city.stone());
                    out.writeInt(city.coal());
                    out.writeInt(city.iron());
                    out.writeInt(city.diamond());
                }
            }
            out.writeInt(armies.size());
            for (ArmyRecord army : armies) {
                out.writeInt(army.id());
                out.writeInt(army.polityId());
                out.writeInt(army.homeCityId());
                out.writeInt(army.x());
                out.writeInt(army.z());
                out.writeInt(army.strength());
                out.writeInt(army.targetCityId());
                out.writeBoolean(army.marching());
                if (dataVersion >= CAMPAIGN_VERSION) out.writeBoolean(army.reinforcing());
            }

            // ---- v2：外交切片 ----
            out.writeLong(nextMailId);
            out.writeInt(nextAllianceId);
            out.writeInt(warPrepDays);
            out.writeInt(mails.size());
            for (MailRecord mail : mails) {
                out.writeLong(mail.id());
                out.writeInt(mail.fromPolityId());
                out.writeInt(mail.toPolityId());
                out.writeInt(mail.typeOrdinal());
                out.writeLong(mail.createdDay());
                out.writeInt(mail.statusOrdinal());
                out.writeLong(mail.counterId());
                writeString(out, mail.note());
            }
            out.writeInt(alliances.size());
            for (AllianceRecord alliance : alliances) {
                out.writeInt(alliance.id());
                writeString(out, alliance.name());
                out.writeInt(alliance.colorArgb());
                out.writeLong(alliance.foundedDay());
                out.writeInt(alliance.level());
                List<Integer> members = alliance.memberPolityIds() == null ? List.of() : alliance.memberPolityIds();
                out.writeInt(members.size());
                for (Integer member : members) {
                    out.writeInt(member == null ? 0 : member);
                }
            }
            out.writeInt(diploTimers.size());
            for (DiploTimerRecord timer : diploTimers) {
                out.writeLong(timer.stanceKey());
                out.writeLong(timer.warStartDay());
                out.writeLong(timer.peaceCooldownUntil());
                if (dataVersion >= WAR_DIRECTION_VERSION) out.writeInt(timer.attacker());
            }
            out.writeInt(tributes.size());
            for (VassalTributeRecord tribute : tributes) {
                out.writeInt(tribute.vassalPolityId());
                out.writeLong(tribute.lastTributeDay());
            }

            // ---- v4：居民名册（放最后；v3 老档写到这儿就结束了）----
            if (dataVersion >= RESIDENT_VERSION) {
                List<ResidentRecord> people = residents == null ? List.of() : residents;
                writeVarInt(out, people.size());
                for (ResidentRecord resident : people) {
                    writeResident(out, resident, dataVersion);
                }
            }

            // ---- v5：殖民落点（v4 老档写到这儿就结束了）----
            if (dataVersion >= COLONY_VERSION) {
                out.writeInt(colonyPolityId);
                out.writeInt(colonyX);
                out.writeInt(colonyZ);
                out.writeLong(colonySetDay);
            }

            // ---- v7：野兽层（野兽块 + 袭城块，放最后）----
            if (dataVersion >= CREATURE_VERSION) {
                List<CreatureRecord> beings = creatures == null ? List.of() : creatures;
                writeVarInt(out, beings.size());
                for (CreatureRecord creature : beings) {
                    out.writeInt(creature.id());
                    writeString(out, creature.speciesKey(), MAX_SPECIES_KEY_BYTES);
                    out.writeDouble(creature.x());
                    out.writeDouble(creature.z());
                    out.writeFloat(creature.health());
                    out.writeByte(creature.stateOrdinal());
                    out.writeInt(creature.targetCreatureId());
                    out.writeInt(creature.targetCityId());
                    writeVarLong(out, creature.bornDay());
                }

                List<RaidRecord> raidList = raids == null ? List.of() : raids;
                writeVarInt(out, raidList.size());
                for (RaidRecord raid : raidList) {
                    out.writeInt(raid.id());
                    out.writeInt(raid.targetCityId());
                    writeVarLong(out, raid.startDay());
                    out.writeInt(raid.remaining());
                    out.writeByte(raid.stageOrdinal());
                    out.writeByte(raid.outcomeOrdinal());
                    if (dataVersion >= RAID_PROGRESS_VERSION) {
                        out.writeLong(raid.retreatDay());
                        out.writeInt(raid.foodStolen());
                        out.writeInt(raid.banditDeaths());
                        out.writeInt(raid.residentDeaths());
                        out.writeInt(raid.survivors());
                    }
                }
                out.writeInt(nextCreatureId);
                out.writeInt(nextRaidId);
            }

            // ---- 终局（v9 起）----
            if (dataVersion >= ENDING_VERSION) {
                out.writeInt(endingKind);
                if (endingKind >= 0) {
                    writeVarLong(out, endingDay);
                    out.writeInt(endingVictorPolityId);
                    writeString(out, endingVictorName == null ? "" : endingVictorName);
                    out.writeInt(endingLastRivalPolityId);
                    writeString(out, endingLastRivalName == null ? "" : endingLastRivalName);
                    out.writeInt(endingTopScore);
                    List<ScoreRowRecord> rows = scoreboard == null ? List.of() : scoreboard;
                    writeVarInt(out, rows.size());
                    for (ScoreRowRecord row : rows) {
                        writeVarInt(out, row.rank());
                        out.writeInt(row.polityId());
                        writeString(out, row.name() == null ? "" : row.name());
                        writeVarInt(out, row.score());
                        writeVarInt(out, row.population());
                        writeVarInt(out, row.cityCount());
                    }
                }
                if (endingKind >= 0 || dataVersion >= LIVE_CHRONICLE_VERSION) {
                    List<ChronicleRowRecord> lines = chronicle == null ? List.of() : chronicle;
                    writeVarInt(out, lines.size());
                    for (ChronicleRowRecord row : lines) {
                        writeVarLong(out, row.day());
                        out.writeInt(row.kind());
                        out.writeInt(row.polityId());
                        writeString(out, row.name() == null ? "" : row.name());
                    }
                }
                if (dataVersion < NO_ACHIEVEMENTS_VERSION) {
                    writeVarInt(out, 0); // 按旧版本编码时补一个空成就块。
                }
            }
            if (dataVersion >= CAMPAIGN_VERSION) {
                out.writeInt(relations.size());
                for (RelationRecord relation : relations) {
                    out.writeLong(relation.pair());
                    writeString(out, relation.stance());
                    out.writeLong(relation.tensionSince());
                    out.writeInt(relation.warDelay());
                }
                out.writeInt(conflicts.size());
                for (ConflictRecord war : conflicts) {
                    out.writeLong(war.pair());
                    out.writeLong(war.start());
                    out.writeLong(war.end());
                    writeString(out, war.outcome());
                    out.writeInt(war.battles());
                    out.writeInt(war.attackerStrength());
                    out.writeInt(war.defenderStrength());
                    out.writeInt(war.attackerLosses());
                    out.writeInt(war.defenderLosses());
                    out.writeInt(war.citiesTaken());
                    out.writeInt(war.winnerPolityId());
                    out.writeInt(war.reparationsFood());
                    out.writeInt(war.reparationsTroops());
                }
                out.writeInt(vacancies.size());
                for (VacancyRecord vacancy : vacancies) {
                    out.writeInt(vacancy.polityId());
                    writeString(out, vacancy.previousName(), MAX_RESIDENT_NAME_BYTES);
                }
                out.writeInt(players.size());
                for (PlayerRecord player : players) {
                    writeString(out, player.uuid());
                    out.writeInt(player.polityId());
                }
            }
            if (dataVersion >= RESIDENT_CURSOR_VERSION) {
                out.writeInt(nextResidentId);
            }
            if (dataVersion >= EMPEROR_ORDERS_VERSION) {
                writeEmperorOrders(out);
            }
            if (dataVersion >= ADVISOR_VERSION) {
                if (advisorOrders.length > MAX_ADVISOR_BYTES) throw new IllegalArgumentException("参谋待办过大");
                out.writeInt(advisorOrders.length);
                out.write(advisorOrders);
            }
            if (dataVersion >= LOST_CAPITAL_VERSION) {
                out.writeInt(lostCapitals.size());
                for (LostCapitalRecord loss : lostCapitals) {
                    out.writeInt(loss.polityId());
                    out.writeInt(loss.cityId());
                }
            }
            if (dataVersion >= MISSION_VERSION) {
                out.writeInt(nextMissionId);
                out.writeLong(missionRevision);
                out.writeInt(missions.size());
                for (Mission mission : missions) {
                    out.writeInt(mission.id());
                    out.writeInt(mission.polityId());
                    writeString(out, mission.type().name());
                    writeString(out, mission.state().name());
                    out.writeInt(mission.cityId());
                    out.writeInt(mission.x());
                    out.writeInt(mission.z());
                    out.writeInt(mission.threshold());
                    out.writeInt(mission.armyId());
                    out.writeLong(mission.revision());
                    writeString(out, mission.report(), MAX_MISSION_REPORT_BYTES);
                }
            }
            if (dataVersion >= FIELD_ORDER_VERSION) {
                out.writeInt(fieldReports.size());
                for (FieldOrder.Report report : fieldReports) {
                    writeFieldReport(out, report);
                }
            }
            if (dataVersion >= CITY_TREND_VERSION) {
                writeCityTrends(out, day, cityTrends);
            }
            if (dataVersion >= FOOD_DELIVERY_VERSION) {
                out.writeInt(deliveries.size());
                for (var entry : deliveries) {
                    out.writeInt(entry.cityId()); out.writeInt(entry.owner());
                    out.writeInt(entry.crops()); out.writeInt(entry.game());
                }
            }
            if (dataVersion >= TRIAL_CLOCK_VERSION) out.writeInt(trialTime);
            if (dataVersion >= EXPANSION_PAUSE_VERSION) {
                out.writeInt(expansionPauses.size());
                for (int id : expansionPauses) out.writeInt(id);
            }
            if (dataVersion >= CIVIC_JOBS_VERSION) {
                if (civicJobs.length > MAX_CIVIC_JOBS_BYTES) throw new IllegalArgumentException("民生工单账本过大");
                out.writeInt(civicJobs.length);
                out.write(civicJobs);
            }
            if (dataVersion >= TRIAL_LIFE_VERSION) writeTrialLife(out, trialLife);
            if (dataVersion >= REALM_VERSION) {
                RealmDecisionStore.write(out, realmDecisions);
                out.writeInt(manpowerDebt.size());
                for (var entry : manpowerDebt.entrySet()) {
                    out.writeInt(entry.getKey());
                    out.writeInt(entry.getValue());
                }
                if (meals.length > MAX_CIVIC_JOBS_BYTES) throw new IllegalArgumentException("居民口粮账过大");
                out.writeInt(meals.length);
                out.write(meals);
                out.writeInt(engagements.size());
                for (Engagement e : engagements) {
                    out.writeInt(e.army());
                    out.writeInt(e.enemy());
                    out.writeInt(e.city());
                    out.writeInt(e.owner());
                    out.writeInt(e.x());
                    out.writeInt(e.z());
                    out.writeInt(e.attack());
                    out.writeInt(e.defense());
                }
            }
            if (dataVersion >= WORLD_PROGRESS_VERSION) {
                writeWorldProgress(out, worldProgress);
                writeResidentProgress(out, residentProgress);
                writeGrainShipments(out, grainShipments);
                writeColonyVoyages(out, colonyVoyages);
                writeCreatureHerds(out, creatures);
            }
        } catch (IOException e) {
            throw new IllegalStateException("存档编码失败", e);
        }
        return bytes.toByteArray();
    }

    /** 解不出来（魔数不对 / 结构坏 / 越界）抛 {@link IllegalArgumentException}。 */
    public static SimStateRecord decode(byte[] data) {
        if (data == null || data.length < 8) {
            throw new IllegalArgumentException("存档太短：" + (data == null ? 0 : data.length) + " 字节");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IllegalArgumentException("存档魔数不对：0x" + Integer.toHexString(magic));
            }
            int dataVersion = in.readInt();
            if (dataVersion < 2 || dataVersion > DATA_VERSION) {
                throw new UnsupportedVersionException("存档版本 " + dataVersion + " 不认识（当前 " + DATA_VERSION + "）");
            }
            long seed = in.readLong();
            long day = in.readLong();
            int speed = in.readInt();
            int settleMinDistance = in.readInt();
            int marchSpeed = in.readInt();
            int techFoodThreshold = in.readInt();
            int playerPolityId = in.readInt();
            int nextCityId = in.readInt();
            int nextArmyId = in.readInt();
            int nextPolityId = in.readInt();
            int polityCount = readCount(in, MAX_POLITIES, "王国");
            List<PolityRecord> polities = new ArrayList<>(polityCount);
            for (int i = 0; i < polityCount; i++) {
                polities.add(new PolityRecord(in.readInt(), readString(in), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt()));
            }
            int cityCount = readCount(in, MAX_CITIES, "城");
            List<CityRecord> cities = new ArrayList<>(cityCount);
            for (int i = 0; i < cityCount; i++) {
                int id = in.readInt();
                int polityId = in.readInt();
                int x = in.readInt();
                int z = in.readInt();
                String name = readString(in);
                int population = in.readInt();
                int food = in.readInt();
                int troops = in.readInt();
                int happiness = in.readInt();
                int tech = in.readInt();
                int tier = in.readInt();
                int walls = in.readInt();
                long foundedDay = in.readLong();
                // v2 老档没有这一段：整座城按默认档（expand）补，不报错。
                String policy = dataVersion >= CITY_POLICY_VERSION ? readString(in) : DEFAULT_CITY_POLICY;
                // v6 之前没有上缴扣减：补 0（＝还没缴过）。
                int tributeDelta = dataVersion >= CITY_TRIBUTE_VERSION ? in.readInt() : 0;
                // v8 之前没有增长余量：补 0（＝那天刚好没零头）。
                double growthResidue = dataVersion >= CITY_GROWTH_VERSION ? in.readDouble() : 0.0d;
                DevelopmentFocus focus = dataVersion >= DEVELOPMENT_FOCUS_VERSION
                        ? DevelopmentFocus.valueOf(readString(in)) : DevelopmentFocus.BALANCED;
                if (dataVersion >= CITY_STOCK_VERSION) {
                    int wood = in.readInt();
                    int stone = in.readInt();
                    int coal = in.readInt();
                    int iron = in.readInt();
                    int diamond = in.readInt();
                    cities.add(new CityRecord(id, polityId, x, z, name, population, food, troops,
                            happiness, tech, tier, walls, foundedDay, policy, tributeDelta,
                            growthResidue, focus, wood, stone, coal, iron, diamond));
                } else {
                    cities.add(new CityRecord(id, polityId, x, z, name, population, food, troops,
                            happiness, tech, tier, walls, foundedDay, policy, tributeDelta,
                            growthResidue, focus));
                }
            }
            int armyCount = readCount(in, MAX_ARMIES, "军队");
            List<ArmyRecord> armies = new ArrayList<>(armyCount);
            for (int i = 0; i < armyCount; i++) {
                armies.add(new ArmyRecord(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt(), in.readInt(), in.readBoolean(),
                        dataVersion >= CAMPAIGN_VERSION && in.readBoolean()));
            }
            SimStateRecord state = new SimStateRecord(dataVersion, seed, day, speed, settleMinDistance, marchSpeed,
                    techFoodThreshold, playerPolityId, nextCityId, nextArmyId, nextPolityId,
                    polities, cities, armies);
            readDiplomacy(in, state);
            readResidents(in, state);
            // 顺序必须与 encode 一致：先 v5 的殖民落点块，再 v7 的野兽块与袭城块。
            readColony(in, state);
            readCreatures(in, state);
            readRaids(in, state);
            readEnding(in, state);
            if (dataVersion >= CAMPAIGN_VERSION) {
                int pairs = MAX_POLITIES * (MAX_POLITIES - 1) / 2;
                int relations = readCount(in, pairs, "国家关系");
                for (int i = 0; i < relations; i++) {
                    state.relations.add(new RelationRecord(in.readLong(), readString(in), in.readLong(), in.readInt()));
                }
                int conflicts = readCount(in, pairs, "战争记录");
                for (int i = 0; i < conflicts; i++) {
                    state.conflicts.add(new ConflictRecord(in.readLong(), in.readLong(), in.readLong(),
                            readString(in), in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt()));
                }
                int vacancies = readCount(in, MAX_POLITIES, "空缺王位");
                for (int i = 0; i < vacancies; i++) {
                    state.vacancies.add(new VacancyRecord(in.readInt(), readString(in, MAX_RESIDENT_NAME_BYTES)));
                }
                int players = readCount(in, MAX_CITIES, "玩家归属");
                for (int i = 0; i < players; i++) {
                    state.players.add(new PlayerRecord(readString(in), in.readInt()));
                }
            }
            if (dataVersion >= RESIDENT_CURSOR_VERSION) {
                state.nextResidentId = in.readInt();
            }
            if (dataVersion >= EMPEROR_ORDERS_VERSION) {
                readEmperorOrders(in, state);
            }
            if (dataVersion >= ADVISOR_VERSION) {
                state.advisorOrders = new byte[readCount(in, MAX_ADVISOR_BYTES, "参谋待办字节")];
                in.readFully(state.advisorOrders);
            }
            if (dataVersion >= LOST_CAPITAL_VERSION) {
                int losses = readCount(in, MAX_POLITIES, "失都记录");
                for (int i = 0; i < losses; i++) {
                    state.lostCapitals.add(new LostCapitalRecord(in.readInt(), in.readInt()));
                }
            }
            if (dataVersion >= MISSION_VERSION) {
                state.nextMissionId = in.readInt();
                state.missionRevision = in.readLong();
                int count = readCount(in, MAX_POLITIES * Mission.MAX_PER_POLITY, "委托记录");
                for (int i = 0; i < count; i++) {
                    state.missions.add(new Mission(in.readInt(), in.readInt(), Mission.Type.valueOf(readString(in)),
                            Mission.State.valueOf(readString(in)), in.readInt(), in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), in.readLong(), readString(in, MAX_MISSION_REPORT_BYTES)));
                }
            }
            if (dataVersion >= FIELD_ORDER_VERSION) {
                int count = readCount(in, MAX_ARMIES + FieldOrder.MAX_FINISHED, "野外小队回报");
                for (int i = 0; i < count; i++) {
                    state.fieldReports.add(readFieldReport(in));
                }
            }
            if (dataVersion >= CITY_TREND_VERSION) {
                readCityTrends(in, state);
            }
            if (dataVersion >= FOOD_DELIVERY_VERSION) {
                int count = readCount(in, MAX_CITIES, "当日收获");
                for (int i = 0; i < count; i++) {
                    var item = new FoodDelivery(in.readInt(), in.readInt(), in.readInt(), in.readInt());
                    if (item.crops() < 0 || item.game() < 0 || (long) item.crops() + item.game() > Integer.MAX_VALUE)
                        throw new IllegalArgumentException("无效收获量");
                    state.deliveries.add(item);
                }
            }
            if (dataVersion >= TRIAL_CLOCK_VERSION) {
                state.trialTime = in.readInt();
                if (state.trialTime < -1 || state.trialTime >= SimControl.TRIAL_DAY_TICKS)
                    throw new IllegalArgumentException("无效的试玩时刻");
            }
            if (dataVersion >= EXPANSION_PAUSE_VERSION) {
                int pauses = readCount(in, MAX_POLITIES, "暂停开拓王国");
                for (int i = 0; i < pauses; i++) state.expansionPauses.add(in.readInt());
            }
            if (dataVersion >= CIVIC_JOBS_VERSION) {
                state.civicJobs = new byte[readCount(in, MAX_CIVIC_JOBS_BYTES, "民生工单账本字节")];
                in.readFully(state.civicJobs);
            }
            if (dataVersion >= TRIAL_LIFE_VERSION) state.trialLife = readTrialLife(in);
            if (dataVersion >= REALM_VERSION) {
                state.realmDecisions = RealmDecisionStore.read(in);
                int debts = readCount(in, MAX_CITIES, "兵役欠账");
                for (int i = 0; i < debts; i++) {
                    int city = in.readInt(), debt = in.readInt();
                    if (city <= 0 || debt <= 0 || state.manpowerDebt.put(city, debt) != null)
                        throw new IllegalArgumentException("无效或重复的兵役欠账");
                }
                state.meals = new byte[readCount(in, MAX_CIVIC_JOBS_BYTES, "居民口粮账")];
                in.readFully(state.meals);
                int count = readCount(in, state.armies.size(), "交战记录");
                for (int i = 0; i < count; i++) {
                    state.engagements.add(new Engagement(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), in.readInt(), in.readInt()));
                }
            }
            if (dataVersion >= WORLD_PROGRESS_VERSION) {
                state.worldProgress = readWorldProgress(in, day);
                readResidentProgress(in, state.residentProgress);
                state.grainShipments = readGrainShipments(in);
                readColonyVoyages(in, state.colonyVoyages);
                readCreatureHerds(in, state.creatures);
            }
            return state;
        } catch (IOException e) {
            throw new IllegalArgumentException("存档解包失败：" + e.getMessage(), e);
        }
    }

    private static void writeWorldProgress(DataOutputStream out, WorldProgress progress) throws IOException {
        DisasterProgress disasters = progress.disasters();
        if (progress.lastAttackDays().size() > MAX_POLITIES || progress.expansionRequests().size() > MAX_CITIES
                || disasters.lastHitDays().size() > MAX_CITIES || disasters.pending().size() > MAX_PENDING_DISASTERS) {
            throw new IllegalArgumentException("世界进度记录数量越界");
        }
        out.writeLong(progress.creatureTicks());
        writeDayMap(out, progress.lastAttackDays());
        out.writeInt(progress.alertCityId());
        out.writeLong(progress.alertUntilDay());
        out.writeLong(progress.lastAlertDay());
        out.writeInt(progress.expansionRequests().size());
        for (int city : progress.expansionRequests()) out.writeInt(city);
        out.writeLong(disasters.lastCheckDay());
        writeDayMap(out, disasters.lastHitDays());
        out.writeInt(disasters.triggeredThisYear());
        out.writeInt(disasters.pending().size());
        for (AutoDisaster disaster : disasters.pending()) {
            out.writeLong(disaster.day());
            writeString(out, disaster.kindId(), MAX_DISASTER_KIND_BYTES);
            out.writeInt(disaster.cityId());
            out.writeInt(disaster.x());
            out.writeInt(disaster.z());
            out.writeInt(disaster.radius());
            out.writeInt(disaster.strength());
        }
    }

    private static WorldProgress readWorldProgress(DataInputStream in, long day) throws IOException {
        long creatureTicks = in.readLong();
        Map<Integer, Long> lastAttackDays = readDayMap(in, MAX_POLITIES, day, "出兵日");
        int alertCity = in.readInt();
        long alertUntil = in.readLong();
        long lastAlert = in.readLong();
        if (creatureTicks < 0 || alertCity < 0 || alertUntil < -1 || !validOptionalDay(lastAlert, day)) {
            throw new IllegalArgumentException("无效的野兽相位或急报进度");
        }
        int requests = readCount(in, MAX_CITIES, "分城请求");
        Set<Integer> expansionRequests = new LinkedHashSet<>();
        for (int i = 0; i < requests; i++) {
            int city = in.readInt();
            if (city <= 0 || !expansionRequests.add(city)) throw new IllegalArgumentException("无效或重复的分城请求");
        }
        long lastCheck = in.readLong();
        if (!validOptionalDay(lastCheck, day)) throw new IllegalArgumentException("无效的灾害抽签日");
        Map<Integer, Long> lastHitDays = readDayMap(in, MAX_CITIES, day, "受灾日");
        int triggered = readCount(in, SimRules.DISASTER_AUTO_MAX_PER_YEAR, "今年已调度灾害数");
        int pendingCount = readCount(in, MAX_PENDING_DISASTERS, "待执行灾害");
        List<AutoDisaster> pending = new ArrayList<>(pendingCount);
        for (int i = 0; i < pendingCount; i++) {
            var disaster = new AutoDisaster(in.readLong(), readString(in, MAX_DISASTER_KIND_BYTES),
                    in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
            if (disaster.day() < 0 || disaster.day() > day || disaster.kindId().isBlank()
                    || disaster.cityId() <= 0 || disaster.radius() <= 0 || disaster.strength() <= 0) {
                throw new IllegalArgumentException("无效的待执行灾害");
            }
            pending.add(disaster);
        }
        return new WorldProgress(creatureTicks, lastAttackDays, alertCity, alertUntil, lastAlert, expansionRequests,
                new DisasterProgress(lastCheck, lastHitDays, triggered, pending));
    }

    private static boolean validOptionalDay(long value, long day) {
        return value == Long.MIN_VALUE || (value >= 0 && value <= day);
    }

    private static void writeDayMap(DataOutputStream out, Map<Integer, Long> days) throws IOException {
        out.writeInt(days.size());
        for (var entry : days.entrySet()) {
            out.writeInt(entry.getKey());
            out.writeLong(entry.getValue());
        }
    }

    private static Map<Integer, Long> readDayMap(DataInputStream in, int max, long day, String name) throws IOException {
        int count = readCount(in, max, name);
        Map<Integer, Long> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int id = in.readInt();
            long recordedDay = in.readLong();
            if (id <= 0 || recordedDay < 0 || recordedDay > day || result.put(id, recordedDay) != null) {
                throw new IllegalArgumentException("无效或重复的" + name);
            }
        }
        return result;
    }

    private static void writeResidentProgress(DataOutputStream out, Map<Integer, ResidentProgress> progress) throws IOException {
        if (progress.size() > MAX_RESIDENTS) throw new IllegalArgumentException("居民进度记录数量越界");
        out.writeInt(progress.size());
        for (var entry : progress.entrySet()) {
            out.writeInt(entry.getKey());
            out.writeFloat(entry.getValue().hazardHealth());
            out.writeLong(entry.getValue().socialCode());
        }
    }

    private static void readResidentProgress(DataInputStream in, Map<Integer, ResidentProgress> progress) throws IOException {
        int count = readCount(in, MAX_RESIDENTS, "居民进度");
        for (int i = 0; i < count; i++) {
            int resident = in.readInt();
            float health = in.readFloat();
            var saved = new ResidentProgress(health, in.readLong());
            if (resident <= 0 || !Float.isFinite(health) || health < 0 || health > SimHazardRules.RESIDENT_ENV_HEALTH
                    || progress.put(resident, saved) != null) {
                throw new IllegalArgumentException("无效或重复的居民进度记录");
            }
        }
    }

    private static void writeGrainShipments(DataOutputStream out, List<GrainShipment> shipments) throws IOException {
        if (shipments.size() > MAX_CITIES) throw new IllegalArgumentException("在途粮运记录数量越界");
        out.writeInt(shipments.size());
        for (GrainShipment shipment : shipments) {
            out.writeInt(shipment.sourceCityId());
            out.writeInt(shipment.sourcePolityId());
            out.writeInt(shipment.targetCityId());
            out.writeInt(shipment.targetPolityId());
            out.writeInt(shipment.currentX());
            out.writeInt(shipment.currentZ());
            out.writeInt(shipment.amount());
            out.writeBoolean(shipment.returning());
            out.writeBoolean(shipment.repayingHelp());
        }
    }

    private static List<GrainShipment> readGrainShipments(DataInputStream in) throws IOException {
        int count = readCount(in, MAX_CITIES, "在途粮运");
        List<GrainShipment> shipments = new ArrayList<>(count);
        Set<Integer> sources = new HashSet<>();
        for (int i = 0; i < count; i++) {
            GrainShipment shipment = new GrainShipment(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                    in.readInt(), in.readInt(), in.readInt(), in.readBoolean(), in.readBoolean());
            if (shipment.sourceCityId() <= 0 || shipment.sourcePolityId() <= 0 || shipment.targetCityId() <= 0
                    || shipment.targetPolityId() <= 0 || shipment.currentX() < 0 || shipment.currentZ() < 0
                    || shipment.amount() <= 0 || !sources.add(shipment.sourceCityId())) {
                throw new IllegalArgumentException("无效或重复的在途粮运记录");
            }
            shipments.add(shipment);
        }
        return List.copyOf(shipments);
    }

    private static void writeColonyVoyages(DataOutputStream out, Map<Integer, List<VoyagePoint>> voyages) throws IOException {
        if (voyages.size() > MAX_ARMIES) throw new IllegalArgumentException("开拓航迹记录数量越界");
        out.writeInt(voyages.size());
        for (var entry : voyages.entrySet()) {
            List<VoyagePoint> route = entry.getValue();
            if (route.size() > MAX_VOYAGE_STEPS) throw new IllegalArgumentException("开拓航迹过长");
            out.writeInt(entry.getKey());
            out.writeInt(route.size());
            for (VoyagePoint point : route) {
                out.writeInt(point.x());
                out.writeInt(point.z());
            }
        }
    }

    private static void readColonyVoyages(DataInputStream in, Map<Integer, List<VoyagePoint>> voyages) throws IOException {
        int count = readCount(in, MAX_ARMIES, "开拓航迹");
        for (int i = 0; i < count; i++) {
            int armyId = in.readInt();
            int steps = readCount(in, MAX_VOYAGE_STEPS, "航迹坐标");
            List<VoyagePoint> route = new ArrayList<>(steps);
            for (int j = 0; j < steps; j++) route.add(new VoyagePoint(in.readInt(), in.readInt()));
            if (armyId <= 0 || voyages.put(armyId, List.copyOf(route)) != null) {
                throw new IllegalArgumentException("无效或重复的开拓航迹记录");
            }
        }
    }

    private static void writeCreatureHerds(DataOutputStream out, List<CreatureRecord> creatures) throws IOException {
        List<CreatureRecord> herds = creatures == null ? List.of()
                : creatures.stream().filter(creature -> creature.herdCityId() > 0).toList();
        out.writeInt(herds.size());
        for (CreatureRecord creature : herds) {
            out.writeInt(creature.id());
            out.writeInt(creature.herdCityId());
        }
    }

    private static void readCreatureHerds(DataInputStream in, List<CreatureRecord> creatures) throws IOException {
        int count = readCount(in, creatures.size(), "牧群归属");
        Map<Integer, Integer> herds = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int creature = in.readInt();
            int city = in.readInt();
            if (creature <= 0 || city <= 0 || herds.put(creature, city) != null) {
                throw new IllegalArgumentException("无效或重复的牧群归属记录");
            }
        }
        for (int i = 0; i < creatures.size(); i++) {
            CreatureRecord creature = creatures.get(i);
            Integer city = herds.get(creature.id());
            if (city != null) creatures.set(i, creature.withHerdCity(city));
        }
    }

    private static void writeTrialLife(DataOutputStream out, TrialLifeState.Snapshot life) throws IOException {
        if (life.cities().size() > MAX_CITIES || life.refuges().size() > MAX_CITIES) {
            throw new IllegalArgumentException("试玩民生记录数量越界");
        }
        out.writeInt(life.cities().size());
        for (var entry : life.cities()) {
            out.writeInt(entry.cityId());
            out.writeInt(entry.progress().surveyedHomes());
            out.writeInt(entry.progress().housingShortageDays());
            out.writeLong(entry.progress().lastRelocationDay());
        }
        out.writeInt(life.refuges().size());
        for (var journey : life.refuges()) {
            out.writeInt(journey.cityId());
            out.writeInt(journey.polityId());
            out.writeInt(journey.targetCityId());
            out.writeInt(journey.targetX());
            out.writeInt(journey.targetZ());
            out.writeInt(journey.currentX());
            out.writeInt(journey.currentZ());
        }
    }

    private static TrialLifeState.Snapshot readTrialLife(DataInputStream in) throws IOException {
        int cityCount = readCount(in, MAX_CITIES, "试玩民生城市");
        var cities = new ArrayList<TrialLifeState.CityEntry>(cityCount);
        var cityIds = new HashSet<Integer>();
        for (int i = 0; i < cityCount; i++) {
            int cityId = in.readInt();
            if (!cityIds.add(cityId)) throw new IllegalArgumentException("试玩民生城市编号重复");
            var progress = new TrialLifeState.CityProgress(in.readInt(), in.readInt(), in.readLong());
            cities.add(new TrialLifeState.CityEntry(cityId, progress));
        }
        int refugeCount = readCount(in, MAX_CITIES, "在途迁居");
        var refuges = new ArrayList<TrialLifeState.RefugeJourney>(refugeCount);
        cityIds.clear();
        for (int i = 0; i < refugeCount; i++) {
            int cityId = in.readInt();
            if (!cityIds.add(cityId)) throw new IllegalArgumentException("在途迁居城市编号重复");
            refuges.add(new TrialLifeState.RefugeJourney(cityId, in.readInt(), in.readInt(), in.readInt(),
                    in.readInt(), in.readInt(), in.readInt()));
        }
        return new TrialLifeState.Snapshot(cities, refuges);
    }

    /** 读 v2 才有的外交切片，直接灌进 {@code state}（v1 的流里没有这一段，但 v1 已被版本闸门挡掉）。 */
    private static void writeCityTrends(DataOutputStream out, long day, List<CityTrendRecord> cities)
            throws IOException {
        if (cities.size() > MAX_CITIES) throw new IllegalArgumentException("城市趋势数量越界");
        out.writeInt(cities.size());
        for (CityTrendRecord city : cities) {
            if (city.days().size() > CityTrend.HISTORY_DAYS) throw new IllegalArgumentException("城市趋势天数越界");
            writeVarInt(out, city.cityId());
            writeVarInt(out, city.pendingExpansionPolityId());
            out.writeByte(city.days().size());
            long previousDay = -1;
            for (CityTrendDayRecord entry : city.days()) {
                CityTrend.Day sample = entry.value();
                if (sample.day() <= previousDay || sample.day() > day || day - sample.day() >= CityTrend.HISTORY_DAYS) {
                    throw new IllegalArgumentException("城市趋势日期越界或乱序");
                }
                previousDay = sample.day();
                out.writeByte((int) (day - sample.day()));
                writeVarInt(out, entry.polityId());
                writeVarInt(out, sample.population());
                out.writeInt(sample.food());
                writeVarInt(out, sample.garrison());
                writeVarInt(out, sample.foodProduced());
                writeVarInt(out, sample.foodConsumed());
                int causes = 0;
                for (CityTrend.Cause cause : sample.causes()) causes |= 1 << cause.ordinal();
                out.writeShort(causes);
            }
        }
    }

    private static void readCityTrends(DataInputStream in, SimStateRecord state) throws IOException {
        int count = readCount(in, MAX_CITIES, "城市趋势");
        CityTrend.Cause[] causeTypes = CityTrend.Cause.values();
        for (int i = 0; i < count; i++) {
            int cityId = readVarInt(in);
            int pendingOwner = readVarInt(in);
            int sampleCount = in.readUnsignedByte();
            if (cityId <= 0 || pendingOwner < 0 || sampleCount > CityTrend.HISTORY_DAYS) {
                throw new IllegalArgumentException("城市趋势编号或天数越界");
            }
            List<CityTrendDayRecord> days = new ArrayList<>(sampleCount);
            int previousAge = CityTrend.HISTORY_DAYS;
            for (int j = 0; j < sampleCount; j++) {
                int age = in.readUnsignedByte();
                if (age >= previousAge || age > state.day) {
                    throw new IllegalArgumentException("城市趋势日期越界或乱序");
                }
                previousAge = age;
                int polityId = readVarInt(in);
                int population = readVarInt(in);
                int food = in.readInt();
                int garrison = readVarInt(in);
                int produced = readVarInt(in);
                int consumed = readVarInt(in);
                if (polityId <= 0 || population < 0 || garrison < 0 || produced < 0 || consumed < 0) {
                    throw new IllegalArgumentException("城市趋势读数越界");
                }
                int mask = in.readUnsignedShort();
                List<CityTrend.Cause> causes = new ArrayList<>();
                for (CityTrend.Cause cause : causeTypes) {
                    if ((mask & (1 << cause.ordinal())) != 0) causes.add(cause);
                }
                CityTrend.Day sample = new CityTrend.Day(state.day - age, population, food, garrison,
                        produced, consumed, causes);
                days.add(new CityTrendDayRecord(polityId, sample));
            }
            state.cityTrends.add(new CityTrendRecord(cityId, pendingOwner, days));
        }
    }

    private static void writeFieldReport(DataOutputStream out, FieldOrder.Report report) throws IOException {
        out.writeInt(report.armyId());
        out.writeInt(report.polityId());
        out.writeInt(report.homeCityId());
        out.writeInt(report.x());
        out.writeInt(report.z());
        out.writeInt(report.strength());
        out.writeBoolean(report.marching());
        FieldOrder order = report.order();
        writeString(out, order.mode().name());
        out.writeInt(order.targetX());
        out.writeInt(order.targetZ());
        out.writeInt(order.patrolX());
        out.writeInt(order.patrolZ());
        out.writeInt(order.range());
        writeString(out, order.state().name());
        out.writeLong(order.observedDay());
        SiteResources site = order.observation();
        out.writeBoolean(site != null);
        if (site != null) {
            out.writeInt(site.waterDistance());
            out.writeInt(site.woodlandPercent());
            out.writeInt(site.mineralPercent());
        }
    }

    private static FieldOrder.Report readFieldReport(DataInputStream in) throws IOException {
        int armyId = in.readInt();
        int polityId = in.readInt();
        int homeCityId = in.readInt();
        int x = in.readInt();
        int z = in.readInt();
        int strength = in.readInt();
        boolean marching = in.readBoolean();
        FieldOrder.Mode mode = FieldOrder.Mode.valueOf(readString(in));
        int targetX = in.readInt();
        int targetZ = in.readInt();
        int patrolX = in.readInt();
        int patrolZ = in.readInt();
        int range = in.readInt();
        FieldOrder.State state = FieldOrder.State.valueOf(readString(in));
        long observedDay = in.readLong();
        SiteResources site = in.readBoolean() ? new SiteResources(in.readInt(), in.readInt(), in.readInt()) : null;
        var order = new FieldOrder(mode, targetX, targetZ, patrolX, patrolZ, range, state, observedDay, site);
        return new FieldOrder.Report(armyId, polityId, homeCityId, x, z, strength, marching, order);
    }

    private void writeEmperorOrders(DataOutputStream out) throws IOException {
        out.writeInt(pendingAttacks.size());
        for (PendingAttackRecord order : pendingAttacks) {
            out.writeInt(order.selfPolityId());
            out.writeInt(order.targetPolityId());
            out.writeInt(order.targetCityId());
            out.writeLong(order.warStartDay());
        }
        out.writeInt(armyTargets.size());
        for (ArmyTargetRecord target : armyTargets) {
            out.writeInt(target.armyId());
            out.writeInt(target.targetPolityId());
        }
        out.writeInt(colonyTargets.size());
        for (ColonyTargetRecord target : colonyTargets) {
            out.writeInt(target.polityId());
            out.writeInt(target.x());
            out.writeInt(target.z());
            out.writeLong(target.setDay());
        }
        out.writeInt(expansionDays.size());
        for (ExpansionDayRecord entry : expansionDays) {
            out.writeInt(entry.cityId());
            out.writeLong(entry.day());
            out.writeBoolean(entry.newColony());
        }
        out.writeInt(colonyExpeditions.size());
        for (ColonyExpeditionRecord expedition : colonyExpeditions) {
            out.writeInt(expedition.armyId());
            out.writeInt(expedition.homeX());
            out.writeInt(expedition.homeZ());
            out.writeInt(expedition.radius());
            out.writeInt(expedition.x());
            out.writeInt(expedition.z());
            out.writeInt(expedition.population());
            out.writeInt(expedition.food());
            out.writeBoolean(expedition.returning());
            out.writeInt(expedition.remainingSteps());
            if (dataVersion >= FRONTIER_EXPEDITION_VERSION) {
                out.writeLong(expedition.waitMillis());
                out.writeInt(expedition.warnedPolities().size());
                for (int polityId : expedition.warnedPolities()) {
                    out.writeInt(polityId);
                }
            }
            if (dataVersion >= COLONY_RESIDENT_VERSION) {
                out.writeBoolean(expedition.autonomous());
                writeString(out, expedition.reason(), MAX_COLONY_REASON_BYTES);
                out.writeInt(expedition.residents().size());
                for (ResidentRecord resident : expedition.residents()) {
                    writeResident(out, resident, dataVersion);
                }
            }
        }
    }

    private static void readEmperorOrders(DataInputStream in, SimStateRecord state) throws IOException {
        int attacks = readCount(in, MAX_POLITIES, "待出兵军令");
        for (int i = 0; i < attacks; i++) {
            state.pendingAttacks.add(new PendingAttackRecord(in.readInt(), in.readInt(), in.readInt(), in.readLong()));
        }
        int targets = readCount(in, MAX_ARMIES, "军令目标");
        for (int i = 0; i < targets; i++) {
            state.armyTargets.add(new ArmyTargetRecord(in.readInt(), in.readInt()));
        }
        int colonies = readCount(in, MAX_POLITIES, "各国分城落点");
        for (int i = 0; i < colonies; i++) {
            state.colonyTargets.add(new ColonyTargetRecord(in.readInt(), in.readInt(), in.readInt(), in.readLong()));
        }
        int expansions = readCount(in, MAX_CITIES, "分城冷却");
        for (int i = 0; i < expansions; i++) {
            state.expansionDays.add(new ExpansionDayRecord(in.readInt(), in.readLong(), in.readBoolean()));
        }
        int expeditions = readCount(in, MAX_ARMIES, "开拓队");
        int residentBudget = MAX_RESIDENTS;
        for (int i = 0; i < expeditions; i++) {
            ColonyExpeditionRecord expedition = readColonyExpedition(in, state.dataVersion, residentBudget);
            residentBudget -= expedition.residents().size();
            state.colonyExpeditions.add(expedition);
        }
    }

    private static ColonyExpeditionRecord readColonyExpedition(DataInputStream in, int dataVersion, int residentBudget)
            throws IOException {
        int armyId = in.readInt();
        int homeX = in.readInt();
        int homeZ = in.readInt();
        int radius = in.readInt();
        int siteX = in.readInt();
        int siteZ = in.readInt();
        int population = in.readInt();
        int food = in.readInt();
        boolean returning = in.readBoolean();
        int remainingSteps = in.readInt();
        if (dataVersion < FRONTIER_EXPEDITION_VERSION) {
            return new ColonyExpeditionRecord(armyId, homeX, homeZ, radius, siteX, siteZ, population, food,
                    returning, remainingSteps);
        }
        long waitMillis = in.readLong();
        int warnedCount = readCount(in, MAX_POLITIES, "开拓预警王国");
        List<Integer> warnedPolities = new ArrayList<>(warnedCount);
        for (int i = 0; i < warnedCount; i++) {
            warnedPolities.add(in.readInt());
        }
        if (dataVersion < COLONY_RESIDENT_VERSION) {
            return new ColonyExpeditionRecord(armyId, homeX, homeZ, radius, siteX, siteZ, population, food,
                    returning, remainingSteps, waitMillis, warnedPolities);
        }
        boolean autonomous = in.readBoolean();
        String reason = readString(in, MAX_COLONY_REASON_BYTES);
        int residentCount = readCount(in, residentBudget, "在途居民");
        if ((autonomous || residentCount != 0) && residentCount != population) {
            throw new IllegalArgumentException("开拓队队员数量与迁出人口不符");
        }
        List<ResidentRecord> residents = new ArrayList<>(residentCount);
        for (int i = 0; i < residentCount; i++) {
            residents.add(readResident(in, dataVersion));
        }
        return new ColonyExpeditionRecord(armyId, homeX, homeZ, radius, siteX, siteZ, population, food,
                returning, remainingSteps, waitMillis, warnedPolities, residents, autonomous, reason);
    }

    private static void readDiplomacy(DataInputStream in, SimStateRecord state) throws IOException {
        state.nextMailId = in.readLong();
        state.nextAllianceId = in.readInt();
        state.warPrepDays = in.readInt();

        int mailCount = readCount(in, MAX_MAILS, "外交信");
        state.mails = new ArrayList<>(mailCount);
        for (int i = 0; i < mailCount; i++) {
            state.mails.add(new MailRecord(in.readLong(), in.readInt(), in.readInt(), in.readInt(),
                    in.readLong(), in.readInt(), in.readLong(), readString(in)));
        }

        int allianceCount = readCount(in, MAX_ALLIANCES, "联盟");
        state.alliances = new ArrayList<>(allianceCount);
        for (int i = 0; i < allianceCount; i++) {
            int id = in.readInt();
            String name = readString(in);
            int colorArgb = in.readInt();
            long foundedDay = in.readLong();
            int level = in.readInt();
            int memberCount = readCount(in, MAX_POLITIES, "联盟成员");
            List<Integer> members = new ArrayList<>(memberCount);
            for (int m = 0; m < memberCount; m++) {
                members.add(in.readInt());
            }
            state.alliances.add(new AllianceRecord(id, name, colorArgb, foundedDay, level, members));
        }

        int timerCount = readCount(in, MAX_DIPLO_TIMERS, "外交计时器");
        state.diploTimers = new ArrayList<>(timerCount);
        for (int i = 0; i < timerCount; i++) {
            state.diploTimers.add(new DiploTimerRecord(in.readLong(), in.readLong(), in.readLong(),
                    state.dataVersion >= WAR_DIRECTION_VERSION ? in.readInt() : 0));
        }

        int tributeCount = readCount(in, MAX_TRIBUTES, "附庸上缴账本");
        state.tributes = new ArrayList<>(tributeCount);
        for (int i = 0; i < tributeCount; i++) {
            state.tributes.add(new VassalTributeRecord(in.readInt(), in.readLong()));
        }
    }

    /**
     * 读 v5 才有的落点块。v2~v4 的流里没有这一段，落点一律为空（= 维持原来的自动选点）。
     * 落点归属的王国不在读出来的王国表里的，也按「没有落点」处理，免得手改档让分城跑偏。
     */
    private static void readColony(DataInputStream in, SimStateRecord state) throws IOException {
        if (state.dataVersion < COLONY_VERSION) {
            // v2~v4 老档到此结束，没有落点块：留空 = 维持原来的自动选点
            state.colonyPolityId = 0;
            return;
        }
        int polityId = in.readInt();
        int x = in.readInt();
        int z = in.readInt();
        long setDay = in.readLong();
        boolean hasPolity = false;
        for (PolityRecord polity : state.polities) {
            if (polity.id() == polityId) {
                hasPolity = true;
                break;
            }
        }
        if (polityId > 0 && hasPolity) {
            state.colonyPolityId = polityId;
            state.colonyX = x;
            state.colonyZ = z;
            state.colonySetDay = setDay;
        }
    }

    private static int readCount(DataInputStream in, int max, String what) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(what + "数量不合法：" + count);
        }
        return count;
    }

    /** 读 v4 才有的居民块。v2 / v3 的流里没有这一段，留空交给 {@code SandboxSim} 按人口补齐。 */
    private static void readResidents(DataInputStream in, SimStateRecord state) throws IOException {
        if (state.dataVersion < RESIDENT_VERSION) {
            state.residents = new ArrayList<>();
            return;
        }
        int count = readVarInt(in);
        if (count < 0 || count > MAX_RESIDENTS) {
            throw new IllegalArgumentException("居民数量不合法：" + count);
        }
        state.residents = new ArrayList<>(Math.min(count, 4096));
        for (int i = 0; i < count; i++) {
            state.residents.add(readResident(in, state.dataVersion));
        }
    }

    private static void writeResident(DataOutputStream out, ResidentRecord resident, int dataVersion) throws IOException {
        out.writeInt(resident.id());
        out.writeInt(resident.cityId());
        writeString(out, resident.name(), MAX_RESIDENT_NAME_BYTES);
        out.writeByte(resident.dutyOrdinal());
        writeVarLong(out, resident.bornDay());
        if (dataVersion >= RESIDENT_FAMILY_VERSION) {
            writeVarInt(out, resident.parentA());
            writeVarInt(out, resident.parentB());
            // 偏移一天，让“从未生育”也只占一个字节。
            writeVarLong(out, resident.lastBirthDay() + 1L);
        }
        if (dataVersion >= RESIDENT_APPEARANCE_VERSION) {
            out.writeByte(resident.appearanceCode());
        }
    }

    private static ResidentRecord readResident(DataInputStream in, int dataVersion) throws IOException {
        int id = in.readInt();
        int cityId = in.readInt();
        String name = readString(in, MAX_RESIDENT_NAME_BYTES);
        int dutyOrdinal = in.readUnsignedByte();
        long bornDay = readVarLong(in);
        if (dataVersion < RESIDENT_FAMILY_VERSION) {
            return new ResidentRecord(id, cityId, name, dutyOrdinal, bornDay);
        }
        int parentA = readVarInt(in);
        int parentB = readVarInt(in);
        long lastBirthDay = readVarLong(in) - 1L;
        int appearanceCode = dataVersion >= RESIDENT_APPEARANCE_VERSION ? in.readUnsignedByte() : 0;
        return new ResidentRecord(id, cityId, name, dutyOrdinal, bornDay, parentA, parentB, lastBirthDay, appearanceCode);
    }

    /** 读 v7 才有的野兽块。v2~v5 的流里没有这一段，留空即可。 */
    private static void readCreatures(DataInputStream in, SimStateRecord state) throws IOException {
        if (state.dataVersion < CREATURE_VERSION) {
            state.creatures = new ArrayList<>();
            state.raids = new ArrayList<>();
            state.nextCreatureId = 1;
            state.nextRaidId = 1;
            return;
        }
        int count = readVarInt(in);
        if (count < 0 || count > MAX_CREATURES) {
            throw new IllegalArgumentException("野兽数量不合法：" + count);
        }
        state.creatures = new ArrayList<>(Math.min(count, 256));
        for (int i = 0; i < count; i++) {
            int id = in.readInt();
            String speciesKey = readString(in, MAX_SPECIES_KEY_BYTES);
            double x = in.readDouble();
            double z = in.readDouble();
            float health = in.readFloat();
            int stateOrdinal = in.readUnsignedByte();
            int targetCreatureId = in.readInt();
            int targetCityId = in.readInt();
            long bornDay = readVarLong(in);
            state.creatures.add(new CreatureRecord(id, speciesKey, x, z, health, stateOrdinal,
                    targetCreatureId, targetCityId, bornDay));
        }
    }

    /** 读 v7 才有的袭城块（紧跟野兽块）。 */
    private static void readRaids(DataInputStream in, SimStateRecord state) throws IOException {
        if (state.dataVersion < CREATURE_VERSION) {
            return;
        }
        int count = readVarInt(in);
        if (count < 0 || count > MAX_RAIDS) {
            throw new IllegalArgumentException("袭城记录数量不合法：" + count);
        }
        state.raids = new ArrayList<>(Math.min(count, 64));
        for (int i = 0; i < count; i++) {
            int id = in.readInt();
            int targetCityId = in.readInt();
            long startDay = readVarLong(in);
            int remaining = in.readInt();
            int stageOrdinal = in.readUnsignedByte();
            int outcomeOrdinal = in.readUnsignedByte();
            if (state.dataVersion >= RAID_PROGRESS_VERSION) {
                state.raids.add(new RaidRecord(id, targetCityId, startDay, remaining, stageOrdinal, outcomeOrdinal,
                        in.readLong(), in.readInt(), in.readInt(), in.readInt(), in.readInt()));
            } else {
                state.raids.add(new RaidRecord(id, targetCityId, startDay, remaining, stageOrdinal, outcomeOrdinal));
            }
        }
        state.nextCreatureId = in.readInt();
        state.nextRaidId = in.readInt();
    }

    /** 读取紧跟袭城块的终局。v8 及以前的档默认按「还没打完」。 */
    private static void readEnding(DataInputStream in, SimStateRecord state) throws IOException {
        if (state.dataVersion < ENDING_VERSION) {
            state.endingKind = -1;
            return;
        }
        state.endingKind = in.readInt();
        if (state.endingKind >= 0) {
            state.endingDay = readVarLong(in);
            state.endingVictorPolityId = in.readInt();
            state.endingVictorName = readString(in);
            state.endingLastRivalPolityId = in.readInt();
            state.endingLastRivalName = readString(in);
            state.endingTopScore = in.readInt();
            int rowCount = readVarInt(in);
            if (rowCount < 0 || rowCount > MAX_POLITIES) {
                throw new IllegalArgumentException("排行榜行数不合法：" + rowCount);
            }
            state.scoreboard = new ArrayList<>(rowCount);
            for (int i = 0; i < rowCount; i++) {
                int rank = readVarInt(in);
                int polityId = in.readInt();
                String name = readString(in);
                int score = readVarInt(in);
                int population = readVarInt(in);
                int cityCount = readVarInt(in);
                state.scoreboard.add(new ScoreRowRecord(rank, polityId, name, score, population, cityCount));
            }
        }
        if (state.endingKind >= 0 || state.dataVersion >= LIVE_CHRONICLE_VERSION) {
            int lineCount = readVarInt(in);
            if (lineCount < 0 || lineCount > MAX_CHRONICLE) {
                throw new IllegalArgumentException("编年史行数不合法：" + lineCount);
            }
            state.chronicle = new ArrayList<>(lineCount);
            for (int i = 0; i < lineCount; i++) {
                long day = readVarLong(in);
                int kind = in.readInt();
                int polityId = in.readInt();
                String name = readString(in);
                state.chronicle.add(new ChronicleRowRecord(day, kind, polityId, name));
            }
        }
        if (state.dataVersion < NO_ACHIEVEMENTS_VERSION) {
            skipLegacyAchievements(in);
        }
    }

    private static void skipLegacyAchievements(DataInputStream in) throws IOException {
        int count = readVarInt(in);
        if (count < 0 || count > MAX_LEGACY_ACHIEVEMENTS) {
            throw new IllegalArgumentException("旧档成就条数不合法：" + count);
        }
        for (int i = 0; i < count; i++) {
            readString(in, MAX_LEGACY_ACHIEVEMENT_ID_BYTES);
            in.readBoolean();
            readVarLong(in);
        }
    }

    /**
     * 无符号 varint（LEB128）：计数和生日用它省字节。普通数值 1~3 字节，
     * 200_000 条名册的计数也就 3 字节。
     */
    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int result = 0;
        int shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift >= 35) {
                throw new IllegalArgumentException("varint 太长");
            }
        }
    }

    private static void writeVarLong(DataOutputStream out, long value) throws IOException {
        while ((value & ~0x7FL) != 0) {
            out.writeByte((int) (value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte((int) value);
    }

    private static long readVarLong(DataInputStream in) throws IOException {
        long result = 0;
        int shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift >= 70) {
                throw new IllegalArgumentException("varlong 太长");
            }
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        writeString(out, value, MAX_NAME_BYTES);
    }

    private static void writeString(DataOutputStream out, String value, int maxBytes) throws IOException {
        String text = value == null ? "" : value;
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IllegalArgumentException("名字太长：" + bytes.length + " 字节（上限 " + maxBytes + "）");
        }
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        return readString(in, MAX_NAME_BYTES);
    }

    private static String readString(DataInputStream in, int maxBytes) throws IOException {
        int length = in.readUnsignedShort();
        if (length > maxBytes) {
            throw new IllegalArgumentException("名字长度不合法：" + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 给 {@code /worldbox save info} 用的一行摘要。 */
    public String summary() {
        return "day=" + day + " speed=" + speed + " cities=" + cities.size()
                + " armies=" + armies.size() + " version=" + dataVersion;
    }
}
