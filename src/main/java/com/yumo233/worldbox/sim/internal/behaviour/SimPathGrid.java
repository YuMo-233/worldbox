package com.yumo233.worldbox.sim.internal.behaviour;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimWorldProbe;

/**
 * 模拟层共用的网格寻路（ADR 0023 第 105 行、ADR 0018 决定第 7 条）。
 *
 * <p><b>为什么不用原版 {@code PathNavigation}</b>：原版给每个实体各建一套搜索结构，几百个活跃实体撑不住；
 * 而且它吃世界实体状态和原版随机源，重放对不上。这里只有一张网格、一套搜索，输入纯数值，同输入必得
 * 同一串路径点。</p>
 *
 * <p><b>确定性</b>：开放集是 {@link PriorityQueue}，比较键为 {@code (f, h, x, z)}——把坐标本身作为
 * 最终决胜键，所以即使两个节点 f/h 完全相同，出队顺序也只由坐标决定，跟插入顺序、哈希顺序无关。
 * 同一存档重放，路径点序列逐字相同。</p>
 *
 * <p>网格步长是 {@link #CELL} 格；坐标一律向下取整到格点。起点、终点各自先量化成格点再搜。</p>
 */
public final class SimPathGrid {

    /** 网格步长（格）。A* 在格点上跑，输出再折算回世界坐标。 */
    public static final int CELL = 1;

    /** 8 邻域：直走 1、斜走 √2。顺序固定，保证同代价时的展开次序稳定。 */
    private static final int[][] NEIGHBOURS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    /** 一步走不过去的格子。模拟层没有方块碰撞表时给「全都走得通」，由调用方按需替换。 */
    public interface Passable {
        boolean passable(int gx, int gz);

        /** 从 {@code (fx,fz)} 走到本格是否安全；默认不设障碍（老的行为）。 */
        default boolean stepOk(int fx, int fz, int gx, int gz) {
            return true;
        }
    }

    private final Passable passable;

    public SimPathGrid() {
        this((gx, gz) -> true);
    }

    public SimPathGrid(Passable passable) {
        this.passable = passable;
    }

    /**
     * 棋盘边界：{@code [0, size)} 之外一律不可通行 —— 棋盘外那一圈是世界域的海洋（水体），
     * 再往外留空，两者都不能走。棋盘内的格子照旧全通。
     */
    public static SimPathGrid boardDomain(int size) {
        return new SimPathGrid((gx, gz) -> gx >= 0 && gz >= 0 && gx < size && gz < size);
    }

    /** Item 435：棋盘域 + 环境危害避让（危险格按规则表向外的 {@code avoidRadius} 也不可通行）。 */
    public static SimPathGrid boardDomain(int size, SimWorldProbe probe) {
        return new SimPathGrid(new HazardDomain(size, probe == null ? SimWorldProbe.SAFE : probe));
    }

    private static final class HazardDomain implements Passable {
        private final int size;
        private final SimWorldProbe probe;
        private final Map<Long, SimHazardRules.Kind> hazards = new HashMap<>();
        private final Map<Long, Integer> surfaces = new HashMap<>();

        HazardDomain(int size, SimWorldProbe probe) {
            this.size = size;
            this.probe = probe;
        }

