package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.BiConsumer;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 把 {@link SandboxSim} 挂到一个 {@link MinecraftServer} 上。契约 §「SimHost」定稿。
 *
 * <p>这是模拟核心唯一碰 {@code net.minecraft} 的地方（其余的 {@code sim} 包都是纯 Java），
 * 职责就三件：</p>
 * <ol>
 *   <li>按服务器存一个 {@link SandboxSim}，服务器一停就扔掉；</li>
 *   <li>在 {@code ServerTickEvent.Post}（主线程）里推进模拟，别的线程只给 {@link #view} 的快照；</li>
 *   <li>世界生成时把开局部落 / AI 王国放进去（读高度图找陆地）。</li>
 * </ol>
 *
 * <p><b>注册方式</b>：{@code NeoForge.EVENT_BUS.register(SimHost.class)}，挂在 mod 事件总线会崩
 * {@code This bus only accepts subclasses of interface IModBusEvent}。</p>
 */
public final class SimHost {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation DIPLOMACY_ICONS =
            ResourceLocation.fromNamespaceAndPath("worldbox", "diplomacy_icons");

    /** 每台服务器一份模拟核心。用 IdentityHashMap：服务器对象是唯一身份，不重写 equals。 */
    private static final Map<MinecraftServer, ActiveSim> SIMS = new IdentityHashMap<>();
    private static final Set<MinecraftServer> FAILED_RESTORE = Collections.newSetFromMap(new IdentityHashMap<>());

    private static final class ActiveSim {
        private final SandboxSim sim;
        private HotSettings lastSettings;

        private ActiveSim(SandboxSim sim, HotSettings lastSettings) {
            this.sim = sim;
            this.lastSettings = lastSettings;
        }
    }

    private record CreatureSettings(int rosterCap, int aiPeriodTicks, int respawnPerDay,
                                    boolean raidEnabled, int raidMinDay, int raidIntervalDays) {
        private void applyTo(SandboxSim sim) {
            sim.creatures().configure(rosterCap, aiPeriodTicks, respawnPerDay, raidEnabled, raidMinDay, raidIntervalDays);
        }
    }

    private record HotSettings(int settleMinDistance, int techFoodThreshold, int marchSpeed,
                               boolean autoDisasters, CreatureSettings creatures) {
        private static HotSettings read(MinecraftServer server) {
            // GameTest 保留对自动补种、袭城与自然天灾的隔离，避免干扰用例的精确读数。
            boolean gameTest = server instanceof net.minecraft.gametest.framework.GameTestServer;
            CreatureSettings creatures = new CreatureSettings(settings.creatureRosterCap(),
                    settings.creatureAiPeriodTicks(), gameTest ? 0 : settings.creatureRespawnPerDay(),
                    !gameTest && settings.banditRaidEnabled(), settings.banditRaidMinDay(),
                    settings.banditRaidIntervalDays());
            return new HotSettings(settings.settleMinDistance(), settings.techFoodThreshold(),
                    settings.marchSpeed(), !gameTest && settings.autoDisasters(), creatures);
        }

        private void initialize(MinecraftServer server, SandboxSim sim) {
            sim.setSettleMinDistance(settleMinDistance);
            sim.setTechFoodThreshold(techFoodThreshold);
            sim.setMarchSpeed(marchSpeed);
            sim.setAutoDisasterEnabled(configuredAutoDisasters(server, autoDisasters));
            creatures.applyTo(sim);
        }
    }

    /**
     * 建高度图的端口实现（ADR 0027 第 2 节 far 行）。
     *
     * <p>端口只认 {@code (size, seaLevel)}，世界由实现方自己持有，所以注入的是「按世界造一份
     * 实现」的工厂：具体怎么建图全部落在 far 侧，本类不再 import {@code far}。</p>
     */
    private static Function<ServerLevel, SimTerrainSource> terrainSourceFactory;

    /** 注入建高度图的端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setTerrainSourceFactory(Function<ServerLevel, SimTerrainSource> factory) {
        terrainSourceFactory = factory;
    }

    /**
     * 对局规则的只读投影（ADR 0027 第 2 节 game 行）：规则是热项，界面改完立刻生效，
     * 所以注入的是「按服务器现读」的工厂，具体怎么读由 game 侧定，本类不再 import {@code game}。
     */
    private static Function<MinecraftServer, SimRuleSet> ruleSetFactory;

    /** 注入对局规则端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setRuleSetFactory(Function<MinecraftServer, SimRuleSet> factory) {
        ruleSetFactory = factory;
    }

    /**
     * 沙盘维度键（ADR 0027 第 2 节 sandbox 行）。维度归 {@code SimHost} 持有、不进
     * {@link SimEnvironment} 端口：{@code ResourceKey<Level>} 是 {@code net.minecraft} 类型，
     * 而本类就是 sim 里唯一碰 {@code net.minecraft} 的那个类。值由 {@code WorldBoxMod} 给。
     */
    private static ResourceKey<Level> sandboxDimension;

    /** 沙盘环境端口（棋盘参数 / 种子）：按世界造一份，怎么读由 sandbox 侧定。 */
    private static Function<ServerLevel, SimEnvironment> environmentFactory;

    /** 模拟存档端口：sim 只认一份字节，编解码由 sandbox 侧做。 */
    private static Function<MinecraftServer, SimStore> storeFactory;

    /** 日结算事件端口：sim 回调它执行到点的带条件待办，具体由 advisor 侧做。 */
    private static Function<MinecraftServer, SimEventSink> eventSinkFactory;

    /** 注入沙盘维度键；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setSandboxDimension(ResourceKey<Level> key) {
        sandboxDimension = key;
    }

    /** 注入沙盘环境端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setEnvironmentFactory(Function<ServerLevel, SimEnvironment> factory) {
        environmentFactory = factory;
    }

    /** 注入模拟存档端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setStoreFactory(Function<MinecraftServer, SimStore> factory) {
        storeFactory = factory;
    }

    /**
     * 模拟存档每次落盘后顺带把另一份存档（方块账本）也写下去的钩子（Item 433 S7）。
     *
     * <p>sim 包不能反向 import build，所以由 {@code WorldBoxMod} 注入；没注入时就是「只存模拟」。
     * 这样「模拟每 30 天自动存」和「账本每 1200 tick 存」两个时机统一成同一刻，崩服后两边不会错位。</p>
     */
    private static Consumer<MinecraftServer> ledgerSaveHook;

    /** 旧档的木石只存在建筑账本，首次加载时合并。 */
    private static java.util.function.BiConsumer<MinecraftServer, SimView> importMaterials = (server, sim) -> {};

    public static void setMaterialImporter(java.util.function.BiConsumer<MinecraftServer, SimView> importer) {
        importMaterials = importer;
    }

    private static BiConsumer<ServerLevel, City> growCrops = (level, city) -> {};
    private static java.util.function.ToIntBiFunction<MinecraftServer, Integer> finishedHomes;

    public static void setHousingSurvey(java.util.function.ToIntBiFunction<MinecraftServer, Integer> survey) {
        finishedHomes = survey;
    }

    public static void setCropGrowth(BiConsumer<ServerLevel, City> growth) {
        growCrops = growth;
    }

    /** 注入账本落盘钩子；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setLedgerSaveHook(Consumer<MinecraftServer> hook) {
        ledgerSaveHook = hook;
    }

    private static void syncLedgerSave(MinecraftServer server) {
        Consumer<MinecraftServer> hook = ledgerSaveHook;
        if (hook == null) {
            return;
        }
        try {
            hook.accept(server);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 模拟落盘后同步账本失败（不影响本局）", e);
        }
    }

    /** 注入日结算事件端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setEventSinkFactory(Function<MinecraftServer, SimEventSink> factory) {
        eventSinkFactory = factory;
    }

    /** 根目录配置端口（ADR 0027 第 2 节根目录 Config 行）：{@code Config} 是静态注册表，一份实例就够，真取值时才现读。 */
    private static SimSettings settings;
    private static Consumer<MinecraftServer> settleDistanceChanged = server -> {};

    /** 注入根目录配置端口实现；{@code WorldBoxMod} 在 mod 初始化时调一次。 */
    public static void setSettings(SimSettings impl) {
        settings = impl;
    }

    /** 变更建城间距时刷新客户端已经收到的选点栅格。 */
    public static void setSettleDistanceChanged(Consumer<MinecraftServer> callback) {
        settleDistanceChanged = callback;
    }

    private SimHost() {
    }

    // ---------------------------------------------------------------- 对外入口

    /**
     * 拿这台服务器的模拟核心。沙盘维度不存在（没装数据包 / 没开沙盘）时返回 {@code null}。
     *
     * <p>第一次调用会把世界初始化好（开局部落 + AI 王国），所以 INTEGRATED_SERVER 开档后
     * 第一条 {@code /worldbox sim} 指令就能看到城。</p>
     */
    public static SandboxSim get(MinecraftServer server) {
        if (server == null || hasRestoreFailure(server)) {
            return null;
        }
        SandboxSim sim = peek(server);
        if (sim != null) {
            configureRoundMode(server, sim);
            return sim;
        }
        ServerLevel level = server.getLevel(sandboxDimension);
        if (level == null) {
            return null;
        }
        dropGameTestLeftovers(server);
        HotSettings hot = HotSettings.read(server);
        sim = restoreOrCreate(server, level, hot);
        if (sim != null) SIMS.put(server, new ActiveSim(sim, hot));
        return sim;
    }

    public static boolean hasRestoreFailure(MinecraftServer server) {
        return FAILED_RESTORE.contains(server);
    }

    /** 只看一眼已经建好的模拟核心，不触发初始化（{@code /worldbox info} 用）。 */
    public static SandboxSim peek(MinecraftServer server) {
        ActiveSim active = SIMS.get(server);
        return active == null ? null : active.sim;
    }

    public static void refreshTerrainColumn(ServerLevel level, int x, int z, int topSolid) {
        SandboxSim sim = terrainTarget(level, x, z);
        if (sim != null) sim.refreshTerrainColumn(x, z, topSolid);
    }

    public static void refreshTerrainSurface(ServerLevel level, int x, int z) {
        SandboxSim sim = terrainTarget(level, x, z);
        if (sim != null) sim.refreshTerrainSurface(x, z);
    }

    public static void refreshTerrainAfterRemoval(ServerLevel level, int x, int z, int removedY, int topSolid) {
        SandboxSim sim = terrainTarget(level, x, z);
        if (sim != null) sim.refreshTerrainAfterRemoval(x, z, removedY, topSolid);
    }

    private static SandboxSim terrainTarget(ServerLevel level, int x, int z) {
        if (level == null) return null;
        SandboxSim sim = peek(level.getServer());
        if (sim == null || !(sim.worldProbe() instanceof LevelHazardProbe probe) || probe.level != level) return null;
        probe.invalidateColumn(x, z);
        return sim;
    }

    /** 已经为它清过盘上存档的服务器（GameTest 每轮起一台新服务器，WeakHashMap 不会留垃圾）。 */
    private static final java.util.Set<MinecraftServer> DISK_STATE_DROPPED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * GameTest 的沙盘世界就在 {@code run/world}，跟手动开的世界共用同一份存档。上一轮测试收尾留下的
     * 自动开局（玩家城在最中心 + 几个 AI 城）会被下一轮当成玩家存档恢复出来，于是「512 盘留下的
     * 城心 (256,256)」进了 1024 盘的那轮，{@code city_build_only_touches_sandbox} 在自己要建的位置
     * 撞上「(256,256) 已经有城 #1」。所以测试服务器第一次初始化模拟核心时把盘上的旧存档丢掉，
     * 自动开局和显式空局都在本轮首次保存前完成这次清理。
     *
     * <p>只清第一次：本轮保存后 {@code reset} 再 {@link #get} 仍然走正常恢复路径。</p>
     */
    private static void dropGameTestLeftovers(MinecraftServer server) {
        if (!(server instanceof net.minecraft.gametest.framework.GameTestServer)) {
            return;
        }
        if (DISK_STATE_DROPPED.add(server)) {
            storeFactory.apply(server).clear();
            LOGGER.info("[worldbox] 测试服务器：丢掉盘上的旧模拟存档，这一轮从自动开局起跑");
        }
    }

    /**
     * 有存档就先恢复。没有存档时，正式玩法等待预制选图，开发环境保留自动造城场景。
     */
    private static SandboxSim restoreOrCreate(MinecraftServer server, ServerLevel level, HotSettings hot) {
        try {
            SimStore store = storeFactory.apply(server);
            if (store.hasUnreadableState()) {
                throw new IllegalStateException("模拟主档和副本都无法恢复");
            }
            if (store.hasState()) {
                SimStateRecord state =
                        SimStateRecord.decode(store.load());
                if (GameService.developmentOpening(server) && !GameService.hasPreviousProgress(state)) {
                    LOGGER.info("[worldbox] 开发环境恢复空局，改走自动开局");
                } else {
                    SandboxSim sim = shell(level, hot);
                    sim.restoreState(state);
                    sim.setTechFoodThreshold(hot.techFoodThreshold());
                    if (sim.cities().stream().anyMatch(city -> !city.hasSavedMaterials)) {
                        try {
                            importMaterials.accept(server, sim);
                        } catch (RuntimeException error) {
                            LOGGER.warn("旧建造库存未能导入，保留已恢复城市", error);
                        }
                    }
                    SimEventSink sink = eventSinkFactory.apply(server);
                    try {
                        sink.restoreOrders(sim, state.advisorOrders);
                    } catch (RuntimeException invalid) {
                        sink.reset();
                        LOGGER.warn("[worldbox] 参谋待办损坏，保留城池和行军，跳过待办", invalid);
                    }
                    // 选点进度（谁投过、手动还是三国）不进存档：按恢复出来的局面补一个说得通的会话状态，
                    // 免得重进后棋盘上明明已经有城，客户端还画「左键放下你的部落」的网格。
                    com.yumo233.worldbox.sandbox.SetupSession.get(server)
                            .restoreFromSaved(!state.cities.isEmpty(), sim.speed() > 0);
                    LOGGER.info("[worldbox] 模拟从存档恢复：seed {}，day {}，城 {} 座，军队 {} 支",
                            sim.seed(), sim.day(), sim.cities().size(), sim.armies().size());
                    return sim;
                }
            }
        } catch (RuntimeException e) {
            FAILED_RESTORE.add(server);
            LOGGER.error("[worldbox] 模拟存档恢复失败，已停止本次模拟以保留原存档 data/worldbox_sim.dat", e);
            return null;
        }
        return GameService.developmentOpening(server) ? create(level, hot) : shell(level, hot);
    }

    private static void storeState(MinecraftServer server, SandboxSim sim) {
        SimStateRecord state = sim.currentState();
        try {
            byte[] orders = eventSinkFactory.apply(server).saveOrders(sim);
            if (orders.length > SimStateRecord.MAX_ADVISOR_BYTES) throw new IllegalStateException("参谋待办过大");
            state.advisorOrders = orders;
        } catch (RuntimeException invalid) {
            LOGGER.warn("[worldbox] 参谋待办无法保存，仍保存城池和行军", invalid);
        }
        storeFactory.apply(server).save(state.encode());
    }

    /**
     * 起一个<b>空局</b>：不投玩家部落、不投 AI 王国，直接把模拟换成一无所有的状态。
     * {@code /worldbox setup start} 与 {@code setup three} 用它替换掉自动开局，
     * 否则世界里会多出好几座本来不该存在的城。
     *
     * <p>已经存在模拟核心时也照样换掉（旧的那个连王国一起扔）。
     */
    public static SandboxSim startEmpty(MinecraftServer server) {
        ServerLevel level = server == null || hasRestoreFailure(server) ? null : server.getLevel(sandboxDimension);
        if (level == null) {
            return null;
        }
        dropGameTestLeftovers(server);
        // 换局（或原地清空）之后，上一局的带条件命令一条都不该留着
        eventSinkFactory.apply(server).reset();
        ActiveSim active = SIMS.get(server);
        HotSettings hot = HotSettings.read(server);
        SandboxSim existing = active == null ? null : active.sim;
        int size = environmentFactory.apply(level).size();
        // 地形没变（种子 / 尺寸都一致）就原地 reset：调用方手里拿的那个 SandboxSim 引用
        // 仍然是同一个对象，不会悄悄变成新实例 —— 第一批的 GameTest 就是这么抓着引用读状态的。
        if (existing != null && existing.size() == size && existing.seed() == deriveSeed(level)) {
            existing.resetToEmpty();
            hot.initialize(server, existing);
            configureRoundMode(server, existing);
            active.lastSettings = hot;
            return existing;
        }
        SandboxSim sim = shell(level, hot);
        sim.resetToEmpty();
        SIMS.put(server, new ActiveSim(sim, hot));
        return sim;
    }

    /** 空壳：地形 + 配置就位，但一个王国都没有。{@link #create} 与 {@link #startEmpty} 共用。 */
    private static SandboxSim shell(ServerLevel level, HotSettings hot) {
        SimEnvironment env = environmentFactory.apply(level);
        SandboxSim sim = shellOf(level, deriveSeed(level), env.size(), env.seaLevel(), hot);
        MinecraftServer server = level.getServer();
        sim.setResidentDeathSink(death -> ResidentDeaths.get(server).record(new ResidentDeaths.Death(
                death.residentId(), death.cityId(), death.raceKey(), death.duty().name(),
                death.day(), death.cause().id(), "")));
        configureRoundMode(server, sim);
        return sim;
    }

    private static void configureRoundMode(MinecraftServer server, SandboxSim sim) {
        boolean competitive = GameService.isCompetitiveRound(server);
        sim.setEndingEnabled(competitive);
        sim.setAutonomousRealm(!competitive);
    }

    /** {@link #shell} 的本体：种子与边长由调用方给，其余照样板配置。 */
    private static SandboxSim shellOf(ServerLevel level, long seed, int size, int seaLevel, HotSettings hot) {
        // Item 435：真实世界方块探针（寻路避让 + 日结环境危害共用这一份）。
        SimTerrain terrain = buildTerrain(level, size, seaLevel);
        SimWorldProbe hazardProbe = level == null ? SimWorldProbe.SAFE : new LevelHazardProbe(level, terrain);
        SimWorldProbes.setActive(hazardProbe);
        SandboxSim sim = new SandboxSim(seed, size, terrain, hazardProbe);
        MinecraftServer server = level == null ? null : level.getServer();
        hot.initialize(server, sim);
        sim.setSpeed(0);
        // 结盟读数（a / b / via / day）走 LOGGER：判据从服务端日志抓这一行分辨联盟是怎么成的。
        sim.setAllianceLog(line -> LOGGER.info("{}", line));
        // 备战期天数来自对局规则（GameRules.warPrepDays），模拟核心是纯 Java 读不到，从这里灌进去。
        sim.diplomacy().setWarPrepDays(prepDays(level));
        // AI 能否向玩家王国宣战（item 303）也来自对局规则：默认 true，关掉后 AI 只递结盟信。
        sim.setAiCanDeclareWarOnPlayer(aiWarAllowed(level));
        // 天数上限同理（GameRules.maxGameDays，item 302）：开局先灌一次，热改动下面每次推进前再灌。
        sim.setMaxGameDays(maxGameDays(level));
        if (server instanceof net.minecraft.gametest.framework.GameTestServer) {
            LOGGER.info("[worldbox] GameTest 环境：野兽层自动补种与自动袭城关闭（避免扰动别的用例的精确读数）");
        }
        return sim;
    }

    /** 已加载时返回实际调度状态，首次开局前返回服务端默认值或局内选择。 */
    public static boolean autoDisastersEnabled(MinecraftServer server) {
        SandboxSim sim = peek(server);
        if (sim != null) {
            return sim.autoDisasterEnabled();
        }
        boolean defaultsOn = !(server instanceof net.minecraft.gametest.framework.GameTestServer)
                && settings.autoDisasters();
        return configuredAutoDisasters(server, defaultsOn);
    }

    private static boolean configuredAutoDisasters(MinecraftServer server, boolean configuredDefault) {
        return server == null ? configuredDefault : ruleSetFactory.apply(server).autoDisasters(configuredDefault);
    }

    /** 在服务端主线程只应用真正变化的配置，保留指令和对局规则已经设下的值。 */
    private static void refreshSettings(MinecraftServer server) {
        ActiveSim active = SIMS.get(server);
        HotSettings old = active.lastSettings;
        HotSettings updated = HotSettings.read(server);
        if (updated.equals(old)) {
            return;
        }
        SandboxSim sim = active.sim;
        boolean settleChanged = updated.settleMinDistance() != old.settleMinDistance();
        boolean marchChanged = updated.marchSpeed() != old.marchSpeed();
        boolean defaultsApply = (settleChanged || marchChanged) && GameService.phase(server) == GamePhase.IDLE;
        if (defaultsApply) {
            if (settleChanged) {
                sim.setSettleMinDistance(updated.settleMinDistance());
            }
            if (marchChanged) {
                sim.setMarchSpeed(updated.marchSpeed());
            }
        }
        if (updated.techFoodThreshold() != old.techFoodThreshold()) {
            sim.setTechFoodThreshold(updated.techFoodThreshold());
        }
        if (updated.autoDisasters() != old.autoDisasters()) {
            sim.setAutoDisasterEnabled(configuredAutoDisasters(server, updated.autoDisasters()));
        }
        if (!updated.creatures().equals(old.creatures())) {
            updated.creatures().applyTo(sim);
        }
        active.lastSettings = updated;
        if (defaultsApply && settleChanged) {
            settleDistanceChanged.accept(server);
        }
    }

    /** 对局规则里的备战期天数；没有服务器时退回模拟层默认值（开局前的默认值由端口实现负责）。 */
    private static int prepDays(ServerLevel level) {
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null) {
            return SimRules.WAR_PREP_DAYS_DEFAULT;
        }
        return ruleSetFactory.apply(server).warPrepDays();
    }

    /** 对局规则里的「AI 能否向玩家王国宣战」；没有服务器时退回模拟层默认值（默认 true）。 */
    private static boolean aiWarAllowed(ServerLevel level) {
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null) {
            // 没有服务器（detached sandbox / GameTest）时用模拟层默认值，与 SimHost 构造时一致。
            return true;
        }
        return ruleSetFactory.apply(server).aiCanDeclareWarOnPlayer();
    }

    /**
     * 把 {@code warPrepDays} 的热改动同步进模拟核心。规则是热项（{@code mapLocked=false}），
     * 界面改完就生效，没有「应用」这一步，所以在每次推进前经端口现读一次。
     */
    private static void syncDiplomacyRules(MinecraftServer server, SandboxSim sim) {
        int wanted = ruleSetFactory.apply(server).warPrepDays();
        if (sim.diplomacy().warPrepDays() != wanted) {
            sim.diplomacy().setWarPrepDays(wanted);
        }
        // AI 宣战开关同为热项：每次推进前现读，关掉立即回到 ADR 0020 v1 的硬关。
        boolean allowed = ruleSetFactory.apply(server).aiCanDeclareWarOnPlayer();
        if (sim.aiCanDeclareWarOnPlayer() != allowed) {
            sim.setAiCanDeclareWarOnPlayer(allowed);
        }
        // 天数上限（item 302）也是热项，和备战期同一条现读链路一起同步，避免改了规则要重开世界才生效。
        int maxDays = ruleSetFactory.apply(server).maxGameDays();
        if (sim.maxGameDays() != maxDays) {
            sim.setMaxGameDays(maxDays);
        }
    }

    /** 对局规则里的天数上限（0 = 不限）；没有服务器时退回模拟层默认值（不限）。 */
    private static int maxGameDays(ServerLevel level) {
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null) {
            return SimRules.GAME_DAYS_UNLIMITED;
        }
        return ruleSetFactory.apply(server).maxGameDays();
    }

    /**
     * 把外交层攒下的公告发到全服（原版 WorldBox 用世界日志播报，多人就用全服消息复刻）。
     * 只发没发过的：{@code drainAnnouncements()} 是游标式的，不会重复。
     */
    private static void flushAnnouncements(MinecraftServer server, SandboxSim sim) {
        List<String> lines = sim.diplomacy().drainAnnouncements();
        if (lines.isEmpty()) {
            return;
        }
        for (String line : lines) {
            LOGGER.info("[worldbox] diplo: {}", line);
            if (server != null && server.getPlayerList() != null) {
                server.getPlayerList().broadcastSystemMessage(diplomacyMessage(line), false);
            }
        }
    }

    /** 只给外交公告的已知首标记套位图字体。空根让正文和自选名称使用默认字体。 */
    private static Component diplomacyMessage(String line) {
        int boundary = line.indexOf(' ');
        if (boundary <= 0 || boundary != Character.charCount(line.codePointAt(0))) {
            return Component.literal(line);
        }
        return switch (line.codePointAt(0)) {
            case 0x1F3F7, 0x1F4DC, 0x1F3F3, 0x1F91D, 0x1F5E1,
                    0x1F54A, 0x1F494, 0x2694, 0x1F4B0, 0x1F33E -> Component.empty()
                    .append(Component.literal(line.substring(0, boundary))
                            .withStyle(style -> style.withFont(DIPLOMACY_ICONS)))
                    .append(Component.literal(line.substring(boundary)));
            default -> Component.literal(line);
        };
    }

    /**
     * 立刻把当前模拟状态写进存档（{@code /worldbox save now} 与每个世界存档点都走它）。
     *
     * @return 写下去的城数；没有模拟核心返回 -1
     */
    public static int saveNow(MinecraftServer server) {
        if (GameService.preparingReplacement(server)) return -1;
        SandboxSim sim = get(server);
        if (sim == null) {
            return -1;
        }
        storeState(server, sim);
        syncLedgerSave(server);
        return sim.cities().size();
    }

    /**
     * 只在模拟核心已经加载时落盘（不会顺手 {@link #get} 初始化一份）。
     * 给 CityBuilder 的周期存档点回调用：同一 tick 把模拟和账本对齐写下去。
     */
    public static int saveNowIfLoaded(MinecraftServer server) {
        if (GameService.preparingReplacement(server)) return -1;
        SandboxSim sim = peek(server);
        if (sim == null) {
            return -1;
        }
        try {
            storeState(server, sim);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 模拟存档写入失败（不影响本局）", e);
            return -1;
        }
        syncLedgerSave(server);
        return sim.cities().size();
    }

    /** 首都全部落定后的唯一发布入口。准备期间的普通保存仍只读旧档。 */
    public static boolean publishReplacement(MinecraftServer server) {
        SandboxSim sim = peek(server);
        if (sim == null || !GameService.preparingReplacement(server)) return false;
        try {
            storeState(server, sim);
            return true;
        } catch (RuntimeException e) {
            LOGGER.error("[worldbox] 新局模拟无法发布，保留上一局", e);
            return false;
        }
    }

    /** 当前的存档快照（内存里的那份，不落盘）；没有存档返回 null。 */
    public static SimStateRecord savedState(MinecraftServer server) {
        byte[] data = server == null ? null : storeFactory.apply(server).load();
        return data == null ? null : SimStateRecord.decode(data);
    }

    /** 丢掉存档（{@code setup reset} 用）。 */
    public static void clearSaved(MinecraftServer server) {
        if (server != null && !GameService.preparingReplacement(server)) {
            storeFactory.apply(server).clear();
            FAILED_RESTORE.remove(server);
        }
    }

    /**
     * 给别的线程（网络同步、界面）读的快照。没有沙盘返回 {@code null}。
     * 拿到的是深拷贝，随便读多久都安全。
     */
    public static SimView view(MinecraftServer server) {
        SandboxSim sim = get(server);
        return sim == null ? null : sim.snapshot();
    }

    /** 给指令层下指令的句柄。没有沙盘返回 {@code null}。 */
    public static SimControl control(MinecraftServer server) {
        return get(server);
    }

    /**
     * 立刻推进 {@code days} 天（不管当前是不是暂停）。{@code /worldbox sim tick <n>} 走它。
     *
     * @return 实际推进的天数，遇到时限或竞技结局时提前结束
     */
    public static int advance(MinecraftServer server, int days) {
        SandboxSim sim = get(server);
        if (sim == null) {
            return 0;
        }
        refreshSettings(server);
        syncDiplomacyRules(server, sim);
        return tickDays(server, sim, days);
    }

    /**
     * 跳 {@code days} 天：先同步推最多 {@link #JUMP_IMMEDIATE_DAYS} 天（让玩家立刻看到结果，单测/GameTest
     * 也能在同一条指令里读回 day+1），剩下的塞进模拟核心的跳跃队列，由 {@link #onServerTick} 每 tick
     * 补推 {@link #JUMP_DRAIN_PER_TICK} 天。这样 {@code jump 10y} 也不会把服务端主线程卡住。
     *
     * <p>跳的是模拟日，和当前速度档无关：速度只决定「时间自己流多快」，不改变「跳多远」。</p>
     *
     * @return 这条指令一共要推的天数（含排队部分）
     */
    public static int jump(MinecraftServer server, int days) {
        SandboxSim sim = get(server);
        if (sim == null || days <= 0) {
            return 0;
        }
        int immediate = Math.min(days, JUMP_IMMEDIATE_DAYS);
        refreshSettings(server);
        syncDiplomacyRules(server, sim);
        var state = GameService.state(server);
        boolean alreadyPausedAtLimit = state.timeLimitPauseApplied();
        int advanced = tickDays(server, sim, immediate);
        if (advanced == immediate && days > immediate
                && (alreadyPausedAtLimit || !state.timeLimitPauseApplied())
                && !(server != null && GameService.isCompetitiveRound(server) && finished(sim))) {
            sim.enqueueJumpDays(days - immediate);
            advanced = days;
        }
        autosave(server, sim);
        return advanced;
    }

    /** 同步推 {@code days} 天并把新打的仗抄进日志。 */
    private static int tickDays(MinecraftServer server, SandboxSim sim, int days) {
        if (days <= 0) return 0;
        boolean competitive = server != null && GameService.isCompetitiveRound(server);
        if (server != null && !competitive && GameService.pauseAtTimeLimit(server, sim)) return 0;
        ServerLevel farmLevel = server != null && sim.usesPhysicalFood() ? server.getLevel(sandboxDimension) : null;
        if (server != null) {
            var level = server.getLevel(sandboxDimension);
            var points = level == null ? java.util.List.<SimControl.Point>of()
                    : com.yumo233.worldbox.entity.CreatureEntityService.observationCenters(level);
            double radius = com.yumo233.worldbox.entity.CreatureEntityService.observationRadius();
            sim.creatures().setObservedPoints(points, radius);
        }
        int battlesBefore = sim.battleTotal();
        int elapsed = 0;
        while (elapsed < days) {
            if (competitive && (GameService.phase(server) != GamePhase.RUNNING || finished(sim))) break;
            if (farmLevel != null) {
                for (City city : sim.cities()) {
                    if (sim.relocating(city.id)) continue;
                    if (finishedHomes != null) {
                        sim.life().setCompletedHomes(city.id, finishedHomes.applyAsInt(server, city.id));
                    }
                    growCrops.accept(farmLevel, city);
                }
            }
            sim.tick();
            elapsed++;
            if (competitive && finished(sim)) {
                sim.takeJumpDays(Integer.MAX_VALUE);
                sim.setSpeed(0);
                break;
            }
            tickConditions(server, sim);
            if (server != null && !competitive && GameService.pauseAtTimeLimit(server, sim)) break;
        }
        logNewBattles(sim, battlesBefore);
        flushAnnouncements(server, sim);
        return elapsed;
    }

    private static boolean finished(SandboxSim sim) {
        return sim.ending() != null || sim.polities().isEmpty();
    }

    /**
     * 每个模拟日结算之后检查带条件的待办：到点的执行，城没了 / 易主 / 过期的说明一句。
     *
     * <p>只通知下单的那个玩家；人不在线就只写服务端日志，命令本身也已经出队。</p>
     */
    private static void tickConditions(MinecraftServer server, SandboxSim sim) {
        for (SimNotice notice : eventSinkFactory.apply(server).onDayTick()) {
            LOGGER.info("[worldbox] pending order: {}", notice.message());
            ServerPlayer player = server == null || server.getPlayerList() == null
                    ? null
                    : server.getPlayerList().getPlayer(notice.playerId());
            if (player != null) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(notice.message()));
            }
        }
    }

    /**
     * 把这段时间新打的仗抄进服务端日志（不消费 {@code drainBattles()} 的队列，
     * 那个队列是留给以后界面用的）。
     */
    private static void logNewBattles(SandboxSim sim, int battlesBefore) {
        int added = sim.battleTotal() - battlesBefore;
        if (added <= 0) {
            return;
        }
        List<Battle> history = sim.battleHistory();
        int from = Math.max(0, history.size() - added);
        for (int i = from; i < history.size(); i++) {
            LOGGER.info("[worldbox] sim battle: {}", history.get(i).describe());
        }
    }

    // ---------------------------------------------------------------- 事件

    /** 服务端主线程，每 tick 一次。跳跃余量无条件补推；自动推进只看速度档。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        SandboxSim sim = get(server);
        if (sim == null) {
            return;
        }
        refreshSettings(server);

        // 跳跃余量：暂停时也照推 —— jump 是玩家显式下的指令，不该被暂停吞掉。
        int pending = sim.pendingJumpDays();
        if (pending > 0) {
            int batch = sim.takeJumpDays(JUMP_DRAIN_PER_TICK);
            syncDiplomacyRules(server, sim);
            tickDays(server, sim, batch);
            autosave(server, sim);
        }

        if (sim.speed() == 0) {
            return;
        }
        if (sim.pollAdvance()) {
            syncDiplomacyRules(server, sim);
            tickDays(server, sim, 1);
            autosave(server, sim);
        }
    }

    /** 一条 jump 指令同步推的上限；再多就排队到后续 tick，免得一条指令卡住服务端。 */
    private static final int JUMP_IMMEDIATE_DAYS = 20;

    /** 跳跃余量每 tick 补推几天（1 年 = 20 + 345/8 ≈ 2.2 秒补完，每秒 160 天）。 */
    private static final int JUMP_DRAIN_PER_TICK = 8;

    /** 每隔这么多天往存档里写一次，退出世界时再补一次，防止崩服丢一局。 */
    private static final int AUTOSAVE_EVERY_DAYS = 30;

    private static long lastAutosaveDay = -1L;

    private static void autosave(MinecraftServer server, SandboxSim sim) {
        long day = sim.day();
        if (day - lastAutosaveDay < AUTOSAVE_EVERY_DAYS && day >= lastAutosaveDay) {
            return;
        }
        lastAutosaveDay = day;
        writeState(server, sim);
    }

    private static void writeState(MinecraftServer server, SandboxSim sim) {
        if (GameService.preparingReplacement(server)) return;
        try {
            storeState(server, sim);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 模拟存档写入失败（不影响本局）", e);
            return;
        }
        syncLedgerSave(server);
    }

    /**
     * 世界要保存了：先把模拟状态经存档端口写下去，这样紧随其后的世界存档
     * 会把这一份一起写下去（退出世界前不会丢最后一局）。
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        SandboxSim sim = peek(event.getServer());
        if (sim == null) {
            return;
        }
        writeState(event.getServer(), sim);
        LOGGER.info("[worldbox] 退出前存下模拟状态：day {}，城 {} 座", sim.day(), sim.cities().size());
    }

    /** 服务器停下就把模拟扔掉（下次开档从存档恢复；没存档才重新初始化）。 */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        FAILED_RESTORE.remove(event.getServer());
        ActiveSim removed = SIMS.remove(event.getServer());
        eventSinkFactory.apply(event.getServer()).reset();
        SimWorldProbes.clear();
        lastAutosaveDay = -1L;
        if (removed != null) {
            LOGGER.info("[worldbox] 模拟核心已卸载：day {}，城 {} 座",
                    removed.sim.day(), removed.sim.cities().size());
        }
    }

    /** 测试 / 调试用：忘掉这台服务器的模拟（下一次 {@link #get} 会重新生成开局）。 */
    public static void reset(MinecraftServer server) {
        SIMS.remove(server);
        eventSinkFactory.apply(server).reset();
        SimWorldProbes.clear();
    }

    // ---------------------------------------------------------------- 初始化

    /**
     * 建一个模拟核心并把开局世界放进去。同 seed 同配置 → 同一套开局。
     */
    private static SandboxSim create(ServerLevel level, HotSettings hot) {
        long seed = deriveSeed(level);
        int size = environmentFactory.apply(level).size();

        int settleDistance = hot.settleMinDistance();
        int aiPolities = settings.aiPolities();
        int startPopulation = settings.startPopulation();

        SandboxSim sim = shell(level, hot);

        // 玩家部落：世界中心附近的合法陆地
        int playerPolity = sim.foundPolity("玩家部落", 0xFF4FA3FF);
        sim.setPlayerPolity(playerPolity);
        int[] playerSite = findSite(sim, size / 2, size / 2, -1, -1, 0, size / 4);
        if (playerSite == null) {
            playerSite = new int[]{size / 2, size / 2};
        }
        int playerCity = sim.foundCityForce(playerPolity, playerSite[0], playerSite[1],
                startPopulation, "云起城");
        LOGGER.info("[worldbox] 模拟开局：seed {}，棋盘 {}，玩家城 #{} @{},{}（间距 {} 格，AI 王国 {} 个）",
                seed, size, playerCity, playerSite[0], playerSite[1], settleDistance, aiPolities);

        // 野生 AI 王国
        int placed = spawnWildPolities(sim, seed, aiPolities, startPopulation);
        if (placed < aiPolities) {
            LOGGER.warn("[worldbox] 只放下了 {} 个 AI 王国（配置要求 {}），棋盘可能太小或水太多",
                    placed, aiPolities);
        }
        return sim;
    }

    /**
     * 在棋盘上撒 {@code count} 个野生 AI 王国（每国一座城，离所有已有城至少
     * {@link SandboxSim#settleMinDistance()} 格）。开局那一批和「选完点开跑时按规则补的那批」
     * 用的是同一段逻辑，所以两边的判定完全一致。
     *
     * @param seed            用来派生国名，同种子同国名
     * @param startPopulation 新城人口
     * @return 实际放下的王国数（地方不够会小于 {@code count}）
     */
    public static int spawnWildPolities(SimControl sim, long seed, int count, int startPopulation) {
        if (sim == null || count <= 0) {
            return 0;
        }
        int size = sim.size();
        int settleDistance = sim.settleMinDistance();
        int placed = 0;
        int step = Math.max(settleDistance, 16);
        for (int ring = 1; ring <= size / step + 1 && placed < count; ring++) {
            for (int i = 0; i < AI_RING_DIRECTIONS && placed < count; i++) {
                double angle = Math.PI * 2.0d * i / AI_RING_DIRECTIONS;
                int cx = (int) Math.round(size / 2.0d + Math.cos(angle) * ring * step);
                int cz = (int) Math.round(size / 2.0d + Math.sin(angle) * ring * step);
                int[] site = findSite(sim, cx, cz, -1, -1, settleDistance, step);
                if (site == null) {
                    continue;
                }
                int polity = sim.foundPolity(SimRules.polityName(seed, placed + 1),
                        AI_COLORS[placed % AI_COLORS.length]);
                // 种族只影响名牌头像，不参与模拟（工单 §4）
                sim.polity(polity).race = AI_RACES[placed % AI_RACES.length];
                int cityId = sim.foundCityForce(polity, site[0], site[1], startPopulation, null);
                LOGGER.info("[worldbox] AI 王国 #{}（{}）城 #{} @{},{}",
                        polity, sim.polity(polity).name, cityId, site[0], site[1]);
                placed++;
            }
        }
        return placed;
    }

    /**
     * AI 王国旗色，按顺序取。正本在 {@link PolityPalette#COLORS}——玩家新建王国读的是同一份，
     * 不再各抄一份（抄本会漂，Item 166 之前两边都留着看不清的绿）。
     *
     * <p>工单 Item 166 P3/P4：原第 2 槽的 {@code #59C36A} 换成青绿 {@code #00A693}，
     * 原第 7 槽的 {@code #8FD34A} 删掉 —— 这两个绿和草地底色的 dE76 分别只有 10.9 / 11.0，
     * 同局撞在一起分不出谁是谁；青绿在草地/沙滩/雪地/森林四种底色上的最小 dE76 是 20.3。
     * 保留第 2 槽（不是第 7 槽）的理由：它同时被 {@code SetupService.THREE_COLORS} 引用，
     * 换值不换位置，既有的三国场景与存档槽位不变。</p>
     */
    static final int[] AI_COLORS = PolityPalette.COLORS;

    private static final int AI_RING_DIRECTIONS = 12;

