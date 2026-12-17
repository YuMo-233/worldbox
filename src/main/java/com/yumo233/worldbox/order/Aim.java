package com.yumo233.worldbox.order;

/**
 * 玩家这一句话附带的「手指指向」：拍照取景落到的一个格，或者圈出来的一块矩形。
 *
 * <p>纯数据 —— 不依赖面板层的 PhotoAim 类型（那是模型/UI 那边的类）。定位时它排第一优先级：
 * 玩家亲手拍 / 圈的地方比自己嘴上说的方位、比之前选中的更算数。</p>
 */
public sealed interface Aim permits Aim.None, Aim.Point, Aim.Box {

    /** 没拍照也没圈框。 */
    record None() implements Aim {}

    /** 拍照取景落到的那一格（世界 x, z）。 */
    record Point(int x, int z) implements Aim {}

    /** 圈出来的一块矩形（含边界）。 */
    record Box(int x0, int z0, int x1, int z1) implements Aim {
        public Box {
            if (x0 > x1) {
                int swap = x0;
                x0 = x1;
                x1 = swap;
            }
            if (z0 > z1) {
                int swap = z0;
                z0 = z1;
                z1 = swap;
            }
        }

        public boolean contains(int cx, int cz) {
            return cx >= x0 && cx <= x1 && cz >= z0 && cz <= z1;
        }
    }

    Aim NONE = new None();

    static Aim none() {
        return NONE;
    }

    static Aim point(int x, int z) {
        return new Point(x, z);
    }

    static Aim box(int x0, int z0, int x1, int z1) {
        return new Box(x0, z0, x1, z1);
    }

    static boolean present(Aim aim) {
        return aim != null && !(aim instanceof None);
    }
}
