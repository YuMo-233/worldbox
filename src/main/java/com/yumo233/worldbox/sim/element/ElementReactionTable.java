package com.yumo233.worldbox.sim.element;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 元素反应表（Item 694 bucket：649 元素反应表几乎为空）。
 *
 * <p>反应定义在无序元素对上；查表时把两个元素按 ordinal 归一化成 key，返回候选结果
 * （单结果或带权重的多种结果）。表是纯数据、无状态、确定性，单元测试直接断言。
 * 反应产出的新元素会在下一轮 {@link ElementField} 扫描里继续参与反应，从而支持连锁。</p>
 *
 * <p>方向语义：{@code react(from, to)} 返回的结果里 {@code self} 对应 {@code from} 这一格、
 * {@code neighbor} 对应 {@code to} 这一格；表内部对两个方向都给出一致结果。</p>
 */
public final class ElementReactionTable {

    private static final Map<Long, List<ElementReaction>> TABLE = new HashMap<>();

    private ElementReactionTable() {
    }

    private static long key(Element a, Element b) {
        int lo = Math.min(a.ordinal(), b.ordinal());
        int hi = Math.max(a.ordinal(), b.ordinal());
        return ((long) lo << 32) | (hi & 0xFFFFFFFFL);
    }

   private static void put(Element a, Element b, List<ElementReaction> outcomes) {
        // 统一把结果按 (小 ordinal, 大 ordinal) 存；查表时再按 from/to 方向摆正。
        if (a.ordinal() > b.ordinal()) {
            List<ElementReaction> swapped = outcomes.stream()
                    .map(o -> new ElementReaction(o.neighbor(), o.self(), o.weight()))
                    .toList();
            TABLE.put(key(a, b), swapped);
            return;
        }
        TABLE.put(key(a, b), outcomes);
    }

    static {
        // 火 + 水：火被浇灭，水留下（可能冒蒸汽）。
        put(Element.FIRE, Element.WATER, List.of(
                new ElementReaction(Element.STEAM, Element.WATER, 0.5d),
                ElementReaction.single(Element.NONE, Element.WATER)));
        // 岩浆 + 水：岩浆遇水成石，水汽化。
        put(Element.LAVA, Element.WATER, List.of(ElementReaction.single(Element.STONE, Element.STEAM)));
        // 火 + 冰：火灭，冰化成水。
        put(Element.FIRE, Element.ICE, List.of(ElementReaction.single(Element.NONE, Element.WATER)));
        // 岩浆 + 冰：岩浆成石，冰化成水。
        put(Element.LAVA, Element.ICE, List.of(ElementReaction.single(Element.STONE, Element.WATER)));
        // 火 + 植物/草：点燃，火蔓延。
        put(Element.FIRE, Element.PLANT, List.of(ElementReaction.single(Element.FIRE, Element.FIRE)));
        put(Element.FIRE, Element.GRASS, List.of(ElementReaction.single(Element.FIRE, Element.FIRE)));
        // 火 + 煤：煤可燃，烧起来（685：焦土接入反应）。
        put(Element.FIRE, Element.COAL, List.of(ElementReaction.single(Element.FIRE, Element.FIRE)));
        // 岩浆 + 植物/草：点燃植物，岩浆冷却成石。
        put(Element.LAVA, Element.PLANT, List.of(ElementReaction.single(Element.STONE, Element.FIRE)));
        put(Element.LAVA, Element.GRASS, List.of(ElementReaction.single(Element.STONE, Element.FIRE)));
        // 水 + 土：涝灾把地面泡成泥（559：涝灾要真的动方块/元素）。
        put(Element.WATER, Element.DIRT, List.of(ElementReaction.single(Element.MUD, Element.NONE)));
        // 水 + 草：草被泡但保持（生长交给植物系统）。
        put(Element.WATER, Element.GRASS, List.of(ElementReaction.single(Element.GRASS, Element.WATER)));
        // 毒 + 石：酸蚀石头成土。
        put(Element.ACID, Element.STONE, List.of(ElementReaction.single(Element.NONE, Element.DIRT)));
        // 毒 + 植物/草：腐蚀掉。
        put(Element.ACID, Element.PLANT, List.of(ElementReaction.clear()));
        put(Element.ACID, Element.GRASS, List.of(ElementReaction.clear()));
        // 毒 + 火：中和。
        put(Element.ACID, Element.FIRE, List.of(ElementReaction.clear()));
        // 毒 + 水：稀释成清水。
        put(Element.ACID, Element.WATER, List.of(ElementReaction.single(Element.WATER, Element.WATER)));
    }

    /**
     * 查 {@code from} 与 {@code to} 相邻时的候选反应。没有定义的反应返回空表（不反应）。
     * 结果里的 {@code self}/{@code neighbor} 已按 {@code from}/{@code to} 的方向摆好。
     */
    public static List<ElementReaction> react(Element from, Element to) {
        if (from == Element.NONE || to == Element.NONE) {
            return List.of();
        }
        List<ElementReaction> outcomes = TABLE.get(key(from, to));
        if (outcomes == null) {
            return List.of();
        }
        if (from.ordinal() <= to.ordinal()) {
            return outcomes;
        }
        // 方向反过来：交换 self/neighbor。
        return outcomes.stream()
                .map(o -> new ElementReaction(o.neighbor(), o.self(), o.weight()))
                .toList();
    }

    /** 是否定义了反应（调试地图 / 验收用）。 */
    public static boolean hasReaction(Element a, Element b) {
        return !react(a, b).isEmpty();
    }
}
