package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 「若干列的地表变了 → 增量刷远景装饰层 → 重发高度图」的收口处。
 *
 * <p>远景（沙盒俯视高度图）是按整张图发的，但<i>改</i>的地方通常只有一小片：火把一片地表烧成焦黑、
 * 瘟疫把一片地表染成病斑。以前这种改动走的是「作废整张装饰层 + 全图 1024×1024 重算 + 全量重发」，
 * 而且每次都在服务端线程上同步做一遍 —— 一个正在烧的灾害每 tick 都在改方块，于是每 tick 都要
 * 整图重算，服务端线程被拖住。</p>
 *
 * <p>这里照 {@code CityPlateRefresher} 的老路子改成增量：</p>
 * <ul>
 *   <li>改成方块的调用方只报「哪几列变了」（{@link #markColumns} / {@link #markRect}），一批一次，不逐列算；</li>
 *   <li>服务端 tick 钩子（{@link #tick}）按固定节拍排空：一次只碰待刷矩形，
 *       单次时间预算 {@value #STEP_BUDGET_NANOS} 纳秒，超了下一轮接着算；</li>
 *   <li>压缩/编码丢给后台线程（{@link SandboxHeightmapSender#prepare}），主线程只管把压好的分片发出去；</li>
 *   <li>矩形合并到一定程度、或覆盖面积大到不如整图时，<b>退化</b>成整图重算并打日志说明（见 {@link #markAll}）。</li>
 * </ul>
 *
 * <p><b>线程约定</b>：{@link #markColumns}、{@link #markRect}、{@link #markAll}、{@link #tick} 都只在服务端
 * 主线程调（改方块本来就在主线程）；后台线程只碰 {@link SandboxHeightmapSender#prepare} 的产物。
 * 所以下面的队列字段不需要加锁。</p>
 */
public final class OverlayRefreshQueue {
    /** 单次（一个 tick）处理增量刷新的时间预算：10 ms。 */
    public static final long STEP_BUDGET_NANOS = 10_000_000L;
    /** 两次重发之间的最小间隔：1 秒（远景是背景画面，不需要每 tick 刷）。 */
    public static final long MIN_FLUSH_GAP_NANOS = 1_000_000_000L;
    /** 待刷矩形最多几块；再多就合并成一个包围盒。 */
    private static final int MAX_RECTS = 8;
    /** 待刷包围盒占全图的比例上限；超了就退化成整图重算（增量反而不划算）。 */
    public static final double FALLBACK_COLUMN_RATIO = 0.30d;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-overlay-resend");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicReference<SandboxHeightmapSender.Prepared> READY = new AtomicReference<>();
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean();

    private static final List<int[]> rects = new ArrayList<>(MAX_RECTS);
    private static boolean allDirty;
    private static long lastFlushAt;
    private static int refreshes;
    private static int fallbacks;
    private static long lastStepNanos;
    private static long maxStepNanos;
    private static boolean async = true;

    private OverlayRefreshQueue() {
    }

    /** 这一列的地表变了（焦黑/病斑/被挖掉一格之类）：登记一列。 */
    public static void markColumns(int x, int z) {
        markRect(x, z, x, z);
    }

    /**
     * 一片矩形里的地表都变了：登记一块。
     *
     * <p>矩形会跟已有的合并（碰到一起就取并集），最多留 {@value #MAX_RECTS} 块；
     * 再多就折成一个包围盒，包围盒还大到不合算时退化整图（{@link #markAll}）。</p>
     */
    public static void markRect(int minX, int minZ, int maxX, int maxZ) {
        if (minX > maxX || minZ > maxZ) {
            return;
        }
        // 地表方块真换了（焦黑 / 病斑 / 被挖一格）：远景覆盖色缓存的那一片先作废，重算时才会重读
        SandboxHeightmapSender.invalidateSurfaceOverrides(minX, minZ, maxX, maxZ);
        for (int[] rect : rects) {
            if (touches(rect, minX, minZ, maxX, maxZ)) {
                rect[0] = Math.min(rect[0], minX);
                rect[1] = Math.min(rect[1], minZ);
                rect[2] = Math.max(rect[2], maxX);
                rect[3] = Math.max(rect[3], maxZ);
                return;
            }
        }
        if (rects.size() >= MAX_RECTS) {
            collapse();
            markRect(minX, minZ, maxX, maxZ);
            return;
        }
        rects.add(new int[] {minX, minZ, maxX, maxZ});
    }

    /** 干脆整图重算一次（退化路线）：下一轮 tick 会 bump 版本，让远景取图时整图重来。 */
    public static void markAll() {
        allDirty = true;
        SandboxHeightmapSender.invalidateSurfaceOverrides(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE);
        rects.clear();
    }

    /** 有没有活等着刷（调试/测试用）。 */
    public static boolean pending() {
        return allDirty || !rects.isEmpty();
    }

    /** 刷完一轮打一行，前缀固定：自动化先等这一行再截图。 */
    private static void logSettled() {
        WorldBoxMod.LOGGER.info(
                "[worldbox] [far-overlay] settled pending={} busy={} refreshes={} fallbacks={} lastStepMs={} maxStepMs={}",
                pending() ? 1 : 0, busy() ? 1 : 0, refreshes, fallbacks, lastStepMillis(), maxStepMillis());
    }


    /** 已经增量刷了多少次（调试/测试用）。 */
    public static int refreshes() {
        return refreshes;
    }

    /** 退化整图多少次（调试/测试用）。正常跑灾害应该是 0。 */
    public static int fallbacks() {
        return fallbacks;
    }

    /** 最近一次增量刷新在服务端线程上花了多少毫秒。 */
    public static long lastStepMillis() {
        return lastStepNanos / 1_000_000L;
    }

    /** 历史上单次最长的一次（毫秒）。 */
    public static long maxStepMillis() {
        return maxStepNanos / 1_000_000L;
    }

    /** 待刷矩形（调试/测试用，拷贝）。 */
    public static List<int[]> pendingRects() {
        List<int[]> copy = new ArrayList<>(rects.size());
        for (int[] rect : rects) {
            copy.add(new int[] {rect[0], rect[1], rect[2], rect[3]});
        }
        return copy;
    }

    /** 有没有后台压缩在跑（调试/测试用）。 */
    public static boolean busy() {
        return IN_FLIGHT.get() || READY.get() != null;
    }

    /**
     * 服务端 tick 钩子：先看后台压好的结果（有就发），再按节拍排空待刷矩形。
     *
     * <p>调用方保证在服务端主线程上。</p>
     */
    public static void tick(ServerLevel sandbox) {
        if (sandbox == null) {
            return;
        }
        long now = System.nanoTime();
        flushReady(sandbox, now);
        if (!allDirty && rects.isEmpty()) {
            return;
        }
        if (now - lastFlushAt < MIN_FLUSH_GAP_NANOS) {
            return;
        }
        if (IN_FLIGHT.get()) {
            return;
        }
        if (allDirty) {
            allDirty = false;
            fallbacks++;
            lastFlushAt = now;
            refreshes++;
            int total = totalColumns();
            WorldBoxMod.LOGGER.info(
                    "[worldbox] [far-override] 装饰层重算：整图 {} 列（增量退化：作废装饰层，下次取图整图重算）", total);
            // 版本一 bump，下一次取图就是整图重算 —— 只在退化这一支发生。
            SandboxHeightmapSender.bumpOverlayVersion();
            enqueuePrepare(sandbox, now, 0L);
            logSettled();
            return;
        }
        List<int[]> batch = pendingRects();
        rects.clear();
        long start = System.nanoTime();
        SandboxHeightmapSender.Refresh refresh =
                SandboxHeightmapSender.refreshColumnsReported(sandbox, batch, start + STEP_BUDGET_NANOS);
        lastStepNanos = System.nanoTime() - start;
        maxStepNanos = Math.max(maxStepNanos, lastStepNanos);
        if (!refresh.done()) {
            // 这一版没啃完：矩形放回去，下一 tick 接着啃（不进节拍，免得白等一秒）。
            putBack(batch);
            return;
        }
        lastFlushAt = now;
        refreshes++;
        logSettled();
        WorldBoxMod.LOGGER.info(
                "[worldbox] [far-override] 装饰层重算：COAL={} 列，BLIGHT={} 列（增量 {} 列 / 全图 {} 列，{} 块矩形，{} ms）",
                refresh.coal(), refresh.blight(), refresh.columns(), totalColumns(), batch.size(),
                lastStepNanos / 1_000_000L);
        enqueuePrepare(sandbox, now, lastStepNanos);
    }

    private static void enqueuePrepare(ServerLevel sandbox, long now, long stepNanos) {
        if (sandbox.players().isEmpty()) {
            // 沙盘里没人看着，压了也没处发；装饰层已经是最新的，等人进来那次全量发就够了。
            return;
        }
        if (async) {
            IN_FLIGHT.set(true);
            var prepare = SandboxHeightmapSender.prepareLater(sandbox);
            WORKER.execute(() -> {
                try {
                    READY.set(prepare.get());
                } catch (RuntimeException error) {
                    WorldBoxMod.LOGGER.error("[worldbox] 远景高度图后台重算失败", error);
                } finally {
                    IN_FLIGHT.set(false);
                }
            });
        } else {
            send(sandbox, SandboxHeightmapSender.prepare(sandbox), now, stepNanos);
        }
    }

    private static void flushReady(ServerLevel sandbox, long now) {
        SandboxHeightmapSender.Prepared ready = READY.getAndSet(null);
        if (ready != null) {
            send(sandbox, ready, now, 0L);
        }
    }

    private static void send(ServerLevel sandbox, SandboxHeightmapSender.Prepared prepared, long now,
                            long stepNanos) {
        SandboxHeightmapSender.SendReport report = SandboxHeightmapSender.sendPrepared(sandbox, prepared);
        if (report == null) {
            return;
        }
        lastFlushAt = now;
        WorldBoxMod.LOGGER.info("[worldbox] 远景高度图增量重发：{}×{}，玩家 {} 人，重算 {} ms",
                report.size(), report.size(), report.players(), stepNanos / 1_000_000L);
    }

    private static void putBack(List<int[]> batch) {
        for (int[] rect : batch) {
            markRect(rect[0], rect[1], rect[2], rect[3]);
        }
    }

    /** 把待刷矩形折成一个包围盒；包围盒大到不合算就直接退化整图。 */
    private static void collapse() {
        if (rects.isEmpty()) {
            return;
        }
        int[] box = {rects.get(0)[0], rects.get(0)[1], rects.get(0)[2], rects.get(0)[3]};
        for (int[] rect : rects) {
            box[0] = Math.min(box[0], rect[0]);
            box[1] = Math.min(box[1], rect[1]);
            box[2] = Math.max(box[2], rect[2]);
            box[3] = Math.max(box[3], rect[3]);
        }
        rects.clear();
        if (columnCount(box) > totalColumns() * FALLBACK_COLUMN_RATIO) {
            markAll();
            return;
        }
        rects.add(box);
    }

    /** 两块矩形是否相接（含 1 格余量，避免「几乎连着的两片」各刷一遍）。 */
    private static boolean touches(int[] rect, int minX, int minZ, int maxX, int maxZ) {
        return minX <= rect[2] + 1 && maxX >= rect[0] - 1 && minZ <= rect[3] + 1 && maxZ >= rect[1] - 1;
    }

    private static long columnCount(int[] rect) {
        long width = (long) rect[2] - rect[0] + 1L;
        long height = (long) rect[3] - rect[1] + 1L;
        return Math.max(0L, width) * Math.max(0L, height);
    }

    private static int totalColumns() {
        int size = SandboxParams.get().size();
        return size * size;
    }

    /** 世界停了：清状态（后台线程保留，daemon）。 */
    public static void reset() {
        READY.set(null);
        rects.clear();
        allDirty = false;
        lastFlushAt = 0L;
        lastStepNanos = 0L;
        maxStepNanos = 0L;
        refreshes = 0;
        fallbacks = 0;
    }

    /** 测试用：关掉后台线程，压缩/发送全在当前线程同步做，时序才可断言。 */
    public static void setAsync(boolean enabled) {
        async = enabled;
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

    /** 日志里用的比例读数（调试用）。 */
    public static String ratioText(int covered, int total) {
        return total == 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", covered * 100.0d / total);
    }
}
