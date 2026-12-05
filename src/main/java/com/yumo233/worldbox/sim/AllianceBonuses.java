package com.yumo233.worldbox.sim;

/**
 * 联盟等级带来的结构化加成，{@link Alliance#allianceBonuses()} 的返回类型。
 *
 * <p>本批（外交第一批）只负责「算得出来、查得到」，真正把这些数接到战斗 / 建塔 / 单位成长里
 * 是下一批的事 —— 所以这里只摆数据，不引用任何模拟状态。</p>
 *
 * <p>字段含义照抄原版 WorldBox 的联盟等级收益（见 {@code docs/reports/worldbox-diplomacy-research.md} §3）：</p>
 * <ul>
 *   <li>1 级：{@code maxWarriors +5}（兵力上限 +5）</li>
 *   <li>2 级：{@code towerLimit +1}（塔上限 +1）</li>
 *   <li>3 级：{@code armorRatio 0.10}（护甲 +10%）</li>
 *   <li>4 级：{@code damageRatio 0.10}（伤害 +10%）</li>
 *   <li>5 级：{@code unitLevel +1}（单位等级 +1）</li>
 * </ul>
 *
 * @param maxWarriors  兵力上限加成（人）
 * @param towerLimit   塔上限加成（座）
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

    /** 一句话摘要，指令回执用。 */
    public String describe() {
        return "兵力上限+" + maxWarriors + " 塔上限+" + towerLimit
                + " 护甲+" + Math.round(armorRatio * 100) + "%"
                + " 伤害+" + Math.round(damageRatio * 100) + "%"
                + " 单位等级+" + unitLevel;
    }
}