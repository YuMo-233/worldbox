package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * item 303：{@code aiCanDeclareWarOnPlayer} 的世界侧语义。
 *
 * <p>证明三件事：默认开（沙盘直接构造就是开）；开着时 AI 真会把玩家王国推到 TENSION → WAR；
 * 关掉后恢复 ADR 0020 v1 的硬关——只递结盟信，不紧张、不宣战。</p>
 *
 * <p>纯 Java 单测（不占 GameTest 名额）：开关是模拟核心的字段，跟 MC 的注册表无关。</p>
 */
class AiWarOnPlayerTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    /** 城距下限 100：两城相距 105 时既建得起来，疆域（半径 60 + 60）又接得上。 */
    private static final int SETTLE_MIN_DISTANCE = 100;
    private static final int CITY_GAP = 105;
    private static final int PLAYER_POP = 50;
    private static final int AI_POP = 191;
    /** 第一次 AI 外交判定落在这一天。 */
    private static final int FIRST_DIPLOMACY_DAY = SimRules.AI_DIPLOMACY_PERIOD;
    /** 留出宣战后的正式备战时间。 */
    private static final int RUN_DAYS = 40;

    @Test
    void switch_defaults_to_open() {
        SandboxSim sim = world();
        assertTrue(sim.aiCanDeclareWarOnPlayer(), "默认允许 AI 向玩家王国宣战");
    }

    @Test
    void open_switch_lets_ai_drive_player_into_war() {
        int[] ids = new int[2];
        SandboxSim sim = strongAiVersusPlayer(ids);
        int player = ids[0];
        int ai = ids[1];
        assertTrue(sim.aiCanDeclareWarOnPlayer(), "开关默认是开的，先确认起点");

        for (int i = 0; i < RUN_DAYS; i++) {
            sim.tick();
            if (sim.stance(player, ai) == Stance.WAR) {
                return;
            }
        }
        failBecauseNoWar(sim, player, ai);
    }

    @Test
    void closed_switch_keeps_the_player_out_of_war() {
        int[] ids = new int[2];
        SandboxSim sim = strongAiVersusPlayer(ids);
        int player = ids[0];
        int ai = ids[1];
        sim.setAiCanDeclareWarOnPlayer(false);
        assertFalse(sim.aiCanDeclareWarOnPlayer(), "开关应当已经关掉");

        for (int i = 0; i < RUN_DAYS; i++) {
            sim.tick();
            Stance stance = sim.stance(player, ai);
            assertFalse(stance == Stance.TENSION || stance == Stance.WAR,
                    "开关关掉后 AI 不该把玩家王国往战争上推：第 " + i + " 天是 " + stance);
        }
    }

    @Test
    void closed_switch_still_sends_the_alliance_offer() {
        int[] ids = new int[2];
        SandboxSim sim = strongAiVersusPlayer(ids);
        int player = ids[0];
        int ai = ids[1];
        sim.setAiCanDeclareWarOnPlayer(false);
        // 声望够线才会递信；这里要证明「关掉的是宣战，不是外交」。
        sim.polity(ai).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;

        for (int i = 0; i < FIRST_DIPLOMACY_DAY; i++) {
            sim.tick();
        }
        List<DiplomacyMail> inbox = sim.diplomacy().inbox(player);
        boolean offered = false;
        for (DiplomacyMail mail : inbox) {
            if (mail.type == MailType.ALLIANCE && mail.status == MailStatus.PENDING) {
                offered = true;
            }
        }
        assertTrue(offered, "关掉宣战后 AI 仍会给玩家递结盟信，信箱里应当有这一封");
        assertNull(sim.diplomacy().allianceOf(player), "递信不等于已经结盟");
    }

    // ---------- 造场 ----------

    private static SandboxSim world() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(SETTLE_MIN_DISTANCE);
        return sim;
    }

    /**
     * 玩家 50 人（5 兵）对 AI 191 人（19 兵）：兵力比 3.8，远高于 1.4 的紧张线；
     * 两城相距 105，疆域半径各 60，必然接壤。
     */
    private static SandboxSim strongAiVersusPlayer(int[] ids) {
        SandboxSim sim = world();
        int mid = SIZE / 2;
        int player = sim.foundPolity("玩家", 0xFF2266CC);
        sim.setPlayerPolity(player);
        assertTrue(sim.foundCity(player, mid - CITY_GAP / 2, mid, PLAYER_POP, "玩家城") > 0,
                "玩家城要建得起来");
        int ai = sim.foundPolity("AI", 0xFFCC6622);
        sim.polity(ai).renown = SimRules.WAR_RENOWN_MIN;
        assertTrue(sim.foundCity(ai, mid + CITY_GAP / 2, mid, AI_POP, "AI 城") > 0,
                "AI 城要建得起来");
        ids[0] = player;
        ids[1] = ai;
        return sim;
    }

    private static void failBecauseNoWar(SandboxSim sim, int player, int ai) {
        StringBuilder detail = new StringBuilder();
        detail.append("第 ").append(sim.day()).append(" 天仍是 ").append(sim.stance(player, ai));
        detail.append("，玩家城 ").append(sim.polity(player).cityIds.size()).append(" 座");
        detail.append("，AI 城 ").append(sim.polity(ai).cityIds.size()).append(" 座");
        throw new AssertionError("开关开着，AI 应当能把玩家王国拖进战争，但" + detail);
    }
}
