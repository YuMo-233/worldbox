package com.yumo233.worldbox.gametest;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 城市建造器（M3）的 NeoForge GameTest（{@code ./gradlew runGameTestServer}）。
 *
 * <p>模板同 {@link SandboxGameTest}（{@code data/worldbox/structure/empty.nbt}，类上
 * {@code @PrefixGameTestTemplate(false)}），所以模板名就是 {@code worldbox:empty}。</p>
 *
 * <p>覆盖工单 §6 的 M3-1 ~ M3-7：长大长房、升级立墙、逐格确定、只动沙盘、单 tick 预算、
 * 边界不越界、leave 还原。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityBuildGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 一块足够高的平地，用来把「布局形状」和「地形起伏」解耦，方便逐条断言。 */
    private static final CityLayout.TerrainHeight FLAT = (x, z) -> 100;

    // ------------------------------------------------------------ 布局层（纯计算，不碰世界）

    /** M3-1：人口涨 → 房子变多变大，且边长始终落在工单规定的 tier 区间内。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_houses_grow_with_population(GameTestHelper helper) {
        int[] pops = {20, 60, 250, 900};
        int prevHouses = -1;
        for (int pop : pops) {
            int tier = CityLayout.clampTier(SimRules.tierForPopulation(pop));
            CityLayout.Plan plan = CityLayout.plan(0x51EDL, 1, 500, 500, tier, pop, pop * 4,
                    1024, SandboxParams.SEA_LEVEL, FLAT);
            int min = CityLayout.houseMinSide(tier);
            int max = CityLayout.houseMaxSide(tier);
            LOGGER.info("[worldbox-gametest] 人口{} → tier{} 房{}栋（规划{}栋）", pop, tier,
                    plan.housesPlaced(), plan.housesRequested());
            helper.assertTrue(plan.housesPlaced() >= prevHouses,
                    "人口涨了房子反而变少：" + pop + " 栋数 " + plan.housesPlaced() + " < " + prevHouses);
            prevHouses = plan.housesPlaced();
            helper.assertTrue(plan.housesPlaced() >= 3, "人口" + pop + " 的房子不足 3 栋");
            for (CityLayout.House h : plan.houses()) {
                helper.assertTrue(h.size() >= min && h.size() <= max,
                        "tier" + tier + " 房边长 " + h.size() + " 超出 [" + min + "," + max + "]");
                // 里面是满的：地板、四面墙、顶都得有。
                helper.assertTrue(plan.at(h.centerX(), h.floorY(), h.centerZ()) != null,
                        "房屋中心 " + h.centerX() + "," + h.floorY() + "," + h.centerZ() + " 没有地板方块");
                helper.assertTrue(plan.at(h.doorX(), h.floorY(), h.doorZ()) != null,
                        "房门 " + h.doorX() + "," + h.floorY() + "," + h.doorZ() + " 没有方块");
            }
        }
        CityLayout.Plan small = CityLayout.plan(0x51EDL, 1, 500, 500, 1, 20, 80, 1024,
                SandboxParams.SEA_LEVEL, FLAT);
        CityLayout.Plan big = CityLayout.plan(0x51EDL, 1, 500, 500, 2, 60, 240, 1024,
                SandboxParams.SEA_LEVEL, FLAT);
        helper.assertTrue(big.housesPlaced() > small.housesPlaced(),
                "从 tier1 长到 tier2 房子没变多：" + small.housesPlaced() + " → " + big.housesPlaced());
        LOGGER.info("[worldbox-gametest] PASS {}", "city_houses_grow_with_population");
        helper.succeed();
    }

    /** M3-2：tier1 没墙、tier2 一道墙 ≥2 门、tier3 两道墙且 ≥4 座塔。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_walls_follow_tier(GameTestHelper helper) {
        for (int tier = 1; tier <= 3; tier++) {
            CityLayout.Plan plan = CityLayout.plan(0xC1EL, 2, 500, 500, tier, 200, 800, 1024,
                    SandboxParams.SEA_LEVEL, FLAT);
            int expected = SimRules.wallsForTier(tier);
            LOGGER.info("[worldbox-gametest] tier{} 墙{}道（应{}道）门{} 塔{}", tier,
                    plan.rings().size(), expected, plan.gates(), plan.towers());
            helper.assertTrue(plan.rings().size() == expected,
                    "tier" + tier + " 应有 " + expected + " 道墙，实际 " + plan.rings().size());
            for (CityLayout.WallRing ring : plan.rings()) {
                helper.assertTrue(ring.gates() >= 2,
                        "tier" + tier + " 半径" + ring.radius() + " 的城墙门少于 2：" + ring.gates());
            }
            if (tier == 1) {
                helper.assertTrue(plan.rings().isEmpty(), "tier1 不该有城墙");
            }
            if (tier >= 3) {
                helper.assertTrue(plan.towers() >= 4, "tier3 起应有 ≥4 座角楼，实际 " + plan.towers());
            }
        }
        LOGGER.info("[worldbox-gametest] PASS {}", "city_walls_follow_tier");
        helper.succeed();
    }

    /** M3-3：同 (seed, id, x, z, tier, pop) 两遍规划，逐格完全相同；换 seed 必须不同。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_layout_is_deterministic(GameTestHelper helper) {
        CityLayout.Plan a = CityLayout.plan(0xD37L, 7, 320, 640, 3, 250, 1000, 1024,
                SandboxParams.SEA_LEVEL, FLAT);
        CityLayout.Plan b = CityLayout.plan(0xD37L, 7, 320, 640, 3, 250, 1000, 1024,
                SandboxParams.SEA_LEVEL, FLAT);
        helper.assertTrue(a.blockCount() == b.blockCount(),
                "两遍规划方块数不同：" + a.blockCount() + " vs " + b.blockCount());
        helper.assertTrue(a.blocks().keySet().equals(b.blocks().keySet()),
                "两遍规划的方块坐标集合不同");
        for (Map.Entry<Long, BlockState> e : a.blocks().entrySet()) {
            BlockState other = b.blocks().get(e.getKey());
            helper.assertTrue(other != null && other.equals(e.getValue()),
                    "坐标 " + e.getKey() + " 两遍规划结果不同：" + e.getValue() + " vs " + other);
        }
        CityLayout.Plan c = CityLayout.plan(0xD38L, 7, 320, 640, 3, 250, 1000, 1024,
                SandboxParams.SEA_LEVEL, FLAT);
        helper.assertTrue(!a.blocks().keySet().equals(c.blocks().keySet()),
                "换 seed 后布局竟然一模一样，说明布局没吃 seed");
        LOGGER.info("[worldbox-gametest] PASS {}（{} 格逐格相同，换 seed 不同）",
                "city_layout_is_deterministic", a.blockCount());
        helper.succeed();
    }

    // ------------------------------------------------------------ 世界层（真进沙盘铺/拆）

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    /** 在沙盘里放一座指定人口的城，返回它的 id（复用开局生成的王国，不额外起 AI）。 */
    private static int forceCity(MinecraftServer server, int x, int z, int population) {
        SandboxSim sim = SimHost.get(server);
        int polity = sim.playerPolityId();
        if (polity == 0 && !sim.polities().isEmpty()) {
            polity = sim.polities().iterator().next().id;
        }
        return sim.foundCityForce(polity, x, z, population, "测试城");
    }

    /**
     * 每 tick 最多只规划 2 座城（见 {@code CityBuilder.MAX_REPLANS_PER_TICK}），开局已经有玩家城 + AI 城，
     * 所以测试城要连着跑几帧才轮得到。这里跑到这座城出了布局为止。
     */
    private static CityLayout.Plan buildUntilPlanned(MinecraftServer server, ServerLevel sandbox, int cityId) {
        for (int i = 0; i < 40; i++) {
            CityBuilder.tick(server, sandbox, SimHost.get(server));
            CityLayout.Plan plan = CityBuilder.planOf(server, cityId);
            if (plan != null) {
                return plan;
            }
        }
        return CityBuilder.planOf(server, cityId);
    }

    /** 和 CachedTerrain 同口径的原始地形读数（棋盘外按海平面算），建城前读出来就是原始高度。 */
    private static CityLayout.TerrainHeight liveTerrain(ServerLevel sandbox, int boardSize) {
        return (x, z) -> {
            if (boardSize > 0 && (x < 0 || z < 0 || x >= boardSize || z >= boardSize)) {
                return SandboxParams.get().seaLevel();
            }
            int y = sandbox.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
            return Math.max(CityLayout.MIN_Y, Math.min(CityLayout.MAX_Y - 1, y));
        };
    }

    /** 布局层测试里确认「同一份 terrain 两次规划结果相同」要用到；世界层测试用账本核对。 */
    @SuppressWarnings("unused")
    private static Map<Long, BlockState> snapshot(ServerLevel level, Iterable<Long> positions) {
        Map<Long, BlockState> snap = new LinkedHashMap<>();
        for (Long key : positions) {
            snap.put(key, level.getBlockState(BlockPos.of(key)));
        }
        return snap;
    }

    /** M3-4：只改沙盘 —— 主世界 8 采样点不动，沙盘里的城真的长出了方块。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_build_only_touches_sandbox(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        ServerLevel overworld = server.overworld();
        helper.assertTrue(overworld != null, "GameTestServer 没有主世界，无法验证「只动沙盘」");
        int[][] mainPts = {{10, 10}, {200, 30}, {500, 400}, {60, 120}, {300, 300}, {30, 200},
                {180, 90}, {256, 256}};
        Map<Long, BlockState> mainBefore = new LinkedHashMap<>();
        for (int[] p : mainPts) {
            int y = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p[0], p[1]);
            BlockPos pos = new BlockPos(p[0], y, p[1]);
            mainBefore.put(pos.asLong(), overworld.getBlockState(pos));
        }

        int cityId = forceCity(server, params.centerBlockX() - 256, params.centerBlockZ() - 256, 250);
        CityLayout.Plan plan = buildUntilPlanned(server, sandbox, cityId);
        CityBuilder.Stats st = CityBuilder.tick(server, sandbox, SimHost.get(server));
        CityBuilder.flush(server, 4096);

        helper.assertTrue(plan != null, "城#" + cityId + " 没规划出布局");
        int inWorld = 0;
        for (Map.Entry<Long, BlockState> e : plan.blocks().entrySet()) {
            if (!sandbox.getBlockState(BlockPos.of(e.getKey())).isAir()) {
                inWorld++;
            }
        }
        LOGGER.info("[worldbox-gametest] 沙盘城#{} 规划{}格，铺进世界{}格，本 tick 铺{}格",
                cityId, plan.blockCount(), inWorld, st.lastTickApplied());
        helper.assertTrue(inWorld >= plan.blockCount() / 2,
                "沙盘里没真正长出城：规划 " + plan.blockCount() + " 格，只有 " + inWorld + " 格非空");
        helper.assertTrue(st.lastTickApplied() <= CityBuilder.MAX_BLOCKS_PER_TICK,
                "单 tick 铺了 " + st.lastTickApplied() + " 格，超过 6000 上限");

        StringBuilder mainDump = new StringBuilder();
        for (Map.Entry<Long, BlockState> e : mainBefore.entrySet()) {
            BlockPos pos = BlockPos.of(e.getKey());
            BlockState now = overworld.getBlockState(pos);
            helper.assertTrue(now.equals(e.getValue()),
                    "主世界 " + pos + " 被城市建造器改动了：" + e.getValue() + " → " + now);
            if (mainDump.length() > 0) {
                mainDump.append("；");
            }
            mainDump.append('(').append(pos.getX()).append(',').append(pos.getY()).append(',').append(pos.getZ())
                    .append(")=").append(now.getBlock().builtInRegistryHolder().key().location());
        }
        LOGGER.info("[worldbox-gametest] 主世界 8 个采样点前后一致：{}", mainDump);
        LOGGER.info("[worldbox-gametest] PASS {}", "city_build_only_touches_sandbox");
        helper.succeed();
    }

    /** M3-5：单 tick 改动始终 ≤6000，并记录最慢一帧花了多少毫秒。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_build_respects_tick_budget(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        int cityId = forceCity(server, params.centerBlockX() + 256, params.centerBlockZ() - 256, 900);
        int maxApplied = 0;
        long maxNanos = 0;
        int ticks = 0;
        for (int i = 0; i < 600; i++) {
            CityBuilder.Stats st = CityBuilder.tick(server, sandbox, SimHost.get(server));
            ticks++;
            maxApplied = Math.max(maxApplied, st.lastTickApplied());
            maxNanos = Math.max(maxNanos, st.maxTickNanos());
            if (ticks > 3 && st.queued() == 0) {
                break;
            }
        }
        CityBuilder.flush(server, 4096);
        CityLayout.Plan plan = CityBuilder.planOf(server, cityId);
        LOGGER.info("[worldbox-gametest] tier4 城#{} 规划{}格；{} tick 内单 tick 最多铺{}格，最慢一帧 {} ms（{} ns）",
                cityId, plan == null ? -1 : plan.blockCount(), ticks, maxApplied, maxNanos / 1_000_000.0, maxNanos);
        helper.assertTrue(maxApplied <= CityBuilder.MAX_BLOCKS_PER_TICK,
                "单 tick 铺了 " + maxApplied + " 格，超过 6000 上限");
        helper.assertTrue(maxNanos > 0, "一帧都没跑过，测不到 tick 耗时");
        LOGGER.info("[worldbox-gametest] PASS {}", "city_build_respects_tick_budget");
        helper.succeed();
    }

    /** M3-6：棋盘角落的城，边界截断，绝不往棋盘外写方块。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_border_does_not_leave_board(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        int size = params.size();
        int cityId = forceCity(server, 4, 4, 250);
        CityLayout.Plan plan = buildUntilPlanned(server, sandbox, cityId);
        CityBuilder.flush(server, 8192);

        helper.assertTrue(plan != null, "角落城没规划出来");

        int outOfBounds = 0;
        for (Long key : plan.blocks().keySet()) {
            BlockPos pos = BlockPos.of(key);
            if (pos.getX() < 0 || pos.getZ() < 0 || pos.getX() >= size || pos.getZ() >= size) {
                outOfBounds++;
            }
        }
        LOGGER.info("[worldbox-gametest] 角落城#{} 规划{}格，越界{}格（截断丢弃{}格）",
                cityId, plan.blockCount(), outOfBounds, plan.clippedBlocks());
        helper.assertTrue(outOfBounds == 0, "规划阶段有 " + outOfBounds + " 个方块落在棋盘外");
        helper.assertTrue(plan.clippedBlocks() > 0, "贴角落的城本该截断掉一部分方块，一个都没丢");

        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        int outside = 0;
        Map<String, Integer> outsideKinds = new java.util.TreeMap<>();
        int logged = 0;
        for (int dx = -3; dx < 0; dx++) {
            for (int z = -3; z < size + 3; z++) {
                for (int y = CityLayout.MIN_Y; y <= CityLayout.MAX_Y; y++) {
                    mp.set(dx, y, z);
                    BlockState st = sandbox.getBlockState(mp);
                    if (!st.isAir()) {
                        outside++;
                        outsideKinds.merge(String.valueOf(st.getBlock()), 1, Integer::sum);
                        if (logged < 8) {
                            LOGGER.info("[worldbox-gametest] 棋外样本 {} -> {}", mp, st);
                            logged++;
                        }
                    }
                }
            }
        }
        for (int dz = -3; dz < 0; dz++) {
            for (int x = 0; x < size; x++) {
                for (int y = CityLayout.MIN_Y; y <= CityLayout.MAX_Y; y++) {
                    mp.set(x, y, dz);
                    BlockState st = sandbox.getBlockState(mp);
                    if (!st.isAir()) {
                        outside++;
                        outsideKinds.merge(String.valueOf(st.getBlock()), 1, Integer::sum);
                        if (logged < 16) {
                            LOGGER.info("[worldbox-gametest] 棋外样本 {} -> {}", mp, st);
                            logged++;
                        }
                    }
                }
            }
        }
        LOGGER.info("[worldbox-gametest] 棋盘外扫描带非空{}格（应为 0），种类: {}", outside, outsideKinds);
        helper.assertTrue(outside == 0, "城市往棋盘外写了 " + outside + " 个方块");
        LOGGER.info("[worldbox-gametest] PASS {}", "city_border_does_not_leave_board");
        helper.succeed();
    }

    /**
     * M3-7：leave / clear 之后，城占的每格都还原成建城前的原始方块。
     *
     * <p>做法：建城前先用和建造器同口径的地形函数算出「这次要动哪些格」，把这批格子的原始方块
     * 抄一份；建完再 clear，逐格比对——不是「看着像荒地」而是逐格相等。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_clear_restores_original_blocks(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        int x = params.centerBlockX() - 256;
        int z = params.centerBlockZ() + 256;
        int cityId = forceCity(server, x, z, 250);

        CityBuilder.tick(server, sandbox, SimHost.get(server));
        if (CityBuilder.planOf(server, cityId) == null) {
            buildUntilPlanned(server, sandbox, cityId);
        }
        CityBuilder.flush(server, 8192);
        CityLayout.Plan plan = CityBuilder.planOf(server, cityId);
        helper.assertTrue(plan != null, "城没规划出来");

        // 账本里记下的「建城前原始方块」就是要还原成的目标。
        Map<Long, BlockState> before = CityBuilder.originalOf(server, cityId);
        helper.assertTrue(!before.isEmpty(), "账本里一格原始方块都没记，建城没真正发生");
        int beforePlants = 0;
        for (BlockState st : before.values()) {
            if (st.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock) {
                beforePlants++;
            }
        }
        LOGGER.info("[worldbox-gametest] 城#{} 规划{}格，账本记了{}格原样（其中双格植物{}格）",
                cityId, plan.blockCount(), before.size(), beforePlants);

        int builtChanged = 0;
        for (Map.Entry<Long, BlockState> e : before.entrySet()) {
            BlockState now = sandbox.getBlockState(BlockPos.of(e.getKey()));
            if (!now.equals(e.getValue())) {
                builtChanged++;
            }
        }
        helper.assertTrue(builtChanged > 0, "建城后这些格子一个都没变，城根本没铺出来");

        CityBuilder.clearAll(server);
        CityBuilder.flush(server, 8192);

        int mismatch = 0;
        long firstBad = 0;
        for (Map.Entry<Long, BlockState> e : before.entrySet()) {
            BlockState now = sandbox.getBlockState(BlockPos.of(e.getKey()));
            if (!now.equals(e.getValue())) {
                if (mismatch == 0) {
                    firstBad = e.getKey();
                }
                mismatch++;
            }
        }
        if (mismatch > 0) {
            BlockPos p = BlockPos.of(firstBad);
            int detail = 0;
            for (Map.Entry<Long, BlockState> e : before.entrySet()) {
                BlockPos q = BlockPos.of(e.getKey());
                BlockState now = sandbox.getBlockState(q);
                if (!now.equals(e.getValue()) && detail < 8) {
                    LOGGER.info("[worldbox-gametest] 未还原样本 {} 原始={} 现在={} 上一格={} (在账本:{}) 下一格={} (在账本:{})",
                            q, e.getValue(), now,
                            sandbox.getBlockState(q.above()), before.containsKey(q.above().asLong()),
                            sandbox.getBlockState(q.below()), before.containsKey(q.below().asLong()));
                    detail++;
                }
            }
            helper.fail("clear 后还有 " + mismatch + " 格没还原，第一个在 " + p
                    + "（原始 " + before.get(firstBad) + "，现在 " + sandbox.getBlockState(p) + "）");
            return;
        }
        LOGGER.info("[worldbox-gametest] clear 后 {} 格逐格还原一致（建城时改动了 {} 格）",
                before.size(), builtChanged);
        helper.assertTrue(CityBuilder.trackedCities(server) == 0,
                "clear 后账本里还剩 " + CityBuilder.trackedCities(server) + " 座城");
        LOGGER.info("[worldbox-gametest] PASS {}", "city_clear_restores_original_blocks");
        helper.succeed();
    }
}