        @Override
        public boolean passable(int gx, int gz) {
            if (gx < 0 || gz < 0 || gx >= this.size || gz >= this.size) {
                return false;
            }
            int radius = SimHazardRules.MAX_AVOID_RADIUS;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    SimHazardRules.Kind kind = hazard(gx + dx, gz + dz);
                    if (kind.blocksPath() && Math.max(Math.abs(dx), Math.abs(dz)) <= kind.avoidRadius()) {
                        return false;
                    }
                }
            }
            return true;
        }

        @Override
        public boolean stepOk(int fx, int fz, int gx, int gz) {
            return Math.abs(surface(gx, gz) - surface(fx, fz)) < SimHazardRules.CLIFF_DROP;
        }

        private SimHazardRules.Kind hazard(int x, int z) {
            long k = (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
            SimHazardRules.Kind known = this.hazards.get(k);
            if (known != null) {
                return known;
            }
            SimHazardRules.Kind kind = this.probe.hazardAt(x, z);
            if (kind == null) {
                kind = SimHazardRules.Kind.SAFE;
            }
            this.hazards.put(k, kind);
            return kind;
        }

        private int surface(int x, int z) {
            long k = (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
            Integer known = this.surfaces.get(k);
            if (known != null) {
                return known;
            }
            int y = this.probe.surfaceY(x, z);
            this.surfaces.put(k, y);
            return y;
        }
    }

    /**
     * 求一条从 {@code (fromX,fromZ)} 到 {@code (toX,toZ)} 的路径点序列，含起点与终点。
     *
     * @return 世界坐标路径点（格心 {@code +0.5}）；无解返回空列表（调用方按「放弃」处理，不重试）
     */
    public List<Point> find(double fromX, double fromZ, double toX, double toZ) {
        int sx = cell(fromX);
        int sz = cell(fromZ);
        int tx = cell(toX);
        int tz = cell(toZ);

        if (!this.passable.passable(tx, tz)) {
            return List.of();
        }
        if (!this.passable.passable(sx, sz)) {
            return List.of();
        }
        if (sx == tx && sz == tz) {
            return List.of(point(tx, tz));
        }

        Map<Long, Node> open = new HashMap<>();
        Set<Long> closed = new HashSet<>();
        PriorityQueue<Node> queue = new PriorityQueue<>(SimPathGrid::compare);

        Node start = new Node(sx, sz, 0.0, heuristic(sx, sz, tx, tz), null);
        open.put(key(sx, sz), start);
        queue.add(start);

        int guard = 0;
        int guardLimit = 4096;
        while (!queue.isEmpty()) {
            Node current = queue.poll();
            if (!open.containsKey(key(current.x, current.z))) {
                continue; // 已被更优路径取代
            }
            if (++guard > guardLimit) {
                return List.of();
            }
            if (current.x == tx && current.z == tz) {
                return trace(current);
            }
            open.remove(key(current.x, current.z));
            closed.add(key(current.x, current.z));

            for (int[] step : NEIGHBOURS) {
                int nx = current.x + step[0] * CELL;
                int nz = current.z + step[1] * CELL;
                if (!this.passable.passable(nx, nz)) {
                    continue;
                }
                if (!this.passable.stepOk(current.x, current.z, nx, nz)) {
                    continue;
                }
                long nk = key(nx, nz);
                if (closed.contains(nk)) {
                    continue;
                }
                double stepCost = (step[0] != 0 && step[1] != 0) ? Math.sqrt(2.0) : 1.0;
                double g = current.g + stepCost;
                Node known = open.get(nk);
                if (known != null && known.g <= g) {
                    continue;
                }
                Node next = new Node(nx, nz, g, heuristic(nx, nz, tx, tz), current);
                open.put(nk, next);
                queue.add(next);
            }
        }
        return List.of();
    }

    /** 出队比较：(f, h, x, z) 四级决胜，保证展开次序只由坐标决定。 */
    private static int compare(Node a, Node b) {
        int c = Double.compare(a.g + a.h, b.g + b.h);
        if (c != 0) {
            return c;
        }
        c = Double.compare(a.h, b.h);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(a.x, b.x);
        return c != 0 ? c : Integer.compare(a.z, b.z);
    }

    /** 八方向距离（对齐斜走代价，A* 保持可采纳）。 */
    private static double heuristic(int x, int z, int tx, int tz) {
        int dx = Math.abs(x - tx);
        int dz = Math.abs(z - tz);
        int min = Math.min(dx, dz);
        int max = Math.max(dx, dz);
        return (max - min) + min * Math.sqrt(2.0);
    }

    private static List<Point> trace(Node end) {
        ArrayDeque<Node> stack = new ArrayDeque<>();
        for (Node n = end; n != null; n = n.parent) {
            stack.push(n);
        }
        List<Point> out = new ArrayList<>(stack.size());
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            out.add(point(n.x, n.z));
        }
        return Collections.unmodifiableList(out);
    }

    /** 格点 → 路径点（格心）。 */
    private static Point point(int gx, int gz) {
        return new Point(gx + 0.5d, gz + 0.5d);
    }

    /** 世界坐标 → 格点。 */
    static int cell(double v) {
        return (int) Math.floor(v / CELL);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** 一个路径点（世界坐标，格心）。 */
    public record Point(double x, double z) {
    }

    private static final class Node {
        final int x;
        final int z;
        final double g;
        final double h;
        final Node parent;

        Node(int x, int z, double g, double h, Node parent) {
            this.x = x;
            this.z = z;
            this.g = g;
            this.h = h;
            this.parent = parent;
        }
    }
}
