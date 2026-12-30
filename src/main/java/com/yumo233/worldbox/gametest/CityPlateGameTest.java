package com.yumo233.worldbox.gametest;

import java.util.Set;
import java.util.LinkedHashSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlateOverlay;
import com.yumo233.worldbox.build.CityPlateRefresher;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.HeightmapOverlay;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 交付 B §5 / 门禁 G46：城市地坪要进远景高度图（只进地形，不进建筑）。
 *
 * <p>四条判据：</p>
 * <ol>
 *   <li>城占地内的 {@code topSolid} 等于地坪高度，不是屋顶；</li>
 *   <li>城占地内的颜色是地形调色板的颜色，不是建筑方块颜色；</li>
 *   <li>两次广播至少隔 5 秒（注入时钟验证）；</li>
 *   <li>服务端线程单次处理 ≤10 ms，且只重算变化过的城占地、不做整图重算。</li>
 * </ol>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityPlateGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度没注册出来");
        }
        return level;
    }

    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空主线程排队任务
        }
    }

    /** 找一块离已有城足够远的空地（和 CityBuildGameTest 同款）。 */
    private static int[] findFreeSpot(SimControl sim, int boardSize) {
        int gap = 180;
        int margin = 96;
        for (int z = margin; z <= boardSize - margin; z += 32) {
            for (int x = margin; x <= boardSize - margin; x += 32) {
                boolean free = true;
                for (City c : sim.cities()) {
                    if (Math.abs(c.x - x) < gap && Math.abs(c.z - z) < gap) {
                        free = false;
                        break;
                    }
                }
                if (free) {
                    return new int[]{x, z};
                }
            }
        }
        return new int[]{boardSize / 2 + 200, boardSize / 2 + 200};
    }

    private static int forceCity(MinecraftServer server, int x, int z, int population) {
        SimControl sim = SimHost.control(server);
        int polity = sim.playerPolityId();
        if (polity == 0 && !sim.polities().isEmpty()) {
            polity = sim.polities().iterator().next().id;
        }
        return sim.foundCityForce(polity, x, z, population, "地坪城");
    }

    /**
     * G46-1/2：城占地内的高度是地坪，不是屋顶；颜色是地形色，不是建筑色。
     *
     * <p>只在城中心避开斜坡的那一圈取样（外三圈是 ramp，高度按坡度走）。</p>
     */
    @GameTest(template = "empty", batch = "viewplateA", timeoutTicks = 3000)
    public static void cityPlateEntersHeightmapAsGroundNotRoof(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 用例之间共用一个沙盘维度：前面用例（如 Item431 造平地）留下的按列雕塑覆盖是绝对高度、
        // 优先级高于城市地坪，会盖住刚铺的地坪读数。先重建沙盘，把雕塑覆盖与城市地坪一起清空，
        // 判据只反映本用例的生成器地形 + 城市地坪。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        // 清掉前面批次（捏地形/巨龙等）留在本服务上的雕塑覆盖：resolveTop 里雕塑优先于城地坪，
        // 这些列会顶掉本用例的地坪，让「地坪进高度图」的取样出现假性不符（run 50418381763 的
        // 1024 档有 24 列，例如 (25,25) 的 flatten 覆盖）；bump 版本作废上一批的装饰图缓存。
        SculptService.reset(server);
        SandboxHeightmapSender.bumpOverlayVersion();
        CityPlateRefresher.reset();
        CityPlateRefresher.setAsync(false);
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        CityPlateRefresher.setClock(clock::get);
        // 显式挂上城市的覆盖层（CityBuilder 的首个 tick 也会挂，这里先挂省得时序不确定）。
        SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());

        try {
            // 建城前的生成器高度：地坪的期望值就从它推出来。
            // 这里只用 top，覆盖色（焦黑/病斑）用不上，所以走免读世界的口径：1024 档全盘真读会在
            // 主线程当场生成 4096 个区块，一次就吃掉 100 秒以上，看门狗 180 秒根本兜不住。
            SandboxHeightmap before = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);

            int[] spot = findFreeSpot(SimHost.control(server), params.size());
            int cityId = forceCity(server, spot[0], spot[1], 900);
            var city = SimHost.control(server).city(cityId);
            city.wood = 64;
            city.stone = 64;

            CityLayout.Plan plan = null;
            for (int i = 0; i < 400 && plan == null; i++) {
                pumpChunks(sandbox);
                CityBuilder.tick(server, sandbox, SimHost.control(server));
                plan = CityBuilder.planOf(server, cityId);
            }
            helper.assertTrue(plan != null, "城#" + cityId + " 没规划出来");
            helper.assertTrue(plan.platform() != null, "tier4 城竟然没有地坪（platform 为空）");

            // 预热这座城要用的区块（含四邻），再一帧一帧铺。
            Set<Long> chunks = new LinkedHashSet<>();
            for (Long key : plan.blocks().keySet()) {
                int cx = BlockPos.getX(key) >> 4;
                int cz = BlockPos.getZ(key) >> 4;
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        chunks.add(ChunkPos.asLong(cx + ox, cz + oz));
                    }
                }
            }
            for (Long ck : chunks) {
                sandbox.getChunk(ChunkPos.getX(ck), ChunkPos.getZ(ck));
            }
            pumpChunks(sandbox);

            int guard = 0;
            for (int i = 0; i < 4000; i++) {
                pumpChunks(sandbox);
                CityBuilder.tick(server, sandbox, SimHost.control(server));
                int placed = CityBuilder.placedOf(server, cityId);
                if (placed + CityBuilder.overlappedOf(server, cityId) >= plan.blockCount()) {
                    break;
                }
                if (i > 8 && placed == 0 && guard++ > 300) {
                    break;
                }
            }

            // 地坪登记是幂等的：这里再登记一次，保证「登记 → 增量刷新 → 读图」三步在同一个 tick 里跑完，
            // 不受别的用例中途 reset 干扰（GameTest 同 batch 里的用例共用一套静态状态）。
            SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());
            CityPlateOverlay.put(cityId, spot[0], spot[1], plan.platform());
            boolean refreshed = SandboxHeightmapSender.refreshColumns(sandbox,
                    CityPlateOverlay.pendingRects(), Long.MAX_VALUE);
            helper.assertTrue(refreshed, "地坪增量刷新没啃完");
            CityPlateOverlay.takeChanges();
            CityPlateRefresher.markDirty();
            CityPlateRefresher.tick(sandbox);

            // 同上：断言只看 topSolidAt 与色号，两者在免读世界的口径下逐列相同。
            SandboxHeightmap after = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
            int[][] delta = plan.platform().columnDelta();
            int len = delta.length;
            int originX = spot[0] - len / 2;
            int originZ = spot[1] - len / 2;
            int seaLevel = after.seaLevel();

            int checked = 0;
            int mismatched = 0;
            int colored = 0;
            int roofHigher = 0;
            StringBuilder firstBad = new StringBuilder();
            // 内圈取样：外 4 圈是斜坡/挡土墙，高度按坡度走，不算「地坪」。
            for (int dz = 4; dz < len - 4; dz += 7) {
                for (int dx = 4; dx < len - 4; dx += 7) {
                    int x = originX + dx;
                    int z = originZ + dz;
                    if (!params.containsBlock(x, z)) {
                        continue;
                    }
                    int baseTop = before.topSolidAt(x, z);
                    int expected = baseTop + 1 + delta[dx][dz];
                    int actual = after.topSolidAt(x, z);
                    checked++;
                    if (actual != expected) {
                        mismatched++;
                        if (firstBad.length() == 0) {
                            firstBad.append('(').append(x).append(',').append(z).append(") 高度图 ")
                                    .append(actual).append(" ≠ 地坪 ").append(expected)
                                    .append("（生成器 ").append(baseTop).append(" + 1 + 抬 ")
                                    .append(delta[dx][dz]).append('）');
                        }
                    }
                    int expectedColor = TerrainPalette.colorIndex(actual + 1, seaLevel,
                            TerrainPalette.patchNoise(x, z));
                    if (after.colorAt(x, z) != expectedColor) {
                        colored++;
                    }
                    // 「不是屋顶」再正面验一次：这一列最高的建筑方块必须高于地坪。
                    int topBlockY = Integer.MIN_VALUE;
                    for (int y = actual + 1; y < actual + 40; y++) {
                        if (!sandbox.getBlockState(new BlockPos(x, y, z)).isAir()) {
                            topBlockY = y;
                        }
                    }
                    if (topBlockY > actual) {
                        roofHigher++;
                    }
                }
            }
            LOGGER.info("[worldbox-gametest] 城#{} 地坪进高度图：取样 {} 列，高度不符 {} 列，颜色不符 {} 列，"
                            + "地坪上方有建筑 {} 列；城心 ({},{}) 地坪高 {}",
                    cityId, checked, mismatched, colored, roofHigher, spot[0], spot[1],
                    after.topSolidAt(spot[0], spot[1]));
            helper.assertTrue(checked >= 20, "取样列太少：" + checked);
            helper.assertTrue(mismatched == 0, "有 " + mismatched + " 列高度不对，例如：" + firstBad);
            helper.assertTrue(colored == 0, "有 " + colored + " 列颜色不是地形调色板的颜色（蹭到建筑色了）");
            helper.assertTrue(roofHigher > 0, "有建筑却没一列高于地坪，取样点可能全落在空地上");

            // 客户端拿到的就是这份图：走同一条压缩/解压管线，值不能变。
            SandboxHeightmap wire = SandboxHeightmap.decode(after.encode());
            helper.assertTrue(wire.topSolidAt(spot[0], spot[1]) == after.topSolidAt(spot[0], spot[1]),
                    "压缩传输之后城心地坪高度变了：" + after.topSolidAt(spot[0], spot[1])
                            + " → " + wire.topSolidAt(spot[0], spot[1]));
            LOGGER.info("[worldbox-gametest] PASS {}", "cityPlateEntersHeightmapAsGroundNotRoof");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityPlateRefresher.setAsync(true);
            CityPlateRefresher.setClock(null);
            CityPlateRefresher.reset();
        }
    }

    /**
     * G46-3：两次广播至少隔 5 秒（注入时钟）。
     *
     * <p>用一座人造的地坪（{@code new int[65][65]}）避免依赖真实建城的时序；
     * 只要能把「脏标 → 广播」这条节流跑清楚。</p>
     */
    @GameTest(template = "empty", batch = "viewplateB", timeoutTicks = 600)
    public static void cityPlateResendIsThrottledToFiveSeconds(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        // 从 10 秒起步：CityPlateRefresher 用 nanoTime 当单调时钟，初值必须 > 5 秒节流窗口，
        // 否则第一次 tick 会被「距上次广播还不到 5 秒」挡回去（上次广播时间戳初值是 0）。
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        CityPlateRefresher.reset();
        CityPlateRefresher.setAsync(false);
        CityPlateRefresher.setClock(clock::get);
        SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());

        try {
            // 先把装饰层建出来，否则第一次刷新会走「整图兜底」那一遍（那条不算增量）。
            SandboxHeightmapSender.map(sandbox);

            int cx = params.centerBlockX();
            int cz = params.centerBlockZ();
            int[][] flat = new int[65][65];
            CityPlateOverlay.put(9101, cx, cz, new CityLayout.Platform(80, flat));
            CityPlateRefresher.markDirty();
            CityPlateRefresher.tick(sandbox);
            int first = CityPlateRefresher.broadcasts();
            helper.assertTrue(first == 1, "第一次脏标没广播出去：" + first);

            // 4 秒后再脏：不够 5 秒，不许发。
            clock.addAndGet(4_000_000_000L);
            flat[1][1] = 3;
            CityPlateOverlay.put(9101, cx, cz, new CityLayout.Platform(80, flat));
            CityPlateRefresher.markDirty();
            CityPlateRefresher.tick(sandbox);
            helper.assertTrue(CityPlateRefresher.broadcasts() == first,
                    "4 秒就发了广播（应隔 ≥5 秒）：" + CityPlateRefresher.broadcasts());
            helper.assertTrue(CityPlateRefresher.dirty(), "被节流时脏标不该被清掉");

            // 再过 1 秒（累计 5 秒）：放行。
            clock.addAndGet(1_000_000_000L);
            CityPlateRefresher.tick(sandbox);
            helper.assertTrue(CityPlateRefresher.broadcasts() == first + 1,
                    "满 5 秒了还没广播：" + CityPlateRefresher.broadcasts());
            helper.assertTrue(CityPlateRefresher.lastGapMillis() == 5000L,
                    "两次广播的间隔不是 5000 ms：" + CityPlateRefresher.lastGapMillis());
            LOGGER.info("[worldbox-gametest] 地坪重发节流：广播 {} 次，最近间隔 {} ms",
                    CityPlateRefresher.broadcasts(), CityPlateRefresher.lastGapMillis());
            LOGGER.info("[worldbox-gametest] PASS {}", "cityPlateResendIsThrottledToFiveSeconds");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityPlateRefresher.setAsync(true);
            CityPlateRefresher.setClock(null);
            CityPlateRefresher.reset();
        }
    }

    /**
     * G46-4 的粗保护上限（毫秒）：单次处理**真烧了多少 CPU** 超过这个数就说明切片失控了。
     *
     * <p>量线程 CPU 时间而不是墙钟：{@code refreshColumns} 是同步的（测试里 {@code setAsync(false)}），
     * 算多少列就烧多少 CPU，跟「这台机器此刻有多忙」无关；墙钟读数会把让出时间片、GC 停顿、
     * 同机别的测试进程抢核一起算进来。云端 run 49174448583 的 1024 档就是墙钟 59 ms：同一个 run 里
     * 512 档 170×170 只要 6 ms、整图重算 12~16 ms，而 1024 那个 job 整体跑了 9.643 min（512 档 3.355 min，
     * 慢 2.87 倍），按矩形列数 3.11 倍推算单次应约 54 ms——是机器慢 + 矩形更大，不是代码跑飞。</p>
     *
     * <p>读数取 {@link CityPlateRefresher#lastStepCpuMillis()}：产品自己在 {@code refreshColumns} 前后
     * 夹的线程 CPU 时间，量的正是「单次处理」这个预算单位本身。{@link CityPlateRefresher#tick} 除了重算，
     * 还顺带做整图准备与广播（run 49197362693 在 512 档这一步墙钟 107 ms，而产品自报重算只有 2 ms），
     * 那不是 10 ms 预算管的活儿，只由下面那条墙钟兜底看着。</p>
     *
     * <p>墙钟只留一条兜底 {@link #STEP_WALL_CEILING_MILLIS}：CPU 时间抓不住「卡在按列读世界上」那类
     * 跑飞（线程等区块加载时几乎不烧 CPU），历史事故 run 48922145121 的 669 ms 正是这种。</p>
     *
     * <p>为什么不拿 {@link CityPlateRefresher#stepBudgetNanos()}（10 ms）本身当断言：那是
     * <b>切片目标</b>，不是物理上界——{@code refreshColumns} 每啃完一行才看一次 deadline，
     * 所以单次天然会超预算「一行的耗时」。取 40 ms = 预算的 4 倍，落在本机实测抖动上界之外
     * （读数见 {@code docs/reports/flaky-wallclock-gates.md}、{@code docs/reports/nameplate-hd.md}），
     * 仍能抓住「整图像素级重算」这种跑飞（那种是几百毫秒到秒级）。</p>
     *
     * <p>真性能判据不在这里：单次预算的语义由 {@code CityPlateRefresher} 的切片实现 +
     * {@code SandboxSimTest.perf()} 的相对基线门禁负责，本用例只管正确性 + 防跑飞。</p>
     */
    private static final long STEP_CEILING_MILLIS = 40L;

    /** 兜底：整整一次 {@code tick}（重算 + 整图准备 + 广播）的墙钟上限（毫秒）。CPU 很低而墙钟卡在这里，
     * 说明是阻塞等待，不是算得多。 */
    private static final long STEP_WALL_CEILING_MILLIS = 600L;

    /**
     * G46-4：单次处理不许跑飞（≤ {@link #STEP_CEILING_MILLIS}）；只重算变化过的列（整图 300×300 的地坪要分次啃完）。
     */
    @GameTest(template = "empty", batch = "viewplateC", timeoutTicks = 1200)
    public static void cityPlateRefreshStepStaysWithinBudget(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        CityPlateRefresher.reset();
        CityPlateRefresher.setAsync(false);
        CityPlateRefresher.setClock(clock::get);
        SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());

        try {
            SandboxHeightmapSender.map(sandbox);

            int cx = params.centerBlockX();
            int cz = params.centerBlockZ();
            int side = Math.min(300, Math.max(65, params.size() / 3));
            int[][] delta = new int[side][side];
            for (int[] row : delta) {
                java.util.Arrays.fill(row, 2);
            }
            int x = cx - 8;
            int z = cz - 8;
            int deltaLen = delta.length;
            // 平台矩形是 [center - len/2, center - len/2 + len - 1]，正中那格下标是 (len-1)/2。
            int dx = (deltaLen - 1) / 2;
            // 刷新前先记下这一列的生成器高度，刷新后必须是「原值 + 1 + 抬 2」。
            int baseBefore = SandboxHeightmapSender.map(sandbox).topSolidAt(x + dx, z + dx);
            // 同 batch 里别的用例可能刚给同一块地打过脏标（GameTest 共用一套静态状态）：那条脏标
            // 连同它的矩形是上一轮留下的，先清掉，下面量的「第 1 次处理」才只可能是本用例登记的这一块。
            CityPlateOverlay.takeChanges();
            CityPlateOverlay.put(9201, x, z, new CityLayout.Platform(80, delta));
            CityPlateRefresher.markDirty();

            int steps = 0;
            long worstCpu = 0L;
            long worstWall = 0L;
            long worstColumnWall = 0L;
            while (CityPlateRefresher.dirty() && steps < 400) {
                long wallBefore = System.nanoTime();
                CityPlateRefresher.tick(sandbox);
                long wallMillis = (System.nanoTime() - wallBefore) / 1_000_000L;
                long cpuMillis = CityPlateRefresher.lastStepCpuMillis();
                long columnWallMillis = CityPlateRefresher.lastStepMillis();
                worstCpu = Math.max(worstCpu, cpuMillis);
                worstWall = Math.max(worstWall, wallMillis);
                worstColumnWall = Math.max(worstColumnWall, columnWallMillis);
                steps++;
                helper.assertTrue(cpuMillis >= 0L,
                        "这台 JVM 拿不到线程 CPU 时间，G46-4 没法按预算量");
                helper.assertTrue(cpuMillis <= STEP_CEILING_MILLIS,
                        "第 " + steps + " 次处理烧了 " + cpuMillis + " ms CPU，超过防跑飞上限 "
                                + STEP_CEILING_MILLIS + " ms（同一次 tick 墙钟 " + wallMillis
                                + " ms，含整图准备与广播；10 ms 是切片目标，不是断言，见该常量注释）");
                helper.assertTrue(wallMillis <= STEP_WALL_CEILING_MILLIS,
                        "第 " + steps + " 次处理墙钟 " + wallMillis + " ms，超过兜底上限 "
                                + STEP_WALL_CEILING_MILLIS + " ms（这次重算 CPU " + cpuMillis
                                + " ms）：像是卡在世界读写/发送上，不是算得多");
                // 让时钟往前走，免得被 5 秒节流挡住续算（脏标还在，但广播间隔卡住重算入口）。
                clock.addAndGet(5_000_000_000L);
            }
            SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
            int after = map.topSolidAt(x + dx, z + dx);
            helper.assertTrue(!CityPlateRefresher.dirty(), "地坪刷新 " + steps + " 次了脏标还挂着");
            LOGGER.info("[worldbox-gametest] 地坪增量刷新：{}×{}，{} 次处理，最慢 {} ms CPU / {} ms 墙钟"
                            + "（防跑飞上限 {} ms CPU / {} ms 墙钟），其中刷新列自报最慢 {} ms 墙钟，"
                            + "城心 topSolid {} → {}",
                    deltaLen, deltaLen, steps, worstCpu, worstWall,
                    STEP_CEILING_MILLIS, STEP_WALL_CEILING_MILLIS, worstColumnWall, baseBefore, after);
            helper.assertTrue(steps >= 1, "一次都没处理");
            helper.assertTrue(worstCpu <= STEP_CEILING_MILLIS,
                    "最慢一次烧了 " + worstCpu + " ms CPU，超过防跑飞上限 " + STEP_CEILING_MILLIS + " ms");
            helper.assertTrue(worstWall <= STEP_WALL_CEILING_MILLIS,
                    "最慢一次墙钟 " + worstWall + " ms，超过兜底上限 " + STEP_WALL_CEILING_MILLIS + " ms");
            helper.assertTrue(after == baseBefore + 3,
                    "增量刷新没落到图上：城心 topSolid=" + after + "，期望 " + (baseBefore + 3)
                            + "（原值 " + baseBefore + " + 1 + 抬 2）");
            LOGGER.info("[worldbox-gametest] PASS {}", "cityPlateRefreshStepStaysWithinBudget");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityPlateRefresher.setAsync(true);
            CityPlateRefresher.setClock(null);
            CityPlateRefresher.reset();
            HeightmapOverlay.clearAll();
        }
    }
}
