package com.yumo233.worldbox.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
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

    /** 包内魔数 "WBS1"（WorldBox Sim snapshot v1）。 */
    public static final int MAGIC = 0x57425331;
    /**
     * 编码版本，改字段时 +1。
     * v2：加了疆域画法；v3：王国加了种族 / 玩家 UUID / 盟友列表；
     * v4：王国加同盟等级、顶层加行军速度 / 日志与信息面板开关、末尾带最近事件（item 97/98）；
     * v5：顶层加城市光束开关（{@code /worldbox ui territory beam on|off}）；
     * v6：末尾加居民活跃集（{@link ResidentInfo}，A2「把人画出来」）。
     */
    public static final int VERSION = 6;

    public static final int MAX_CITIES = 4096;
    public static final int MAX_ARMIES = 4096;
    public static final int MAX_POLITIES = 1024;
    /** 单个字符串（城名 / 王国名 / 事件文案 key）最多多少字节 UTF-8。 */
    public static final int MAX_NAME_BYTES = 128;
    /** 整包最大字节数，解包时用来挡炸弹。 */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** 一份快照里最多带多少条事件（item 97：只传最近的，别每 tick 全量推）。 */
    public static final int MAX_EVENTS_IN_SNAPSHOT = 60;
    /** 单条事件最多带几个文案参数。 */
    public static final int MAX_PARAMS_PER_EVENT = 8;

    /**
     * 一份快照里最多带多少个居民（v6）。只放<b>活跃集</b>（沙盘里玩家周围
     * {@code ACTIVE_RADIUS} 格的并集），再多客户端也没必要画：三档渲染的判定距离摆在那。
     */
    public static final int MAX_RESIDENTS_IN_SNAPSHOT = 256;

    /** 选中的是什么：没有 / 城 / 军队。 */
    public static final int SELECT_NONE = 0;
    public static final int SELECT_CITY = 1;
    public static final int SELECT_ARMY = 2;

    /** 疆域画法：关 / 填满整格 / 只画轮廓（最远视图用）。 */
    public static final int TERRITORY_OFF = 0;
    public static final int TERRITORY_FILL = 1;
    public static final int TERRITORY_OUTLINE = 2;

    /**
     * 一个王国在界面上的样子。
     *
     * <p>v3 加了三个只给名牌用的字段：{@link #race()}（挑头像用哪套种族贴图）、
     * {@link #playerUuid()}（人类王国拿它去拉玩家皮肤，空串表示没有）、
     * {@link #allyPolityIds()}（盟友 id，升序、不含自己，名牌上画「同盟」角标）。
     * v4 加了 {@link #allianceLevel()}（0 = 没入盟，信息面板显示「无」）。</p>
     */
    public record PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                             int cityCount, int totalTroops,
                             String race, String playerUuid, List<Integer> allyPolityIds,
                             int allianceLevel) {

        /** 默认种族。 */
        public static final String DEFAULT_RACE = "human";

        /** 兼容老代码 / 老测试的构造：种族默认 human、没有玩家 UUID、没有盟友、没入盟。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, DEFAULT_RACE, "", List.of(), 0);
        }

        /** v3 的构造（没有同盟等级）。 */
        public PolityInfo(int id, String name, int colorArgb, int capitalCityId,
                          int cityCount, int totalTroops,
                          String race, String playerUuid, List<Integer> allyPolityIds) {
            this(id, name, colorArgb, capitalCityId, cityCount, totalTroops, race, playerUuid,
                    allyPolityIds, 0);
        }

        public PolityInfo {
            race = race == null || race.isBlank() ? DEFAULT_RACE : race;
            playerUuid = playerUuid == null ? "" : playerUuid;
            allyPolityIds = allyPolityIds == null ? List.of() : List.copyOf(allyPolityIds);
            allianceLevel = Math.max(0, allianceLevel);
        }
    }

    /** 一座城在界面上的样子。 */
    public record CityInfo(int id, int polityId, String name, int x, int z,
                           int population, int food, int troops, int happiness, int tech,
                           int tier, int walls, int territoryRadius) {}

    /** 一支在外军队在界面上的样子。 */
    public record ArmyInfo(int id, int polityId, int homeCityId, int x, int z,
                           int strength, int targetCityId, boolean marching) {}

    /**
     * 一个居民在界面上的样子（v6）。
     *
     * <p>{@link #duty()} 是 {@code ResidentDuty} 的序号（A2 只会有 CITIZEN / SOLDIER），
     * {@link #x()} / {@link #z()} 是人在世界里的位置（格，浮点）。A2 不传名字：名牌是下一步的事，
     * 256 个人名每条都要占字节，包里不划算。</p>
     */
    public record ResidentInfo(int id, int cityId, byte duty, float x, float z) {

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

    private final long day;
    private final int speed;
    private final int size;
    private final long nextTickInMillis;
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
    private final List<ResidentInfo> residents;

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

    /** v4 完整构造（没有居民）。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events) {
        this(day, speed, size, nextTickInMillis, selectedKind, selectedId,
                hud, labels, territory, territoryOutline, armiesOn, territoryBeam, panel, log, marchSpeed,
                polities, cities, armies, events, List.of());
    }

    /** v6 完整构造：末尾多一个居民活跃集。 */
    public SimSnapshot(long day, int speed, int size, long nextTickInMillis,
                       int selectedKind, int selectedId,
                       boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                       boolean armiesOn, boolean territoryBeam, boolean panel, boolean log, int marchSpeed,
                       List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies,
                       List<EventInfo> events, List<ResidentInfo> residents) {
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
        this.residents = clipResidents(residents);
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

    /** v5：带上城市光束、信息面板 / 日志开关与最近事件。 */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn, boolean territoryBeam, boolean panel, boolean log) {
        return from(view, selectedKind, selectedId, hud, labels, territory, territoryOutline,
                armiesOn, territoryBeam, panel, log, List.of());
    }

    /**
     * v6：再带上居民活跃集。
     *
     * <p>{@code residents} 由服务端按玩家位置筛好再传进来（{@code SandboxSim#activeResidents}）；
     * 这里只负责按 id 升序截到 {@link #MAX_RESIDENTS_IN_SNAPSHOT}。</p>
     */
    public static SimSnapshot from(SimView view, int selectedKind, int selectedId,
                                   boolean hud, boolean labels, boolean territory, boolean territoryOutline,
                                   boolean armiesOn, boolean territoryBeam, boolean panel, boolean log,
                                   List<ResidentInfo> residents) {
        List<PolityInfo> pol = new ArrayList<>();
        for (Polity p : view.polities()) {
            pol.add(new PolityInfo(p.id, p.name, p.colorArgb, p.capitalCityId,
                    p.cityIds.size(), p.totalTroops(),
                    p.race, p.playerUuid, alliesOf(view, p), view.allianceLevel(p.id)));
        }
        List<CityInfo> cts = new ArrayList<>();
        for (City c : view.cities()) {
            cts.add(new CityInfo(c.id, c.polityId, c.name, c.x, c.z,
                    c.population, c.food, c.troops, c.happiness, c.tech,
                    c.tier, c.walls, c.territoryRadius()));
        }
        List<ArmyInfo> arms = new ArrayList<>();
        for (Army a : view.armies()) {
            arms.add(new ArmyInfo(a.id, a.polityId, a.homeCityId, a.x, a.z,
                    a.strength, a.targetCityId, a.marching));
        }
        return new SimSnapshot(view.day(), view.speed(), view.size(), view.nextTickInMillis(),
                selectedKind, selectedId, hud, labels, territory, territoryOutline, armiesOn,
                territoryBeam, panel, log, view.marchSpeed(), pol, cts, arms, eventsOf(view),
                residents);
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

    public int size() { return size; }

    public long nextTickInMillis() { return nextTickInMillis; }

    public int selectedKind() { return selectedKind; }

    public int selectedId() { return selectedId; }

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

    /** 活跃居民（v6），id 升序、最多 {@link #MAX_RESIDENTS_IN_SNAPSHOT} 个。 */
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
        h = mix(h, selectedKind);
        h = mix(h, selectedId);
        h = mix(h, (hud ? 1 : 0) | (labels ? 2 : 0) | (this.territory ? 4 : 0) | (armiesOn ? 8 : 0)
                | (territoryOutline ? 16 : 0) | (territoryBeam ? 32 : 0)
                | (panel ? 64 : 0) | (log ? 128 : 0)
                | ((long) marchSpeed << 8));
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
        }
        h = mix(h, cities.size());
        for (CityInfo c : cities) {
            h = mix(h, c.id());
            h = mix(h, c.polityId());
            h = mix(h, c.x());
            h = mix(h, c.z());
            h = mix(h, c.population());
            h = mix(h, c.tier());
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
        h = mix(h, events.size());
        if (!events.isEmpty()) {
            EventInfo last = events.get(events.size() - 1);
            h = mix(h, last.seq());
            h = mix(h, last.kind());
            h = mix(h, last.messageKey().hashCode());
        }
        // v6：居民挪了 / 兵民换岗 / 有人出生死亡都要重发（位置只跟 id 有关，比 id+duty 就够）
        h = mix(h, residents.size());
        for (ResidentInfo r : residents) {
            h = mix(h, r.id());
            h = mix(h, r.cityId());
            h = mix(h, r.duty());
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
                    | (panel ? 64 : 0) | (log ? 128 : 0));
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

            // v6：居民活跃集（放最后，老客户端/老服务端交界时也不影响前面的块）
            writeVarInt(out, residents.size());
            for (ResidentInfo r : residents) {
                writeVarInt(out, r.id());
                writeVarInt(out, r.cityId());
                out.writeByte(r.duty());
                out.writeFloat(r.x());
                out.writeFloat(r.z());
            }
        } catch (IOException e) {
            throw new IllegalStateException("worldbox 快照编码失败", e);
        }
        byte[] data = bytes.toByteArray();
        if (data.length > MAX_BYTES) {
            throw new IllegalStateException("worldbox 快照过大: " + data.length + " 字节");
        }
        return data;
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
                polities.add(new PolityInfo(id, name, color, capital, cityCount, troops,
                        race, playerUuid, allies, allianceLevel));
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
                cities.add(new CityInfo(id, polityId, name, x, z, population, food, troops,
                        happiness, tech, tier, walls, radius));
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

            // v6：居民活跃集。人数超过硬上限时只读前 MAX 个（它在块末尾，剩下的不再消费），
            // 截断不报错 —— 客户端少画几个人无所谓，整包拒收才是事故。
            int residentCount = readVarInt(in);
            if (residentCount < 0) {
                throw new IllegalArgumentException("worldbox 快照居民数越界: " + residentCount);
            }
            int residentKeep = Math.min(residentCount, MAX_RESIDENTS_IN_SNAPSHOT);
            List<ResidentInfo> residents = new ArrayList<>(residentKeep);
            for (int i = 0; i < residentKeep; i++) {
                int id = readVarInt(in);
                int cityId = readVarInt(in);
                byte duty = in.readByte();
                float rx = in.readFloat();
                float rz = in.readFloat();
                residents.add(new ResidentInfo(id, cityId, duty, rx, rz));
            }

            return new SimSnapshot(day, speed, size, nextTick, selectedKind, selectedId,
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 16) != 0,
                    (flags & 8) != 0, (flags & 32) != 0, (flags & 64) != 0, (flags & 128) != 0,
                    marchSpeed, polities, cities, armies, events, residents);
        } catch (EOFException e) {
            throw new IllegalArgumentException("worldbox 快照被截断", e);
        } catch (IOException e) {
            throw new IllegalArgumentException("worldbox 快照解码失败", e);
        }
    }

    /** 无符号 varint（和 Minecraft 的 VarInt 同构，但这里不依赖 MC）。 */
    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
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

    private static void writeString(DataOutputStream out, String text) throws IOException {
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

    private static String readString(DataInputStream in) throws IOException {
        int len = readVarInt(in);
        if (len < 0 || len > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("worldbox 快照字符串过长: " + len);
        }
        byte[] raw = new byte[len];
        in.readFully(raw);
        return new String(raw, StandardCharsets.UTF_8);
    }
}
