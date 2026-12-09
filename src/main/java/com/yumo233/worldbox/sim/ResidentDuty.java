package com.yumo233.worldbox.sim;

/**
 * 居民职业（ADR 0018）。
 *
 * <p>A1 只会产生 {@link #CITIZEN}：这一期先把字段和枚举留好，士兵 / 国王 / 首领是 A3 的事。
 * 枚举值按 ordinal 落盘，所以 <b>只能在末尾追加，不能插队、不能改名</b> —— 改顺序会让老档里的
 * 职业整体错位。</p>
 */
public enum ResidentDuty {
    /** 普通居民。A1 的唯一取值。 */
    CITIZEN,
    /** 士兵。A3 招募后才会出现，A1 不产生。 */
    SOLDIER,
    /** 国王。A3 每个王国一个，A1 不产生。 */
    KING,
    /** 首领 / 军官。A3 才会出现，A1 不产生。 */
    LEADER;

    /** 这个职业挂不挂头顶名牌：只有国王 / 首领挂，普通居民和士兵一个字都不挂。 */
    public boolean isNameplateWorthy() {
        return this == KING || this == LEADER;
    }

    /** 按 ordinal 取，越界（手改档）落回 {@link #CITIZEN}，别让整份存档炸掉。 */
    public static ResidentDuty fromOrdinal(int ordinal) {
        ResidentDuty[] values = values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : CITIZEN;
    }
}
