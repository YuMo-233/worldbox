package com.yumo233.worldbox.client.render;

/** A short, bounded history of positions that the renderer has actually observed. */
final class SpriteMotion {
    record Point(float x, float y, float z) {
        float distanceXZ(Point other) {
            return (float) Math.hypot(x - other.x, z - other.z);
        }
    }

    record Path(Point start, Point turn, Point end, float startAt, float turnAt, float endAt) {
        static Path still(Point point) {
            return new Path(point, point, point, 0, 0, 0);
        }

        static Path step(Point from, Point to, float startAt, float endAt) {
            return new Path(from, from, to, startAt, startAt, endAt);
        }

        Point at(float time) {
            if (time >= endAt) return end;
            if (time < turnAt) return between(start, turn, portion(time, startAt, turnAt));
            return between(turn, end, portion(time, turnAt, endAt));
        }
    }

    @FunctionalInterface
    interface Passage {
        boolean allows(Point from, Point to);
    }

    /** A zero-based clock that freezes with the simulation and ignores time spent paused. */
    static final class Clock {
        private long previous;
        private boolean initialized;
        private boolean running;
        private long elapsed;

        float advance(long wallMillis, boolean nextRunning) {
            if (initialized && running && nextRunning) elapsed += Math.max(0, wallMillis - previous);
            initialized = true;
            previous = wallMillis;
            running = nextRunning;
            return elapsed / 1000.0f;
        }
    }

    private SpriteMotion() {}

    /** Samples the client tick and its fraction without advancing across a pause. */
    static final class TickClock {
        private double last = Double.NaN;
        private double elapsed;
        private boolean running;

        double advance(double tick, boolean nextRunning) {
            if (running && nextRunning && !Double.isNaN(last)) elapsed += Math.max(0.0, tick - last);
            last = tick;
            running = nextRunning;
            return elapsed;
        }

        void reset() {
            last = Double.NaN;
            elapsed = 0;
            running = false;
        }
    }

    static Path observe(Path old, Point next, float now, float duration, float maxStep, Passage passage) {
        if (old == null) return Path.still(next);
        if (old.end.equals(next)) return old;
        if (duration <= 0 || old.end.distanceXZ(next) > maxStep || !passage.allows(old.end, next)) {
            return Path.still(next);
        }
        if (now >= old.endAt) return Path.step(old.end, next, now, now + duration);

        Point drawn = old.at(now);
        // Keep the observed corner while a segment is in flight. If a third sample arrives before
        // that corner, only merge the two later legs when they describe the same line of travel.
        Point waypoint = old.end;
        if (now < old.turnAt) {
            waypoint = old.turn;
            float first = waypoint.distanceXZ(old.end);
            float second = old.end.distanceXZ(next);
            if (first + second - waypoint.distanceXZ(next) > 0.001f || !passage.allows(waypoint, next)) {
                return Path.still(next);
            }
        }
        float firstLeg = drawn.distanceXZ(waypoint);
        float secondLeg = waypoint.distanceXZ(next);
        float turnAt = now + duration * firstLeg / Math.max(0.001f, firstLeg + secondLeg);
        return new Path(drawn, waypoint, next, now, turnAt, now + duration);
    }

    /** Reject skipped cliffs, water and blocked diagonal corners on a short observed segment. */
    static boolean followsGround(Point from, Point to, Height height, int minY) {
        int steps = Math.max(1, (int) Math.ceil(from.distanceXZ(to) * 4));
        int cellX = (int) Math.floor(from.x);
        int cellZ = (int) Math.floor(from.z);
        int ground = height.at(cellX, cellZ);
        if (ground < minY || Math.abs(from.y - to.y) > 1.01f) return false;
        for (int step = 1; step <= steps; step++) {
            float progress = (float) step / steps;
            int x = (int) Math.floor(from.x + (to.x - from.x) * progress);
            int z = (int) Math.floor(from.z + (to.z - from.z) * progress);
            int next = height.at(x, z);
            if (!walkable(ground, next, minY) || next + 1.01f > Math.min(from.y, to.y)) return false;
            if (x != cellX && z != cellZ
                    && (!walkable(ground, height.at(x, cellZ), minY)
                    || !walkable(ground, height.at(cellX, z), minY))) return false;
            cellX = x;
            cellZ = z;
            ground = next;
        }
        return true;
    }

    @FunctionalInterface
    interface Height {
        int at(int x, int z);
    }

    private static boolean walkable(int from, int to, int minY) {
        return to >= minY && Math.abs(from - to) <= 1;
    }

    private static float portion(float now, float start, float end) {
        return Math.max(0, Math.min(1, (now - start) / Math.max(0.000001f, end - start)));
    }

    private static Point between(Point a, Point b, float t) {
        return new Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
    }
}
