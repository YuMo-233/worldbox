package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.WarCounsel;

class PlayerDiplomacyTest {
    @Test
    void distinguishesOrdersFromAdviceNegationAndHunting() {
        for (String words : List.of("请帮我和西国结盟吧。", "给西国递结盟信", "要求西国成为我们的附庸")) {
            assertTrue(PlayerDiplomacy.matches(words), words);
            assertFalse(PlayerDiplomacy.needsConfirmation(words), words);
        }
        for (String words : List.of("立即向西国宣战！", "派兵去攻打西国的石城", "把这座城打下来吧。",
                "军师，去攻打选中的城，按实际回执告诉我。")) {
            assertTrue(PlayerDiplomacy.matches(words), words);
            assertTrue(PlayerDiplomacy.needsConfirmation(words), words);
        }
        for (String words : List.of("先别和西国结盟", "我要不要对西国宣战", "我们攻打石城怎么样",
                "拿下石城吗？", "如果攻占石城会怎样", "暂不攻打石城", "我们向西国称臣",
                "打猎", "帮我打几只羊", "打点野味", "派兵拿下矿点", "打点野味，带回城里")) {
            assertFalse(PlayerDiplomacy.matches(words), words);
            assertFalse(PlayerDiplomacy.needsConfirmation(words), words);
        }
    }

    @Test
    void allianceAndVassalRequestsWaitForTheOtherKingdom() {
        World world = world();
        String alliance = PlayerDiplomacy.run(world.sim, world.self, "和西国结盟", 0);
        String vassal = PlayerDiplomacy.run(world.sim, world.self, "要求西国成为我们的附庸", 0);
        assertTrue(alliance.contains("等对方答复"), alliance);
        assertTrue(vassal.contains("等对方答复"), vassal);
        var mail = world.sim.inbox(world.enemy);
        assertEquals(List.of(MailType.VASSAL, MailType.ALLIANCE), mail.stream().map(letter -> letter.type).toList());
        assertTrue(mail.stream().allMatch(letter -> letter.status == MailStatus.PENDING));
        assertEquals(Stance.PEACE, world.sim.stance(world.self, world.enemy));
        assertEquals(0, world.sim.polity(world.enemy).vassalOf);
    }

    @Test
    void declarationChecksRenownAndRequestsApproval() {
        World world = world();
        world.sim.polity(world.self).renown = 0;
        assertTrue(refusal(world, "对西国宣战", 0).contains("声望"));
        assertTrue(world.sim.outbox(world.self).isEmpty());
        world.sim.polity(world.self).renown = SimRules.WAR_RENOWN_MIN;
        String receipt = PlayerDiplomacy.run(world.sim, world.self, "对这个王国宣战", world.target);
        assertTrue(receipt.contains("手动确认"), receipt);
        assertEquals(Stance.PEACE, world.sim.stance(world.self, world.enemy));
        assertTrue(world.sim.outbox(world.self).isEmpty());
        assertEquals(world.enemy, world.sim.realmDecisions().questions(world.self).getFirst().targetPolityId());
        assertTrue(world.sim.armies().isEmpty());
    }

    @Test
    void explicitCityOrderUsesDefensiveGarrisonOnlyAfterPreparation() {
        World world = world();
        world.sim.setCityPolicy(world.home, CityPolicy.DEFEND);
        var automatic = world.sim.orderPolityAttack(world.self, world.enemy, 0);
        assertFalse(automatic.success());
        int troops = world.sim.city(world.home).troops;
        assertTrue(refusal(world, "派兵去攻打西国的石城", 0).contains("宣战"));
        assertEquals(Stance.PEACE, world.sim.stance(world.self, world.enemy));
        assertTrue(WarCounsel.executeApprovedOrder(world.sim, world.self, world.enemy, MailType.DECLARE_WAR).ok());
        String receipt = PlayerDiplomacy.run(world.sim, world.self, "派兵去攻打西国的石城", 0);
        assertTrue(receipt.contains("军令已排好"), receipt);
        assertEquals(Stance.TENSION, world.sim.stance(world.self, world.enemy));
        assertEquals(troops, world.sim.city(world.home).troops);
        long start = world.sim.diplomacy().warStartDay(world.self, world.enemy);
        while (world.sim.day() < start - 1) {
            world.sim.tick();
            assertTrue(world.sim.armies().isEmpty());
        }
        world.sim.tick();
        assertEquals(Stance.WAR, world.sim.stance(world.self, world.enemy));
        var army = world.sim.armies().stream().filter(unit -> unit.polityId == world.self).findFirst().orElseThrow();
        assertEquals(world.target, army.targetCityId);
        assertEquals(world.home, army.homeCityId);
        assertTrue(world.sim.city(world.home).troops >= 3);
        assertEquals(CityPolicy.DEFEND, world.sim.city(world.home).policy);
    }