/** 开局 AI 王国按顺序轮流用的种族（只影响名牌头像，不参与模拟）。 */
    private static final String[] AI_RACES = {
            Polity.RACE_HUMAN, "zombie", "skeleton", "pillager"
    };

    /**
     * 世界 seed 派生的模拟种子。所有随机都从它往下派生，保证同存档同开局。
     * {@code /worldbox setup three} 省略 seed 参数时用的也是这个值。
     */
    public static long deriveSeed(ServerLevel level) {
        // 地形种子经端口取（sandbox 实现里就是 SandboxChunkGenerator#effectiveSeed）：
        // 开过对局就是本局种子，没开过就是服务器世界种子。
        // 再混一个常量派生出模拟种子，这样「重建一局」连 AI 国名/国色那套也跟着换。
        return SimRules.mix(environmentFactory.apply(level).seed(), 0x57424D32L, 0, 0);
    }

    /** 取这台服务器沙盘世界派生的模拟种子；没有沙盘返回 0。 */
    public static long seedOf(MinecraftServer server) {
        ServerLevel level = server == null ? null : server.getLevel(sandboxDimension);
        return level == null ? 0L : deriveSeed(level);
    }

    /**
     * 按指定边长造一台<b>不挂进 {@link #SIMS}</b>的模拟核心，配置与 {@link #shell} 完全一致。
     *
     * <p>给「自己钉世界尺寸」的用例用：沙盘边长可配（{@code sandbox.size}），而靠最远点采样撒落点
     * 的用例在换尺寸后会假红，钉死边长才可复现。地形、行军速度、备战期、野兽层都走同一套实际配置，
     * 否则量到的节奏不是玩家真正会遇到的那个。</p>
     */
    public static SandboxSim detachedSandbox(ServerLevel level, long seed, int size, int seaLevel) {
        MinecraftServer server = level == null ? null : level.getServer();
        return shellOf(level, seed, size, seaLevel, HotSettings.read(server));
    }

    /** 纯模拟层沙盘（指定地形），供 GameTest 与工具直接构造，不依赖世界实例。 */
    public static SimControl detachedSandbox(long seed, int size, SimTerrain terrain) {
        return new SandboxSim(seed, size, terrain);
    }

    /** 纯模拟层沙盘（带环境探针），供规则断言与寻路用例直接构造，不碰全局服务端世界。 */
    public static SimControl detachedSandbox(long seed, int size, SimTerrain terrain,
                                             SimWorldProbe hazardProbe) {
        return new SandboxSim(seed, size, terrain, hazardProbe);
    }

    /** 供隔离模拟读取真实区块和给定的远景地形。 */
    public static SimWorldProbe worldProbeFor(ServerLevel level, SimTerrain terrain) {
        return new LevelHazardProbe(level, terrain);
    }

    /**
     * 造一个「自己钉世界尺寸」的独立模拟核心，走公开面 {@link SimControl}。
     * 给 GameTest 用：不经 {@code SimHost.get}/注册表，用自造地形，方便在用例里钉死边长。
     *
     * @param seed 世界种子
     * @param size 沙盘边长（格）
     * @return 活的模拟核心句柄（只在调用线程用）
     */
    public static SimControl detachedSandbox(long seed, int size) {
        return new SandboxSim(seed, size);
    }

    /**
     * 造一个落城中心点值对象，走公开面，供 {@code SimControl.activeResidentSpots} 传点。
     */
    public static SandboxSim.Spot spot(double x, double z) {
        return new SandboxSim.Spot(x, z);
    }

    /**
     * 把高度图包成 {@link SimTerrain}。高度图生成失败（比如自定义生成器没密度函数）就退回到
     * 「到处都能建」，宁可粗糙也别让模拟核心起不来。
     */
    private static SimTerrain buildTerrain(ServerLevel level, int size, int seaLevel) {
        try {
            long start = System.nanoTime();
            SimHeightmap map = terrainSourceFactory.apply(level).buildHeightmap(size, seaLevel);
            long millis = (System.nanoTime() - start) / 1_000_000L;
            LOGGER.info("[worldbox] 模拟地形就绪：{}×{} 高度图，耗时 {} ms", size, size, millis);
            return level == null ? new HeightmapTerrain(map) : TerrainPatchSavedData.get(level).bind(map);
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] 高度图生成失败，模拟核心退回「全陆地」地形", t);
            return SimTerrain.allLand();
        }
    }

    /**
     * 在 (cx,cz) 附近螺旋找一个可建城的点。
     *
     * @param excludeX     要躲开的城 x，-1 表示不躲
     * @param excludeZ     同上
     * @param minDistance  与所有已有城的最小距离，0 表示不检查
     * @param maxRadius    搜索半径上限
     * @return {@code {x, z}}，找不到返回 {@code null}
     */
    private static int[] findSite(SimControl sim, int cx, int cz, int excludeX, int excludeZ,
                                  int minDistance, int maxRadius) {
        List<int[]> ring = new ArrayList<>();
        for (int r = 0; r <= maxRadius; r += Math.max(1, maxRadius / 24)) {
            int steps = Math.max(1, (int) (2 * Math.PI * r / 4.0d));
            for (int i = 0; i < steps; i++) {
                double angle = Math.PI * 2.0d * i / steps;
                int x = cx + (int) Math.round(Math.cos(angle) * r);
                int z = cz + (int) Math.round(Math.sin(angle) * r);
                ring.add(new int[]{x, z});
            }
        }
        for (int[] p : ring) {
            int x = p[0];
            int z = p[1];
            if (x < 2 || z < 2 || x >= sim.size() - 2 || z >= sim.size() - 2) {
                continue;
            }
            if (excludeX >= 0 && x == excludeX && z == excludeZ) {
                continue;
            }
            if (minDistance > 0 && tooClose(sim, x, z, minDistance)) {
                continue;
            }
            if (!sim.isSettleable(x, z)) {
                continue;
            }
            return new int[]{x, z};
        }
        return null;
    }

    private static boolean tooClose(SimControl sim, int x, int z, int minDistance) {
        long minSq = (long) minDistance * minDistance;
        for (City city : sim.cities()) {
            long dx = city.x - x;
            long dz = city.z - z;
            if (dx * dx + dz * dz < minSq) {
                return true;
            }
        }
        return false;
    }
    /**
     * Item 435：真实服务端维度的方块探针。只看这一列地表上下有限格，
     * 优先级 岩浆 > 火 > 深水（≥2 格水才算溺水危险，浅水照常可通行）。
     */
    private static final class LevelHazardProbe implements SimWorldProbe {
        private final ServerLevel level;
        private final SimTerrain terrain;
        private final Map<Long, SimHazardRules.Kind> hazardCache = new HashMap<>();
        private final java.util.Set<Long> hearthOnly = new java.util.HashSet<>();
        private final Map<Long, Integer> surfaceCache = new HashMap<>();
        private long cachedTick = Long.MIN_VALUE;

        LevelHazardProbe(ServerLevel level, SimTerrain terrain) {
            this.level = level;
            this.terrain = terrain;
        }

        private LevelChunk loadedChunk(int x, int z) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            return chunk != null && chunk.getPersistedStatus() == ChunkStatus.FULL ? chunk : null;
        }

        @Override
        public double contactFeet(int x, int z) {
            LevelChunk chunk = loadedChunk(x, z);
            return chunk == null ? terrain.surfaceFeet(x, z)
                    : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1.0;
        }

        @Override
        public boolean clearContactLine(double x, double y, double z, double targetX, double targetY, double targetZ) {
            Vec3 from = new Vec3(x, y, z);
            Vec3 to = new Vec3(targetX, targetY, targetZ);
            return BlockGetter.traverseBlocks(from, to, this, (probe, at) -> {
                LevelChunk chunk = probe.loadedChunk(at.getX(), at.getZ());
                if (chunk != null) {
                    var shape = chunk.getBlockState(at).getCollisionShape(chunk, at);
                    return shape.clip(from, to, at) == null ? null : Boolean.FALSE;
                }
                // 未加载时使用生成地形和已保存的地表变更。缺少可靠地表时阻断接触。
                double feet = probe.terrain.surfaceFeet(at.getX(), at.getZ());
                if (!Double.isFinite(feet)) return Boolean.FALSE;
                if (at.getY() >= feet) return null;
                return Shapes.block().clip(from, to, at) == null ? null : Boolean.FALSE;
            }, probe -> Boolean.TRUE);
        }

        private static long columnKey(int x, int z) {
            return ((long) x << 32) ^ (z & 0xffffffffL);
        }

        private void invalidateColumn(int x, int z) {
            long key = columnKey(x, z);
            this.hazardCache.remove(key);
            this.hearthOnly.remove(key);
            this.surfaceCache.remove(key);
        }

        /** 同一游戏刻里所有寻路 / 日结共用一份探测结果，避免 512/1024 GameTest 被逐格扫方块拖超时。 */
        private void beginTick() {
            long now = this.level.getGameTime();
            if (now != this.cachedTick) {
                this.cachedTick = now;
                this.hazardCache.clear();
                this.hearthOnly.clear();
                this.surfaceCache.clear();
            }
        }

        @Override
        public SimHazardRules.Kind settlementHazardAt(int x, int z) {
            var kind = hazardAt(x, z);
            return kind == SimHazardRules.Kind.FIRE && hearthOnly.contains(columnKey(x, z))
                    ? SimHazardRules.Kind.SAFE : kind;
        }

        @Override
        public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
            this.beginTick();
            long key = columnKey(blockX, blockZ);
            SimHazardRules.Kind cached = this.hazardCache.get(key);
            if (cached != null) {
                return cached;
            }
            // 只碰已经在内存里、已升到 FULL 的区块：hasChunk 对正在加载的区块也可能为真，
            // 这时 getHeight/getBlockState 会在主线程同步等待区块生成，反过来把服务器线程卡死。
            // getChunkNow 非阻塞，拿不到就当无危害，等人走进已加载区再算。
            LevelChunk chunk = this.level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
            if (chunk == null || chunk.getPersistedStatus() != ChunkStatus.FULL) {
                this.hazardCache.put(key, SimHazardRules.Kind.SAFE);
                return SimHazardRules.Kind.SAFE;
            }
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            // 只扫地表附近几格：够判岩浆 / 火 / 深水，又别让寻路每次探测拖死主线程。
            int from = Math.min(this.level.getMaxBuildHeight() - 1, top + 2);
            int to = Math.max(this.level.getMinBuildHeight(), top - 4);
            boolean fire = false;
            boolean hearth = false;
            int water = 0;
            for (int y = from; y >= to; y--) {
                BlockState state = chunk.getBlockState(new BlockPos(blockX, y, blockZ));
                if (state.is(Blocks.LAVA)) {
                    this.hazardCache.put(key, SimHazardRules.Kind.LAVA);
                    return SimHazardRules.Kind.LAVA;
                }
                if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)) {
                    fire = true;
                } else if (y == top && CampfireBlock.isLitCampfire(state)) {
                    hearth = true;
                } else if (state.is(Blocks.WATER)) {
                    water++;
                }
            }
            if (fire || hearth) {
                if (!fire) hearthOnly.add(key);
                this.hazardCache.put(key, SimHazardRules.Kind.FIRE);
                return SimHazardRules.Kind.FIRE;
            }
            if (water >= 2) {
                this.hazardCache.put(key, SimHazardRules.Kind.WATER);
                return SimHazardRules.Kind.WATER;
            }
            this.hazardCache.put(key, SimHazardRules.Kind.SAFE);
            return SimHazardRules.Kind.SAFE;
        }

        @Override
        public int surfaceY(int blockX, int blockZ) {
            this.beginTick();
            long key = columnKey(blockX, blockZ);
            Integer cached = this.surfaceCache.get(key);
            if (cached != null) {
                return cached;
            }
            // 同 hazardAt：只用非阻塞的 getChunkNow 拿已升到 FULL 的区块，避免主线程同步等生成。
            LevelChunk chunk = this.level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
            if (chunk == null || chunk.getPersistedStatus() != ChunkStatus.FULL) {
                // 未加载区块返回 0，和正常地表形成落差，寻路不会往未加载区钻。
                this.surfaceCache.put(key, 0);
                return 0;
            }
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ) - 1;
            this.surfaceCache.put(key, y);
            return y;
        }
    }
}
