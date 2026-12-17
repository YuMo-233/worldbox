package com.yumo233.worldbox.plan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 城市路网规划器：纯 Java，只吃整数坐标和只读地形读数，不 import 任何 Minecraft 类型。
 *
 * <p>三步，全部由 {@code (seed, cityId, 中心, tier, 人口)} 唯一决定：</p>
 * <ol>
 *   <li>路网：主十字（宽 3）＋按 L-system 一代支路长出来的 45° 斜向放射街＋环城路（tier≥2）；</li>
 *   <li>临街宅基地：按环序扫街边格，沿离街方向按边长长出方屋，屋与屋之间保 1 格巷；</li>
 *   <li>WFC 局部补位：临街位不够 {@code housesWanted} 时，在块内空格上跑一次
 *       「房—空」二值波函数塌缩（相邻格不能同时为房），补上不临街的屋子。</li>
 * </ol>
 * <p>参考了 MIT 的 t-mw/citygen（Parish–Müller 生长主街＋沿街切地块）与 DeBroglie 的 WFC 约束传播思路，
 * 代码为本仓库自己写的，没有引入任何新依赖。</p>
 */
public final class CityPlanner {
    private CityPlanner() {}

    /** 只读地形读数（世界坐标 → 地表高度）。 */
    public interface Terrain {
        int groundY(int x, int z);
    }

    /** 规划规格：常量都来自既有 {@code CityPlots} / {@code CityLayout}，由调用方传入。 */
    public record Spec(int minSide, int maxSide, int plazaHalf, int innerRadius,
                       int wallRadius, int wallRings, int palaceHalfWidth, int palaceHalfDepth) {}

    static final int[] DX = {0, 1, 0, -1};
    static final int[] DZ = {-1, 0, 1, 0};

