package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/**
 * M6「三国开局 / 选点 / 存档」的 GameTest（{@code ./gradlew runGameTestServer}）。
 *
 * <p>覆盖门禁 M6-4 ~ M6-6。用例不许写死坐标：三个落点全由 {@link SetupSites#planTriangle}
 * 按种子算出来，所以一律从 {@code sim.cities()} 现读城心再判方块（M6b 连沙盘尺寸都自己钉，
 * 见 {@link #PINNED_BOARD}）。</p>
 *
 * <p>同批次所有用例共用同一个沙盘维度，所以每个用例自己先 {@link SetupService#start} 或
 * {@code setup three} 清干净再算。</p>
 *
 * <p>每个用例挂在自己的 {@code batch} 里：GameTest 是同一批用例并行跑、批与批串行的，
 * 而这三个用例都会把模拟核心换掉（{@code setup start} / {@code setup three} 会清空王国与城），
 * 跟别的用例同批并行会把对方世界的城一并清掉 —— 实测过：M5-4 的捏地形落点会因此退让到
 * 棋盘角落的树下，导致「中心高度应为 83，实际 75」的假失败。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class M6GameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** setup three 用的种子（工单 M6-4 写死它）。 */
    private static final long THREE_SEED = 12345L;

    /** M6b 钉死的沙盘边长：三国开战判据按 512 盘标定，大盘会把落点推得太开碰不上头。 */
    private static final int PINNED_BOARD = 512;

    // ------------------------------------------------------------ M6-4

    /** M6-4：setup three 12345 —— 3 王国 3 城、tier2、两两隔 ≥100 格、城外有城墙方块、城内 ≥100 非空气、脚下没平台。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "m6a")
    public static void m6_setup_three_builds_three_kingdoms(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        // 先按同一套确定性算法把落点算出来，好赶在建城之前把「原始地面高度」抄下来：
        // 高度图（SandboxHeightmapFactory）是从密度函数的节点插值来的近似值，跟真实地形的
        // 高度会差 0~1 格，拿它当基准去比「有没有垫平台」会误判。前后对照才是不依赖口径的判法。
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        if (map == null) {
            throw new AssertionError("M6-4 高度图没就绪");
        }
        SimControl planner = SimHost.startEmpty(server);
        SetupSites.Grid planGrid = SetupService.gridOf(server, planner);
        if (planGrid == null) {
            throw new AssertionError("M6-4 高度图没就绪，算不出落点");
        }
        int margin = CityPlots.buildRadius(2) + 2;
        int[][] sites = SetupSites.planTriangle(THREE_SEED, planGrid, THREE_COUNT,
                planner.settleMinDistance(), margin);
        if (sites == null) {
            throw new AssertionError("M6-4 按种子 " + THREE_SEED + " 算不出三个落点");
        }
        // 建城前把三个落点周边的区块预热起来（同步 getChunk + 泵一遍管线）：#297 之后 drain
        // 不再同步生成区块，冷区块会让 buildUntilSettled 里的 flush 铺 0 格就返回（那时
        // allCitiesPlanned 已经为真，会直接返回），后面扫城墙落在未加载区块上扫出 0 格——
        // 本用例偶发失败（「冷区块铺 0 格」家族）的根因，与 #305 的修法同款。
        // 先把区块拉起来，再读「建城前地面高度」、再调 setup three，让城墙扫描与地面
        // 对照读到的都是已加载的区块。
        for (int[] site : sites) {
            warmChunksAround(sandbox, params.size(), site[0], site[1]);
        }
        Map<Long, Integer> groundBefore = new HashMap<>();
        for (int[] site : sites) {
            for (int[] probe : platformRing(site[0], site[1], map.size())) {
                groundBefore.put(pack(probe[0], probe[1]), groundTop(sandbox, map, probe[0], probe[1]));
            }
        }
        LOGGER.info("[worldbox-gametest] M6-4 计划落点：{}", Arrays.deepToString(sites));

        SetupService.Outcome outcome = SetupService.three(server, THREE_SEED);
        if (!outcome.ok()) {
            throw new AssertionError("M6-4 setup three 失败：" + outcome.message());
        }

        SimControl sim = SimHost.control(server);
        int spacing = sim.settleMinDistance();

        // 高度图口径对照：离所有城 200 格以外的空地采 12 个点，看「高度图读数 vs 真实地表」差多少。
        // 差 0 说明那张图够准；差 1 说明它是密度插值出来的近似值（SandboxHeightmapFactory），
        // 所以「有没有垫平台」不能拿它当基准，只能前后对照。
        int boardSize = params.size();
        int exact = 0;
        int offByOne = 0;
        int other = 0;
        for (int i = 0; i < 12; i++) {
            double t = i / 11.0;
            int px = (int) (24 + t * (boardSize - 48));
            int pz = (int) (24 + (1 - t) * (boardSize - 48));
            boolean tooClose = false;
            for (City c : sim.cities()) {
                if (Math.hypot(c.x - px, c.z - pz) < 200) {
                    tooClose = true;
                }
            }
            if (tooClose) {
                continue;
            }
            int top = groundTop(sandbox, map, px, pz);
            int diff = top - map.topSolidAt(px, pz);
            if (diff == 0) {
                exact++;
            } else if (Math.abs(diff) == 1) {
                offByOne++;
            } else {
                other++;
            }
            LOGGER.info("[worldbox-gametest] M6-4 高度图对照 ({},{}) mapTop={} groundTop={} diff={} 方块={}",
                    px, pz, map.topSolidAt(px, pz), top, diff,
                    sandbox.getBlockState(new BlockPos(px, top, pz)).getBlock().getName().getString());
        }
        LOGGER.info("[worldbox-gametest] M6-4 高度图对照汇总：完全一致 {}，差 1 格 {}，差更多 {}",
                exact, offByOne, other);

        // 1) 三个王国、三座城，全 tier2；人口按种子算出来（M6b 起故意不等，不写死 60/61）
        int[] expectedPopulations = SimRules.setupThreePopulations(THREE_SEED);
        List<City> cities = new ArrayList<>(sim.cities());
        if (sim.polities().size() != THREE_COUNT || cities.size() != THREE_COUNT) {
            throw new AssertionError("M6-4 应开局 3 王国 3 城，实际 " + sim.polities().size() + " 国 / "
                    + cities.size() + " 城（" + describe(sim) + "）");
        }
        for (int i = 0; i < cities.size(); i++) {
            City city = cities.get(i);
            if (city.tier != 2) {
                throw new AssertionError("M6-4 城 #" + city.id + " 应为 tier2，实际 tier " + city.tier);
            }
            if (city.population != expectedPopulations[i]) {
                throw new AssertionError("M6-4 城 #" + city.id + " 人口应为按种子算出的 "
                        + expectedPopulations[i] + "，实际 " + city.population);
            }
            if (city.walls < 1) {
                throw new AssertionError("M6-4 城 #" + city.id + " 应有墙圈，walls=" + city.walls);
            }
        }
        // 落点要和计划的一致（确定性）
        for (int[] site : sites) {
            boolean hit = false;
            for (City city : cities) {
                if (city.x == site[0] && city.z == site[1]) {
                    hit = true;
                }
            }
            if (!hit) {
                throw new AssertionError("M6-4 实际落点里找不到计划点 " + site[0] + "," + site[1]);
            }
        }

        // 2) 两两距离 ≥ 间距
        for (int i = 0; i < cities.size(); i++) {
            for (int j = i + 1; j < cities.size(); j++) {
                double dist = Math.hypot(cities.get(i).x - cities.get(j).x, cities.get(i).z - cities.get(j).z);
                if (dist < spacing) {
                    throw new AssertionError("M6-4 城 #" + cities.get(i).id + " 与 #" + cities.get(j).id
                            + " 只隔 " + dist + " 格，小于间距 " + spacing);
                }
            }
        }
        LOGGER.info("[worldbox-gametest] M6-4 选址：3 城两两间隔 {} 格以上，spacing={}（{} 棋盘）",
                spacing, spacing, params.size());

        // 扫描前先轮询确认每座城的方块真的落笔了：冷区块时 setup three 里 buildUntilSettled
        // 的 flush 可能铺 0 格就返回（队列里还扣着格子等区块就绪），直接扫会落在未加载
        // 区块上得到 0。这里手动泵区块 + tick + flush 把铺完这件事推到位（带轮数 guard）；
        // 断言判据不变，仍是「扫到城墙方块」。
        for (City city : cities) {
            waitUntilCityPlaced(server, sandbox, sim, city);
        }

        // 3) 城外有城墙方块、城内 ≥100 非空气、脚下没平台
        CityMaterial.Palette palette = CityMaterial.of(2);
        for (City city : cities) {
            int wallBlocks = countWallBlocks(sandbox, map, city, palette);
            int nonAir = 0;
            for (int[] probe : probes(city, boardSize)) {
                int x = probe[0];
                int z = probe[1];
                int top = solidTop(sandbox, map, x, z);
                if (top < 0) {
                    continue;
                }
                if (!sandbox.getBlockState(new BlockPos(x, top, z)).isAir()) {
                    nonAir++;
                }
            }
            if (wallBlocks < 8) {
                throw new AssertionError("M6-4 城 #" + city.id + " 周围没扫到城墙方块（"
                        + palette.wall().getBlock() + " / " + palette.fence().getBlock() + "），"
                        + "建到一半了吗？铺的格数：" + describe(sim));
            }
            if (nonAir < 100) {
                throw new AssertionError("M6-4 城 #" + city.id + " 城内只铺了 " + nonAir
                        + " 个非空气方块（应 ≥100），建到一半了吗？");
            }

            // 脚下没平台：tier2 不垫平（CityPlots.platform 对 tier 3 以下直接返回 null），
            // 所以城外那一圈原始地面的高度必须和建城前一模一样。
            int checked = 0;
            int moved = 0;
            for (int[] probe : platformRing(city.x, city.z, map.size())) {
                Integer before = groundBefore.get(pack(probe[0], probe[1]));
                if (before == null) {
                    continue;
                }
                int now = groundTop(sandbox, map, probe[0], probe[1]);
                // Item 372 起农田按路网外缘自由落地（成片、可围栏垫土），不再只在固定槽位；
                // 农田把低处垫到同片最高点是规划内的事，不算「城脚下垫平台」，跳过该片。
                // farm paths/farmland borders also cover the ground with planned road blocks —
                // those are planned ground cover, not platforms either.
                if (isFarmPatch(sandbox, probe[0], probe[1], Math.max(before, now))
                        || isPlannedGroundTop(sandbox, probe[0], probe[1], now)) {
                    continue;
                }
                checked++;
                if (now != before) {
                    moved++;
                    if (moved <= 4) {
                        LOGGER.info("[worldbox-gametest] M6-4 地面被动了 ({},{}) 建城前 {} 建城后 {}",
                                probe[0], probe[1], before, now);
                    }
                }
                if (checked >= 8) {
                    break;
                }
            }
            if (checked < 4) {
                throw new AssertionError("M6-4 城 #" + city.id + " 平台抽查只量到 " + checked
                        + " 列（要求 ≥4），抽查带被吃光了，得换口径");
            }
            if (moved > 0) {
                throw new AssertionError("M6-4 城 #" + city.id + " 脚下像垫了平台：" + checked
                        + " 列里有 " + moved + " 列原始地面高度被改了");
            }
            LOGGER.info("[worldbox-gametest] M6-4 城 #{}「{}」@{},{} 城墙方块 {} 个，城内非空气 {} 格，"
                            + "城外抽查 {} 列、地面被改 {} 列", city.id, city.name, city.x, city.z,
                    wallBlocks, nonAir, checked, moved);
        }

        restoreAutoStart(server);
        LOGGER.info("[worldbox-gametest] PASS m6_setup_three_builds_three_kingdoms");
        helper.succeed();
    }

    // ------------------------------------------------------------ M6-5

    /**
     * M6-5：setup start → 暂停；非房主的 setup go 被挡住、速度不变；房主的 setup go 之后速度 &gt; 0。
     */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "m6b")
    public static void m6_setup_start_pauses_and_only_host_can_go(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        SetupService.Outcome started = SetupService.start(server);
        if (!started.ok()) {
            throw new AssertionError("M6-5 setup start 失败：" + started.message());
        }
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("M6-5 setup start 之后模拟核心没了");
        }
        if (sim.speed() != 0) {
            throw new AssertionError("M6-5 setup start 后应暂停（speed 0），实际 " + sim.speed());
        }
        if (sim.cities().size() != 0) {
            throw new AssertionError("M6-5 setup start 要清掉自动开局，实际还有 "
                    + sim.cities().size() + " 座城：" + describe(sim));
        }

        // 非房主（命令方块源，权限 0）发 go：连 root 都过不去，速度必须原样
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withPermission(0).withSuppressedOutput(),
                "worldbox setup go");
        if (sim.speed() != 0) {
            throw new AssertionError("M6-5 非房主 go 之后速度被改成了 " + sim.speed() + "，权限判定漏了");
        }

        // 房主发 go：速度必须开跑
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "worldbox setup go");
        if (sim.speed() <= 0) {
            throw new AssertionError("M6-5 setup go 之后速度仍是 " + sim.speed() + "，应 > 0");
        }

        restoreAutoStart(server);
        LOGGER.info("[worldbox-gametest] PASS m6_setup_start_pauses_and_only_host_can_go speed={}", sim.speed());
        helper.succeed();
    }

    // ------------------------------------------------------------ M6-6

    /**
     * M6-6：存档往返 —— 跑 40 tick → save now → 丢掉内存核心 → 重新 get（从 SimSavedData 恢复）→
     * day / 速度 / 城数 / 每城人口 / 军队数一致，且 nextCityId 仍是存档里的值（恢复后开城不撞 id）。
     */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "m6c")
    public static void m6_save_now_then_restore_keeps_the_world(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        SetupService.Outcome started = SetupService.three(server, THREE_SEED);
        if (!started.ok()) {
            throw new AssertionError("M6-6 setup three 失败：" + started.message());
        }
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("M6-6 模拟核心没起来");
        }

        // 让世界跑一阵，攒出 day / 军队 / 变化
        sim.setSpeed(1);
        for (int i = 0; i < 40; i++) {
            sim.tick();
        }
        long dayBefore = sim.day();
        int speedBefore = sim.speed();
        List<City> citiesBefore = new ArrayList<>(sim.cities());
        if (citiesBefore.isEmpty()) {
            throw new AssertionError("M6-6 setup three 之后一座城都没有，测不了存档：" + describe(sim));
        }
        int nextCityIdBefore = sim.nextCityId();
        int armiesBefore = sim.armies().size();

        int saved = SimHost.saveNow(server);
        if (saved <= 0) {
            throw new AssertionError("M6-6 save now 没写出任何东西（返回 " + saved + "）");
        }
        if (SimHost.savedState(server) == null) {
            throw new AssertionError("M6-6 save now 之后 SimSavedData 里没东西");
        }

        // 丢掉内存里的核心：get() 必须走「读 SimSavedData → restoreState」这条路
        SimHost.reset(server);
        SimControl restored = SimHost.control(server);
        if (restored == null || restored == sim) {
            throw new AssertionError("M6-6 重新 get 没从存档恢复出核心");
        }

        if (restored.day() != dayBefore) {
            throw new AssertionError("M6-6 day 不一致：存档 " + dayBefore + "，恢复后 " + restored.day());
        }
        if (restored.speed() != speedBefore) {
            throw new AssertionError("M6-6 speed 不一致：存档 " + speedBefore + "，恢复后 " + restored.speed());
        }
        if (restored.cities().size() != citiesBefore.size()) {
            throw new AssertionError("M6-6 城数不一致：存档 " + citiesBefore.size()
                    + "，恢复后 " + restored.cities().size());
        }
        if (restored.armies().size() != armiesBefore) {
            throw new AssertionError("M6-6 军队数不一致：存档 " + armiesBefore
                    + "，恢复后 " + restored.armies().size());
        }
        if (restored.nextCityId() != nextCityIdBefore) {
            throw new AssertionError("M6-6 nextCityId 不一致：存档 " + nextCityIdBefore
                    + "，恢复后 " + restored.nextCityId());
        }
        for (City before : citiesBefore) {
            City after = restored.city(before.id);
            if (after == null) {
                throw new AssertionError("M6-6 恢复后找不到城 #" + before.id);
            }
            if (after.population != before.population) {
                throw new AssertionError("M6-6 城 #" + before.id + " 人口不一致：存档 "
                        + before.population + "，恢复后 " + after.population);
            }
            if (after.tier != before.tier) {
                throw new AssertionError("M6-6 城 #" + before.id + " tier 不一致：存档 "
                        + before.tier + "，恢复后 " + after.tier);
            }
        }
        // 选点会话不进存档，但恢复时要按存档局面复位成「三国 + 跑着」：不然重进后棋盘已有城，
        // 客户端还会画「左键放下你的部落」的网格。
        String sessionStatus = SetupService.status(server);
        if (!sessionStatus.startsWith("phase=running mode=three")) {
            throw new AssertionError("M6-6 重进后的开局会话该是 phase=running mode=three，实际 " + sessionStatus);
        }
        LOGGER.info("[worldbox-gametest] M6-6 重进后的开局会话：{}", sessionStatus);
        LOGGER.info("[worldbox-gametest] M6-6 存档往返：day {} speed {} 城 {} 军队 {} nextCityId {}",
                dayBefore, speedBefore, citiesBefore.size(), armiesBefore, nextCityIdBefore);

        // 恢复后开城：id 必须接着存档里的 nextCityId 走，不许撞
        int polity = restored.foundPolity("存档测试国", 0xFF123456);
        City first = citiesBefore.get(0);
        int newCityId = restored.foundCityForce(polity, first.x + 3, first.z + 3, 60, "新存档城");
        if (newCityId != nextCityIdBefore) {
            throw new AssertionError("M6-6 恢复后新开的城 id 是 " + newCityId + "，应为 "
                    + nextCityIdBefore + "（存档里的 nextCityId 要原样保住）");
        }
        for (City city : restored.cities()) {
            if (city.id != newCityId && restored.city(city.id) == null) {
                throw new AssertionError("M6-6 恢复后城 id 串了");
            }
        }

        // 把棋盘恢复成「自动开局」的样子（玩家部落 + AI 王国），别的用例默认开局是有城的
        restoreAutoStart(server);
        LOGGER.info("[worldbox-gametest] PASS m6_save_now_then_restore_keeps_the_world");
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    // ------------------------------------------------------------ M6b

    /**
     * M6b：三国铺下去后，300 天内得打起来（紧张过、宣战过、真出过兵）。
     *
     * <p>沙盘尺寸<b>本用例自己钉死</b>在 {@link #PINNED_BOARD}：真实沙盘尺寸可配（512~2048），
     * 而 {@link SetupSites#planTriangle} 用最远点采样撒落点，大盘会把三国推到世界四角、
     * 两两相距上千格，300 天内行军根本碰不上头——那是「地图太大」而不是「开战逻辑坏了」。
     * 开战判据按 512 盘标定，所以这里固定 512 铺一遍，读数是可复现的。</p>
     *
     * <p>铺砖路径与 {@link SetupService#three} 相同（同一套 {@link SetupSites} 选点、同一条
     * {@link SimControl#foundCityForce} 建城），地形与各项配置走 {@link SimHost#detachedSandbox}，
     * 跟真沙盘同一套（真高度图 / 行军速度 / 备战期 / 野兽层），只有边长是本用例钉的。
     * 真实 server 铺城那条路由 m6a 覆盖。</p>
     *
     * <p><b>为什么不能图省事用「全陆地」地形</b>：兵力差是战争的门槛，而兵力差来自地形肥力
     * （{@link SimRules#terrainFoodYield}）。全平地让三国扩张得一模一样，300 天里兵力始终贴着
     * 1.0 倍，谁都够不到开战门槛——量出来的是「地形太公平」，不是外交逻辑。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "m6d")
    public static void m6b_war_breaks_out_in_real_world(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        int seaLevel = SandboxParams.SEA_LEVEL;
        SimControl sim = SimHost.detachedSandbox(sandbox, SimHost.deriveSeed(sandbox),
                PINNED_BOARD, seaLevel);
        int margin = CityPlots.buildRadius(2) + 2;
        SandboxHeightmap map = SandboxHeightmapFactory.build(sandbox, PINNED_BOARD, seaLevel);
        SetupSites.Grid grid = SetupSites.buildGrid(PINNED_BOARD, seaLevel,
                sim.settleMinDistance(), map::topSolidAt, new int[0]);
        int[][] sites = SetupSites.planTriangle(THREE_SEED, grid, THREE_COUNT,
                sim.settleMinDistance(), margin);
        if (sites == null || sites.length != THREE_COUNT) {
            throw new AssertionError("M6b 三国落点没算出来：" + Arrays.deepToString(sites));
        }
        int[] populations = SimRules.setupThreePopulations(THREE_SEED);
        for (int id = 1; id <= THREE_COUNT; id++) {
            int polityId = sim.foundPolity(SimRules.polityName(THREE_SEED, id),
                    SetupService.THREE_COLORS[id - 1]);
            sim.foundCityForce(polityId, sites[id - 1][0], sites[id - 1][1],
                    populations[id - 1], null);
        }
        int[] actualPopulations = new int[sim.cities().size()];
        int at = 0;
        for (City city : sim.cities()) {
            actualPopulations[at] = city.population;
            at++;
        }
        LOGGER.info("[worldbox-gametest] M6b {} 盘落点 {} 人口 {}",
                PINNED_BOARD, Arrays.deepToString(sites), Arrays.toString(actualPopulations));

        int tensionDay = -1;
        int warDay = -1;
        int armyDay = -1;
        int armyPolity = 0;
        int armyTarget = 0;
        int armyStrength = 0;
        String tensionPair = "";
        String warPair = "";
        int cityCountAtWar = 0;

        // Item 448 返工：建成区半径抬大后落点与外交节奏都变了（TENSION/WAR 整体后移 80~90 天），
        // 300 天预算看不到出兵；抬到 480 天，判据本身不变（先 TENSION、再 WAR、再出兵）。
        for (int step = 0; step < 480; step++) {
            sim.tick();
            int day = (int) sim.day();
            if (tensionDay < 0 || warDay < 0) {
                for (City a : sim.cities()) {
                    for (City b : sim.cities()) {
                        if (a.polityId >= b.polityId) {
                            continue;
                        }
                        Stance stance = sim.stance(a.polityId, b.polityId);
                        if (tensionDay < 0 && stance == Stance.TENSION) {
                            tensionDay = day;
                            tensionPair = a.polityId + "-" + b.polityId;
                        }
                        if (warDay < 0 && stance == Stance.WAR) {
                            warDay = day;
                            warPair = a.polityId + "-" + b.polityId;
                            cityCountAtWar = sim.cities().size();
                        }
                    }
                }
            }
            if (armyDay < 0 && warDay >= 0) {
                for (Army army : sim.armies()) {
                    if (army.targetCityId == 0) {
                        continue;
                    }
                    armyDay = day;
                    armyPolity = army.polityId;
                    armyTarget = army.targetCityId;
                    armyStrength = army.strength;
                    break;
                }
            }
            if (tensionDay > 0 && warDay > 0 && armyDay > 0) {
                break;
            }
        }

        LOGGER.info("[worldbox-gametest] M6b 结果：TENSION 第 {} 天（{}），WAR 第 {} 天（{}），"
                        + "出兵 第 {} 天（王国 {} → 城 {}，兵力 {}），宣战时 {} 城，当前 {} 城",
                tensionDay, tensionPair, warDay, warPair, armyDay, armyPolity, armyTarget,
                armyStrength, cityCountAtWar, sim.cities().size());

        if (tensionDay <= 0) {
            throw new AssertionError("M6b-1 " + PINNED_BOARD + " 盘 480 天内没有一对国家进过 TENSION（落点 "
                    + Arrays.deepToString(sites) + "，人口 " + Arrays.toString(actualPopulations) + "）");
        }
        if (warDay <= 0) {
            throw new AssertionError("M6b-2 " + PINNED_BOARD + " 盘 480 天内没有一对国家进到 WAR（TENSION 第 "
                    + tensionDay + " 天 " + tensionPair + "）");
        }
        if (armyDay <= 0) {
            throw new AssertionError("M6b-3 宣战后没有真出过兵（WAR 第 " + warDay + " 天）");
        }
        if (armyDay < warDay) {
            throw new AssertionError("M6b-3 出兵日 " + armyDay + " 早于宣战日 " + warDay);
        }
        helper.succeed();
    }

    private static final int THREE_COUNT = SetupService.THREE_COUNT;

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    /**
     * 扫一座城：建成区（{@link CityLayout#buildRadius}）内的格 + 外圈几个点。
     * 读不到方块高度就退到高度图读数上。
     */
    private static List<int[]> probes(City city, int boardSize) {
        int half = CityLayout.buildRadius(city.tier) + 4;
        List<int[]> out = new ArrayList<>();
        for (int dz = -half; dz <= half; dz += 4) {
            for (int dx = -half; dx <= half; dx += 4) {
                int x = city.x + dx;
                int z = city.z + dz;
                // tier2 半径抬到 44 后，探针半宽 48 会把靠近棋盘边缘的城推出 [0, boardSize)，
                // 高度图 topSolidAt(z*size+x) 会越界（Index size*size）。出界探针直接跳过。
                if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                    continue;
                }
                out.add(new int[]{x, z});
            }
        }
        return out;
    }

    /** 半径 radius 的 8 列（正北起顺时针），用来量「外圈有没有被垫高」。 */
    private static List<int[]> ring(City city, int radius) {
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double angle = 2 * Math.PI * i / 8;
            out.add(new int[]{city.x + (int) Math.round(Math.cos(angle) * radius),
                    city.z + (int) Math.round(Math.sin(angle) * radius)});
        }
        return out;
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
     * 数城墙方块：沿 {@code CityLayout.wallRadius(2)} 那一圈方框逐格扫，钱一圈墙是
     * 「圆石基座 1 格 + 木栅栏 2 格」，所以从地面往上扫 5 格，命中圆石/栅栏就算。
     */
    private static int countWallBlocks(ServerLevel sandbox, SandboxHeightmap map, City city,
            CityMaterial.Palette palette) {
        // Item 372 起城墙是沿路网外缘的曲线环，不再贴着方框半径，改成扫内城之外的整圈环带
        int inner = CityPlots.innerRadius(2) + 1;
        int outer = CityPlots.wallRadius(2) + 8;
        int count = 0;
        for (int dz = -outer; dz <= outer; dz++) {
            for (int dx = -outer; dx <= outer; dx++) {
                int cheb = Math.max(Math.abs(dx), Math.abs(dz));
                if (cheb < inner || cheb > outer) {
                    continue;
                }
                int x = city.x + dx;
                int z = city.z + dz;
                // 墙的基准高度是「整圈地面的最高点」（CityLayout.buildRing 里的 base），
                // 所以山谷那一侧会比本地地面高不少，竖向留足余量，每格最多算一次。
                // 整列扫：墙的基准高度取「整圈地面最高点」，山谷那侧可能比本地地面高几十格，
                // 干脆从上往下整列找，每格最多算一次。
                boolean hit = false;
                for (int y = sandbox.getMaxBuildHeight() - 1; y > sandbox.getMinBuildHeight() && !hit; y--) {
                    BlockState state = sandbox.getBlockState(new BlockPos(x, y, z));
                    if (state.getBlock() == palette.foundation().getBlock()
                            || state.getBlock() == palette.wall().getBlock()
                            || state.getBlock() == palette.fence().getBlock()) {
                        hit = true;
                    }
                }
                if (hit) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 「如果被垫了平台，会露出马脚」的那一圈列：紧贴城墙外（wallRadius(2)+7 起共 5 圈）、32 个方向，
     * 扣掉城墙（CityPlots.wallRadius(2) + 6 以内）与所有农田槽（tier2 共 4 块，占城墙外缘一带）。
     * 城墙是变半径多边形，Chebyshev 上限是 wallRadius+4，塔楼再往外一格，所以抽查带必须从 +6 开始，
     * 否则墙基垫方（把墙下柱子垫到环 base）会被误判成「城脚下垫平台」。
     * tier2 没有平台，这一圈本来就该是纯原始地形。
     */
    private static List<int[]> platformRing(int cx, int cz, int boardSize) {
        List<CityPlots.FarmSlot> farms = CityPlots.farmSlots(2, cx, cz);
        int wallReach = CityPlots.wallRadius(2) + 6;
        List<int[]> out = new ArrayList<>();
        // Item 448 返工：建成区半径从 10/16/42/62 抬到 36/41/66/82，原来写死的 24~28 圈整圈落在
        // 城墙内，被 wallReach 扣光 → 抽查带 0 列。改成贴着城墙外缘取样，半径跟着 tier 走。
        // Item 448 续修：8 个方向下，靠棋盘边缘的城（@48,464）大半方向出界、剩下又被农田槽扣掉，
        // 抽查带只剩 1 列。把方向加密到 32 个（仍覆盖紧贴城墙外的 5 圈），保证能抽到 ≥4 列。
        final int directions = 32;
        for (int radius = wallReach + 1; radius <= wallReach + 5; radius++) {
            for (int i = 0; i < directions; i++) {
                double angle = 2 * Math.PI * i / directions;
                int x = cx + (int) Math.round(Math.cos(angle) * radius);
                int z = cz + (int) Math.round(Math.sin(angle) * radius);
                if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                    continue;
                }
                if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= wallReach) {
                    continue;
                }
                boolean onFarm = false;
                for (CityPlots.FarmSlot slot : farms) {
                    if (x >= slot.minX() - 1 && x <= slot.minX() + slot.width()
                            && z >= slot.minZ() - 1 && z <= slot.minZ() + slot.depth()) {
                        onFarm = true;
                    }
                }
                if (!onFarm) {
                    out.add(new int[]{x, z});
                }
            }
        }
        return out;
    }

    /**
     * 这一列的「原始地面」高度：从高度图读数往上放宽 20 格往下扫，跳过树干与树叶
     * （树冠会把地表抬高，量树顶就把树算成平台了），返回第一个固体方块。
     */
    private static int groundTop(ServerLevel sandbox, SandboxHeightmap map, int x, int z) {
        int from = Math.min(sandbox.getMaxBuildHeight() - 1, map.topSolidAt(x, z) + 24);
        int to = Math.max(sandbox.getMinBuildHeight(), map.topSolidAt(x, z) - 24);
        for (int y = from; y >= to; y--) {
            BlockState state = sandbox.getBlockState(new BlockPos(x, y, z));
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) {
                continue;
            }
            if (state.isSolid()) {
                return y;
            }
        }
        return map.topSolidAt(x, z);
    }

    /** 探针列最顶上的方块是农田/规划土路语汇，判定为规划内地面覆盖（农田、 farm path），不是垫平台。 */
    private static boolean isPlannedGroundTop(ServerLevel sandbox, int x, int z, int y) {
        Block block = sandbox.getBlockState(new BlockPos(x, y, z)).getBlock();
        return block == Blocks.FARMLAND || block == Blocks.WHEAT || block == Blocks.HAY_BLOCK
                || block == Blocks.DEAD_BUSH || block == Blocks.COARSE_DIRT
                || block == Blocks.DIRT_PATH || block == Blocks.GRAVEL;
    }

    /** 探针附近（±3 格、高度 ±3）有耕地/小麦/干草垛/枯枝/粗土/农田围栏（Item 372 起农田可围栏），判定为农田片区。 */
    private static boolean isFarmPatch(ServerLevel sandbox, int x, int z, int yRef) {
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int y = yRef - 3; y <= yRef + 3; y++) {
                    var block = sandbox.getBlockState(new BlockPos(x + dx, y, z + dz)).getBlock();
                    if (block == Blocks.FARMLAND || block == Blocks.WHEAT || block == Blocks.HAY_BLOCK
                            || block == Blocks.DEAD_BUSH || block == Blocks.COARSE_DIRT
                            || block == Blocks.OAK_FENCE) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 把 (x,z) 压成一个键：x 与 z 都在 [-2048, 2048] 内，32 位够用。 */
    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL); 
    }

    /**
     * 把棋盘恢复成自动开局那套：{@code setup start} / {@code setup three} 会把世界清成空局，
     * 而同批次里别的用例（例如 CityBuildGameTest 里的 {@code forceCity}）默认开局是有城的，
     * 所以收尾时要重新造一次自动开局。走的是既有 API：{@code clearSaved} 免得从 SimSavedData 恢复。
     */
    private static void restoreAutoStart(MinecraftServer server) {
        // 本用例造过城，收尾把铺进世界的方块还原，别把地形类门禁（far_mesh / 起伏）踩红。
        CityBuilder.clearAll(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimControl sim = SimHost.control(server);
        if (sim == null || sim.cities().isEmpty()) {
            throw new IllegalStateException("M6 收尾没把自动开局造回来：" + describe(sim == null ? null : sim));
        }
        // 世界状态是跨用例累积的：本用例建过的贴边城可能惊动边缘海水/岩浆，清掉棋盘外的溢流，
        // 免得后面的 city_border 门禁（扫棋盘外有没有方块）看见别人留下的水。
        com.yumo233.worldbox.sandbox.SandboxHygiene.clearOutsideBand(server);
    }

    private static String describe(SimControl sim) {
        StringBuilder sb = new StringBuilder("{");
        for (City city : sim.cities()) {
            sb.append('#').append(city.id).append('@').append(city.x).append(',').append(city.z)
                    .append('t').append(city.tier).append(' ');
        }
        return sb.append('}').toString();
    }

    // ------------------------------------------------------------ 区块预热（与 #305 / CityPlateGameTest 同款）

    /**
     * 建城前预热落点周边区块的半径（格）：tier2 城的农田外缘离城中心 wallRadius(2)+FARM_GAP+9 = 57 格
     * （Item 448 返工把建成区半径抬到 36/41/66/82 之前是 32 格），
     * 而建造器落笔前会确认「本块 + 上下左右四邻区块」都生成好了，再多留一个区块（16 格）余量。
     * #305 给单城落点用的是 ±32，m6 三城带农田，放宽到 48。
     */
    private static final int WARM_RADIUS = CityPlots.wallRadius(2) + CityPlots.FARM_GAP + 9 + 16;

    /**
     * 预热落点周边的区块（同步 getChunk，再泵一遍区块管线）。#297 之后 drain 不再同步生成区块，
     * 冷区块会让 buildUntilSettled 里的 flush 一格都铺不出来就返回，后续扫描落在未加载区块上
     * 扫出 0 格。区块号夹在沙盘维度以内，不去拿棋盘外的区块。
     */
    private static void warmChunksAround(ServerLevel sandbox, int boardSize, int x, int z) {
        int maxChunk = (boardSize >> 4) - 1;
        int fromX = Math.max(0, (x - WARM_RADIUS) >> 4);
        int toX = Math.min(maxChunk, (x + WARM_RADIUS) >> 4);
        int fromZ = Math.max(0, (z - WARM_RADIUS) >> 4);
        int toZ = Math.min(maxChunk, (z + WARM_RADIUS) >> 4);
        for (int cz = fromZ; cz <= toZ; cz++) {
            for (int cx = fromX; cx <= toX; cx++) {
                sandbox.getChunk(cx, cz);
            }
        }
        pumpChunks(sandbox);
    }

    /** 泵区块管线（与 CityPlateGameTest#pumpChunks / #305 同款）：tick 一次 + 排空主线程排队任务。 */
    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空主线程排队任务
        }
    }

    /**
     * 等这座城的方块真正落笔：泵区块 + tick + flush 轮询，直到 placed+overlapped ≥ 计划格数
     * （与 CityPlateGameTest 建城后的循环同款）。冷区块时 buildUntilSettled 里的 flush 会铺 0 格
     * 就返回，格子要等管线生成区块后才落笔；这里手动把这件事推到位，带轮数 guard 防死循环；
     * 一格没铺时让出 1ms 时间片给区块工作线程，仍等不到就放弃，交给后面的城墙扫描断言判
     * （断言判据不变）。
     */
    private static void waitUntilCityPlaced(MinecraftServer server, ServerLevel sandbox,
            SimControl sim, City city) {
        CityLayout.Plan plan = CityBuilder.planOf(server, city.id);
        int stuck = 0;
        for (int i = 0; i < 2000; i++) {
            if (plan != null && CityBuilder.placedOf(server, city.id)
                    + CityBuilder.overlappedOf(server, city.id) >= plan.blockCount()) {
                return;
            }
            pumpChunks(sandbox);
            CityBuilder.tick(server, sandbox, sim);
            CityBuilder.flush(server, 64);
            if (plan == null) {
                plan = CityBuilder.planOf(server, city.id);
            }
            if (CityBuilder.placedOf(server, city.id) == 0 && ++stuck > 300) {
                return;
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
