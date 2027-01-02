package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 模拟状态 → 客户端的同步服务（M4 数据链路）。
 *
 * <p>职责：</p>
 * <ol>
 *   <li>每 tick 先看有没有沙盘玩家在线，<b>没人就直接跳过</b>（不做整份深拷贝、不组装快照）；
 *       有人时再看<b>距上次发包 ≥ {@value #MIN_INTERVAL_MILLIS} 毫秒</b>且「有实质变化」
 *       （天数 / 速度 / 城数 / 军数 / 城池易主 / 选中 / 界面开关）才发；</li>
 *   <li>刚进沙盘的玩家（还没收到过当前签名）在同一 tick 立刻收到一份；</li>
 *   <li>指令 / 点选改了选中或开关时用 {@link #pushNow(MinecraftServer)} 跳过节流立刻发。</li>
 * </ol>
 *
 * <p>世界内容（城 / 国 / 军 / 事件 / 战争 / 联盟）全服一份；选中态、HUD / 名牌 / 疆域 /
 * 军队旗帜 / 城市光束 / 信息面板 / 事件日志开关是<b>玩家个人的</b>——按玩家 UUID 分开存，
 * 快照按收包人各自组装（见 {@link #personalize(SimSnapshot, Settings)}），一个人点面板 /
 * 切图层 / 关 HUD 不会动到别人的那份。</p>
 *
 * <p>服务端主线程检查实时状态，缓存已组装的世界快照。只有真实输入变化才重取样或重做深拷贝。</p>
 *
 * <p><b>注册方式</b>：{@code NeoForge.EVENT_BUS.register(SimSyncService.class)}，
 * 注册在 {@link SimHost} 之后（挂在 mod 总线会崩）。</p>
 */
public final class SimSyncService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 两次主动发包之间至少隔多少毫秒（20 tick/s = 50ms，正好一 tick 最多一包）。 */
    public static final long MIN_INTERVAL_MILLIS = 50L;

    /** 每台服务器一份：按玩家分开的界面设置 + 发包记录。 */
    private static final Map<MinecraftServer, ServerState> STATES = new IdentityHashMap<>();

    /** 定期和主动同步真正做了「整份深拷贝 + 组装快照」的次数。 */
    private static final AtomicLong SNAPSHOT_ASSEMBLIES = new AtomicLong();

    private SimSyncService() {}

    /** 累计做过几次整份快照组装。 */
    public static long snapshotAssemblies() {
        return SNAPSHOT_ASSEMBLIES.get();
    }

    /** 把组装计数归零（测试用）。 */
    public static void resetSnapshotAssemblies() {
        SNAPSHOT_ASSEMBLIES.set(0L);
    }

    /** 一台服务器的个人设置表与发包记录（全部只在服务端主线程读写）。 */
    static final class ServerState {
        final PlayerSettingsStore store = new PlayerSettingsStore();
        long lastBuildMillis;
        final Map<UUID, Long> lastSentSignature = new HashMap<>();
        final Map<UUID, PlayerView> views = new HashMap<>();
        final SnapshotCache cache = new SnapshotCache();

        SimSnapshot update(SimControl sim, List<SimControl.Point> centers, int phase, List<String> recents) {
            if (!cache.sameSimulation(sim)) {
                lastSentSignature.clear();
            }
            SimSnapshot previous = cache.world;
            SimSnapshot world = cache.update(sim, centers, phase, recents);
            if (world != previous) {
                views.clear();
            }
            store.normalizeAll(sim);
            return world;
        }

        PlayerView playerView(UUID id, boolean godAllowed) {
            Settings settings = store.forPlayer(id);
            City city = ownedSelectedCity(cache.simulation, settings, id);
            PlayerView mine = views.get(id);
            if (mine == null || !mine.matches(settings, godAllowed) || !mine.matchesStock(city)) {
                mine = new PlayerView(personalize(cache.world, settings).withGodAllowed(godAllowed)
                        .withSelectedCityStock(cityStock(city)));
                views.put(id, mine);
            }
            return mine;
        }

        SimSnapshot forSend(UUID id, boolean godAllowed, boolean forced, long countdown) {
            PlayerView mine = playerView(id, godAllowed);
            Long last = lastSentSignature.get(id);
            if (!forced && last != null && last == mine.signature) {
                return null;
            }
            return mine.snapshot.withSamplesAndCountdown(mine.snapshot.residents(), mine.snapshot.creatures(), countdown);
        }

        void markSent(UUID id) {
            lastSentSignature.put(id, views.get(id).signature);
        }

        void forgetPlayer(UUID id) {
            lastSentSignature.remove(id);
            views.remove(id);
        }
    }

    static final class PlayerView {
        final SimSnapshot snapshot;
        final long signature;

        PlayerView(SimSnapshot snapshot) {
            this.snapshot = snapshot;
            this.signature = snapshot.signature();
        }

        boolean matches(Settings settings, boolean godAllowed) {
            return snapshot.selectedKind() == settings.selectedKind && snapshot.selectedId() == settings.selectedId
                    && snapshot.hud() == settings.hud && snapshot.labels() == settings.labels
                    && snapshot.territory() == settings.territory()
                    && snapshot.territoryOutline() == settings.territoryOutline()
                    && snapshot.armiesOn() == settings.armiesOn && snapshot.territoryBeam() == settings.territoryBeam
                    && snapshot.panel() == settings.panel && snapshot.log() == settings.log
                    && snapshot.godAllowed() == godAllowed;
        }

        boolean matchesStock(City city) {
            SimSnapshot.CityStock stock = snapshot.selectedCityStock(snapshot.selectedId());
            if (city == null || stock == null) {
                return city == null && stock == null;
            }
            return stock.wood() == city.wood && stock.stone() == city.stone && stock.coal() == city.coal
                    && stock.iron() == city.iron && stock.diamond() == city.diamond;
        }
    }

    /** 完整快照、居民和野兽的输入各自检查，定期与强制推送共用。只在服务端主线程调用。 */
    static final class SnapshotCache {
        SimSnapshot world;
        boolean assembled;
        private SimControl simulation;
        private long generation;
        private long eventCount;
        private long residentVersion;
        private long creatureVersion;
        private long creaturePositionVersion;
        private List<SimControl.Point> centers = List.of();

        boolean sameSimulation(SimControl sim) {
            return simulation == sim && generation == sim.nearby().generation();
        }

        SimSnapshot update(SimControl sim, List<SimControl.Point> centers, int phase, List<String> recents) {
            var nearby = sim.nearby();
            boolean sameSimulation = sameSimulation(sim);
            long currentEventCount = sim.eventCount();
            long currentResidentVersion = nearby.residentSampleVersion();
            long currentCreatureVersion = sim.creatures().sampleVersion();
            long currentCreaturePositionVersion = nearby.creaturePositionVersion();
            assembled = !sameSimulation || eventCount != currentEventCount
                    || !world.godRecents().equals(recents) || !world.matchesBoard(sim, phase);

            // 模拟日和城市几何参与居民位置，圆心用精确坐标比较，以保住半径边界。
            List<SimSnapshot.ResidentInfo> residents;
            if (assembled || residentVersion != currentResidentVersion || !this.centers.equals(centers)) {
                residents = activeResidentInfos(sim, centers);
                this.centers = List.copyOf(centers);
            } else {
                residents = world.residents();
            }
            List<SimSnapshot.CreatureInfo> creatures = !sameSimulation || creatureVersion != currentCreatureVersion
                    || creaturePositionVersion != currentCreaturePositionVersion
                    ? activeCreatureInfos(sim) : world.creatures();
            SimSnapshot.RaidInfo raid = activeRaidInfo(sim);
            world = assembled ? baseWorld(sim.snapshot(), phase, recents, residents, creatures).withRaid(raid)
                    : world.withSamplesAndCountdown(residents, creatures, world.nextTickInMillis(), raid);
            simulation = sim;
            generation = nearby.generation();
            eventCount = currentEventCount;
            residentVersion = currentResidentVersion;
            creatureVersion = currentCreatureVersion;
            creaturePositionVersion = currentCreaturePositionVersion;
            return world;
        }
    }

    /**
     * 按玩家身份（UUID）分开存的界面设置：选中态、面板 / 日志 / HUD / 图层开关都是个人的。
     * 没有玩家身份的来源（控制台 / 无玩家执行者）落在 {@link #fallback()} 那一份上。
     */
    public static final class PlayerSettingsStore {
        private final Settings fallback = new Settings();
        private final Map<UUID, Settings> players = new HashMap<>();

        /** 控制台 / 无玩家身份时读的那份。 */
        public Settings fallback() {
            return this.fallback;
        }

       /** 某位玩家自己的那份；第一次取时按默认值建。 */
       public Settings forPlayer(UUID playerId) {
           return playerId == null ? this.fallback
                   : this.players.computeIfAbsent(playerId, key -> new Settings());
       }

        /** 按当前世界把所有人（含离线玩家与控制台）的旧选中清掉。 */
        void normalizeAll(SimView view) {
            normalizeSelection(view, this.fallback);
            for (Settings st : this.players.values()) {
                normalizeSelection(view, st);
            }
        }
    }

    /** 一位玩家的界面开关与当前选中（全部只在服务端主线程读写）。 */
    public static final class Settings {
        public boolean hud = true;
        public boolean labels = true;
        /** 疆域画法：{@link SimSnapshot#TERRITORY_OFF} / FILL / OUTLINE，默认填满（近景）。 */
        public int territoryMode = SimSnapshot.TERRITORY_FILL;
        public boolean armiesOn = true;
        /** 城市竖直光束：远景一眼数出有几座城（默认开）。正俯视角下自动不画。 */
        public boolean territoryBeam = true;
        /** 选中信息面板（item 98）显示开关，默认开。 */
        public boolean panel = true;
        /** 事件日志面板（item 97）显示开关，默认开。 */
        public boolean log = true;
        public int selectedKind = SimSnapshot.SELECT_NONE;
        public int selectedId = 0;

        /** 疆域开着没（fill 或 outline 都算开）。 */
        public boolean territory() {
            return this.territoryMode != SimSnapshot.TERRITORY_OFF;
        }

        /** 只画轮廓（最远视图）。 */
        public boolean territoryOutline() {
            return this.territoryMode == SimSnapshot.TERRITORY_OUTLINE;
        }

        public boolean flag(String name) {
            return switch (name) {
                case "hud" -> hud;
                case "labels" -> labels;
                case "territory" -> territory();
                case "armies" -> armiesOn;
                case "beam" -> territoryBeam;
                case "panel" -> panel;
                case "log" -> log;
                default -> false;
            };
        }

        public void setFlag(String name, boolean value) {
            switch (name) {
                case "hud" -> hud = value;
                case "labels" -> labels = value;
                case "territory" -> territoryMode = value ? SimSnapshot.TERRITORY_FILL : SimSnapshot.TERRITORY_OFF;
                case "armies" -> armiesOn = value;
                case "beam" -> territoryBeam = value;
                case "panel" -> panel = value;
                case "log" -> log = value;
                default -> throw new IllegalArgumentException("未知界面开关: " + name);
            }
        }

        /** {@code territory beam on|off}。 */
        public void setTerritoryBeam(boolean on) {
            this.territoryBeam = on;
        }

        /** 城市竖直光束开着没。 */
        public boolean territoryBeam() {
            return this.territoryBeam;
        }

        /** 光束开着的字符串（回显用）。 */
        public String beamText() {
            return this.territoryBeam ? "on" : "off";
        }

        /** {@code territory mode fill|outline|off}。 */
        public void setTerritoryMode(String mode) {
            this.territoryMode = switch (mode) {
                case "fill" -> SimSnapshot.TERRITORY_FILL;
                case "outline" -> SimSnapshot.TERRITORY_OUTLINE;
                case "off" -> SimSnapshot.TERRITORY_OFF;
                default -> throw new IllegalArgumentException("未知疆域画法: " + mode);
            };
        }

        public String territoryModeText() {
            return switch (this.territoryMode) {
                case SimSnapshot.TERRITORY_FILL -> "fill";
                case SimSnapshot.TERRITORY_OUTLINE -> "outline";
                default -> "off";
            };
        }

       /** {@code selected=city:3} / {@code army:2} / {@code none}。 */
       public String selectedText() {
           return selectedKind == SimSnapshot.SELECT_CITY ? "city:" + selectedId
                   : selectedKind == SimSnapshot.SELECT_ARMY ? "army:" + selectedId
                   : "none";
       }

        /** 把这份个人设置套到一份共用的世界快照上，得到这个人自己看的那份。 */
        public SimSnapshot applyTo(SimSnapshot world) {
            return world.withView(selectedKind, selectedId, hud, labels, territory(),
                    territoryOutline(), armiesOn, territoryBeam(), panel, log);
        }
    }

    private static ServerState state(MinecraftServer server) {
        return STATES.computeIfAbsent(server, s -> new ServerState());
    }

    /** 控制台 / 无玩家身份时的设置（从前的「全服一份」，现在只在没有具体玩家时用）。 */
    public static Settings settings(MinecraftServer server) {
        return state(server).store.fallback();
    }

    /** 这位玩家自己的界面设置（选中 / HUD / 面板 / 图层开关）。 */
    public static Settings settings(MinecraftServer server, ServerPlayer player) {
        return state(server).store.forPlayer(player == null ? null : player.getUUID());
    }

    // ---------------------------------------------------------------- 组装 / 发包

    /**
     * 现在这一刻的完整快照（控制台设置）。没有沙盘返回 {@code null}。
     * GameTest 门禁 M4-4 直接调它。
     */
    public static SimSnapshot buildSnapshot(MinecraftServer server) {
        return buildSnapshot(server, (ServerPlayer) null);
    }

    /**
     * 这位玩家自己的那份快照：世界内容全服共用，选中 / HUD / 面板 / 图层开关按他自己的设置填。
     * 没有沙盘返回 {@code null}。
     */
    public static SimSnapshot buildSnapshot(MinecraftServer server, ServerPlayer player) {
        SimView view = SimHost.view(server);
        if (view == null) {
            return null;
        }
        Settings st = settings(server, player);
        normalizeSelection(view, st);
        SimControl live = SimHost.control(server);
        List<SimSnapshot.ResidentInfo> residents = live == null
                ? List.of()
                : activeResidentInfos(live, residentCenters(sandboxPlayers(server)));
        SimSnapshot world = baseWorld(view, GameService.state(server).phase().ordinal(),
                godRecents(server), residents, activeCreatureInfos(live)).withRaid(activeRaidInfo(live));
        City city = ownedSelectedCity(live, st, player == null ? null : player.getUUID());
        return personalize(world, st).withGodAllowed(player != null && GodPermissions.panelAllowed(server, player))
                .withSelectedCityStock(cityStock(city));
    }

    /** 只读当前选中城，权限以服务端当前绑定的王国为准。 */
    private static City ownedSelectedCity(SimControl sim, Settings settings, UUID playerId) {
        if (sim == null || playerId == null || settings.selectedKind != SimSnapshot.SELECT_CITY) {
            return null;
        }
        City city = sim.city(settings.selectedId);
        if (city == null) {
            return null;
        }
        int self = sim.playerPolityId(playerId.toString());
        return self > 0 && city.polityId == self && sim.polity(self) != null ? city : null;
    }

    private static SimSnapshot.CityStock cityStock(City city) {
        return city == null ? null : new SimSnapshot.CityStock(city.wood, city.stone, city.coal, city.iron, city.diamond);
    }

   /** 同一份世界内容，换成这位玩家自己的视图设置（选中 / HUD / 面板 / 图层开关）。 */
   public static SimSnapshot personalize(SimSnapshot world, Settings st) {
        return st.applyTo(world);
   }

    /** 世界内容那份「模板」快照：个人视图字段先占默认值，随后按收包人 {@link #personalize}。 */
    static SimSnapshot baseWorld(SimView view, int phase, List<String> recents,
                                 List<SimSnapshot.ResidentInfo> residents,
                                 List<SimSnapshot.CreatureInfo> creatures) {
        return SimSnapshot.from(view, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true,
                phase, residents).withGodRecents(recents).withCreatures(creatures);
    }

    private static List<String> godRecents(MinecraftServer server) {
        return GameSavedData.get(server).godRecents();
    }

    /** 按目标城挑出最近的存活强盗，独立于玩家位置和野兽快照名额。 */
    private static SimSnapshot.RaidInfo activeRaidInfo(SimControl sim) {
        CreatureRaid raid = sim == null ? null : sim.activeCreatureRaid();
        if (raid == null) {
            return null;
        }
        City city = sim.city(raid.targetCityId);
        if (city == null) {
            return null;
        }
        Creature lead = null;
        if (!raid.mustering()) {
            double nearest = Double.POSITIVE_INFINITY;
            // 名册按编号升序，距离相等时优先编号小的成员。
            for (Creature creature : sim.creatures().all()) {
                if (creature.species != CreatureSpecies.BANDIT || creature.targetCityId != city.id
                        || creature.isDead()) {
                    continue;
                }
                double dx = creature.x - city.x;
                double dz = creature.z - city.z;
                double distance = dx * dx + dz * dz;
                if (distance < nearest) {
                    nearest = distance;
                    lead = creature;
                }
            }
        }
        return new SimSnapshot.RaidInfo(raid.id, city.id, raid.startDay, raid.stage, raid.remaining,
                lead == null ? 0 : lead.id, lead == null ? city.x : (float) lead.x,
                lead == null ? city.z : (float) lead.z);
    }

    /**
     * 野兽位置（v12）：<b>整张棋盘一份</b>，与玩家距离无关 —— 实体只在玩家周围实体化，
     * 远处活物客户端看不到。用一个足够大的圆把整张表收进来，上限 {@link SimSnapshot#MAX_CREATURES_IN_SNAPSHOT}。
     */
    static List<SimSnapshot.CreatureInfo> activeCreatureInfos(SimControl sim) {
        if (sim == null) {
            return List.of();
        }
        List<SimControl.CreaturePin> spots = sim.creaturePins(
                species -> true, 0.0d, 0.0d, Double.MAX_VALUE, SimSnapshot.MAX_CREATURES_IN_SNAPSHOT);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<SimSnapshot.CreatureInfo> out = new ArrayList<>(spots.size());
        for (SimControl.CreaturePin spot : spots) {
            out.add(new SimSnapshot.CreatureInfo(spot.id(), spot.species(), spot.state(), spot.health(),
                    (float) spot.x(), (float) spot.z()));
        }
        return List.copyOf(out);
    }

    private static List<SimControl.Point> residentCenters(List<ServerPlayer> players) {
        List<SimControl.Point> centers = new ArrayList<>(players.size());
        for (ServerPlayer player : players) {
            centers.add(new SimControl.Point(player.getX(), player.getZ()));
        }
        return centers;
    }

    /** 活跃居民取各玩家半径内的并集，预留的名额由全盘补样。 */
    static List<SimSnapshot.ResidentInfo> activeResidentInfos(SimControl sim, List<SimControl.Point> centers) {
        if (centers.isEmpty()) {
            return List.of();
        }
        List<SimControl.ResidentPin> spots = sim.activeResidentPins(centers,
                SimControl.ACTIVE_RADIUS, SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT);
        spots = withBoardSample(sim, spots);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<SimSnapshot.ResidentInfo> out = new ArrayList<>(spots.size());
        for (SimControl.ResidentPin spot : spots) {
            out.add(new SimSnapshot.ResidentInfo(spot.residentId(), spot.cityId(),
                    (byte) spot.duty().ordinal(), (float) spot.x(), (float) spot.z(), spot.job(), spot.appearance(), spot.activity()));
        }
        return List.copyOf(out);
    }

    /**
     * 活跃集占不满名额时，用全盘抽样补满（{@link SimSnapshot#BOARD_SAMPLE_PER_CITY}）。
     *
     * <p>为什么需要：活跃集 = 玩家周围 {@code ACTIVE_RADIUS} 格，正交俯瞰时镜头覆盖整张盘，
     * 那圈外一个人都不发，画面读出来就是「整张地图只有中央一两个人」，而名册里其实有几百上千人。
     * 补齐只在<b>名额还有剩</b>时发生：近景段活跃集本来就占满 {@link SimSnapshot#MAX_RESIDENTS_IN_SNAPSHOT}，
     * 这段一个都不加，近景口径（活跃 / 近景 / 纸片 / 跳过）与之前逐字一致。</p>
     */
    private static List<SimControl.ResidentPin> withBoardSample(SimControl sim,
                                                                List<SimControl.ResidentPin> spots) {
        int budget = SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT - spots.size();
        if (budget <= 0) {
            return spots;
        }
        Set<Integer> known = new HashSet<>(spots.size() * 2);
        for (SimControl.ResidentPin spot : spots) {
            known.add(spot.residentId());
        }
        List<SimControl.ResidentPin> sample =
                sim.boardResidentPins(SimSnapshot.BOARD_SAMPLE_PER_CITY, budget + known.size());
        if (sample.isEmpty()) {
            return spots;
        }
        List<SimControl.ResidentPin> merged = new ArrayList<>(spots.size() + budget);
        merged.addAll(spots);
        for (SimControl.ResidentPin spot : sample) {
            if (merged.size() >= SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT) {
                break;
            }
            if (known.add(spot.residentId())) {
                merged.add(spot);
            }
        }
        return List.copyOf(merged);
    }

    /** 跳过 50ms 节流，立刻给沙盘里的所有人各发一份他们自己的快照（改开关 / 改选中后用）。 */
    public static void pushNow(MinecraftServer server) {
        pushNow(server, null);
    }

    /**
     * 同上；{@code requester} 触发这次推送时<b>不管签名变没变都发给他</b>
     * （重复点同一个选中也要有回执），其余人只在签名变了才发。
     */
    public static void pushNow(MinecraftServer server, ServerPlayer requester) {
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            return;
        }
        long now = System.currentTimeMillis();
        List<ServerPlayer> players = sandboxPlayers(server);
        if (players.isEmpty()) {
            state(server).lastBuildMillis = now;
            return;
        }
        sync(server, sim, now, players, requester, true);
    }

    /** 发一份快照给某个玩家；连接没协商过本 payload（GameTest 的假连接）就跳过，别把整条链路打断。 */
    private static void sendSnapshot(ServerPlayer player, SimSnapshot snapshot) {
        if (player.connection == null || !player.connection.hasChannel(SimSnapshotPayload.TYPE)) {
            return;
        }
        PacketDistributor.sendToPlayer(player, new SimSnapshotPayload(SimSnapshotStreamCodec.toBytes(snapshot)));
    }

    /** 这份世界快照对这个玩家来说「能不能用上帝工具」。 */
    public static SimSnapshot forPlayer(SimSnapshot snapshot, MinecraftServer server, ServerPlayer player) {
        return snapshot.withGodAllowed(GodPermissions.panelAllowed(server, player));
    }

    /** 选中的城 / 军队没了就退回「没选」。 */
    private static void normalizeSelection(SimView view, Settings st) {
        if (st.selectedKind == SimSnapshot.SELECT_CITY && view.city(st.selectedId) == null) {
            st.selectedKind = SimSnapshot.SELECT_NONE;
            st.selectedId = 0;
        } else if (st.selectedKind == SimSnapshot.SELECT_ARMY && view.army(st.selectedId) == null) {
            st.selectedKind = SimSnapshot.SELECT_NONE;
            st.selectedId = 0;
        }
    }

    /** 玩家在不在沙盘维度里。 */
    public static boolean isSandboxPlayer(ServerPlayer player) {
        return player != null && player.level().dimension().equals(SandboxDimension.KEY);
    }

    private static List<ServerPlayer> sandboxPlayers(MinecraftServer server) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (isSandboxPlayer(player)) {
                out.add(player);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- 选中

    /**
     * 点选 / Tab 循环 / 指令统一走这里；改的是 {@code player} 自己的选中态
     * （{@code player == null} 表示控制台那份）。{@code kind=SELECT_NONE} 表示取消选中。
     */
    public static void select(MinecraftServer server, ServerPlayer player, int kind, int id) {
        Settings st = settings(server, player);
        if (kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY) {
            st.selectedKind = kind;
            st.selectedId = id;
        } else {
            st.selectedKind = SimSnapshot.SELECT_NONE;
            st.selectedId = 0;
        }
        pushNow(server, player);
    }

    // ---------------------------------------------------------------- 事件

    /** 服务端主线程，每 tick：有沙盘玩家且过了节流才检查快照，按各自设置发。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        tick(event.getServer(), System.currentTimeMillis());
    }

    /**
     * 一次每 tick 同步（正式事件与测试共用）：先判有没有沙盘玩家在线，
     * 有人且过了节流才检查是否需要组装快照。
     *
     * @return 本次检查使用的世界快照；没有检查时返回 {@code null}
     */
    public static SimSnapshot tick(MinecraftServer server, long nowMillis) {
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            return null;
        }
        return sync(server, sim, nowMillis, sandboxPlayers(server), null, false);
    }

    /**
     * 同 {@link #tick(MinecraftServer, long)}，但直接给定这次「在线的沙盘玩家」名单（测试用）。
     *
     * @return 本次检查使用的世界快照；没有检查时返回 {@code null}
     */
    public static SimSnapshot tickWithPlayers(MinecraftServer server, long nowMillis,
                                              List<ServerPlayer> players) {
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            return null;
        }
        return sync(server, sim, nowMillis, players, null, false);
    }

    private static SimSnapshot sync(MinecraftServer server, SimControl sim, long nowMillis,
                                    List<ServerPlayer> players, ServerPlayer requester, boolean force) {
        // 先判有无沙盘玩家：没人在线就不碰快照组装（连深拷贝都不做）
        if (players == null || players.isEmpty()) {
            return null;
        }
        ServerState state = state(server);
        if (!force && nowMillis - state.lastBuildMillis < MIN_INTERVAL_MILLIS) {
            return null;
        }
        state.lastBuildMillis = nowMillis;
        SimSnapshot world = state.update(sim, residentCenters(players),
                GameService.state(server).phase().ordinal(), godRecents(server));
        if (state.cache.assembled) {
            SNAPSHOT_ASSEMBLIES.incrementAndGet();
        }
        int sent = 0;
        long countdown = sim.nextTickInMillis();
        for (ServerPlayer player : players) {
            UUID id = player.getUUID();
            boolean godAllowed = GodPermissions.panelAllowed(server, player);
            SimSnapshot outgoing = state.forSend(id, godAllowed, player == requester, countdown);
            if (outgoing == null) {
                continue;
            }
            sendSnapshot(player, outgoing.withTrialTime(sim.trialTime()));
            state.markSent(id);
            sent++;
        }
        if (sent > 0) {
            LOGGER.debug("[worldbox] 快照发给了 {} 人（第 {} 天，城 {} 座，军 {} 支）",
                    sent, world.day(), world.cities().size(), world.armies().size());
        }
        return world;
    }

    /** 服务器停了就把设置和发包记录扔掉，下次开档是干净的。 */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        STATES.remove(event.getServer());
    }

    /** 玩家登出：忘掉上次发包签名，重连时首包必发（Item 432）。 */
    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        forgetSentSignature(event.getEntity());
    }

    /** 玩家换维度（进出沙盘）：签名作废，进沙盘后的第一包照发（Item 432）。 */
    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (SandboxDimension.KEY.equals(event.getFrom()) || SandboxDimension.KEY.equals(event.getTo())) {
            forgetSentSignature(event.getEntity());
        }
    }

    /** 只删「上次发过什么」的比较记录，不动个人设置与模拟状态。 */
    public static void forgetSentSignature(net.minecraft.world.entity.player.Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        MinecraftServer server = serverPlayer.getServer();
        if (server == null) {
            return;
        }
        ServerState state = STATES.get(server);
        if (state != null) {
            state.forgetPlayer(serverPlayer.getUUID());
        }
    }
}
