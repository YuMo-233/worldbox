package com.yumo233.worldbox.entity;

/** 主线程单刻的居民开销。仅负载取样期间挂载，名册筛选计入经营总耗时。 */
public final class ResidentTickMetrics implements AutoCloseable {
    private static final ThreadLocal<ResidentTickMetrics> ACTIVE = new ThreadLocal<>();

    private long civicNanos;
    private long residentNanos;
    private long rosterNanos;
    private int rosterVisits;

    private ResidentTickMetrics() {}

    public static ResidentTickMetrics begin() {
        var sample = new ResidentTickMetrics();
        ACTIVE.set(sample);
        return sample;
    }

    static ResidentTickMetrics current() { return ACTIVE.get(); }

    void civic(long nanos) { civicNanos += nanos; }
    void residents(long nanos) { residentNanos += nanos; }
    void roster(long nanos, int visits) {
        rosterNanos += nanos;
        rosterVisits += visits;
    }

    public long civicNanos() { return civicNanos; }
    public long residentNanos() { return residentNanos; }
    public long rosterNanos() { return rosterNanos; }
    public int rosterVisits() { return rosterVisits; }

    @Override
    public void close() {
        if (ACTIVE.get() == this) ACTIVE.remove();
    }
}
