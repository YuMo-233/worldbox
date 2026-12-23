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
import net.minecraft.world.level.block.DoublePlantBlock;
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
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * M5「世界盒子神级干预」的 GameTest（{@code ./gradlew runGameTestServer}）。
 *
 * <p>覆盖门禁 M5-4 ~ M5-7、M5-9。用例不许写死坐标：棋盘可能是
 * {@code [sandbox] size = 512} 也可能是 1024，开局的城市（玩家城 + AI 环形王国，
 * 加上前面用例自己造的城）位置随种子和棋盘尺寸变，所以每个用例的落点一律从
 * 模拟层的真实数据现算 —— 读 {@code sim.cities()} 的中心与 {@code territoryRadius()}，
 * 再扫整张棋盘挑「离所有城都够远、而且地表干净得能逐格复原」的位置。</p>
 *
 * <p>同一个 GameTest 批次里所有用例共用一个沙盘维度，方块和城市会互相留着，
 * 所以选点必须按「当前」的城市集合算，而且找不到时按离城最远退让，不做固定坐标兜底。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class M5GameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final int SCULPT_RADIUS = 8;
    private static final int SCULPT_AMOUNT = 8;
    /** 捏地形 / 选新城位时，离城中心至少要留出「领地半径 + 这么多格」。 */
    private static final int CITY_KEEP_OUT = 16;
    /** 新城候选位之间至少隔这么多格。 */
    private static final int SETTLE_SPACING = 100;
    /** 扫棋盘的步长（找落点用，不要求逐格）。 */
    private static final int SPOT_STEP = 8;
    /** 便宜筛选过关的候选点里，最多真正去读方块验证多少个（读方块比算距离贵得多）。 */
    private static final int SPOT_VERIFY_LIMIT = 48;

    // ------------------------------------------------------------ M5-4

    /** M5-4：sculpt at 512 中心z raise 8 8 —— 中心抬高 8、半径外不变、undo 逐格复原。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void m5_sculpt_raise_and_undo(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 前置：沙盘从刚生成的状态起算。上一条用例留在板子上的雕塑方块不重建就会越比越偏。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        SimControl sim = SimHost.control(server);
        int[] spot = findSculptSpot(sandbox, sim, params, SCULPT_RADIUS);
        int x = spot[0];
        int z = spot[1];
        SandboxHeightmap beforeMap = SandboxHeightmapSender.map(sandbox);
        int centerBefore = solidTop(sandbox, beforeMap, x, z);

        // 门禁要求撤销「按 BlockState 原样写回」，只写 air 的话双半方块会悄悄丢一半。
        // 所以圆内自己种一棵 tall_grass（下半在 top+1、上半在 top+2），基线在种完之后录，
        // 撤销后必须逐格还原成这棵草 —— 这是 M5-4 对双半方块的覆盖。
        plantTallGrass(sandbox, beforeMap, x, z);

        // 捏之前把圆内每一列 top..top+8 的方块状态全录下来，撤销后逐格比对。
        Map<Long, BlockState[]> beforeStates = new HashMap<>();
        Map<Long, Integer> tops = new HashMap<>();
        List<int[]> columns = columnsInCircle(x, z, SCULPT_RADIUS);
        for (int[] column : columns) {
            int top = solidTop(sandbox, beforeMap, column[0], column[1]);
            tops.put(key(column[0], column[1]), top);
            BlockState[] states = new BlockState[SCULPT_AMOUNT + 1];
            for (int i = 0; i <= SCULPT_AMOUNT; i++) {
                states[i] = sandbox.getBlockState(new BlockPos(column[0], top + i, column[1]));
            }
            beforeStates.put(key(column[0], column[1]), states);
        }
        int outsideBefore = solidTop(sandbox, beforeMap, x + SCULPT_RADIUS + 4, z);
        LOGGER.info("[worldbox-gametest] M5-4 捏地形选址 x={} z={} top={} cities={}",
                x, z, centerBefore, describeCities(sim));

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

        int centerAfter = solidTop(sandbox, SandboxHeightmapSender.map(sandbox), x, z);
        if (centerAfter != centerBefore + SCULPT_AMOUNT) {
            throw new AssertionError("M5-4 中心列高度应为 " + (centerBefore + SCULPT_AMOUNT)
                    + "，实际 " + centerAfter);
        }
        if (solidTop(sandbox, SandboxHeightmapSender.map(sandbox), x + SCULPT_RADIUS + 4, z)
                != outsideBefore) {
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
        if (solidTop(sandbox, SandboxHeightmapSender.map(sandbox), x, z) != centerBefore) {
            throw new AssertionError("M5-4 撤销后中心列没复原");
        }
        for (int[] column : columns) {
            BlockState[] states = beforeStates.get(key(column[0], column[1]));
            int top = tops.get(key(column[0], column[1]));
            for (int i = 0; i <= SCULPT_AMOUNT; i++) {
                BlockState now = sandbox.getBlockState(new BlockPos(column[0], top + i, column[1]));
                if (!now.equals(states[i])) {
                    throw new AssertionError("M5-4 撤销后 (" + column[0] + "," + (top + i) + ","
                            + column[1] + ") 没复原：原 " + states[i] + "，现 " + now);
                }
            }
        }
        if (solidTop(sandbox, SandboxHeightmapSender.map(sandbox), x + SCULPT_RADIUS + 4, z)
                != outsideBefore) {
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
        // 前置：同上，先把沙盘恢复成刚生成的样子再捏地形。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        SimControl sim = SimHost.control(server);
        int[] spot = findSculptSpot(sandbox, sim, params, 4);
        int x = spot[0];
        int z = spot[1];
        // 这里只用得到 top（solidTop 会自己按列真读 ±16 格复核），覆盖色用不上。改走 523 的免读世界
        // 取图：1024 档全盘真读要在主线程当场生成 4096 个区块，一次就是 90 秒，看门狗直接判死。
        SandboxHeightmap map = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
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

    /** M5-5：settle 放移民建城 → 城市数 +1、新城落在候选位里、归属玩家王国、CityBuilder 铺出至少 100 格城材质。 */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void m5_settle_founds_city(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);

        // 先把前面用例留下的房子铲了：不铲的话同一批次的旧建筑会落在新城的规划键位上，
        // 「铺出来的都是这座城的材质族」这条断言会被别人的方块污染。
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);

        SimControl sim = SimHost.control(server);
        List<int[]> candidates = findSettleSpots(sim, params, 3);
        if (candidates.size() < 3) {
            throw new AssertionError("M5-5 棋盘 " + params.size() + "×" + params.size()
                    + " 上凑不出 3 个互距 ≥ " + Math.max(SETTLE_SPACING, sim.settleMinDistance())
                    + " 格的可建位，只找到 " + candidates.size() + " 个（cities=" + describeCities(sim) + "）");
        }
        int[] spot = candidates.get(0);
        int citiesBefore = sim.cities().size();
        int playerPolity = sim.playerPolityId();
        LOGGER.info("[worldbox-gametest] M5-5 候选建城位 {} 个，取 ({},{})；现有城 {} 座，玩家王国 #{}",
                candidates.size(), spot[0], spot[1], citiesBefore, playerPolity);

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
        boolean inCandidates = false;
        for (int[] candidate : candidates) {
            if (candidate[0] == city.x && candidate[1] == city.z) {
                inCandidates = true;
                break;
            }
        }
        if (!inCandidates) {
            throw new AssertionError("M5-5 新城 #" + city.id + " 落在 (" + city.x + "," + city.z
                    + ")，不在候选位集合里");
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

        // 门禁口径（Item 448 返工）：取 plan 的键位集合，数其中的非空气方块 ≥ 100；
        // 宅基地整列（任意高度）允许 ArchiGenX 原生材质：房屋不再逐格折算回 CityMaterial 调色板，
        // 而楼梯/屋檐/门廊这类附属结构会横向伸出墙身，按格锁高度会把它们误判成违规，故按「列」豁免；
        // 宅基地以外的城地块（地坪/道路/围墙/王宫等）仍必须落在该城 tier 的材质族内。
        Set<Block> palette = paletteBlocks(CityMaterial.of(city.tier), city.tier);
        Set<Long> houseColumns = new HashSet<>();
        for (CityLayout.House house : finalPlan.houses()) {
            for (int z = house.minZ(); z < house.minZ() + house.size(); z++) {
                for (int x = house.minX(); x < house.minX() + house.size(); x++) {
                    houseColumns.add(BlockPos.asLong(x, 0, z));
                }
            }
        }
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
            if (!palette.contains(now.getBlock()) && !houseColumns.contains(BlockPos.asLong(pos.getX(), 0, pos.getZ()))) {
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
            throw new AssertionError("M5-5 有 " + notPalette + " 格不是城材质族（且不在房屋宅基地内），例如 " + mismatch);
        }
        LOGGER.info("[worldbox-gametest] M5-5 铺完 {} 格，plan 键位非空气 {} 格", placed, nonAir);
        LOGGER.info("[worldbox-gametest] PASS m5_settle_founds_city");
        // 世界跨用例共用：本用例铺的城要还原，别把地形类门禁踩红。
        CityBuilder.clearAll(server);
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

        SimControl sim = SimHost.control(server);
        int[] spot = findOpenSpot(sim, params);
        int playerPolity = sim.playerPolityId();
        if (playerPolity == 0) {
            playerPolity = sim.foundPolity("M5玩家国", 0xFF4FA3FF);
            sim.setPlayerPolity(playerPolity);
        }
        int attackerId = sim.foundCityForce(playerPolity, spot[0], spot[1], 300, "M5攻击城");
        City attacker = sim.city(attackerId);
        City target = nearestOtherCity(sim, playerPolity, attackerId, attacker);
        if (target == null) {
            int enemyPolity = sim.foundPolity("M5敌国", 0xFFFF6B4A);
            int[] enemySpot = findOpenSpot(sim, params);
            int targetId = sim.foundCityForce(enemyPolity, enemySpot[0], enemySpot[1], 100, "M5敌城");
            target = sim.city(targetId);
        }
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

        SimControl sim = SimHost.control(server);
        int[] spot = findOpenSpot(sim, params);
        // 这里只用得到 top（solidTop 会自己按列真读 ±16 格复核），覆盖色用不上。改走 523 的免读世界
        // 取图：1024 档全盘真读要在主线程当场生成 4096 个区块，一次就是 90 秒，看门狗直接判死。
        SandboxHeightmap map = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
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
     * 扫整张棋盘挑捏地形空地，全部按模拟层的真实数据算：
     * 圆心到每座城的距离要扣掉「领地半径 / 建筑足迹取大者 + {@link #CITY_KEEP_OUT}」，再扣掉圆半径还富余；
     * 圆内每列地表都必须是实心、高度在允许区间、而且真实方块和高度图读数一致。
     * 从离城最远的地方开始验证，验证不合格就换下一个；一个合格的都没有时，退让到离城最远的那个点
     * （仍然是扫出来的，不是写死的坐标），并把退让原因打进日志。
     */
    private static int[] findSculptSpot(ServerLevel sandbox, SimControl sim, SandboxParams params,
                                        int radius) {
        // 这里只用得到 top（solidTop 会自己按列真读 ±16 格复核），覆盖色用不上。改走 523 的免读世界
        // 取图：1024 档全盘真读要在主线程当场生成 4096 个区块，一次就是 90 秒，看门狗直接判死。
        SandboxHeightmap map = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        List<int[]> ranked = rankSpots(sim, params, radius);
        int verified = 0;
        for (int[] spot : ranked) {
            if (verified++ >= SPOT_VERIFY_LIMIT) {
                break;
            }
            if (circleIsClean(sandbox, map, spot[0], spot[1], radius, minTop, maxTop)) {
                return new int[]{spot[0], spot[1]};
            }
        }
        if (ranked.isEmpty()) {
            throw new IllegalStateException("整张 " + params.size() + "×" + params.size()
                    + " 棋盘上找不到离所有城都够远的捏地形空地（cities=" + describeCities(sim) + "）");
        }
        int[] fallback = ranked.get(0);
        LOGGER.warn("[worldbox-gametest] 没有完全干净的地形落点，退让到离城最远的 ({},{})（cities={}）",
                fallback[0], fallback[1], describeCities(sim));
        return new int[]{fallback[0], fallback[1]};
    }

    /**
     * 全盘扫描，按「离城的余量」从大到小排出候选落点。余量 = 到每座城的距离 - 城的禁入半径 - 圆半径，
     * 取所有城里最小的那个。没有城时所有点余量都一样，按扫描顺序。
     */
    private static List<int[]> rankSpots(SimControl sim, SandboxParams params, int radius) {
        int size = params.size();
        int margin = Math.max(radius + 1, Math.min(size / 2, radius + 8));
        List<int[]> ranked = new ArrayList<>();
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int room = clearance(sim, x, z, radius);
                if (room < 0) {
                    continue;
                }
                ranked.add(new int[]{x, z, room});
            }
        }
        ranked.sort((a, b) -> Integer.compare(b[2], a[2]));
        return ranked;
    }

    /** 以 (x,z) 为圆心、半径 radius 画圆，离最近一座城的余量（已扣掉城的禁入半径和圆半径）。 */
    private static int clearance(SimControl sim, int x, int z, int radius) {
        int best = Integer.MAX_VALUE / 2;
        for (City city : sim.cities()) {
            int keepOut = cityKeepOut(city) + radius;
            best = Math.min(best, (int) Math.round(Math.hypot(city.x - x, city.z - z)) - keepOut);
        }
        return best;
    }

    /** 一座城的禁入半径：领地半径和建筑足迹取大的，再加 {@link #CITY_KEEP_OUT} 格余量。 */
    private static int cityKeepOut(City city) {
        return Math.max(city.territoryRadius(), CityLayout.wallRadius(city.tier) + 2) + CITY_KEEP_OUT;
    }

    /** 圆内每列都能捏：地表是实心、真实方块和高度图读数一致、抬高 {@link #SCULPT_AMOUNT} 格不撞上限。 */
    private static boolean circleIsClean(ServerLevel sandbox, SandboxHeightmap map, int centerX, int centerZ,
                                         int radius, int minTop, int maxTop) {
        for (int[] column : columnsInCircle(centerX, centerZ, radius)) {
            int mapTop = map.topSolidAt(column[0], column[1]);
            if (mapTop < minTop + 2 || mapTop > maxTop - SCULPT_AMOUNT - 2) {
                return false;
            }
            if (solidTop(sandbox, map, column[0], column[1]) != mapTop) {
                return false;
            }
            if (!sandbox.getBlockState(new BlockPos(column[0], mapTop, column[1])).isSolid()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 找一组新城候选位：每个位都必须地形可建（{@link SimControl#isSettleable}）、离每座城至少
     * {@code max(settleMinDistance, 城的禁入半径)}，而且候选位互相隔 {@link #SETTLE_SPACING} 格以上。
     * 先按离城余量从大到小排，再贪心挑互距够的。
     */
    private static List<int[]> findSettleSpots(SimControl sim, SandboxParams params, int wanted) {
        int size = params.size();
        int spacing = Math.max(SETTLE_SPACING, sim.settleMinDistance());
        List<int[]> open = new ArrayList<>();
        for (int z = 8; z < size - 8; z += SPOT_STEP) {
            for (int x = 8; x < size - 8; x += SPOT_STEP) {
                if (!siteIsOpen(sim, x, z)) {
                    continue;
                }
                open.add(new int[]{x, z, clearance(sim, x, z, 0)});
            }
        }
        open.sort((a, b) -> Integer.compare(b[2], a[2]));
        List<int[]> picked = new ArrayList<>();
        for (int[] site : open) {
            boolean apart = true;
            for (int[] other : picked) {
                if (Math.hypot(other[0] - site[0], other[1] - site[1]) < spacing) {
                    apart = false;
                    break;
                }
            }
            if (apart) {
                picked.add(new int[]{site[0], site[1]});
            }
            if (picked.size() >= wanted) {
                break;
            }
        }
        return picked;
    }

    /** 这个点能不能放新城：地形可建，并且离每座城都 ≥ {@code max(建城间距, 城的禁入半径)}。 */
    private static boolean siteIsOpen(SimControl sim, int x, int z) {
        if (!sim.isSettleable(x, z)) {
            return false;
        }
        int spacing = sim.settleMinDistance();
        for (City city : sim.cities()) {
            double limit = Math.max(spacing, cityKeepOut(city));
            if (Math.hypot(city.x - x, city.z - z) < limit) {
                return false;
            }
        }
        return true;
    }

    /**
     * 找一块「离所有城最远」的空地（只按距离算，全盘扫描后取余量最大的点，不写死坐标）。
     * 用来给测试自己建攻方城 / 试探点，保证不会撞上已有的城。
     */
    private static int[] findOpenSpot(SimControl sim, SandboxParams params) {
        int size = params.size();
        int[] best = null;
        int bestRoom = Integer.MIN_VALUE;
        for (int z = 8; z < size - 8; z += SPOT_STEP) {
            for (int x = 8; x < size - 8; x += SPOT_STEP) {
                int room = clearance(sim, x, z, 0);
                if (room > bestRoom) {
                    bestRoom = room;
                    best = new int[]{x, z};
                }
            }
        }
        if (best == null) {
            throw new IllegalStateException("棋盘 " + size + "×" + size + " 太小，扫不出空地");
        }
        return best;
    }

    /** 离 {@code from} 最近的、不算 {@code excludeCityId} 且不属于 {@code polityId} 的城；没有返回 null。 */
    private static City nearestOtherCity(SimControl sim, int polityId, int excludeCityId, City from) {
        City best = null;
        double bestDist = Double.MAX_VALUE;
        for (City city : sim.cities()) {
            if (city.id == excludeCityId || city.polityId == polityId) {
                continue;
            }
            double dist = Math.hypot(city.x - from.x, city.z - from.z);
            if (dist < bestDist) {
                bestDist = dist;
                best = city;
            }
        }
        return best;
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

    /**
     * 在圆内找一列空地种一棵两格高的 tall_grass（下半在 top+1、上半在 top+2），
     * 专门用来验证撤销把双半方块按 BlockState 原样写回、而不是只写 air。
     * 写的时候带 16 旗标（=2|16）跳过邻接形状更新，否则刚种上的下半会被上半的支撑检查弹掉。
     */
    private static void plantTallGrass(ServerLevel sandbox, SandboxHeightmap map, int centerX, int centerZ) {
        for (int[] column : columnsInCircle(centerX, centerZ, SCULPT_RADIUS)) {
            int top = solidTop(sandbox, map, column[0], column[1]);
            if (top != map.topSolidAt(column[0], column[1])) {
                continue;
            }
            BlockPos lower = new BlockPos(column[0], top + 1, column[1]);
            if (!sandbox.getBlockState(lower).isAir()
                    || !sandbox.getBlockState(lower.above()).isAir()) {
                continue;
            }
            DoublePlantBlock.placeAt(sandbox, Blocks.TALL_GRASS.defaultBlockState(), lower, 18);
            BlockState planted = sandbox.getBlockState(lower);
            if (planted.is(Blocks.TALL_GRASS)) {
                LOGGER.info("[worldbox-gametest] M5-4 在 ({},{}) 种了 tall_grass 覆盖双半方块",
                        column[0], column[1]);
                return;
            }
        }
        throw new IllegalStateException("M5-4 圆内找不到能种 tall_grass 的空地，测不了双半方块");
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

    private static Set<Block> paletteBlocks(CityMaterial.Palette palette, int tier) {
        Set<Block> blocks = new HashSet<>();
        blocks.add(palette.foundation().getBlock());
        blocks.add(palette.floorA().getBlock());
        blocks.add(palette.floorB().getBlock());
        blocks.add(palette.wall().getBlock());
        blocks.add(palette.wallAccent().getBlock());
        blocks.add(palette.post().getBlock());
        blocks.add(palette.road().getBlock());
        // Item 527：路网按层级分面（主街/次街/环城/巷），这几样都在调色板里，门禁也要认。
        blocks.add(palette.street().getBlock());
        blocks.add(palette.ring().getBlock());
        blocks.add(palette.alley().getBlock());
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
        // Item 372 新增语汇（CityLayout 直接放，不在 CityMaterial 调色板里）：
        // 部落篝火/图腾、集市摊位、粮仓、市政厅、农田围边与休耕。
        blocks.add(Blocks.CAMPFIRE);
        blocks.add(Blocks.DEAD_BUSH);
        blocks.add(Blocks.COARSE_DIRT);
        blocks.add(Blocks.DIRT_PATH);
        if (tier == 1) {
            blocks.add(Blocks.BONE_BLOCK);
            blocks.add(Blocks.CARVED_PUMPKIN);
        }
        if (tier >= 2) {
            blocks.add(Blocks.WHITE_WOOL);
            blocks.add(Blocks.HAY_BLOCK);
            blocks.add(Blocks.GLASS);
            blocks.add(Blocks.LANTERN);
            blocks.add(Blocks.OAK_PLANKS);
            blocks.add(Blocks.OAK_LOG);
            blocks.add(Blocks.OAK_FENCE);
            blocks.add(Blocks.OAK_STAIRS);
        }
        if (tier >= 3) {
            blocks.add(Blocks.COBBLESTONE);
        }
        return blocks;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static String describeCities(SimControl sim) {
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