    @Test
    void vagueOrAmbiguousOrdersShowOptionsWithoutChangingTheWorld() {
        World world = world();
        int other = world.sim.foundPolity("南国", 0xFFFF9900);
        world.sim.foundCityForce(other, 256, 380, 100, "石城");
        for (String words : List.of("攻打石城", "攻打一座城", "攻打随便一座城")) {
            String reason = refusal(world, words, world.target);
            assertTrue(reason.contains("西国的石城") && reason.contains("南国的石城"), reason);
        }
        String reason = refusal(world, "找个王国结盟", 0);
        assertTrue(reason.contains("西国") && reason.contains("南国"), reason);
        assertTrue(world.sim.outbox(world.self).isEmpty());
        assertTrue(world.sim.armies().isEmpty());
    }

    @Test
    void attackRefusesOwnCityTruceAndInsufficientTroops() {
        World world = world();
        assertTrue(refusal(world, "打这座城", world.home).contains("自己的城"));
        world.sim.setStance(world.self, world.enemy, Stance.TRUCE);
        assertTrue(refusal(world, "打这座城", world.target).contains("停战"));
        world.sim.setStance(world.self, world.enemy, Stance.PEACE);
        world.sim.city(world.home).troops = SimRules.ATTACK_MIN_STRENGTH;
        assertTrue(refusal(world, "打这座城", world.target).contains("守军"));
        assertTrue(world.sim.outbox(world.self).isEmpty());
        assertTrue(world.sim.armies().isEmpty());
    }

