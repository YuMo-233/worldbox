package com.yumo233.worldbox.god;

import java.util.Locale;

/**
 * 元素画笔能选的元素（Item 684：上帝面板补元素画笔入口）。
 *
 * <p>本类只存<b>协议值 + 中文名</b>，不引用任何 {@code net.minecraft} 类型（跟 {@link GodActionKind} /
 * {@link GodAccess} 一样的用意：单测源集里没有 MC 也能直接跑）。元素落到世界上用哪个方块状态，
 * 由 {@link ElementService} 收口，这里不重复一份。</p>
 *
 * <p>{@code id} 是面板元素行与动作包协议里用的值，上线后不许改。
 * 缺元素 / 认不出的包值一律由 {@link #requested(String)} 回落到 {@link #DEFAULT}。</p>
 */
public enum ElementKind {
    /** 水。 */
    WATER("water", "水"),
    /** 岩浆。 */
    LAVA("lava", "岩浆"),
    /** 沙。 */
    SAND("sand", "沙"),
    /** 冰。 */
    ICE("ice", "冰"),
    /** 毒。原版没有毒药方块，落世界时由 {@link ElementService} 用替代方块映射，见那里。 */
    POISON("poison", "毒");

    /**
     * 没指定元素时的默认档：画水（跟 WorldBox 里最常点的第一个元素一致）。
     *
     * <p>Java 枚举不支持别名常量，所以这是普通静态字段：它<b>不</b>出现在 {@link #values()} 里，
     * 面板的元素行、命中框、动作包的回落判定都只认真正的五个元素。</p>
     */
    public static final ElementKind DEFAULT = WATER;

    private final String id;
    private final String label;

    ElementKind(String id, String label) {
        this.id = id;
        this.label = label;
    }

    /** 协议值（上线后不许改）。 */
    public String id() {
        return id;
    }

    /** 中文名（回话 / 日志里用的）。 */
    public String label() {
        return label;
    }

    /** 协议值 → 枚举；空 / 认不出返回 {@code null}（调用方自己决定回落）。 */
    public static ElementKind fromId(String id) {
        if (id == null) {
            return null;
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        for (ElementKind kind : values()) {
            if (kind.id.equals(normalized)) {
                return kind;
            }
        }
        return null;
    }

    /** 动作包值 → 一定有一个可用元素：缺失 / 认不出一律回落到 {@link #DEFAULT}。 */
    public static ElementKind requested(String id) {
        ElementKind kind = fromId(id);
        return kind == null ? DEFAULT : kind;
    }
}
