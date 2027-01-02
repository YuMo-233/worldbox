package com.yumo233.worldbox.game;

import java.util.List;
import java.util.Locale;

import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.sim.SimRules;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * 一局对局的规则。跟 {@link com.yumo233.worldbox.sim.SimRules}（公式常量）不同，这里的值
 * 每局都能改、要存档，并且分「地图项」和「热项」：地图项开局后锁死，热项随时改、立即生效。
 *
 * <p>默认值按主人拍板：{@code wildAiPolities = 3}（开局就撒三个野生部落，有仗可打）、
 * {@code godToolsEnabled = true}（玩家自己的上帝按钮默认开，AI 不受影响）、
 * {@code globalSpeed = 4}（4× 速度开局，完整一局不必等一小时）。</p>
 */
public final class GameRules {

    public static final int WORLD_SIZE_DEFAULT = 1024;
    public static final int WORLD_SIZE_MIN = 128;
    public static final int WORLD_SIZE_MAX = 2048;

    public static final int START_POPULATION_DEFAULT = 20;
    public static final int START_POPULATION_MIN = 1;
    public static final int START_POPULATION_MAX = 500;

    public static final int SETTLE_MIN_DISTANCE_DEFAULT = 100;
    public static final int SETTLE_MIN_DISTANCE_MIN = 16;
    public static final int SETTLE_MIN_DISTANCE_MAX = 512;

    public static final int MARCH_SPEED_DEFAULT = 4;
    public static final int MARCH_SPEED_MIN = 1;
    public static final int MARCH_SPEED_MAX = 32;

    public static final int WILD_AI_POLITIES_DEFAULT = 3;
    public static final int WILD_AI_POLITIES_MIN = 0;
    public static final int WILD_AI_POLITIES_MAX = 8;

    /**
     * 单局时长：<b>按天算</b>，{@code 0} 表示不限。
     *
     * <p>默认 20 年 = 7200 天（{@link SimRules#GAME_DAYS_DEFAULT}）。天数与速度无关：同样一局
     * 7200 天，1× 要 240 现实分钟、4× 只要 60 分钟，所以速度不进这个字段（换算见
     * {@link SimRules#minutesForDays}）。上限 100 年，够长又不至于溢出。</p>
     */
    public static final int MAX_GAME_DAYS_DEFAULT = SimRules.GAME_DAYS_DEFAULT;
    public static final int MAX_GAME_DAYS_MIN = SimRules.GAME_DAYS_UNLIMITED;
    public static final int MAX_GAME_DAYS_MAX = 36000;

    // Item 312：默认 1×。回复窗口按玩家可见秒数定，默认档不能把游戏时间压到 4×。
    public static final int GLOBAL_SPEED_DEFAULT = 1;

    public static final boolean GOD_TOOLS_ENABLED_DEFAULT = true;

    /** 房主开放给非房主的动作清单，逗号分隔的动作 id / 分类名；空串 = 不开放（默认）。 */
    public static final String GOD_SHARED_ACTIONS_DEFAULT = "";

    /**
     * AI 能否主动向玩家王国宣战（item 303）。默认 {@code true}：玩家王国也按
     * 「接壤 + 兵力差」的门槛走，和 AI 之间没有另一套规则。{@code false} = ADR 0020 v1 的
     * 硬关：AI 只给玩家递结盟信，不会把玩家拖进战争。热项，改完立即对下一次外交判定生效。
     */
    public static final boolean AI_CAN_DECLARE_WAR_ON_PLAYER_DEFAULT = true;

    /**
     * 宣战后的备战天数（第十项规则）。默认 5 天，范围 3~7。
     *
     * <p>原版 WorldBox 没有固定准备期（它靠不公开的 war plot 进度 + 军队凑满编来拖时间），
     * 多人对局需要一个所有人都看得见的确定倒计时，所以单列成规则。和 {@code globalSpeed}、
     * {@code settleMinDistance} 一样是热项：开局后改立即对下一次宣战生效
     * （已经在倒计时的那场战争仍按宣战时记下的日子走）。</p>
     */
    public static final int WAR_PREP_DAYS_DEFAULT = 5;
    public static final int WAR_PREP_DAYS_MIN = 3;
    public static final int WAR_PREP_DAYS_MAX = 7;

