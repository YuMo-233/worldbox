package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.OrderService;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.god.SettleService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

/**
 * M5「世界盒子神级干预」的 GameTest（{@code ./gradlew runGameTestServer}）。
 *
 * <p>覆盖门禁 M5-4 ~ M5-7、M5-9。M5-4 工单要求 {@code sculpt at 512 <中心z> raise 8 8}：
 * 开局玩家城可能就在 (512,512)，所以这里沿 x=512 找一块远离所有城建筑足迹的空地再捏，
 * 断言口径不变（中心抬高 8、半径外 / 盘外不变、undo 逐格复原）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class M5GameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final int SCULPT_RADIUS = 8;
    private static final int SCULPT_AMOUNT = 8;

    // ------------------------------------------------------------ M5-4

    /** M5-4：sculpt at 512 中心z raise 8 8 —— 中心抬高 8、半径外不变、undo 逐格复原。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void m5_sculpt_raise_and_undo(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        SandboxSim sim = SimHost.get(server);
        int x = params.size() >= 1024 ? 512 : params.size() / 2;
        int z = findSculptSpot(sandbox, sim, params, x, SCULPT_RADIUS);
        SandboxHeightmap beforeMap = SandboxHeightmapSender.map(sandbox);
        int centerBefore = solidTop(sandbox, beforeMap, x, z);
        LOGGER.info("[worldbox-gametest] M5-4 捏地形选址 x={} z={} top={} cities={}",
                x, z, centerBefore, describeCities(sim));

        // 捏之前把圆内每一列 oldTop..oldTop+8 的方块状态全录下来，撤销后逐格比对。
        Map<Long, BlockState[]> beforeStates = new HashMap<>();
        List<int[]> columns = columnsInCircle(x, z, SCULPT_RADIUS);
        for (int[] column : columns) {
            int top = beforeMap.topSolidAt(column[0], column[1]);
            BlockState[] states = new BlockState[SCULPT_AMOUNT + 1];
            for (int i = 0; i <= SCULPT_AMOUNT; i++) {
                states[i] = sandbox.getBlockState(new BlockPos(column[0], top + i, column[1]));
            }
            beforeStates.put(key(column[0], column[1]), states);
        }
        int outsideBefore = solidTop(sandbox, beforeMap, x + SCULPT_RADIUS + 4, z);

        long sequenceBefore = SculptService.resendSeq(server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "worldbox sculpt at " + x + " " + z + " raise " + SCULPT_RADIUS + " " + SCULPT_AMOUNT);
        SculptService.flush(server, 1000);
        if (SculptService.lastPlan(server) == null) {
            throw new AssertionError("M5-4 sculpt 指令没有留下规划（指令可能没执行）");
        }
        if (SculptService.pending(server) != 0) {
            throw new AssertionError("M5-4 捏完还有 " + SculptService.pending(server) + " 列没铺");
        }
        if (SculptService.resendSeq(server) != sequenceBefore + 1) {
            throw new AssertionError("M5-4 重发序号没 +1：before=" + sequenceBefore
                    + " after=" + SculptService.resendSeq(server));
        }

        int centerAfter = solidTop(sandbox, beforeMap, x, z);
        if (centerAfter != centerBefore + SCULPT_AMOUNT) {
            throw new AssertionError("M5-4 中心列高度应为 " + (centerBefore + SCULPT_AMOUNT)
                    + "，实际 " + centerAfter);
        }
        if (solidTop(sandbox, beforeMap, x + SCULPT_RADIUS + 4, z) != outsideBefore) {
            throw new AssertionError("M5-4 半径外的列被改了");
        }
        SculptPlan.Result plan = SculptService.lastPlan(server);
        if (plan == null || plan.columns().isEmpty()) {
            throw new AssertionError("M5-4 没有留下 sculpt 规划");
        }
        if (plan.clamped() != 0) {
            throw new AssertionError("M5-4 选的中心点不该碰到夹紧边界，clamped=" + plan.clamped());
        }
        LOGGER.info("[worldbox-gametest] M5-4 抬高后中心={} 半径外={} 改了 {} 列",
                centerAfter, outsideBefore, plan.changedColumns());

        int undoResultDepth = SculptService.undoDepth(server);
        if (undoResultDepth != 1) {
            throw new AssertionError("M5-4 捏完撤销栈应为 1，实际 " + undoResultDepth);
        }
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "worldbox sculpt undo");
        SculptService.flush(server, 1000);
        if (SculptService.undoDepth(server) != 0) {
            throw new AssertionError("M5-4 撤销后栈深应为 0，实际 " + SculptService.undoDepth(server));
        }
        if (solidTop(sandbox, beforeMap, x, z) != centerBefore) {
            throw new AssertionError("M5-4 撤销后中心列没复原");
        }
        for (int[] column : columns) {
            BlockState[] states = beforeStates.get(key(column[0], column[1]));
            int top = beforeMap.topSolidAt(column[0], column[1]);
            for (int i = 0; i <= SCULPT_AMOUNT; i++) {
                BlockState now = sandbox.getBlockState(new BlockPos(column[0], top + i, column[1]));
                if (!now.equals(states[i])) {
                    throw new AssertionError("M5-4 撤销后 (" + column[0] + "," + (top + i) + ","
                            + column[1] + ") 没复原：原 " + states[i] + "，现 " + now);
                }
            }
        }
        if (solidTop(sandbox, beforeMap, x + SCULPT_RADIUS + 4, z) != outsideBefore) {
            throw new AssertionError("M5-4 撤销把半径外的列改了");
        }
        LOGGER.info("[worldbox-gametest] PASS m5_sculpt_raise_and_undo");
        helper.succeed();
    }

    // ------------------------------------------------------------ M5-7

    /** M5-7：sculpt 后高度图重发序号递增，新高度图中心列高度和真方块一致。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void m5_sculpt_resends_heightmap(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        SandboxSim sim = SimHost.get(server);
        int x = params.size() >= 1024 ? 512 : params.size() / 2;
        int z = findSculptSpot(sandbox, sim, params, x, 4);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int oldTop = solidTop(sandbox, map, x, z);
        long before = SculptService.resendSeq(server);

        SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                x, z, 4, SculptPlan.Mode.RAISE, 2);
        if (!submission.ok()) {
            throw new AssertionError("M5-7 捏地形失败：" + submission.message());
        }
        SculptService.flush(server, 1000);
        long after = SculptService.resendSeq(server);
        if (after != before + 1) {
            throw new AssertionError("M5-7 重发序号应为 " + (before + 1) + "，实际 " + after);
        }
        SandboxHeightmap sent = SculptService.lastHeightmap(server);
        if (sent == null) {
            throw new AssertionError("M5-7 没有留下重发的高度图");
        }
        if (sent.size() != params.size()) {
            throw new AssertionError("M5-7 重发高度图尺寸 " + sent.size() + " ≠ 沙盘 " + params.size());
        }
        int mapTop = sent.topSolidAt(x, z);
        int realTop = solidTop(sandbox, map, x, z);
        if (mapTop != realTop) {
            throw new AssertionError("M5-7 高度图中心列 top=" + mapTop + "，真方块 top=" + realTop);
        }
        if (mapTop != oldTop + 2) {
            throw new AssertionError("M5-7 中心列应抬 2 格：old=" + oldTop + " map=" + mapTop);
        }
        LOGGER.info("[worldbox-gametest] M5-7 重发 seq={} 高度图中心={} 真方块={}",
                after, mapTop, realTop);
        // 还原地形，别把 +2 格留给后面的用例（GameTest 共用一个沙盘维度）。
        SculptService.undo(server.createCommandSourceStack());
        SculptService.flush(server, 1000);
        LOGGER.info("[worldbox-gametest] PASS m5_sculpt_resends_heightmap");
        helper.succeed();
    }

    // ------------------------------------------------------------ M5-5

    /** M5-5：settle 放移民建城 → 城市数 +1、归属玩家王国、CityBuilder 铺出至少 100 格城材质。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void m5_settle_founds_city(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        SandboxSim sim = SimHost.get(server);
        int[] spot = findSettleSpot(sim, params);
        int citiesBefore = sim.cities().size();
        int playerPolity = sim.playerPolityId();
        LOGGER.info("[worldbox-gametest] M5-5 建城选址 ({},{}) 现有城 {} 座，玩家王国 #{}",
                spot[0], spot[1], citiesBefore, playerPolity);

        SettleService.Outcome outcome = SettleService.settle(server.createCommandSourceStack(),
                spot[0], spot[1], "M5新城", null);
        if (!outcome.ok()) {
            throw new AssertionError("M5-5 建城失败：" + outcome.message());
        }
        if (sim.cities().size() != citiesBefore + 1) {
            throw new AssertionError("M5-5 城市数应 +1：before=" + citiesBefore
                    + " after=" + sim.cities().size());
        }
        City city = sim.city(outcome.cityId());
        if (city == null) {
            throw new AssertionError("M5-5 回执里的城 #" + outcome.cityId() + " 不存在");
        }
        if (city.polityId != sim.playerPolityId() || city.polityId == 0) {
            throw new AssertionError("M5-5 新城应归属玩家王国 #" + sim.playerPolityId()
                    + "，实际 #" + city.polityId);
        }
        LOGGER.info("[worldbox-gametest] M5-5 城 #{}「{}」@({},{}) 国#{} 人口{}",
                city.id, city.name, city.x, city.z, city.polityId, city.population);

        // 建完 CityBuilder 只 tick 了一次，这里把建造器跑到这座城铺完（工单：跑 tick 到铺完）。
        int guard = 0;
        while (guard++ < 200) {
            CityBuilder.tick(server, sandbox, sim);
            CityBuilder.flush(server, 20);
            CityLayout.Plan plan = CityBuilder.planOf(server, city.id);
            if (plan != null && CityBuilder.placedOf(server, city.id) >= plan.blockCount()
                    && CityBuilder.stats(server).queued() == 0) {
                break;
            }
        }
        int placed = CityBuilder.placedOf(server, city.id);
        CityLayout.Plan finalPlan = CityBuilder.planOf(server, city.id);
        if (finalPlan == null) {
            throw new AssertionError("M5-5 城 #" + city.id + " 没有规划");
        }

        // 门禁口径：取 plan 的键位集合，数其中的非空气方块 ≥ 100，且这些方块都属于该城 tier 的材质族。
        Set<Block> palette = paletteBlocks(CityMaterial.of(city.tier));
        int nonAir = 0;
        int notPalette = 0;
        BlockState mismatch = null;
        for (Long packed : finalPlan.blocks().keySet()) {
            BlockPos pos = BlockPos.of(packed);
            BlockState now = sandbox.getBlockState(pos);
            if (now.isAir()) {
                continue;
            }
            nonAir++;
            if (!palette.contains(now.getBlock())) {
                notPalette++;
                if (mismatch == null) {
                    mismatch = now;
                }
            }
        }
        if (nonAir < 100) {
            throw new AssertionError("M5-5 plan 键位里只有 " + nonAir + " 格非空气方块，少于 100");
        }
        if (notPalette != 0) {
            throw new AssertionError("M5-5 有 " + notPalette + " 格不是城材质族，例如 " + mismatch);
        }
        LOGGER.info("[worldbox-gametest] M5-5 铺完 {} 格，plan 键位非空气 {} 格", placed, nonAir);
        LOGGER.info("[worldbox-gametest] PASS m5_settle_founds_city");
        helper.succeed();
    }

    // ------------------------------------------------------------ M5-6

    /** M5-6：order attack → 20 tick 内 armies() 出现 marching==true 且 targetCityId 正确。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void m5_order_attack_creates_marching_army(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        SculptService.reset(server);

        SandboxSim sim = SimHost.get(server);
        int[] spot = findFreeSpot(sim, params);
        int playerPolity = sim.playerPolityId();
        if (playerPolity == 0) {
            playerPolity = sim.foundPolity("M5玩家国", 0xFF4FA3FF);
            sim.setPlayerPolity(playerPolity);
        }
        int attackerId = sim.foundCityForce(playerPolity, spot[0], spot[1], 300, "M5攻击城");
        City target = null;
        for (City candidate : sim.cities()) {
            if (candidate.id != attackerId && candidate.polityId != playerPolity) {
                target = candidate;
                break;
            }
        }
        if (target == null) {
            int enemyPolity = sim.foundPolity("M5敌国", 0xFFFF6B4A);
            int[] enemySpot = findFreeSpot(sim, params);
            int targetId = sim.foundCityForce(enemyPolity, enemySpot[0], enemySpot[1], 100, "M5敌城");
            target = sim.city(targetId);
        }
        City attacker = sim.city(attackerId);
        LOGGER.info("[worldbox-gametest] M5-6 攻方 #{} @({},{}) 兵{} → 守方 #{} @({},{})",
                attacker.id, attacker.x, attacker.z, attacker.troops, target.id, target.x, target.z);

        OrderService.Outcome outcome = OrderService.attack(server.createCommandSourceStack(),
                attackerId, target.id);
        if (!outcome.ok()) {
            throw new AssertionError("M5-6 下令失败：" + outcome.message());
        }
        if (outcome.troops() <= 0) {
            throw new AssertionError("M5-6 回话里兵力数字不对：" + outcome.troops());
        }

        boolean seen = false;
        for (int tick = 0; tick <= 20 && !seen; tick++) {
            for (Army army : SimHost.view(server).armies()) {
                if (army.homeCityId == attackerId && army.targetCityId == target.id && army.marching) {
                    seen = true;
                    LOGGER.info("[worldbox-gametest] M5-6 tick={} 军 #{} 兵力{} 目标#{} 行军中",
                            tick, army.id, army.strength, army.targetCityId);
                    break;
                }
            }
            if (!seen) {
                SimHost.advance(server, 1);
            }
        }
        if (!seen) {
            throw new AssertionError("M5-6 20 tick 内没看到 marching 且目标正确的军队");
        }
        LOGGER.info("[worldbox-gametest] PASS m5_order_attack_creates_marching_army");
        helper.succeed();
    }

    // ------------------------------------------------------------ M5-9

    /** M5-9：非 op 执行 sculpt / settle / order 一律回「只有裁判能动这个世界」，世界无变化。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void m5_non_op_cannot_touch_world(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        SculptService.reset(server);

        SandboxSim sim = SimHost.get(server);
        int[] spot = findFreeSpot(sim, params);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int topBefore = solidTop(sandbox, map, spot[0], spot[1]);
        int citiesBefore = sim.cities().size();
        int armiesBefore = sim.armies().size();
        int undoBefore = SculptService.undoDepth(server);

        var low = server.createCommandSourceStack().withPermission(0).withSuppressedOutput();
        SculptService.Submission sculpt = SculptService.submit(low, spot[0], spot[1],
                4, SculptPlan.Mode.RAISE, 4);
        if (sculpt.ok() || !GodTools.DENY_MESSAGE.equals(sculpt.message())) {
            throw new AssertionError("M5-9 sculpt 应拒绝并回「" + GodTools.DENY_MESSAGE + "」，实际 "
                    + sculpt.ok() + " / " + sculpt.message());
        }
        SettleService.Outcome settle = SettleService.settle(low, spot[0], spot[1], "非法城", null);
        if (settle.ok() || !GodTools.DENY_MESSAGE.equals(settle.message())) {
            throw new AssertionError("M5-9 settle 应拒绝并回「" + GodTools.DENY_MESSAGE + "」，实际 "
                    + settle.ok() + " / " + settle.message());
        }
        int someCity = sim.cities().isEmpty() ? 1 : sim.cities().iterator().next().id;
        int someTarget = someCity + 1;
        for (City city : sim.cities()) {
            if (city.id != someCity) {
                someTarget = city.id;
                break;
            }
        }
        OrderService.Outcome expand = OrderService.expand(low, someCity);
        if (expand.ok() || !GodTools.DENY_MESSAGE.equals(expand.message())) {
            throw new AssertionError("M5-9 order expand 应拒绝并回「" + GodTools.DENY_MESSAGE + "」，实际 "
                    + expand.ok() + " / " + expand.message());
        }
        OrderService.Outcome attack = OrderService.attack(low, someCity, someTarget);
        if (attack.ok() || !GodTools.DENY_MESSAGE.equals(attack.message())) {
            throw new AssertionError("M5-9 order attack 应拒绝并回「" + GodTools.DENY_MESSAGE + "」，实际 "
                    + attack.ok() + " / " + attack.message());
        }

        if (solidTop(sandbox, map, spot[0], spot[1]) != topBefore) {
            throw new AssertionError("M5-9 非 op 之后方块被改了");
        }
        if (sim.cities().size() != citiesBefore) {
            throw new AssertionError("M5-9 非 op 之后城市数变了");
        }
        if (sim.armies().size() != armiesBefore) {
            throw new AssertionError("M5-9 非 op 之后军队数变了");
        }
        if (SculptService.undoDepth(server) != undoBefore) {
            throw new AssertionError("M5-9 非 op 之后撤销栈变了");
        }
        LOGGER.info("[worldbox-gametest] M5-9 四个入口都回了「{}」，世界无变化",
                GodTools.DENY_MESSAGE);
        LOGGER.info("[worldbox-gametest] PASS m5_non_op_cannot_touch_world");
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    /**
     * 沿固定的 x 找一块捏地形空地：离所有城的建筑足迹至少 radius+6 格，中心实际地表和高度图一致、
     * 抬高 8 格不会碰到上限。
     */
    private static int findSculptSpot(ServerLevel sandbox, SandboxSim sim, SandboxParams params,
                                      int x, int radius) {
        int size = params.size();
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = Math.max(64, radius + 8);
        for (int z = margin; z < size - margin; z += 4) {
            if (tooCloseToCity(sim, x, z, radius + 6)) {
                continue;
            }
            int top = map.topSolidAt(x, z);
            if (top < minTop + 2 || top > maxTop - SCULPT_AMOUNT - 2) {
                continue;
            }
            if (solidTop(sandbox, map, x, z) != top) {
                continue;
            }
            return z;
        }
        throw new IllegalStateException("找不到合适的捏地形空地（x=" + x + "，cities="
                + describeCities(sim) + "）");
    }

    /** 找一块能建城的地方：离现有城远、地形可建城。 */
    private static int[] findSettleSpot(SandboxSim sim, SandboxParams params) {
        int size = params.size();
        int gap = 180;
        for (int z = 96; z < size - 96; z += 16) {
            for (int x = 96; x < size - 96; x += 16) {
                if (tooCloseToCity(sim, x, z, 0)) {
                    continue;
                }
                boolean far = true;
                for (City city : sim.cities()) {
                    if (Math.abs(city.x - x) < gap && Math.abs(city.z - z) < gap) {
                        far = false;
                        break;
                    }
                }
                if (far && sim.isSettleable(x, z)) {
                    return new int[]{x, z};
                }
            }
        }
        throw new IllegalStateException("找不到能建城的空地（cities=" + describeCities(sim) + "）");
    }

    /** 和 CityBuildGameTest 同款：离所有城足够远的空地。 */
    private static int[] findFreeSpot(SandboxSim sim, SandboxParams params) {
        int gap = 180;
        int margin = 96;
        int size = params.size();
        for (int z = margin; z <= size - margin; z += 32) {
            for (int x = margin; x <= size - margin; x += 32) {
                boolean free = true;
                for (City city : sim.cities()) {
                    if (Math.abs(city.x - x) < gap && Math.abs(city.z - z) < gap) {
                        free = false;
                        break;
                    }
                }
                if (free) {
                    return new int[]{x, z};
                }
            }
        }
        return new int[]{size / 2 + size / 4, size / 2 + size / 4};
    }

    /**
     * 城的建筑足迹（{@link CityLayout#wallRadius} 再 +2 余量，和 SculptService.cityGuard 同口径）
     * 往外扩 {@code extra} 格后，点是否落在里面。
     */
    private static boolean tooCloseToCity(SandboxSim sim, int x, int z, int extra) {
        for (City city : sim.cities()) {
            int radius = CityLayout.wallRadius(city.tier) + 2 + extra;
            if (Math.abs(city.x - x) <= radius && Math.abs(city.z - z) <= radius) {
                return true;
            }
        }
        return false;
    }

    /**
     * 真实地表的「最高固体方块 y」。用 {@link BlockState#isSolid()} 跳过草/花这类非固体装饰，
     * 口径和高度图一致。只在高度图读数附近上下扫，避免全列扫描。
     */
    private static int solidTop(ServerLevel sandbox, SandboxHeightmap map, int x, int z) {
        int probe = map.topSolidAt(x, z);
        int from = Math.min(sandbox.getMaxBuildHeight() - 1, probe + 16);
        int to = Math.max(sandbox.getMinBuildHeight(), probe - 16);
        for (int y = from; y >= to; y--) {
            if (sandbox.getBlockState(new BlockPos(x, y, z)).isSolid()) {
                return y;
            }
        }
        return probe;
    }

    private static List<int[]> columnsInCircle(int centerX, int centerZ, int radius) {
        List<int[]> columns = new ArrayList<>();
        int radiusSq = radius * radius;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz <= radiusSq) {
                    columns.add(new int[]{centerX + dx, centerZ + dz});
                }
            }
        }
        return columns;
    }

    private static Set<Block> paletteBlocks(CityMaterial.Palette palette) {
        Set<Block> blocks = new HashSet<>();
        blocks.add(palette.foundation().getBlock());
        blocks.add(palette.floorA().getBlock());
        blocks.add(palette.floorB().getBlock());
        blocks.add(palette.wall().getBlock());
        blocks.add(palette.wallAccent().getBlock());
        blocks.add(palette.post().getBlock());
        blocks.add(palette.road().getBlock());
        blocks.add(palette.plazaAccent().getBlock());
        blocks.add(palette.roofFull().getBlock());
        blocks.add(palette.roofStair().getBlock());
        blocks.add(palette.door().getBlock());
        blocks.add(palette.window().getBlock());
        blocks.add(palette.fence().getBlock());
        blocks.add(palette.light().getBlock());
        // 城的农田是 CityLayout 直接放的（不在 CityMaterial 调色板里）：耕地 / 小麦 / 水渠。
        blocks.add(Blocks.FARMLAND);
        blocks.add(Blocks.WHEAT);
        blocks.add(Blocks.WATER);
        // 城里的家具/装饰（CityLayout 直接放的，不在调色板里）。
        blocks.add(Blocks.CRAFTING_TABLE);
        blocks.add(Blocks.FURNACE);
        blocks.add(Blocks.TORCH);
        blocks.add(Blocks.WALL_TORCH);
        blocks.add(Blocks.RED_WOOL);
        blocks.add(Blocks.RED_CARPET);
        blocks.add(Blocks.RED_BED);
        return blocks;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static String describeCities(SandboxSim sim) {
        StringBuilder sb = new StringBuilder("{");
        for (City city : sim.cities()) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append('#').append(city.id).append("@(").append(city.x).append(',')
                    .append(city.z).append(")t").append(city.tier);
        }
        return sb.append('}').toString();
    }
}
