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
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SandboxSim;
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

    /** M6c 钉死的沙盘边长：取真实默认尺寸，不读 run 配置，两档跑出来逐位相同。 */
    private static final int DEFAULT_BOARD = SandboxParams.DEFAULT_SIZE;

    /** M6c 的观察窗口（天）。大盘接壤晚，窗口比 M6b 长。 */
    private static final int WAR_WINDOW_DAYS = 900;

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
        SandboxSim planner = SimHost.startEmpty(server);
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

        SandboxSim sim = SimHost.get(server);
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

        // 3) 城外有城墙方块、城内 ≥100 非空气、脚下没平台
        CityMaterial.Palette palette = CityMaterial.of(2);
        for (City city : cities) {
            int wallBlocks = countWallBlocks(sandbox, map, city, palette);
            int nonAir = 0;
            for (int[] probe : probes(city)) {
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
        SandboxSim sim = SimHost.get(server);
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
        SandboxSim sim = SimHost.get(server);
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
        SandboxSim restored = SimHost.get(server);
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
     * {@link SandboxSim#foundCityForce} 建城），地形与各项配置走 {@link SimHost#detachedSandbox}，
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
        SandboxSim sim = SimHost.detachedSandbox(sandbox, SimHost.deriveSeed(sandbox),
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

        for (int step = 0; step < 300; step++) {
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
            throw new AssertionError("M6b-1 " + PINNED_BOARD + " 盘 300 天内没有一对国家进过 TENSION（落点 "
                    + Arrays.deepToString(sites) + "，人口 " + Arrays.toString(actualPopulations) + "）");
        }
        if (warDay <= 0) {
            throw new AssertionError("M6b-2 " + PINNED_BOARD + " 盘 300 天内没有一对国家进到 WAR（TENSION 第 "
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

    // ------------------------------------------------------------ M6c

    /**
     * M6c：真实默认尺寸的沙盘上，三国也得在观察窗口内打起来（紧张过、宣战过、真出过兵）。
     *
     * <p>边长取 {@link SandboxParams#DEFAULT_SIZE}（真实默认盘），<b>不读 run 配置</b>——
     * 于是 512 档与 1024 档跑这条用例读数逐位相同，量到的是「默认盘的开战节奏」本身。
     * 地形、配置、行军、备战、野兽层都走 {@link SimHost#detachedSandbox}，与真沙盘同一套。</p>
     *
     * <p>窗口比 M6b 长：大盘上三国落点被最远点采样推到世界四角，两两相距近千格，
     * 疆域接壤比 512 盘晚得多，300 天窗口根本等不到接壤。窗口拉到 {@value #WAR_WINDOW_DAYS} 天，
     * 但判据一条也没放宽：窗口内必须同时出现 TENSION、WAR、宣战后真出兵。</p>
     *
     * <p>每 50 天落一行曲线（城数 / 两国最小疆域间隙 / 兵力比），窗口内没开战时直接读得出
     * 卡在哪一环：是疆域没接壤，还是接壤了兵力比不够 1.4。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 6000, batch = "m6d")
    public static void m6c_war_breaks_out_on_default_board(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        int seaLevel = SandboxParams.SEA_LEVEL;
        SandboxSim sim = SimHost.detachedSandbox(sandbox, SimHost.deriveSeed(sandbox),
                DEFAULT_BOARD, seaLevel);
        int margin = CityPlots.buildRadius(2) + 2;
        SandboxHeightmap map = SandboxHeightmapFactory.build(sandbox, DEFAULT_BOARD, seaLevel);
        SetupSites.Grid grid = SetupSites.buildGrid(DEFAULT_BOARD, seaLevel,
                sim.settleMinDistance(), map::topSolidAt, new int[0]);
        int[][] sites = SetupSites.planTriangle(THREE_SEED, grid, THREE_COUNT,
                sim.settleMinDistance(), margin);
        if (sites == null || sites.length != THREE_COUNT) {
            throw new AssertionError("M6c 三国落点没算出来：" + Arrays.deepToString(sites));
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
        LOGGER.info("[worldbox-gametest] M6c {} 盘落点 {} 人口 {}",
                DEFAULT_BOARD, Arrays.deepToString(sites), Arrays.toString(actualPopulations));

        int tensionDay = -1;
        int warDay = -1;
        int armyDay = -1;
        int armyPolity = 0;
        int armyTarget = 0;
        int armyStrength = 0;
        String tensionPair = "";
        String warPair = "";
        int cityCountAtWar = 0;
        int strongAtWar = 0;
        int weakAtWar = 0;

        for (int step = 0; step < WAR_WINDOW_DAYS; step++) {
            sim.tick();
            int day = (int) sim.day();
            if (day % 50 == 0) {
                LOGGER.info("[worldbox-gametest] M6c 曲线 第 {} 天：{} 城，{}",
                        day, sim.cities().size(), pairCurve(sim));
            }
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
                            int ta = sim.polities().stream().filter(p -> p.id == a.polityId)
                                    .mapToInt(Polity::totalTroops).findFirst().orElse(0);
                            int tb = sim.polities().stream().filter(p -> p.id == b.polityId)
                                    .mapToInt(Polity::totalTroops).findFirst().orElse(0);
                            strongAtWar = Math.max(ta, tb);
                            weakAtWar = Math.min(ta, tb);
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

        LOGGER.info("[worldbox-gametest] M6c 结果：TENSION 第 {} 天（{}），WAR 第 {} 天（{}），"
                        + "出兵 第 {} 天（王国 {} → 城 {}，兵力 {}），宣战时 {} 城，宣战时兵力 {} vs {}",
                tensionDay, tensionPair, warDay, warPair, armyDay, armyPolity, armyTarget,
                armyStrength, cityCountAtWar, strongAtWar, weakAtWar);
        LOGGER.info("[worldbox-gametest] M6c 收尾：第 {} 天 {} 城，{}",
                (int) sim.day(), sim.cities().size(), pairCurve(sim));

        if (tensionDay <= 0) {
            throw new AssertionError("M6c-1 " + DEFAULT_BOARD + " 盘 " + WAR_WINDOW_DAYS
                    + " 天内没有一对国家进过 TENSION（落点 "
                    + Arrays.deepToString(sites) + "，人口 " + Arrays.toString(actualPopulations)
                    + "，收尾 " + sim.cities().size() + " 城）");
        }
        if (warDay <= 0) {
            throw new AssertionError("M6c-2 " + DEFAULT_BOARD + " 盘 " + WAR_WINDOW_DAYS
                    + " 天内没有一对国家进到 WAR（TENSION 第 " + tensionDay + " 天 " + tensionPair
                    + "，收尾 " + sim.cities().size() + " 城）");
        }
        if (armyDay <= 0) {
            throw new AssertionError("M6c-3 宣战后没有真出过兵（WAR 第 " + warDay + " 天）");
        }
        if (armyDay < warDay) {
            throw new AssertionError("M6c-3 出兵日 " + armyDay + " 早于宣战日 " + warDay);
        }
        helper.succeed();
    }

    /**
     * 逐对王国报一行曲线：两国城之间的最小「疆域间隙」（格，负数=疆域已接壤）与兵力比。
     * 间隙判据跟 {@code SandboxSim#bordersEachOther} 同口径：接壤 = 两城距离 ≤ 两城
     * {@code territoryRadius()} 之和。
     */
    private static String pairCurve(SandboxSim sim) {
        StringBuilder sb = new StringBuilder();
        List<Polity> polities = new ArrayList<>(sim.polities());
        for (int i = 0; i < polities.size(); i++) {
            for (int j = i + 1; j < polities.size(); j++) {
                Polity a = polities.get(i);
                Polity b = polities.get(j);
                long gap = Long.MAX_VALUE;
                for (City ca : sim.cities()) {
                    if (ca.polityId != a.id) {
                        continue;
                    }
                    for (City cb : sim.cities()) {
                        if (cb.polityId != b.id) {
                            continue;
                        }
                        long dx = (long) ca.x - cb.x;
                        long dz = (long) ca.z - cb.z;
                        long dist = (long) Math.sqrt((double) (dx * dx + dz * dz));
                        long reach = (long) ca.territoryRadius() + cb.territoryRadius();
                        gap = Math.min(gap, dist - reach);
                    }
                }
                if (gap == Long.MAX_VALUE) {
                    continue;
                }
                int ta = a.totalTroops();
                int tb = b.totalTroops();
                double ratio = Math.min(ta, tb) <= 0 ? 0.0d : (double) Math.max(ta, tb) / Math.min(ta, tb);
                sb.append(a.id).append('-').append(b.id).append(" 间隙 ").append(gap)
                        .append(" 兵力 ").append(ta).append('/').append(tb)
                        .append(" 比 ").append(String.format(java.util.Locale.ROOT, "%.2f", ratio))
                        .append("；");
            }
        }
        return sb.toString();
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
    private static List<int[]> probes(City city) {
        int half = CityLayout.buildRadius(city.tier) + 4;
        List<int[]> out = new ArrayList<>();
        for (int dz = -half; dz <= half; dz += 4) {
            for (int dx = -half; dx <= half; dx += 4) {
                out.add(new int[]{city.x + dx, city.z + dz});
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
        int radius = CityPlots.wallRadius(2);
        int count = 0;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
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
                    if (state.getBlock() == palette.wall().getBlock()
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
     * 「如果被垫了平台，会露出马脚」的那一圈列：切比雪夫半径 24~28、8 个方向，
     * 扣掉城墙（CityPlots.wallRadius(2) + 2 以内）与所有农田槽（tier2 共 4 块，占半径 23 一带）。
     * tier2 没有平台，这一圈本来就该是纯原始地形。
     */
    private static List<int[]> platformRing(int cx, int cz, int boardSize) {
        List<CityPlots.FarmSlot> farms = CityPlots.farmSlots(2, cx, cz);
        int wallReach = CityPlots.wallRadius(2) + 2;
        List<int[]> out = new ArrayList<>();
        for (int radius = 24; radius <= 28; radius++) {
            for (int i = 0; i < 8; i++) {
                double angle = 2 * Math.PI * i / 8;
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
        SandboxSim sim = SimHost.get(server);
        if (sim == null || sim.cities().isEmpty()) {
            throw new IllegalStateException("M6 收尾没把自动开局造回来：" + describe(sim == null ? null : sim));
        }
        // 世界状态是跨用例累积的：本用例建过的贴边城可能惊动边缘海水/岩浆，清掉棋盘外的溢流，
        // 免得后面的 city_border 门禁（扫棋盘外有没有方块）看见别人留下的水。
        com.yumo233.worldbox.sandbox.SandboxHygiene.clearOutsideBand(server);
    }

    private static String describe(SandboxSim sim) {
        StringBuilder sb = new StringBuilder("{");
        for (City city : sim.cities()) {
            sb.append('#').append(city.id).append('@').append(city.x).append(',').append(city.z)
                    .append('t').append(city.tier).append(' ');
        }
        return sb.append('}').toString();
    }
}