    /**
     * 进沙盘时的默认游戏模式（item 364）：只允许 {@code spectator}（旁观者，默认）与
     * {@code creative}（创造）。只是入场那一下的默认值，玩家游玩中自己切模式不拦。
     */
    public static final String DEFAULT_GAME_MODE_DEFAULT = "spectator";
    public static final String DEFAULT_GAME_MODE_SPECTATOR = "spectator";
    public static final String DEFAULT_GAME_MODE_CREATIVE = "creative";

    /**
     * 「对局设置」界面上让人改的规则字段，按界面行顺序（= 高级档十行的顺序）。
     *
     * <p>这是 UI 与规则层共用的唯一口径：界面按它排输入框、状态包按它填当前值。
     * 简单档只把其中六条做成预设卡（见 {@code SetupPresets}），但当前值一律来自这里，
     * 所以这里必须带全十条，高级区另外四项的当前值才有来源。</p>
     */
    public static final List<Field> UI_FIELDS = List.of(
            Field.WORLD_SIZE,
            Field.WORLD_SEED,
            Field.START_POPULATION,
            Field.SETTLE_MIN_DISTANCE,
            Field.MARCH_SPEED_BLOCKS_PER_DAY,
            Field.WILD_AI_POLITIES,
            Field.MAX_GAME_DAYS,
            Field.GLOBAL_SPEED,
            Field.GOD_TOOLS_ENABLED,
            Field.WAR_PREP_DAYS);

    /**
     * 规则字段。{@code mapLocked} 为真的字段在开局后拒绝修改。
     *
     * <p>{@code label} 是给人看的短名（「已改：上帝工具 = 开」这句用的就是它）。
     * 它不是协议字段：协议里仍然只走 {@code key}，界面上的卡名另有语言键
     * {@code worldbox.hud.setup.card.*}，两处措辞保持一致便于对照。</p>
     */
    public enum Field {
        WORLD_SIZE("worldSize", true, "世界大小"),
        WORLD_SEED("worldSeed", true, "世界种子"),
        START_POPULATION("startPopulation", false, "开局人口"),
        SETTLE_MIN_DISTANCE("settleMinDistance", false, "最短建城距离"),
        MARCH_SPEED_BLOCKS_PER_DAY("marchSpeedBlocksPerDay", false, "行军速度"),
        WILD_AI_POLITIES("wildAiPolities", false, "野外部落"),
        MAX_GAME_DAYS("maxGameDays", false, "这局打多久"),
        GLOBAL_SPEED("globalSpeed", false, "游戏速度"),
        GOD_TOOLS_ENABLED("godToolsEnabled", false, "上帝工具"),
        WAR_PREP_DAYS("warPrepDays", false, "备战天数"),
        AI_CAN_DECLARE_WAR_ON_PLAYER("aiCanDeclareWarOnPlayer", false, "AI 宣战"),
        AUTO_DISASTERS("autoDisasters", false, "自然天灾"),
        DEFAULT_GAME_MODE("defaultGameMode", false, "默认游戏模式"),
        GOD_SHARED_ACTIONS("godSharedActions", false, "开放给非房主的动作");

        public final String key;
        public final boolean mapLocked;
        public final String label;

        Field(String key, boolean mapLocked, String label) {
            this.key = key;
            this.mapLocked = mapLocked;
            this.label = label;
        }

        public boolean developmentOpeningOnly() {
            return this == WORLD_SIZE || this == WORLD_SEED || this == WILD_AI_POLITIES;
        }

        public static Field byKey(String key) {
            if (key == null) {
                return null;
            }
            for (Field field : values()) {
                if (field.key.equals(key)) {
                    return field;
                }
            }
            return null;
        }

        public static String keys() {
            StringBuilder builder = new StringBuilder();
            for (Field field : values()) {
                if (builder.length() > 0) {
                    builder.append('、');
                }
                builder.append(field.key);
            }
            return builder.toString();
        }
    }

