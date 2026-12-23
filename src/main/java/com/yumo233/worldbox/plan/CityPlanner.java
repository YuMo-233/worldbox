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

        /** Item 533：相邻宅基地之间留的空地格数（巷子贴在这段空地里）；摆不满 housesWanted 就退一档重试。 */
        private int houseGap = 1;
        private static final int[] GAP_CHAIN = {3, 2, 1};
        private final ArrayList<CityPlan.WallVertex> wallVertices = new ArrayList<>();
        private final ArrayList<CityPlan.FarmZone> farms = new ArrayList<>();
        private final ArrayList<CityPlan.Zone> zones = new ArrayList<>();
        private final HashSet<Long> wallCells = new HashSet<>();
        private final double[] wallRadiusByAngle = new double[48];
        private CityPlan.Zone civicZone;
        private CityPlan.Zone granaryZone;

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
            buildWallLoop();
            placeFarms();
            // Item 533：间距从宽到窄试（3→2→1），哪一档能摆满 housesWanted 就停在哪档；
            // 最窄档等于改动前的行为，房数永远不缺、城不会空。
            for (int gap : GAP_CHAIN) {
                houseGap = gap;
                buildings.clear();
                lots.clear();
                blocked.clear();
                wfcBuildings = 0;
                placeFrontage();
                if (buildings.size() < housesWanted) {
                    wfcBuildings = wfcFill();
                }
                if (buildings.size() >= housesWanted) {
                    break;
                }
            }
            collectZones();
            sampleTerrain();
            return new CityPlan(seed, cityId, cx, cz, tier, population, spec.plazaHalf(),
                    spec.innerRadius(), spec.wallRadius(), spec.wallRings(), terrainMin, terrainMax,
                    wfcBuildings, new ArrayList<>(roadCells()), lots, buildings, wallLoop,
                    wallVertices, farms, zones);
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
            if (tier >= 2) {
                int hallSize = spec.maxSide() + 2;
                int hallX = cx + spec.plazaHalf() + 3;
                int hallZ = cz - hallSize / 2;
                civicZone = new CityPlan.Zone(CityPlan.ZONE_CIVIC, hallX, hallZ,
                        hallX + hallSize - 1, hallZ + hallSize - 1);
                markRect(hallX - 1, hallZ - 1, hallX + hallSize, hallZ + hallSize);
                int grSize = 5;
                int grX = cx - spec.plazaHalf() - 3 - grSize;
                int grZ = cz - grSize / 2;
                granaryZone = new CityPlan.Zone(CityPlan.ZONE_GRANARY, grX, grZ,
                        grX + grSize - 1, grZ + grSize - 1);
                markRect(grX - 1, grZ - 1, grX + grSize, grZ + grSize);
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

        private static boolean inZone(CityPlan.Zone zone, int x, int z) {
            return zone != null && x >= zone.minX() && x <= zone.maxX()
                    && z >= zone.minZ() && z <= zone.maxZ();
        }

        private void addRoad(int x, int z, int kind) {
            if (inZone(civicZone, x, z) || inZone(granaryZone, x, z)) {
                return;
            }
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
                // 碰到预留的市政厅/粮仓就整条支路收住，不越过设施接着画（那会留下接不上的孤段）
                if (inZone(civicZone, x, z) || inZone(granaryZone, x, z)) {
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
            for (int z = minZ - houseGap; z <= maxZ + houseGap; z++) {
                for (int x = minX - houseGap; x <= maxX + houseGap; x++) {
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
            for (int z = minZ - houseGap; z <= maxZ + houseGap; z++) {
                for (int x = minX - houseGap; x <= maxX + houseGap; x++) {
                    blocked.add(cellKey(x, z));
                }
            }
            int index = buildings.size();
            buildings.add(new CityPlan.Building(index, minX, minZ, size, facing, ax, az));
            lots.add(new CityPlan.Lot(index, minX, minZ, size, size, facing, ax + DX[facing], az + DZ[facing]));
            return true;
        }

        /**
         * WFC 补位：从一个确定的最小角 {@code (minX, minZ)} 起一栋 {@code size}×{@code size}
         * 的房子，门朝最近的道路（不要求紧贴街道，只保证路网可达）。占地/巷子判据与
         * {@link #placeBuilding(int, int, int, int)} 完全一致。
         */
        private boolean placeAtCorner(int minX, int minZ, int size) {
            int maxX = minX + size - 1;
            int maxZ = minZ + size - 1;
            for (int z = minZ - houseGap; z <= maxZ + houseGap; z++) {
                for (int x = minX - houseGap; x <= maxX + houseGap; x++) {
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
            for (int z = minZ - houseGap; z <= maxZ + houseGap; z++) {
                for (int x = minX - houseGap; x <= maxX + houseGap; x++) {
                    blocked.add(cellKey(x, z));
                }
            }
            int midX = minX + (size - 1) / 2;
            int midZ = minZ + (size - 1) / 2;
            int facing = nearestRoadDir(midX, midZ);
            if (facing < 0) {
                facing = CityPlan.FACE_SOUTH;
            }
            int ax = switch (facing) {
                case CityPlan.FACE_NORTH -> midX;
                case CityPlan.FACE_EAST -> maxX;
                case CityPlan.FACE_SOUTH -> midX;
                default -> minX;
            };
            int az = switch (facing) {
                case CityPlan.FACE_NORTH -> minZ;
                case CityPlan.FACE_EAST -> midZ;
                case CityPlan.FACE_SOUTH -> maxZ;
                default -> midZ;
            };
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
                // 细则：从抽到的边长往下退，放不下就试小一号，直到最小边长。
                // 先按临街宅基地的「门格」落；不临街（或门格方向排不进）就按最小角落，
                // 让 WFC 真正能补位到街区内圈——否则 dense 规划永远补 0 栋。
                for (int s = pickSize(x, z); s >= spec.minSide(); s--) {
                    if (facing >= 0 && placeBuilding(x, z, facing, s)) {
                        added++;
                        break;
                    }
                    if (placeAtCorner(x, z, s)) {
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

        private static final int WALL_SAMPLES = 48;
        // tier1 按建筑语汇规范 §7.1 给 1 块带围栏的小农田（围界外 2–3 格、靠寨门）；
        // tier2..4 仍按 wall-plan 工单写死的 2/4/6，严格递增。
        private static final int[] FARM_COUNT = {0, 1, 2, 4, 6};
        private static final int[] FARM_W = {0, 5, 7, 9, 9};
        private static final int[] FARM_D = {0, 4, 5, 5, 6};

        private void buildWallLoop() {
            int n = WALL_SAMPLES;
            double[] cos = new double[n];
            double[] sin = new double[n];
            for (int k = 0; k < n; k++) {
                double a = 2.0 * Math.PI * k / n;
                cos[k] = Math.cos(a);
                sin[k] = Math.sin(a);
            }
            // 1) 每个方向量出最远道路格的投影像：城墙沿最外圈路网的外沿走。
            double[] extent = new double[n];
            for (Long key : roadKind.keySet()) {
                int x = (int) (key >>> 32);
                int z = (int) (key & 0xffffffffL);
                double dx = x - cx;
                double dz = z - cz;
                if (dx == 0 && dz == 0) {
                    continue;
                }
                double ang = Math.atan2(dz, dx);
                if (ang < 0) {
                    ang += 2.0 * Math.PI;
                }
                int bin = ((int) Math.floor(ang / (2.0 * Math.PI) * n + 0.5)) % n;
                double proj = dx * cos[bin] + dz * sin[bin];
                if (proj > extent[bin]) {
                    extent[bin] = proj;
                }
            }
            // 2) 底半径 = 路网外沿 + 2 格墙厚，且永远包住内城（innerRadius）。
            double[] radius = new double[n];
            for (int k = 0; k < n; k++) {
                radius[k] = Math.max(extent[k] + 2.0, spec.innerRadius() + 3.0);
            }
            // 3) 混洗出每方向的起伏，再环形平滑三遍：得到带凹凸/斜边的圆润闭合城线。
            for (int k = 0; k < n; k++) {
                long h = mix(seed, cityId, k, 0x0FA11L);
                double wobble = 0.88 + (Math.floorMod(h, 1000L) / 1000.0) * 0.24;
                radius[k] *= wobble;
            }
            for (int pass = 0; pass < 3; pass++) {
                double[] next = new double[n];
                for (int k = 0; k < n; k++) {
                    next[k] = (radius[(k + n - 1) % n] + 2.0 * radius[k] + radius[(k + 1) % n]) * 0.25;
                }
                radius = next;
            }
            // 4) 地形约束：墙落点比城内基准高时往里收；切比雪夫半径封顶不让墙出平台。
            int baseY = cityBaseY();
            int maxCheb = spec.wallRadius() + 4;
            double minR = spec.innerRadius() + 3.0;
            for (int k = 0; k < n; k++) {
                double r = radius[k];
                if (terrain != null) {
                    int wx = cx + (int) Math.round(r * cos[k]);
                    int wz = cz + (int) Math.round(r * sin[k]);
                    int diff = terrain.groundY(wx, wz) - baseY;
                    if (diff > 2) {
                        r -= Math.min(3.0, (diff - 2) * 0.5);
                    }
                }
                int dxc = (int) Math.round(r * cos[k]);
                int dzc = (int) Math.round(r * sin[k]);
                int cheb = Math.max(Math.abs(dxc), Math.abs(dzc));
                if (cheb > maxCheb) {
                    r *= (double) maxCheb / cheb;
                }
                if (r < minR) {
                    r = minR;
                }
                radius[k] = r;
                wallRadiusByAngle[k] = r;
            }
            // 5) 顶点按极角顺序落地（48 个顶点 > 4，且无轴对齐矩形）。
            for (int k = 0; k < n; k++) {
                int wx = cx + (int) Math.round(radius[k] * cos[k]);
                int wz = cz + (int) Math.round(radius[k] * sin[k]);
                wallVertices.add(new CityPlan.WallVertex(wx, wz));
            }
            // 6) 相邻顶点连线栅格化，得到闭合的墙格集合。
            for (int k = 0; k < n; k++) {
                CityPlan.WallVertex a = wallVertices.get(k);
                CityPlan.WallVertex b = wallVertices.get((k + 1) % n);
                rasterWallLine(a.x(), a.z(), b.x(), b.z());
            }
            for (Long key : wallCells) {
                wallLoop.add(new CityPlan.WallCell((int) (key >>> 32), (int) (key & 0xffffffffL)));
            }
            wallLoop.sort((a, b) -> a.x() != b.x() ? Integer.compare(a.x(), b.x()) : Integer.compare(a.z(), b.z()));
        }

        private int cityBaseY() {
            if (terrain == null) {
                return 0;
            }
            int[] samples = new int[9];
            int count = 0;
            samples[count++] = terrain.groundY(cx, cz);
            for (int k = 0; k < 8; k++) {
                double a = 2.0 * Math.PI * k / 8.0;
                int px = cx + (int) Math.round(Math.cos(a) * spec.innerRadius() * 0.5);
                int pz = cz + (int) Math.round(Math.sin(a) * spec.innerRadius() * 0.5);
                samples[count++] = terrain.groundY(px, pz);
            }
            Arrays.sort(samples, 0, count);
            return samples[count / 2];
        }

        private void rasterWallLine(int x0, int z0, int x1, int z1) {
            int dx = Math.abs(x1 - x0);
            int dz = Math.abs(z1 - z0);
            int steps = Math.max(dx, dz);
            if (steps == 0) {
                wallCells.add(cellKey(x0, z0));
                return;
            }
            for (int s = 0; s <= steps; s++) {
                int x = (int) Math.round(x0 + (x1 - x0) * (double) s / steps);
                int z = (int) Math.round(z0 + (z1 - z0) * (double) s / steps);
                wallCells.add(cellKey(x, z));
            }
        }

        private void placeFarms() {
            int t = Math.max(1, Math.min(4, tier));
            int count = FARM_COUNT[t];
            if (count <= 0) {
                return;
            }
            int w = FARM_W[t];
            int d = FARM_D[t];
            for (int i = 0; i < count; i++) {
                int[] rect = null;
                if (i % 2 == 1 && !farms.isEmpty()) {
                    CityPlan.FarmZone prev = farms.get(farms.size() - 1);
                    rect = findFarmNear(prev.minX(), prev.minZ(), w, d);
                }
                if (rect == null) {
                    rect = findFarm(w, d, i);
                }
                if (rect == null) {
                    continue;
                }
                int index = farms.size();
                farms.add(new CityPlan.FarmZone(index, rect[0], rect[1], w, d));
                for (int z = rect[1]; z < rect[1] + d; z++) {
                    for (int x = rect[0]; x < rect[0] + w; x++) {
                        blocked.add(cellKey(x, z));
                    }
                }
            }
        }

        private int[] findFarmNear(int nearX, int nearZ, int w, int d) {
            int[][] offsets = {{w + 2, 0}, {0, d + 2}, {-(w + 2), 0}, {0, -(d + 2)}};
            for (int[] o : offsets) {
                if (farmFree(nearX + o[0], nearZ + o[1], w, d)) {
                    return new int[] {nearX + o[0], nearZ + o[1]};
                }
            }
            return null;
        }

        private int[] findFarm(int w, int d, int seedIndex) {
            int n = WALL_SAMPLES;
            int limit = spec.wallRadius() + 44;
            for (double extra = 2.0; extra <= 40.0; extra += 1.0) {
                for (int s = 0; s < n; s++) {
                    int k = (s + seedIndex * 11) % n;
                    double a = 2.0 * Math.PI * k / n;
                    double r = wallRadiusByAngle[k] + extra + Math.max(w, d) * 0.5;
                    int minX = cx + (int) Math.round(Math.cos(a) * r) - w / 2;
                    int minZ = cz + (int) Math.round(Math.sin(a) * r) - d / 2;
                    if (Math.max(Math.abs(minX - cx), Math.abs(minX + w - 1 - cx)) > limit
                            || Math.max(Math.abs(minZ - cz), Math.abs(minZ + d - 1 - cz)) > limit) {
                        continue;
                    }
                    if (farmFree(minX, minZ, w, d)) {
                        return new int[] {minX, minZ};
                    }
                }
            }
            return null;
        }

        private boolean farmFree(int minX, int minZ, int w, int d) {
            for (int z = minZ; z < minZ + d; z++) {
                for (int x = minX; x < minX + w; x++) {
                    long k = cellKey(x, z);
                    if (roadKind.containsKey(k) || reserved.contains(k) || blocked.contains(k)
                            || wallCells.contains(k)) {
                        return false;
                    }
                    if (chebyshev(x - cx, z - cz) <= spec.innerRadius() + 1) {
                        return false;
                    }
                    if (insideWall(x, z)) {
                        return false;
                    }
                }
            }
            return true;
        }

        private boolean insideWall(double px, double pz) {
            boolean in = false;
            int n = wallVertices.size();
            for (int i = 0, j = n - 1; i < n; j = i++) {
                double xi = wallVertices.get(i).x();
                double zi = wallVertices.get(i).z();
                double xj = wallVertices.get(j).x();
                double zj = wallVertices.get(j).z();
                if (((zi > pz) != (zj > pz)) && (px < (xj - xi) * (pz - zi) / (zj - zi) + xi)) {
                    in = !in;
                }
            }
            return in;
        }

        private void collectZones() {
            int p = spec.plazaHalf();
            zones.add(new CityPlan.Zone(CityPlan.ZONE_PLAZA, cx - p, cz - p, cx + p, cz + p));
            int pw = spec.palaceHalfWidth();
            int pd = spec.palaceHalfDepth();
            if (pw > 0 && pd > 0) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_PALACE, cx - pw, cz - pd, cx + pw, cz + pd));
            }
            if (civicZone != null) {
                zones.add(civicZone);
            }
            if (granaryZone != null) {
                zones.add(granaryZone);
            }
            for (CityPlan.Building b : buildings) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_RESIDENTIAL, b.minX(), b.minZ(), b.maxX(), b.maxZ()));
            }
            for (CityPlan.FarmZone f : farms) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_FARM, f.minX(), f.minZ(), f.maxX(), f.maxZ()));
            }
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