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

    /**
     * 当前存档格式版本。改字段就 +1，旧档自动作废（v1 还没有兼容包袱）。
     *
     * <p>版本史：</p>
     * <ul>
     *   <li>v1：对局框架第一批 —— 王国 / 城 / 军队。</li>
     *   <li>v2：外交第一批 —— 王国加 {@code renown} / {@code vassalOf}；末尾追加外交信箱
     *       （信 / 联盟 / 备战倒计时 / 停战冷却 / 附庸上缴账本）。</li>
     *   <li>v3：城策 —— 每座城的城策词（{@code muster} / {@code expand} / {@code defend}），
     *       写在城块的 {@code foundedDay} 之后。<b>v2 老档仍然能读</b>，城策一律补成 {@code expand}；
     *       v1 没有兼容包袱，继续整份作废。</li>
     * </ul>
     */
    public static final int DATA_VERSION = 3;

    /** 从这一版起，城块带上城策词。v2 老档没有这一段。 */
    public static final int CITY_POLICY_VERSION = 3;

    /** 老档 / 读不出来时的城策词（与 {@code sim.CityPolicy.EXPAND.id()} 同字）。 */
    public static final String DEFAULT_CITY_POLICY = "expand";

    private static final int MAGIC = 0x57425A31;
    private static final int MAX_CITIES = 4096;
    private static final int MAX_ARMIES = 4096;
    private static final int MAX_POLITIES = 1024;
    private static final int MAX_MAILS = 4096;
    private static final int MAX_ALLIANCES = 1024;
    private static final int MAX_DIPLO_TIMERS = 8192;
    private static final int MAX_TRIBUTES = 1024;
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

    // ---- v2（外交第一批）追加 ----
    /** 下一封信的 id。不存下来的话重开一局会和旧信撞号。 */
    public long nextMailId = 1L;
    /** 下一个联盟 id。 */
    public int nextAllianceId = 1;
    /** 备战期天数（{@code GameRules.warPrepDays} 的模拟层副本）。默认 5 见 {@code SimRules.WAR_PREP_DAYS_DEFAULT}。 */
    public int warPrepDays = 5;
    public List<MailRecord> mails = new ArrayList<>();
    public List<AllianceRecord> alliances = new ArrayList<>();
    public List<DiploTimerRecord> diploTimers = new ArrayList<>();
    public List<VassalTributeRecord> tributes = new ArrayList<>();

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

    /**
     * 王国。
     *
     * <p>{@code renown} / {@code vassalOf} 是 v2（外交第一批）加的。老的 4 参构造保留，
     * 当成「声望 0、不是附庸」，免得所有既有调用点都得改。</p>
     */
    public record PolityRecord(int id, String name, int colorArgb, int capitalCityId, int renown, int vassalOf) {

        public PolityRecord(int id, String name, int colorArgb, int capitalCityId) {
            this(id, name, colorArgb, capitalCityId, 0, 0);
        }
    }

    /**
     * 城。
     *
     * <p>{@code policy} 是 v3 加的城策词（{@code muster} / {@code expand} / {@code defend}）。
     * 老的 13 参构造保留 = 「默认档（expand）」，既有的构造点一行都不用改。</p>
     */
    public record CityRecord(int id, int polityId, int x, int z, String name, int population,
                             int food, int troops, int happiness, int tech, int tier, int walls,
                             long foundedDay, String policy) {

        public CityRecord(int id, int polityId, int x, int z, String name, int population,
                          int food, int troops, int happiness, int tech, int tier, int walls,
                          long foundedDay) {
            this(id, polityId, x, z, name, population, food, troops, happiness, tech, tier, walls,
                    foundedDay, DEFAULT_CITY_POLICY);
        }

        /** 存档用的政策词；{@code null} / 空串一律当默认档。 */
        public String policyId() {
            return policy == null || policy.isEmpty() ? DEFAULT_CITY_POLICY : policy;
        }
    }

    /** 军队。 */
    public record ArmyRecord(int id, int polityId, int homeCityId, int x, int z, int strength,
                             int targetCityId, boolean marching) {
    }

    /** 一封信。类型 / 状态存 ordinal，省字节也省得写两套名字映射。 */
    public record MailRecord(long id, int fromPolityId, int toPolityId, int typeOrdinal, long createdDay,
                             int statusOrdinal, long counterId, String note) {
    }

    /** 一个联盟。成员表按入盟顺序存。 */
    public record AllianceRecord(int id, String name, int colorArgb, long foundedDay, int level,
                                 List<Integer> memberPolityIds) {
    }

    /**
     * 一对国家的两个外交计时器，合成一条存：{@code warStartDay}（备战到期日）和
     * {@code peaceCooldownUntil}（停战冷却结束日）。没有的都写 -1。
     */
    public record DiploTimerRecord(long stanceKey, long warStartDay, long peaceCooldownUntil) {
    }

    /** 附庸的上缴账本：上次上缴是哪天。 */
    public record VassalTributeRecord(int vassalPolityId, long lastTributeDay) {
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
                out.writeInt(polity.renown());
                out.writeInt(polity.vassalOf());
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
                if (dataVersion >= CITY_POLICY_VERSION) {
                    writeString(out, city.policyId());
                }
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

            // ---- v2：外交切片 ----
            out.writeLong(nextMailId);
            out.writeInt(nextAllianceId);
            out.writeInt(warPrepDays);
            out.writeInt(mails.size());
            for (MailRecord mail : mails) {
                out.writeLong(mail.id());
                out.writeInt(mail.fromPolityId());
                out.writeInt(mail.toPolityId());
                out.writeInt(mail.typeOrdinal());
                out.writeLong(mail.createdDay());
                out.writeInt(mail.statusOrdinal());
                out.writeLong(mail.counterId());
                writeString(out, mail.note());
            }
            out.writeInt(alliances.size());
            for (AllianceRecord alliance : alliances) {
                out.writeInt(alliance.id());
                writeString(out, alliance.name());
                out.writeInt(alliance.colorArgb());
                out.writeLong(alliance.foundedDay());
                out.writeInt(alliance.level());
                List<Integer> members = alliance.memberPolityIds() == null ? List.of() : alliance.memberPolityIds();
                out.writeInt(members.size());
                for (Integer member : members) {
                    out.writeInt(member == null ? 0 : member);
                }
            }
            out.writeInt(diploTimers.size());
            for (DiploTimerRecord timer : diploTimers) {
                out.writeLong(timer.stanceKey());
                out.writeLong(timer.warStartDay());
                out.writeLong(timer.peaceCooldownUntil());
            }
            out.writeInt(tributes.size());
            for (VassalTributeRecord tribute : tributes) {
                out.writeInt(tribute.vassalPolityId());
                out.writeLong(tribute.lastTributeDay());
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
            if (dataVersion < 2 || dataVersion > DATA_VERSION) {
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
                polities.add(new PolityRecord(in.readInt(), readString(in), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt()));
            }
            int cityCount = readCount(in, MAX_CITIES, "城");
            List<CityRecord> cities = new ArrayList<>(cityCount);
            for (int i = 0; i < cityCount; i++) {
                int id = in.readInt();
                int polityId = in.readInt();
                int x = in.readInt();
                int z = in.readInt();
                String name = readString(in);
                int population = in.readInt();
                int food = in.readInt();
                int troops = in.readInt();
                int happiness = in.readInt();
                int tech = in.readInt();
                int tier = in.readInt();
                int walls = in.readInt();
                long foundedDay = in.readLong();
                // v2 老档没有这一段：整座城按默认档（expand）补，不报错。
                String policy = dataVersion >= CITY_POLICY_VERSION ? readString(in) : DEFAULT_CITY_POLICY;
                cities.add(new CityRecord(id, polityId, x, z, name, population, food, troops,
                        happiness, tech, tier, walls, foundedDay, policy));
            }
            int armyCount = readCount(in, MAX_ARMIES, "军队");
            List<ArmyRecord> armies = new ArrayList<>(armyCount);
            for (int i = 0; i < armyCount; i++) {
                armies.add(new ArmyRecord(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt(), in.readInt(), in.readBoolean()));
            }
            SimStateRecord state = new SimStateRecord(dataVersion, seed, day, speed, settleMinDistance, marchSpeed,
                    techFoodThreshold, playerPolityId, nextCityId, nextArmyId, nextPolityId,
                    polities, cities, armies);
            readDiplomacy(in, state);
            return state;
        } catch (IOException e) {
            throw new IllegalArgumentException("存档解包失败：" + e.getMessage(), e);
        }
    }

    /** 读 v2 才有的外交切片，直接灌进 {@code state}（v1 的流里没有这一段，但 v1 已被版本闸门挡掉）。 */
    private static void readDiplomacy(DataInputStream in, SimStateRecord state) throws IOException {
        state.nextMailId = in.readLong();
        state.nextAllianceId = in.readInt();
        state.warPrepDays = in.readInt();

        int mailCount = readCount(in, MAX_MAILS, "外交信");
        state.mails = new ArrayList<>(mailCount);
        for (int i = 0; i < mailCount; i++) {
            state.mails.add(new MailRecord(in.readLong(), in.readInt(), in.readInt(), in.readInt(),
                    in.readLong(), in.readInt(), in.readLong(), readString(in)));
        }

        int allianceCount = readCount(in, MAX_ALLIANCES, "联盟");
        state.alliances = new ArrayList<>(allianceCount);
        for (int i = 0; i < allianceCount; i++) {
            int id = in.readInt();
            String name = readString(in);
            int colorArgb = in.readInt();
            long foundedDay = in.readLong();
            int level = in.readInt();
            int memberCount = readCount(in, MAX_POLITIES, "联盟成员");
            List<Integer> members = new ArrayList<>(memberCount);
            for (int m = 0; m < memberCount; m++) {
                members.add(in.readInt());
            }
            state.alliances.add(new AllianceRecord(id, name, colorArgb, foundedDay, level, members));
        }

        int timerCount = readCount(in, MAX_DIPLO_TIMERS, "外交计时器");
        state.diploTimers = new ArrayList<>(timerCount);
        for (int i = 0; i < timerCount; i++) {
            state.diploTimers.add(new DiploTimerRecord(in.readLong(), in.readLong(), in.readLong()));
        }

        int tributeCount = readCount(in, MAX_TRIBUTES, "附庸上缴账本");
        state.tributes = new ArrayList<>(tributeCount);
        for (int i = 0; i < tributeCount; i++) {
            state.tributes.add(new VassalTributeRecord(in.readInt(), in.readLong()));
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