    /** 改一条规则的结果；{@code message} 直接给指令回执。 */
    public record Result(boolean ok, String message) {
        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    private int worldSize = WORLD_SIZE_DEFAULT;
    private long worldSeed = 0L;
    private int startPopulation = START_POPULATION_DEFAULT;
    private int settleMinDistance = SETTLE_MIN_DISTANCE_DEFAULT;
    private int marchSpeedBlocksPerDay = MARCH_SPEED_DEFAULT;
    private int wildAiPolities = WILD_AI_POLITIES_DEFAULT;
    private int maxGameDays = MAX_GAME_DAYS_DEFAULT;
    private int globalSpeed = GLOBAL_SPEED_DEFAULT;
    private boolean godToolsEnabled = GOD_TOOLS_ENABLED_DEFAULT;
    private int warPrepDays = WAR_PREP_DAYS_DEFAULT;
    private boolean aiCanDeclareWarOnPlayer = AI_CAN_DECLARE_WAR_ON_PLAYER_DEFAULT;
    private Boolean autoDisasters;
    private String defaultGameMode = DEFAULT_GAME_MODE_DEFAULT;
    private String godSharedActions = GOD_SHARED_ACTIONS_DEFAULT;

    public int worldSize() {
        return worldSize;
    }

    public long worldSeed() {
        return worldSeed;
    }

    public int startPopulation() {
        return startPopulation;
    }

    public int settleMinDistance() {
        return settleMinDistance;
    }

    public int marchSpeedBlocksPerDay() {
        return marchSpeedBlocksPerDay;
    }

    public int wildAiPolities() {
        return wildAiPolities;
    }

    /** 单局天数（0 = 不限）。速度不进这里：一局多长只由天决定。 */
    public int maxGameDays() {
        return maxGameDays;
    }

    public int globalSpeed() {
        return globalSpeed;
    }

    public boolean godToolsEnabled() {
        return godToolsEnabled;
    }

    /** 宣战后的备战天数（3~7）。热项，改了对下一次宣战立即生效。 */
    public int warPrepDays() {
        return warPrepDays;
    }

    /** AI 能否主动向玩家王国宣战（item 303）。默认 true，热项。 */
    public boolean aiCanDeclareWarOnPlayer() {
        return aiCanDeclareWarOnPlayer;
    }

    /** 没有玩家选择（含旧档）时，使用服务端配置给的默认值。 */
    public boolean autoDisasters(boolean configuredDefault) {
        return autoDisasters == null ? configuredDefault : autoDisasters;
    }

    /** 进沙盘时默认用的游戏模式（item 364）：spectator 或 creative。 */
    public String defaultGameMode() {
        return defaultGameMode;
    }

    /** 房主开放给非房主的动作清单（逗号分隔的动作 id / 分类名；空串 = 全关）。 */
    public String godSharedActions() {
        return godSharedActions;
    }

    /** 进沙盘是否用创造模式；除此之外（含旧存档缺字段）一律旁观者。 */
    public boolean defaultGameModeCreative() {
        return DEFAULT_GAME_MODE_CREATIVE.equalsIgnoreCase(defaultGameMode);
    }

