
package com.yumo233.worldbox.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.Stance;

/**
 * 一份发给客户端的模拟状态快照（M4 的「数据链路」）。
 *
 * <p>这个类是<b>纯 Java</b>：不 import 任何 {@code net.minecraft}，服务端打包、客户端解包、
 * JUnit 直接 new，都能用。字段是 M4 界面要画的全部信息 —— 天数 / 速度 / 下次推进倒计时、
 * 王国（名称、颜色、首都、城数、总兵力、种族、玩家 UUID、盟友、同盟等级）、城（人口、粮食、
 * 驻军、幸福、科技、等级、城墙、疆域半径）、在外军队（坐标、兵力、目标、是否行军、出发城），
 * 外加服务端记着的界面开关、当前选中、行军速度、最近事件（item 97/98）。</p>
 *
 * <p>编码：magic {@code WBS1} + 版本 + 一票 varint / 短字符串，具体见 {@link #encode()}。
 * 解码对数量做硬上限（城 ≤ 4096、军 ≤ 4096、事件 ≤ {@link #MAX_EVENTS_IN_SNAPSHOT}），
 * 超了直接抛 {@link IllegalArgumentException} —— 宁可拒包，也不让客户端拿着乱数据去建几何。</p>
 */
public final class SimSnapshot {

    private static final Logger LOGGER = Logger.getLogger("worldbox");

    /** 交战对排序：先 a 后 b，确定序。 */
    private static final Comparator<WarInfo> WAR_ORDER =
            Comparator.comparingInt(WarInfo::polityA).thenComparingInt(WarInfo::polityB);
    /** 联盟取色表按编号升序 —— 同一局两次快照的指纹才能一致。 */
    private static final Comparator<AllianceInfo> ALLIANCE_ORDER =
            Comparator.comparingInt(AllianceInfo::allianceId);

    /** 包内魔数 "WBS1"（WorldBox Sim snapshot v1）。 */
    public static final int MAGIC = 0x57425331;
    /**
     * 编码版本，改字段时 +1。
     * v2：加了疆域画法；v3：王国加了种族 / 玩家 UUID / 盟友列表；
     * v4：王国加同盟等级、顶层加行军速度 / 日志与信息面板开关、末尾带最近事件（item 97/98）；
     * v5：顶层加城市光束开关（{@code /worldbox ui territory beam on|off}）；
     * v6：flags 里塞对局阶段、末尾带非和平的两国关系（AI 参谋读局势用）；
     * v7：末尾再追加交战对表（item 104，战线描红用）与居民活跃集（{@link ResidentInfo}，
     * A2「把人画出来」）。v6 数据仍可解（交战对表与居民都按空表补）；
     * v8：flags 加一位「这个玩家能不能用上帝工具」（{@link #godAllowed()}，只读，人手一份）。
     * v9：末尾追加 3D 快捷栏的「最近用过 9 格」顺序（{@link #godRecents()}，整世界一份）。
     * v10：政体块追加联盟 id（{@link PolityInfo#allianceId()}，0 = 没入盟），客户端拿它查服务端分配的真色；
     *       **v10 只认 v10**，旧版本一律在 decode 里明确拒绝（不再按老格式补空）；
     * v11：联盟名册每条加真名（{@link AllianceInfo#name()}，图例用，改名后靠它更新），
     *       **v11 只认 v11**，旧版本同样明确拒绝；
     * v12：末尾追加整张棋盘的野兽位置表（{@link CreatureInfo}）。野兽实体只在玩家
     *       {@code ACTIVE_RADIUS} 格内实体化，俯瞰时客户端看不到远处的活物 —— 这一块由
     *       服务端直接按野兽表出点。**v12 只认 v12**。
     * v13：末尾追加终局（{@link #ending()}，还没打完是 null）与旧成就块。
     * v14：flags bit11 标记选中本国城市的库存，标记存在时末尾追加五个库存值。
     * v15：居民行的职责字节低四位保留职责，高四位携带职业。
     * v16：移除成就块。可选外观表由 flags bit12 标记并追加在包尾，旧 v16 包按编号补齐外观。
     *       bit22 和 bit23 在外观之后追加可选的居民行动、动物详情，未携带时仍按原布局解码。
     *       bit24 在包尾追加可选的活动袭城。
     */
    public static final int VERSION = 16;

    /** 上帝工具权限位（v8，flags bit10）；bit8-9 被对局阶段占了。 */
    public static final int FLAG_GOD_ALLOWED = 1 << 10;
    private static final int FLAG_SELECTED_CITY_STOCK = 1 << 11;
    private static final int FLAG_RESIDENT_APPEARANCE = 1 << 12;
    private static final int FLAG_RESIDENT_ACTIVITY = 1 << 22;
    private static final int FLAG_CREATURE_DETAILS = 1 << 23;
    private static final int FLAG_RAID = 1 << 24;
    public static final int MAX_CITIES = 4096;
    public static final int MAX_ARMIES = 4096;
    public static final int MAX_POLITIES = 1024;
    /** 一份快照最多带多少对交战王国（1024 个王国理论上有 52 万对，256 对够用且包体可控）。 */
    public static final int MAX_WARS = 256;
    /** 一份快照最多带多少个联盟的取色（每个联盟一条，最多跟王国数一样多）。 */
    public static final int MAX_ALLIANCES = 1024;
    /** 单个字符串（城名 / 王国名 / 事件文案 key）最多多少字节 UTF-8。 */
    public static final int MAX_NAME_BYTES = 128;
    /** 整包最大字节数，解包时用来挡炸弹。 */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** 一份快照里最多带多少条事件（item 97：只传最近的，别每 tick 全量推）。 */
    public static final int MAX_EVENTS_IN_SNAPSHOT = 60;
    /** 3D 快捷栏最多几格（v9）：跟原版快捷栏一样 9 格，多传也没用。 */
    public static final int MAX_GOD_RECENTS = 9;
    /** 单条事件最多带几个文案参数。 */
    public static final int MAX_PARAMS_PER_EVENT = 8;

    /**
     * 一份快照里最多带多少个居民（v6）。只放<b>活跃集</b>（沙盘里玩家周围
     * {@code ACTIVE_RADIUS} 格的并集），再多客户端也没必要画：三档渲染的判定距离摆在那。
     */
    public static final int MAX_RESIDENTS_IN_SNAPSHOT = 256;
    /**
     * 一份快照最多带多少只动物。动物名册自己有上限（{@code sim.creatureRosterCap}），
     * 这里再限制网络包的行数。
     */
    public static final int MAX_CREATURES_IN_SNAPSHOT = 512;

    /**
     * 一只动物的状态和位置（{@link #creatures()}）。
     *
     * <p>为什么位置要进快照：野兽在客户端是<b>真实体</b>，而实体只在玩家 {@code ACTIVE_RADIUS}
     * 格内实体化；俯瞰整张棋盘时远处的活物在客户端根本不存在，远景就只剩空世界。这一块由服务端
     * 直接按野兽表出点，与实体化范围无关。</p>
     *
     * <p>只存平面坐标：模拟层本来就只有 x / z，y 由客户端按地形补。</p>
     *
     * @param id 模拟层编号，旧包未提供时为 0
     * @param x    世界 X（格）
     * @param z    世界 Z（格）
     */
    public record CreatureInfo(int id, CreatureSpecies species, CreatureState state, float health, float x, float z) {
        public CreatureInfo(boolean wolf, float x, float z) {
            this(0, wolf ? CreatureSpecies.WOLF : CreatureSpecies.SHEEP, CreatureState.IDLE,
                    wolf ? CreatureSpecies.WOLF.maxHealth() : CreatureSpecies.SHEEP.maxHealth(), x, z);
        }

        public boolean wolf() {
            return species == CreatureSpecies.WOLF;
        }

        private boolean hasDetails() {
            return id != 0 || (species != CreatureSpecies.SHEEP && !wolf())
                    || state != CreatureState.IDLE || health != species.maxHealth();
        }
    }

    /**
     * 俯瞰段每座城抽多少居民补进快照（{@code SandboxSim#boardResidentSpots}）。
     *
     * <p>活跃集只覆盖玩家周围 {@code ACTIVE_RADIUS} 格；镜头拉到正交俯瞰时整张盘都在画面里，
     * 那个圈外一个人都不发，画面就只剩中央 1~2 个点。所以活跃集占不满名额时，用每城
     * {@value} 人的抽样把剩下的名额补满 —— 名额上限仍是 {@link #MAX_RESIDENTS_IN_SNAPSHOT}，
     * 包体不变大。近景段活跃集本来就占满名额，这段一个都不加，口径与之前完全一致。</p>
     */
    public static final int BOARD_SAMPLE_PER_CITY = 64;

    /** 选中的是什么：没有 / 城 / 军队。 */
    public static final int SELECT_NONE = 0;
    public static final int SELECT_CITY = 1;
    public static final int SELECT_ARMY = 2;

    /** 疆域画法：关 / 填满整格 / 只画轮廓（最远视图用）。 */
    public static final int TERRITORY_OFF = 0;
    public static final int TERRITORY_FILL = 1;
    public static final int TERRITORY_OUTLINE = 2;

    /** 对局阶段（v6，编进 flags 高两位）：跟 {@code GamePhase} 的 ordinal 对齐。 */
    public static final int PHASE_IDLE = 0;
    public static final int PHASE_PLACING = 1;
    public static final int PHASE_RUNNING = 2;
    public static final int PHASE_ENDED = 3;

    /** 阶段代号 → 界面 / 参谋上下文里写的英文名。 */
    public static String phaseName(int phase) {
        return switch (phase) {
            case PHASE_IDLE -> "IDLE";
            case PHASE_PLACING -> "PLACING";
            case PHASE_RUNNING -> "RUNNING";
            case PHASE_ENDED -> "ENDED";
            default -> "UNKNOWN";
        };
    }

