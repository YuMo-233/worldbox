package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
/**
 * 联盟等级带来的结构化加成，{@link Alliance#allianceBonuses()} 的返回类型。
 *
 * <p>外交第一批只负责「算得出来、查得到」；外交第二批起，3/4/5 级加成已经真正接进
 * {@link SandboxSim#resolveBattle} 的战斗公式：3 级护甲乘守方 {@code defense}，4 级伤害乘攻方
 * {@code attack}，5 级单位等级按 {@link SimRules#ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS} 折算成攻守双方战力。
 * 顺序固定为「先算 jitter，再乘联盟加成」，没有联盟时 {@link #NONE} 乘 1.0，结果与接线前一位不差。</p>
 *
 * <p><b>本模拟无兵力上限与塔，这两项 N/A</b>：{@code maxWarriors} / {@code towerLimit} 只作为原版
 * 数据保留在结构里供指令展示，不参与本模拟的任何战斗或建城逻辑，也没有为它们硬造字段或接口。</p>
 *
 * <p>字段含义照抄原版 WorldBox 的联盟等级收益（见 {@code docs/reports/diplomacy-research.md} §3）：</p>
 * <ul>
 *   <li>1 级：{@code maxWarriors +5}（兵力上限 +5，本模拟 N/A）</li>
 *   <li>2 级：{@code towerLimit +1}（塔上限 +1，本模拟 N/A）</li>
 *   <li>3 级：{@code armorRatio 0.10}（护甲 +10%）</li>
 *   <li>4 级：{@code damageRatio 0.10}（伤害 +10%）</li>
 *   <li>5 级：{@code unitLevel +1}（单位等级 +1，折算为战力）</li>
 * </ul>
 *
 * @param maxWarriors  兵力上限加成（人，本模拟 N/A）
 * @param towerLimit   塔上限加成（座，本模拟 N/A）
 * @param armorRatio   护甲加成（比例，0.10 = +10%）
 * @param damageRatio  伤害加成（比例，0.10 = +10%）
 * @param unitLevel    单位等级加成（级）
 */
public record AllianceBonuses(int maxWarriors, int towerLimit, double armorRatio, double damageRatio, int unitLevel) {

    /** 没有联盟 / 等级非法时的空加成。 */
    public static final AllianceBonuses NONE = new AllianceBonuses(0, 0, 0.0d, 0.0d, 0);

    /**
     * 按联盟等级算加成。等级 &lt; 1 当没加成，&gt; 5 按 5 级封顶。
     */
    public static AllianceBonuses forLevel(int level) {
        if (level < 1) {
            return NONE;
        }
        int capped = Math.min(level, SimRules.ALLIANCE_MAX_LEVEL);
        return new AllianceBonuses(
                capped >= 1 ? SimRules.ALLIANCE_WARRIOR_BONUS_1 : 0,
                capped >= 2 ? SimRules.ALLIANCE_TOWER_BONUS_2 : 0,
                capped >= 3 ? SimRules.ALLIANCE_ARMOR_BONUS_3 : 0.0d,
                capped >= 4 ? SimRules.ALLIANCE_DAMAGE_BONUS_4 : 0.0d,
                capped >= 5 ? SimRules.ALLIANCE_UNIT_LEVEL_5 : 0);
    }

    /**
     * 攻方攻击力乘数：4 级伤害加成 × 5 级单位等级折算。
     * 没有联盟时 {@link #NONE} 返回 1.0。
     */
    public double attackMultiplier() {
        return (1.0d + damageRatio) * (1.0d + SimRules.ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS * unitLevel);
    }

    /**
     * 守方防御力乘数：3 级护甲加成 × 5 级单位等级折算。
     * 没有联盟时 {@link #NONE} 返回 1.0。
     */
    public double defenseMultiplier() {
        return (1.0d + armorRatio) * (1.0d + SimRules.ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS * unitLevel);
    }

    /**
     * 本级有没有<b>真正接进模拟</b>的加成：只有 3 级护甲 / 4 级伤害 / 5 级单位等级是真的；
     * 1 级兵力上限、2 级塔上限在本模拟没有对应物（没有兵力上限、没有塔实体），永远是 N/A。
     */
    public boolean hasImplementedEffect() {
        return armorRatio > 0.0d || damageRatio > 0.0d || unitLevel > 0;
    }

    /**
     * 一句话摘要，指令回执用。
     *
     * <p><b>N/A 的两条不许当成已生效的加成摆出来（item 209）</b>：1、2 级的收益只有
     * 兵力上限 / 塔上限，本模拟都没实现，所以到 3 级之前如实写「本作未实现」；3 / 4 / 5 级
     * 的写法跟接入战斗公式之前一字不差。</p>
     */
    public String describe() {
        if (!hasImplementedEffect()) {
            return "兵力上限+" + maxWarriors + " 塔上限+" + towerLimit + "（本作未实现）";
        }
        return "兵力上限+" + maxWarriors + " 塔上限+" + towerLimit
                + " 护甲+" + Math.round(armorRatio * 100) + "%"
                + " 伤害+" + Math.round(damageRatio * 100) + "%"
                + " 单位等级+" + unitLevel;
    }
}