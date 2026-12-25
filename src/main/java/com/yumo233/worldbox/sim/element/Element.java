package com.yumo233.worldbox.sim.element;

/**
 * 元素类型（Item 694 bucket：元素反应表）。
 *
 * <p>这是模拟层唯一用的元素词汇，3D 方块层只认这些稳定 id。新增元素必须追加在末尾，
 * 不插在中间，因为快照与日志都按 id 记。</p>
 */
public enum Element {
    /** 无元素（空白）。 */
    NONE("none", "无"),
    /** 火。 */
    FIRE("fire", "火"),
    /** 水。 */
    WATER("water", "水"),
    /** 岩浆。 */
    LAVA("lava", "岩浆"),
    /** 冰。 */
    ICE("ice", "冰"),
    /** 沙。 */
    SAND("sand", "沙"),
    /** 草。 */
    GRASS("grass", "草"),
    /** 土。 */
    DIRT("dirt", "土"),
    /** 石头。 */
    STONE("stone", "石"),
    /** 煤块（火的余烬产物）。 */
    COAL("coal", "煤"),
    /** 植物/树苗。 */
    PLANT("plant", "植物"),
    /** 毒。 */
    ACID("acid", "毒"),
    /** 灰烬。 */
    ASH("ash", "灰"),
    /** 蒸汽。 */
    STEAM("steam", "蒸汽"),
    /** 泥（水 + 土）。 */
    MUD("mud", "泥");

    private final String id;
    private final String label;

    Element(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() { return this.id; }

    public String label() { return this.label; }

    /** 是否为可燃物（火遇它会被点燃 / 被消耗）。 */
    public boolean combustible() {
        return this == PLANT || this == GRASS || this == COAL;
    }

    /** 是否为流体（会流动/扩散）。 */
    public boolean fluid() {
        return this == WATER || this == LAVA;
    }

    /** 是否为实体元素（火、岩浆、毒，会随反应变化）。 */
    public boolean active() {
        return this == FIRE || this == LAVA || this == ACID || this == STEAM;
    }

    /** 认 id，认不出返回 {@link #NONE}。 */
    public static Element fromId(String id) {
        if (id == null) {
            return NONE;
        }
        for (Element e : values()) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return NONE;
    }
}
