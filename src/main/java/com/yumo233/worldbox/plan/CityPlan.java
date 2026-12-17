package com.yumo233.worldbox.plan;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * 城市路网规划结果（纯数据，不含任何 Minecraft 类型）。
 * 由 {@link CityPlanner} 产出，{@code CityLayout} 只负责照它摆方块。
 */
public record CityPlan(long seed, int cityId, int cityX, int cityZ, int tier, int population,
                       int plazaHalf, int innerRadius, int wallRadius, int wallRings,
                       int terrainMinY, int terrainMaxY, int wfcBuildings,
                       List<RoadCell> roads, List<Lot> lots, List<Building> buildings,
                       List<WallCell> wallLoop) {

    public static final int ROAD_MAIN = 0;
    public static final int ROAD_RING = 1;
    public static final int ROAD_STREET = 2;
    /** 朝向编号，与 {@code CityLayout} 的 N/E/S/W 顺序一致：从房屋指向街道。 */
    public static final int FACE_NORTH = 0;
    public static final int FACE_EAST = 1;
    public static final int FACE_SOUTH = 2;
    public static final int FACE_WEST = 3;

    public CityPlan {
        roads = List.copyOf(roads);
        lots = List.copyOf(lots);
        buildings = List.copyOf(buildings);
        wallLoop = List.copyOf(wallLoop);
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

    /** 城墙外圈的一格（墙半径上的方环）。 */
    public record WallCell(int x, int z) {}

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
            data.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
