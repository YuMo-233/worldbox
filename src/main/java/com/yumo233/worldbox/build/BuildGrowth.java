package com.yumo233.worldbox.build;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 建城生长的只读城市数据和报文。基准替换整份视图，增量只替换变化的城市或移除消失的城市。
 *
 * <p>这里只有数据与编解码，不引用任何网络/客户端类型，两边都能加载；
 * 进包由 {@code com.yumo233.worldbox.net.BuildGrowthPayload} 负责。</p>
 */
public final class BuildGrowth {
    public static final int MAX_BYTES = 1 << 20;
    public static final int MAX_HOUSES = 48;
    public static final int MAX_ROAD_CELLS = 360;
    private static final int MAX_RINGS = 64;
    // 128 座满几何的城仍低于单包上限，2048 棋盘的完整基准可以分包。
    private static final int CITIES_PER_PACKET = 128;
    private static final int MAGIC = 0x42475257;
    private static final int VERSION = 3;
    private static final int RESET = 1;
    private static final int LAST = 2;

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
        public City {
            houses = List.copyOf(houses);
            rings = List.copyOf(rings);
            roads = List.copyOf(roads);
        }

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

    public record Update(long revision, long gameTimeMillis, int part, boolean reset, boolean last,
                         List<City> cities, List<Integer> removed) {}

    private BuildGrowth() {
    }

    public static List<byte[]> encode(long revision, long gameTimeMillis, boolean reset,
                                      List<City> cities, List<Integer> removed) {
        int entries = Math.max(cities.size(), removed.size());
        int parts = Math.max(1, (entries + CITIES_PER_PACKET - 1) / CITIES_PER_PACKET);
        List<byte[]> packets = new ArrayList<>(parts);
        for (int part = 0; part < parts; part++) {
            int from = part * CITIES_PER_PACKET;
            int to = from + CITIES_PER_PACKET;
            packets.add(encodePart(new Update(revision, gameTimeMillis, part, reset && part == 0, part == parts - 1,
                    cities.subList(Math.min(from, cities.size()), Math.min(to, cities.size())),
                    removed.subList(Math.min(from, removed.size()), Math.min(to, removed.size())))));
        }
        return packets;
    }

    private static byte[] encodePart(Update update) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeLong(update.revision());
            out.writeLong(update.gameTimeMillis());
            out.writeInt(update.part());
            out.writeByte((update.reset() ? RESET : 0) | (update.last() ? LAST : 0));
            out.writeInt(update.removed().size());
            for (int id : update.removed()) {
                out.writeInt(id);
            }
            out.writeInt(update.cities().size());
            for (City c : update.cities()) {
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
        if (bytes.size() > MAX_BYTES) {
            throw new IllegalStateException("BuildGrowth 分包过大：" + bytes.size());
        }
        return bytes.toByteArray();
    }

    /** 解不开（坏包/版本不对）返回 null，调用方直接忽略。 */
    public static Update decode(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC || in.readUnsignedByte() != VERSION) {
                return null;
            }
            long revision = in.readLong();
            long gameTime = in.readLong();
            int part = in.readInt();
            int flags = in.readUnsignedByte();
            boolean reset = (flags & RESET) != 0;
            if (part < 0 || (flags & ~(RESET | LAST)) != 0 || (reset && part != 0)) {
                return null;
            }
            int removedCount = readCount(in, CITIES_PER_PACKET);
            List<Integer> removed = new ArrayList<>(removedCount);
            for (int i = 0; i < removedCount; i++) {
                removed.add(in.readInt());
            }
            int cityCount = readCount(in, CITIES_PER_PACKET);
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
                int houseCount = readCount(in, MAX_HOUSES);
                List<House> houses = new ArrayList<>(houseCount);
                for (int i = 0; i < houseCount; i++) {
                    houses.add(new House(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), in.readInt()));
                }
                int ringCount = readCount(in, MAX_RINGS);
                List<Ring> rings = new ArrayList<>(ringCount);
                for (int i = 0; i < ringCount; i++) {
                    rings.add(new Ring(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt()));
                }
                int roadCount = readCount(in, MAX_ROAD_CELLS);
                List<RoadCell> roads = new ArrayList<>(roadCount);
                for (int i = 0; i < roadCount; i++) {
                    roads.add(new RoadCell(in.readInt(), in.readInt(), in.readInt()));
                }
                String phase = in.readUTF();
                int wood = in.readInt();
                int stone = in.readInt();
                int queued = in.readInt();
                cities.add(new City(cityId, centerX, centerZ, tier, buildRadius, total, placed,
                        roadTotal, roadPlaced, wallTotal, wallPlaced, houseTotal, housePlaced,
                        houses, rings, roads, phase, wood, stone, queued));
            }
            if (in.read() != -1) {
                return null;
            }
            return new Update(revision, gameTime, part, reset, (flags & LAST) != 0, cities, removed);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static int readCount(DataInputStream in, int max) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IOException("BuildGrowth 条数越界：" + count);
        }
        return count;
    }
}
