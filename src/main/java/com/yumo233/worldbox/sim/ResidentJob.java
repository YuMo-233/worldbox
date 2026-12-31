package com.yumo233.worldbox.sim;

/** 民间分工独立于军籍，征召期间由军籍覆盖。 */
public enum ResidentJob {
    NONE, CHILD, HUNTER, FARMER, BUILDER, WOODCUTTER, MINER, COOK, MAGE, WARRIOR;

    private static final ResidentJob[] ALL = values();
    public static ResidentJob decode(int id) {
        return id >= 0 && id < ALL.length ? ALL[id] : NONE;
    }

    public static ResidentJob vocation(int id, int tier) {
        // 固定学徒顺序，城市升级只改变新开放的岗位，避免一次出生令全城换装。
        return switch (Math.floorMod(id - 1, 16)) {
            case 0, 6 -> HUNTER;
            case 2, 8, 14 -> BUILDER;
            case 3, 10 -> WOODCUTTER;
            case 4, 11 -> MINER;
            case 5, 13 -> tier >= 2 ? COOK : FARMER;
            case 7 -> tier >= 3 ? MAGE : HUNTER;
            default -> FARMER;
        };
    }
}