    @Test void diplomacyInPlayersOwnWords() {
        var world = world();
        var sim = world.sim;
        for (String words : List.of("给西国写封信，请他们归顺咱们，做咱们的附庸。", "劝西国向咱们称臣。",
                "请西国奉我们为宗主，信里就写「愿贵国归顺 Dev，成为我方附庸」。")) {
            assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(words), words);
            assertTrue(PlayerDiplomacy.run(sim, world.self, words, 0).contains("称臣"));
            var letter = sim.inbox(world.enemy).getFirst();
            assertEquals(MailType.VASSAL, letter.type);
            sim.respondMail(letter.id, world.enemy, MailStatus.REJECTED, null);
        }
        String invite = "给西国写封信，问他们愿不愿意跟咱们结盟。";
        assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(invite));
        PlayerDiplomacy.run(sim, world.self, invite, 0);
        sim.tick();
        assertEquals(MailStatus.PENDING, sim.inbox(world.enemy).getFirst().status);
        PlayerDiplomacy.run(sim, world.enemy, "接受东国的结盟来信。", 0);
        assertEquals(Stance.ALLIANCE, sim.stance(world.self, world.enemy));
    }

    @Test void computerRecipientsDecideAndCanRefuseAfterCircumstancesChange() {
        SandboxSim sim = new SandboxSim(99L, 512);
        int east = sim.foundPolity("东国", 1), west = sim.foundPolity("西国", 2);
        int north = sim.foundPolity("北国", 3), south = sim.foundPolity("南国", 4);
        sim.foundCityForce(east, 40, 40, 500, "京城");
        sim.foundCityForce(west, 420, 40, 200, "西京");
        sim.foundCityForce(north, 40, 420, 60, "北村");
        sim.foundCityForce(south, 420, 420, 80, "南村");
        sim.bindPlayerPolity("player", east);
        sim.polity(east).renown = 85;
        PlayerDiplomacy.run(sim, east, "和西国结盟", 0);
        PlayerDiplomacy.run(sim, east, "让北国称臣", 0);
        PlayerDiplomacy.run(sim, east, "要求南国成为附庸", 0);
        sim.setStance(east, south, Stance.ALLIANCE);
        sim.tick();
        assertEquals(Stance.ALLIANCE, sim.stance(east, west));
        assertEquals(east, sim.polity(north).vassalOf);
        assertEquals(MailStatus.REJECTED, sim.inbox(south).getFirst().status);
        assertEquals(0, sim.polity(south).vassalOf);
    }

    @Test void envoysAndQuestionsMustRespectDirectionAndStatus() {
        var w = world();
        String ally = "我想和西国结个盟，你帮我去跟他们谈谈吧。";
        assertTrue(AdvisorTurn.accept("我同意，就按刚才拟的办。"));
        assertFalse(AdvisorTurn.accept("先别按刚才拟的办。"));
        for (String words : List.of("我想和西国结盟，派人去问问他们吧。", "嗯，就把结盟的信送给西国吧。")) {
            var env = world();
            assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(words), words);
            PlayerDiplomacy.run(env.sim, env.self, words, 0);
            assertEquals(MailType.ALLIANCE, env.sim.outbox(env.self).getFirst().type);
        }
        String report = "西国答应跟咱们结盟了吗？";
        assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(ally));
        assertEquals(PlayerGoals.DIPLOMACY_REPORT, PlayerGoals.parse(report));
        assertFalse(PlayerGoals.DIPLOMACY == PlayerGoals.parse("你觉得西国愿不愿意和咱们结盟？"));
        assertFalse(PlayerGoals.DIPLOMACY == PlayerGoals.parse("先别给西国写信问他们愿不愿意结盟。"));
        PlayerDiplomacy.run(w.sim, w.self, ally, 0);
        assertTrue(PlayerDiplomacy.report(w.sim, w.self, report).contains("待答复"));
        assertEquals(1, w.sim.outbox(w.self).size());
        PlayerDiplomacy.run(w.sim, w.enemy, "接受东国的结盟来信。", 0);
        assertTrue(PlayerDiplomacy.report(w.sim, w.self, report).contains("已和我们结盟"));
        for (String order : List.of("劝西国称臣吧。", "派个人去西国问问，看他们愿不愿意向咱们称臣。")) {
            var fresh = world();
            assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(order), order);
            PlayerDiplomacy.run(fresh.sim, fresh.self, order, 0);
            assertEquals(MailType.VASSAL, fresh.sim.outbox(fresh.self).getFirst().type);
        }
        assertFalse(PlayerDiplomacy.matches("给西国写信，我们向他们称臣。"));
        assertFalse(PlayerDiplomacy.matches("给西国写信说我们不愿结盟。"));
    }

    @Test void namedHomeAndHeadcountAreBinding() {
        var world = world();
        var sim = world.sim;
        sim.city(world.target).name = "雷鸣堡7";
        sim.setCityPolicy(world.home, CityPolicy.DEFEND);
        int before = sim.city(world.home).troops;
        String order = "从母城派十二个兵攻打西国的雷鸣堡，其余人留守。";
        assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(order));
        assertTrue(refusal(world, order, 0).contains("开战"));
        sim.setStance(world.self, world.enemy, Stance.WAR);
        assertTrue(refusal(world, order.replace("十二", "五十"), 0).contains("最多"));
        assertEquals(before, sim.city(world.home).troops);
        assertTrue(PlayerDiplomacy.run(sim, world.self, order, 0).contains("12 名"));
        assertEquals(before - 12, sim.city(world.home).troops);
        assertEquals(12, sim.armies().iterator().next().strength);
    }

    @Test void shorthandSelectsOneActualCity() {
        var world = world();
        world.sim.city(world.target).name = "雷鸣堡7";
        var order = "让咱们城里的兵出发，去打西国的雷鸣堡。";
        assertEquals(PlayerGoals.DIPLOMACY, PlayerGoals.parse(order));
        assertTrue(PlayerDiplomacy.needsConfirmation(order));
        world.sim.setStance(world.self, world.enemy, Stance.WAR);
        assertTrue(PlayerDiplomacy.run(world.sim, world.self, order, 0).contains("雷鸣堡7"));
    }

    private static String refusal(World world, String words, int selected) {
        return assertThrows(IllegalArgumentException.class,
                () -> PlayerDiplomacy.run(world.sim, world.self, words, selected)).getMessage();
    }

    private static World world() {
        SandboxSim sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int self = sim.foundPolity("东国", 0xFF00FF00);
        int enemy = sim.foundPolity("西国", 0xFF0000FF);
        int home = sim.foundCityForce(self, 64, 128, 240, "母城");
        int target = sim.foundCityForce(enemy, 420, 128, 60, "石城");
        sim.bindPlayerPolity("player-east", self);
        sim.bindPlayerPolity("player-west", enemy);
        sim.polity(self).renown = SimRules.RENOWN_MAX;
        return new World(sim, self, enemy, home, target);
    }

    private record World(SandboxSim sim, int self, int enemy, int home, int target) {}
}
