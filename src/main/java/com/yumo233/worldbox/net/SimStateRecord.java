package com.yumo233.worldbox.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 存档快照：整个模拟核心的可落盘状态。纯数据（record + 基本类型），不引用任何 MC 类型，
 * 可以在 JUnit 里直接跑编解码往返。
 *
 * <p>工单 §二.3 定的字段就是这一份，别加别减：读档只恢复「模拟层面」的东西，
 * 方块由建造器按新表从头铺，所以这里没有任何 {@code CityBuilder} 的中间态。
 *
 * <p>{@link #dataVersion} 认不出来就整份丢弃（{@link #decode} 抛
 * {@link UnsupportedVersionException}），调用方记日志后当没存档处理，不许崩。
 */
public final class SimStateRecord {

    /** 当前存档格式版本。改字段就 +1，旧档自动作废（v1 还没有兼容包袱）。 */
    public static final int DATA_VERSION = 1;

    private static final int MAGIC = 0x57425A31;
    private static final int MAX_CITIES = 4096;
    private static final int MAX_ARMIES = 4096;
    private static final int MAX_POLITIES = 1024;
    private static final int MAX_NAME_BYTES = 128;

    // 字段全部 public 且非 final + 有无参构造：Gson 能直接灌（工单 §二.3 要的「Gson 友好纯数据」），
    // 同时手写字节流留给 SavedData 落盘和单测往返用。
    public int dataVersion;
    public long seed;
    public long day;
    public int speed;
    public int settleMinDistance;
    public int marchSpeedBlocksPerDay;
    public int techFoodThreshold;
    public int playerPolityId;
    public int nextCityId;
    public int nextArmyId;
    public int nextPolityId;
    public List<PolityRecord> polities;
    public List<CityRecord> cities;
    public List<ArmyRecord> armies;

    /** Gson 用。 */
    public SimStateRecord() {
        this.dataVersion = DATA_VERSION;
        this.polities = new ArrayList<>();
        this.cities = new ArrayList<>();
        this.armies = new ArrayList<>();
    }

    public SimStateRecord(int dataVersion, long seed, long day, int speed, int settleMinDistance,
                          int marchSpeedBlocksPerDay, int techFoodThreshold, int playerPolityId,
                          int nextCityId, int nextArmyId, int nextPolityId,
                          List<PolityRecord> polities, List<CityRecord> cities, List<ArmyRecord> armies) {
        this.dataVersion = dataVersion;
        this.seed = seed;
        this.day = day;
        this.speed = speed;
        this.settleMinDistance = settleMinDistance;
        this.marchSpeedBlocksPerDay = marchSpeedBlocksPerDay;
        this.techFoodThreshold = techFoodThreshold;
        this.playerPolityId = playerPolityId;
        this.nextCityId = nextCityId;
        this.nextArmyId = nextArmyId;
        this.nextPolityId = nextPolityId;
        this.polities = new ArrayList<>(polities == null ? List.of() : polities);
        this.cities = new ArrayList<>(cities == null ? List.of() : cities);
        this.armies = new ArrayList<>(armies == null ? List.of() : armies);
    }

    /** 王国。 */
    public record PolityRecord(int id, String name, int colorArgb, int capitalCityId) {
    }

    /** 城。 */
    public record CityRecord(int id, int polityId, int x, int z, String name, int population,
                             int food, int troops, int happiness, int tech, int tier, int walls,
                             long foundedDay) {
    }

    /** 军队。 */
    public record ArmyRecord(int id, int polityId, int homeCityId, int x, int z, int strength,
                             int targetCityId, boolean marching) {
    }

    /** dataVersion 不是 {@link #DATA_VERSION}。调用方接住它、记日志、当没有存档。 */
    public static final class UnsupportedVersionException extends RuntimeException {
        public UnsupportedVersionException(String message) {
            super(message);
        }
    }

    public int cityCount() {
        return cities.size();
    }

    public int armyCount() {
        return armies.size();
    }

    // ---------------------------------------------------------------- 编解码

    /** 自写字节流：紧凑、确定性、不靠反射。存档直接塞进 SavedData 的一个 byte[]。 */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + cities.size() * 48 + armies.size() * 32);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(dataVersion);
            out.writeLong(seed);
            out.writeLong(day);
            out.writeInt(speed);
            out.writeInt(settleMinDistance);
            out.writeInt(marchSpeedBlocksPerDay);
            out.writeInt(techFoodThreshold);
            out.writeInt(playerPolityId);
            out.writeInt(nextCityId);
            out.writeInt(nextArmyId);
            out.writeInt(nextPolityId);
            out.writeInt(polities.size());
            for (PolityRecord polity : polities) {
                out.writeInt(polity.id());
                writeString(out, polity.name());
                out.writeInt(polity.colorArgb());
                out.writeInt(polity.capitalCityId());
            }
            out.writeInt(cities.size());
            for (CityRecord city : cities) {
                out.writeInt(city.id());
                out.writeInt(city.polityId());
                out.writeInt(city.x());
                out.writeInt(city.z());
                writeString(out, city.name());
                out.writeInt(city.population());
                out.writeInt(city.food());
                out.writeInt(city.troops());
                out.writeInt(city.happiness());
                out.writeInt(city.tech());
                out.writeInt(city.tier());
                out.writeInt(city.walls());
                out.writeLong(city.foundedDay());
            }
            out.writeInt(armies.size());
            for (ArmyRecord army : armies) {
                out.writeInt(army.id());
                out.writeInt(army.polityId());
                out.writeInt(army.homeCityId());
                out.writeInt(army.x());
                out.writeInt(army.z());
                out.writeInt(army.strength());
                out.writeInt(army.targetCityId());
                out.writeBoolean(army.marching());
            }
        } catch (IOException e) {
            throw new IllegalStateException("存档编码失败", e);
        }
        return bytes.toByteArray();
    }

    /** 解不出来（魔数不对 / 结构坏 / 越界）抛 {@link IllegalArgumentException}。 */
    public static SimStateRecord decode(byte[] data) {
        if (data == null || data.length < 8) {
            throw new IllegalArgumentException("存档太短：" + (data == null ? 0 : data.length) + " 字节");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IllegalArgumentException("存档魔数不对：0x" + Integer.toHexString(magic));
            }
            int dataVersion = in.readInt();
            if (dataVersion != DATA_VERSION) {
                throw new UnsupportedVersionException("存档版本 " + dataVersion + " 不认识（当前 " + DATA_VERSION + "）");
            }
            long seed = in.readLong();
            long day = in.readLong();
            int speed = in.readInt();
            int settleMinDistance = in.readInt();
            int marchSpeed = in.readInt();
            int techFoodThreshold = in.readInt();
            int playerPolityId = in.readInt();
            int nextCityId = in.readInt();
            int nextArmyId = in.readInt();
            int nextPolityId = in.readInt();
            int polityCount = readCount(in, MAX_POLITIES, "王国");
            List<PolityRecord> polities = new ArrayList<>(polityCount);
            for (int i = 0; i < polityCount; i++) {
                polities.add(new PolityRecord(in.readInt(), readString(in), in.readInt(), in.readInt()));
            }
            int cityCount = readCount(in, MAX_CITIES, "城");
            List<CityRecord> cities = new ArrayList<>(cityCount);
            for (int i = 0; i < cityCount; i++) {
                cities.add(new CityRecord(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                        readString(in), in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt(), in.readInt(), in.readLong()));
            }
            int armyCount = readCount(in, MAX_ARMIES, "军队");
            List<ArmyRecord> armies = new ArrayList<>(armyCount);
            for (int i = 0; i < armyCount; i++) {
                armies.add(new ArmyRecord(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt(), in.readInt(), in.readBoolean()));
            }
            return new SimStateRecord(dataVersion, seed, day, speed, settleMinDistance, marchSpeed,
                    techFoodThreshold, playerPolityId, nextCityId, nextArmyId, nextPolityId,
                    polities, cities, armies);
        } catch (IOException e) {
            throw new IllegalArgumentException("存档解包失败：" + e.getMessage(), e);
        }
    }

    private static int readCount(DataInputStream in, int max, String what) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(what + "数量不合法：" + count);
        }
        return count;
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        String text = value == null ? "" : value;
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("名字太长：" + bytes.length + " 字节（上限 " + MAX_NAME_BYTES + "）");
        }
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("名字长度不合法：" + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 给 {@code /worldbox save info} 用的一行摘要。 */
    public String summary() {
        return "day=" + day + " speed=" + speed + " cities=" + cities.size()
                + " armies=" + armies.size() + " version=" + dataVersion;
    }
}
