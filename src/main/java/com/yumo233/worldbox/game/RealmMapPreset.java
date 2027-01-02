package com.yumo233.worldbox.game;

import java.util.Arrays;
import java.util.Optional;

/** 正式新局的可选地图，同一标识绑定预览和服务端生成参数。 */
public enum RealmMapPreset {
    RIVER_LAKES("river_lakes", -3494143369340598645L, 1024);

    public static final int MIN_AI_NEIGHBORS = 0;
    public static final int MAX_AI_NEIGHBORS = 8;
    public static final int DEFAULT_AI_NEIGHBORS = 1;

    private final String id;
    private final long seed;
    private final int size;

    RealmMapPreset(String id, long seed, int size) {
        this.id = id;
        this.seed = seed;
        this.size = size;
    }

    public String id() { return id; }
    public long seed() { return seed; }
    public int size() { return size; }

    public static Optional<RealmMapPreset> find(String id) {
        return Arrays.stream(values()).filter(preset -> preset.id.equals(id)).findFirst();
    }

    public static boolean validAiNeighbors(int count) {
        return count >= MIN_AI_NEIGHBORS && count <= MAX_AI_NEIGHBORS;
    }
}