    /**
     * 按玩家输入的字符串改一个字段。范围之外一律拒绝且不改值。
     */
    public Result set(Field field, String raw) {
        if (field == null) {
            return Result.fail("没有这个规则字段。可用字段：" + Field.keys());
        }
        if (raw == null || raw.isBlank()) {
            // 开放清单允许被清空：空串 = 不开放任何动作，是合法取值，不能当「缺值」拒掉。
            if (field == Field.GOD_SHARED_ACTIONS) {
                godSharedActions = "";
                return Result.ok("已改：" + field.label + " = " + displayLabel(field));
            }
            return Result.fail("缺少 " + field.key + " 的值");
        }
        String text = raw.trim();
        try {
            switch (field) {
                case WORLD_SIZE -> {
                    int value = Integer.parseInt(text);
                    if (value < WORLD_SIZE_MIN || value > WORLD_SIZE_MAX) {
                        return rangeFail(field.key, WORLD_SIZE_MIN, WORLD_SIZE_MAX, text);
                    }
                    worldSize = value;
                }
                case WORLD_SEED -> worldSeed = Long.parseLong(text);
                case START_POPULATION -> {
                    int value = Integer.parseInt(text);
                    if (value < START_POPULATION_MIN || value > START_POPULATION_MAX) {
                        return rangeFail(field.key, START_POPULATION_MIN, START_POPULATION_MAX, text);
                    }
                    startPopulation = value;
                }
                case SETTLE_MIN_DISTANCE -> {
                    int value = Integer.parseInt(text);
                    if (value < SETTLE_MIN_DISTANCE_MIN || value > SETTLE_MIN_DISTANCE_MAX) {
                        return rangeFail(field.key, SETTLE_MIN_DISTANCE_MIN, SETTLE_MIN_DISTANCE_MAX, text);
                    }
                    settleMinDistance = value;
                }
                case MARCH_SPEED_BLOCKS_PER_DAY -> {
                    int value = Integer.parseInt(text);
                    if (value < MARCH_SPEED_MIN || value > MARCH_SPEED_MAX) {
                        return rangeFail(field.key, MARCH_SPEED_MIN, MARCH_SPEED_MAX, text);
                    }
                    marchSpeedBlocksPerDay = value;
                }
                case WILD_AI_POLITIES -> {
                    int value = Integer.parseInt(text);
                    if (value < WILD_AI_POLITIES_MIN || value > WILD_AI_POLITIES_MAX) {
                        return rangeFail(field.key, WILD_AI_POLITIES_MIN, WILD_AI_POLITIES_MAX, text);
                    }
                    wildAiPolities = value;
                }
                case MAX_GAME_DAYS -> {
                    int value = Integer.parseInt(text);
                    if (value < MAX_GAME_DAYS_MIN || value > MAX_GAME_DAYS_MAX) {
                        return rangeFail(field.key, MAX_GAME_DAYS_MIN, MAX_GAME_DAYS_MAX, text);
                    }
                    maxGameDays = value;
                }
                case GLOBAL_SPEED -> {
                    int value = Integer.parseInt(text);
                    if (value != 1 && value != 2 && value != 4 && value != 8) {
                        return Result.fail("globalSpeed 只能是 1 / 2 / 4 / 8，收到 " + text);
                    }
                    globalSpeed = value;
                }
                case GOD_TOOLS_ENABLED -> {
                    Boolean value = parseBoolean(text);
                    if (value == null) {
                        return Result.fail("godToolsEnabled 只能是 true / false，收到 " + text);
                    }
                    godToolsEnabled = value;
                }
                case WAR_PREP_DAYS -> {
                    int value = Integer.parseInt(text);
                    if (value < WAR_PREP_DAYS_MIN || value > WAR_PREP_DAYS_MAX) {
                        return rangeFail(field.key, WAR_PREP_DAYS_MIN, WAR_PREP_DAYS_MAX, text);
                    }
                    warPrepDays = value;
                }
                case AI_CAN_DECLARE_WAR_ON_PLAYER -> {
                    Boolean value = parseBoolean(text);
                    if (value == null) {
                        return Result.fail("aiCanDeclareWarOnPlayer 只能是 true / false，收到 " + text);
                    }
                    aiCanDeclareWarOnPlayer = value;
                }
                case AUTO_DISASTERS -> {
                    Boolean value = parseBoolean(text);
                    if (value == null) {
                        return Result.fail("自然天灾只能设为开或关");
                    }
                    autoDisasters = value;
                }
                case DEFAULT_GAME_MODE -> {
                    String value = text.toLowerCase(Locale.ROOT);
                    if (!DEFAULT_GAME_MODE_SPECTATOR.equals(value) && !DEFAULT_GAME_MODE_CREATIVE.equals(value)) {
                        return Result.fail("defaultGameMode 只能是 spectator / creative，收到 " + text);
                    }
                    defaultGameMode = value;
                }
                case GOD_SHARED_ACTIONS -> {
                    String normalized = GodActionKind.normalizeShare(text);
                    if (normalized == null) {
                        return Result.fail("godSharedActions 里有不认识的动作或分类，收到「" + text
                                + "」。可用：" + GodActionKind.shareHint());
                    }
                    godSharedActions = normalized;
                }
            }
        } catch (NumberFormatException e) {
            return Result.fail(field.key + " 需要整数，收到「" + text + "」");
        }
        return Result.ok("已改：" + field.label + " = " + displayLabel(field));
    }

    /**
     * 状态行里给人看的值：开关类字段写「开/关」，其余照 {@link #display} 的原值。
     *
     * <p>状态行是玩家读的，不许把 {@code godToolsEnabled}、{@code true} 这种机器写法糊上去；
     * 协议与 {@link #summary()} 里的 {@link #display} 保持不变。</p>
     */
    public String displayLabel(Field field) {
        if (field == Field.GOD_TOOLS_ENABLED) {
            return godToolsEnabled ? "开" : "关";
        }
        if (field == Field.AI_CAN_DECLARE_WAR_ON_PLAYER) {
            return aiCanDeclareWarOnPlayer ? "开" : "关";
        }
        if (field == Field.AUTO_DISASTERS) {
            return autoDisasters == null ? "跟随配置" : autoDisasters ? "开" : "关";
        }
        if (field == Field.DEFAULT_GAME_MODE) {
            return defaultGameModeCreative() ? "创造" : "旁观者";
        }
        if (field == Field.GOD_SHARED_ACTIONS) {
            return godSharedActions.isBlank() ? "无" : godSharedActions;
        }
        return display(field);
    }

