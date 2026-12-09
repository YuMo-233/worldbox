package com.yumo233.worldbox.gametest;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.ResidentEntityService;

/**
 * G211-10：64 个居民真身在场时，服务端 tick 还够不够用。
 *
 * <p>读数取 {@link MinecraftServer#getTickTimesNanos()} —— 原版给 {@code /forge tps}
 * 用的同一份数据（最后 100 tick 的滚动窗口），所以这里跟门禁 CHECK 里「读 tick 段」
 * 是一件事。挑 GameTest 量而不是云端拍图那台机器量，是因为云端跑的是软件渲染
 * （Xvfb + llvmpipe），拍照本身会把服务端线程拖住，读数会混进渲染抖动；GameTest 是
 * 纯服务端、没有渲染，量出来的才是实体层的开销。</p>
 *
 * <p>做法：用 {@code /summon} 摆 64 个真身（走玩家也会用的那条路），等 140 tick
 * 让窗口整段落在「64 个在场」的时间里，再算平均 / 最大。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentTickBudgetGameTest {

    /** 摆多少个（= {@code Config.RESIDENT_ENTITY_CAP} 的默认值）。 */
    private static final int COUNT = 64;

    /** 居民编号起点，认自己摆的人用（别的用例也在同一世界刷人）。 */
    private static final int ID_BASE = 8000;

    private static final int CITY_ID = 9;

    /** 平均 tick 的时间上限（毫秒）。50 ms 一帧的预算留 40% 余量，跟 G211-10 写的一致。 */
    private static final double MAX_MEAN_MS = 30.0d;

    private ResidentTickBudgetGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_tick_budget_with_64_entities(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        GameTestSupport.FakeSource source = GameTestSupport.fakeSource(level, server,
                new net.minecraft.world.phys.Vec3(base.getX() + 0.5d, base.getY() + 0.5d, base.getZ() + 0.5d));

        // 8×8 摆开，间距 2 格，别叠在一起互相推挤
        for (int i = 0; i < COUNT; i++) {
            int gx = (i % 8) - 4;
            int gz = (i / 8) - 4;
            double x = base.getX() + 0.5d + gx * 2.0d;
            double z = base.getZ() + 0.5d + gz * 2.0d;
            int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    (int) Math.floor(x), (int) Math.floor(z));
            String type = switch (i % 3) {
                case 0 -> "worldbox:human_resident";
                case 1 -> "worldbox:zombie_resident";
                default -> "worldbox:skeleton_resident";
            };
            String race = switch (i % 3) {
                case 0 -> "human";
                case 1 -> "zombie";
                default -> "skeleton";
            };
            String duty = (i % 4 == 0) ? "SOLDIER" : "CITIZEN";
            String command = String.format(Locale.ROOT,
                    "summon %s %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"%s\",raceKey:\"%s\"}",
                    type, x, by + 1.0d, z, ID_BASE + i, CITY_ID, duty, race);
            GameTestSupport.run(server, source, command);
        }

        // 这里不能走 assertAfterDelay —— 它成功就直接 succeed() 结束整个用例，后面的读秒不会执行。
        helper.runAfterDelay(20, () -> {
            int present = countOwn(level);
            GameTestSupport.logLine("tick budget entities", "present=" + present + " expected=" + COUNT);
            if (present != COUNT) {
                helper.fail("摆完 64 个真身：在场真身应是 " + COUNT + "，实际 " + present);
            }
        });

        // 140 tick 后，100 样本的窗口整段落在「64 个都在场」的时间里
        GameTestSupport.assertAfterDelay(helper, 140, "读 tick 时间", () -> {
            long[] times = server.getTickTimesNanos();
            GameTestSupport.check(times.length > 0, "getTickTimesNanos 是空的");
            long sum = 0L;
            long max = 0L;
            for (long nanos : times) {
                sum += nanos;
                max = Math.max(max, nanos);
            }
            double meanMs = sum / (double) times.length / 1_000_000.0d;
            double maxMs = max / 1_000_000.0d;
            int present = countOwn(level);
            GameTestSupport.logLine("tick budget",
                    String.format(Locale.ROOT,
                            "samples=%d mean=%.2fms max=%.2fms entities=%d limit=%.0fms",
                            times.length, meanMs, maxMs, present, MAX_MEAN_MS));
            GameTestSupport.check(present == COUNT, "量的时候真身应还在 " + COUNT + "，实际 " + present);
            GameTestSupport.check(meanMs <= MAX_MEAN_MS,
                    String.format(Locale.ROOT, "平均 tick %.2f ms 超了 %.0f ms 上限", meanMs, MAX_MEAN_MS));
        });
    }

    /** 只数自己摆的那批（residentId 在 {@code ID_BASE .. ID_BASE + COUNT} 里）。 */
    private static int countOwn(ServerLevel level) {
        int n = 0;
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            int id = resident.getResidentId();
            if (id >= ID_BASE && id < ID_BASE + COUNT) {
                n++;
            }
        }
        return n;
    }
}
