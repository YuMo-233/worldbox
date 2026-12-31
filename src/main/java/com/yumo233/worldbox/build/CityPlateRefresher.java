package com.yumo233.worldbox.build;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.SandboxHeightmapSender;

import net.minecraft.server.level.ServerLevel;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * 城市地坪改动 → 高度图重发 的节流器（交付 B §5）。
 *
 * <p>规矩（工单硬要求）：</p>
 * <ul>
 *   <li>城市铺完<b>一批</b>方块只打一个脏标，不逐块标；</li>
 *   <li>一个 tick 钩子处理脏标，<b>两次广播至少隔 5 秒</b>；</li>
 *   <li>重算只碰变化过的城占地矩形（{@link CityPlateOverlay#pendingRects()}），
 *       服务端线程单次预算 ≤10 ms，超了下一 tick 接着算；</li>
 *   <li>压缩/编码放后台线程，主线程只把压好的结果发出去（{@link SandboxHeightmapSender#prepare}）；</li>
 *   <li>发完之后客户端照旧走 {@code acceptCompressedHeightmap}，不需要新协议。</li>
 * </ul>
 */
public final class CityPlateRefresher {
    /** 两次广播的最小间隔：5 秒。 */
    public static final long MIN_BROADCAST_GAP_NANOS = 5_000_000_000L;
    /** 服务端线程单次处理高度图的预算：10 ms。 */
    public static final long STEP_BUDGET_NANOS = 10_000_000L;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-heightmap-resend");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicReference<SandboxHeightmapSender.Prepared> READY = new AtomicReference<>();
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean();
    /** 重置纪元：reset() 会把它加一。后台重算带着开工时的纪元回来，纪元变了就丢弃结果。 */
    private static final AtomicLong EPOCH = new AtomicLong();

    private static volatile LongSupplier clock = System::nanoTime;
    private static volatile boolean async = true;

    private static boolean dirty;
    private static long lastSendAttemptAt;
    private static long lastBroadcastAt = 0L;
    private static int broadcasts;
    private static long lastStepNanos;
    private static long lastGapNanos = -1L;
    private static long totalStepNanos;
    private static long lastStepCpuNanos = -1L;

    private static final ThreadMXBean THREAD_MX = ManagementFactory.getThreadMXBean();
    private static final boolean CPU_TIME_SUPPORTED = THREAD_MX.isThreadCpuTimeSupported();

    private CityPlateRefresher() {
    }

    /** 城市改过地形了：打脏标（一批一次，别逐块调）。 */
    public static void markDirty() {
        dirty = true;
    }

    public static boolean dirty() {
        return dirty;
    }

    public static int broadcasts() {
        return broadcasts;
    }

    /** 最近一次广播距上一次的间隔（毫秒），还没广播过是 -1。 */
    public static long lastGapMillis() {
        return lastGapNanos < 0 ? -1L : lastGapNanos / 1_000_000L;
    }

    /** 最近一次服务端线程重算花了多少毫秒（G46 的「单次 ≤10 ms」看这个）。 */
    public static long lastStepMillis() {
        return lastStepNanos / 1_000_000L;
    }
    /**
     * 最近一次重算烧的 CPU 时间（毫秒）——比 {@link #lastStepMillis()} 少掉让出时间片 / GC 停顿的噪声。
     *
     * <p>量的范围与 {@link #lastStepMillis()} 相同：只有 {@code refreshColumns}，不含整图准备与广播。
     * 这台 JVM 量不到线程 CPU 时间时返回 -1。</p>
     */
    public static long lastStepCpuMillis() {
        return lastStepCpuNanos < 0L ? -1L : lastStepCpuNanos / 1_000_000L;
    }

    public static long maxStepNanos() {
        return totalStepNanos;
    }

    public static long stepBudgetNanos() {
        return STEP_BUDGET_NANOS;
    }

    /** 有没有后台压缩在跑（调试/测试用）。 */
    public static boolean busy() {
        return IN_FLIGHT.get() || READY.get() != null;
    }

    /**
     * 服务端 tick 钩子：先看后台压好的结果（有就发），再看要不要重算。
     *
     * <p>调用方保证在服务端线程上，并已判过优先级。</p>
     */
    public static void tick(ServerLevel sandbox) {
        if (sandbox == null) {
            return;
        }
        long now = clock.getAsLong();
        flushReady(sandbox, now);
        if (!dirty) {
            return;
        }
        if (now - lastSendAttemptAt < MIN_BROADCAST_GAP_NANOS) {
            return;
        }
        if (IN_FLIGHT.get()) {
            return;
        }
        long cpuStart = CPU_TIME_SUPPORTED ? THREAD_MX.getCurrentThreadCpuTime() : -1L;
        long start = System.nanoTime();
        List<int[]> rects = CityPlateOverlay.pendingRects();
        boolean done = SandboxHeightmapSender.refreshColumns(sandbox, rects, start + STEP_BUDGET_NANOS);
        lastStepNanos = System.nanoTime() - start;
        lastStepCpuNanos = cpuStart < 0L ? -1L : THREAD_MX.getCurrentThreadCpuTime() - cpuStart;
        totalStepNanos = Math.max(totalStepNanos, lastStepNanos);
        if (!done) {
            // 这一版没啃完，下一 tick 接着啃；脏标留着。
            return;
        }
        dirty = false;
        CityPlateOverlay.takeChanges();
        if (async) {
            IN_FLIGHT.set(true);
            // 带上开工纪元：reset() 之后才跑完的旧重算属于上一代状态，结果直接丢弃。
            // 没有这道闸，旧结果会塞进 READY，被下一次 flushReady 不节流地发出去
            // （CityPlateGameTest 的节流断言就被这样撞红过：async 已关，READY 却凭空多了一条）。
            long epoch = EPOCH.get();
            var prepare = SandboxHeightmapSender.prepareLater(sandbox);
            WORKER.execute(() -> {
                try {
                    SandboxHeightmapSender.Prepared prepared = prepare.get();
                    if (EPOCH.get() == epoch) {
                        READY.set(prepared);
                    }
                } catch (RuntimeException error) {
                    WorldBoxMod.LOGGER.error("[worldbox] 高度图后台重算失败", error);
                } finally {
                    if (EPOCH.get() == epoch) {
                        IN_FLIGHT.set(false);
                    }
                }
            });
        } else {
            send(sandbox, SandboxHeightmapSender.prepare(sandbox), now);
        }
    }

    private static void flushReady(ServerLevel sandbox, long now) {
        SandboxHeightmapSender.Prepared ready = READY.getAndSet(null);
        if (ready != null) {
            send(sandbox, ready, now);
        }
    }

    private static void send(ServerLevel sandbox, SandboxHeightmapSender.Prepared prepared, long now) {
        // 图没变时不发包，下一批地坪刷新仍按同样的频率处理。
        lastSendAttemptAt = now;
        SandboxHeightmapSender.SendReport report = SandboxHeightmapSender.sendPrepared(sandbox, prepared);
        if (report == null) {
            return;
        }
        if (lastBroadcastAt > 0L) {
            lastGapNanos = now - lastBroadcastAt;
        }
        lastBroadcastAt = now;
        broadcasts++;
        WorldBoxMod.LOGGER.info("[worldbox] 城市地坪高度图重发 #{}：{}×{}，玩家 {} 人，间隔 {} ms，重算 {} ms",
                broadcasts, report.size(), report.size(), report.players(),
                lastGapNanos < 0 ? "-" : String.valueOf(lastGapNanos / 1_000_000L),
                lastStepNanos / 1_000_000L);
    }

    /** 测试用：注入时钟（毫秒、纳秒口径都从同一个 supplier 来）。 */
    public static void setClock(LongSupplier supplier) {
        clock = supplier == null ? System::nanoTime : supplier;
    }

    /** 测试用：关掉后台线程，重算/压缩/发送全在当前线程同步做，时序才可断言。 */
    public static void setAsync(boolean enabled) {
        async = enabled;
    }

    /** 世界停了：清状态（后台线程保留，daemon）。 */
    public static void reset() {
        // 纪元加一：还在跑的旧重算回来后对不上号，结果与 IN_FLIGHT 都不再落地。
        EPOCH.incrementAndGet();
        READY.set(null);
        IN_FLIGHT.set(false);
        dirty = false;
        lastSendAttemptAt = 0L;
        lastBroadcastAt = 0L;
        lastGapNanos = -1L;
        lastStepNanos = 0L;
        lastStepCpuNanos = -1L;
        totalStepNanos = 0L;
        broadcasts = 0;
        CityPlateOverlay.clearAll();
    }

    /** 测试用：等后台压缩落地（最多 timeoutMillis）。 */
    public static boolean awaitIdle(long timeoutMillis) {
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        while (busy()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            try {
                Thread.sleep(5L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }
}
