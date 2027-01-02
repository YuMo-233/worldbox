package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.EventLog;
import java.util.Objects;

/**
 * 一条沙盘事件（item 97）。不可变，跨线程安全；服务端写进 {@link EventLog}，
 * 网络层只传最近若干条，客户端按 {@link #messageKey()} 去语言文件里取文案。
 *
 * <p><b>确定性</b>：所有字段都来自模拟状态（天数、id、坐标、名字），不含墙钟时间、不含无种子的随机，
 * 所以「同 seed + 同 tick 序列」跑两遍，事件序列逐条相同（见 {@code EventLogDeterminismTest}）。</p>
 *
 * <p><b>params</b>：文案模板的占位参数，v1 只放 {@link Integer} 与 {@link String}
 * （网络层按字符串传，客户端再塞回 {@code Component.translatable}）。</p>
 *
 * @param day           发生当天（{@link SimView#day()} 的口径，1 起）
 * @param kind          事件种类
 * @param polityId      主方王国 id（攻方 / 建城方 / 被灭的一方），0 表示不适用
 * @param otherPolityId 次方王国 id（守方 / 另一方），0 表示不适用
 * @param x             事件所在格的 x（城事件用城的坐标），{@link #NO_POS} 表示不适用
 * @param z             事件所在格的 z
 * @param messageKey    语言文件 key，空则按 {@link #kind()} 取默认 key
 * @param params        文案占位参数
 */
