package com.yumo233.worldbox.build;

/**
 * 城池重规划的轮转游标（纯逻辑，不碰 Minecraft，可以单测）。
 *
 * <p>建造器每 tick 只重规划少数几座城（时间预算是硬上限，见 {@code CityBuilder} 的类注释）。
 * 早先版本每 tick 都从第 0 座城开始数、排到预算用完就停：城一旦多于预算，末尾那几座城
 * 永远轮不上，永远拿不到 plan，城里一格方块都不铺（M6 三国开局第三座城就是这么空着的）。
 * 这里改成从持久游标处绕圈取一批，游标推进到「本 tick 没看过的第一座」。</p>
 */
public final class ReplanRotation {

    private ReplanRotation() {
    }

    /**
     * 本 tick 按轮转游标该看哪几座城：从 {@code cursor} 起绕一圈取 {@code budget} 个下标。
     *
     * @param cursor 上次停下的位置（负数/越界都按模归位）
     * @param total  城数
     * @param budget 本 tick 最多看几座
     * @return 按下标顺序要看的城；城数或预算为 0 时返回空数组
     */
    public static int[] window(int cursor, int total, int budget) {
        if (total <= 0 || budget <= 0) {
            return new int[0];
        }
        int start = Math.floorMod(cursor, total);
        int count = Math.min(budget, total);
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = (start + i) % total;
        }
        return out;
    }

    /**
     * 游标推进：本 tick 看了 {@code considered} 座城，下一 tick 从下一座接着看。
     *
     * <p>城数变化（新立城、城被毁）时按模归位，不用额外校正。</p>
     */
    public static int advance(int cursor, int total, int considered) {
        if (total <= 0) {
            return 0;
        }
        return Math.floorMod(Math.floorMod(cursor, total) + Math.max(0, considered), total);
    }
}
