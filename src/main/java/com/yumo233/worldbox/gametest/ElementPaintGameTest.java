package com.yumo233.worldbox.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.ElementKind;
import com.yumo233.worldbox.god.ElementService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 元素画笔（Item 684）：上帝面板选中元素后能真正画进世界。
 *
 * <p>只验「画上去」：水 / 岩浆 / 沙 / 冰 / 毒 五种元素，圆盘半径 + 垂直厚度两个维度都验。
 * 元素画到地表之后会不会烧 / 冻 / 蔓延（元素链 A2–A5）是另几个工单的事，这里不碰。</p>
 *
 * <p>落点跟 {@code GodDisasterGameTest} 一个套路：先找一块干的实地，用核心里那条
 * {@code sculpt flatten} 现造一小块平地（五个圆心都在平地上，互不重叠），
 * 每种元素涂一个独立圆心、开画前记下地表高度，读数全部按这一记录。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ElementPaintGameTest {

    /**
     * 五个圆心在平地上的散布半径：水的圆盘半径 2，其余元素半径 1 放在 5 格外，
     * 中间留两格空档——水跟岩浆挨上会被浇成黑曜石，那是方块反应不是画笔失效。
     */
    private static final int SPREAD = 5;
    /** 铺地半径。跟 {@code GodDisasterGameTest} 实测能铺平的尺寸同一档，别贪大：
     *  半径 16 时 {@code sculpt flatten} 铺不平、整张图没有一块够平的（CI 就是这么红的）。 */
    private static final int PAD_RADIUS = 6;

    /** 选点扫描步长：跟 GodDisasterGameTest 一个口味，8 格一采样。 */
    private static final int SPOT_STEP = 8;

    @GameTest(template = "empty", timeoutTicks = 3600, batch = "g684")
    public static void godElementPaintLandsInWorld(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), PAD_RADIUS);
        int base = topAt(sandbox, spot[0], spot[1]);
        int waterCells = countCells(2);
        GameTestSupport.logLine("元素-落点", "圆心 " + spot[0] + "," + spot[1] + " 地表 " + base);

        // 水：半径 2，厚度 1，圆内每列的地表顶都该换成水（整圈都在平地里）。
        // 半径只给 2，是为了跟后面几种元素留出一格空档：水压在岩浆顶上会立刻把岩浆
        // 换成黑曜石（第一版就是这么红的），那读到的就不是「岩浆画上去」了。
        ElementService.Result water = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.WATER, spot[0], spot[1], 2, 1);
        GameTestSupport.logLine("元素-水", water.message());
        GameTestSupport.check(water.ok(), "水该画上去，回了：" + water.message());
        GameTestSupport.check(water.columns() == waterCells,
                "水该画满整圈，实际 " + water.columns() + " 列，圆盘 " + waterCells + " 列");
        int wet = countAt(sandbox, spot, base, ElementKind.WATER, 2);
        GameTestSupport.check(wet == waterCells, "圆内该全是水，实际 " + wet + "/" + waterCells + " 列");

        // 岩浆：圆心 (spot.x + SPREAD)，跟水的圆盘隔两格空档（水挨着岩浆会把岩浆浇成黑曜石）；读数仍按本列自己的
        // 地表顶来读，别复用水的 base。
        int lavaBase = topAt(sandbox, spot[0] + SPREAD, spot[1]);
        ElementService.Result lava = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.LAVA, spot[0] + SPREAD, spot[1], 1, 1);
        GameTestSupport.logLine("元素-岩浆", lava.message());
        GameTestSupport.check(lava.ok(), "岩浆该画上去，回了：" + lava.message());
        BlockState lavaState = sandbox.getBlockState(new BlockPos(spot[0] + SPREAD, lavaBase, spot[1]));
        GameTestSupport.check(lavaState.is(Blocks.LAVA), "岩浆圆心该是岩浆，实际：" + lavaState);

        // 沙：圆心 (spot.x - SPREAD)，厚度 2，地表两格都该是沙。
        int sandBase = topAt(sandbox, spot[0] - SPREAD, spot[1]);
        ElementService.Result sand = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.SAND, spot[0] - SPREAD, spot[1], 1, 2);
        GameTestSupport.logLine("元素-沙", sand.message());
        GameTestSupport.check(sand.ok(), "沙该画上去，回了：" + sand.message());
        BlockState sandTop = sandbox.getBlockState(new BlockPos(spot[0] - SPREAD, sandBase, spot[1]));
        BlockState sandAbove = sandbox.getBlockState(new BlockPos(spot[0] - SPREAD, sandBase + 1, spot[1]));
        GameTestSupport.check(sandTop.is(Blocks.SAND), "沙的底层该是沙，实际：" + sandTop);
        GameTestSupport.check(sandAbove.is(Blocks.SAND), "沙厚度 2，上层也该是沙，实际：" + sandAbove);

        // 冰：圆心 (spot.z + SPREAD)，地表该是冰。
        int iceBase = topAt(sandbox, spot[0], spot[1] + SPREAD);
        ElementService.Result ice = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.ICE, spot[0], spot[1] + SPREAD, 1, 1);
        GameTestSupport.logLine("元素-冰", ice.message());
        GameTestSupport.check(ice.ok(), "冰该画上去，回了：" + ice.message());
        BlockState iceState = sandbox.getBlockState(new BlockPos(spot[0], iceBase, spot[1] + SPREAD));
        GameTestSupport.check(iceState.is(Blocks.ICE), "冰圆心该是冰，实际：" + iceState);

        // 毒：圆心 (spot.z - SPREAD)，地表该是毒的替代方块（黏液块，见 ElementService 的映射口径）。
        int poisonBase = topAt(sandbox, spot[0], spot[1] - SPREAD);
        ElementService.Result poison = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.POISON, spot[0], spot[1] - SPREAD, 1, 1);
        GameTestSupport.logLine("元素-毒", poison.message());
        GameTestSupport.check(poison.ok(), "毒该画上去，回了：" + poison.message());
        BlockState poisonState = sandbox.getBlockState(new BlockPos(spot[0], poisonBase, spot[1] - SPREAD));
        GameTestSupport.check(poisonState.is(Blocks.SLIME_BLOCK),
                "毒圆心该是黏液块，实际：" + poisonState);

        // 越界落点：圆心出沙盘时回错误、不改世界。
        int size = SandboxParams.get().size();
        ElementService.Result outside = ElementService.paint(server.createCommandSourceStack(),
                ElementKind.WATER, size + 5, size + 5, 2, 1);
        GameTestSupport.check(!outside.ok(), "落点出沙盘该被拒，实际：" + outside.message());

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 脚手架（与 GodDisasterGameTest 同口径）

    private static void prepare(MinecraftServer server) {
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);
        DisasterService.reset(server);
    }

    private static void cleanup(MinecraftServer server) {
        DisasterService.reset(server);
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
        SculptService.reset(server);
        SandboxLevels.rebuild(server, SandboxLevels.builtSeed(server));
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
    }

    /**
     * 现造一块半径 {@code radius} 的平地：找一片干的实地，用核心里那条 {@code sculpt flatten}
     * 把中心列的高度铺满一圈，再按真实方块复核（口径与 {@code GodDisasterGameTest} 一致）。
     */
    private static int[] flatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        MinecraftServer server = sandbox.getServer();
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) {
                    continue;
                }
                if (!solidDry(sandbox, x, z, base)) {
                    continue;
                }
                SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                        x, z, radius + 2, SculptPlan.Mode.FLATTEN, 0);
                if (!submission.ok()) {
                    continue;
                }
                for (int i = 0; i < 64 && SculptService.pending(server) > 0; i++) {
                    SculptService.flush(server, 1);
                }
                if (flatEnough(sandbox, SandboxHeightmapSender.map(sandbox), x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        throw new AssertionError("造不出半径 " + radius + " 的平地，size=" + size);
    }

    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz,
                                      int radius, int minTop, int maxTop) {
        int base = map.topSolidAt(cx, cz);
        if (base < minTop + 8 || base > maxTop - 12) {
            return false;
        }
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (map.topSolidAt(cx + dx, cz + dz) != base) {
                    return false;
                }
                BlockPos pos = new BlockPos(cx + dx, base, cz + dz);
                BlockState state = sandbox.getBlockState(pos);
                if (!state.isSolid() || state.liquid()) {
                    return false;
                }
                if (!sandbox.getBlockState(pos.above()).isAir()) {
                    return false;
                }
                for (int y = base + 1; y < sandbox.getMaxBuildHeight(); y++) {
                    if (sandbox.getBlockState(new BlockPos(cx + dx, y, cz + dz)).isSolid()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }

    /** 从高度图上界往下扫真实方块，取最高的实心方块（跟 GodDisasterGameTest 一个口径）。 */
    private static int topAt(ServerLevel sandbox, int x, int z) {
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int probe = map.topSolidAt(x, z);
        int from = Math.min(sandbox.getMaxBuildHeight() - 1, probe + 24);
        int to = Math.max(sandbox.getMinBuildHeight(), probe - 16);
        for (int y = from; y >= to; y--) {
            if (sandbox.getBlockState(new BlockPos(x, y, z)).isSolid()) {
                return y;
            }
        }
        return probe;
    }

    /** 圆盘内该有几列（整数圆盘面积）。 */
    private static int countCells(int radius) {
        int count = 0;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    count++;
                }
            }
        }
        return count;
    }

    /** 圆内（地表顶 = base 的每列）按元素方块清点有几列。 */
    private static int countAt(ServerLevel sandbox, int[] spot, int base, ElementKind kind, int radius) {
        BlockState expected = expectedState(kind);
        int count = 0;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (sandbox.getBlockState(new BlockPos(spot[0] + dx, base, spot[1] + dz)).is(expected.getBlock())) {
                    count++;
                }
            }
        }
        return count;
    }

    /** 元素 → 该画出来的方块（口径与 {@link ElementService} 完全一致，测的是「画出来的是这个」）。 */
    private static BlockState expectedState(ElementKind kind) {
        return switch (kind) {
            case WATER -> Blocks.WATER.defaultBlockState();
            case LAVA -> Blocks.LAVA.defaultBlockState();
            case SAND -> Blocks.SAND.defaultBlockState();
            case ICE -> Blocks.ICE.defaultBlockState();
            case POISON -> Blocks.SLIME_BLOCK.defaultBlockState();
        };
    }

}
