package com.yumo233.worldbox.sim;

/** 城市优先投入余粮的方向，与征兵、扩张、守城独立。 */
public enum DevelopmentFocus {
    BALANCED("均衡", "按通常速度发展"),
    RESEARCH("科技", "有余粮时投入研究，加快科技积累"),
    POPULATION("人口", "有余粮且未到承载上限时添补新居民口粮");

    private final String displayName;
    private final String effect;

    DevelopmentFocus(String displayName, String effect) {
        this.displayName = displayName;
        this.effect = effect;
    }

    public String displayName() {
        return displayName;
    }

    public String effect() {
        return effect;
    }
}
