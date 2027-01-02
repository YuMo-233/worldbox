package com.yumo233.worldbox.net;

/** 采集勘察回执中的资源编号，与显示文案独立。 */
public enum GatherResource {
    WOOD(1, "wood"),
    ORE(2, "ore"),
    STONE(3, "stone"),
    FOOD(4, "food"),
    FISH(5, "fish");

    private final int id;
    private final String key;

    GatherResource(int id, String key) {
        this.id = id;
        this.key = key;
    }

    public int id() { return id; }

    public String previewOption() { return "preview:" + key; }

    public String startOption() { return "start:" + key; }

    public static GatherResource fromId(int id) {
        for (GatherResource resource : values()) if (resource.id == id) return resource;
        return null;
    }
}
