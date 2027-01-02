package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 外交第二批：联盟等级加成接进战斗的纯数据测试（G132 ~ G137）。
 *
 * <p>全部不碰 Minecraft：直接 {@code new SandboxSim} 造两国、各建一城，再把一支军队手动摆到
 * 守城格上触发一场仗。固定 seed / 天 / 格之后，jitter 固定，攻守数值可逐位钉住。</p>
 */
class AllianceBonusCombatTest {

    /** 固定场景：同一 seed、同一天、同一格，jitter 完全可复现。 */
    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    private static final int DEFENDER_X = 100;
    private static final int DEFENDER_Z = 100;
    private static final int ATTACKER_X = 20;
    private static final int ATTACKER_Z = 20;
    private static final int POP = 1000;
    private static final int STRENGTH = 100;

    // ---------------------------------------------------------------- G132/G133

    /** G132：守方联盟 3 级（护甲 +10%）→ 守方损失严格更少。 */
    @Test
    void alliance_armor_bonus_applied_to_defense() {
        Battle baseline = fight(SEED, 0, 0);
        Battle armored = fight(SEED, 3, 0);

        assertEquals(26, baseline.defenderLosses(), "无联盟守城基线损失应为 26");
        assertEquals(24, armored.defenderLosses(), "守方 3 级联盟护甲 +10% 后损失应降到 24");
        assertTrue(armored.defenderLosses() < baseline.defenderLosses(),
                "3 级护甲必须让守方损失严格更少：" + armored.defenderLosses() + " vs " + baseline.defenderLosses());
        assertFalse(armored.cityCaptured(), "这场仗攻方兵力不足以破城");
    }

    /** G133：攻方联盟 4 级（伤害 +10%）→ 守方损失严格更多。 */
    @Test
    void alliance_damage_bonus_applied_to_attack() {
        Battle baseline = fight(SEED, 0, 0);
        Battle damaged = fight(SEED, 0, 4);

        assertEquals(26, baseline.defenderLosses(), "无联盟守城基线损失应为 26");
        assertEquals(27, damaged.defenderLosses(), "攻方 4 级联盟伤害 +10% 后守方损失应升到 27");
        assertTrue(damaged.defenderLosses() > baseline.defenderLosses(),
                "4 级伤害必须让守方损失严格更多：" + damaged.defenderLosses() + " vs " + baseline.defenderLosses());
    }

    // ---------------------------------------------------------------- G134

    /** G134：双方都无联盟时，三个结果字段与无联盟倍率的守城公式逐位一致。 */
    @Test
    void alliance_bonus_absent_matches_baseline() {
        Battle battle = fight(SEED, 0, 0);

        assertEquals(STRENGTH, battle.attackerLosses(), "无联盟基线攻方全灭（100）");
        assertEquals(26, battle.defenderLosses(), "无联盟守城基线损失 26");
        assertFalse(battle.cityCaptured(), "无联盟守城基线没有破城");
        assertEquals(1.0d, AllianceBonuses.NONE.attackMultiplier(), 0.0d, "NONE 的攻方乘数必须正好 1.0");
        assertEquals(1.0d, AllianceBonuses.NONE.defenseMultiplier(), 0.0d, "NONE 的守方乘数必须正好 1.0");
    }

    // ---------------------------------------------------------------- G135

    /** G135：5 级单位等级折算攻守两侧都乘上，且乘的是 ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS。 */
    @Test
    void alliance_unit_level_bonus_scales_both_sides() {
        double unitBonus = SimRules.ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS;
        // 常量被改就红：这是 5 级「单位等级 +1」在本模拟里的折算比例
        assertEquals(0.10d, unitBonus, 0.0d, "ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS 必须是 0.10");

        AllianceBonuses five = AllianceBonuses.forLevel(5);
        AllianceBonuses four = AllianceBonuses.forLevel(4);
        AllianceBonuses three = AllianceBonuses.forLevel(3);

        // 5 级 = 4 级伤害 × 单位等级；5 级 = 3 级护甲 × 单位等级。
        // 比值就是单位等级那一份，攻守两侧都必须等于 1 + 常量。
        assertEquals(1.0d + unitBonus, five.attackMultiplier() / four.attackMultiplier(), 1e-12,
                "5 级攻方相对 4 级多出来的必须是单位等级折算");
        assertEquals(1.0d + unitBonus, five.defenseMultiplier() / three.defenseMultiplier(), 1e-12,
                "5 级守方相对 3 级多出来的必须是单位等级折算");

        Battle baseline = fight(SEED, 0, 0);
        Battle defenseFive = fight(SEED, 5, 0);
        Battle attackFive = fight(SEED, 0, 5);
        assertTrue(defenseFive.defenderLosses() < baseline.defenderLosses(),
                "守方 5 级（护甲 + 单位等级）应让守方损失更少");
        assertTrue(attackFive.defenderLosses() > baseline.defenderLosses(),
                "攻方 5 级（伤害 + 单位等级）应让守方损失更多");
    }

    // ---------------------------------------------------------------- G136

