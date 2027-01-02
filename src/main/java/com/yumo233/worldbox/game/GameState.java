package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * 一局对局的完整服务端状态：阶段 + 规则 + 公告/时长上限的一次性 flag。
 *
 * <p>阶段是服务端唯一真相；客户端要读只走现有同步通道（第一批只读，不做 UI）。</p>
 */
public final class GameState {

    public static final int DATA_VERSION = 1;

    private static final String TAG_VERSION = "dataVersion";
    private static final String TAG_PHASE = "phase";
    private static final String TAG_RULES = "rules";
    private static final String TAG_SURVIVOR_ANNOUNCED = "survivorAnnounced";
    private static final String TAG_TIME_LIMIT_PAUSE_APPLIED = "timeLimitPauseApplied";
    private static final String TAG_RUN_STARTED_AT_MILLIS = "runStartedAtMillis";
    private static final String TAG_TIME_LIMIT_PAUSED_AT_MILLIS = "timeLimitPausedAtMillis";
    private static final String TAG_ROUND = "round";
    private static final String TAG_ROUND_SEED = "roundSeed";
    private static final String TAG_BOARD_SIZE = "riverBoardSize";
    private static final String TAG_BOARD_FOLDER = "riverBoardFolder";
    private static final String TAG_RANDOM_SEED = "randomSeed";
    private static final String TAG_MAP_PRESET = "mapPreset";
    private static final String TAG_PARTICIPANTS = "participants";
    private static final String TAG_HOST_UUID = "hostUuid";

    final FrontierSession frontier = new FrontierSession();
    private GamePhase phase = GamePhase.IDLE;
    private final GameRules rules = new GameRules();
    private boolean survivorAnnounced;
    private boolean timeLimitPauseApplied;
    private long runStartedAtMillis;
    private long timeLimitPausedAtMillis;

    /** 第几局，从 0 起；{@code /worldbox game start} 与 {@code game next} 各加一。 */
    private UUID memoryId = UUID.randomUUID();

    public UUID memoryId() { return memoryId; }

    private int round;
    /** 本局真正用的地形种子（0 表示还没定）。 */
    private long roundSeed;
    /** 连续河湖棋盘的实际边长。0 表示旧档或尚未使用这个生成器。 */
    private int boardSize;
    private String boardFolder = "";
    private String mapPreset = "";
    /** 本局种子是不是随机掷出来的（是的话每局换新的，否则按规则里定的来）。 */
    private boolean randomSeed;
    /** 本局参与者（UUID 字符串）快照，开局时定死。 */
    private final List<String> participants = new ArrayList<>();

    /**
     * 本局房主的 UUID（开局时拍一次，{@code GodAccess} 认这个判「开卡后只有房主能动上帝工具」）。
     *
     * <p>空串表示还没拍过（自由模式、没开局、或者老存档）：此时按「第一个 op」现算。</p>
     */
    private String hostUuid = "";
    private boolean trial;

    public boolean trial() { return trial; }
    public void setTrial(boolean trial) { this.trial = trial; }

    /** 本局房主 UUID（没拍过是空串）。 */
    public String hostUuid() {
        return hostUuid;
    }

    /** 拍本局房主（开局时用一次）。 */
    public void setHostUuid(String hostUuid) {
        this.hostUuid = hostUuid == null ? "" : hostUuid;
    }

    public GamePhase phase() {
        return phase;
    }

    public void setPhase(GamePhase phase) {
        this.phase = phase == null ? GamePhase.IDLE : phase;
    }

    public GameRules rules() {
        return rules;
    }

    public int round() {
        return round;
    }

    public void setRound(int round) {
        this.round = Math.max(0, round);
    }

    public long roundSeed() {
        return roundSeed;
    }

    public void setRoundSeed(long roundSeed) {
        this.roundSeed = roundSeed;
    }

    public int boardSize() {
        return boardSize;
    }

    void setBoardSize(int size) {
        boardSize = size;
    }

    public String boardFolder() {
        return boardFolder;
    }

    void setBoardFolder(String folder) {
        boardFolder = folder;
    }

    public String mapPreset() { return mapPreset; }

    void setMapPreset(RealmMapPreset preset) {
        mapPreset = preset == null ? "" : preset.id();
    }

    public boolean randomSeed() {
        return randomSeed;
    }

    public void setRandomSeed(boolean randomSeed) {
        this.randomSeed = randomSeed;
    }

    /**
     * 本局参与者 UUID 快照（开局那一刻定死）。
     *
     * <p>只存字符串，读的人自己拿在线玩家列表去对；这样存档里不会混进玩家对象。</p>
     */
    public List<String> participants() {
        return List.copyOf(participants);
    }

    public void setParticipants(Collection<UUID> uuids) {
        participants.clear();
        if (uuids == null) {
            return;
        }
        for (UUID uuid : uuids) {
            if (uuid != null) {
                participants.add(uuid.toString());
            }
        }
    }

