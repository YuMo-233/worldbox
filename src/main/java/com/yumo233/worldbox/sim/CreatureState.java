package com.yumo233.worldbox.sim;

/**
 * 野兽状态机的五态（ADR 0024「行为与状态」）。
 *
 * <p><b>按 {@link #ordinal()} 落盘</b>，和 {@link ResidentDuty} 同一条规矩：只能往后追加，
 * 不许插队、不许改名、不许删——插一条会让老存档里的状态整体错位。</p>
 *
 * <p>死亡不是一个状态：野兽血到 0 就从野兽表里移除（ADR 0024 第 3 节），表里不存在
 * 「已经死了但还占着编号」的条目，所以这里没有 {@code DEAD}。</p>
 */
public enum CreatureState {
    /** 站着不动（刚生成 / 抽到歇着）。 */
    IDLE,
    /** 在附近游荡（羊的常态）。 */
    WANDER,
    /** 追猎：目标是另一头野兽（狼追羊）或某座城的居民。 */
    HUNT,
    /** 逃开：受伤到阈值时离开威胁方向。 */
    FLEE,
    /** 行军：强盗袭城专用，朝目标城走，不看任何别的候选。 */
    MARCH;

    /** 越界的序号落回 {@link #IDLE}，手改档不该炸整份存档。 */
    public static CreatureState fromOrdinal(int ordinal) {
        CreatureState[] values = values();
        return ordinal < 0 || ordinal >= values.length ? IDLE : values[ordinal];
    }
}
