package com.yumo233.worldbox.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.far.VoxelSurfaceOverride;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 门禁 G517 / G518 / G519：给 {@code /worldbox enter} 用的取图口径<b>不许读世界</b>，
 * 但地形高度不许退让，同一进程内重进世界还得立刻带着已有的覆盖色，且装饰层的刷新进度
 * 能从指令通道读到一行严格 JSON。</p>
 *
 * <p>三条用例都只断言语义结果，不管实现里调了哪个函数；也都把「世界那一刻到底是什么方块」写在断言旁边，
 * 免得读到的 NONE 是「没料」而不是「没读」。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class EnterHeightmapGameTest {

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度没注册出来");
        }
        return level;
    }

    /**
     * 保证装饰层那条链是活的：{@code decorate} 在雕塑与城市地坪两个回调都是 null 时会直接短路，
     * 覆盖色一律 NONE，两条用例就都失去意义了。生产里这两个回调由 {@code SculptService} /
     * {@code CityPlateOverlay} 自己注册；用例里不测雕塑，注册一个「这列不归我管」（-1）的回调就够，
     * 跟真实雕塑服务空闲时的行为一致。
     */
    private static void ensureOverlayChain() {
        SandboxHeightmapSender.setColumnOverride((level, x, z) -> -1);
    }

    /**
     * 挑一列有地表的格子，返回 {@code {x, z, topSolidY}}。
     *
     * <p>从棋盘中心往外找：中心那几块区块本来就被出生点加载着，改一格方块不会顺手生成一大片区块
     * （这条用例不该去踩它要防的那个坑）。</p>
     */
    private static int[] pickColumn(ServerLevel sandbox, SandboxHeightmap map) {
        int size = map.size();
        int center = size / 2;
        int minTop = sandbox.getMinBuildHeight() + 2;
        for (int radius = 0; radius <= 96; radius += 8) {
            for (int dz = -radius; dz <= radius; dz += 8) {
                for (int dx = -radius; dx <= radius; dx += 8) {
                    int x = center + dx;
                    int z = center + dz;
                    if (x < 1 || z < 1 || x >= size - 1 || z >= size - 1) {
                        continue;
                    }
                    int top = map.topSolidAt(x, z);
                    if (top > minTop && top + 1 < sandbox.getMaxBuildHeight()) {
                        return new int[] {x, z, top};
                    }
                }
            }
        }
        throw new IllegalStateException("棋盘中心 96 格内找不到一列有地表的格子（size=" + size + "）");
    }

    /** 走一次真读路径，把这一列的覆盖色记进缓存（顺带把「真读那条路没坏」也测了）。 */
    private static SandboxHeightmapSender.Refresh readColumnForReal(ServerLevel sandbox, int x, int z) {
        return SandboxHeightmapSender.refreshColumnsReported(
                sandbox, List.of(new int[] {x, z, x, z}), System.nanoTime() + 200_000_000L);
    }
    @GameTest(template = "empty", batch = "overlay_unloaded", timeoutTicks = 900)
    public void refreshingCityPlateLeavesRemoteChunksUnloaded(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams before = SandboxParams.get();
        try {
            SandboxParams.set(new SandboxParams(1024));
            ensureOverlayChain();
            SandboxHeightmapSender.invalidateCache();
            var chunks = sandbox.getChunkSource();
            int x = 1000, z = 1000;
            while (x > 0 && chunks.getChunkNow(x >> 4, z >> 4) != null) x -= 16;
            GameTestSupport.check(x > 0, "测试棋盘应有未加载的边缘区块");
            SandboxHeightmapSender.invalidateSurfaceOverrides(x, z, x, z);
            GameTestSupport.check(readColumnForReal(sandbox, x, z).done(), "整图取色应完成");
            GameTestSupport.check(chunks.getChunkNow(x >> 4, z >> 4) == null, "整图重算不应加载远处区块");
            var patch = readColumnForReal(sandbox, x, z);
            GameTestSupport.check(patch.done() && patch.columns() == 1, "增量刷新应只更新选定列");
            GameTestSupport.check(chunks.getChunkNow(x >> 4, z >> 4) == null, "地坪增量刷新不应加载远处区块");
        } finally {
            SandboxParams.set(before);
            SandboxHeightmapSender.invalidateCache();
        }
        helper.succeed();
    }


    /**
     * G517：不读世界那条口径不许真读，但地形高度一格都不许差。
     *
     * <ol>
     *   <li>把某一列地表先换成石头并真读一次 → 这一列的覆盖色缓存记成 NONE；</li>
     *   <li>换成 {@code coal_block} 并作废缓存 → 不读世界那条口径在那一列仍报 NONE
     *       （<b>读了就会读到 coal_block → COAL</b>，这是「真没读」的证据）；</li>
     *   <li>同一列走真读路径 → 报 COAL（真读那条路没被改坏）；{@code map()} 也认得出；</li>
     *   <li>两条口径的 {@code topSolid} 逐列相同 —— 只有覆盖色退让，地形没退让。</li>
     * </ol>
     */
    @GameTest(template = "empty", batch = "g517", timeoutTicks = 900)
    public void enterMapSkipsWorldReadsButKeepsHeights(GameTestHelper helper) {
        ensureOverlayChain();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        SandboxHeightmap base = SandboxHeightmapFactory.baseMap(sandbox, params.size(), params.seaLevel());

        SandboxHeightmap terrain = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        int[] spot = pickColumn(sandbox, terrain);
        int x = spot[0];
        int z = spot[1];
        int top = spot[2];
        BlockPos pos = new BlockPos(x, top, z);

        // 1) 先把这一列的覆盖色缓存归零成 NONE（历史残留不管是 COAL 还是别的，这一下都清掉）。
        //    bump 会作废整张装饰层缓存，此后第一次 refresh 走的是「还没有装饰层」那条整图重算，
        //    回执里的 COAL/BLIGHT 恒为 0（不是计数），所以这里只认「算完了」，读数留给下一改。
        sandbox.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        SandboxHeightmapSender.invalidateSurfaceOverrides(x, z, x, z);
        SandboxHeightmapSender.bumpOverlayVersion();
        GameTestSupport.check(readColumnForReal(sandbox, x, z).done(), "装饰层整图重算没算完，用例前提失效");
        SandboxHeightmapSender.Refresh normalized = readColumnForReal(sandbox, x, z);
        GameTestSupport.logLine("g517", String.format("归零 (%d,%d) y=%d：columns=%d COAL=%d BLIGHT=%d", x, z, top,
                normalized.columns(), normalized.coal(), normalized.blight()));
        GameTestSupport.check(normalized.done() && normalized.columns() == 1 && normalized.coal() == 0,
                String.format("这一列归零后真读仍报焦黑（columns=%d COAL=%d），用例前提失效",
                        normalized.columns(), normalized.coal()));

        // 2) 换成 coal_block，并作废「算过没」与装饰层整图缓存：真读路径一定会重读这一列。
        sandbox.setBlock(pos, Blocks.COAL_BLOCK.defaultBlockState(), 2);
        SandboxHeightmapSender.invalidateSurfaceOverrides(x, z, x, z);
        SandboxHeightmapSender.bumpOverlayVersion();
        GameTestSupport.logLine("g517", String.format("焦黑列：(%d,%d) y=%d → %s", x, z, top,
                sandbox.getBlockState(pos).getBlock().getName().getString()));

        // 3) 不读世界那条口径：缓存里是 NONE，世界是 coal_block，答案必须是 NONE。
        SandboxHeightmap skipped = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        GameTestSupport.logLine("g517", String.format("不读世界：(%d,%d) 覆盖 id = %d（0=NONE，1=COAL）",
                x, z, skipped.overrideAt(x, z)));
        GameTestSupport.check(skipped.overrideAt(x, z) == VoxelSurfaceOverride.NONE,
                String.format("不读世界那条口径在焦黑列 (%d,%d) 报出了覆盖 id=%d —— 说明它仍然真读世界"
                                + "（首次进入会在主线程上生成整块棋盘的区块，超看门狗 60 秒）",
                        x, z, skipped.overrideAt(x, z)));

        // 4) 真读路径必须认得出焦黑。
        SandboxHeightmapSender.Refresh refresh = readColumnForReal(sandbox, x, z);
        GameTestSupport.logLine("g517", String.format("真读这一列：columns=%d COAL=%d BLIGHT=%d",
                refresh.columns(), refresh.coal(), refresh.blight()));
        GameTestSupport.check(refresh.done() && refresh.columns() == 1 && refresh.coal() == 1,
                String.format("真读路径没认出焦黑（columns=%d COAL=%d）—— 判据「不读世界」就失去了意义",
                        refresh.columns(), refresh.coal()));

        // 5) map() 也认得出这列焦黑（不读世界那份没把装饰层污染成 NONE）。
        SandboxHeightmapSender.bumpOverlayVersion();
        SandboxHeightmap read = SandboxHeightmapSender.map(sandbox);
        GameTestSupport.check(read.overrideAt(x, z) == VoxelSurfaceOverride.COAL,
                "map() 在焦黑列报了 NONE —— 不读世界那条口径把装饰层污染了");
        GameTestSupport.check(SandboxHeightmapFactory.baseMap(sandbox, params.size(), params.seaLevel()) == base,
                "覆盖层刷新后，同一地形版本应该继续复用基础高度图");
        GameTestSupport.check(base.topSolidAt(x, z) == top && base.overrideAt(x, z) == VoxelSurfaceOverride.NONE
                        && !base.hasBiomeTint(),
                "基础高度图应保持生成器高度，且不带远景覆盖色和群系色");

        // 6) 地形高度逐列相同。
        GameTestSupport.check(read.size() == skipped.size(),
                "两条取图口径的棋盘尺寸不一致：" + skipped.size() + " vs " + read.size());
        int size = read.size();
        int diffColumns = 0;
        int firstX = -1;
        int firstZ = -1;
        for (int cz = 0; cz < size; cz++) {
            for (int cx = 0; cx < size; cx++) {
                if (skipped.topSolidAt(cx, cz) != read.topSolidAt(cx, cz)) {
                    if (diffColumns == 0) {
                        firstX = cx;
                        firstZ = cz;
                    }
                    diffColumns++;
                }
            }
        }
        GameTestSupport.logLine("g517", String.format("地形高度比对：%d×%d 共 %d 列，不一致 %d 列%s",
                size, size, (long) size * size, diffColumns,
                diffColumns == 0 ? "" : String.format("（首个 (%d,%d) %d vs %d）", firstX, firstZ,
                        skipped.topSolidAt(firstX, firstZ), read.topSolidAt(firstX, firstZ))));
        GameTestSupport.check(diffColumns == 0,
                "不读世界那条口径的地形高度跟真读那条差开了 —— 只允许覆盖色退让，地形不许退让");

        // 前提核对：世界那格真的是 coal_block，所以上面的 NONE 只可能是「没读」而不是「没料」。
        GameTestSupport.check(sandbox.getBlockState(pos).is(Blocks.COAL_BLOCK),
                "摆好的 coal_block 不见了，用例前提失效");
        helper.succeed();
    }

    /**
     * G518：同一次服务器运行内重进世界，第一帧远景就带着上次记下的焦黑。
     *
     * <p>这是「覆盖色取的是缓存现状」这个取舍的正向证据：先进一次世界，让某一列真读一次记成 COAL，
     * 再按重进世界的方式取图（{@link SandboxHeightmapSender#mapWithoutWorldReads}，一格方块都不读），
     * 那一列<b>立刻</b>就是 COAL —— 不是 NONE、也不用等装饰层刷一两秒。</p>
     *
     * <p>重进那一次取图前 bump 一次版本号，逼装饰层重算（否则会直接拿到上一次算好的那张整图，
     * 分不清「从缓存里抄到了覆盖色」还是「又读了世界」）。</p>
     */
    @GameTest(template = "empty", batch = "g518", timeoutTicks = 900)
    public void reenterKeepsOverlay(GameTestHelper helper) {
        ensureOverlayChain();
        ServerLevel sandbox = sandboxLevel(helper);

        // 第一次进世界。
        SandboxHeightmap first = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        int[] spot = pickColumn(sandbox, first);
        int x = spot[0];
        int z = spot[1];
        int top = spot[2];
        BlockPos pos = new BlockPos(x, top, z);

        // 烧掉这一列，并走一次真实读路径让它记进覆盖色。
        //   这里<b>不能</b> bump：bump 会把整张装饰层作废，紧接着的 refresh 会走「还没有装饰层」那条
        //    整图重算，回执里的 COAL/BLIGHT 恒为 0。装饰层已由上面的取图建好，rect 那条路能直接用。
        sandbox.setBlock(pos, Blocks.COAL_BLOCK.defaultBlockState(), 2);
        SandboxHeightmapSender.invalidateSurfaceOverrides(x, z, x, z);
        SandboxHeightmapSender.Refresh recorded = readColumnForReal(sandbox, x, z);
        GameTestSupport.logLine("g518", String.format("记进覆盖色：(%d,%d) y=%d columns=%d COAL=%d",
                x, z, top, recorded.columns(), recorded.coal()));
        GameTestSupport.check(recorded.done() && recorded.columns() == 1 && recorded.coal() == 1,
                String.format("真读没把焦黑记下来（columns=%d COAL=%d），这条用例的前提没成立",
                        recorded.columns(), recorded.coal()));

        // 退出再进：作废整图缓存，逼装饰层按「不读世界」重算一遍。
        SandboxHeightmapSender.bumpOverlayVersion();
        SandboxHeightmap again = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        int overlay = again.overrideAt(x, z);
        GameTestSupport.logLine("g518", String.format("重进世界：(%d,%d) 覆盖 id = %d（1=COAL）", x, z, overlay));
        GameTestSupport.check(overlay == VoxelSurfaceOverride.COAL,
                String.format("重进世界后这一列的覆盖色是 %d，不是 COAL —— 内存里的覆盖色没被这次取图用上"
                        + "（远景第一帧会看不到上次烧过的地面）", overlay));

        // 前提核对：世界那格仍真的是 coal_block（免得 COAL 是「方块自己变回去了」留下的残影）。
        GameTestSupport.check(sandbox.getBlockState(pos).is(Blocks.COAL_BLOCK),
                "摆好的 coal_block 不见了，用例前提失效");
        helper.succeed();
    }

    /**
     * G519：装饰层的刷新进度能从指令通道读到一行严格 JSON。
     *
     * <p>为什么需要：远景装饰层是异步预算刷的，画面侧场景脚本要判断「这一帧到底该不该拍」，
     * 得有个只读的、机器能解析的信号 —— 不能靠人看日志。五个字段全部对应
     * {@link OverlayRefreshQueue} 现成的只读访问器，这里连值也逐一比一遍，
     * 免得哪天有人只改了输出字符串而背地里换了数据源。</p>
     */
    @GameTest(template = "empty", batch = "g519", timeoutTicks = 900)
    public void farStatusIsMachineReadable(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        List<String> lines = runCommand(server, sandbox, 2, "worldbox far status");
        GameTestSupport.logLine("g519", "far status → " + lines);
        GameTestSupport.check(lines.size() == 1,
                "far status 应该只回一行 JSON，实际回了 " + lines.size() + " 行：" + lines);

        String json = lines.get(0).trim();
        GameTestSupport.check(json.startsWith("{") && json.endsWith("}"),
                "far status 回的不是一行 JSON 对象：" + json);
        for (String key : new String[] {"pending", "busy", "refreshes", "maxStepMillis", "lastStepMillis"}) {
            GameTestSupport.check(json.contains("\"" + key + "\""),
                    "far status 的 JSON 里缺少字段 " + key + "：" + json);
        }

        int expectedRefreshes = OverlayRefreshQueue.refreshes();
        String expected = String.format(java.util.Locale.ROOT,
                "{\"pending\":%d,\"busy\":%b,\"refreshes\":%d,\"maxStepMillis\":%d,\"lastStepMillis\":%d}",
                OverlayRefreshQueue.pending() ? 1 : 0, OverlayRefreshQueue.busy(), expectedRefreshes,
                OverlayRefreshQueue.maxStepMillis(), OverlayRefreshQueue.lastStepMillis());
        GameTestSupport.check(json.equals(expected),
                "far status 的值与 OverlayRefreshQueue 的只读访问器对不上：" + json + " vs " + expected);
        GameTestSupport.check(expectedRefreshes >= 0, "refreshes 不应该为负：" + expectedRefreshes);
        helper.succeed();
    }

    /** 走指令通道跑一条指令，把成功回话逐行收回来。 */
    private static List<String> runCommand(MinecraftServer server, ServerLevel level, int permission, String command) {
        Collector collector = new Collector();
        CommandSourceStack stack = new CommandSourceStack(collector, Vec3.ZERO, Vec2.ZERO, level,
                permission, "gametest", Component.literal("gametest"), server, null);
        server.getCommands().performPrefixedCommand(stack, command);
        return collector.messages;
    }

    /** 只收 {@code sendSuccess} 走过来的回话，其余一律不输出。 */
    private static final class Collector implements CommandSource {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
