package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * AI 自己结成联盟的两条路：AI↔AI 判出来直接成盟，AI↔玩家 先递信、玩家答复「接受」才成盟。
 *
 * <p>纯 Java，不起 MC：{@code new SandboxSim} 造国、建城、把声望直接抬到门槛，然后按天 {@code tick()}
 * 让 {@code updateAiDiplomacy} 自己判。天数只跑到第一次 AI 外交判定那天
 * （{@link SimRules#AI_DIPLOMACY_PERIOD}），免得扩张 / 战争这些别的路径混进来。</p>
 */
class AiAllianceTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    /** 城距下限 100：两城相距 105 时既建得起来，疆域（半径 60 + 60）又接得上。 */
    private static final int SETTLE_MIN_DISTANCE = 100;
    private static final int POP = 120;
    /** 第一次 AI 外交判定落在这一天。 */
    private static final int FIRST_DIPLOMACY_DAY = SimRules.AI_DIPLOMACY_PERIOD;

    /** AI↔AI：接壤 + 兵力拉不开差距 + 双方声望都过门槛 → 判定当天下直接结成联盟。 */
    @Test
    void twoAiPolitiesFormAllianceOnceRenownClearsTheBar() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(SETTLE_MIN_DISTANCE);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        assertTrue(sim.foundCity(red, 100, 100, POP, "赤城") > 0, "赤城要建得起来");
        assertTrue(sim.foundCity(blue, 205, 100, POP, "蓝城") > 0, "蓝城要建得起来");

        for (int i = 0; i < FIRST_DIPLOMACY_DAY - 1; i++) {
            sim.tick();
        }
        assertEquals(Stance.PEACE, sim.stance(red, blue), "兵力相当的两国开局是和平，不是紧张");
        assertEquals(0, sim.allianceLevel(red), "声望还没攒够，不该结盟");

        sim.polity(red).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;
        sim.polity(blue).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;
        sim.tick();

        assertEquals(Stance.ALLIANCE, sim.stance(red, blue), "接壤 + 兵力相当 + 声望够，AI 应该自己结盟");
        assertEquals(1, sim.allianceLevel(red), "刚结的盟是 1 级");
        assertEquals(1, sim.allianceLevel(blue), "两国进的是同一个盟");
        assertNotNull(sim.diplomacy().allianceOf(red), "赤国应该在联盟里");
        assertTrue(sim.diplomacy().allianceOf(red) == sim.diplomacy().allianceOf(blue),
                "两国必须落在同一个联盟对象里，不能各建一个");
    }

    /** AI↔玩家：AI 只递信不动关系，玩家答复「接受」之后才真的进 ALLIANCE。 */
    @Test
    void aiProposesAllianceToPlayerByMailAndAcceptSealsIt() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(SETTLE_MIN_DISTANCE);
        int player = sim.foundPolity("玩家", 0xFF2266CC);
        sim.setPlayerPolity(player);
        int ai = sim.foundPolity("北国", 0xFFCC6622);
        assertTrue(sim.foundCity(player, 100, 100, POP, "玩家城") > 0, "玩家城要建得起来");
        assertTrue(sim.foundCity(ai, 205, 100, POP, "北城") > 0, "北城要建得起来");
        sim.polity(ai).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;

        for (int i = 0; i < FIRST_DIPLOMACY_DAY; i++) {
            sim.tick();
        }

        DiplomacyMail offer = null;
        for (DiplomacyMail mail : sim.diplomacy().inbox(player)) {
            if (mail.type == MailType.ALLIANCE && mail.status == MailStatus.PENDING) {
                offer = mail;
            }
        }
        assertNotNull(offer, "AI 声望够了就该往玩家信箱递一封结盟信");
        assertEquals(ai, offer.fromPolityId, "这封信是北国递的");
        assertEquals(Stance.PEACE, sim.stance(player, ai), "只递信，不许绕开信件直接改关系");
        assertEquals(0, sim.allianceLevel(player), "还没答复，玩家不该已经在盟里");

        int bystander = sim.foundPolity("旁观者", 0xFF888888);
        assertFalse(sim.diplomacy().respond(sim, offer.id, bystander, MailStatus.ACCEPTED, null).ok(),
                "别人的信只有收信人能答复");

        DiplomacyOffice.Result result = sim.diplomacy().respond(sim, offer.id, player, MailStatus.ACCEPTED, null);
        assertTrue(result.ok(), "玩家答复「接受」应该成功：" + result.message());
        assertEquals(Stance.ALLIANCE, sim.stance(player, ai), "答复接受了就该进 ALLIANCE");
        assertEquals(1, sim.allianceLevel(player), "联盟等级从 1 级起");
        assertEquals(1, sim.allianceLevel(ai), "递信的 AI 也在这份盟里");
    }
}
