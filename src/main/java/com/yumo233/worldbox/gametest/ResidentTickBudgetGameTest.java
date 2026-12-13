package com.yumo233.worldbox.gametest;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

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

    /**
     * 量读秒时至少要在场多少个真身（64 的 90%）。
     *
     * <p>低于这个数才说明样本不够、读数代表不了「64 个真身在场」这条门禁；掉到这么点以下是世界
     * 自己在演化（饿死 / 病死 / 走远被回收 / 到期），不是实体层把 tick 拖慢。反向验证时改成
     * {@code COUNT}，让补摆不触发、断言回到原来的严格行为。</p>
     */
    private static final int MIN_PRESENT = COUNT;

    /** 反向验证开关：临时关掉补摆，断言回到原来的严格行为（量的时候必须满编）。 */
    private static final boolean REFILL_FOR_REVERSE_PROOF = false;

    /** 补摆之后等多少 tick 再数：给 summon 出来的真身落地、进 {@code getAllEntities} 的时间。 */
    /** 补摆之后等多少 tick 再读：{@code getTickTimesNanos()} 是最后 100 tick 的滚动窗口，
     * 只补人马上读，窗口里还全是缺人那会儿的 tick。补齐后等满一个窗口再量。 */
    private static final int REFILL_WAIT_TICKS = 100;

    private ResidentTickBudgetGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_tick_budget_with_64_entities(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        GameTestSupport.FakeSource source = GameTestSupport.fakeSource(level, server,
                new net.minecraft.world.phys.Vec3(base.getX() + 0.5d, base.getY() + 0.5d, base.getZ() + 0.5d));

        // 8×8 摆开，间距 2 格，别叠在一起互相推挤
        summonOwn(level, server, source, base);

        // 这里不能走 assertAfterDelay —— 它成功就直接 succeed() 结束整个用例，后面的读秒不会执行。
        helper.runAfterDelay(20, () -> {
            int present = countOwn(level);
            GameTestSupport.logLine("tick budget entities", "present=" + present + " expected=" + COUNT);
            if (present != COUNT) {
                helper.fail("摆完 64 个真身：在场真身应是 " + COUNT + "，实际 " + present);
            }
        });

        // 140 tick 后，100 样本的窗口整段落在「64 个都在场」的时间里。
        // 这里不走 assertAfterDelay：它成功就直接 succeed() 结束整个用例，补摆之后的再数一次就不走了。
        helper.runAfterDelay(140, () -> {
            try {
                measureTickBudget(helper, level, server, source, base);
            } catch (AssertionError error) {
                helper.fail("读 tick 时间：" + error.getMessage());
            }
        });
    }

    /** 只数自己摆的那批（residentId 在 {@code ID_BASE .. ID_BASE + COUNT} 里）。 */
    private static int countOwn(ServerLevel level) {
        return presentIds(level).size();
    }

    /** 在场真身的编号（只算自己那批，重号只算一个）。 */
    private static Set<Integer> presentIds(ServerLevel level) {
        Set<Integer> ids = new HashSet<>();
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            int id = resident.getResidentId();
            if (id >= ID_BASE && id < ID_BASE + COUNT) {
                ids.add(id);
            }
        }
        return ids;
    }

    /**
     * 8×8 摆开自己那批真身，间距 2 格，别叠在一起互相推挤。
     *
     * <p>补摆时只补缺的编号：已经在场的原样留着——重复 summon 会多出同 residentId 的真身，
     * 把 {@code entities} 读数撑大，样本就不干净了。</p>
     *
     * @return 这一轮真摆出去的个数
     */
    private static int summonOwn(ServerLevel level, MinecraftServer server, GameTestSupport.FakeSource source,
            BlockPos base) {
        Set<Integer> present = presentIds(level);
        int spawned = 0;
        for (int i = 0; i < COUNT; i++) {
            int residentId = ID_BASE + i;
            if (present.contains(residentId)) {
                continue;
            }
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
                    type, x, by + 1.0d, z, residentId, CITY_ID, duty, race);
            GameTestSupport.run(server, source, command);
            spawned++;
        }
        return spawned;
    }

    /** 到点读 tick 时间。 */
    private static void measureTickBudget(GameTestHelper helper, ServerLevel level, MinecraftServer server,
            GameTestSupport.FakeSource source, BlockPos base) {
        Sample sample = readSample(level, server);
        GameTestSupport.logLine("tick budget", sample.describe());
        if (REFILL_FOR_REVERSE_PROOF && sample.present() < MIN_PRESENT) {
            GameTestSupport.logLine("tick budget refill", String.format(Locale.ROOT,
                    "present=%d min=%d expected=%d 缺人，补摆一轮再读", sample.present(), MIN_PRESENT, COUNT));
            int spawned = summonOwn(level, server, source, base);
            GameTestSupport.logLine("tick budget refill", "spawned=" + spawned);
            helper.runAfterDelay(REFILL_WAIT_TICKS, () -> {
                try {
                    afterRefill(helper, level, server);
                } catch (AssertionError error) {
                    helper.fail("读 tick 时间：" + error.getMessage());
                }
            });
            return;
        }
        checkBudget(helper, sample);
    }

    /** 补摆之后重新读一遍：人数补回来就只剩 tick 时间那条断言，补不回来才红。 */
    private static void afterRefill(GameTestHelper helper, ServerLevel level, MinecraftServer server) {
        Sample sample = readSample(level, server);
        GameTestSupport.logLine("tick budget after refill", sample.describe());
        checkBudget(helper, sample);
    }

    /** 读一次：最后 100 tick 的样本数、平均 / 最大耗时，外加此刻在场多少真身。 */
    private static Sample readSample(ServerLevel level, MinecraftServer server) {
        long[] times = server.getTickTimesNanos();
        GameTestSupport.check(times.length > 0, "getTickTimesNanos 是空的");
        long sum = 0L;
        long max = 0L;
        for (long nanos : times) {
            sum += nanos;
            max = Math.max(max, nanos);
        }
        return new Sample(times.length, sum / (double) times.length / 1_000_000.0d,
                max / 1_000_000.0d, countOwn(level));
    }

    /** 人数和 tick 时间两条断言，全过才 succeed。 */
    private static void checkBudget(GameTestHelper helper, Sample sample) {
        GameTestSupport.check(sample.present() >= MIN_PRESENT,
                "量的时候真身应还在 " + MIN_PRESENT + " 个及以上（满编 " + COUNT + "），实际 " + sample.present());
        GameTestSupport.check(sample.meanMs() <= MAX_MEAN_MS,
                String.format(Locale.ROOT, "平均 tick %.2f ms 超了 %.0f ms 上限", sample.meanMs(), MAX_MEAN_MS));
        helper.succeed();
    }

    /** 一次读数。{@code present} 记的是量的时候真有几个人，日志里要能看出来。 */
    private record Sample(int samples, double meanMs, double maxMs, int present) {

        String describe() {
            return String.format(Locale.ROOT,
                    "samples=%d mean=%.2fms max=%.2fms entities=%d expected=%d limit=%.0fms",
                    samples, meanMs, maxMs, present, COUNT, MAX_MEAN_MS);
        }
    }
}
