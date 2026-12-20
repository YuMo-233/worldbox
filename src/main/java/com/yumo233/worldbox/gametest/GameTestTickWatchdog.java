package com.yumo233.worldbox.gametest;

import java.util.Map;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * GameTest 专用的 tick 级看门狗：**安全网，不替代根因修复**。
 *
 * <p>GameTest 的超时（{@code timeoutTicks}）是「tick 数」口径：它靠 server 线程每 tick 前进一次
 * 计数。可一旦某个测试在**同一条 tick 内**卡住不返回（例如在 server 线程上同步生成区块、
 * 等一个永远不会来的回调），tick 计数就再也不前进，超时永远触发不了 —— 整个 run 只能干等
 * CI 的作业帽（实测 512 档静默 26 分钟、1024 档静默 63 分钟）。
 *
 * <p>所以这里补一道**墙钟**口径的闸：独立守护线程盯着 server 线程的心跳，一条 tick 超过
 * 阈值没走完就打一份带线程栈的清晰日志，然后立刻让进程以非零码退出，CI step 秒级变红、
 * 日志里直接能看出卡在哪个方法。阈值默认 180 秒，可用系统属性
 * {@code -Dworldbox.gametest.tickWatchdogSeconds=N} 调整（调大可以，别调小到误伤正常慢帧）。
 *
 * <p>只在 {@code GameTestServer} 上生效，正式服不会挂这条线程。
 */
public final class GameTestTickWatchdog {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 一条 tick 最多允许卡多久（毫秒）。默认 180 秒。 */
    private static final long TIMEOUT_MILLIS = Long.getLong("worldbox.gametest.tickWatchdogSeconds", 180L) * 1000L;

    /** 守护线程的检查周期（毫秒）。卡住时最多晚这么久被发现。 */
    private static final long POLL_MILLIS = 500L;

    private static final Object LOCK = new Object();
    /** 当前在盯的服务器；null = 没在盯。 */
    private static volatile MinecraftServer watched;
    private static Thread thread;
    /** 最近一次「一条 tick 完整走完」的时刻（{@link System#nanoTime()}）。 */
    private static volatile long lastTickDoneNanos;
    /** 这一条 tick 是什么时候开始的；只在 tick 没走完时用来算卡了多久。 */
    private static volatile long tickStartNanos;
    /** 已经走完多少条 tick（日志里带出来，方便和 GameTest 自己的进度对账）。 */
    private static volatile long ticksDone;
    /** 上一条 tick 结束时 CityBuilder 队列里还有多少格（卡死时最有用的一条信息）。 */
    private static volatile long lastQueued = -1L;

    private GameTestTickWatchdog() {}

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!(server instanceof net.minecraft.gametest.framework.GameTestServer)) {
            return;
        }
        synchronized (LOCK) {
            if (watched != null) {
                return;
            }
            watched = server;
            tickStartNanos = System.nanoTime();
            lastTickDoneNanos = tickStartNanos;
            ticksDone = 0L;
            thread = new Thread(GameTestTickWatchdog::run, "worldbox-gametest-tick-watchdog");
            thread.setDaemon(true);
            thread.start();
            LOGGER.info("[worldbox-gametest] tick 看门狗已挂上：单条 tick 超过 {} 秒没走完就判失败并退出",
                    TIMEOUT_MILLIS / 1000L);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (LOCK) {
            if (watched != event.getServer()) {
                return;
            }
            watched = null;
            Thread t = thread;
            thread = null;
            if (t != null) {
                t.interrupt();
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Pre event) {
        if (watched != null) {
            tickStartNanos = System.nanoTime();
        }
    }

    @SubscribeEvent
    public static void onServerTickPost(ServerTickEvent.Post event) {
        if (watched == null) {
            return;
        }
        ticksDone++;
        lastTickDoneNanos = System.nanoTime();
        tickStartNanos = lastTickDoneNanos;
        try {
            lastQueued = com.yumo233.worldbox.build.CityBuilder.stats(event.getServer()).queued();
        } catch (RuntimeException e) {
            lastQueued = -1L;
        }
    }

    private static void run() {
        while (true) {
            MinecraftServer server = watched;
            if (server == null) {
                return;
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                return;
            }
            long now = System.nanoTime();
            // 基准取「本 tick 开始」和「最近一次排空有进展」里更晚的那个：
            // 清场是单个 tick 内长时间落笔（CityBuilder 每轮排空都会刷新心跳），
            // 只要还在推进就说明没卡死，不能按 tick 起点算卡了多久。
            long startedAt = Math.max(tickStartNanos,
                    com.yumo233.worldbox.build.CityBuilder.lastDrainProgressNanos());
            long stalledMillis = (now - startedAt) / 1_000_000L;
            if (stalledMillis < TIMEOUT_MILLIS) {
                continue;
            }
            reportStall(server, stalledMillis, now - lastTickDoneNanos);
            // 日志已经打出去了，这里直接让进程以非零码退出：卡住的 server 线程等不来，
            // 与其让 CI 再干等几十分钟作业帽，不如当场红、当场有栈可看。
            Runtime.getRuntime().halt(1);
        }
    }

    private static void reportStall(MinecraftServer server, long stalledMillis, long sinceLastTickNanos) {
        LOGGER.error("==================== [worldbox-gametest] tick 看门狗触发 ====================");
        LOGGER.error("[worldbox-gametest] server 线程上有一条 tick 已经卡了 {} 秒没走完（阈值 {} 秒）",
                stalledMillis / 1000L, TIMEOUT_MILLIS / 1000L);
        LOGGER.error("[worldbox-gametest] 已走完的 tick 数：{}；距上一条 tick 走完：{} 毫秒；CityBuilder 队列（上一条 tick 结束时）：{} 格",
                ticksDone, sinceLastTickNanos / 1_000_000L, lastQueued);
        LOGGER.error("[worldbox-gametest] 结论：这不是「测试太慢」，是 server 线程卡在一条 tick 里了。"
                + "GameTest 的 timeoutTicks 永远不会触发，只能靠这道墙钟闸收场。");
        LOGGER.error("[worldbox-gametest] 下面是全部线程栈，server 线程（\"Server thread\"）那一段就是卡点：");
        dumpAllThreads();
        LOGGER.error("==================== [worldbox-gametest] tick 看门狗结束 ====================");
    }

    private static void dumpAllThreads() {
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            Thread t = e.getKey();
            LOGGER.error("----- 线程 \"{}\" id={} state={} daemon={}", t.getName(), t.getId(), t.getState(), t.isDaemon());
            for (StackTraceElement frame : e.getValue()) {
                LOGGER.error("    at {}", frame);
            }
        }
    }
}
