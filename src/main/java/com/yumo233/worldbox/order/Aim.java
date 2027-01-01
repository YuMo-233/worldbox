package com.yumo233.worldbox.order;

/**
 * 玩家这一句话附带的「手指指向」：拍照取景落到的一个格。
 *
 * <p>纯数据，不依赖面板层的 PhotoAim 类型。定位时，拍下的格子优先于当前选中和文字。</p>
 */
public sealed interface Aim permits Aim.None, Aim.Point {

    /** 没有拍照指向。 */
    record None() implements Aim {}

    /** 拍照取景落到的那一格（世界 x, z）。 */
    record Point(int x, int z) implements Aim {}

    Aim NONE = new None();

    static Aim none() {
        return NONE;
    }

    static Aim point(int x, int z) {
        return new Point(x, z);
    }
}