public record SimEvent(long day, SimEventKind kind, int polityId, int otherPolityId,
                       int x, int z, String messageKey, Object... params) {

    /** 坐标不适用的哨兵值。 */
    public static final int NO_POS = Integer.MIN_VALUE;

    public static final String KEY_CITY_FOUNDED = "worldbox.log.city_founded";
    public static final String KEY_CITY_CAPTURED = "worldbox.log.city_captured";
    public static final String KEY_CITY_DESTROYED = "worldbox.log.city_destroyed";
    public static final String KEY_WAR_DECLARED = "worldbox.log.war_declared";
    public static final String KEY_WAR_ENDED = "worldbox.log.war_ended";
    public static final String KEY_ALLIANCE_FORMED = "worldbox.log.alliance_formed";
    public static final String KEY_ALLIANCE_LEVEL_UP = "worldbox.log.alliance_level_up";
    public static final String KEY_POLITY_DESTROYED = "worldbox.log.polity_destroyed";
    public static final String KEY_POPULATION_MILESTONE = "worldbox.log.population_milestone";
    /** item 104：战斗事件，params 依次是攻方伤亡、守方伤亡、是否破城（"1" / "0"）。 */
    public static final String KEY_BATTLE = "worldbox.log.battle";
    public static final String KEY_FIELD_BATTLE = "worldbox.log.field_battle";
    public static final String KEY_RESIDENT_RELOCATED = "worldbox.log.resident_relocated";

    /** ADR 0024：野兽死亡，params 依次是物种名、死因。 */
    public static final String KEY_CREATURE_KILLED = "worldbox.log.creature_killed";
    /** ADR 0024：野兽咬死居民，params 依次是野兽名、居民名、城名。 */
    public static final String KEY_CREATURE_KILLED_RESIDENT = "worldbox.log.creature_killed_resident";
    /** ADR 0024：袭城开始，params 依次是城名、强盗队规模。 */
    public static final String KEY_RAID_STARTED = "worldbox.log.raid_started";
    public static final String KEY_ROYAL_SUCCESSION = "worldbox.log.royal_succession";
    public static final String KEY_ROYAL_VACANCY = "worldbox.log.royal_vacancy";
    public static final String KEY_ROYAL_COURT_RETREAT = "worldbox.log.royal_court_retreat";
    public static final String KEY_ROYAL_COURT_STRANDED = "worldbox.log.royal_court_stranded";
    public static final String KEY_ROYAL_COURT_FALLEN = "worldbox.log.royal_court_fallen";
    public static final String KEY_ROYAL_HOMELAND_RECLAIMED = "worldbox.log.royal_homeland_reclaimed";
    public static final String KEY_VASSAL_INDEPENDENCE_WARNED = "worldbox.log.vassal_independence_warned";
    public static final String KEY_VASSAL_INDEPENDENCE_GRANTED = "worldbox.log.vassal_independence_granted";
    public static final String KEY_KINGDOM_SPLIT = "worldbox.log.kingdom_split";
    public static final String KEY_RUIN_RESETTLED = "worldbox.log.ruin_resettled";
    /** ADR 0024：袭城预警，params 依次是城名、还有几天到。 */
    public static final String KEY_RAID_WARNED = "worldbox.log.raid_warned";
    /** ADR 0024：袭城结束，params 依次是城名、结果。 */
    public static final String KEY_RAID_ENDED = "worldbox.log.raid_ended";
    /** ADR 0024：补种，params 依次是物种名、头数。 */
    public static final String KEY_CREATURE_SPAWNED = "worldbox.log.creature_spawned";

    /** Item 317：火灾，params 依次是半径、死亡人数、烧掉的可燃方块数。 */
    public static final String KEY_DISASTER_FIRE = "worldbox.log.disaster_fire";
    /** Item 317：地震，params 依次是半径、强度、死亡人数、震毁的建筑格数。 */
    public static final String KEY_DISASTER_QUAKE = "worldbox.log.disaster_quake";
    /** Item 317：瘟疫当天结算，params 依次是当天死亡人数、还在病中的人数。 */
    public static final String KEY_DISASTER_PLAGUE = "worldbox.log.disaster_plague";
    /** Item 373：战略急报，params 依次是城名、战略价值、剩余天数。 */
    public static final String KEY_STRATEGIC_ALERT = "worldbox.log.strategic_alert";
    /** 旧圈地事件的翻译键，params 依次是 x0、z0、x1、z1。 */
    public static final String KEY_AREA_SELECTED = "worldbox.log.area_selected";
    /** Item 403 Phase 5：长线计划开始，params 依次是标题、总步数。 */
    public static final String KEY_PLAN_STARTED = "worldbox.log.plan_started";
    /** Item 403 Phase 5：长线计划完成，params 依次是标题、总步数。 */
    public static final String KEY_PLAN_COMPLETED = "worldbox.log.plan_completed";
    /** Item 402：都城陷落，params 依次是都城名、旧主名、新主名。 */
    public static final String KEY_CAPITAL_FALL = "worldbox.log.capital_fall";
    /** Item 431：原版威胁杀死居民。 */
    public static final String KEY_VANILLA_THREAT_KILLED_RESIDENT =
            "worldbox.log.vanilla_threat_killed_resident";
    /** Item 435：环境危害致死，params 依次是城名、遇难居民名、危害名。 */
    public static final String KEY_ENVIRONMENT_HAZARD = "worldbox.log.environment_hazard";

    /** Item 493：旱灾。 */
    public static final String KEY_DISASTER_DROUGHT = "worldbox.log.disaster_drought";
    /** Item 493：涝灾。 */
    public static final String KEY_DISASTER_FLOOD = "worldbox.log.disaster_flood";
    /** Item 493：虫灾。 */
    public static final String KEY_DISASTER_SWARM = "worldbox.log.disaster_swarm";

    private static final Object[] NO_PARAMS = new Object[0];

    public SimEvent {
        Objects.requireNonNull(kind, "kind");
        messageKey = (messageKey == null || messageKey.isBlank()) ? defaultKey(kind) : messageKey;
        params = params == null ? NO_PARAMS : params.clone();
    }

    /** 每种事件的默认语言 key。 */
    static String defaultKey(SimEventKind kind) {
        return switch (kind) {
            case CITY_FOUNDED -> KEY_CITY_FOUNDED;
            case CITY_CAPTURED -> KEY_CITY_CAPTURED;
            case CITY_DESTROYED -> KEY_CITY_DESTROYED;
            case WAR_DECLARED -> KEY_WAR_DECLARED;
            case WAR_ENDED -> KEY_WAR_ENDED;
            case ALLIANCE_FORMED -> KEY_ALLIANCE_FORMED;
            case ALLIANCE_LEVEL_UP -> KEY_ALLIANCE_LEVEL_UP;
            case POLITY_DESTROYED -> KEY_POLITY_DESTROYED;
            case POPULATION_MILESTONE -> KEY_POPULATION_MILESTONE;
            case BATTLE -> KEY_BATTLE;
            case RESIDENT_RELOCATED -> KEY_RESIDENT_RELOCATED;
            case CREATURE_KILLED -> KEY_CREATURE_KILLED;
            case CREATURE_KILLED_RESIDENT -> KEY_CREATURE_KILLED_RESIDENT;
            case RAID_STARTED -> KEY_RAID_STARTED;
            case ROYAL_SUCCESSION -> KEY_ROYAL_SUCCESSION;
            case VASSAL_INDEPENDENCE_WARNED -> KEY_VASSAL_INDEPENDENCE_WARNED;
            case VASSAL_INDEPENDENCE_GRANTED -> KEY_VASSAL_INDEPENDENCE_GRANTED;
            case KINGDOM_SPLIT -> KEY_KINGDOM_SPLIT;
            case RUIN_RESETTLED -> KEY_RUIN_RESETTLED;
            case RAID_ENDED -> KEY_RAID_ENDED;
            case RAID_WARNED -> KEY_RAID_WARNED;
            case CREATURE_SPAWNED -> KEY_CREATURE_SPAWNED;
            case DISASTER_FIRE -> KEY_DISASTER_FIRE;
            case DISASTER_QUAKE -> KEY_DISASTER_QUAKE;
            case DISASTER_PLAGUE -> KEY_DISASTER_PLAGUE;
            case STRATEGIC_ALERT -> KEY_STRATEGIC_ALERT;
            case AREA_SELECTED -> KEY_AREA_SELECTED;
            case PLAN_STARTED -> KEY_PLAN_STARTED;
            case PLAN_COMPLETED -> KEY_PLAN_COMPLETED;
            case CAPITAL_FALL -> KEY_CAPITAL_FALL;
            case VANILLA_THREAT_KILLED_RESIDENT -> KEY_VANILLA_THREAT_KILLED_RESIDENT;
            case ENVIRONMENT_HAZARD -> KEY_ENVIRONMENT_HAZARD;
            case DISASTER_DROUGHT -> KEY_DISASTER_DROUGHT;
            case DISASTER_FLOOD -> KEY_DISASTER_FLOOD;
            case DISASTER_SWARM -> KEY_DISASTER_SWARM;
        };
    }

    /** 文案参数（拷贝，改不到内部）。 */
    @Override
    public Object[] params() {
        return params.clone();
    }

    /** 参数按 {@code |} 拼成一串，给「两条事件是否逐字相同」比对用。 */
    String paramsText() {
        if (params.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(params[i]);
        }
        return sb.toString();
    }

    /**
     * 事件的稳定指纹：同一天 + 同种类 + 同两个王国 + 同坐标 + 同 key + 同参数 → 同一个串。
     * record 自带的 {@code equals} 对 {@code Object[]} 是引用比较，比不了，所以用这个。
     */
    String stableKey() {
        return day + ":" + kind.ordinal() + ":" + polityId + ":" + otherPolityId + ":"
                + x + ":" + z + ":" + messageKey + ":" + paramsText();
    }

    @Override
    public String toString() {
        return "D" + day + " " + kind + "[" + polityId + "/" + otherPolityId + "] "
                + messageKey + "(" + paramsText() + ")";
    }
}
