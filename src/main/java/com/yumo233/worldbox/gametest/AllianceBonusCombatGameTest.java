package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 外交第二批：联盟等级加成接进战斗的 GameTest。
 *
 * <p>六个用例一一对应工单 G132~G137，另加一条 describe 回执。每个用例独占一个 batch。</p>
 *
 * <p>战斗本身是纯 sim 逻辑，这里直接 {@code SimHost.detachedSandbox} 造一场定死的仗，不必依赖世界状态，
 * 但沿用本包 {@code freshGame} / {@code cleanup} 保持与兄弟用例一致的纪律。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class AllianceBonusCombatGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 固定 seed / 天 / 格，jitter 完全可复现。 */
    private static final long SEED = 20261206L;
    private static final int DEFENDER_X = 100;
    private static final int DEFENDER_Z = 100;
    private static final int ATTACKER_X = 20;
    private static final int ATTACKER_Z = 20;
    private static final int POP = 1000;
    private static final int STRENGTH = 100;

    // ------------------------------------------------------------ G132

    /** G132：守方联盟 3 级（护甲 +10%）→ 守方损失严格更少。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g132")
    public static void alliance_armor_bonus_applied_to_defense(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Battle baseline = fight(SEED, 0, 0);
        Battle armored = fight(SEED, 3, 0);

        check(baseline.defenderLosses() == 26, "无联盟守城基线损失应为 26，实际 " + baseline.defenderLosses());
        check(armored.defenderLosses() == 24, "守方 3 级护甲后损失应降到 24，实际 " + armored.defenderLosses());
        check(armored.defenderLosses() < baseline.defenderLosses(),
                "3 级护甲必须让守方损失严格更少：" + armored.defenderLosses() + " vs " + baseline.defenderLosses());
        check(!armored.cityCaptured(), "这场仗攻方兵力不足以破城");

        done(helper, "alliance_armor_bonus_applied_to_defense");
    }

    // ------------------------------------------------------------ G133

    /** G133：攻方联盟 4 级（伤害 +10%）→ 守方损失严格更多。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g133")
    public static void alliance_damage_bonus_applied_to_attack(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Battle baseline = fight(SEED, 0, 0);
        Battle damaged = fight(SEED, 0, 4);

        check(baseline.defenderLosses() == 26, "无联盟守城基线损失应为 26，实际 " + baseline.defenderLosses());
        check(damaged.defenderLosses() == 27, "攻方 4 级伤害后守方损失应升到 27，实际 " + damaged.defenderLosses());
        check(damaged.defenderLosses() > baseline.defenderLosses(),
                "4 级伤害必须让守方损失严格更多：" + damaged.defenderLosses() + " vs " + baseline.defenderLosses());

        done(helper, "alliance_damage_bonus_applied_to_attack");
    }

    // ------------------------------------------------------------ G134

    /** G134：双方都无联盟时，Battle 三字段与无联盟倍率的守城公式逐位一致。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g134")
    public static void alliance_bonus_absent_matches_baseline(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Battle battle = fight(SEED, 0, 0);

        check(battle.attackerLosses() == STRENGTH, "无联盟守城基线攻方全灭（100），实际 " + battle.attackerLosses());
        check(battle.defenderLosses() == 26, "无联盟守城基线损失 26，实际 " + battle.defenderLosses());
        check(!battle.cityCaptured(), "无联盟守城基线没有破城");
        check(AllianceBonuses.NONE.attackMultiplier() == 1.0d, "NONE 的攻方乘数必须正好 1.0");
        check(AllianceBonuses.NONE.defenseMultiplier() == 1.0d, "NONE 的守方乘数必须正好 1.0");

        done(helper, "alliance_bonus_absent_matches_baseline");
    }

    // ------------------------------------------------------------ G135

    /** G135：5 级单位等级折算攻守两侧都乘上，且乘的是 ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g135")
    public static void alliance_unit_level_bonus_scales_both_sides(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        double unitBonus = SimRules.ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS;
        // 常量被改就红：5 级「单位等级 +1」在本模拟里的折算比例
        check(unitBonus == 0.10d, "ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS 必须是 0.10，实际 " + unitBonus);

        AllianceBonuses five = AllianceBonuses.forLevel(5);
        AllianceBonuses four = AllianceBonuses.forLevel(4);
        AllianceBonuses three = AllianceBonuses.forLevel(3);

        // 5 级 = 4 级伤害 × 单位等级；5 级 = 3 级护甲 × 单位等级。
        // 比值就是单位等级那一份，攻守两侧都必须等于 1 + 常量。
        check(Math.abs(five.attackMultiplier() / four.attackMultiplier() - (1.0d + unitBonus)) < 1e-12,
                "5 级攻方相对 4 级多出来的必须是单位等级折算");
        check(Math.abs(five.defenseMultiplier() / three.defenseMultiplier() - (1.0d + unitBonus)) < 1e-12,
                "5 级守方相对 3 级多出来的必须是单位等级折算");

        Battle baseline = fight(SEED, 0, 0);
        Battle defenseFive = fight(SEED, 5, 0);
        Battle attackFive = fight(SEED, 0, 5);
        check(defenseFive.defenderLosses() < baseline.defenderLosses(),
                "守方 5 级（护甲 + 单位等级）应让守方损失更少");
        check(attackFive.defenderLosses() > baseline.defenderLosses(),
                "攻方 5 级（伤害 + 单位等级）应让守方损失更多");

        done(helper, "alliance_unit_level_bonus_scales_both_sides");
    }

    // ------------------------------------------------------------ G136

    /** G136：A 在 1 级联盟、B 在 4 级联盟，加成各按各自等级生效，不拿同一个等级套两边。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g136")
    public static void alliance_bonus_uses_members_own_level(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Battle baseline = fight(SEED, 0, 0);
        Battle perLevel = fight(SEED, 1, 4, POP, STRENGTH);
        Battle sameLevelBothSides = fight(SEED, 4, 4, POP, STRENGTH);
        Battle damageOnly = fight(SEED, 0, 4, POP, STRENGTH);

        // 守方 1 级没有护甲，攻方 4 级只有伤害 → 与「仅攻方 4 级」完全相同
        check(perLevel.defenderLosses() == damageOnly.defenderLosses(),
                "守方 1 级不应拿到 4 级护甲，结果应与仅攻方 4 级一致："
                        + perLevel.defenderLosses() + " vs " + damageOnly.defenderLosses());
        check(perLevel.defenderLosses() > baseline.defenderLosses(),
                "攻方 4 级伤害必须让守方损失更多");
        // 如果代码把攻方等级套守方（两边都按 4 级），伤害与护甲互相抵消，会回到基线
        check(perLevel.defenderLosses() != sameLevelBothSides.defenderLosses(),
                "两边同 4 级（1.1 攻 × 1.1 守）与各自等级的结果必须不同，证明不是同一个等级套两边："
                        + perLevel.defenderLosses() + " vs " + sameLevelBothSides.defenderLosses());

        done(helper, "alliance_bonus_uses_members_own_level");
    }

    // ------------------------------------------------------------ G137

    /** G137：不在联盟里的王国 allianceOf 返回 null → NONE，战斗不 NPE。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g137")
    public static void alliance_bonus_without_alliance_is_none(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SimControl sim = SimHost.detachedSandbox(SEED, 256);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        sim.foundCityForce(defender, DEFENDER_X, DEFENDER_Z, POP, "守城");
        sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, POP, "攻方城");

        check(sim.diplomacy().allianceOf(defender) == null,
                "不在联盟里的王国 allianceOf 必须返回 null，实际 " + sim.diplomacy().allianceOf(defender));
        check(sim.diplomacy().allianceOf(attacker) == null,
                "不在联盟里的王国 allianceOf 必须返回 null，实际 " + sim.diplomacy().allianceOf(attacker));

        // 双方都没联盟 / 只有攻方有联盟，两种路径都不许 NPE
        check(fight(SEED, 0, 0) != null, "双方无联盟时战斗不许 NPE");
        check(fight(SEED, 0, 4) != null, "守方无联盟、攻方有联盟时战斗不许 NPE");

        done(helper, "alliance_bonus_without_alliance_is_none");
    }

    // ------------------------------------------------------------ 回执

    /** 回执：联盟列表里带上 allianceBonuses().describe()，5 级五条都在。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g137b")
    public static void alliance_bonus_describe_in_alliance_list(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN;
        sim.polity(b).renown = SimRules.ALLIANCE_RENOWN_MIN;
        var sent = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "");
        check(sent.ok(), "联盟请求没发出去：" + sent.message());
        var accepted = sim.diplomacy().respond(
                sim, sent.mail().id, b, MailStatus.ACCEPTED, null);
        check(accepted.ok(), "联盟请求没接受：" + accepted.message());
        Alliance alliance = sim.diplomacy().allianceOf(a);
        check(alliance != null && alliance.has(a) && alliance.has(b), "甲乙应在新联盟里");
        alliance.level = 5;

        String described = alliance.allianceBonuses().describe();
        for (String part : new String[]{"兵力上限+5", "塔上限+1", "护甲+10%", "伤害+10%", "单位等级+1"}) {
            check(described.contains(part), "describe() 缺 " + part + "，实际 " + described);
        }

        FakeSource op = fakeSource(server, sandbox, 4, false);
        String out = run(server, op, "worldbox diplo alliance list");
        check(out.contains(described), "联盟列表回执没带 describe()，实际：" + out);

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "alliance_bonus_describe_in_alliance_list");
    }

    // ------------------------------------------------------------ 场景

    /** 同一场仗：守方联盟等级 defLevel、攻方联盟等级 atkLevel（0 = 不在联盟）。 */
    private static Battle fight(long seed, int defLevel, int atkLevel) {
        return fight(seed, defLevel, atkLevel, POP, STRENGTH);
    }

    private static Battle fight(long seed, int defLevel, int atkLevel, int pop, int strength) {
        SimControl sim = SimHost.detachedSandbox(seed, 256);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        int defenderCity = sim.foundCityForce(defender, DEFENDER_X, DEFENDER_Z, pop, "守城");
        int attackerCity = sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, pop, "攻方城");
        // 与单测的固定守城场景一致：120 名守军，城防 ×1.15。
        sim.setCityPolicy(defenderCity, CityPolicy.DEFEND);

        if (defLevel > 0) {
            joinAlliance(sim, defender, "守盟", 0xFF00FF00, defLevel);
        }
        if (atkLevel > 0) {
            joinAlliance(sim, attacker, "攻盟", 0xFF0000AA, atkLevel);
        }

        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, strength);
        var army = sim.army(armyId);
        army.x = DEFENDER_X;
        army.z = DEFENDER_Z;
        army.targetCityId = defenderCity;
        army.marching = true;

        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        return battles.get(0);
    }

    /** 让 polity 通过正规外交流程加入一个新联盟，然后把联盟等级直接调到目标值。 */
    private static void joinAlliance(SimControl sim, int polityId, String allyName, int allyColor, int level) {
        int ally = sim.foundPolity(allyName, allyColor);
        sim.polity(ally).renown = SimRules.ALLIANCE_RENOWN_MIN;
        var sent = sim.diplomacy().send(sim, ally, polityId, MailType.ALLIANCE, "");
        check(sent.ok(), "联盟请求应发出成功：" + sent.message());
        var accepted = sim.diplomacy().respond(
                sim, sent.mail().id, polityId, MailStatus.ACCEPTED, null);
        check(accepted.ok(), "联盟请求应接受成功：" + accepted.message());
        Alliance alliance = sim.diplomacy().allianceOf(polityId);
        check(alliance != null && alliance.has(polityId), "接受后 polity 应在新联盟里");
        alliance.level = level;
    }

    // ------------------------------------------------------------ 工具

    /**
     * 纯 sim 用例收尾：不碰世界，也就不做 server 级 cleanup。
     * 这些用例只 new 了独立 {@link SimControl}，没往沙盘世界铺任何东西；
     * 再调 {@code SimHost.reset + get} 会额外重建一份 1024 盘模拟，白白增加内存与关层风险。
     */
    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
        return sim;
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level, int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                permission, "gametest", Component.literal("gametest"), server, stand);
        return new FakeSource(stack, recorder);
    }

    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

    private static final class Recorder implements CommandSource {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
