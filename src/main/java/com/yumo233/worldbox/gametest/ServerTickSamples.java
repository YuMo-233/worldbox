package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import com.yumo233.worldbox.entity.ResidentTickMetrics;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Measures server tick work, including the production simulation on ServerTickEvent.Post. */
final class ServerTickSamples implements AutoCloseable {
    private static final int WINDOW = 1_000;
    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private final MinecraftServer server;
    private final boolean detailed;
    private final int capacity;
    private final List<Tick> recent;
    private final Consumer<ServerTickEvent.Pre> pre = this::startTick;
    private final Consumer<ServerTickEvent.Post> enteringPost = this::startPost;
    private final Consumer<ServerTickEvent.Post> post = this::finishTick;
    private ResidentTickMetrics metrics;
    private long startedAt;
    private long postAt;
    private int startedTick = -1;
    private long ticks;

    ServerTickSamples(MinecraftServer server) {
        this(server, 0);
    }

    ServerTickSamples(MinecraftServer server, int fullWindow) {
        this.server = server;
        detailed = fullWindow > 0;
        capacity = Math.max(WINDOW, fullWindow);
        recent = new ArrayList<>(capacity);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ServerTickEvent.Pre.class, pre);
        if (detailed) NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ServerTickEvent.Post.class, enteringPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ServerTickEvent.Post.class, post);
    }

    private void startTick(ServerTickEvent.Pre event) {
        if (event.getServer() != server) return;
        startedTick = server.getTickCount();
        startedAt = System.nanoTime();
    }

    private void startPost(ServerTickEvent.Post event) {
        if (event.getServer() != server || startedTick != server.getTickCount()) return;
        postAt = System.nanoTime();
        metrics = ResidentTickMetrics.begin();
    }

    private void finishTick(ServerTickEvent.Post event) {
        if (event.getServer() != server || startedTick != server.getTickCount()) return;
        long endedAt = System.nanoTime();
        if (detailed && metrics == null) return;
        var tick = metrics == null ? new Tick(startedTick, endedAt - startedAt, 0, 0, 0, 0, 0)
                : new Tick(startedTick, endedAt - startedAt, endedAt - postAt, metrics.civicNanos(),
                        metrics.residentNanos(), metrics.rosterNanos(), metrics.rosterVisits());
        endSample();
        if (recent.size() < capacity) recent.add(tick);
        else recent.set((int) (ticks % capacity), tick);
        ticks++;
    }

    private void endSample() {
        if (metrics != null) metrics.close();
        metrics = null;
        startedTick = -1;
    }

    void reset() {
        endSample();
        recent.clear();
        ticks = 0;
    }

    Stats snapshot() {
        return summarize(recent, ticks);
    }

    static Stats summarize(List<Tick> samples, long ticks) {
        if (samples.isEmpty()) return new Stats(0, 0, 0, 0);
        long[] sorted = samples.stream().mapToLong(Tick::total).sorted().toArray();
        double mean = Arrays.stream(sorted).sum() / (sorted.length * NANOS_PER_MILLI);
        double p95 = sorted[(int) Math.ceil(sorted.length * 0.95) - 1] / NANOS_PER_MILLI;
        // GameTestServer skips sleeping between ticks. Report the 20 TPS capacity estimate.
        return new Stats(ticks, p95, mean, Math.min(20.0, 1_000.0 / mean));
    }

    List<Tick> atCadence(Cadence cadence) {
        return recent.stream().filter(tick -> tick.cadence() == cadence).toList();
    }

    @Override
    public void close() {
        endSample();
        NeoForge.EVENT_BUS.unregister(pre);
        if (detailed) NeoForge.EVENT_BUS.unregister(enteringPost);
        NeoForge.EVENT_BUS.unregister(post);
    }

    /** 按服务器刻号互斥分组，逢 20 的刻也会派工。 */
    enum Cadence { ORDINARY, EVERY_5_ONLY, EVERY_20 }

    record Tick(int number, long total, long post, long civic, long residents, long roster, int visits) {
        Cadence cadence() {
            if (number % 20 == 0) return Cadence.EVERY_20;
            return number % 5 == 0 ? Cadence.EVERY_5_ONLY : Cadence.ORDINARY;
        }

        long beforePost() { return total - post; }
        long otherPost() { return post - civic - residents; }
    }

    record Stats(long ticks, double p95Millis, double meanMillis, double tps) {
        double sustainedTps(long wallNanos) {
            return wallNanos <= 0 ? 0 : Math.min(tps, ticks * 1_000_000_000.0 / wallNanos);
        }
    }
}
