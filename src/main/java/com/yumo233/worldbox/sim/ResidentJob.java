package com.yumo233.worldbox.sim;

/** 民间分工独立于军籍，征召期间由军籍覆盖。 */
public enum ResidentJob {
    NONE, CHILD, HUNTER, FARMER, BUILDER, WOODCUTTER, MINER, COOK, MAGE, WARRIOR;

    private static final ResidentJob[] ALL = values();
    public static ResidentJob decode(int id) {
        return id >= 0 && id < ALL.length ? ALL[id] : NONE;
    }

    public boolean canTrainAt(int tier) {
        return switch (this) {
            case HUNTER, FARMER, BUILDER, WOODCUTTER, MINER -> true;
            case COOK -> tier >= 2;
            case MAGE -> tier >= 3;
            case NONE, CHILD, WARRIOR -> false;
        };
    }

    public static ResidentJob vocation(int id, int tier) {
        // 没有师承时按身份分配民间职业，城市升级只开放原有顺序里的高级岗位。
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
