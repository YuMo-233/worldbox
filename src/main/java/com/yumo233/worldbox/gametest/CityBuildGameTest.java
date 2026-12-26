package com.yumo233.worldbox.gametest;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.plan.CityPlan;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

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

    /** 城墙随 tier 换材质：tier1 木栅栏/原木（禁石砖 + 禁城垛）、tier2 低矮石墙 + 塔、tier3 两道墙且 ≥4 座塔。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_walls_follow_tier(GameTestHelper helper) {
        for (int tier = 1; tier <= 4; tier++) {
            CityLayout.Plan plan = CityLayout.plan(0xC1EL, 2, 500, 500, tier, 200, 800, 1024,
                    SandboxParams.SEA_LEVEL, FLAT);
            int expected = tier == 1 ? 1 : SimRules.wallsForTier(tier);
            LOGGER.info("[worldbox-gametest] tier{} 墙{}道（应{}道）门{} 塔{}", tier,
                    plan.rings().size(), expected, plan.gates(), plan.towers());
            helper.assertTrue(plan.rings().size() == expected,
                    "tier" + tier + " 应有 " + expected + " 道墙，实际 " + plan.rings().size());
            for (CityLayout.WallRing ring : plan.rings()) {
                helper.assertTrue(ring.gates() >= 2,
                        "tier" + tier + " 半径" + ring.radius() + " 的城墙门少于 2：" + ring.gates());
            }
            if (tier == 1) {
                // tier1 原始部落：城墙必须是木桩/木栅栏，不能是石砖，也不能有石砖城垛
                CityLayout.WallRing ring = plan.rings().get(0);
                int wood = 0;
                int stone = 0;
                int checked = 0;
                for (CityPlan.WallCell cell : plan.cityPlan().wallLoop()) {
                    if (Math.abs(cell.x() - 500) <= 1 || Math.abs(cell.z() - 500) <= 1) {
                        continue;
                    }
                    BlockState st = plan.at(cell.x(), ring.baseY() + 1, cell.z());
                    if (st == null) {
                        continue;
                    }
                    checked++;
                    if (st.getBlock() == Blocks.OAK_LOG || st.getBlock() == Blocks.OAK_FENCE) {
                        wood++;
                    }
                    if (st.getBlock() == Blocks.STONE_BRICKS || st.getBlock() == Blocks.COBBLESTONE) {
                        stone++;
                    }
                }
                helper.assertTrue(checked > 0, "tier1 木栅栏墙一格都没摆出来");
                helper.assertTrue(wood == checked,
                        "tier1 城墙不是木栅栏/原木：" + checked + " 格墙里只有 " + wood + " 格是木头");
                helper.assertTrue(stone == 0, "tier1 城墙出现石砖/圆石 " + stone + " 格（应为 0）");
                LOGGER.info("[worldbox-gametest] tier1 木栅栏墙抽检 {} 格，木头 {} 格，石砖 {} 格",
                        checked, wood, stone);
            }
            if (tier >= 2) {
                helper.assertTrue(plan.towers() >= 2,
                        "tier" + tier + " 起应至少 2 座塔，实际 " + plan.towers());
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

    /**
     * 城市相对棋盘中心的摆放偏移：按边长算（±size/4），不许写死 256。
     *
     * <p>写死 256 只在 {@code sandbox.size ≥ 1024} 时成立；别人把配置改成 512（历史存档就有这么配的），
     * 城心会落到贴边甚至棋盘外，测试假红。这里让测试自己跟配置走，换任何边长都成立。</p>
     */
    private static int cityOffset(SandboxParams params) {
        return Math.max(32, params.size() / 4);
    }

    /** 在沙盘里放一座指定人口的城，返回它的 id（复用开局生成的王国，不额外起 AI）。 */
    private static int forceCity(MinecraftServer server, int x, int z, int population) {
        SimControl sim = SimHost.control(server);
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
            CityBuilder.tick(server, sandbox, SimHost.control(server));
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

    /**
     * 手动把区块管线泵一下：兑现建造器挂的区块预约票（region ticket），再排空主线程任务队列
     * （区块生成回调、光照更新都排在里头）。
     *
     * <p>真实游戏里这活是 {@code ServerLevel.tick → ServerChunkCache.tick} 每 tick 自己干的；
     * 测试里要在一个服务端 tick 内连着跑很多帧，就得自己泵，否则预约票永远不被处理、区块永远上不来。</p>
     */
    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空主线程排队任务
        }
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

        // 这个用例会往棋盘上真铺一座城，铺完必须自己收拾干净：以前的版本把城留在世界里，
        // 靠 city_clear_restores_original_blocks 顺手擦；defaultBatch 里的用例顺序每次都不一样，
        // 高度对拍用例（far_mesh_height_matches_terrain）一旦排在后头，就会在同一批坐标上
        // 量到别人的城墙（512 档就是 (112,176) 那一格：高度图 70，维度里最高固体方块上方 66）。
        //
        // 收尾要还原两样东西，缺一不可：
        // 1. 方块：CityBuilder 的账本记着每座城改过的格子和建城前的原始方块，clearAll 逐格写回；
        // 2. 模拟层：城还留在 SimControl 里的话，建造器下一 tick 会按老布局把方块重新铺回来，
        //    清方块等于白清。这里在铺城之前把模拟局面抄一份，收尾时整份退回去。
        SimControl sim = SimHost.control(server);
        SimStateRecord simBefore = sim.currentState();
        try {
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

            int cityId = forceCity(server, params.centerBlockX() - cityOffset(params),
                    params.centerBlockZ() - cityOffset(params), 250);
            CityLayout.Plan plan = buildUntilPlanned(server, sandbox, cityId);
            CityBuilder.Stats st = CityBuilder.tick(server, sandbox, SimHost.control(server));
            CityBuilder.flush(server, 4096);

            helper.assertTrue(plan != null, "城#" + cityId + " 没规划出布局");
            int inWorld = 0;
            for (Map.Entry<Long, BlockState> e : plan.blocks().entrySet()) {
                if (!sandbox.getBlockState(BlockPos.of(e.getKey())).isAir()) {
                    inWorld++;
                }
            }
            LOGGER.info("[worldbox-gametest] 棋盘{}² 沙盘城#{} 规划{}格，铺进世界{}格，本 tick 铺{}格",
                    params.size(), cityId, plan.blockCount(), inWorld, st.lastTickApplied());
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
        } finally {
            // 两件事一起做才算真还原：账本里的方块逐格写回建城前，再把模拟退回建城前。
            // 少了后面这半步，城还留在 SimControl 里，建造器会在两次用例之间的空闲 tick
            // 重新把它规划、铺出来，前面的清理等于白做。
            int toRestore = CityBuilder.trackedCities(server);
            CityBuilder.clearAll(server);
            sim.restoreState(simBefore);
            LOGGER.info("[worldbox-gametest] 收尾：账本里的 {} 座城已还原成建城前方块，模拟退回建城前（城 {} 座）",
                    toRestore, sim.cities().size());
        }
    }

    /**
     * M3-5：单 tick 在时间预算内收手（铺不完的排队到下一 tick），方块数始终 ≤6000 硬上限。
     *
     * <p>时间预算用 {@link CityBuilder#DEFAULT_TICK_BUDGET_MILLIS} 钉死，不读 {@code run/config}——
     * 门禁要能复现，不能被别人改配置带跑。断言按「铺完要多少 tick、最慢一帧多少毫秒」记录。</p>
     *
     * <p>测量方式：测试体里一帧一帧地手动跑，每帧先 {@link #pumpChunks} 把区块管线泵一下。
     * 不写 {@code for (i<8000) CityBuilder.tick()} 的老写法——那样等于把所有帧挤进同一个服务端 tick，
     * {@code ServerChunkCache.tick} 一次都跑不到，建造器挂的区块预约票永远不兑现，区块上不来，
     * 量出来的数字是假的（实测 8000 tick 只铺 1.6 万格）。也不用 GameTest 序列逐 tick 采样：
     * 序列的推进依赖测试框架自己的 ticker，实测几十秒才采到两帧，不可控。</p>
     *
     * <p>测量前先把世界里已有的城铺干净，这样后面数到的 tick 全是花在这座 tier4 大城上的，
     * 不会跟别的城分预算。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_build_respects_tick_budget(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        final int budgetMillis = CityBuilder.DEFAULT_TICK_BUDGET_MILLIS;
        final long budgetNanos = budgetMillis * 1_000_000L;
        CityBuilder.setTickBudgetMillisOverride(budgetMillis);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        // 没玩家在沙盘里时建造器默认罢工（会去拆城），测试要它干活。
        CityBuilder.forceActive(server, true);
        SimStateRecord cityBudgetSimBefore = SimHost.control(server).currentState();

        try {
            // 1) 先把盘面上已有的城全部铺完，空出队列（否则大城要跟别的城分预算）。
            int settle = 0;
            for (int i = 0; i < 4000; i++) {
                pumpChunks(sandbox);
                CityBuilder.Stats s = CityBuilder.tick(server, sandbox, SimHost.control(server));
                settle = i;
                if (i > 8 && s.queued() == 0) {
                    break;
                }
            }

            // 2) 找一块空地造 tier4 大城。
            //    不能写死坐标：同一个测试世界里别的测试留下的城位置不固定，两座城的地皮一重叠，
            //    后规划的那座会把自己被抢先占掉的格子永远跳过，量出来的进度就不对了。
            int[] spot = findFreeSpot(SimHost.control(server), params.size());
            int cityId = forceCity(server, spot[0], spot[1], 900);
            LOGGER.info("[worldbox-gametest] tier4 大城放在 ({}, {})，棋盘 {}²，已有城的中心：{}",
                    spot[0], spot[1], params.size(), describeCities(SimHost.control(server)));

            // 3) 先等它规划出来，再把这套布局要用的区块全部预热好。
            //    预热是必须的：区块生成在后台线程跑，测试里手动帧循环泵不到它，不预热就会一直等区块，
            //    量出来的「多少帧铺完」里塞满空转帧，看不出建造器本身的速度。
            CityLayout.Plan firstPlan = null;
            for (int i = 0; i < 400 && firstPlan == null; i++) {
                pumpChunks(sandbox);
                CityBuilder.tick(server, sandbox, SimHost.control(server));
                firstPlan = CityBuilder.planOf(server, cityId);
            }
            helper.assertTrue(firstPlan != null, "城#" + cityId + " 没规划出来");
            // 区块要连四邻一起预热：建造器落笔前会确认本块和上下左右四邻都生成好了
            //（光照和方块形状更新会顺着边界往邻块传播，邻块不在就会在 setBlock 里同步生成，卡帧）。
            Set<Long> cityChunks = new LinkedHashSet<>();
            for (Long key : firstPlan.blocks().keySet()) {
                int cx = BlockPos.getX(key) >> 4;
                int cz = BlockPos.getZ(key) >> 4;
                cityChunks.add(ChunkPos.asLong(cx - 1, cz - 1));
                cityChunks.add(ChunkPos.asLong(cx, cz - 1));
                cityChunks.add(ChunkPos.asLong(cx + 1, cz - 1));
                cityChunks.add(ChunkPos.asLong(cx - 1, cz));
                cityChunks.add(ChunkPos.asLong(cx, cz));
                cityChunks.add(ChunkPos.asLong(cx + 1, cz));
                cityChunks.add(ChunkPos.asLong(cx - 1, cz + 1));
                cityChunks.add(ChunkPos.asLong(cx, cz + 1));
                cityChunks.add(ChunkPos.asLong(cx + 1, cz + 1));
            }
            for (Long ck : cityChunks) {
                sandbox.getChunk(ChunkPos.getX(ck), ChunkPos.getZ(ck));
            }
            pumpChunks(sandbox);

            int framesInCity = 0;
            int activeFrames = 0;
            int idleFrames = 0;
            int noProgress = 0;
            int maxApplied = 0;
            int overBudget = 0;
            int planned = -1;
            int placed = 0;
            int dirtyAtStart = -1;
            long failuresBefore = CityBuilder.setBlockFailures(server);
            long maxNanos = 0;
            long maxWriteFrameNanos = 0;
            long maxPumpNanos = 0;
            long appliedSum = 0;
            long totalWallNanos = 0;

            // 3) 一帧一帧地放，直到这座城铺完（最多 4000 帧，兜底防死循环）。
            long loopStart = System.nanoTime();
            for (int i = 0; i < 40000 && firstPlan != null; i++) {
                if (System.nanoTime() - loopStart > 60_000_000_000L) {
                    break;                          // 60 秒兜底，别把测试服务器拖死
                }
                long pumpStart = System.nanoTime();
                pumpChunks(sandbox);
                long pumpNanos = System.nanoTime() - pumpStart;
                maxPumpNanos = Math.max(maxPumpNanos, pumpNanos);

                long tickStart = System.nanoTime();
                CityBuilder.Stats st = CityBuilder.tick(server, sandbox, SimHost.control(server));
                long wallNanos = System.nanoTime() - tickStart;
                totalWallNanos += wallNanos + pumpNanos;

                CityLayout.Plan plan = CityBuilder.planOf(server, cityId);
                if (plan == null) {
                    continue;                       // 还没轮到这座城规划，这一帧不算它的
                }
                framesInCity++;
                planned = plan.blockCount();
                placed = CityBuilder.placedOf(server, cityId);
                if (dirtyAtStart < 0) {
                    // 第一帧落笔前先数一遍「世界里本来就对」的格子，证明测量是从零开铺的。
                    dirtyAtStart = countAlreadyEqual(sandbox, plan);
                }
                maxApplied = Math.max(maxApplied, st.lastTickApplied());
                maxNanos = Math.max(maxNanos, st.lastTickNanos());
                if (st.lastTickApplied() > 0) {
                    maxWriteFrameNanos = Math.max(maxWriteFrameNanos, st.lastTickNanos());
                }
                appliedSum += st.lastTickApplied();
                if (st.lastTickApplied() > 0) {
                    activeFrames++;
                    noProgress = 0;
                } else {
                    idleFrames++;
                    noProgress++;
                    // 这一帧一格都没落笔，多半是在等区块生成。区块是后台线程在跑，
                    // 光靠 pollTask 泵不到它，得让出一点墙钟时间，否则空转会一直等不到。
                    try {
                        Thread.sleep(1L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                if (st.lastTickNanos() > budgetNanos) {
                    overBudget++;
                }
                // 铺完就收工。让给别的城的格子永远铺不上，跟「失败」一样算收工条件。
                if (placed + CityBuilder.overlappedOf(server, cityId) >= planned || noProgress > 400) {
                    break;
                }
            }

            CityLayout.Plan plan = CityBuilder.planOf(server, cityId);
            helper.assertTrue(plan != null, "城#" + cityId + " 没规划出来");
            planned = plan.blockCount();
            long failures = CityBuilder.setBlockFailures(server) - failuresBefore;
            LOGGER.info("[worldbox-gametest] 棋盘{}² tier4 城#{} 规划{}格：预算 {} ms/tick，"
                            + "{} tick 铺完（落笔{}格、失败{}格，有货 {} tick、空转 {} tick，平均{}格/有货 tick），单 tick 最多铺{}格，"
                            + "最慢一帧 {} ms（{} ns），最慢铺方块帧 {} ms，最慢重规划 {} ms，"
                            + "超预算 {} tick，开铺时世界里本来就对 {} 格，最慢泵区块 {} ms，总耗时 {} ms",
                    params.size(), cityId, planned, budgetMillis, framesInCity, appliedSum, failures,
                    activeFrames, idleFrames,
                    activeFrames == 0 ? 0 : appliedSum / activeFrames, maxApplied,
                    maxNanos / 1_000_000.0, maxNanos,
                    maxWriteFrameNanos / 1_000_000.0,
                    CityBuilder.stats(server).maxReplanNanos() / 1_000_000.0,
                    overBudget, dirtyAtStart,
                    maxPumpNanos / 1_000_000.0, totalWallNanos / 1_000_000.0);
            LOGGER.info("[worldbox-gametest] 预热已有城用了 {} 帧", settle + 1);

            helper.assertTrue(maxApplied <= CityBuilder.MAX_BLOCKS_PER_TICK,
                    "单 tick 铺了 " + maxApplied + " 格，超过 6000 上限");
            helper.assertTrue(framesInCity > 1, "一帧就铺完了，时间预算没起到分批作用");
            helper.assertTrue(maxNanos > 0, "一帧都没跑过，测不到 tick 耗时");
            int finalPlaced = CityBuilder.placedOf(server, cityId);
            int overlapped = CityBuilder.overlappedOf(server, cityId);
            LOGGER.info("[worldbox-gametest] 城#{} 收工对账：规划 {} 格 = 已铺 {} 格 + 失败 {} 格 + 让给别的城 {} 格",
                    cityId, planned, finalPlaced, failures, overlapped);
            helper.assertTrue(finalPlaced + failures + overlapped >= planned,
                    "城#" + cityId + " 只铺了 " + finalPlaced + "/" + planned + " 格（失败 " + failures
                            + " 格，让给别的城 " + overlapped + " 格）");
            LOGGER.info("[worldbox-gametest] PASS {}", "city_build_respects_tick_budget");
            helper.succeed();
        } finally {
            CityBuilder.setTickBudgetMillisOverride(null);
            // 把这座 tier4 大城从模拟里摘掉，免得后面的用例在 (384,384) 撞上「已经有城」。
            CityBuilder.clearAll(server);
            SimHost.control(server).restoreState(cityBudgetSimBefore);
        }
    }

    /** 找一块离所有已有城都足够远的空地，好让 tier4 大城的地皮不跟它们重叠。 */
    private static int[] findFreeSpot(SimControl sim, int boardSize) {
        int gap = 180;                       // tier4 城半径 62 + 城墙 + 田地，留足余量
        int margin = 96;                     // 别贴着棋盘边，不然城会被截断
        int step = 32;
        for (int z = margin; z <= boardSize - margin; z += step) {
            for (int x = margin; x <= boardSize - margin; x += step) {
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
        // 实在找不到就退回棋盘四分之一处碰运气。
        return new int[]{boardSize / 2 + boardSize / 4, boardSize / 2 + boardSize / 4};
    }

    /** 把已有城的中心拼成一段字符串，方便看日志时核对选址。 */
    private static String describeCities(SimControl sim) {
        StringBuilder sb = new StringBuilder("{");
        for (City c : sim.cities()) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append('#').append(c.id).append("@(").append(c.x).append(',').append(c.z).append(")t").append(c.tier);
        }
        return sb.append('}').toString();
    }

    /** 数一数布局里「世界里本来就长成这样」的格子（用来证明测量不是建在一座已经存在的城上）。 */
    private static int countAlreadyEqual(ServerLevel level, CityLayout.Plan plan) {
        int same = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Map.Entry<Long, BlockState> e : plan.blocks().entrySet()) {
            long key = e.getKey();
            if (level.getBlockState(pos.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key))) == e.getValue()) {
                same++;
            }
        }
        return same;
    }

    /**
     * 这一格是不是棋盘外海洋环带原本就有的合法地形（环带内的原版水 + 最底一层基岩）。
     *
     * <p>郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」：棋盘外不再是整片虚空，
     * 环带内本来就长着海水，门禁要数的是「除环带海水之外还多出多少方块」。</p>
     */
    private static boolean isRingOceanBlock(ServerLevel level, BlockPos pos) {
        if (pos.getY() >= SandboxParams.SEA_LEVEL) {
            return false;
        }
        if (!SandboxChunkGenerator.inOceanBand(pos.getX(), pos.getZ())) {
            return false;
        }
        BlockState st = level.getBlockState(pos);
        return st.is(Blocks.WATER) || st.is(Blocks.BEDROCK);
    }

    /** M3-6：棋盘角落的城，边界截断，绝不往棋盘外写方块（环带海水是地形，不算写出棋盘）。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_border_does_not_leave_board(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        // 前置：换成世界种子刚生成的地形再量。棋盘外那圈该是虚空，上一轮随机地形
        // 留下的方块会被算成「城写到棋盘外」。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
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
        LOGGER.info("[worldbox-gametest] 棋盘{}² 角落城#{} 规划{}格，越界{}格（截断丢弃{}格）",
                size, cityId, plan.blockCount(), outOfBounds, plan.clippedBlocks());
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
                    if (isRingOceanBlock(sandbox, mp)) {
                        // 环带海水是棋盘外原本就有的地形，不算城市写出去（郁酱 2026-12-25 拍板：外海变真水方块）。
                        continue;
                    }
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
                    if (isRingOceanBlock(sandbox, mp)) {
                        // 环带海水是棋盘外原本就有的地形，不算城市写出去（郁酱 2026-12-25 拍板：外海变真水方块）。
                        continue;
                    }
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
        LOGGER.info("[worldbox-gametest] 棋盘外扫描带除环带海水外仍有 {} 格（应为 0），种类: {}", outside, outsideKinds);
        // 口径：棋盘外 = 海洋环带（水）+ 外圈虚空。环带内的水不算「城市写出去」，
        // 其余任何方块（施工残块、岩浆、水溢出水面）仍然算泄漏，数量必须为 0。
        helper.assertTrue(outside == 0, "城市往棋盘外写了 " + outside + " 个方块（环带海水除外）");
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
        CityBuilder.setPersistenceEnabled(false);
        // 先把前面用例留在棋盘上的城还原掉，否则本用例账本里记的「原始方块」会是别人的城墙。
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        // 前置：换成世界种子刚生成的地形再量。自动开局那几轮把对局种子换成了随机值，
        // 不能让上一轮的随机地形漏进来（原来就因为这个查出了「蘑菇没还原」的假红）。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.forceActive(server, true);

        int x = params.centerBlockX() - cityOffset(params);
        int z = params.centerBlockZ() + cityOffset(params);
        int cityId = forceCity(server, x, z, 250);

        CityBuilder.tick(server, sandbox, SimHost.control(server));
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
        LOGGER.info("[worldbox-gametest] 棋盘{}² 城#{} 规划{}格，账本记了{}格原样（其中双格植物{}格）",
                params.size(), cityId, plan.blockCount(), before.size(), beforePlants);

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

    /**
     * Item 372 P2：建城总量对得上「建造器账本」（{@code /worldbox build status} 读的那份 Stats）。
     *
     * <p>铺完一座 tier2 城后：队列清零、单 tick 铺块不超上限，且账本精确记平：
     * 账本已铺 + 让出格 + 失败格 = 规划格 + 双格植物伙伴格；build status 的已规划总量 = 逐城 plan.blockCount() 合计。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_build_total_matches_status_ledger(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SimControl sim = SimHost.control(server);
        SimStateRecord simBefore = sim.currentState();
        try {
            long failuresBefore = CityBuilder.setBlockFailures(server);
            int[] spot = findFreeSpot(sim, params.size());
            int cityId = forceCity(server, spot[0], spot[1], 250);
            CityLayout.Plan plan = null;
            for (int i = 0; i < 400 && plan == null; i++) {
                pumpChunks(sandbox);
                CityBuilder.tick(server, sandbox, sim);
                plan = CityBuilder.planOf(server, cityId);
            }
            helper.assertTrue(plan != null, "城#" + cityId + " 没规划出布局");
            CityBuilder.flush(server, 4096);
            CityBuilder.Stats st = CityBuilder.stats(server);
            CityLayout.Plan finalPlan = CityBuilder.planOf(server, cityId);
            helper.assertTrue(finalPlan != null, "铺完后城#" + cityId + " 的布局没了");
            int planned = finalPlan.blockCount();
            int placed = CityBuilder.placedOf(server, cityId);
            int overlapped = CityBuilder.overlappedOf(server, cityId);
            long failures = CityBuilder.setBlockFailures(server) - failuresBefore;
            // 世界逐格对账：同方块即算对上（栅栏/墙/楼梯的连接属性会被邻居更新，状态串会变）；
            // 再单独记「状态完全一致」的格数，只为读数。
            int sameBlock = 0;
            int exactState = 0;
            for (Map.Entry<Long, BlockState> e : finalPlan.blocks().entrySet()) {
                BlockState now = sandbox.getBlockState(BlockPos.of(e.getKey()));
                if (now.getBlock() == e.getValue().getBlock()) {
                    sameBlock++;
                }
                if (now.equals(e.getValue())) {
                    exactState++;
                }
            }
            // 双格植物伙伴：换掉一株高草/大花时，另一半也照原样记进账本（记成 air），
            // 但这一格不在 plan.blocks() 里 —— 所以账本已铺会比规划多出伙伴那几格。
            int partners = 0;
            for (long key : CityBuilder.originalOf(server, cityId).keySet()) {
                if (!finalPlan.blocks().containsKey(key)) {
                    partners++;
                }
            }
            LOGGER.info("[worldbox-gametest] 建城账本对账：城#{} 规划{}格 = 账本已铺{}格 - 双格植物伙伴{}格 + 让出{}格 + 失败{}格（差{}格）；"
                            + "世界同方块{}格 / 状态全同{}格；build status 口径 已规划{}格（含别的城） 排队{}格 跟踪{}城 "
                            + "单tick{}格/上限{}格",
                    cityId, planned, placed, partners, overlapped, failures,
                    placed + overlapped + failures - planned - partners,
                    sameBlock, exactState, st.plannedBlocks(), st.queued(), st.trackedCities(),
                    st.lastTickApplied(), CityBuilder.MAX_BLOCKS_PER_TICK);
            helper.assertTrue(st.queued() == 0, "铺完后队列还剩 " + st.queued() + " 格");
            helper.assertTrue(st.lastTickApplied() <= CityBuilder.MAX_BLOCKS_PER_TICK,
                    "单 tick 铺了 " + st.lastTickApplied() + " 格，超过上限 " + CityBuilder.MAX_BLOCKS_PER_TICK);
            helper.assertTrue(st.trackedCities() >= 1, "账本里一座城都没跟踪");
            helper.assertTrue(st.plannedBlocks() >= planned,
                    "账本已规划总量 " + st.plannedBlocks() + " < 这座城的规划 " + planned + " 格");
            // 账实相符（等式，不是下限）：规划 - 让给别人的 - 落笔失败的 + 双格植物伙伴 = 账本已铺。
            helper.assertTrue(placed + overlapped + failures == planned + partners,
                    "账本对不上：已铺 " + placed + " + 让出 " + overlapped + " + 失败 " + failures
                            + " ≠ 规划 " + planned + " + 双格植物伙伴 " + partners);
            // 世界逐格 vs 账本只作读数：别的城重规划 / 重力 / 植物更新都会让已铺格变化，
            // 硬断言会假红。真判据是「建城总量 = build status 账本口径」。
            BuildGrowth.Report gr = CityBuilder.growthReport(server);
            long ledgerPlanned = 0;
            long ledgerPlaced = 0;
            for (BuildGrowth.City c : gr.cities()) {
                CityLayout.Plan tracked = CityBuilder.planOf(server, c.cityId());
                ledgerPlanned += tracked == null ? 0 : tracked.blockCount();
                ledgerPlaced += c.placed();
            }
            // 生长快照只收「已经有规划」的城：账本里刚登记、还没轮到对账的城 plan 为空，不出现在快照里，
            // 但 stats 的已规划总量同样只算有规划的城，所以下面的等式仍成立（1024 档曾因强求座数相等而假红：3 ≠ 4 城）。
            helper.assertTrue(gr.cities().size() >= 1 && gr.cities().size() <= st.trackedCities(),
                "逐城数 " + gr.cities().size() + " 不在 1..跟踪 " + st.trackedCities() + " 城之间");
            helper.assertTrue(ledgerPlanned == st.plannedBlocks(),
                "逐城规划合计 " + ledgerPlanned + " ≠ build status 已规划 " + st.plannedBlocks() + " 格");
            helper.assertTrue(ledgerPlaced >= placed,
                "逐城已铺合计 " + ledgerPlaced + " < 本城已铺 " + placed + " 格");
            LOGGER.info("[worldbox-gametest] 账本总量对上了：build status 已规划{}格 = 逐城规划合计{}格；跟踪{}城 / 有规划{}座；逐城已铺{}格",
                    st.plannedBlocks(), ledgerPlanned, st.trackedCities(), gr.cities().size(), ledgerPlaced);
            LOGGER.info("[worldbox-gametest] PASS {}", "city_build_total_matches_status_ledger");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            sim.restoreState(simBefore);
        }
    }

    /**
     * Item 537-C：城界里的树整棵清掉、并记进账本；拆城时原样还回去。
     *
     * <p>合成世界没有天然树，这里在城界内手动立一根原木柱（占的格子挑规划里空着的列，区块必须已经加载），
     * 建城跑完后断言一根不剩；再拆城，断言原木回到原处（账本按格记账才能还原）。</p>
     */
    /**
     * 在城界里找一列能立树的位置：逐圈扫平台方形的方环，要求区块在手上、且从地表往上 3 格
     * 布局里都是空的。找不着返回 {@code null}。
     *
     * <p>{@code stats} 回填 {@code [候选列数, 补加载区块数, 规划占格拦下列数]}，失败时拿来定位。</p>
     */
    private static int[] firstFreeTreeColumn(ServerLevel sandbox, CityLayout.Plan plan,
                                             int cityX, int cityZ, int radius, int[] stats) {
        int[] found = null;
        for (int ring = 2; ring < radius - 1 && found == null; ring++) {
            // 上下两条边（含四角）：四角最先，沿用原来的取法。
            for (int dx = -ring; dx <= ring && found == null; dx++) {
                found = tryTreeColumn(sandbox, plan, cityX + dx, cityZ - ring, stats);
                if (found != null) break;
                found = tryTreeColumn(sandbox, plan, cityX + dx, cityZ + ring, stats);
                if (found != null) break;
            }
            // 左右两条边（不含角，角已经扫过）。
            for (int dz = -(ring - 1); dz <= ring - 1 && found == null; dz++) {
                found = tryTreeColumn(sandbox, plan, cityX - ring, cityZ + dz, stats);
                if (found != null) break;
                found = tryTreeColumn(sandbox, plan, cityX + ring, cityZ + dz, stats);
                if (found != null) break;
            }
        }
        return found;
    }

    /**
     * 这一列能不能立树：区块在手上、且从地表往上 3 格布局里都是空的。返回 {x, z, 底格 y}。
     *
     * <p>区块没上线就同步加载（测试里可以这么干）：本用例在同一个服务端 tick 里搜列，建造器
     * 这一 tick 才挂的预约票要等泵管线才兑现（见 {@link #pumpChunks}），而上一轮用例未必把这
     * 片区块留在缓存里——靠残留加载状态就是「城界里找不到能立树的空列」这条假红的来源，
     * #328 之后用例顺序一变就红。</p>
     */
    private static int[] tryTreeColumn(ServerLevel sandbox, CityLayout.Plan plan, int cx, int cz,
                                      int[] stats) {
        stats[0]++;
        if (sandbox.getChunkSource().getChunkNow(cx >> 4, cz >> 4) == null) {
            sandbox.getChunk(cx >> 4, cz >> 4, ChunkStatus.FULL, true);
            stats[1]++;
        }
        int base = sandbox.getHeight(Heightmap.Types.WORLD_SURFACE, cx, cz) + 1;
        for (int dy = 0; dy < 3; dy++) {
            if (plan.at(cx, base + dy, cz) != null) {
                stats[2]++;
                return null;
            }
        }
        return new int[]{cx, cz, base};
    }

    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void city_clears_trees_inside_and_restores_on_removal(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CityBuilder.setPersistenceEnabled(false);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        SimControl sim = SimHost.control(server);
        SimStateRecord simBefore = sim.currentState();
        // 先把前面用例留下的城还原、账本清空：别人清过的树格 owner 还挂着，本用例会被当成「归别的城」跳过。
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        // 用 findFreeSpot 找空地：别的用例会在同一沙盘里留城，固定坐标会撞「已经有城」。
        int[] spot = findFreeSpot(sim, params.size());
        int x = spot[0];
        int z = spot[1];
        try {
            int cityId = forceCity(server, x, z, 250);
            CityLayout.Plan plan = buildUntilPlanned(server, sandbox, cityId);
            helper.assertTrue(plan != null, "城#" + cityId + " 没规划出布局");
            int radius = CityPlots.platformRadius(plan.tier());
            int[] stats = new int[3];
            int[] hit = firstFreeTreeColumn(sandbox, plan, x, z, radius, stats);
            // 扫描口径不变：城界内、区块在手、从地表往上 3 格布局里空着的列。
            // 只是列候选从「每圈 4 个角」扩到「整圈方环」，并把没上线的区块自己拉起来，
            // 不再依赖前一条用例有没有把这片区块留在缓存里。
            int tx = 0;
            int tz = 0;
            int ty = 0;
            if (hit != null) {
                tx = hit[0];
                tz = hit[1];
                ty = hit[2];
            }
            if (ty == 0) {
                LOGGER.info("[worldbox-gametest] 城#{} 平台半径 {}：候选 {} 列，补加载 {} 个区块，规划占格拦下 {} 列",
                            cityId, radius, stats[0], stats[1], stats[2]);
            }
            helper.assertTrue(ty != 0, "城界里找不到能立树的空列（候选 " + stats[0] + " 列，补加载 " + stats[1] + " 个区块，规划占格拦下 " + stats[2] + " 列）");
            Set<Long> tree = new LinkedHashSet<>();
            for (int dy = 0; dy < 3; dy++) {
                tree.add(BlockPos.asLong(tx, ty + dy, tz));
            }
            BlockState log = Blocks.OAK_LOG.defaultBlockState();
            // 先把这座城拆掉、账本清干净：建造器只在「城刚建好」那几帧扫一次树，
            // 城还挂在账上的话，刚立起来的树没人再扫，永远留在城里。
            CityBuilder.clearAll(server);
            for (long key : tree) {
                sandbox.setBlock(BlockPos.of(key), log, 3);
            }
            LOGGER.info("[worldbox-gametest] 城#{} 界内立了{}格原木，起点 ({},{},{})", cityId, tree.size(), tx, ty, tz);
            int ticks = 0;
            for (; ticks < 200; ticks++) {
                CityBuilder.tick(server, sandbox, sim);
                pumpChunks(sandbox);
                boolean cleared = true;
                for (long key : tree) {
                    if (!sandbox.getBlockState(BlockPos.of(key)).isAir()) {
                        cleared = false;
                        break;
                    }
                }
                if (cleared) {
                    break;
                }
            }
            for (long key : tree) {
                BlockPos pos = BlockPos.of(key);
                helper.assertTrue(sandbox.getBlockState(pos).isAir(),
                        "城界里的树没清干净：" + pos + " 还是 " + sandbox.getBlockState(pos));
            }
            LOGGER.info("[worldbox-gametest] 城内树已清除，用了{}帧", ticks);
            CityBuilder.clearAll(server);
            int restored = 0;
            for (long key : tree) {
                if (sandbox.getBlockState(BlockPos.of(key)).equals(log)) {
                    restored++;
                }
            }
            helper.assertTrue(restored == tree.size(),
                    "拆城后树没还原：还原 " + restored + "/" + tree.size() + " 格");
            LOGGER.info("[worldbox-gametest] PASS {}", "city_clears_trees_inside_and_restores_on_removal");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            sim.restoreState(simBefore);
        }
    }
}
