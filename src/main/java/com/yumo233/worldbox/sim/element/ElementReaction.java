package com.yumo233.worldbox.sim.element;

/**
 * 一次元素反应的结果（Item 694：元素反应表）。
 *
 * <p>反应定义在「无序元素对」上：给定两个相邻格子的元素，查表得到若干可能的结果，
 * 每个结果说明两个格子反应后各自变成什么，以及该结果出现的确定性权重（多结果时用于抽签）。</p>
 *
 * @param self     反应后「发起格」的元素。
 * @param neighbor 反应后「相邻格」的元素。
 * @param weight   该结果在多种可能结果中的确定性权重（单结果时用 {@link #single}）。
 */
public record ElementReaction(Element self, Element neighbor, double weight) {

    /** 单结果、必然发生的反应。 */
    public static ElementReaction single(Element self, Element neighbor) {
        return new ElementReaction(self, neighbor, 1.0d);
    }

    /** 两个格子都清空（互相抵消，例如火与冰化掉双方）。 */
    public static ElementReaction clear() {
        return new ElementReaction(Element.NONE, Element.NONE, 1.0d);
    }
}
