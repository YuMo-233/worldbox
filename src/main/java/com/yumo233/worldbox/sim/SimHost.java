package com.yumo233.worldbox.sim;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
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

    /** 每台服务器一份模拟核心。用 IdentityHashMap：服务器对象是唯一身份，不重写 equals。 */
    private static final Map<MinecraftServer, SandboxSim> SIMS = new IdentityHashMap<>();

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
        if (server == null) {
            return null;
        }
        SandboxSim sim = SIMS.get(server);
        if (sim != null) {
            return sim;
        }
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level == null) {
            return null;
        }
        sim = create(server, level);
        SIMS.put(server, sim);
        return sim;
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
     * @return 实际推进了几天（= 参数）
     */
    public static int advance(MinecraftServer server, int days) {
        SandboxSim sim = get(server);
        if (sim == null) {
            return 0;
        }
        int battlesBefore = sim.battleTotal();
        for (int i = 0; i < days; i++) {
            sim.tick();
        }
        logNewBattles(sim, battlesBefore);
        return days;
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

    /** 服务端主线程，每 tick 一次。只有速度不是 0 才自动推进。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        SandboxSim sim = get(event.getServer());
        if (sim == null) {
            return;
        }
        if (sim.speed() == 0) {
            return;
        }
        if (sim.pollAdvance()) {
            int battlesBefore = sim.battleTotal();
            sim.tick();
            logNewBattles(sim, battlesBefore);
        }
    }

    /** 服务器停下就把模拟扔掉（下次开档重新初始化，seed 一样结果一样）。 */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SandboxSim removed = SIMS.remove(event.getServer());
        if (removed != null) {
            LOGGER.info("[worldbox] 模拟核心已卸载：day {}，城 {} 座",
                    removed.day(), removed.cities().size());
        }
    }

    /** 测试 / 调试用：忘掉这台服务器的模拟（下一次 {@link #get} 会重新生成开局）。 */
    public static void reset(MinecraftServer server) {
        SIMS.remove(server);
    }

    // ---------------------------------------------------------------- 初始化

    /**
     * 建一个模拟核心并把开局世界放进去。同 seed 同配置 → 同一套开局。
     */
    private static SandboxSim create(MinecraftServer server, ServerLevel level) {
        long seed = deriveSeed(level);
        SandboxParams params = SandboxParams.get();
        int size = params.size();
        int seaLevel = params.seaLevel();

        int settleDistance = Config.SIM_SETTLE_MIN_DISTANCE.getAsInt();
        int aiPolities = Config.SIM_AI_POLITIES.getAsInt();
        int startPopulation = Config.SIM_START_POPULATION.getAsInt();
        int techThreshold = Config.SIM_TECH_FOOD_THRESHOLD.getAsInt();
        int marchSpeed = Config.SIM_MARCH_SPEED.getAsInt();

        SimTerrain terrain = buildTerrain(level, size, seaLevel);

        SandboxSim sim = new SandboxSim(seed, size, terrain);
        sim.setSettleMinDistance(settleDistance);
        sim.setTechFoodThreshold(techThreshold);
        sim.setMarchSpeed(marchSpeed);
        sim.setSpeed(0);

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

        // 野生 AI 王国：每国一座城，与已有城至少隔 settleDistance
        int placed = 0;
        int step = Math.max(settleDistance, 16);
        for (int ring = 1; ring <= size / step + 1 && placed < aiPolities; ring++) {
            for (int i = 0; i < AI_RING_DIRECTIONS && placed < aiPolities; i++) {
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
                LOGGER.info("[worldbox] 开局 AI 王国 #{}（{}）城 #{} @{},{}",
                        polity, sim.polity(polity).name, cityId, site[0], site[1]);
                placed++;
            }
        }
        if (placed < aiPolities) {
            LOGGER.warn("[worldbox] 只放下了 {} 个 AI 王国（配置要求 {}），棋盘可能太小或水太多",
                    placed, aiPolities);
        }
        return sim;
    }

    /** AI 王国旗色，按顺序取。 */
    private static final int[] AI_COLORS = {
            0xFFFF6B4A, 0xFF59C36A, 0xFFB06BFF, 0xFFFFC94A,
            0xFF4AD9E0, 0xFFE04A8F, 0xFF8FD34A, 0xFFB0B0B0
    };

    private static final int AI_RING_DIRECTIONS = 12;

    /** 开局 AI 王国按顺序轮流用的种族（只影响名牌头像，不参与模拟）。 */
    private static final String[] AI_RACES = {
            Polity.RACE_HUMAN, "zombie", "skeleton", "pillager"
    };

    /** 世界 seed：优先用世界自己的，亏了就用 0。所有派生都基于它，保证同存档同开局。 */
    private static long deriveSeed(ServerLevel level) {
        return SimRules.mix(level.getSeed(), 0x57424D32L, 0, 0);
    }

    /**
     * 把高度图包成 {@link SimTerrain}。高度图生成失败（比如自定义生成器没密度函数）就退回到
     * 「到处都能建」，宁可粗糙也别让模拟核心起不来。
     */
    private static SimTerrain buildTerrain(ServerLevel level, int size, int seaLevel) {
        try {
            long start = System.nanoTime();
            SandboxHeightmap map = SandboxHeightmapFactory.build(level, size, seaLevel);
            long millis = (System.nanoTime() - start) / 1_000_000L;
            LOGGER.info("[worldbox] 模拟地形就绪：{}×{} 高度图，耗时 {} ms", size, size, millis);
            return new HeightmapTerrain(map);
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
    private static int[] findSite(SandboxSim sim, int cx, int cz, int excludeX, int excludeZ,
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

    private static boolean tooClose(SandboxSim sim, int x, int z, int minDistance) {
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

    /** 基于沙盘高度图的地形：水面不能建城、坡度 &lt; 3 才能建，陆地肥力恒 1.0。 */
    static final class HeightmapTerrain implements SimTerrain {

        private final SandboxHeightmap map;

        HeightmapTerrain(SandboxHeightmap map) {
            this.map = map;
        }

        @Override
        public boolean isSettleable(int x, int z) {
            int size = map.size();
            if (x < 0 || z < 0 || x >= size || z >= size) {
                return false;
            }
            int height = map.topSolidAt(x, z);
            if (height < map.seaLevel()) {
                return false; // 水列
            }
            // 坡度：四邻高度差必须都 < 3 格
            int maxStep = SimRules.MAX_SLOPE_STEP;
            if (x + 1 < size && Math.abs(map.topSolidAt(x + 1, z) - height) >= maxStep) {
                return false;
            }
            if (x - 1 >= 0 && Math.abs(map.topSolidAt(x - 1, z) - height) >= maxStep) {
                return false;
            }
            if (z + 1 < size && Math.abs(map.topSolidAt(x, z + 1) - height) >= maxStep) {
                return false;
            }
            return z - 1 < 0 || Math.abs(map.topSolidAt(x, z - 1) - height) < maxStep;
        }

        @Override
        public double foodYield(int x, int z) {
            // v0：陆地肥力固定 1.0（水上不会有城，也不会来问）
            return 1.0d;
        }
    }
}
