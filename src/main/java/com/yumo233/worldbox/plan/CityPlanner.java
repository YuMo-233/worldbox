package com.yumo233.worldbox.plan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * 城市路网规划器：纯 Java，只吃整数坐标和只读地形读数，不 import 任何 Minecraft 类型。
 *
 * <p>三步，全部由 {@code (seed, cityId, 中心, tier, 人口)} 唯一决定：</p>
 * <ol>
 *   <li>路网（Item 541）：三层生长——曲率游走的大道（宽 3）＋贴合等高线的环城路（tier≥2）＋
 *       枝状支巷；道路顺地形自然弯曲，不再笔直十字；生成后以最小阻抗兜底保证全网 4 连通；</li>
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
        /** Item 541：大道中心线锚点 {x, z, heading}，供支巷取点生长。 */
        private final ArrayList<int[]> avenueAnchors = new ArrayList<>();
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
        // Item 541：真实路网——三层生长：L1 大道自城门线向广场曲率游走（宽 3），
        // L2 环城路沿半径采样并吸附等高线（tier≥2），L3 枝状支巷自大道锚点向外生长；
        // 生成后以最小阻抗兜底保证全网 4 连通。平地上曲率项退化为近直线。
        private void buildRoads() {
            avenueAnchors.clear();
            for (int dir = 0; dir < 4; dir++) {
                growAvenue(dir);
            }
            if (tier >= 2) {
                int ringR = Math.max(spec.plazaHalf() + 2, spec.innerRadius() - 1);
                addCurvedRing(ringR, CityPlan.ROAD_RING);
                if (tier >= 4) {
                    int mid = Math.max(spec.plazaHalf() + 3, spec.innerRadius() / 2);
                    if (mid < ringR - 3) {
                        addCurvedRing(mid, CityPlan.ROAD_RING);
                    }
                }
            }
            growBranches(tier >= 2 ? 8 : 4);
            repairConnectivity();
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

        /** 读自然地表高度；terrain 缺失按平地处理。 */
        private int groundAt(int x, int z) {
            return terrain == null ? 0 : terrain.groundY(x, z);
        }

        /** 一步阻抗：高差越大越贵；|ΔH|>1 近乎禁止（只作兜底），让路贴等高线走。 */
        private int stepCost(int x0, int z0, int x1, int z1) {
            int dh = Math.abs(groundAt(x1, z1) - groundAt(x0, z0));
            return 1 + 6 * dh + (dh > 1 ? 24 : 0);
        }

        /**
         * Item 541 L1 大道：自城门线出发朝广场做曲率受限随机游走。每一步按
         * 「一步阻抗＋转向罚＋向内偏置＋种子抖动」在四邻格里选下一步：平地上近似直线，
         * 坡地上自动避陡就缓、顺等高线弯曲；每步转向不超过 90°，禁止回头，且永不向外走。
         * 中心线锚点记入 {@code avenueAnchors} 供支巷取点。
         */
        private void growAvenue(int dir) {
            int wr = Math.min(outer, spec.wallRadius());
            int x = cx + DX[dir] * wr;
            int z = cz + DZ[dir] * wr;
            int heading = (dir + 2) & 3; // 初始朝向：向市中心
            int stepCap = 2 * outer + 8;
            for (int s = 0; s < stepCap; s++) {
                stampAvenue(x, z, heading);
                avenueAnchors.add(new int[] {x, z, heading});
                if (chebyshev(x - cx, z - cz) <= spec.plazaHalf() + 2) {
                    break; // 到广场边缘，大道收束
                }
                int cur = chebyshev(x - cx, z - cz);
                int best = -1;
                int bestCost = Integer.MAX_VALUE;
                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d];
                    int nz = z + DZ[d];
                    if (inZone(civicZone, nx, nz) || inZone(granaryZone, nx, nz)) {
                        continue;
                    }
                    int n = chebyshev(nx - cx, nz - cz);
                    if (n > cur) {
                        continue; // 大道只向内推进，不向外绕
                    }
                    int cost = stepCost(x, z, nx, nz);
                    if (d == heading) {
                        cost += 0; // 直行最便宜
                    } else if (d == ((heading + 2) & 3)) {
                        cost += 40; // 回头近乎禁止
                    } else {
                        cost += 6; // 直角转中等代价
                    }
                    cost += n < cur ? 1 : 2; // 向内偏置：向内比原地绕便宜（反过来则山地上大道只绕圈不进城，路格暴涨把 18×18 宅基地挤没）
                    long j = mix(seed, cityId, ((long) x << 21) ^ ((long) (z + 1) << 9) ^ ((long) s << 3) ^ (0x1151L * (dir + 1)), d);
                    cost += (int) Math.floorMod(j, 5L);
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = d;
                    }
                }
                if (best < 0) {
                    break;
                }
                x += DX[best];
                z += DZ[best];
                heading = best;
            }
        }

        /** 大道宽 3：压中心线格与航向垂直的两格。 */
        private void stampAvenue(int x, int z, int heading) {
            addRoad(x, z, CityPlan.ROAD_MAIN);
            int p1 = (heading + 1) & 3;
            int p2 = (heading + 3) & 3;
            addRoad(x + DX[p1], z + DZ[p1], CityPlan.ROAD_MAIN);
            addRoad(x + DX[p2], z + DZ[p2], CityPlan.ROAD_MAIN);
        }

        /** 画 (x0,z0)→(x1,z1) 的 4 连通折线：先横后竖，斜段也逐格相连。 */
        private void carveLine(int x0, int z0, int x1, int z1, int kind) {
            int x = x0;
            int z = z0;
            addRoad(x, z, kind);
            while (x != x1) {
                x += Integer.signum(x1 - x);
                addRoad(x, z, kind);
            }
            while (z != z1) {
                z += Integer.signum(z1 - z);
                addRoad(x, z, kind);
            }
        }

        /**
 * Item 541 L2 环城路：沿方边界逐段取样，每段在 baseR±2 带内挑「与上一段端点高差最小」的半径；
 * 平地上逐段都选基准半径，四边即正方环（给临街宅基地留出完整带）；
 * 真实地形上逐段贴等高线，环随地形起伏。
 */
