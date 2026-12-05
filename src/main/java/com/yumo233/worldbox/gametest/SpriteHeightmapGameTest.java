package com.yumo233.worldbox.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityFloorOverlay;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 门禁 G50 / G51：<b>城占地进高度图，建筑不进高度图</b>（工单 §6 / §7）。
 *
 * <p>远景层只认高度图，所以高度图在「铺过地板砖、砌过房顶」之后必须仍然只报<b>城地坪</b>：
 * 报成房顶高度会让整座城鼓成一坨，报成原始地形会让城陷进山里。两条门禁都拿一座真的建完
 * （含 ≥3 层高的房子、垫了平台）的 tier3 城去核对：</p>
 * <ul>
 *   <li>G50：城占地内 {@code topSolid} = 城地坪高度，<b>且不等于</b>那一列房子的房顶高度；
 *       城占地内任何一列的高度都不许超过栅格给的地坪高度；地表色号只能是「地坪高度算出来的地形底色」；</li>
 *   <li>G51：城占地内所有列 {@code topSolid} 完全相等（±0），而<b>不打城市补丁的原始地形</b>
 *       在同一片区域里有起伏（不然这条门禁是空转）。</li>
 * </ul>
 *
 * <h2>为什么要先在棋盘上「找空地」</h2>
 * 一整个测试 JVM 共用一张沙盘，前面几条测试已经在棋盘上留了十来座城。这里不写死坐标，
 * 而是把整张棋盘按 4 格步长扫一遍，挑「离所有已有城最远」的那个点（门禁日志里会打印余量）。
 * 城址离别人远，栅格才不会被我这座城的邻居抢走，断言才有意义。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SpriteHeightmapGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 盖得起平台、圈得住房子的人口（tier3）。 */
    private static final int CITY_POPULATION = 250;

    /** 城心离最近的一座别人家的城至少要有这么远（Chebyshev，格），才敢说「城占地是我的」。 */
    private static final int MIN_CLEARANCE = 96;

    // ------------------------------------------------------------ G50

    /** G50：建筑不进高度图 —— 城占地内 {@code topSolid} = 地坪，且 ≠ 房顶。 */
    @GameTest(template = "empty", timeoutTicks = 3600)
    public static void city_floor_hides_buildings_in_heightmap(GameTestHelper helper) {
        Fixture fixture = buildCity(helper);
        CityFloorOverlay overlay = fixture.overlay();
        CityLayout.Plan plan = fixture.plan();
        SandboxHeightmap map = fixture.map();
        int floor = plan.plazaFloor();
        int seaLevel = fixture.seaLevel();

        helper.assertTrue(overlay.coveredColumns() > 0,
                "城地坪栅格是空的：城#" + fixture.cityId() + " 的占地没进高度图（列覆盖链没接上？）");
        helper.assertTrue(overlay.topAt(fixture.centerX(), fixture.centerZ()) == floor,
                "城心列的地坪高度 " + overlay.topAt(fixture.centerX(), fixture.centerZ())
                        + " 不等于规划地坪 " + floor + "（城址离别的城太近，栅格被抢了？）");

        // 房子立起来了，而高度图在它们脚底下仍然只报地坪
        int roofsChecked = 0;
        int highestRoof = Integer.MIN_VALUE;
        for (CityLayout.House house : plan.houses()) {
            int hx = (house.minX() + house.maxX()) / 2;
            int hz = (house.minZ() + house.maxZ()) / 2;
            int roof = highestSolid(fixture.sandbox(), hx, hz, floor + 64);
            if (roof <= floor || overlay.topAt(hx, hz) != floor) {
                continue;   // 房子还没铺完，或这一列被邻居的栅格抢走了
            }
            int top = map.topSolidAt(hx, hz);
            helper.assertTrue(top == floor, "高度图在房子 " + hx + "," + hz + " 报 topSolid=" + top
                    + "，应等于城地坪 " + floor);
            helper.assertTrue(top != roof, "高度图把房顶当成地面了：" + hx + "," + hz
                    + " 房顶在 y=" + roof + "，高度图报 " + top);
            roofsChecked++;
            highestRoof = Math.max(highestRoof, roof);
        }
        helper.assertTrue(roofsChecked >= 3,
                "只核到 " + roofsChecked + " 栋立起来的房子（要 ≥3 栋才说明城真的盖完了）");

        // 整片城占地：高度图必须逐列跟栅格一致，且任何一列都不许高过「栅格给的地坪」
        int half = CityPlots.floorHalf(plan.tier(), plan.platform() != null);
        int strayHigh = 0;
        int colored = 0;
        for (int dz = -half; dz <= half; dz++) {
            for (int dx = -half; dx <= half; dx++) {
                int x = fixture.centerX() + dx;
                int z = fixture.centerZ() + dz;
                int want = overlay.topAt(x, z);
                if (want == CityFloorOverlay.NONE) {
                    continue;
                }
                int top = map.topSolidAt(x, z);
                helper.assertTrue(top == want, "城占地内 " + x + "," + z + " 高度图报 " + top
                        + "，栅格给的是 " + want + "：高度图没跟城地坪走");
                if (top > floor) {
                    strayHigh++;
                }
                int wantColor = TerrainPalette.colorIndex(want + 1, seaLevel, TerrainPalette.patchNoise(x, z));
                helper.assertTrue(map.colorAt(x, z) == wantColor,
                        "城占地内 " + x + "," + z + " 的地表色号 " + map.colorAt(x, z)
                                + " 不是地坪高度算出来的 " + wantColor + "（建筑材质漏进高度图了？）");
                colored++;
            }
        }
        helper.assertTrue(strayHigh == 0, "城占地内有 " + strayHigh + " 列高过城地坪 " + floor);
        helper.assertTrue(colored > 0, "城占地内一列都没查到，栅格和高度图口径对不上");

        LOGGER.info("[worldbox-gametest] G50 城#{}@({},{}) tier{} 余量{} 地坪 y={}，核了 {} 栋房（最高房顶 y={}），"
                        + "{} 列全部 = 地坪、无建筑高度", fixture.cityId(), fixture.centerX(), fixture.centerZ(),
                plan.tier(), fixture.clearance(), floor, roofsChecked, highestRoof, colored);
        LOGGER.info("[worldbox-gametest] PASS {}", "city_floor_hides_buildings_in_heightmap");
        helper.succeed();
    }

    // ------------------------------------------------------------ G51

    /** G51：城地坪平整 —— 城占地内所有列 {@code topSolid} 相等（±0）。 */
    @GameTest(template = "empty", timeoutTicks = 3600)
    public static void city_floor_is_flat_in_heightmap(GameTestHelper helper) {
        Fixture fixture = buildCity(helper);
        CityLayout.Plan plan = fixture.plan();
        int floor = plan.plazaFloor();
        int half = CityPlots.floorHalf(plan.tier(), plan.platform() != null);
        helper.assertTrue(plan.platform() != null,
                "tier" + plan.tier() + " 的城市没垫平台，城占地口径要重新对齐（人口调大点）");

        // 原始地形（工厂算出来的，不打城市补丁）在同一片区域里有几级台阶：
        // 证明「平」不是这块地本来就平，而是城市把它压平的。
        SandboxHeightmap base = SandboxHeightmapFactory.build(fixture.sandbox(), fixture.map().size(),
                fixture.seaLevel());
        int core = Math.min(half, Math.max(8, fixture.clearance() - 76));
        int baseMin = Integer.MAX_VALUE;
        int baseMax = Integer.MIN_VALUE;
        for (int dz = -core; dz <= core; dz++) {
            for (int dx = -core; dx <= core; dx++) {
                int top = base.topSolidAt(fixture.centerX() + dx, fixture.centerZ() + dz);
                baseMin = Math.min(baseMin, top);
                baseMax = Math.max(baseMax, top);
            }
        }
        helper.assertTrue(baseMax > baseMin, "原始地形在城心 " + (2 * core + 1) + "² 内高差为 0（"
                + baseMin + "）：这块地本来就平，测不出「城市把它压平了」");

        // 打完补丁：城心一核必须是同一级台阶，且等于规划地坪
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        int columns = 0;
        for (int dz = -core; dz <= core; dz++) {
            for (int dx = -core; dx <= core; dx++) {
                int top = fixture.map().topSolidAt(fixture.centerX() + dx, fixture.centerZ() + dz);
                min = Math.min(min, top);
                max = Math.max(max, top);
                columns++;
            }
        }
        helper.assertTrue(min == max, "城占地内 topSolid 不平：最小 " + min + " / 最大 " + max
                + "（差 " + (max - min) + " 格，工单要求 ±0）");
        helper.assertTrue(min == floor, "城占地内的平台 y=" + min + "，规划地坪 " + floor);

        // 整片城占地：高度图逐列都跟栅格一致（被邻居抢走的列也必须是抢走那边的高度，不许是建筑高度）
        int halfMismatch = 0;
        for (int dz = -half; dz <= half; dz++) {
            for (int dx = -half; dx <= half; dx++) {
                int x = fixture.centerX() + dx;
                int z = fixture.centerZ() + dz;
                int want = fixture.overlay().topAt(x, z);
                if (want != CityFloorOverlay.NONE && fixture.map().topSolidAt(x, z) != want) {
                    halfMismatch++;
                }
            }
        }
        helper.assertTrue(halfMismatch == 0, "城占地内有 " + halfMismatch + " 列高度和图栅格对不上");

        LOGGER.info("[worldbox-gametest] G51 城#{}@({},{}) tier{} 余量{} 半径{}：城心 {} 列 topSolid 全部 {}，"
                        + "原始地形同一片区域在 {}~{} 之间起伏", fixture.cityId(), fixture.centerX(),
                fixture.centerZ(), plan.tier(), fixture.clearance(), half, columns, min, baseMin, baseMax);
        LOGGER.info("[worldbox-gametest] PASS {}", "city_floor_is_flat_in_heightmap");
        helper.succeed();
    }

    // ------------------------------------------------------------ 公共搭建

    /** 一座盖完的城 + 打好城市补丁的高度图。 */
    private record Fixture(ServerLevel sandbox, int cityId, CityLayout.Plan plan, SandboxHeightmap map,
                           CityFloorOverlay overlay, int seaLevel, int centerX, int centerZ,
                           int clearance) {}

    /**
     * 在棋盘上最空的地方盖一座 {@link #CITY_POPULATION} 人的城，铺完，喂好基础高度图，
     * 再等建造器把地坪栅格刷进高度图。
     */
    private static Fixture buildCity(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        if (sandbox == null) {
            throw new IllegalStateException("沙盘维度没注册出来");
        }
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        SandboxSim sim = SimHost.get(server);
        int[] spot = freeSpot(sim, params.size());
        int cx = spot[0];
        int cz = spot[1];
        int clearance = spot[2];
        if (clearance < MIN_CLEARANCE) {
            LOGGER.warn("[worldbox-gametest] 棋盘最空的地方也只有 {} 格余量（想要 {}），断言可能被邻居的城占了列",
                    clearance, MIN_CLEARANCE);
        }
        int cityId = forceCity(sim, cx, cz, CITY_POPULATION);

        CityLayout.Plan plan = null;
        for (int i = 0; i < 40 && plan == null; i++) {
            CityBuilder.tick(server, sandbox, sim);
            plan = CityBuilder.planOf(server, cityId);
        }
        if (plan == null) {
            throw new IllegalStateException("城#" + cityId + " 没规划出布局");
        }
        CityBuilder.flush(server, 8192);
        pumpChunks(sandbox);

        // 基础高度图的主线程缓存得先有：地坪重发任务不肯从后台线程读区块（见 CityBuilder.scheduleFloorBroadcast）。
        // 5 秒节流在这里没法等，直接用 rebuildFloorsNow 立刻重刷一次栅格 + 标高度图版本号。
        SandboxHeightmapSender.map(sandbox);
        CityBuilder.rebuildFloorsNow(server, sandbox);
        CityBuilder.tick(server, sandbox, sim);
        pumpChunks(sandbox);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        CityFloorOverlay floors = CityBuilder.floors(server);
        CityBuilder.FloorStats stats = CityBuilder.floorStats(server);
        LOGGER.info("[worldbox-gametest] 城#{}@({},{}) tier{} 余量{} 规划地坪{} 栅格half{} covered{} 列，"
                        + "城心栅格值 {}，广播 {} 次", cityId, cx, cz, plan.tier(), clearance,
                plan.plazaFloor(), CityPlots.floorHalf(plan.tier(), plan.platform() != null),
                floors.coveredColumns(), floors.topAt(cx, cz), stats.broadcasts());
        if (floors.topAt(cx, cz) != plan.plazaFloor()) {
            throw new IllegalStateException("城#" + cityId + " 的城心 (" + cx + "," + cz
                    + ") 不在地坪栅格上（栅格报 " + floors.topAt(cx, cz)
                    + "，规划地坪 " + plan.plazaFloor() + "）");
        }
        return new Fixture(sandbox, cityId, plan, map, floors,
                params.seaLevel(), cx, cz, clearance);
    }

    /**
     * 棋盘上离所有已有城最远的点（4 格步长扫一遍，Chebyshev 距离）。
     *
     * @return {@code {x, z, 余量}}
     */
    private static int[] freeSpot(SandboxSim sim, int boardSize) {
        int margin = 64;
        int bestX = boardSize / 2;
        int bestZ = boardSize / 2;
        int bestClearance = -1;
        for (int x = margin; x <= boardSize - margin; x += 4) {
            for (int z = margin; z <= boardSize - margin; z += 4) {
                int clearance = Integer.MAX_VALUE;
                for (City other : sim.cities()) {
                    int d = Math.max(Math.abs(x - other.x), Math.abs(z - other.z));
                    clearance = Math.min(clearance, d);
                }
                if (clearance > bestClearance) {
                    bestClearance = clearance;
                    bestX = x;
                    bestZ = z;
                }
            }
        }
        return new int[]{bestX, bestZ, Math.max(bestClearance, 0)};
    }

    /** 在沙盘里放一座指定人口的城，返回它的 id（复用开局生成的王国，不额外起 AI）。 */
    private static int forceCity(SandboxSim sim, int x, int z, int population) {
        int polity = sim.playerPolityId();
        if (polity == 0 && !sim.polities().isEmpty()) {
            polity = sim.polities().iterator().next().id;
        }
        return sim.foundCityForce(polity, x, z, population, "地坪测试城");
    }

    /** 这一列从 {@code fromY} 往下扫到的最高非空方块 y（没有就返回哨兵）。 */
    private static int highestSolid(ServerLevel level, int x, int z, int fromY) {
        int top = Math.min(fromY, CityLayout.MAX_Y);
        for (int y = top; y > CityLayout.MIN_Y - 1; y--) {
            if (!level.getBlockState(new BlockPos(x, y, z)).isAir()) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    /** 跟 CityBuildGameTest 一样手动泵区块管线：兑现预约票 + 排空主线程任务。 */
    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空
        }
    }
}