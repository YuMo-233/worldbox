package com.yumo233.worldbox.god;

/**
 * 上帝工具的六种灾害（工单 B）：<b>火 / 瘟疫 / 地震 / 旱灾 / 涝灾 / 虫灾</b>。
 *
 * <p>服务端权威：六种都由 {@link DisasterService} 自己推进，AI 工具够不着。</p>
 */
public enum DisasterKind {

    /** 火：烧木头 /  planks / 树叶 / 羊毛，也会在地表蔓延，有格子上限与每 tick 预算。 */
    FIRE("fire", "火"),
    /** 瘟疫：城内按密度传播，感染有上限，死亡走既有居民死亡入口。 */
    PLAGUE("plague", "瘟疫"),
    /** 地震：抬压地形（<b>允许</b>进城，不削平城），震落后重算建筑层。 */
    QUAKE("quake", "地震"),

    /** 旱灾（Item 493）：粮库受损、按旱死率收人，可随季节 / 概率自动来。 */
    DROUGHT("drought", "旱灾"),

    /** 涝灾（Item 493）：冲毁城墙、按涝死率收人，可随季节 / 概率自动来。 */
    FLOOD("flood", "涝灾"),

    /** 虫灾（Item 493）：撒一批蝗虫、按虫灾死率收人，可随季节 / 概率自动来。 */
    SWARM("swarm", "虫灾");

    private final String id;
    private final String label;

    DisasterKind(String id, String label) {
        this.id = id;
        this.label = label;
    }

    /** 命令 / 日志里用的字面量（小写）。 */
    public String id() {
        return this.id;
    }

    /** 回话里用的人类名。 */
    public String label() {
        return this.label;
    }

    /**
     * 按命令字面量找：{@code fire} / {@code plague} / {@code quake}（大小写不敏感），没匹配返回 null。
     */
    public static DisasterKind parse(String text) {
        if (text == null) {
            return null;
        }
        for (DisasterKind kind : values()) {
            if (kind.id.equalsIgnoreCase(text)) {
                return kind;
            }
        }
        return null;
    }
}
