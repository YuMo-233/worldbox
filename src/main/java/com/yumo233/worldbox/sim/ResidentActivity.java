package com.yumo233.worldbox.sim;

/** 居民实际正在执行的行动，供实体和沙盘快照共用。新增值追加在末尾。 */
public enum ResidentActivity {
    UNKNOWN, RESTING, WANDERING, GOING_HOME, SEEKING_WORK, SEEKING_FOOD, FLEEING, SLEEPING, FIGHTING,
    EATING, HUNTING, FARMING, BUILDING, WOODCUTTING, MINING, COOKING, CASTING, PLAYING, CARRYING, WORKING, FISHING;

    private static final ResidentActivity[] BY_CODE = values();
    private final String translationKey = "worldbox.resident.activity." + name().toLowerCase(java.util.Locale.ROOT);

    public String translationKey() { return translationKey; }

    public static ResidentActivity decode(int code) {
        return code >= 0 && code < BY_CODE.length ? BY_CODE[code] : UNKNOWN;
    }
}
