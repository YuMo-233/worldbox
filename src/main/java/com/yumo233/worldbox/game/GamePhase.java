package com.yumo233.worldbox.game;

/** 对局四阶段。服务端是唯一真相，客户端只读。 */
public enum GamePhase {
    IDLE("没有进行中的局"),
    PLACING("选点中"),
    RUNNING("进行中"),
    ENDED("已结束");

    private final String label;

    GamePhase(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 时间是否必须暂停。 */
    public boolean pausesTime() {
        return this == PLACING || this == ENDED;
    }

    /** 地图两项（worldSize / worldSeed）是否锁死。 */
    public boolean mapLocked() {
        return this != IDLE;
    }

    public String describe() {
        return name() + "（" + label + "）";
    }
}