    public void clearParticipants() {
        participants.clear();
    }

    public boolean survivorAnnounced() {
        return survivorAnnounced;
    }

    public void setSurvivorAnnounced(boolean survivorAnnounced) {
        this.survivorAnnounced = survivorAnnounced;
    }

    public boolean timeLimitPauseApplied() {
        return timeLimitPauseApplied;
    }

    public void setTimeLimitPauseApplied(boolean timeLimitPauseApplied) {
        this.timeLimitPauseApplied = timeLimitPauseApplied;
    }

    public long runStartedAtMillis() {
        return runStartedAtMillis;
    }

    public void setRunStartedAtMillis(long runStartedAtMillis) {
        this.runStartedAtMillis = runStartedAtMillis;
    }

    public long timeLimitPausedAtMillis() {
        return timeLimitPausedAtMillis;
    }

    public void setTimeLimitPausedAtMillis(long timeLimitPausedAtMillis) {
        this.timeLimitPausedAtMillis = timeLimitPausedAtMillis;
    }

    /** 新一局开始前把一次性 flag 全部清掉。 */
    public void resetRunFlags() {
        survivorAnnounced = false;
        timeLimitPauseApplied = false;
        runStartedAtMillis = 0L;
        timeLimitPausedAtMillis = 0L;
    }

    public CompoundTag save(CompoundTag tag) {
        tag.putInt(TAG_VERSION, DATA_VERSION);
        tag.putString(TAG_PHASE, phase.name());
        tag.put(TAG_RULES, rules.save(new CompoundTag()));
        tag.putBoolean(TAG_SURVIVOR_ANNOUNCED, survivorAnnounced);
        tag.putBoolean(TAG_TIME_LIMIT_PAUSE_APPLIED, timeLimitPauseApplied);
        tag.putLong(TAG_RUN_STARTED_AT_MILLIS, runStartedAtMillis);
        tag.putLong(TAG_TIME_LIMIT_PAUSED_AT_MILLIS, timeLimitPausedAtMillis);
        tag.putUUID("memoryId", memoryId);
        tag.putInt(TAG_ROUND, round);
        tag.putLong(TAG_ROUND_SEED, roundSeed);
        tag.putInt(TAG_BOARD_SIZE, boardSize);
        tag.putString(TAG_BOARD_FOLDER, boardFolder);
        tag.putBoolean(TAG_RANDOM_SEED, randomSeed);
        if (!mapPreset.isEmpty()) tag.putString(TAG_MAP_PRESET, mapPreset);
        ListTag roster = new ListTag();
        for (String uuid : participants) {
            roster.add(StringTag.valueOf(uuid));
        }
        tag.put(TAG_PARTICIPANTS, roster);
        tag.putString(TAG_HOST_UUID, hostUuid);
        tag.putBoolean("trial", trial);
        return tag;
    }

    public static GameState load(CompoundTag tag) {
        GameState state = new GameState();
        if (tag == null || tag.getInt(TAG_VERSION) != DATA_VERSION) {
            return state;
        }
        try {
            state.phase = GamePhase.valueOf(tag.getString(TAG_PHASE));
        } catch (IllegalArgumentException e) {
            state.phase = GamePhase.IDLE;
        }
        state.rules.loadFrom(tag.getCompound(TAG_RULES));
        state.survivorAnnounced = tag.getBoolean(TAG_SURVIVOR_ANNOUNCED);
        state.timeLimitPauseApplied = tag.getBoolean(TAG_TIME_LIMIT_PAUSE_APPLIED);
        state.runStartedAtMillis = tag.getLong(TAG_RUN_STARTED_AT_MILLIS);
        state.timeLimitPausedAtMillis = tag.getLong(TAG_TIME_LIMIT_PAUSED_AT_MILLIS);
        // 这三个键是第二批加的，老存档没有，缺了就按 0/false 起 —— 不因为缺键把整局状态丢掉。
        if (tag.hasUUID("memoryId")) state.memoryId = tag.getUUID("memoryId");
        state.round = tag.getInt(TAG_ROUND);
        state.roundSeed = tag.getLong(TAG_ROUND_SEED);
        state.boardSize = tag.getInt(TAG_BOARD_SIZE);
        state.boardFolder = tag.getString(TAG_BOARD_FOLDER);
        state.randomSeed = tag.getBoolean(TAG_RANDOM_SEED);
        state.mapPreset = tag.getString(TAG_MAP_PRESET);
        state.participants.clear();
        for (Tag entry : tag.getList(TAG_PARTICIPANTS, Tag.TAG_STRING)) {
            String uuid = entry.getAsString();
            if (!uuid.isBlank()) {
                state.participants.add(uuid);
            }
        }
        // 房主快照是这一批加的，老存档没有这个键：空串 = 没拍过，GodAccess 退回「第一个 op」现算。
        state.hostUuid = tag.getString(TAG_HOST_UUID);
        state.trial = tag.getBoolean("trial");
        return state;
    }
}