    /** G136：A 在 1 级联盟、B 在 4 级联盟，加成各按各自等级生效，不拿一个等级套两边。 */
    @Test
    void alliance_bonus_uses_members_own_level() {
        Battle baseline = fight(SEED, 0, 0);
        Battle perLevel = fight(SEED, 1, 4, POP, STRENGTH);
        Battle sameLevelBothSides = fight(SEED, 4, 4, POP, STRENGTH);
        Battle damageOnly = fight(SEED, 0, 4, POP, STRENGTH);

        // 守方 1 级没有护甲，攻方 4 级只有伤害 → 与「仅攻方 4 级」完全相同
        assertEquals(damageOnly.defenderLosses(), perLevel.defenderLosses(),
                "守方 1 级不应拿到 4 级护甲，结果应与仅攻方 4 级一致");
        assertTrue(perLevel.defenderLosses() > baseline.defenderLosses(),
                "攻方 4 级伤害必须让守方损失更多");
        // 如果代码把 攻方等级套守方（两边都按 4 级），伤害与护甲互相抵消，会回到基线
        assertTrue(perLevel.defenderLosses() != sameLevelBothSides.defenderLosses(),
                "两边同 4 级（1.1 攻 × 1.1 守）与各自等级的结果必须不同，证明不是同一个等级套两边");
    }

    // ---------------------------------------------------------------- G137

    /** G137：不在联盟里的王国 allianceOf 返回 null → NONE，战斗不 NPE。 */
    @Test
    void alliance_bonus_without_alliance_is_none_without_npe() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        sim.foundCityForce(defender, DEFENDER_X, DEFENDER_Z, POP, "守城");
        sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, POP, "攻方城");

        assertNull(sim.diplomacy().allianceOf(defender), "不在联盟里的王国 allianceOf 必须返回 null");
        assertNull(sim.diplomacy().allianceOf(attacker), "不在联盟里的王国 allianceOf 必须返回 null");

        // 双方都没联盟 / 只有攻方有联盟，两种路径都不许 NPE
        assertDoesNotThrow(() -> fight(SEED, 0, 0), "双方无联盟时战斗不许 NPE");
        assertDoesNotThrow(() -> fight(SEED, 0, 4), "守方无联盟、攻方有联盟时战斗不许 NPE");
    }

    // ---------------------------------------------------------------- 场景

    /** 同一场仗：守方联盟等级 defLevel、攻方联盟等级 atkLevel（0 = 不在联盟）。 */
    private static Battle fight(long seed, int defLevel, int atkLevel) {
        return fight(seed, defLevel, atkLevel, POP, STRENGTH);
    }

    private static Battle fight(long seed, int defLevel, int atkLevel, int pop, int strength) {
        SandboxSim sim = new SandboxSim(seed, SIZE);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        int defenderCity = sim.foundCityForce(defender, DEFENDER_X, DEFENDER_Z, pop, "守城");
        int attackerCity = sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, pop, "攻方城");
        // 守城档有 120 名守军，城防 ×1.15。第 1 天固定扰动约为攻 0.93757、守 0.91539，
        // 守方损失 round(120 × 攻力 / (攻力 + 守力) × 0.5)，无盟、护甲与伤害依次为 26、24、27。
        sim.setCityPolicy(defenderCity, CityPolicy.DEFEND);

        if (defLevel > 0) {
            joinAlliance(sim, defender, "守盟", 0xFF00FF00, defLevel);
        }
        if (atkLevel > 0) {
            joinAlliance(sim, attacker, "攻盟", 0xFF0000AA, atkLevel);
        }

        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, strength);
        Army army = sim.army(armyId);
        army.x = DEFENDER_X;
        army.z = DEFENDER_Z;
        army.targetCityId = defenderCity;
        army.marching = true;

        sim.tick();
        List<Battle> battles = sim.drainBattles();
        assertEquals(1, battles.size(), "这一 tick 只该发生一场战斗，实际 " + battles.size());
        return battles.get(0);
    }

    /** 让 polity 通过正规外交流程加入一个新联盟，然后把联盟等级直接调到目标值。 */
    private static void joinAlliance(SandboxSim sim, int polityId, String allyName, int allyColor, int level) {
        int ally = sim.foundPolity(allyName, allyColor);
        sim.polity(ally).renown = SimRules.ALLIANCE_RENOWN_MIN;
        DiplomacyOffice.Result sent = sim.diplomacy().send(sim, ally, polityId, MailType.ALLIANCE, "");
        assertTrue(sent.ok(), "联盟请求应发出成功：" + sent.message());
        DiplomacyOffice.Result accepted = sim.diplomacy().respond(
                sim, sent.mail().id, polityId, MailStatus.ACCEPTED, null);
        assertTrue(accepted.ok(), "联盟请求应接受成功：" + accepted.message());
        Alliance alliance = sim.diplomacy().allianceOf(polityId);
        assertTrue(alliance != null && alliance.has(polityId), "接受后 polity 应在新联盟里");
        alliance.level = level;
    }
}