    public String display(Field field) {
        return switch (field) {
            case WORLD_SIZE -> Integer.toString(worldSize);
            case WORLD_SEED -> Long.toString(worldSeed);
            case START_POPULATION -> Integer.toString(startPopulation);
            case SETTLE_MIN_DISTANCE -> Integer.toString(settleMinDistance);
            case MARCH_SPEED_BLOCKS_PER_DAY -> Integer.toString(marchSpeedBlocksPerDay);
            case WILD_AI_POLITIES -> Integer.toString(wildAiPolities);
            case MAX_GAME_DAYS -> Integer.toString(maxGameDays);
            case GLOBAL_SPEED -> Integer.toString(globalSpeed);
            case GOD_TOOLS_ENABLED -> Boolean.toString(godToolsEnabled);
            case WAR_PREP_DAYS -> Integer.toString(warPrepDays);
            case AI_CAN_DECLARE_WAR_ON_PLAYER -> Boolean.toString(aiCanDeclareWarOnPlayer);
            case AUTO_DISASTERS -> autoDisasters == null ? "default" : autoDisasters.toString();
            case DEFAULT_GAME_MODE -> defaultGameMode;
            case GOD_SHARED_ACTIONS -> godSharedActions;
        };
    }

    /** 一行摘要，给 {@code game status} / {@code game} 用。 */
    public String summary() {
        return String.format(Locale.ROOT,
                "worldSize=%d worldSeed=%d startPopulation=%d settleMinDistance=%d "
                        + "marchSpeedBlocksPerDay=%d wildAiPolities=%d maxGameDays=%d "
                        + "globalSpeed=%d godToolsEnabled=%s warPrepDays=%d aiCanDeclareWarOnPlayer=%s "
                        + "defaultGameMode=%s godSharedActions=%s autoDisasters=%s",
                worldSize, worldSeed, startPopulation, settleMinDistance,
                marchSpeedBlocksPerDay, wildAiPolities, maxGameDays,
                globalSpeed, godToolsEnabled, warPrepDays, aiCanDeclareWarOnPlayer, defaultGameMode,
                godSharedActions, display(Field.AUTO_DISASTERS));
    }

    /**
     * 给 {@code game rules} 与界面「当前规则」逐行打印。
     *
     * <p>面向玩家的文案：一律中文标签，不出现驼峰字段名、不出现 {@code =}（2026-12-08 主人拍板）。
     * 字段名只留在 {@link Field#key()} 里给命令与存档用。</p>
     */
    public String describeLines() {
        StringBuilder builder = new StringBuilder();
        // item 177：「，开局后锁死」这半句在这里去掉。设置页 50% 宽的一列放不下整行时，
        // AUI 只按「CJK 字符之后」给断点（style/Text.java 的 wrapHardLine，没有句末标点禁则），
        // 最后一个字符是「）」就必然被挤成孤零零的第二行（01-setup-scale2.png 里就是这样）。
        // 信息不丢：页面底部 ui-rule-hint 已经写了「世界大小 / 种子开局后锁死」。
        appendLine(builder, "世界大小", worldSize, WORLD_SIZE_MIN + "~" + WORLD_SIZE_MAX);
        appendLine(builder, "种子", worldSeed, "0 为随机，结算后可为下一局更改");
        appendLine(builder, "开局人口", startPopulation, START_POPULATION_MIN + "~" + START_POPULATION_MAX);
        appendLine(builder, "边境距离", settleMinDistance,
                SETTLE_MIN_DISTANCE_MIN + "~" + SETTLE_MIN_DISTANCE_MAX);
        appendLine(builder, "行军速度", marchSpeedBlocksPerDay,
                MARCH_SPEED_MIN + "~" + MARCH_SPEED_MAX + " 格/天");
        appendLine(builder, "野外部落", wildAiPolities,
                WILD_AI_POLITIES_MIN + "~" + WILD_AI_POLITIES_MAX + " 个");
        appendLine(builder, "单局时长", maxGameDays,
                MAX_GAME_DAYS_MIN + "~" + MAX_GAME_DAYS_MAX + " 天，0 为不限");
        appendLine(builder, "全局速度", globalSpeed, "可 1 / 2 / 4 / 8 倍");
        appendLine(builder, "上帝工具", godToolsEnabled ? "开" : "关", "房主可随时切");
        appendLine(builder, "备战天数", warPrepDays,
                WAR_PREP_DAYS_MIN + "~" + WAR_PREP_DAYS_MAX + "，改了对下次宣战生效");
        return builder.toString();
    }

