package com.yumo233.worldbox.sim;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** 工棚及跨交粮等待都由民生账本持久化。 */
public final class CivicSites {
    static final int MAX_ENTRIES = 4096;
    private static final int WORLD_LIMIT = 30_000_000;
    private static final int MAX_PROGRESS = 5 * 5 * 5;

    public static final class Mine {
        public int id, cityId, owner, x, z, baseX, baseY, baseZ, turn, progress, jobId;
        public boolean paid, complete, stopped;
        public String issue = "";
    }

    public static final class Waiting {
        public int cityId, owner, worker;
        public String action = "";
        public boolean delivered;
        /** 两项为零表示没有可恢复的取货前猎单。期限使用试玩模拟时钟。 */
        public int prey;
        public long deadline;
    }

    int nextMineId = 1;
    final Map<Long, Mine> mineSites = new LinkedHashMap<>();
    final Map<Integer, Waiting> waits = new LinkedHashMap<>();

    public Collection<Mine> mines() { return Collections.unmodifiableCollection(mineSites.values()); }

    /** 露头须先由勘察确认整条矿脉未绑定，账本再锁定具体列。 */
    public Mine addMine(int cityId, int owner, int x, int z, int baseX, int baseY, int baseZ, int turn) {
        if (mineSites.size() >= MAX_ENTRIES || nextMineId == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("矿场账本已满。");
        }
        var mine = new Mine();
        mine.id = nextMineId;
        mine.cityId = cityId;
        mine.owner = owner;
        mine.x = x;
        mine.z = z;
        mine.baseX = baseX;
        mine.baseY = baseY;
        mine.baseZ = baseZ;
        mine.turn = turn;
        validateMine(mine);
        insertMine(mine);
        nextMineId++;
        return mine;
    }

    void insertMine(Mine mine) {
        if (mineSites.putIfAbsent(column(mine.x, mine.z), mine) != null) {
            throw new IllegalArgumentException("这处矿脉已有矿场记录。");
        }
    }

    public Waiting waiting(int cityId) { return waits.get(cityId); }

    public void waitFor(int cityId, int owner, int worker, String action) {
        var wait = new Waiting();
        wait.cityId = cityId;
        wait.owner = owner;
        wait.worker = worker;
        wait.action = action;
        validateWaiting(wait);
        var prior = waits.get(cityId);
        if (prior == null && waits.size() >= MAX_ENTRIES) throw new IllegalArgumentException("民生等待账本已满。");
        if (prior != null && prior.owner == owner && prior.worker == worker && prior.action.equals(action)) return;
        waits.put(cityId, wait);
    }

    public void markDelivered(int cityId, int owner, int worker) {
        var wait = waits.get(cityId);
        if (wait != null && wait.owner == owner && wait.worker == worker) {
            wait.delivered = true;
            wait.prey = 0;
            wait.deadline = 0;
        }
    }

    public void clearWait(int cityId) { waits.remove(cityId); }

    public void stopCity(int cityId, String issue) {
        Objects.requireNonNull(issue);
        clearWait(cityId);
        for (var mine : mineSites.values()) {
            if (mine.cityId != cityId || mine.stopped) continue;
            mine.stopped = true;
            mine.issue = issue;
        }
    }

    void replaceWith(CivicSites other) {
        nextMineId = other.nextMineId;
        mineSites.clear();
        mineSites.putAll(other.mineSites);
        waits.clear();
        waits.putAll(other.waits);
    }

    static void validateMine(Mine mine) {
        if (mine.id <= 0 || mine.cityId <= 0 || mine.owner <= 0 || mine.jobId < 0
                || mine.turn < 0 || mine.turn > 3 || mine.progress < 0 || mine.progress > MAX_PROGRESS
                || mine.baseY < -2048 || mine.baseY > 2042
                || !validColumn(mine.x, mine.z, 0) || !validColumn(mine.baseX, mine.baseZ, 2)
                || mine.complete && mine.progress == 0 || mine.progress > 0 && !mine.paid || mine.issue == null) {
            throw new IllegalArgumentException("矿场记录超出范围。");
        }
    }

    static void validateWaiting(Waiting wait) {
        if (wait.cityId <= 0 || wait.owner <= 0 || wait.worker <= 0
                || !("farm".equals(wait.action) || "harvest".equals(wait.action))) {
            throw new IllegalArgumentException("猎获交粮只能衔接耕种或收割。");
        }
        if (wait.prey < 0 || wait.deadline < 0 || (wait.prey == 0) != (wait.deadline == 0)
                || wait.delivered && wait.prey != 0) {
            throw new IllegalArgumentException("取货前猎单凭据无效。");
        }
    }

    static long column(int x, int z) {
        return (long) x << 32 | Integer.toUnsignedLong(z);
    }

    private static boolean validColumn(int x, int z, int edge) {
        return x >= -WORLD_LIMIT + edge && x < WORLD_LIMIT - edge
                && z >= -WORLD_LIMIT + edge && z < WORLD_LIMIT - edge;
    }
}