    /**
     * 一个王国在界面上的样子。
     *
     * <p>v3 加了三个只给名牌用的字段：{@link #race()}（挑头像用哪套种族贴图）、
     * {@link #playerUuid()}（人类王国拿它去拉玩家皮肤，空串表示没有 → 名牌画王国色纹章格）、
     * {@link #allyPolityIds()}（盟友 id，升序、不含自己，名牌上画同盟格）。
     * v4 加了 {@link #allianceLevel()}（0 = 没入盟，信息面板显示「无」）。
     * {@link #vassalOf()} 是宗主 id（0 = 不是附庸），名牌上把「谁是自己的附庸」画成带边条的纹章格。
     * v10 加了 {@link #allianceId()}（0 = 没入盟）：服务端分配的联盟 id，客户端拿它去查这个联盟的真色，
     * 不再按「第几个联盟」猜颜色。</p>
     */
    public record PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                             int cityCount, int totalTroops,
                             String race, String playerUuid, List<Integer> allyPolityIds,
                             int allianceLevel, int vassalOf, int allianceId) {

        /** 默认种族。 */
        public static final String DEFAULT_RACE = "human";

        /** 兼容老代码 / 老测试的构造：种族默认 human、没有玩家 UUID、没有盟友、没入盟、不是附庸。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, DEFAULT_RACE, "", List.of(), 0, 0, 0);
        }

        /** v3 的构造（没有同盟等级、不是附庸）。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops,
                          String race, String playerUuid, List<Integer> allyPolityIds) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, race, playerUuid,
                    allyPolityIds, 0, 0, 0);
        }

        /** v4 的构造（带同盟等级，不是附庸）。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops,
                          String race, String playerUuid, List<Integer> allyPolityIds,
                          int allianceLevel) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, race, playerUuid,
                    allyPolityIds, allianceLevel, 0, 0);
        }

        /** v4 的构造（带同盟等级与宗主，没入盟）。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops,
                          String race, String playerUuid, List<Integer> allyPolityIds,
                          int allianceLevel, int vassalOf) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, race, playerUuid,
                    allyPolityIds, allianceLevel, vassalOf, 0);
        }

        public PolityInfo {
            race = race == null || race.isBlank() ? DEFAULT_RACE : race;
            playerUuid = playerUuid == null ? "" : playerUuid;
            allyPolityIds = allyPolityIds == null ? List.of() : List.copyOf(allyPolityIds);
            allianceLevel = Math.max(0, allianceLevel);
            vassalOf = Math.max(0, vassalOf);
            allianceId = Math.max(0, allianceId);
        }
    }

    /** 一座城在界面上的样子。 */
    public record CityInfo(int id, int polityId, String name, int x, int z,
                           int population, int food, int troops, int happiness, int tech,
                           int tier, int walls, int territoryRadius, String policy) {

        /** v5 及以前的构造：城策按默认档（expand）。 */
        public CityInfo(int id, int polityId, String name, int x, int z,
                        int population, int food, int troops, int happiness, int tech,
                        int tier, int walls, int territoryRadius) {
            this(id, polityId, name, x, z, population, food, troops, happiness, tech,
                    tier, walls, territoryRadius, "expand");
        }

        public CityInfo {
            policy = policy == null || policy.isBlank() ? "expand" : policy;
        }
    }

    /** 选中本国城市的材料库存，按件计。 */
    public record CityStock(int wood, int stone, int coal, int iron, int diamond) {}

    /** 活动袭城的位置取离目标最近的存活成员，暂无成员时领头编号为 0，位置取目标城。 */
    public record RaidInfo(int id, int cityId, long startDay, CreatureRaid.RaidStage stage,
                           int remaining, int leadId, float x, float z) {}

    /** 一支在外军队在界面上的样子。 */
    public record ArmyInfo(int id, int polityId, int homeCityId, int x, int z,
                           int strength, int targetCityId, boolean marching) {}

    /**
     * 一对正在交战的王国（item 104）。约定 {@code polityA < polityB}，列表内去重、按 (a,b) 升序，
     * 这样 {@link #signature()} 才稳定。构造时自动换位兜底。
     */
    public record WarInfo(int polityA, int polityB) {
        public WarInfo {
            if (polityA > polityB) {
                int swap = polityA;
                polityA = polityB;
                polityB = swap;
            }
        }
    }

    /**
    /**
     * 一个联盟的名册：编号 + 真名 + 服务端结盟时定下的颜色（{@code Alliance.colorArgb} 原值，v10）。
     *
     * <p>地图的联盟图层取的就是这里的颜色，图例显示的是这里的 {@link #name()}。两者跟
     * {@link PolityInfo#allianceId()} 同在一份快照里，所以「哪块地是什么颜色、这条颜色叫什么」
     * 永远出自同一份数据，不会出现颜色到了名字还没到的错位帧。</p>
     *
     * <p>{@code name} 是服务端 {@code Alliance.name} 的原文：它<b>可以单独改</b>（{@code DiplomacyOffice.renameAlliance}），
     * 拿政体名重算一定错，所以必须由快照带过来。</p>
     *
     * <p>按 {@code allianceId} 升序写，同一局两份快照的指纹才能一致。</p>
     */
    public record AllianceInfo(int allianceId, String name, int colorArgb) {

        public AllianceInfo {
            // 解包与本地构造都走这里：名字缺了就是空串，别把 null 漏给图例
            name = name == null ? "" : name;
        }
    }

    /**
     * 一个居民在界面上的样子。城市时代由 {@link CityInfo#tier()} 提供。
     *
     * <p>{@link #duty()} 是 {@code ResidentDuty} 的序号（A2 只会有 CITIZEN / SOLDIER），
     * {@link #x()} / {@link #z()} 是人在世界里的位置（格，浮点）。A2 不传名字：名牌是下一步的事，
     * 256 个人名每条都要占字节，包里不划算。</p>
     */
    public record ResidentInfo(int id, int cityId, byte duty, float x, float z, ResidentJob job,
                               ResidentAppearance appearance, ResidentActivity activity) {

        public ResidentInfo {
            job = appearanceJob(ResidentDuty.fromOrdinal(duty), job);
            appearance = appearance == null ? ResidentAppearance.founder(id) : appearance;
            activity = activity == null ? ResidentActivity.UNKNOWN : activity;
        }

        public ResidentInfo(int id, int cityId, byte duty, float x, float z, ResidentJob job,
                            ResidentAppearance appearance) {
            this(id, cityId, duty, x, z, job, appearance, ResidentActivity.UNKNOWN);
        }

        public ResidentInfo(int id, int cityId, byte duty, float x, float z, ResidentJob job) {
            this(id, cityId, duty, x, z, job, ResidentAppearance.founder(id));
        }

        public ResidentInfo(int id, int cityId, byte duty, float x, float z) {
            this(id, cityId, duty, x, z, ResidentJob.NONE);
        }

        public static ResidentJob appearanceJob(ResidentDuty duty, ResidentJob job) {
            return switch (duty) {
                case SOLDIER -> ResidentJob.WARRIOR;
                case KING, LEADER -> ResidentJob.NONE;
                case CITIZEN -> job == null ? ResidentJob.NONE : job;
            };
        }

        /** 是不是兵（{@code ResidentDuty.SOLDIER.ordinal() == 1}）。 */
        public boolean soldier() {
            return duty == 1;
        }
    }

    /**
     * 一条事件在界面上的样子（item 97）。
     *
     * <p>{@link #seq()} 是从开局数下来的绝对序号（1 起）：客户端拿它判断「哪几条是新来的」
     * 好做短暂高亮，不用自己猜。</p>
     */
    public record EventInfo(long seq, long day, int kind, int polityId, int otherPolityId,
                            int x, int z, String messageKey, List<String> params) {

        public EventInfo {
            messageKey = messageKey == null ? "" : messageKey;
            params = params == null ? List.of() : List.copyOf(params);
        }

        /** 事件种类（按 {@link SimEventKind#ordinal()} 编的）。 */
        public SimEventKind eventKind() {
            SimEventKind[] all = SimEventKind.values();
            return kind >= 0 && kind < all.length ? all[kind] : SimEventKind.POPULATION_MILESTONE;
        }
    }

    /**
     * 两国之间不是「和平」的那种关系（v6）。
     *
     * <p>只带 {@code a < b} 的、{@code stance != PEACE} 的对子 —— 参谋要回答「谁在打我 / 我跟谁结盟」，
     * 而 {@link PolityInfo#allyPolityIds()} 只有同盟、没有战争。{@link #daysLeft()} 只在
     * {@code TRUCE} 时有意义（停战还剩几天），其余给 0。</p>
     */
    public record StanceInfo(int polityA, int polityB, int stance, int daysLeft) {

        public StanceInfo {
            daysLeft = Math.max(0, daysLeft);
        }

        /** 关系枚举（{@link Stance} 按 ordinal 编的）。 */
        public Stance stanceEnum() {
            Stance[] all = Stance.values();
            return stance >= 0 && stance < all.length ? all[stance] : Stance.PEACE;
        }
    }

    private final long day;
    private final int speed;
    private final int size;
    private final long nextTickInMillis;
    // flags 的第 13 至 21 位保存日内进度加一，零兼容旧快照。
    private int trialTime = -1;
    public int trialTime() { return trialTime; }

    SimSnapshot withTrialTime(int units) {
        if (trialTime == units) return this;
        SimSnapshot copy = new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, godRecents,
                alliances, ending, selectedCityStock, raid);
        copy.creatures = creatures;
        copy.trialTime = units;
        return copy;
    }
    private final int phase;
    private final int selectedKind;
    private final int selectedId;
    private final boolean hud;
    private final boolean labels;
    private final boolean territory;
    private final boolean territoryOutline;
    private final boolean armiesOn;
    private final boolean territoryBeam;
    private final boolean panel;
    private final boolean log;
    private final int marchSpeed;
    private final List<PolityInfo> polities;
    private final List<CityInfo> cities;
    private final List<ArmyInfo> armies;
    private final List<EventInfo> events;
    private final List<StanceInfo> stances;
    private final List<ResidentInfo> residents;

    /** 交战对（v7，item 104）：polityA < polityB，升序、去重，最多 {@link #MAX_WARS} 对。 */
    private final List<WarInfo> wars;

    /** 联盟取色表（v10）：allianceId 升序、去重，最多 {@link #MAX_ALLIANCES} 条。 */
    private final List<AllianceInfo> alliances;

    /** 这一局的终局（v12，item 302）：{@code null} = 还没打完。 */
    private final SimEnding ending;


    /**
     * 收这份快照的玩家能不能用上帝工具（v8，只读）。按人算，同一个服务端同一 tick
     * 可能给不同玩家发不同值的快照（见 {@code SimSyncService}）。
     */
    private final boolean godAllowed;

    /**
     * 3D 快捷栏「最近用过」的能力协议值顺序（v9，第 0 位最新），整世界一份。
     *
     * <p>客户端据此画 9 格快捷栏；空表说明服务端还没填过（老档 / 刚开始），客户端按世界种子
     * 自己初填一排画出来，等服务端第一次填好就跟着走。</p>
     */
    private final List<String> godRecents;
    private final CityStock selectedCityStock;
    private final RaidInfo raid;

    /**
     * 野兽位置（v12）。<b>非 final</b>：一批既有构造不带这个字段，只由 {@link #withCreatures}
     * 与 {@code decode} 在构造后补上；其余字段仍是 final。
     */
    private List<CreatureInfo> creatures = List.of();

    /** 这份快照的主人能不能用上帝工具（客户端据此决定面显不显示）。 */
    public boolean godAllowed() {
        return godAllowed;
    }

    /** 3D 快捷栏的「最近用过」顺序（v9，第 0 位最新，最多 9 条；可能是空表）。 */
    public List<String> godRecents() {
        return godRecents;
    }

    /** 整张棋盘的野兽位置（v12）；空表 = 一头都没有。 */
    public List<CreatureInfo> creatures() {
        return creatures;
    }

    /** 当前活动袭城，无活动袭城时为 {@code null}。 */
    public RaidInfo raid() {
        return raid;
    }

    /** M4 老构造（14 个参数）：没有轮廓开关、没有面板开关、没带事件。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean armiesOn,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, false, armiesOn, true, true, true,
                SimRules.MARCH_SPEED_DEFAULT, polities, cities, armies, List.of());
    }

    /** v2 构造（15 个参数）：多一个「疆域只画轮廓」。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, true, true, true,
                SimRules.MARCH_SPEED_DEFAULT, polities, cities, armies, List.of());
    }

    /** v4 完整构造（没有交战对表、没有居民，等价于不打架、没人走动的世界）。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log,
                marchSpeed, polities, cities, armies, events, PHASE_RUNNING, List.of(), List.of(), List.of());
    }

    /** v8 完整构造：v7 那套 + 一个「这个玩家能不能用上帝工具」。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events, int phase, List<StanceInfo> stances,
                       List<WarInfo> wars, List<ResidentInfo> residents, boolean godAllowed) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, true);
    }

    /** v10 完整构造：v8 那套 + 联盟取色表（{@code allianceId → 服务端真色}）。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events, int phase, List<StanceInfo> stances,
                       List<WarInfo> wars, List<ResidentInfo> residents, boolean godAllowed,
                       List<AllianceInfo> alliances) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, List.of(),
                alliances, null, null, null);
    }

    /** v7 老构造：没有上帝工具权限位（按 false）。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events, int phase, List<StanceInfo> stances,
                       List<WarInfo> wars, List<ResidentInfo> residents) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, false);
    }

    /**
     * 复制一份、只换「这个玩家能不能用上帝工具」；值没变就返回自己（省得白编一遍）。
     *
     * <p>服务端一 tick 只组一份世界快照，按收包玩家各拷一份改这一个布尔。</p>
     */
    public SimSnapshot withGodAllowed(boolean allowed) {
        if (allowed == godAllowed) {
            return this;
        }
        SimSnapshot copy = new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, allowed, godRecents,
                alliances, ending, selectedCityStock, raid);
        // v12：按人复制时把野兽表带上（它不是按人算的，但复制会走同一个构造）
        copy.creatures = creatures;
        return copy;
    }

    /**
     * 复制一份、只换 3D 快捷栏的顺序（v9）；值没变就返回自己。
     *
     * <p>顺序是<b>整世界一份</b>（不是按人），所以组包时先 {@link #withGodRecents} 一次，
     * 再按收包人 {@link #withGodAllowed}，字节缓存那两个槽仍然有效。</p>
     */
    public SimSnapshot withGodRecents(List<String> recents) {
        List<String> clean = recents == null ? List.of() : List.copyOf(recents);
        if (clean.equals(godRecents)) {
            return this;
        }
        return new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, clean,
                alliances, ending, selectedCityStock, raid);
    }

    /**
     * 复制一份、只换「收包玩家自己的视图设置」：选中态、HUD / 名牌 / 疆域 / 军队 / 光束 /
     * 信息面板 / 事件日志开关。世界内容（城 / 国 / 军 / 事件 / 战争 / 联盟）原样共用。
     *
     * <p>这些开关按玩家分开存，同一 tick 里每个收包人拿到的都是按他自己的设置填的那份。</p>
     */
    public SimSnapshot withView(int selectedKind, int selectedId,
                                boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                boolean armiesOn, boolean territoryBeam, boolean panel, boolean log) {
        if (this.selectedKind == selectedKind && this.selectedId == selectedId
                && this.hud == hud && this.labels == labels && this.territory == territory
                && this.territoryOutline == territoryOutline && this.armiesOn == armiesOn
                && this.territoryBeam == territoryBeam && this.panel == panel && this.log == log) {
            return this;
        }
        SimSnapshot copy = new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, godRecents,
                alliances, ending, selectedKind == SELECT_CITY ? selectedCityStock(selectedId) : null, raid);
        copy.creatures = creatures;
        return copy;
    }

    /**
     * 复制一份、只换野兽位置（v12）；值没变就返回自己。
     *
     * <p>和 {@link #withGodRecents} 同一个用法：{@code from(...)} 之后再挂，字节缓存那两个槽仍然有效。</p>
     */
    public SimSnapshot withCreatures(List<CreatureInfo> next) {
        List<CreatureInfo> clean = next == null ? List.of() : List.copyOf(next);
        if (clean.equals(creatures)) {
            return this;
        }
        SimSnapshot copy = new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, godRecents,
                alliances, ending, selectedCityStock, raid);
        copy.creatures = clean.size() > MAX_CREATURES_IN_SNAPSHOT
                ? clean.subList(0, MAX_CREATURES_IN_SNAPSHOT) : clean;
        return copy;
    }

    public SimSnapshot withRaid(RaidInfo raid) {
        return withSamplesAndCountdown(residents, creatures, nextTickInMillis, raid);
    }

    private SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                        int selectedKind, int selectedId,
                        boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                        boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                        List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                        List<EventInfo> events, int phase, List<StanceInfo> stances,
                        List<WarInfo> wars, List<ResidentInfo> residents, boolean godAllowed,
                        @SuppressWarnings("unused") boolean assign) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId, hud, labels, territory,
                territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed, polities, cities, armies,
                events, phase, stances, wars, residents, godAllowed, List.of(), List.of(),
                null, null, null);
    }

    private SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                        int selectedKind, int selectedId,
                        boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                        boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                        List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                        List<EventInfo> events, int phase, List<StanceInfo> stances,
                        List<WarInfo> wars, List<ResidentInfo> residents, boolean godAllowed,
                        List<String> godRecents, List<AllianceInfo> alliances,
                        SimEnding ending, CityStock selectedCityStock, RaidInfo raid) {
        this.day = day;
        this.speed = speed;
        this.size = size;
        this.nextTickInMillis = nextTickInMillis;
        this.selectedKind = selectedKind;
        this.selectedId = selectedId;
        this.hud = hud;
        this.labels = labels;
        this.territory = territory;
        this.territoryOutline = territoryOutline;
        this.armiesOn = armiesOn;
        this.territoryBeam = territoryBeam;
        this.panel = panel;
        this.log = log;
        this.marchSpeed = marchSpeed;
        this.polities = List.copyOf(polities);
        this.cities = List.copyOf(cities);
        this.armies = List.copyOf(armies);
        this.events = List.copyOf(events);
        this.phase = Math.max(0, Math.min(3, phase));
        this.stances = List.copyOf(stances);
        this.wars = normalizeWars(wars);
        this.alliances = normalizeAlliances(alliances);
        this.residents = clipResidents(residents);
        this.godAllowed = godAllowed;
        this.godRecents = clipRecents(godRecents);
        this.selectedCityStock = selectedCityStock;
        this.ending = ending;
        this.raid = raid;
    }

    /** 快捷栏顺序只留前 {@link #MAX_GOD_RECENTS} 条，并丢掉空串 / 重复项。 */
    private static List<String> clipRecents(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(Math.min(raw.size(), MAX_GOD_RECENTS));
        for (String id : raw) {
            if (out.size() >= MAX_GOD_RECENTS) {
                break;
            }
            if (id != null && !id.isEmpty() && !out.contains(id)) {
                out.add(id);
            }
        }
        return List.copyOf(out);
    }

    /** 交战对排序 + 去重 + 截断（超过 {@link #MAX_WARS} 时丢尾部并打一次日志）。 */
    private static List<WarInfo> normalizeWars(List<WarInfo> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<WarInfo> sorted = new ArrayList<>(raw);
        sorted.sort(WAR_ORDER);
        List<WarInfo> unique = new ArrayList<>(Math.min(sorted.size(), MAX_WARS));
        WarInfo previous = null;
        for (WarInfo war : sorted) {
            if (previous != null && previous.equals(war)) {
                continue;
            }
            unique.add(war);
            previous = war;
        }
        if (unique.size() > MAX_WARS) {
            LOGGER.warning("[worldbox] 快照交战对 " + unique.size() + " 对，超过上限 " + MAX_WARS + "，已截断");
            return List.copyOf(unique.subList(0, MAX_WARS));
        }
        return List.copyOf(unique);
    }

    /** 联盟取色表排序 + 去重（同 id 只留第一条）+ 截断；保证写出去就是 {@code allianceId} 升序。 */
    private static List<AllianceInfo> normalizeAlliances(List<AllianceInfo> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<AllianceInfo> sorted = new ArrayList<>(raw);
        sorted.sort(ALLIANCE_ORDER);
        List<AllianceInfo> unique = new ArrayList<>(Math.min(sorted.size(), MAX_ALLIANCES));
        int previousId = Integer.MIN_VALUE;
        for (AllianceInfo alliance : sorted) {
            if (alliance.allianceId() == previousId) {
                continue;
            }
            unique.add(alliance);
            previousId = alliance.allianceId();
        }
        if (unique.size() > MAX_ALLIANCES) {
            LOGGER.warning("[worldbox] 快照联盟取色 " + unique.size() + " 条，超过上限 " + MAX_ALLIANCES + "，已截断");
            return List.copyOf(unique.subList(0, MAX_ALLIANCES));
        }
        return List.copyOf(unique);
    }

    /**
     * 只留 id 升序的前 {@link #MAX_RESIDENTS_IN_SNAPSHOT} 个。
     *
     * <p>上限在<b>构造</b>这里做，编码 / 测试 / 手搓快照都走同一道闸，不会出现「encode 前没截、
     * decode 时再截」两套口径。</p>
     */
    private static List<ResidentInfo> clipResidents(List<ResidentInfo> residents) {
        if (residents == null || residents.isEmpty()) {
            return List.of();
        }
        if (residents.size() <= MAX_RESIDENTS_IN_SNAPSHOT) {
            return List.copyOf(residents);
        }
        List<ResidentInfo> sorted = new ArrayList<>(residents);
        sorted.sort(java.util.Comparator.comparingInt(ResidentInfo::id));
        return List.copyOf(sorted.subList(0, MAX_RESIDENTS_IN_SNAPSHOT));
    }

    /** 从模拟视图（建议先 {@link SimView#snapshot()}）拼一份快照。 */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean armiesOn) {
        return from(view, selectedKind, selectedId, hud, labels, territory, false, armiesOn,
                true, true, true);
    }

    /** 同上，多一个「疆域只画轮廓」开关（相机离地很远时自动打开）。 */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn) {
        return from(view, selectedKind, selectedId, hud, labels, territory, territoryOutline,
                armiesOn, true, true, true);
    }

    /** v5：带上城市光束、信息面板 / 日志开关与最近事件（阶段与关系取默认）。 */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn, boolean territoryBeam, boolean panel, boolean log) {
        return from(view, selectedKind, selectedId, hud, labels, territory, territoryOutline,
                armiesOn, territoryBeam, panel, log, PHASE_IDLE, List.of());
    }

    /**
     * v7：再带上对局阶段与非和平关系（AI 参谋读局势用）、交战对表（item 104）和居民活跃集
     * （A2「把人画出来」）。
     *
     * <p>{@code residents} 由服务端按玩家位置筛好再传进来（{@code SimSyncService#activeResidentInfos}）；
     * 这里只负责按 id 升序截到 {@link #MAX_RESIDENTS_IN_SNAPSHOT}。交战对反过来是从
     * {@link SimView#wars()} 直接导出的，调用方不用自己拼。</p>
     */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn, boolean territoryBeam, boolean panel, boolean log,
                                   int phase, List<ResidentInfo> residents) {
        List<PolityInfo> pol = new ArrayList<>();
        for (Polity p : view.polities()) {
            pol.add(polityInfo(view, p, alliesOf(view, p)));
        }
        List<CityInfo> cts = new ArrayList<>();
        for (City c : view.cities()) {
            cts.add(cityInfo(c));
        }
        List<ArmyInfo> arms = new ArrayList<>();
        for (Army a : view.armies()) {
            arms.add(armyInfo(a));
        }
        int ordinal = Math.max(PHASE_IDLE, Math.min(PHASE_ENDED, phase));
        return new SimSnapshot(view.day(), view.speed(), view.size(), view.nextTickInMillis(),
                selectedKind, selectedId, hud, labels, territory, territoryOutline, armiesOn,
                territoryBeam, panel, log, view.marchSpeed(), pol, cts, arms, eventsOf(view),
                ordinal, stancesOf(view), warsOf(view), residents, false, List.of(), alliancesOf(view),
                view.ending(), null, null);
    }

    /** 事件、取样和倒计时由服务端发送入口分别检查。这里比较城、国、军和外交的投影。 */
    boolean matchesBoard(SimView view, int phase) {
        if (day != view.day() || speed != view.speed() || size != view.size() || this.phase != phase
                || marchSpeed != view.marchSpeed() || !Objects.equals(ending, view.ending())) return false;

        var liveCities = view.cities();
        var liveArmies = view.armies();
        var livePolities = view.polities();
        if (cities.size() != liveCities.size() || armies.size() != liveArmies.size()
                || polities.size() != livePolities.size()) return false;
        int i = 0;
        for (City city : liveCities) {
            if (!cities.get(i++).equals(cityInfo(city))) return false;
        }
        i = 0;
        for (Army army : liveArmies) {
            if (!armies.get(i++).equals(armyInfo(army))) return false;
        }
        i = 0;
        for (Polity polity : livePolities) {
            PolityInfo previous = polities.get(i++);
            // 盟友名单由下面的关系表与相同的王国编号顺序确定。
            if (!previous.equals(polityInfo(view, polity, previous.allyPolityIds()))) return false;
        }
        return stances.equals(stancesOf(view)) && wars.equals(normalizeWars(warsOf(view)))
                && alliances.equals(normalizeAlliances(alliancesOf(view)));
    }

    private static PolityInfo polityInfo(SimView view, Polity p, List<Integer> allies) {
        return new PolityInfo(p.id, p.name, p.colorArgb, p.capitalCityId, p.cityIds.size(), p.totalTroops(),
                p.race, p.playerUuid, allies, view.allianceLevel(p.id), p.vassalOf, view.allianceId(p.id));
    }

    private static CityInfo cityInfo(City c) {
        return new CityInfo(c.id, c.polityId, c.name, c.x, c.z, c.population, c.food, c.troops,
                c.happiness, c.tech, c.tier, c.walls, c.territoryRadius(), CityPolicy.orDefault(c.policy).id());
    }

    private static ArmyInfo armyInfo(Army a) {
        return new ArmyInfo(a.id, a.polityId, a.homeCityId, a.x, a.z, a.strength, a.targetCityId, a.marching);
    }

    private static List<WarInfo> warsOf(SimView view) {
        List<WarInfo> wars = new ArrayList<>();
        for (SimView.War war : view.wars()) {
            wars.add(new WarInfo(war.polityA(), war.polityB()));
        }
        return wars;
    }

    private static List<AllianceInfo> alliancesOf(SimView view) {
        List<AllianceInfo> alliances = new ArrayList<>();
        for (SimView.AllianceColor alliance : view.alliances()) {
            alliances.add(new AllianceInfo(alliance.id(), alliance.name(), alliance.colorArgb()));
        }
        return alliances;
    }

    /** v6：再带对局阶段和非和平关系（AI 参谋上下文用；居民活跃集给空表，服务端要居民走上面那个重载）。 */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn, boolean territoryBeam, boolean panel, boolean log,
                                   GamePhase phase) {
        int ordinal = phase == null ? PHASE_IDLE : Math.max(PHASE_IDLE, Math.min(PHASE_ENDED, phase.ordinal()));
        return from(view, selectedKind, selectedId, hud, labels, territory, territoryOutline,
                armiesOn, territoryBeam, panel, log, ordinal, List.of());
    }

    /** 所有 {@code a < b} 且不是和平的对子。 */
    private static List<StanceInfo> stancesOf(SimView view) {
        List<Polity> all = new ArrayList<>(view.polities());
        List<StanceInfo> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Polity a = all.get(i);
                Polity b = all.get(j);
                Stance stance = view.stance(a.id, b.id);
                if (stance == Stance.PEACE) {
                    continue;
                }
                out.add(new StanceInfo(a.id, b.id, stance.ordinal(), view.truceDaysLeft(a.id, b.id)));
            }
        }
        return out;
    }

    /**
     * 最近 {@link #MAX_EVENTS_IN_SNAPSHOT} 条事件，按时间正序，并给每条算出绝对序号：
     * 总条数是 {@code view.eventCount()}，最后一条的序号就是它，往前依次递减。
     */
    private static List<EventInfo> eventsOf(SimView view) {
        List<SimEvent> recent = view.recentEvents(MAX_EVENTS_IN_SNAPSHOT);
        if (recent.isEmpty()) {
            return List.of();
        }
        long total = view.eventCount();
        long base = Math.max(0L, total - recent.size());
        List<EventInfo> out = new ArrayList<>(recent.size());
        for (int i = 0; i < recent.size(); i++) {
            SimEvent event = recent.get(i);
            Object[] raw = event.params();
            List<String> params = new ArrayList<>(Math.min(raw.length, MAX_PARAMS_PER_EVENT));
            for (int p = 0; p < raw.length && p < MAX_PARAMS_PER_EVENT; p++) {
                params.add(String.valueOf(raw[p]));
            }
            out.add(new EventInfo(base + i + 1, event.day(), event.kind().ordinal(),
                    event.polityId(), event.otherPolityId(), event.x(), event.z(),
                    event.messageKey(), params));
        }
        return out;
    }

    public long day() { return day; }

    public int speed() { return speed; }

    /** 对局阶段（{@link #PHASE_IDLE} / PLACING / RUNNING / ENDED）。 */
    public int phase() { return phase; }

    /** 非和平的两国关系（{@code a < b}）。 */
    public List<StanceInfo> stances() { return stances; }

    public int size() { return size; }

    public long nextTickInMillis() { return nextTickInMillis; }

    /** 组装出的世界模板可复用。仅在需要发送时写入当前倒计时。 */
    SimSnapshot withSamplesAndCountdown(List<ResidentInfo> residents, List<CreatureInfo> creatures, long countdown) {
        return withSamplesAndCountdown(residents, creatures, countdown, raid);
    }

    SimSnapshot withSamplesAndCountdown(List<ResidentInfo> residents, List<CreatureInfo> creatures, long countdown,
                                        RaidInfo raid) {
        if (this.residents.equals(residents) && this.creatures.equals(creatures) && nextTickInMillis == countdown
                && Objects.equals(this.raid, raid)) {
            return this;
        }
        SimSnapshot copy = new SimSnapshot(day, speed, size, countdown, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, godRecents,
                alliances, ending, selectedCityStock, raid);
        copy.creatures = List.copyOf(creatures);
        copy.trialTime = trialTime;
        return copy;
    }

    SimSnapshot withSelectedCityStock(CityStock stock) {
        if (Objects.equals(selectedCityStock, stock)) {
            return this;
        }
        if (stock != null && (selectedKind != SELECT_CITY || selectedId <= 0)) {
            throw new IllegalArgumentException("库存必须对应选中城市");
        }
        SimSnapshot copy = new SimSnapshot(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, phase, stances, wars, residents, godAllowed, godRecents,
                alliances, ending, stock, raid);
        copy.creatures = creatures;
        return copy;
    }

    public int selectedKind() { return selectedKind; }

    public int selectedId() { return selectedId; }

    /** 收包人当前选中此城且有库存权限时返回数值，含真实的零库存。 */
    public CityStock selectedCityStock(int cityId) {
        return selectedKind == SELECT_CITY && selectedId == cityId ? selectedCityStock : null;
    }

    public boolean hud() { return hud; }

    public boolean labels() { return labels; }

    public boolean territory() { return territory; }

    /** 疆域是否只画轮廓（最远视图用）。 */
    public boolean territoryOutline() { return territoryOutline; }

    /** 疆域三态画法，见 {@link #TERRITORY_OFF} / {@link #TERRITORY_FILL} / {@link #TERRITORY_OUTLINE}。 */
    public int territoryMode() {
        return !territory ? TERRITORY_OFF : (territoryOutline ? TERRITORY_OUTLINE : TERRITORY_FILL);
    }

    /** 军队旗帜开关。名字避开 {@link #armies()} 这个列表访问器。 */
    public boolean armiesOn() { return armiesOn; }

    /** 城市竖直光束开关（v5）。 */
    public boolean territoryBeam() { return territoryBeam; }

    /** 选中信息面板开关（item 98）。 */
    public boolean panel() { return panel; }

    /** 事件日志面板开关（item 97）。 */
    public boolean log() { return log; }

    /** 军队每天走几格（信息面板显示「每步行进格数」用）。 */
    public int marchSpeed() { return marchSpeed; }

    public List<PolityInfo> polities() { return polities; }

    public List<CityInfo> cities() { return cities; }

    public List<ArmyInfo> armies() { return armies; }

    /** 最近事件，按时间正序（最早的在前）。 */
    public List<EventInfo> events() { return events; }

    /** 交战对（v7）：polityA &lt; polityB，按 (a,b) 升序、去重。 */
    public List<WarInfo> wars() { return wars; }

    /** 联盟取色表（v10）：allianceId 升序、去重。 */
    public List<AllianceInfo> alliances() { return alliances; }

    /** 这一局的终局（v13）；还没打完返回 {@code null}。 */
    public SimEnding ending() { return ending; }

    /** 这两国现在是不是交战状态（战场描红与战斗痕迹筛选用）。 */
    public boolean atWar(int polityA, int polityB) {
        if (polityA == polityB) {
            return false;
        }
        int low = Math.min(polityA, polityB);
        int high = Math.max(polityA, polityB);
        for (WarInfo war : wars) {
            if (war.polityA() == low && war.polityB() == high) {
                return true;
            }
        }
        return false;
    }

    /** 活跃居民（v7），id 升序、最多 {@link #MAX_RESIDENTS_IN_SNAPSHOT} 个。 */
    public List<ResidentInfo> residents() { return residents; }

    /** 按 id 找城，没有返回 null。 */
    public CityInfo city(int id) {
        for (CityInfo c : cities) {
            if (c.id() == id) {
                return c;
            }
        }
        return null;
    }

    /** 按 id 找军队，没有返回 null。 */
    public ArmyInfo army(int id) {
        for (ArmyInfo a : armies) {
            if (a.id() == id) {
                return a;
            }
        }
        return null;
    }

    /** 按 id 找王国，没有返回 null。 */
    public PolityInfo polity(int id) {
        for (PolityInfo p : polities) {
            if (p.id() == id) {
                return p;
            }
        }
        return null;
    }

    /** 王国主色，找不到时给个中性灰。 */
    public int polityColor(int polityId) {
        PolityInfo p = polity(polityId);
        return p == null ? 0xFF9E9E9E : p.colorArgb();
    }

    /**
     * 「这一份快照和上一份有没有实质差别」的指纹。服务端拿它决定要不要发包：
     * 天数 / 速度 / 城数 / 军数 / 归属 / 选中 / 开关 / 事件任一变化都会变。
     */
    public long signature() {
        long h = 1125899906842597L;
        h = mix(h, day);
        h = mix(h, speed);
        h = mix(h, size);
        h = mix(h, phase);
        h = mix(h, selectedKind);
        h = mix(h, selectedId);
        h = mix(h, (hud ? 1 : 0) | (labels ? 2 : 0) | (this.territory ? 4 : 0) | (armiesOn ? 8 : 0)
                | (territoryOutline ? 16 : 0) | (territoryBeam ? 32 : 0)
                | (panel ? 64 : 0) | (log ? 128 : 0)
                | ((long) marchSpeed << 8));
        // v8：上帝工具权限按人算，变了必须重发（否则卡一开一关客户端面板不动）
        h = mix(h, godAllowed ? 1L : 0L);
        // v3：王国也进指纹，首都是谁的皇冠 / 同盟角标变了要重发
        h = mix(h, polities.size());
        for (PolityInfo p : polities) {
            h = mix(h, p.id());
            h = mix(h, p.capitalCityId());
            h = mix(h, p.cityCount());
            h = mix(h, p.totalTroops());
            h = mix(h, p.allyPolityIds().size());
            h = mix(h, p.race().hashCode());
            h = mix(h, p.allianceLevel());
            // v10：联盟 id 也进指纹（换联盟 = 图上颜色得立刻换，不能等下一次状态变化）
            h = mix(h, p.allianceId());
            // item188 v4：附庸关系与王国色都进指纹（带边条的附庸格 / 纹章格颜色变了要立刻重发）
            h = mix(h, p.vassalOf());
            h = mix(h, p.colorArgb());
        }
        // v6：交战对也进指纹（战线描红变了要立刻重发）
        h = mix(h, wars.size());
        for (WarInfo war : wars) {
            h = mix(h, war.polityA());
            h = mix(h, war.polityB());
        }
        // v10：联盟取色也进指纹（盟色变了、或新结了一个盟，客户端图层要立刻重画）
        h = mix(h, alliances.size());
        for (AllianceInfo alliance : alliances) {
            h = mix(h, alliance.allianceId());
            h = mix(h, alliance.colorArgb());
            // v11：盟名也进指纹 —— 改个名字图例就得重画，不能等别的字段变
            String allianceName = alliance.name();
            h = mix(h, allianceName.length());
            for (int i = 0; i < allianceName.length(); i++) {
                h = mix(h, allianceName.charAt(i));
            }
        }
        h = mix(h, cities.size());
        for (CityInfo c : cities) {
            h = mix(h, c.id());
            h = mix(h, c.polityId());
            h = mix(h, c.x());
            h = mix(h, c.z());
            h = mix(h, c.population());
            h = mix(h, c.tier());
            h = mix(h, c.policy().hashCode());
        }
        h = mix(h, armies.size());
        for (ArmyInfo a : armies) {
            h = mix(h, a.id());
            h = mix(h, a.polityId());
            h = mix(h, a.x());
            h = mix(h, a.z());
            h = mix(h, a.strength());
            h = mix(h, a.marching() ? 1 : 0);
            h = mix(h, a.targetCityId());
        }
        // item 97：事件变了也要重发（只比「最新一条的序号 + 种类」，够用且便宜）
        h = mix(h, stances.size());
        for (StanceInfo stance : stances) {
            h = mix(h, stance.polityA());
            h = mix(h, stance.polityB());
            h = mix(h, stance.stance());
            h = mix(h, stance.daysLeft());
        }
        h = mix(h, events.size());
        if (!events.isEmpty()) {
            EventInfo last = events.get(events.size() - 1);
            h = mix(h, last.seq());
            h = mix(h, last.kind());
            h = mix(h, last.messageKey().hashCode());
        }
        // 居民进出样本或换装需要重发。坐标随模拟日推进，日数已进入指纹。
        h = mix(h, residents.size());
        for (ResidentInfo r : residents) {
            h = mix(h, r.id());
            h = mix(h, r.cityId());
            h = mix(h, r.duty());
            h = mix(h, r.job().ordinal());
            h = mix(h, r.appearance().packed());
            h = mix(h, r.activity().ordinal());
        }
        // v9：快捷栏顺序变了要重发（否则用过一次栏位不动）
        h = mix(h, godRecents.size());
        for (String id : godRecents) {
            h = mix(h, id.hashCode());
        }
        // 动物换了、状态或血量变化就要重发。位置沿用 64 格分桶，避免每次走动都发整包。
        h = mix(h, creatures.size());
        for (CreatureInfo c : creatures) {
            h = mix(h, c.id());
            h = mix(h, CreatureSpecies.ALL.indexOf(c.species()));
            h = mix(h, c.state().ordinal());
            h = mix(h, Float.floatToIntBits(c.health()));
            h = mix(h, (long) (c.x() / 64.0f));
            h = mix(h, (long) (c.z() / 64.0f));
        }
        if (selectedCityStock != null) {
            h = mix(h, FLAG_SELECTED_CITY_STOCK);
            h = mix(h, selectedCityStock.wood());
            h = mix(h, selectedCityStock.stone());
            h = mix(h, selectedCityStock.coal());
            h = mix(h, selectedCityStock.iron());
            h = mix(h, selectedCityStock.diamond());
        }
        if (raid != null) {
            h = mix(h, FLAG_RAID);
            h = mix(h, raid.id());
            h = mix(h, raid.cityId());
            h = mix(h, raid.startDay());
            h = mix(h, raid.stage().ordinal());
            h = mix(h, raid.remaining());
            h = mix(h, raid.leadId());
            h = mix(h, Float.floatToIntBits(raid.x()));
            h = mix(h, Float.floatToIntBits(raid.z()));
        }
        return h;
    }

    private static long mix(long h, long v) {
        h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }

    /**
     * 某个王国的盟友（{@code stance == ALLIANCE} 的国家）id 升序列表，不含自己。
     *
     * <p>{@link SimView#stance(int, int)} 约定自己跟自己也算 ALLIANCE，所以这里必须先排掉自己，
     * 否则每块牌子都会给自己画一个同盟角标。</p>
     */
    private static List<Integer> alliesOf(SimView view, Polity self) {
        List<Integer> allies = new ArrayList<>();
        for (Polity other : view.polities()) {
            if (other.id != self.id && view.stance(self.id, other.id) == Stance.ALLIANCE) {
                allies.add(other.id);
            }
        }
        if (allies.size() > 1) {
            allies.sort(Integer::compareTo);
        }
        return allies;
    }

    /** 编成字节，交给 {@link SimSnapshotPayload} 发出去。 */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(256 + cities.size() * 40);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writeTo(out);
        } catch (IOException e) {
            throw new IllegalStateException("worldbox 快照编码失败", e);
        }
        byte[] data = bytes.toByteArray();
        if (data.length > MAX_BYTES) {
            throw new IllegalStateException("worldbox 快照过大: " + data.length + " 字节");
        }
        return data;
    }

    /**
     * 格式核心（唯一一份）：按当前版本的顺序把全部字段写到任意 {@link DataOutput}。
     *
     * <p>{@link #encode()} 与 net 包里的 ByteBuf 适配器共用这一份 —— 线上字节只有一个实现，
     * 不存在「手写一份、适配器再抄一份」的分叉。</p>
     */
    void writeTo(DataOutput out) throws IOException {
        boolean hasResidentAppearance = residents.stream()
                .anyMatch(resident -> resident.appearance() != ResidentAppearance.founder(resident.id()));
        boolean hasResidentActivity = residents.stream().anyMatch(resident -> resident.activity() != ResidentActivity.UNKNOWN);
        boolean hasCreatureDetails = creatures.stream().anyMatch(CreatureInfo::hasDetails);
        out.writeInt(MAGIC);
        writeVarInt(out, VERSION);
        writeVarInt(out, Math.toIntExact(day > Integer.MAX_VALUE ? Integer.MAX_VALUE : day));
        writeVarInt(out, speed);
        writeVarInt(out, size);
        // 暂停时 nextTickInMillis 是 Long.MAX_VALUE，varint 塞不下：用 -1 当哨兵
        writeVarInt(out, nextTickInMillis == Long.MAX_VALUE ? -1
                : (int) Math.min(Integer.MAX_VALUE, nextTickInMillis));
        writeVarInt(out, selectedKind);
        writeVarInt(out, selectedId);
        writeVarInt(out, (hud ? 1 : 0) | (labels ? 2 : 0) | (territory ? 4 : 0) | (armiesOn ? 8 : 0)
                | (territoryOutline ? 16 : 0) | (territoryBeam ? 32 : 0)
                | (panel ? 64 : 0) | (log ? 128 : 0)
                | ((trialTime + 1) << 13) | (phase << 8) | (godAllowed ? FLAG_GOD_ALLOWED : 0)
                | (selectedCityStock == null ? 0 : FLAG_SELECTED_CITY_STOCK)
                | (hasResidentAppearance ? FLAG_RESIDENT_APPEARANCE : 0)
                | (hasResidentActivity ? FLAG_RESIDENT_ACTIVITY : 0)
                | (hasCreatureDetails ? FLAG_CREATURE_DETAILS : 0)
                | (raid == null ? 0 : FLAG_RAID));
        writeVarInt(out, marchSpeed);

        writeVarInt(out, polities.size());
        for (PolityInfo p : polities) {
            writeVarInt(out, p.id());
            writeString(out, p.name());
            out.writeInt(p.colorArgb());
            writeVarInt(out, p.capitalCityId());
            writeVarInt(out, p.cityCount());
            writeVarInt(out, p.totalTroops());
            // v3：名牌要的三个字段
            writeString(out, p.race());
            writeString(out, p.playerUuid());
            writeVarInt(out, p.allyPolityIds().size());
            for (int ally : p.allyPolityIds()) {
                writeVarInt(out, ally);
            }
            // v4：同盟等级
            writeVarInt(out, p.allianceLevel());
            // item188 v4：宗主 id（0 = 不是附庸），名牌把「自己的附庸」画成带边条的纹章格
            writeVarInt(out, p.vassalOf());
            // v10：服务端分配的联盟 id（0 = 没入盟），客户端拿它查真色
            writeVarInt(out, p.allianceId());
        }

        writeVarInt(out, cities.size());
        for (CityInfo c : cities) {
            writeVarInt(out, c.id());
            writeVarInt(out, c.polityId());
            writeString(out, c.name());
            writeVarInt(out, c.x());
            writeVarInt(out, c.z());
            writeVarInt(out, c.population());
            writeVarInt(out, c.food());
            writeVarInt(out, c.troops());
            writeVarInt(out, c.happiness());
            writeVarInt(out, c.tech());
            writeVarInt(out, c.tier());
            writeVarInt(out, c.walls());
            writeVarInt(out, c.territoryRadius());
            writeString(out, c.policy());
        }

        writeVarInt(out, armies.size());
        for (ArmyInfo a : armies) {
            writeVarInt(out, a.id());
            writeVarInt(out, a.polityId());
            writeVarInt(out, a.homeCityId());
            writeVarInt(out, a.x());
            writeVarInt(out, a.z());
            writeVarInt(out, a.strength());
            writeVarInt(out, a.targetCityId());
            out.writeBoolean(a.marching());
        }

        // v4：最近事件（正序，最多 MAX_EVENTS_IN_SNAPSHOT 条）
        writeVarInt(out, events.size());
        for (EventInfo e : events) {
            writeVarInt(out, (int) Math.min(Integer.MAX_VALUE, e.seq()));
            writeVarInt(out, (int) Math.min(Integer.MAX_VALUE, e.day()));
            writeVarInt(out, e.kind());
            writeVarInt(out, e.polityId());
            writeVarInt(out, e.otherPolityId());
            writeVarInt(out, e.x() == SimEvent.NO_POS ? -1 : e.x());
            writeVarInt(out, e.z() == SimEvent.NO_POS ? -1 : e.z());
            writeString(out, e.messageKey());
            writeVarInt(out, e.params().size());
            for (String param : e.params()) {
                writeString(out, param);
            }
        }

        // v6：非和平的两国关系
        writeVarInt(out, stances.size());
        for (StanceInfo s : stances) {
            writeVarInt(out, s.polityA());
            writeVarInt(out, s.polityB());
            writeVarInt(out, s.stance());
            writeVarInt(out, s.daysLeft());
        }

        // v7：交战对（polityA < polityB，升序去重）
        writeVarInt(out, wars.size());
        for (WarInfo war : wars) {
            writeVarInt(out, war.polityA());
            writeVarInt(out, war.polityB());
        }

        // v10：联盟取色表（allianceId 升序）
        writeVarInt(out, alliances.size());
        for (AllianceInfo alliance : alliances) {
            writeVarInt(out, alliance.allianceId());
            writeString(out, alliance.name());
            out.writeInt(alliance.colorArgb());
        }

        // 居民抽样。职业与职责共用一个字节，保持居民行的大小。
        writeVarInt(out, residents.size());
        for (ResidentInfo r : residents) {
            writeVarInt(out, r.id());
            writeVarInt(out, r.cityId());
            out.writeByte((r.job().ordinal() << 4) | (r.duty() & 0x0F));
            out.writeFloat(r.x());
            out.writeFloat(r.z());
        }

        // v9：3D 快捷栏的「最近用过」顺序（整世界一份，最多 9 条）
        writeVarInt(out, godRecents.size());
        for (String id : godRecents) {
            writeString(out, id);
        }

        // v12：野兽位置（整张棋盘一份，和实体化范围无关）
        writeVarInt(out, creatures.size());
        for (CreatureInfo c : creatures) {
            out.writeBoolean(c.wolf());
            out.writeFloat(c.x());
            out.writeFloat(c.z());
        }
        // v13：终局
        if (ending == null) {
            out.writeBoolean(false);
        } else {
            out.writeBoolean(true);
            writeVarInt(out, ending.kind().ordinal());
            out.writeLong(ending.day());
            writeVarInt(out, ending.victorPolityId());
            writeString(out, ending.victorName() == null ? "" : ending.victorName());
            writeVarInt(out, ending.lastRivalPolityId());
            writeString(out, ending.lastRivalName() == null ? "" : ending.lastRivalName());
            writeVarInt(out, ending.topScore());
            writeVarInt(out, ending.scoreboard().size());
            for (SimEnding.ScoreRow row : ending.scoreboard()) {
                writeVarInt(out, row.rank());
                writeVarInt(out, row.polityId());
                writeString(out, row.name() == null ? "" : row.name());
                writeVarInt(out, row.score());
                writeVarInt(out, row.population());
                writeVarInt(out, row.cityCount());
            }
            writeVarInt(out, ending.chronicle().size());
            for (SimEnding.ChronicleRow row : ending.chronicle()) {
                out.writeLong(row.day());
                writeVarInt(out, row.kind());
                writeVarInt(out, row.polityId());
                writeString(out, row.name() == null ? "" : row.name());
            }
        }
        if (selectedCityStock != null) {
            writeVarInt(out, selectedCityStock.wood());
            writeVarInt(out, selectedCityStock.stone());
            writeVarInt(out, selectedCityStock.coal());
            writeVarInt(out, selectedCityStock.iron());
            writeVarInt(out, selectedCityStock.diamond());
        }
        if (hasResidentAppearance) {
            for (ResidentInfo resident : residents) {
                out.writeByte(resident.appearance().packed());
            }
        }
        if (hasResidentActivity) {
            for (ResidentInfo resident : residents) out.writeByte(resident.activity().ordinal());
        }
        if (hasCreatureDetails) {
            // 与旧位置表同序，坐标继续复用旧表。物种按 CreatureSpecies.ALL 的追加顺序编号。
            for (CreatureInfo creature : creatures) {
                writeVarInt(out, creature.id());
                out.writeByte(CreatureSpecies.ALL.indexOf(creature.species()));
                out.writeByte(creature.state().ordinal());
                out.writeFloat(creature.health());
            }
        }
        if (raid != null) {
            writeVarInt(out, raid.id());
            writeVarInt(out, raid.cityId());
            out.writeLong(raid.startDay());
            out.writeByte(raid.stage().ordinal());
            writeVarInt(out, raid.remaining());
            writeVarInt(out, raid.leadId());
            out.writeFloat(raid.x());
            out.writeFloat(raid.z());
        }
    }


    /** 从字节解回来；结构不对就抛 {@link IllegalArgumentException}。 */
    public static SimSnapshot decode(byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("worldbox 快照为空");
        }
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException("worldbox 快照过大: " + data.length + " 字节");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return readFrom(in);
        } catch (EOFException e) {
            throw new IllegalArgumentException("worldbox 快照被截断", e);
        } catch (IOException e) {
            throw new IllegalArgumentException("worldbox 快照解码失败", e);
        }
    }

   /**
    * 格式核心（唯一一份）：按当前版本的顺序从任意 {@link DataInput} 解回快照。
    *
    * <p>{@link #decode(byte[])} 与 net 包里的 ByteBuf 适配器共用这一份。</p>
     */
    static SimSnapshot readFrom(DataInput in) throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) {
            throw new IllegalArgumentException("worldbox 快照魔数不对: 0x" + Integer.toHexString(magic));
        }
        int version = readVarInt(in);
        if (version != VERSION) {
            throw new IllegalArgumentException("worldbox 快照版本不支持: " + version);
        }
        long day = readVarInt(in) & 0xFFFFFFFFL;
        int speed = readVarInt(in);
        int size = readVarInt(in);
        int nextTickRaw = readVarInt(in);
        long nextTick = nextTickRaw == -1 ? Long.MAX_VALUE : (nextTickRaw & 0xFFFFFFFFL);
        int selectedKind = readVarInt(in);
        int selectedId = readVarInt(in);
        int flags = readVarInt(in);
        int phase = (flags >> 8) & 3;
        int marchSpeed = readVarInt(in);

        int polityCount = readVarInt(in);
        if (polityCount < 0 || polityCount > MAX_POLITIES) {
            throw new IllegalArgumentException("worldbox 快照王国数越界: " + polityCount);
        }
        List<PolityInfo> polities = new ArrayList<>(polityCount);
        for (int i = 0; i < polityCount; i++) {
            int id = readVarInt(in);
            String name = readString(in);
            int color = in.readInt();
            int capital = readVarInt(in);
            int cityCount = readVarInt(in);
            int troops = readVarInt(in);
            String race = readString(in);
            String playerUuid = readString(in);
            int allyCount = readVarInt(in);
            if (allyCount < 0 || allyCount > MAX_POLITIES) {
                throw new IllegalArgumentException("worldbox 快照盟友数越界: " + allyCount);
            }
            List<Integer> allies = new ArrayList<>(allyCount);
            for (int a = 0; a < allyCount; a++) {
                allies.add(readVarInt(in));
            }
            int allianceLevel = readVarInt(in);
            int vassalOf = readVarInt(in);
            // v10：服务端分配的联盟 id（0 = 没入盟）
            int allianceId = readVarInt(in);
            polities.add(new PolityInfo(id, name, color, capital, cityCount, troops,
                    race, playerUuid, allies, allianceLevel, vassalOf, allianceId));
        }

        int cityCount = readVarInt(in);
        if (cityCount < 0 || cityCount > MAX_CITIES) {
            throw new IllegalArgumentException("worldbox 快照城数越界: " + cityCount);
        }
        List<CityInfo> cities = new ArrayList<>(cityCount);
        for (int i = 0; i < cityCount; i++) {
            int id = readVarInt(in);
            int polityId = readVarInt(in);
            String name = readString(in);
            int x = readVarInt(in);
            int z = readVarInt(in);
            int population = readVarInt(in);
            int food = readVarInt(in);
            int troops = readVarInt(in);
            int happiness = readVarInt(in);
            int tech = readVarInt(in);
            int tier = readVarInt(in);
            int walls = readVarInt(in);
            int radius = readVarInt(in);
            String policy = readString(in);
            cities.add(new CityInfo(id, polityId, name, x, z, population, food, troops,
                    happiness, tech, tier, walls, radius, policy));
        }

        int armyCount = readVarInt(in);
        if (armyCount < 0 || armyCount > MAX_ARMIES) {
            throw new IllegalArgumentException("worldbox 快照军队数越界: " + armyCount);
        }
        List<ArmyInfo> armies = new ArrayList<>(armyCount);
        for (int i = 0; i < armyCount; i++) {
            int id = readVarInt(in);
            int polityId = readVarInt(in);
            int homeCityId = readVarInt(in);
            int x = readVarInt(in);
            int z = readVarInt(in);
            int strength = readVarInt(in);
            int targetCityId = readVarInt(in);
            boolean marching = in.readBoolean();
            armies.add(new ArmyInfo(id, polityId, homeCityId, x, z, strength, targetCityId, marching));
        }

        int eventCount = readVarInt(in);
        if (eventCount < 0 || eventCount > MAX_EVENTS_IN_SNAPSHOT) {
            throw new IllegalArgumentException("worldbox 快照事件数越界: " + eventCount);
        }
        List<EventInfo> events = new ArrayList<>(eventCount);
        for (int i = 0; i < eventCount; i++) {
            long seq = readVarInt(in) & 0xFFFFFFFFL;
            long eventDay = readVarInt(in) & 0xFFFFFFFFL;
            int kind = readVarInt(in);
            int polityId = readVarInt(in);
            int otherPolityId = readVarInt(in);
            int x = readVarInt(in);
            int z = readVarInt(in);
            String key = readString(in);
            int paramCount = readVarInt(in);
            if (paramCount < 0 || paramCount > MAX_PARAMS_PER_EVENT) {
                throw new IllegalArgumentException("worldbox 快照事件参数越界: " + paramCount);
            }
            List<String> params = new ArrayList<>(paramCount);
            for (int p = 0; p < paramCount; p++) {
                params.add(readString(in));
            }
            events.add(new EventInfo(seq, eventDay, kind, polityId, otherPolityId,
                    x == -1 ? SimEvent.NO_POS : x, z == -1 ? SimEvent.NO_POS : z, key, params));
        }

        int stanceCount = readVarInt(in);
        if (stanceCount < 0 || stanceCount > MAX_POLITIES) {
            throw new IllegalArgumentException("worldbox 快照关系数越界: " + stanceCount);
        }
        List<StanceInfo> stances = new ArrayList<>(stanceCount);
        for (int i = 0; i < stanceCount; i++) {
            stances.add(new StanceInfo(readVarInt(in), readVarInt(in), readVarInt(in), readVarInt(in)));
        }

        int warCount = readVarInt(in);
        if (warCount < 0 || warCount > MAX_WARS) {
            throw new IllegalArgumentException("worldbox 快照交战对数越界: " + warCount);
        }
        List<WarInfo> wars = new ArrayList<>(warCount);
        for (int i = 0; i < warCount; i++) {
            wars.add(new WarInfo(readVarInt(in), readVarInt(in)));
        }

        int allianceCount = readVarInt(in);
        if (allianceCount < 0 || allianceCount > MAX_ALLIANCES) {
            throw new IllegalArgumentException("worldbox 快照联盟取色数越界: " + allianceCount);
        }
        List<AllianceInfo> alliances = new ArrayList<>(allianceCount);
        for (int i = 0; i < allianceCount; i++) {
            alliances.add(new AllianceInfo(readVarInt(in), readString(in), in.readInt()));
        }

        // 只保留前 MAX 个，超出的行仍要消费，后面还有快捷栏等数据块。
        int residentCount = readVarInt(in);
        if (residentCount < 0 || residentCount > MAX_BYTES / 11) {
            throw new IllegalArgumentException("worldbox 快照居民数越界: " + residentCount);
        }
        int residentKeep = Math.min(residentCount, MAX_RESIDENTS_IN_SNAPSHOT);
        List<ResidentInfo> residents = new ArrayList<>(residentKeep);
        for (int i = 0; i < residentCount; i++) {
            int id = readVarInt(in);
            int cityId = readVarInt(in);
            int appearance = in.readUnsignedByte();
            float rx = in.readFloat();
            float rz = in.readFloat();
            if (i < residentKeep) {
                residents.add(new ResidentInfo(id, cityId, (byte) (appearance & 0x0F), rx, rz,
                        ResidentJob.decode(appearance >>> 4)));
            }
        }

        int recentCount = readVarInt(in);
        if (recentCount < 0 || recentCount > MAX_GOD_RECENTS) {
            throw new IllegalArgumentException("worldbox 快照快捷栏格数越界: " + recentCount);
        }
        List<String> recents = new ArrayList<>(recentCount);
        for (int i = 0; i < recentCount; i++) {
            recents.add(readString(in));
        }

        int creatureCount = readVarInt(in);
        if (creatureCount < 0 || creatureCount > MAX_CREATURES_IN_SNAPSHOT) {
            throw new IllegalArgumentException("worldbox 快照野兽数越界: " + creatureCount);
        }
        List<CreatureInfo> creatures = new ArrayList<>(creatureCount);
        for (int i = 0; i < creatureCount; i++) {
            boolean wolf = in.readBoolean();
            creatures.add(new CreatureInfo(wolf, in.readFloat(), in.readFloat()));
        }
        // v13：终局
        SimEnding ending = null;
        if (in.readBoolean()) {
            int kindOrdinal = readVarInt(in);
            long endingDay = in.readLong();
            int victorPolityId = readVarInt(in);
            String victorName = readString(in);
            int lastRivalPolityId = readVarInt(in);
            String lastRivalName = readString(in);
            int topScore = readVarInt(in);
            int rowCount = readVarInt(in);
            if (rowCount < 0 || rowCount > MAX_POLITIES) {
                throw new IllegalArgumentException("worldbox 快照排行榜行数越界: " + rowCount);
            }
            List<SimEnding.ScoreRow> scoreboard = new ArrayList<>(rowCount);
            for (int i = 0; i < rowCount; i++) {
                scoreboard.add(new SimEnding.ScoreRow(readVarInt(in), readVarInt(in), readString(in),
                        readVarInt(in), readVarInt(in), readVarInt(in)));
            }
            int lineCount = readVarInt(in);
            if (lineCount < 0 || lineCount > MAX_EVENTS_IN_SNAPSHOT) {
                throw new IllegalArgumentException("worldbox 快照编年史行数越界: " + lineCount);
            }
            List<SimEnding.ChronicleRow> chronicle = new ArrayList<>(lineCount);
            for (int i = 0; i < lineCount; i++) {
                chronicle.add(new SimEnding.ChronicleRow(in.readLong(), readVarInt(in),
                        readVarInt(in), readString(in)));
            }
            SimEnding.Kind[] kinds = SimEnding.Kind.values();
            if (kindOrdinal < 0 || kindOrdinal >= kinds.length) {
                throw new IllegalArgumentException("worldbox 快照终局类型越界: " + kindOrdinal);
            }
            ending = new SimEnding(kinds[kindOrdinal], endingDay, victorPolityId, victorName,
                    lastRivalPolityId, lastRivalName, topScore, scoreboard, chronicle);
        }
        CityStock stock = null;
        if ((flags & FLAG_SELECTED_CITY_STOCK) != 0) {
            if (selectedKind != SELECT_CITY || selectedId <= 0) {
                throw new IllegalArgumentException("worldbox 快照库存缺少选中城市");
            }
            stock = new CityStock(readVarInt(in), readVarInt(in), readVarInt(in), readVarInt(in), readVarInt(in));
        }
        if ((flags & FLAG_RESIDENT_APPEARANCE) != 0) {
            for (int i = 0; i < residentCount; i++) {
                int packed = in.readUnsignedByte();
                if (i < residentKeep) {
                    ResidentInfo resident = residents.get(i);
                    ResidentAppearance appearance = ResidentAppearance.decode(packed, resident.id());
                    residents.set(i, new ResidentInfo(resident.id(), resident.cityId(), resident.duty(),
                            resident.x(), resident.z(), resident.job(), appearance));
                }
            }
        }
        if ((flags & FLAG_RESIDENT_ACTIVITY) != 0) {
            for (int i = 0; i < residentCount; i++) {
                ResidentActivity activity = ResidentActivity.decode(in.readUnsignedByte());
                if (i < residentKeep) {
                    ResidentInfo r = residents.get(i);
                    residents.set(i, new ResidentInfo(r.id(), r.cityId(), r.duty(), r.x(), r.z(), r.job(),
                            r.appearance(), activity));
                }
            }
        }

        if ((flags & FLAG_CREATURE_DETAILS) != 0) {
            CreatureState[] states = CreatureState.values();
            for (int i = 0; i < creatureCount; i++) {
                CreatureInfo position = creatures.get(i);
                int id = readVarInt(in);
                int speciesIndex = in.readUnsignedByte();
                int stateIndex = in.readUnsignedByte();
                float health = in.readFloat();
                if (id < 0 || speciesIndex >= CreatureSpecies.ALL.size() || stateIndex >= states.length
                        || !Float.isFinite(health) || health < 0.0f) {
                    throw new IllegalArgumentException("worldbox 快照动物详情无效: " + i);
                }
                creatures.set(i, new CreatureInfo(id, CreatureSpecies.ALL.get(speciesIndex), states[stateIndex],
                        health, position.x(), position.z()));
            }
        }

        RaidInfo raid = (flags & FLAG_RAID) == 0 ? null : readRaid(in);
        SimSnapshot decoded = new SimSnapshot(day, speed, size, nextTick, selectedKind, selectedId,
                (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 16) != 0,
                (flags & 8) != 0, (flags & 32) != 0, (flags & 64) != 0, (flags & 128) != 0,
                marchSpeed, polities, cities, armies, events, phase, stances, wars, residents,
                (flags & FLAG_GOD_ALLOWED) != 0, recents, alliances, ending, stock, raid);
        decoded.trialTime = ((flags >>> 13) & 511) - 1;
        decoded.creatures = List.copyOf(creatures);
        return decoded;
    }

    private static RaidInfo readRaid(DataInput in) throws IOException {
        int id = readVarInt(in);
        int cityId = readVarInt(in);
        long startDay = in.readLong();
        int stageIndex = in.readUnsignedByte();
        int remaining = readVarInt(in);
        int leadId = readVarInt(in);
        float x = in.readFloat();
        float z = in.readFloat();
        CreatureRaid.RaidStage[] stages = CreatureRaid.RaidStage.values();
        if (id <= 0 || cityId <= 0 || startDay < 0 || stageIndex >= stages.length
                || stages[stageIndex] == CreatureRaid.RaidStage.OVER || remaining < 0 || leadId < 0
                || !Float.isFinite(x) || !Float.isFinite(z)) {
            throw new IllegalArgumentException("worldbox 快照袭城详情无效");
        }
        return new RaidInfo(id, cityId, startDay, stages[stageIndex], remaining, leadId, x, z);
    }

    /** 无符号 varint（和 Minecraft 的 VarInt 同构，但这里不依赖 MC）。 */
    private static void writeVarInt(DataOutput out, int value) throws IOException {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int readVarInt(DataInput in) throws IOException {
        int value = 0;
        int position = 0;
        while (true) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) {
                return value;
            }
            position += 7;
            if (position > 28) {
                throw new IllegalArgumentException("worldbox 快照 varint 过长");
            }
        }
    }

    private static void writeString(DataOutput out, String text) throws IOException {
        byte[] raw = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        if (raw.length > MAX_NAME_BYTES) {
            // 按字符截，别把 UTF-8 的多字节序列砍成半个
            String s = text == null ? "" : text;
            StringBuilder sb = new StringBuilder();
            int used = 0;
            for (int i = 0; i < s.length(); ) {
                int cp = s.codePointAt(i);
                int len = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
                if (used + len > MAX_NAME_BYTES) {
                    break;
                }
                sb.appendCodePoint(cp);
                used += len;
                i += Character.charCount(cp);
            }
            raw = sb.toString().getBytes(StandardCharsets.UTF_8);
        }
        writeVarInt(out, raw.length);
        out.write(raw);
    }

    private static String readString(DataInput in) throws IOException {
        int len = readVarInt(in);
        if (len < 0 || len > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("worldbox 快照字符串过长: " + len);
        }
        byte[] raw = new byte[len];
        in.readFully(raw);
        return new String(raw, StandardCharsets.UTF_8);
    }
}
