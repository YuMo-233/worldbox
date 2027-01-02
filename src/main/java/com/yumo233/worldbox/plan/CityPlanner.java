package com.yumo233.worldbox.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

/** 纯 Java 城市规划器。临街宅地按占地半径排序，街道只随已用地块向外延伸。 */
public final class CityPlanner {
    private CityPlanner() {}

    /** 只读地形读数（世界坐标 → 地表高度）。 */
    public interface Terrain {
        int groundY(int x, int z);
    }

    /** 半径是用地上限。旧规格的围墙参数保留给调用者兼容。 */
    public record Spec(int minSide, int maxSide, int plazaHalf, int innerRadius,
                       int wallRadius, int wallRings, int palaceHalfWidth, int palaceHalfDepth) {
        public Spec(int minSide, int maxSide, int plazaHalf, int innerRadius, int palaceHalfWidth, int palaceHalfDepth) {
            this(minSide, maxSide, plazaHalf, innerRadius, 0, 0, palaceHalfWidth, palaceHalfDepth);
        }
    }

    static final int[] DX = {0, 1, 0, -1};
    static final int[] DZ = {-1, 0, 1, 0};

    public static CityPlan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                                int housesWanted, Spec spec, Terrain terrain) {
        return plan(seed, cityId, cityX, cityZ, tier, population, housesWanted, spec, terrain, site -> true);
    }

    public static CityPlan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                                int housesWanted, Spec spec, Terrain terrain, Predicate<CityPlan.FarmZone> farmSite) {
        return plan(seed, cityId, cityX, cityZ, tier, population, housesWanted, spec, terrain, farmSite, List.of());
    }

    public static CityPlan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                                int housesWanted, Spec spec, Terrain terrain, Predicate<CityPlan.FarmZone> farmSite,
                                List<CityPlan.Zone> protectedLand) {
        return new Builder(seed, cityId, cityX, cityZ, tier, population, housesWanted, spec, terrain, farmSite,
                protectedLand).run();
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

    private static int chebyshev(int x, int z) {
        return Math.max(Math.abs(x), Math.abs(z));
    }

    private static final class Builder {
        private static final int[] FARM_COUNT = {0, 2, 2, 4, 6};
        private static final int FARM_W = 9;
        private static final int FARM_D = 7;

        private final long seed;
        private final int cityId;
        private final int cx;
        private final int cz;
        private final int tier;
        private final int population;
        private final int housesWanted;
        private final Spec spec;
        private final Terrain terrain;
        private final Predicate<CityPlan.FarmZone> farmSite;
        private final int pitch;
        private final HashSet<Long> reserved = new HashSet<>();
        private final HashSet<Long> blocked = new HashSet<>();
        private final HashSet<Long> protectedCells = new HashSet<>();
        private final ArrayList<CityPlan.Lot> lots = new ArrayList<>();
        private final ArrayList<CityPlan.Building> buildings = new ArrayList<>();
        private final ArrayList<CityPlan.FarmZone> farms = new ArrayList<>();
        private final ArrayList<CityPlan.Zone> zones = new ArrayList<>();
        private CityPlan.Zone civicZone;
        private CityPlan.Zone granaryZone;
        private int usedRadius;

        Builder(long seed, int cityId, int cx, int cz, int tier, int population, int housesWanted,
                Spec spec, Terrain terrain, Predicate<CityPlan.FarmZone> farmSite, List<CityPlan.Zone> protectedLand) {
            this.seed = seed;
            this.cityId = cityId;
            this.cx = cx;
            this.cz = cz;
            this.tier = tier;
            this.population = population;
            this.housesWanted = Math.max(0, housesWanted);
            this.spec = spec;
            this.terrain = terrain;
            this.farmSite = farmSite;
            this.pitch = Math.max(14, 2 * spec.maxSide() + 2);
            for (var zone : protectedLand) {
                blockRect(protectedCells, zone.minX(), zone.minZ(), zone.maxX(), zone.maxZ());
                blockRect(blocked, zone.minX() - 1, zone.minZ() - 1, zone.maxX() + 1, zone.maxZ() + 1);
            }
        }

        CityPlan run() {
            markReserved();
            usedRadius = Math.min(spec.innerRadius(), spec.plazaHalf() + 1);
            int farmCount = FARM_COUNT[Math.max(1, Math.min(4, tier))];
            placeFarms(FARM_COUNT[4]);
            reserveFarmApproaches();
            if (farms.size() > farmCount) {
                farms.subList(farmCount, farms.size()).clear();
            }
            placeFrontage();
            int civicRadius = footprintRadius(civicZone.minX(), civicZone.minZ(), civicZone.maxX(), civicZone.maxZ());
            if (tier >= 2 && civicRadius <= spec.innerRadius()) {
                usedRadius = Math.max(usedRadius, civicRadius);
                zones.add(civicZone);
                zones.add(granaryZone);
            }
            collectZones();
            List<CityPlan.RoadCell> roads = roads();
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            if (terrain != null) {
                for (CityPlan.RoadCell road : roads) {
                    int y = terrain.groundY(road.x(), road.z());
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
            return new CityPlan(seed, cityId, cx, cz, tier, population, spec.plazaHalf(),
                    usedRadius, 0, 0, minY == Integer.MAX_VALUE ? 0 : minY, maxY == Integer.MIN_VALUE ? 0 : maxY,
                    0, roads, lots, buildings, List.of(), List.of(), farms, zones);
        }

        private void markReserved() {
            // 各档共用首批宅地，提前给最高档广场和公共设施留出中心空间。
            int plaza = Math.max(9, Math.max(spec.plazaHalf(), Math.max(spec.palaceHalfWidth(), spec.palaceHalfDepth())));
            blockRect(reserved, cx - plaza - 1, cz - plaza - 1, cx + plaza + 1, cz + plaza + 1);
            int hallSize = Math.max(3, spec.maxSide() + 2);
            int facilityZ = cz + pitch + 1;
            civicZone = new CityPlan.Zone(CityPlan.ZONE_CIVIC, cx + 2, facilityZ,
                    cx + 1 + hallSize, facilityZ + hallSize - 1);
            granaryZone = new CityPlan.Zone(CityPlan.ZONE_GRANARY, cx - 6, facilityZ, cx - 2, facilityZ + 4);
            blockZone(civicZone);
            blockZone(granaryZone);
        }

        private void blockZone(CityPlan.Zone zone) {
            blockRect(reserved, zone.minX() - 1, zone.minZ() - 1, zone.maxX() + 1, zone.maxZ() + 1);
        }

        private static void blockRect(HashSet<Long> cells, int minX, int minZ, int maxX, int maxZ) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    cells.add(cellKey(x, z));
                }
            }
        }

        private final HashSet<Long> cutStreets = new HashSet<>();

        /** 支街向外延伸到农田就停，避免先画满整张路网再也找不到靠水的田。 */
        private void reserveFarmApproaches() {
            for (var field : farms) {
                for (int x = field.minX(); x <= field.maxX(); x++) {
                    if ((x - cx) % pitch != 0) continue;
                    int step = Integer.signum(field.minZ() - cz);
                    int first = step > 0 ? field.minZ() : field.maxZ();
                    for (int z = first; Math.abs(z - cz) <= spec.innerRadius(); z += step) cutStreets.add(cellKey(x, z));
                }
                for (int z = field.minZ(); z <= field.maxZ(); z++) {
                    if ((z - cz) % pitch != 0) continue;
                    int step = Integer.signum(field.minX() - cx);
                    int first = step > 0 ? field.minX() : field.maxX();
                    for (int x = first; Math.abs(x - cx) <= spec.innerRadius(); x += step) cutStreets.add(cellKey(x, z));
                }
            }
        }

        /** 坐标固定的宽主路与支街，扩建时仍复用原有街段。 */
        private int roadKind(int x, int z) {
            int dx = x - cx;
            int dz = z - cz;
            if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) {
                return CityPlan.ROAD_MAIN;
            }
            if (dx % pitch != 0 && dz % pitch != 0) return -1;
            return cutStreets.contains(cellKey(x, z)) ? -1 : CityPlan.ROAD_STREET;
        }

        private List<CityPlan.RoadCell> roads() {
            List<CityPlan.RoadCell> roads = new ArrayList<>();
            // 主路连通中心与远端，支街只修到有住户的门前。
            HashSet<Long> occupiedStreets = new HashSet<>();
            for (CityPlan.Lot lot : lots) {
                int x = lot.roadX(), z = lot.roadZ();
                if (roadKind(x, z) != CityPlan.ROAD_STREET) continue;
                if ((x - cx) % pitch == 0) {
                    for (int p = z; p != cz; p += Integer.signum(cz - p)) occupiedStreets.add(cellKey(x, p));
                } else {
                    for (int p = x; p != cx; p += Integer.signum(cx - p)) occupiedStreets.add(cellKey(p, z));
                }
            }
            // 宅旁小巷也属于路网，跟着本轮开工的房屋一起出现。
            for (var home : buildings) {
                int x0 = home.minX() - 1, x1 = home.maxX() + 1;
                int z0 = home.minZ() - 1, z1 = home.maxZ() + 1;
                for (int x = x0; x <= x1; x++) {
                    occupiedStreets.add(cellKey(x, z0));
                    occupiedStreets.add(cellKey(x, z1));
                }
                for (int z = z0 + 1; z < z1; z++) {
                    occupiedStreets.add(cellKey(x0, z));
                    occupiedStreets.add(cellKey(x1, z));
                }
            }
            int edge = Math.min(spec.innerRadius(), usedRadius + 1);
            for (int z = cz - edge; z <= cz + edge; z++) {
                for (int x = cx - edge; x <= cx + edge; x++) {
                    if (protectedCells.contains(cellKey(x, z))) continue;
                    int kind = roadKind(x, z);
                    if (kind == CityPlan.ROAD_MAIN && chebyshev(x - cx, z - cz) <= usedRadius) {
                        roads.add(new CityPlan.RoadCell(x, z, kind));
                    } else if (occupiedStreets.contains(cellKey(x, z))) {
                        roads.add(new CityPlan.RoadCell(x, z, CityPlan.ROAD_STREET));
                    }
                }
            }
            return roads;
        }

        private record Frontage(int minX, int minZ, int size, int facing, int doorX, int doorZ, int radius) {}

        private void placeFrontage() {
            if (housesWanted == 0) {
                return;
            }
            ArrayList<Frontage> candidates = new ArrayList<>();
            int limit = spec.innerRadius();
            for (int z = cz - limit; z <= cz + limit; z++) {
                for (int x = cx - limit; x <= cx + limit; x++) {
                    if (roadKind(x, z) >= 0 || reserved.contains(cellKey(x, z))) {
                        continue;
                    }
                    for (int facing = 0; facing < 4; facing++) {
                        if (roadKind(x + DX[facing], z + DZ[facing]) >= 0) {
                            addFrontage(candidates, x, z, facing);
                        }
                    }
                }
            }
            // 同一圈的先后次序因地而异，人口和等级变化不会重新抽签。
            candidates.sort(Comparator.comparingInt(Frontage::radius).thenComparingLong(site ->
                    mix(seed, cityId, cellKey(site.doorX(), site.doorZ()), site.facing())));
            for (Frontage site : candidates) {
                if (buildings.size() >= housesWanted) {
                    break;
                }
                int maxX = site.minX() + site.size() - 1;
                int maxZ = site.minZ() + site.size() - 1;
                int facing = site.facing();
                int roadX = site.doorX() + DX[facing];
                int roadZ = site.doorZ() + DZ[facing];
                if (intersectsBlocked(site.minX(), site.minZ(), maxX, maxZ) || !hasStreetAccess(roadX, roadZ)) {
                    continue;
                }
                int index = buildings.size();
                buildings.add(new CityPlan.Building(index, site.minX(), site.minZ(), site.size(), facing, site.doorX(), site.doorZ()));
                lots.add(new CityPlan.Lot(index, site.minX(), site.minZ(), site.size(), site.size(), facing,
                        roadX, roadZ));
                blockRect(blocked, site.minX() - 1, site.minZ() - 1, maxX + 1, maxZ + 1);
                usedRadius = Math.max(usedRadius, site.radius());
            }
        }

        private boolean hasStreetAccess(int x, int z) {
            if (protectedCells.isEmpty()) return true;
            boolean towardZ = (x - cx) % pitch == 0 || Math.abs(x - cx) <= 1;
            int end = towardZ ? cz : cx;
            for (int pos = towardZ ? z : x; ; pos += Integer.signum(end - pos)) {
                if (protectedCells.contains(cellKey(towardZ ? x : pos, towardZ ? pos : z))) return false;
                if (pos == end) return true;
            }
        }

        private void addFrontage(List<Frontage> candidates, int x, int z, int facing) {
            int minSide = Math.max(3, spec.minSide());
            int variation = Math.max(0, spec.maxSide() - minSide);
            long hash = mix(seed, cityId, cellKey(x, z), 0x51E5L);
            int preferred = minSide + (int) Math.floorMod(hash, variation + 1L);
            for (int size = preferred; size >= minSide; size--) {
                int center = size / 2;
                int minX = x - (DX[facing] == 0 ? center : DX[facing] > 0 ? size - 1 : 0);
                int minZ = z - (DZ[facing] == 0 ? center : DZ[facing] > 0 ? size - 1 : 0);
                int maxX = minX + size - 1;
                int maxZ = minZ + size - 1;
                int radius = Math.max(footprintRadius(minX, minZ, maxX, maxZ),
                        chebyshev(x + DX[facing] - cx, z + DZ[facing] - cz));
                if (clearOfRoadsAndFacilities(minX, minZ, maxX, maxZ)) {
                    if (radius <= spec.innerRadius()) {
                        candidates.add(new Frontage(minX, minZ, size, facing, x, z, radius));
                    }
                    return;
                }
            }
        }

        private boolean clearOfRoadsAndFacilities(int minX, int minZ, int maxX, int maxZ) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (roadKind(x, z) >= 0 || reserved.contains(cellKey(x, z))) {
                        return false;
                    }
                }
            }
            return true;
        }

        private boolean intersectsBlocked(int minX, int minZ, int maxX, int maxZ) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (blocked.contains(cellKey(x, z))) {
                        return true;
                    }
                }
            }
            return false;
        }

        private int footprintRadius(int minX, int minZ, int maxX, int maxZ) {
            return Math.max(chebyshev(minX - cx, minZ - cz), chebyshev(maxX - cx, maxZ - cz));
        }

        /** 田块从固定坐标起找，前两块与开局预检相同，扩建也保留后续田块的位置。 */
        private void placeFarms(int count) {
            for (int i = 0; i < count; i++) {
                CityPlan.FarmZone field = null;
                if (i % 2 == 1 && !farms.isEmpty()) {
                    CityPlan.FarmZone previous = farms.get(farms.size() - 1);
                    field = findFarmNear(previous.minX(), previous.minZ());
                }
                if (field == null) {
                    field = findFarm(i);
                }
                if (field == null) {
                    break;
                }
                farms.add(field);
                blockRect(blocked, field.minX() - 1, field.minZ() - 1, field.maxX() + 1, field.maxZ() + 1);
            }
        }

        private CityPlan.FarmZone findFarmNear(int nearX, int nearZ) {
            int[][] offsets = {{FARM_W + 2, 0}, {0, FARM_D + 2}, {-(FARM_W + 2), 0}, {0, -(FARM_D + 2)}};
            for (int[] offset : offsets) {
                CityPlan.FarmZone field = farmAt(nearX + offset[0], nearZ + offset[1]);
                if (field != null) {
                    return field;
                }
            }
            return null;
        }

        private CityPlan.FarmZone findFarm(int seedIndex) {
            // 环上逐格取样。只取若干固定角度会跳过窄河岸上唯一合适的田。
            for (int r = pitch; r <= pitch + 52; r++) {
                for (int i = -r; i < r; i++) {
                    for (int side = 0; side < 4; side++) {
                        int dir = (side + seedIndex) & 3;
                        int x = cx + r * DX[dir] - i * DZ[dir];
                        int z = cz + r * DZ[dir] + i * DX[dir];
                        CityPlan.FarmZone field = farmAt(x - FARM_W / 2, z - FARM_D / 2);
                        if (field != null) return field;
                    }
                }
            }
            return null;
        }

        private CityPlan.FarmZone farmAt(int minX, int minZ) {
            CityPlan.FarmZone field = new CityPlan.FarmZone(farms.size(), minX, minZ, FARM_W, FARM_D);
            if ((minX <= cx + 1 && field.maxX() >= cx - 1) || (minZ <= cz + 1 && field.maxZ() >= cz - 1)) return null;
            if (overlaps(field, civicZone) || overlaps(field, granaryZone)) return null;
            if (!protectedCells.isEmpty()) {
                for (int z = minZ - 1; z <= field.maxZ() + 1; z++) {
                    for (int x = minX - 1; x <= field.maxX() + 1; x++) {
                        if (protectedCells.contains(cellKey(x, z))) return null;
                    }
                }
            }
            for (var other : farms) {
                if (minX <= other.maxX() + 1 && field.maxX() >= other.minX() - 1
                        && minZ <= other.maxZ() + 1 && field.maxZ() >= other.minZ() - 1) return null;
            }
            return farmSite.test(field) ? field : null;
        }

        private static boolean overlaps(CityPlan.FarmZone field, CityPlan.Zone zone) {
            return field.minX() <= zone.maxX() + 1 && field.maxX() >= zone.minX() - 1
                    && field.minZ() <= zone.maxZ() + 1 && field.maxZ() >= zone.minZ() - 1;
        }

        private void collectZones() {
            int plaza = spec.plazaHalf();
            zones.add(new CityPlan.Zone(CityPlan.ZONE_PLAZA, cx - plaza, cz - plaza, cx + plaza, cz + plaza));
            int pw = spec.palaceHalfWidth();
            int pd = spec.palaceHalfDepth();
            if (pw > 0 && pd > 0) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_PALACE, cx - pw, cz - pd, cx + pw, cz + pd));
            }
            for (CityPlan.Building building : buildings) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_RESIDENTIAL, building.minX(), building.minZ(), building.maxX(), building.maxZ()));
            }
            for (CityPlan.FarmZone field : farms) {
                zones.add(new CityPlan.Zone(CityPlan.ZONE_FARM, field.minX(), field.minZ(), field.maxX(), field.maxZ()));
            }
        }
    }
}