    public CompoundTag save(CompoundTag tag) {
        tag.putInt("worldSize", worldSize);
        tag.putLong("worldSeed", worldSeed);
        tag.putInt("startPopulation", startPopulation);
        tag.putInt("settleMinDistance", settleMinDistance);
        tag.putInt("marchSpeedBlocksPerDay", marchSpeedBlocksPerDay);
        tag.putInt("wildAiPolities", wildAiPolities);
        tag.putInt("maxGameDays", maxGameDays);
        tag.putInt("globalSpeed", globalSpeed);
        tag.putBoolean("godToolsEnabled", godToolsEnabled);
        tag.putInt("warPrepDays", warPrepDays);
        tag.putBoolean("aiCanDeclareWarOnPlayer", aiCanDeclareWarOnPlayer);
        if (autoDisasters != null) {
            tag.putBoolean(Field.AUTO_DISASTERS.key, autoDisasters);
        }
        tag.putString("defaultGameMode", defaultGameMode);
        tag.putString("godSharedActions", godSharedActions);
        return tag;
    }

    /** 从存档读回；坏值逐字段跳过，保留默认值。 */
    public void loadFrom(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        loadField(tag, Field.WORLD_SIZE, Long.toString(tag.getInt("worldSize")));
        loadField(tag, Field.WORLD_SEED, Long.toString(tag.getLong("worldSeed")));
        loadField(tag, Field.START_POPULATION, Integer.toString(tag.getInt("startPopulation")));
        loadField(tag, Field.SETTLE_MIN_DISTANCE, Integer.toString(tag.getInt("settleMinDistance")));
        loadField(tag, Field.MARCH_SPEED_BLOCKS_PER_DAY, Integer.toString(tag.getInt("marchSpeedBlocksPerDay")));
        loadField(tag, Field.WILD_AI_POLITIES, Integer.toString(tag.getInt("wildAiPolities")));
        loadField(tag, Field.MAX_GAME_DAYS, Integer.toString(tag.getInt("maxGameDays")));
        loadField(tag, Field.GLOBAL_SPEED, Integer.toString(tag.getInt("globalSpeed")));
        loadField(tag, Field.GOD_TOOLS_ENABLED, Boolean.toString(tag.getBoolean("godToolsEnabled")));
        loadField(tag, Field.WAR_PREP_DAYS, Integer.toString(tag.getInt("warPrepDays")));
        loadField(tag, Field.AI_CAN_DECLARE_WAR_ON_PLAYER,
                Boolean.toString(tag.getBoolean("aiCanDeclareWarOnPlayer")));
        autoDisasters = tag.contains(Field.AUTO_DISASTERS.key, Tag.TAG_BYTE)
                ? tag.getBoolean(Field.AUTO_DISASTERS.key) : null;
        loadField(tag, Field.DEFAULT_GAME_MODE, tag.getString("defaultGameMode"));
        loadField(tag, Field.GOD_SHARED_ACTIONS, tag.getString("godSharedActions"));
    }

    private void loadField(CompoundTag tag, Field field, String raw) {
        if (tag.contains(field.key)) {
            set(field, raw);
        }
    }

    private static Result rangeFail(String key, int min, int max, String raw) {
        return Result.fail(key + " 必须在 " + min + "~" + max + " 之间，收到 " + raw);
    }

    private static Boolean parseBoolean(String text) {
        if ("true".equalsIgnoreCase(text) || "on".equalsIgnoreCase(text) || "1".equals(text)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(text) || "off".equalsIgnoreCase(text) || "0".equals(text)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static void appendLine(StringBuilder builder, String label, Object value, String note) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(label).append('：').append(value).append("（").append(note).append("）");
    }
}
