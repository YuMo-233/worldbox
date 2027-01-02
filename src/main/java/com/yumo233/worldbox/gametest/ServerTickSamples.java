package com.yumo233.worldbox.gametest;

import java.util.Arrays;
import java.util.function.Consumer;

import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Measures server tick work, including the production simulation on ServerTickEvent.Post. */
final class ServerTickSamples implements AutoCloseable {
    private static final int WINDOW = 1_000;
    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private final MinecraftServer server;
    private final long[] elapsed = new long[WINDOW];
    private final Consumer<ServerTickEvent.Pre> pre = this::startTick;
    private final Consumer<ServerTickEvent.Post> post = this::finishTick;
    private long startedAt;
    private int startedTick = -1;
    private long ticks;

    ServerTickSamples(MinecraftServer server) {
        this.server = server;
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ServerTickEvent.Pre.class, pre);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ServerTickEvent.Post.class, post);
    }

    private void startTick(ServerTickEvent.Pre event) {
        if (event.getServer() != server) return;
        startedTick = server.getTickCount();
        startedAt = System.nanoTime();
    }

    private void finishTick(ServerTickEvent.Post event) {
        if (event.getServer() != server || startedTick != server.getTickCount()) return;
        elapsed[(int) (ticks % WINDOW)] = System.nanoTime() - startedAt;
        ticks++;
    }

    void reset() {
        startedTick = -1;
        ticks = 0;
    }

    Stats snapshot() {
        int count = (int) Math.min(ticks, WINDOW);
        if (count == 0) return new Stats(0, 0, 0, 0);
        long[] sorted = Arrays.copyOf(elapsed, count);
        Arrays.sort(sorted);
        long total = 0;
        for (long nanos : sorted) total += nanos;
        double mean = total / (count * NANOS_PER_MILLI);
        double p95 = sorted[(int) Math.ceil(count * 0.95) - 1] / NANOS_PER_MILLI;
        // GameTestServer skips sleeping between ticks. Report the 20 TPS capacity estimate.
        return new Stats(ticks, p95, mean, Math.min(20.0, 1_000.0 / mean));
    }

    @Override
    public void close() {
        NeoForge.EVENT_BUS.unregister(pre);
        NeoForge.EVENT_BUS.unregister(post);
    }

    record Stats(long ticks, double p95Millis, double meanMillis, double tps) {}
}
