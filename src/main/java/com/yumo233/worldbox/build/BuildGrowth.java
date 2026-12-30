package com.yumo233.worldbox.build;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Item 372 P2 建城生长快照：服务端把 {@link CityBuilder} 的账本（只读）压成一份小快照推给客户端，
 * 客户端拿它做纯视觉插值（落城网格浮现、道路、围墙、房屋从下往上显形、旗帜摆动）。
 *
 * <p>这里只有数据与编解码，不引用任何网络/客户端类型，两边都能加载；
 * 进包由 {@code com.yumo233.worldbox.net.BuildGrowthPayload} 负责。</p>
 */
public final class BuildGrowth {
    public static final int MAX_BYTES = 1 << 20;
    private static final int MAGIC = 0x42475257;
    private static final int VERSION = 2;

    public record House(int minX, int minZ, int size, int floorY, int height, int total, int placed) {}

    public record Ring(int radius, int baseY, int height, int total, int placed) {}

    /** 2×2 道路地块（x,z 为西北角方块坐标，y 是规划时的地面高度）。 */
    public record RoadCell(int x, int z, int y) {}

    public record City(int cityId, int centerX, int centerZ, int tier, int buildRadius,
                       int total, int placed,
                       int roadTotal, int roadPlaced,
                       int wallTotal, int wallPlaced,
                       int houseTotal, int housePlaced,
                       List<House> houses, List<Ring> rings, List<RoadCell> roads,
                       String phase, int wood, int stone, int queued) {
        public City(int cityId, int centerX, int centerZ, int tier, int buildRadius,
                    int total, int placed, int roadTotal, int roadPlaced,
                    int wallTotal, int wallPlaced, int houseTotal, int housePlaced,
                    List<House> houses, List<Ring> rings, List<RoadCell> roads) {
            this(cityId, centerX, centerZ, tier, buildRadius, total, placed, roadTotal, roadPlaced,
                    wallTotal, wallPlaced, houseTotal, housePlaced, houses, rings, roads,
                    placed >= total ? "COMPLETE" : "PLATFORM", 0, 0, 0);
        }

        public double placedRatio() {
            return total <= 0 ? 1.0 : Math.min(1.0, placed / (double) total);
        }

        public double roadRatio() {
            return roadTotal <= 0 ? 1.0 : Math.min(1.0, roadPlaced / (double) roadTotal);
        }

        public double wallRatio() {
            return wallTotal <= 0 ? 1.0 : Math.min(1.0, wallPlaced / (double) wallTotal);
        }

        public double houseRatio() {
            return houseTotal <= 0 ? 1.0 : Math.min(1.0, housePlaced / (double) houseTotal);
        }
    }

    public record Report(long revision, long gameTimeMillis, List<City> cities) {}

    private BuildGrowth() {
    }

    public static byte[] encode(Report report) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeLong(report.revision());
            out.writeLong(report.gameTimeMillis());
            out.writeInt(report.cities().size());
            for (City c : report.cities()) {
                out.writeInt(c.cityId());
                out.writeInt(c.centerX());
                out.writeInt(c.centerZ());
                out.writeInt(c.tier());
                out.writeInt(c.buildRadius());
                out.writeInt(c.total());
                out.writeInt(c.placed());
                out.writeInt(c.roadTotal());
                out.writeInt(c.roadPlaced());
                out.writeInt(c.wallTotal());
                out.writeInt(c.wallPlaced());
                out.writeInt(c.houseTotal());
                out.writeInt(c.housePlaced());
                out.writeInt(c.houses().size());
                for (House h : c.houses()) {
                    out.writeInt(h.minX());
                    out.writeInt(h.minZ());
                    out.writeInt(h.size());
                    out.writeInt(h.floorY());
                    out.writeInt(h.height());
                    out.writeInt(h.total());
                    out.writeInt(h.placed());
                }
                out.writeInt(c.rings().size());
                for (Ring r : c.rings()) {
                    out.writeInt(r.radius());
                    out.writeInt(r.baseY());
                    out.writeInt(r.height());
                    out.writeInt(r.total());
                    out.writeInt(r.placed());
                }
                out.writeInt(c.roads().size());
                for (RoadCell r : c.roads()) {
                    out.writeInt(r.x());
                    out.writeInt(r.z());
                    out.writeInt(r.y());
                }
                out.writeUTF(c.phase() == null ? "" : c.phase());
                out.writeInt(c.wood());
                out.writeInt(c.stone());
                out.writeInt(c.queued());
            }
        } catch (IOException e) {
            throw new IllegalStateException("BuildGrowth 编码失败", e);
        }
        return bytes.toByteArray();
    }

    /** 解不开（坏包/版本不对）返回 null，调用方直接忽略。 */
    public static Report decode(byte[] data) {
        if (data == null || data.length < 16) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC) {
                return null;
            }
            int version = in.readUnsignedByte();
            if (version != 1 && version != VERSION) {
                return null;
            }
            long revision = in.readLong();
            long gameTime = in.readLong();
            int cityCount = in.readInt();
            if (cityCount < 0 || cityCount > 256) {
                return null;
            }
            List<City> cities = new ArrayList<>(cityCount);
            for (int ci = 0; ci < cityCount; ci++) {
                int cityId = in.readInt();
                int centerX = in.readInt();
                int centerZ = in.readInt();
                int tier = in.readInt();
                int buildRadius = in.readInt();
                int total = in.readInt();
                int placed = in.readInt();
                int roadTotal = in.readInt();
                int roadPlaced = in.readInt();
                int wallTotal = in.readInt();
                int wallPlaced = in.readInt();
                int houseTotal = in.readInt();
                int housePlaced = in.readInt();
                int houseCount = in.readInt();
                List<House> houses = new ArrayList<>(Math.max(0, Math.min(houseCount, 512)));
                for (int i = 0; i < houseCount; i++) {
                    houses.add(new House(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), in.readInt()));
                }
                int ringCount = in.readInt();
                List<Ring> rings = new ArrayList<>(Math.max(0, Math.min(ringCount, 64)));
                for (int i = 0; i < ringCount; i++) {
                    rings.add(new Ring(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt()));
                }
                int roadCount = in.readInt();
                List<RoadCell> roads = new ArrayList<>(Math.max(0, Math.min(roadCount, 4096)));
                for (int i = 0; i < roadCount; i++) {
                    roads.add(new RoadCell(in.readInt(), in.readInt(), in.readInt()));
                }
                String phase = version >= 2 ? in.readUTF() : placed >= total ? "COMPLETE" : "PLATFORM";
                int wood = version >= 2 ? in.readInt() : 0;
                int stone = version >= 2 ? in.readInt() : 0;
                int queued = version >= 2 ? in.readInt() : 0;
                cities.add(new City(cityId, centerX, centerZ, tier, buildRadius, total, placed,
                        roadTotal, roadPlaced, wallTotal, wallPlaced, houseTotal, housePlaced,
                        houses, rings, roads, phase, wood, stone, queued));
            }
            return new Report(revision, gameTime, cities);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
