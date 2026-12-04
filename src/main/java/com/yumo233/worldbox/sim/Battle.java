package com.yumo233.worldbox.sim;

/**
 * 一场战斗的结算结果，队列在 {@link SimControl#drainBattles()} 里，取走即清。
 * 契约 §「Battle」定稿。M3/M4 用它放特效、弹出战报。
 *
 * @param attackerPolityId 攻方王国
 * @param defenderPolityId 守方王国
 * @param x                战斗发生格坐标（城池中心）
 * @param z                同上
 * @param attackerLosses   攻方损失兵力
 * @param defenderLosses   守方损失兵力
 * @param cityCaptured     守方全灭且攻方还有兵 → 城易主
 */
public record Battle(int attackerPolityId, int defenderPolityId, int x, int z,
                     int attackerLosses, int defenderLosses, boolean cityCaptured) {

    /** 一行文字描述，给调试指令与日志用。 */
    public String describe() {
        return "战斗 国" + attackerPolityId + " 打 国" + defenderPolityId
                + " @" + x + "," + z
                + " 攻损" + attackerLosses
                + " 守损" + defenderLosses
                + (cityCaptured ? " 城破" : " 城守住");
    }
}