private void addCurvedRing(int baseR, int kind) {
    final int per = 16;
    final int R = baseR;
    int[][] corners = {{cx - R, cz - R}, {cx + R, cz - R}, {cx + R, cz + R}, {cx - R, cz + R}};
    for (int c = 0; c < 4; c++) {
        int ax = corners[c][0], az = corners[c][1];
        int bx = corners[(c + 1) % 4][0], bz = corners[(c + 1) % 4][1];
        int px = ax, pz = az;
        int prevG = groundAt(px, pz);
        for (int i = 1; i <= per; i++) {
            int nx = ax + (int) Math.round((bx - ax) * (double) i / per);
            int nz = az + (int) Math.round((bz - az) * (double) i / per);
            int bestR = R;
            int bestDh = Integer.MAX_VALUE;
            for (int d = -2; d <= 2; d++) {
                int rr = R + d;
                if (rr < spec.plazaHalf() + 2 || rr > outer) {
                    continue;
                }
                int qx = px, qz = pz;
                if (ax == bx) {
                    qx = ax + (cx - ax) * (rr - R) / Math.max(1, R);
                } else {
                    qz = az + (cz - az) * (rr - R) / Math.max(1, R);
                }
                int dh = Math.abs(groundAt(qx, qz) - prevG);
                if (dh < bestDh || (dh == bestDh && Math.abs(d) < Math.abs(bestR - R))) {
                    bestDh = dh;
                    bestR = rr;
                }
            }
            if (ax == bx) {
                nx = ax + (cx - ax) * (bestR - R) / Math.max(1, R);
            } else {
                nz = az + (cz - az) * (bestR - R) / Math.max(1, R);
            }
            carveLine(px, pz, nx, nz, kind);
            px = nx;
            pz = nz;
            prevG = groundAt(px, pz);
        }
    }
}




        /**
         * Item 541 L3 支巷（dendritic）：自大道锚点出发，按航向惯性＋地形阻抗＋种子抖动向外生长；
         * 碰到边界/设施/已有道路即停（形成 T 形 junction）；低阶街有机会再分出一条子街。
         */
        private void growBranches(int count) {
            if (avenueAnchors.isEmpty()) {
                return;
            }
            ArrayDeque<int[]> work = new ArrayDeque<>(); // {x, z, heading, stepsLeft, depth, forked}
            for (int i = 0; i < count; i++) {
                long h = mix(seed, cityId, i, 0x0B4A5A17L);
                int[] a = avenueAnchors.get((int) Math.floorMod(h, avenueAnchors.size()));
                int side = ((h >>> 21) & 1L) == 0L ? 1 : 3;
                work.add(new int[] {a[0], a[1], (a[2] + side) & 3, spec.innerRadius(), 0, 0});
            }
            int limit = Math.min(spec.innerRadius() + 2, Math.min(outer, spec.wallRadius()));
            int guard = 0;
            while (!work.isEmpty() && guard++ < 256) {
                int[] w = work.poll();
                int x = w[0];
                int z = w[1];
                int heading = w[2];
                int steps = w[3];
                int depth = w[4];
                boolean forked = w[5] != 0;
                int px = x - DX[heading];
                int pz = z - DZ[heading];
                boolean first = true;
                for (int s = 0; s < steps; s++) {
                    if (chebyshev(x - cx, z - cz) > limit) {
                        break;
                    }
                    if (inZone(civicZone, x, z) || inZone(granaryZone, x, z)) {
                        break;
                    }
                    if (!first) {
                        addRoad(x, z, CityPlan.ROAD_STREET);
                    }
                    first = false;
                    // 低阶街长到一定距离后分出一条子街（每条街至多分叉一次）
                    if (!forked && depth == 0 && s >= 5 && s < steps - 3
                            && Math.floorMod(mix(seed, cityId, (long) x * 4 + z + (long) s * 7, 0x5C1B13L), 10L) == 0) {
                        forked = true;
                        work.add(new int[] {x, z, (heading + 1) & 3, steps - s - 1, depth + 1, 1});
                        work.add(new int[] {x, z, (heading + 3) & 3, steps - s - 1, depth + 1, 1});
                    }
                    int cur = chebyshev(x - cx, z - cz);
                    int best = -1;
                    int bestCost = Integer.MAX_VALUE;
                    for (int d = 0; d < 4; d++) {
                        if (d == ((heading + 2) & 3)) {
                            continue; // 不回头
                        }
                        int nx = x + DX[d];
                        int nz = z + DZ[d];
                        if (chebyshev(nx - cx, nz - cz) > limit) {
                            continue;
                        }
                        if (inZone(civicZone, nx, nz) || inZone(granaryZone, nx, nz)) {
                            continue;
                        }
                        if (roadKind.containsKey(cellKey(nx, nz)) && !(nx == px && nz == pz)) {
                            continue; // 撞上已有道路：不穿越，走到边缘形成 T 形 junction
                        }
                        int cost = stepCost(x, z, nx, nz);
                        cost += d == heading ? 0 : 4; // 航向惯性
                        cost += chebyshev(nx - cx, nz - cz) > cur ? 0 : 6; // 强偏好向外：支巷尽快离开锚点斜向外长，不沿切向游走切碎住宅块
                        long j = mix(seed, cityId, ((long) x << 21) ^ ((long) (z + 1) << 9) ^ ((long) s << 3) ^ (0x5C1DL * (depth + 1)), d);
                        cost += (int) Math.floorMod(j, 5L);
                        if (cost < bestCost) {
                            bestCost = cost;
                            best = d;
                        }
                    }
                    if (best < 0) {
                        break;
                    }
                    px = x;
                    pz = z;
                    x += DX[best];
                    z += DZ[best];
                    heading = best;
                }
            }
        }

        /**
         * Item 541 兜底：路网生成后做一次 BFS 查 4 连通；若有孤 island，
         * 从岛到主网络挖一条最小阻抗 4 连通通道（多源 Dijkstra，避开设施/预留区），
         * 保证全网连成一体——连通性门禁不允许任何孤段。
         */
        private void repairConnectivity() {
            List<Long> cells = new ArrayList<>(roadKind.keySet());
            if (cells.size() < 2) {
                return;
            }
            HashMap<Long, Integer> comp = components(cells);
            int mainId = comp.get(cells.get(0));
            boolean need = false;
            for (Long c : cells) {
                if (comp.get(c) != mainId) {
                    need = true;
                    break;
                }
            }
            if (!need) {
                return;
            }
            int span = outer + 3;
            int x0 = cx - span;
            int z0 = cz - span;
            int w = 2 * span + 1;
            int n = w * w;
            int[] dist = new int[n];
            Arrays.fill(dist, Integer.MAX_VALUE);
            int[] prev = new int[n];
            Arrays.fill(prev, -1);
            PriorityQueue<Long> pq = new PriorityQueue<>();
            for (Long c : cells) {
                if (comp.get(c) == mainId) {
                    int node = nodeOf(c, x0, z0, w);
                    if (dist[node] != 0) {
                        dist[node] = 0;
                        pq.add((long) node);
                    }
                }
            }
            while (!pq.isEmpty()) {
                long top = pq.poll();
                int node = (int) (top & 0xffffffffL);
                int d = (int) (top >>> 32);
                if (d != dist[node]) {
                    continue;
                }
                int x = x0 + node / w;
                int z = z0 + node % w;
                for (int k = 0; k < 4; k++) {
                    int nx = x + DX[k];
                    int nz = z + DZ[k];
                    if (nx < x0 || nz < z0 || nx >= x0 + w || nz >= z0 + w) {
                        continue;
                    }
                    long nk = cellKey(nx, nz);
                    if (reserved.contains(nk) || inZone(civicZone, nx, nz) || inZone(granaryZone, nx, nz)) {
                        continue;
                    }
                    int nnode = (nx - x0) * w + (nz - z0);
                    int nd = d + stepCost(x, z, nx, nz);
                    if (nd < dist[nnode]) {
                        dist[nnode] = nd;
                        prev[nnode] = node;
                        pq.add(((long) nd << 32) | nnode);
                    }
                }
            }
            HashSet<Integer> bridged = new HashSet<>();
            for (Long c : cells) {
                Integer id = comp.get(c);
                if (id == null || id == mainId || !bridged.add(id)) {
                    continue; // 每个孤立分量只挖一条通路，避免逐格回溯把整条连接带铺成路
                }
                int cur = nodeOf(c, x0, z0, w);
                while (cur >= 0) {
                    Integer curId = comp.get(cellKey(x0 + cur / w, z0 + cur % w));
                    if (curId != null && curId == mainId) {
                        break;
                    }
                    addRoad(x0 + cur / w, z0 + cur % w, CityPlan.ROAD_STREET);
                    cur = prev[cur];
                }
            }
        }

        /** 对路格做 4 连通分量 BFS；编号按格子插入序，保证确定性。 */
        private HashMap<Long, Integer> components(List<Long> cells) {
            HashMap<Long, Integer> comp = new HashMap<>();
            ArrayDeque<Long> q = new ArrayDeque<>();
            int next = 0;
            for (Long c : cells) {
                if (comp.containsKey(c)) {
                    continue;
                }
                int id = next++;
                comp.put(c, id);
                q.add(c);
                while (!q.isEmpty()) {
                    long cur = q.poll();
                    int x = (int) (cur >>> 32);
                    int z = (int) (cur & 0xffffffffL);
                    for (int d = 0; d < 4; d++) {
                        long nk = cellKey(x + DX[d], z + DZ[d]);
                        if (roadKind.containsKey(nk) && !comp.containsKey(nk)) {
                            comp.put(nk, id);
                            q.add(nk);
                        }
                    }
                }
            }
            return comp;
        }

        private static int nodeOf(long cell, int x0, int z0, int w) {
            return ((int) (cell >>> 32) - x0) * w + ((int) (cell & 0xffffffffL) - z0);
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
                // 临街修复：优先选门格 4 邻本身就有路的朝向，保证门格临街（否则退到最近路朝向）。
                int facing = -1;
                for (int d = 0; d < 4 && facing < 0; d++) {
                    if (roadKind.containsKey(cellKey(x + DX[d], z + DZ[d]))) {
                        facing = d;
                    }
                }
                if (facing < 0) {
                    facing = nearestRoadDir(x, z);
                }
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