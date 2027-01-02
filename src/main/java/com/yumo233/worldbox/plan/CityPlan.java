package com.yumo233.worldbox.plan;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * 城市路网规划结果（纯数据，不含任何 Minecraft 类型）。
 * 由 {@link CityPlanner} 产出，{@code CityLayout} 只负责照它摆方块。
 * {@code innerRadius} 是已用住宅、广场和街道的半径。围墙和 WFC 字段保留旧数据接口，
 * 在新规划结果中分别为空或零。
 */
public record CityPlan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                       int plazaHalf, int innerRadius, int wallRadius, int wallRings,
                       int terrainMinY, int terrainMaxY, int wfcBuildings,
                       List<RoadCell> roads, List<Lot> lots, List<Building> buildings,
                       List<WallCell> wallLoop, List<WallVertex> wallVertices,
                       List<FarmZone> farms, List<Zone> zones) {

    public static final int ROAD_MAIN = 0;
    public static final int ROAD_RING = 1;
    public static final int ROAD_STREET = 2;
    /** 朝向编号，与 {@code CityLayout} 的 N/E/S/W 顺序一致：从房屋指向街道。 */
    public static final int FACE_NORTH = 0;
    public static final int FACE_EAST = 1;
    public static final int FACE_SOUTH = 2;
    public static final int FACE_WEST = 3;

    /** 分区种类：生活区（住宅宅基地）、农田、公共广场、市政设施。 */
    public static final int ZONE_RESIDENTIAL = 1;
    public static final int ZONE_FARM = 2;
    public static final int ZONE_PLAZA = 3;
    public static final int ZONE_PALACE = 4;
    public static final int ZONE_CIVIC = 5;
    public static final int ZONE_GRANARY = 6;

    public CityPlan {
        roads = List.copyOf(roads);
        lots = List.copyOf(lots);
        buildings = List.copyOf(buildings);
        wallLoop = List.copyOf(wallLoop);
        wallVertices = List.copyOf(wallVertices);
        farms = List.copyOf(farms);
        zones = List.copyOf(zones);
    }

    /** 一个路网格。{@code kind} 取 {@link #ROAD_MAIN} / {@link #ROAD_RING} / {@link #ROAD_STREET}。 */
    public record RoadCell(int x, int z, int kind) {}

    /** 一块宅基地：与同名 {@link Building} 一一对应，{@code roadX/roadZ} 是门正对的那一格路。 */
    public record Lot(int index, int minX, int minZ, int width, int depth, int facing, int roadX, int roadZ) {}

    /** 落位后的房屋占地。{@code doorX/doorZ} 是临街那一面的面中格（也是门格）。 */
    public record Building(int index, int minX, int minZ, int size, int facing, int doorX, int doorZ) {
        public int maxX() {
            return minX + size - 1;
        }

        public int maxZ() {
            return minZ + size - 1;
        }
    }

    /** 城墙线上的一格（非矩形闭合轮廓上的栅格点）。 */
    public record WallCell(int x, int z) {}

    /** 城墙轮廓顶点（按极角顺序闭合，鞋带公式算围合面积）。 */
    public record WallVertex(int x, int z) {}

    /** 一块城外/城内空地的农田分区。 */
    public record FarmZone(int index, int minX, int minZ, int width, int depth) {
        public int maxX() {
            return minX + width - 1;
        }

        public int maxZ() {
            return minZ + depth - 1;
        }
    }

    /** 城市分区矩形（含端点坐标）。{@code kind} 取 ZONE_* 常量。 */
    public record Zone(int kind, int minX, int minZ, int maxX, int maxZ) {}

    /** 城墙围合面积（顶点按极角闭合，鞋带公式取绝对值一半）。 */
    public double wallArea() {
        if (wallVertices.size() < 3) {
            return 0.0;
        }
        double sum = 0.0;
        for (int i = 0; i < wallVertices.size(); i++) {
            WallVertex a = wallVertices.get(i);
            WallVertex b = wallVertices.get((i + 1) % wallVertices.size());
            sum += (double) a.x() * b.z() - (double) b.x() * a.z();
        }
        return Math.abs(sum) * 0.5;
    }

    /** 轮廓是否轴对齐矩形（所有边都水平或垂直，且只有 4 个角）。 */
    public boolean wallIsAxisAlignedRectangle() {
        if (wallVertices.size() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            WallVertex a = wallVertices.get(i);
            WallVertex b = wallVertices.get((i + 1) % 4);
            if (a.x() != b.x() && a.z() != b.z()) {
                return false;
            }
        }
        return true;
    }

    /** 把整份规划确定性编码成字节串：同一输入两次生成必须逐字节一致。 */
    public byte[] encode() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            DataOutputStream data = new DataOutputStream(out);
            data.writeLong(seed);
            data.writeInt(cityId);
            data.writeInt(cityX);
            data.writeInt(cityZ);
            data.writeInt(tier);
            data.writeInt(population);
            data.writeInt(plazaHalf);
            data.writeInt(innerRadius);
            data.writeInt(wallRadius);
            data.writeInt(wallRings);
            data.writeInt(terrainMinY);
            data.writeInt(terrainMaxY);
            data.writeInt(wfcBuildings);
            data.writeInt(roads.size());
            for (RoadCell c : roads) {
                data.writeInt(c.x());
                data.writeInt(c.z());
                data.writeInt(c.kind());
            }
            data.writeInt(lots.size());
            for (Lot l : lots) {
                data.writeInt(l.index());
                data.writeInt(l.minX());
                data.writeInt(l.minZ());
                data.writeInt(l.width());
                data.writeInt(l.depth());
                data.writeInt(l.facing());
                data.writeInt(l.roadX());
                data.writeInt(l.roadZ());
            }
            data.writeInt(buildings.size());
            for (Building b : buildings) {
                data.writeInt(b.index());
                data.writeInt(b.minX());
                data.writeInt(b.minZ());
                data.writeInt(b.size());
                data.writeInt(b.facing());
                data.writeInt(b.doorX());
                data.writeInt(b.doorZ());
            }
            data.writeInt(wallLoop.size());
            for (WallCell w : wallLoop) {
                data.writeInt(w.x());
                data.writeInt(w.z());
            }
            data.writeInt(wallVertices.size());
            for (WallVertex v : wallVertices) {
                data.writeInt(v.x());
                data.writeInt(v.z());
            }
            data.writeInt(farms.size());
            for (FarmZone f : farms) {
                data.writeInt(f.index());
                data.writeInt(f.minX());
                data.writeInt(f.minZ());
                data.writeInt(f.width());
                data.writeInt(f.depth());
            }
            data.writeInt(zones.size());
            for (Zone z : zones) {
                data.writeInt(z.kind());
                data.writeInt(z.minX());
                data.writeInt(z.minZ());
                data.writeInt(z.maxX());
                data.writeInt(z.maxZ());
            }
            data.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}