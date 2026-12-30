package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 服务端主线程持有一份城市状态。每位观看者只记本次观看编号和是否收到基准。 */
final class BuildGrowthSync<P> {
    @FunctionalInterface
    interface Delivery<P> {
        void send(P player, long viewId, byte[] data);
    }

    private static final class Viewer {
        final long viewId;
        boolean based;

        Viewer(long viewId) {
            this.viewId = viewId;
        }
    }

    private final Map<P, Viewer> viewers = new IdentityHashMap<>();
    private Map<Integer, BuildGrowth.City> cities = Map.of();
    private List<byte[]> baseline;
    private boolean initialized;
    private long revision;
    private long gameTimeMillis;

    void watch(P player, long viewId, boolean allowed) {
        if (!allowed || viewId == 0) {
            forget(player);
        } else if (viewId > 0) {
            Viewer viewer = viewers.get(player);
            if (viewer == null || viewer.viewId != viewId) {
                viewers.put(player, new Viewer(viewId));
            }
        }
    }

    void forget(P player) {
        if (viewers.remove(player) != null && viewers.isEmpty()) {
            resetBaseline();
        }
    }

    void retain(Predicate<P> allowed) {
        if (viewers.keySet().removeIf(allowed.negate()) && viewers.isEmpty()) {
            resetBaseline();
        }
    }

    boolean hasViewers() {
        return !viewers.isEmpty();
    }

    boolean needsBaseline() {
        for (Viewer viewer : viewers.values()) {
            if (!viewer.based) {
                return true;
            }
        }
        return false;
    }

    long revision() {
        return revision;
    }

    void resetBaseline() {
        cities = Map.of();
        baseline = null;
        initialized = false;
        for (Viewer viewer : viewers.values()) {
            viewer.based = false;
        }
    }

    void publish(List<BuildGrowth.City> current, long nowMillis, Delivery<P> delivery) {
        if (viewers.isEmpty()) {
            return;
        }
        Map<Integer, BuildGrowth.City> next = new LinkedHashMap<>();
        List<BuildGrowth.City> changed = new ArrayList<>();
        for (BuildGrowth.City city : current) {
            next.put(city.cityId(), city);
            if (!city.equals(cities.get(city.cityId()))) {
                changed.add(city);
            }
        }
        List<Integer> removed = new ArrayList<>();
        for (int id : cities.keySet()) {
            if (!next.containsKey(id)) {
                removed.add(id);
            }
        }

        boolean changedView = !initialized || !changed.isEmpty() || !removed.isEmpty();
        if (changedView) {
            initialized = true;
            cities = next;
            revision++;
            gameTimeMillis = nowMillis;
            baseline = null;
        }

        List<byte[]> delta = null;
        for (var entry : viewers.entrySet()) {
            Viewer viewer = entry.getValue();
            List<byte[]> packets;
            if (!viewer.based) {
                if (baseline == null) {
                    baseline = BuildGrowth.encode(revision, gameTimeMillis, true, current, List.of());
                }
                packets = baseline;
            } else if (changedView) {
                if (delta == null) {
                    delta = BuildGrowth.encode(revision, gameTimeMillis, false, changed, removed);
                }
                packets = delta;
            } else {
                continue;
            }
            for (byte[] packet : packets) {
                delivery.send(entry.getKey(), viewer.viewId, packet);
            }
            viewer.based = true;
        }
    }
}
