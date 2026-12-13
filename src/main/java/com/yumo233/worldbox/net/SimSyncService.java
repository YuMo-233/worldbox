package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentPlacement;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 模拟状态 → 客户端的同步服务（M4 数据链路）。
 *
 * <p>职责：</p>
 * <ol>
 *   <li>每 tick 看一眼模拟，<b>距上次发包 ≥ {@value #MIN_INTERVAL_MILLIS} 毫秒</b>且「有实质变化」
 *       （天数 / 速度 / 城数 / 军数 / 城池易主 / 选中 / 界面开关）才发；</li>
 *   <li>刚进沙盘的玩家（还没收到过当前签名）在同一 tick 立刻收到一份；</li>
 *   <li>指令 / 点选改了选中或开关时用 {@link #pushNow(MinecraftServer)} 跳过节流立刻发。</li>
 * </ol>
 *
 * <p>组装快照统一走 {@link SimHost#view(MinecraftServer)}（深拷贝），所以这里读数据不碰
 * 模拟主线程正在改的集合，也不会影响 tick 时长。</p>
 *
 * <p><b>注册方式</b>：{@code NeoForge.EVENT_BUS.register(SimSyncService.class)}，
 * 注册在 {@link SimHost} 之后（挂在 mod 总线会崩）。</p>
 */
public final class SimSyncService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 两次主动发包之间至少隔多少毫秒（20 tick/s = 50ms，正好一 tick 最多一包）。 */
    public static final long MIN_INTERVAL_MILLIS = 50L;

    /** 每台服务器一份界面设置 + 发包记录。 */
    private static final Map<MinecraftServer, Settings> SETTINGS = new IdentityHashMap<>();

    private SimSyncService() {}

    /** 一台服务器上的界面开关与当前选中（全部只在服务端主线程读写）。 */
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
        long lastBuildMillis;
        final Map<UUID, Long> lastSentSignature = new HashMap<>();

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
    }

    public static Settings settings(MinecraftServer server) {
        return SETTINGS.computeIfAbsent(server, s -> new Settings());
    }

    // ---------------------------------------------------------------- 组装 / 发包

    /**
     * 现在这一刻的完整快照。没有沙盘返回 {@code null}。
     * GameTest 门禁 M4-4 直接调它。
     */
    public static SimSnapshot buildSnapshot(MinecraftServer server) {
        SimView view = SimHost.view(server);
        if (view == null) {
            return null;
        }
        Settings st = settings(server);
        normalizeSelection(view, st);
        SandboxSim live = SimHost.get(server);
        List<SimSnapshot.ResidentInfo> residents = live == null
                ? List.of()
                : activeResidentInfos(live, sandboxPlayers(server));
        return SimSnapshot.from(view, st.selectedKind, st.selectedId,
                st.hud, st.labels, st.territory(), st.territoryOutline(), st.armiesOn,
                st.territoryBeam(), st.panel, st.log, GameService.state(server).phase().ordinal(), residents)
                // v9：3D 快捷栏顺序（整世界一份，读档后照旧；老档第一次取时按世界种子确定性初填）
                .withGodRecents(GameSavedData.get(server)
                        .ensureGodRecents(server.overworld().getSeed()));
    }

    /**
     * 活跃居民 = 沙盘里每个玩家周围 {@link SandboxSim#ACTIVE_RADIUS} 格的<b>并集</b>，
     * 最多 {@link SimSnapshot#MAX_RESIDENTS_IN_SNAPSHOT} 个；没有玩家就是空表（不退化成全图全量）。
     *
     * <p>坐标用 {@link ResidentPlacement} 从城中心撒出来的固定点，同一天读几次都一样，
     * 快照因此不会每帧抖动。</p>
     */
    private static List<SimSnapshot.ResidentInfo> activeResidentInfos(SandboxSim sim, List<ServerPlayer> players) {
        if (players.isEmpty()) {
            return List.of();
        }
        List<SandboxSim.Spot> centers = new ArrayList<>(players.size());
        for (ServerPlayer player : players) {
            centers.add(new SandboxSim.Spot(player.getX(), player.getZ()));
        }
        List<SandboxSim.ResidentSpot> spots = sim.activeResidentSpots(centers,
                SandboxSim.ACTIVE_RADIUS, SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<SimSnapshot.ResidentInfo> out = new ArrayList<>(spots.size());
        for (SandboxSim.ResidentSpot spot : spots) {
            Resident resident = spot.resident();
            out.add(new SimSnapshot.ResidentInfo(resident.id, resident.cityId,
                    (byte) resident.duty.ordinal(), (float) spot.x(), (float) spot.z()));
        }
        return List.copyOf(out);
    }

    /** 跳过 50ms 节流，立刻给沙盘里的所有人发一份（改开关 / 改选中后用）。 */
    public static void pushNow(MinecraftServer server) {
        SimSnapshot snapshot = buildSnapshot(server);
        if (snapshot == null) {
            return;
        }
        Settings st = settings(server);
        st.lastBuildMillis = System.currentTimeMillis();
        // 上帝工具权限是按人算的（规则卡 + 房主），所以同一 tick 里要按收包人各拷一份：
        // 只有那一位布尔不同，其余世界内容共用同一份组装结果。
        ByteArrayCache cache = new ByteArrayCache();
        for (ServerPlayer player : sandboxPlayers(server)) {
            SimSnapshot mine = forPlayer(snapshot, server, player);
            PacketDistributor.sendToPlayer(player, new SimSnapshotPayload(cache.encode(mine)));
            st.lastSentSignature.put(player.getUUID(), mine.signature());
        }
    }

    /** 同一 tick 里按 godAllowed 分两份缓存字节，别为每个人重编一遍整个世界。 */
    static final class ByteArrayCache {
        private byte[] whenAllowed;
        private byte[] whenDenied;

        byte[] encode(SimSnapshot snapshot) {
            if (snapshot.godAllowed()) {
                if (whenAllowed == null) {
                    whenAllowed = SimSnapshotStreamCodec.toBytes(snapshot);
                }
                return whenAllowed;
            }
            if (whenDenied == null) {
                whenDenied = SimSnapshotStreamCodec.toBytes(snapshot);
            }
            return whenDenied;
        }
    }

    /** 这份世界快照对这个玩家来说「能不能用上帝工具」。 */
    public static SimSnapshot forPlayer(SimSnapshot snapshot, MinecraftServer server, ServerPlayer player) {
        return snapshot.withGodAllowed(GodPermissions.allowed(server, player));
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

    /** 点选 / Tab 循环 / 指令统一走这里。{@code kind=SELECT_NONE} 表示取消选中。 */
    public static void select(MinecraftServer server, int kind, int id) {
        Settings st = settings(server);
        if (kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY) {
            st.selectedKind = kind;
            st.selectedId = id;
        } else {
            st.selectedKind = SimSnapshot.SELECT_NONE;
            st.selectedId = 0;
        }
        pushNow(server);
    }

    // ---------------------------------------------------------------- 事件

    /** 服务端主线程，每 tick：有变化且过了节流就发。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        SandboxSim sim = SimHost.get(server);
        if (sim == null) {
            return;
        }
        Settings st = settings(server);
        long now = System.currentTimeMillis();
        if (now - st.lastBuildMillis < MIN_INTERVAL_MILLIS) {
            return;
        }
        List<ServerPlayer> players = sandboxPlayers(server);
        SimView view = sim.snapshot();
        normalizeSelection(view, st);
        SimSnapshot snapshot = SimSnapshot.from(view, st.selectedKind, st.selectedId,
                st.hud, st.labels, st.territory(), st.territoryOutline(), st.armiesOn,
                st.territoryBeam(), st.panel, st.log, GameService.state(server).phase().ordinal(),
                activeResidentInfos(sim, players))
                // v9：3D 快捷栏顺序（同 buildSnapshot，整世界一份）
                .withGodRecents(GameSavedData.get(server)
                        .ensureGodRecents(server.overworld().getSeed()));
        st.lastBuildMillis = now;
        if (players.isEmpty()) {
            return;
        }
        ByteArrayCache cache = new ByteArrayCache();
        int sent = 0;
        for (ServerPlayer player : players) {
            SimSnapshot mine = forPlayer(snapshot, server, player);
            long sig = mine.signature();
            Long last = st.lastSentSignature.get(player.getUUID());
            if (last != null && last == sig) {
                continue;
            }
            PacketDistributor.sendToPlayer(player, new SimSnapshotPayload(cache.encode(mine)));
            st.lastSentSignature.put(player.getUUID(), sig);
            sent++;
        }
        if (sent > 0) {
            LOGGER.debug("[worldbox] 快照发给了 {} 人（第 {} 天，城 {} 座，军 {} 支）",
                    sent, snapshot.day(), snapshot.cities().size(), snapshot.armies().size());
        }
    }

    /** 服务器停了就把设置和发包记录扔掉，下次开档是干净的。 */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SETTINGS.remove(event.getServer());
    }
}