    public static CityPlan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                                int housesWanted, Spec spec, Terrain terrain) {
        return new Builder(seed, cityId, cityX, cityZ, tier, population, housesWanted, spec, terrain).run();
    }

    static long cellKey(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    /** 与 {@code SimRules.mix} 同族的小混洗：只做位运算，跨平台确定。 */
    static long mix(long a, long b, long c, long d) {
        long h = 0x9E3779B97F4A7C15L ^ a;
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        h ^= b * 0xC4CEB9FE1A85EC53L;
        h = (h ^ (h >>> 33)) * 0xC4CEB9FE1A85EC53L;
        h ^= c + 0x165667B19E3779F9L;
        h = (h ^ (h >>> 29)) * 0xFF51AFD7ED558CCDL;
        h ^= d * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 32)) * 0xD6E8FEB86659FD93L;
        return h ^ (h >>> 32);
    }

    /** 方环（切比雪夫半径 r）上的格数。 */
    static int ringCount(int r) {
        return r <= 0 ? 1 : 8 * r;
    }

    /** 方环上第 k 格的相对偏移，写入 {@code out[0]=dx, out[1]=dz}；k 走一圈无重复。 */
    static void ringCell(int r, int k, int[] out) {
        if (r <= 0) {
            out[0] = 0;
            out[1] = 0;
            return;
        }
        int two = 2 * r;
        if (k < two) {
            out[0] = -r + k;
            out[1] = -r;
        } else if (k < 2 * two) {
            out[0] = r;
            out[1] = -r + (k - two);
        } else if (k < 3 * two) {
            out[0] = r - (k - 2 * two);
            out[1] = r;
        } else {
            out[0] = -r;
            out[1] = r - (k - 3 * two);
        }
    }

    static int chebyshev(int dx, int dz) {
        return Math.max(Math.abs(dx), Math.abs(dz));
    }

    private static final class Builder {
        private final long seed;
        private final int cityId;
        private final int cx;
        private final int cz;
        private final int tier;
        private final int population;
        private final int housesWanted;
        private final Spec spec;
        private final Terrain terrain;
        private final int outer;
        private final int[] tmp = new int[2];
        private final LinkedHashMap<Long, Integer> roadKind = new LinkedHashMap<>();
        private final HashSet<Long> reserved = new HashSet<>();
        private final HashSet<Long> blocked = new HashSet<>();
        private final ArrayList<CityPlan.Lot> lots = new ArrayList<>();
        private final ArrayList<CityPlan.Building> buildings = new ArrayList<>();
        private final ArrayList<CityPlan.WallCell> wallLoop = new ArrayList<>();
        private int wfcBuildings;

        Builder(long seed, int cityId, int cx, int cz, int tier, int population, int housesWanted,
                Spec spec, Terrain terrain) {
            this.seed = seed;
            this.cityId = cityId;
            this.cx = cx;
            this.cz = cz;
            this.tier = tier;
            this.population = population;
            this.housesWanted = Math.max(0, housesWanted);
            this.spec = spec;
            this.terrain = terrain;
            this.outer = Math.max(spec.innerRadius() + 2, spec.wallRadius());
        }

        CityPlan run() {
            markReserved();
            buildRoads();
            placeFrontage();
            if (buildings.size() < housesWanted) {
                wfcBuildings = wfcFill();
            }
            buildWallLoop();
            sampleTerrain();
            return new CityPlan(seed, cityId, cx, cz, tier, population, spec.plazaHalf(),
                    spec.innerRadius(), spec.wallRadius(), spec.wallRings(), terrainMin, terrainMax,
                    wfcBuildings, new ArrayList<>(roadCells()), lots, buildings, wallLoop);
        }

        private int terrainMin = Integer.MAX_VALUE;
        private int terrainMax = Integer.MIN_VALUE;

        // ------------------------------------------------------------ 排除区

        private void markReserved() {
            int p = spec.plazaHalf() + 1;
            markRect(cx - p, cz - p, cx + p, cz + p);
            int pw = spec.palaceHalfWidth();
            int pd = spec.palaceHalfDepth();
            if (pw > 0 && pd > 0) {
                markRect(cx - pw - 1, cz - pd - 1, cx + pw + 1, cz + pd + 1);
            }
        }

        private void markRect(int x0, int z0, int x1, int z1) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    reserved.add(cellKey(x, z));
                }
            }
        }

        // ------------------------------------------------------------ 路网

        private void buildRoads() {
            for (int d = -outer; d <= outer; d++) {
                for (int w = -1; w <= 1; w++) {
                    addRoad(cx + d, cz + w, CityPlan.ROAD_MAIN);
                    addRoad(cx + w, cz + d, CityPlan.ROAD_MAIN);
                }
            }
            if (tier >= 2) {
                int ringR = Math.max(spec.plazaHalf() + 2, spec.innerRadius() - 1);
                addRing(ringR, CityPlan.ROAD_RING);
                if (tier >= 4) {
                    int mid = Math.max(spec.plazaHalf() + 3, spec.innerRadius() / 2);
                    if (mid < ringR - 3) {
                        addRing(mid, CityPlan.ROAD_RING);
                    }
                }
            }
            int branches = tier >= 2 ? 8 : 4;
            for (int i = 0; i < branches; i++) {
                growBranch(i);
            }
        }

        private void addRing(int r, int kind) {
            for (int d = -r; d <= r; d++) {
                addRoad(cx - r, cz + d, kind);
                addRoad(cx + r, cz + d, kind);
                addRoad(cx + d, cz - r, kind);
                addRoad(cx + d, cz + r, kind);
            }
        }

        private void addRoad(int x, int z, int kind) {
            long k = cellKey(x, z);
            Integer had = roadKind.get(k);
            if (had == null || kind < had) {
                roadKind.put(k, kind);
            }
        }

        /**
         * L-system 一代：在主十字的某条大道上取一点，朝 45° 长出一条斜街，直到碰到环城路/边界。
         * 斜线按「横一步、竖一步」走，并补格保证 4 邻接连通。
         */
        private void growBranch(int i) {
            long h = mix(seed, cityId, i, 0x0B4A5A17L);
            int axis = (int) Math.floorMod(h, 4L);
            int side = ((h >>> 21) & 1L) == 0L ? 1 : -1;
            int perp = (axis + (side > 0 ? 1 : 3)) & 3;
            int r0 = spec.plazaHalf() + 3 + (int) Math.floorMod(h >>> 33, 7L);
            int sx = cx + DX[axis] * r0;
            int sz = cz + DZ[axis] * r0;
            int ddx = DX[axis] + DX[perp];
            int ddz = DZ[axis] + DZ[perp];
            int limit = Math.min(spec.innerRadius() + 2, Math.min(outer, spec.wallRadius()));
            for (int s = 0; s < 3 * spec.innerRadius() + 8; s++) {
                int x = sx + ddx * s;
                int z = sz + ddz * s;
                if (chebyshev(x - cx, z - cz) > limit) {
                    break;
                }
                if (s > 0) {
                    addRoad(x - ddx, z, CityPlan.ROAD_STREET);
                }
                addRoad(x, z, CityPlan.ROAD_STREET);
            }
        }

        // ------------------------------------------------------------ 临街宅基地

        private void placeFrontage() {
            for (int r = 0; r <= spec.innerRadius() && buildings.size() < housesWanted; r++) {
                int count = ringCount(r);
                for (int k = 0; k < count && buildings.size() < housesWanted; k++) {
                    ringCell(r, k, tmp);
                    tryFrontageAt(cx + tmp[0], cz + tmp[1]);
                }
            }
        }

        private void tryFrontageAt(int x, int z) {
            long k = cellKey(x, z);
            if (roadKind.containsKey(k) || reserved.contains(k) || blocked.contains(k)) {
                return;
            }
            int facing = -1;
            for (int d = 0; d < 4; d++) {
                if (roadKind.containsKey(cellKey(x + DX[d], z + DZ[d]))) {
                    facing = d;
                    break;
                }
            }
            if (facing < 0) {
                return;
            }
            placeBuilding(x, z, facing, pickSize(x, z));
        }

        private int pickSize(int x, int z) {
            int span = spec.maxSide() - spec.minSide();
            if (span <= 0) {
                return Math.max(3, spec.minSide());
            }
            long h = mix(seed, cityId, cellKey(x, z), 0x51E5L);
            int roll = (int) Math.floorMod(h, 100L);
            if (roll < 55) {
                return spec.minSide();
            }
            return spec.minSide() + (int) Math.floorMod(h >>> 12, (long) span + 1L);
        }

        /**
         * 从临街面中格 {@code (ax, az)} 朝离街方向长出一栋边长 {@code size} 的房子。
         * 占地连外扩 1 格巷子都不能压到别的房/路/广场（临街那一面可以是路）。
         */
        private boolean placeBuilding(int ax, int az, int facing, int size) {
            int minX;
            int minZ;
            switch (facing) {
                case CityPlan.FACE_NORTH -> {
                    minX = ax - (size - 1) / 2;
                    minZ = az;
                }
                case CityPlan.FACE_EAST -> {
                    minX = ax - (size - 1);
                    minZ = az - (size - 1) / 2;
                }
                case CityPlan.FACE_SOUTH -> {
                    minX = ax - (size - 1) / 2;
                    minZ = az - (size - 1);
                }
                default -> {
                    minX = ax;
                    minZ = az - (size - 1) / 2;
                }
            }
            int maxX = minX + size - 1;
            int maxZ = minZ + size - 1;
            for (int z = minZ - 1; z <= maxZ + 1; z++) {
                for (int x = minX - 1; x <= maxX + 1; x++) {
                    boolean inside = x >= minX && x <= maxX && z >= minZ && z <= maxZ;
                    if (chebyshev(x - cx, z - cz) > spec.innerRadius()) {
                        if (inside) {
                            return false;
                        }
                        continue;
                    }
                    long k = cellKey(x, z);
                    if (inside) {
                        if (roadKind.containsKey(k) || reserved.contains(k) || blocked.contains(k)) {
                            return false;
                        }
                    } else if (blocked.contains(k) || reserved.contains(k)) {
                        return false;
                    }
                }
            }
            for (int z = minZ - 1; z <= maxZ + 1; z++) {
                for (int x = minX - 1; x <= maxX + 1; x++) {
                    blocked.add(cellKey(x, z));
                }
            }
            int index = buildings.size();
            buildings.add(new CityPlan.Building(index, minX, minZ, size, facing, ax, az));
            lots.add(new CityPlan.Lot(index, minX, minZ, size, size, facing, ax + DX[facing], az + DZ[facing]));
            return true;
        }

        // ------------------------------------------------------------ WFC 补位

        /** 四向最近道路所在方向（从该格指向路）；没有路返回 -1。 */
        private int nearestRoadDir(int x, int z) {
            int bestDir = -1;
            int bestDist = Integer.MAX_VALUE;
            int reach = 2 * spec.innerRadius() + 2;
            for (int d = 0; d < 4; d++) {
                for (int step = 1; step <= reach; step++) {
                    int nx = x + DX[d] * step;
                    int nz = z + DZ[d] * step;
                    if (chebyshev(nx - cx, nz - cz) > spec.innerRadius()) {
                        break;
                    }
                    if (roadKind.containsKey(cellKey(nx, nz))) {
                        if (step < bestDist) {
                            bestDist = step;
                            bestDir = d;
                        }
                        break;
                    }
                }
            }
            return bestDir;
        }

        /**
         * 波函数塌缩：候选格（城内空格）的取值域是 {空, 房}，约束是「4 邻格不能同时为房」。
         * 每轮挑一个未定格，按混洗决定试「房」还是「空」，做 AC-3 式传播；矛盾就回滚换另一个值。
         * 全部定完后按格序尝试落位（占地校验与临街宅基地同一把尺）。
         */
        private int wfcFill() {
            ArrayList<Integer> xs = new ArrayList<>();
            ArrayList<Integer> zs = new ArrayList<>();
            HashMap<Long, Integer> indexOf = new HashMap<>();
            for (int r = 0; r <= spec.innerRadius(); r++) {
                int count = ringCount(r);
                for (int k = 0; k < count; k++) {
                    ringCell(r, k, tmp);
                    int x = cx + tmp[0];
                    int z = cz + tmp[1];
                    long key = cellKey(x, z);
                    if (roadKind.containsKey(key) || reserved.contains(key) || blocked.contains(key)) {
                        continue;
                    }
                    indexOf.put(key, xs.size());
                    xs.add(x);
                    zs.add(z);
                }
            }
            int n = xs.size();
            if (n == 0) {
                return 0;
            }
            int[] dom = new int[n];
            Arrays.fill(dom, 3);
            int[][] nb = new int[n][];
            for (int i = 0; i < n; i++) {
                int x = xs.get(i);
                int z = zs.get(i);
                int m = 0;
                int[] link = new int[4];
                for (int d = 0; d < 4; d++) {
                    Integer j = indexOf.get(cellKey(x + DX[d], z + DZ[d]));
                    if (j != null) {
                        link[m++] = j;
                    }
                }
                nb[i] = Arrays.copyOf(link, m);
            }
            int round = 0;
            while (true) {
                int open = 0;
                for (int i = 0; i < n; i++) {
                    if (dom[i] == 3) {
                        open++;
                    }
                }
                if (open == 0) {
                    break;
                }
                int wantIdx = (int) Math.floorMod(mix(seed, cityId, round, 0x77C1L), (long) open);
                int pick = -1;
                for (int i = 0; i < n; i++) {
                    if (dom[i] != 3) {
                        continue;
                    }
                    if (wantIdx == 0) {
                        pick = i;
                        break;
                    }
                    wantIdx--;
                }
                boolean house = Math.floorMod(mix(seed, cityId, pick, 0x9A5L + round), 100L) < 68L;
                int[] trial = dom.clone();
                if (trySet(trial, nb, pick, house ? 2 : 1)) {
                    dom = trial;
                } else {
                    int[] backup = dom.clone();
                    if (trySet(backup, nb, pick, house ? 1 : 2)) {
                        dom = backup;
                    } else {
                        dom[pick] = 1;
                    }
                }
                round++;
            }
            int added = 0;
            for (int i = 0; i < n && buildings.size() < housesWanted; i++) {
                if (dom[i] != 2) {
                    continue;
                }
                int x = xs.get(i);
                int z = zs.get(i);
                int facing = nearestRoadDir(x, z);
                if (facing < 0) {
                    continue;
                }
                // 细则：从抽到的边长往下退，放不下就试小一号，直到最小边长
                for (int s = pickSize(x, z); s >= spec.minSide(); s--) {
                    if (placeBuilding(x, z, facing, s)) {
                        added++;
                        break;
                    }
                }
            }
            return added;
        }

        /** 把 {@code i} 定为 {@code val}（1=空 2=房），并传播约束；矛盾（相邻两格都为房）返回 false。 */
        private static boolean trySet(int[] dom, int[][] nb, int start, int val) {
            if (dom[start] == val) {
                return true;
            }
            if ((dom[start] & val) == 0) {
                return false;
            }
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            dom[start] = val;
            queue.add(start);
            while (!queue.isEmpty()) {
                int i = queue.poll();
                if (dom[i] != 2) {
                    continue;
                }
                for (int j : nb[i]) {
                    if (dom[j] == 2) {
                        return false;
                    }
                    if (dom[j] == 3) {
                        dom[j] = 1;
                        queue.add(j);
                    }
                }
            }
            return true;
        }

        // ------------------------------------------------------------ 城墙圈 + 地形读数

        private void buildWallLoop() {
            if (spec.wallRings() <= 0) {
                return;
            }
            int r = spec.wallRadius();
            int count = ringCount(r);
            for (int k = 0; k < count; k++) {
                ringCell(r, k, tmp);
                wallLoop.add(new CityPlan.WallCell(cx + tmp[0], cz + tmp[1]));
            }
            wallLoop.sort((a, b) -> a.x() != b.x() ? Integer.compare(a.x(), b.x()) : Integer.compare(a.z(), b.z()));
        }

        private void sampleTerrain() {
            if (terrain == null) {
                terrainMin = 0;
                terrainMax = 0;
                return;
            }
            int min = Integer.MAX_VALUE;
            int max = Integer.MIN_VALUE;
            for (Long k : roadKind.keySet()) {
                int x = (int) (k >>> 32);
                int z = (int) (k & 0xffffffffL);
                int y = terrain.groundY(x, z);
                if (y < min) {
                    min = y;
                }
                if (y > max) {
                    max = y;
                }
            }
            terrainMin = min == Integer.MAX_VALUE ? 0 : min;
            terrainMax = max == Integer.MIN_VALUE ? 0 : max;
        }

        private List<CityPlan.RoadCell> roadCells() {
            List<CityPlan.RoadCell> out = new ArrayList<>(roadKind.size());
            for (Map.Entry<Long, Integer> e : roadKind.entrySet()) {
                long k = e.getKey();
                out.add(new CityPlan.RoadCell((int) (k >>> 32), (int) (k & 0xffffffffL), e.getValue()));
            }
            return out;
        }
    }
}
