package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.CivicIntent.Action.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CivicIntentTest {
    @Test
    void recognizesThePlayersDirectOrders() {
        expect("这个地方不是有树吗过去砍树", WOOD);
        expect("来我点击的那个地方挖矿", ORE);
        expect("坐标： （12，34） 挖矿", ORE);
        expect("哇我们周围有好多矿啊我要成为工业强国就帮我挖矿", INDUSTRY, ORE);
        expect("那你去帮我种地吧", FARM);
        expect("那帮我多开垦一点新的土地新的田地", EXPAND_FIELD);
        expect("那想办法就打猎好吗", HUNT);
        expect("帮我收割成熟的麦子", HARVEST);
        expect("在我点选的地方挖矿", ORE);
        assertTrue(CivicIntent.parse("在我圈起来的地方挖矿").stream().noneMatch(part -> part.action() == ORE));
        expect("在照片里砍树", WOOD);
        expect("种点小麦", FARM);
        expect("请开始发展工业", INDUSTRY);
        expect("暂停工业计划", STOP_INDUSTRY);
        expect("停止工业", STOP_INDUSTRY);
        expect("解除工业暂停", RESUME_INDUSTRY);
        expect("咱们缺粮了，赶紧找点吃的来救急", RELIEF);
    }

    @Test
    void retainsThePlayersClausesAndPointPrefix() {
        assertEquals(List.of(
                        new CivicIntent.Part(ORE, "（１２，-34）：来我点击的那个地方挖矿"),
                        new CivicIntent.Part(FARM, "再叫些人在城边种地")),
                CivicIntent.parse("（１２，-34）：来我点击的那个地方挖矿，再叫些人在城边种地。"));
        assertEquals(List.of(new CivicIntent.Part(ORE, "标点（12，34），挖矿")),
                CivicIntent.parse("标点（12，34），挖矿。"));
        assertEquals(List.of(new CivicIntent.Part(WOOD, "帮我砍树"), new CivicIntent.Part(ORE, "顺便挖矿")),
                CivicIntent.parse("帮我砍树顺便挖矿"));
    }

    @Test
    void recognizesBlindPlayOrdersAndTheLatestCorrection() {
        expect("咱们粮食省着点吃，先别往外建新城，派几个人打点猎救急，再叫些人在城边砍点树攒木头。", HOLD, HUNT, WOOD);
        expect("等等，打猎的人先回来吧，城边砍树照旧，咱们也先别建新城。", STOP_HUNT, STATUS, HOLD);
        expect("这会儿可以继续建新城了", RESUME);
        expect("先挖矿，先别挖矿，还是继续挖矿吧", ORE);
        expect("叫人砍树，叫伐木的人回城", STOP_WOOD);
        expect("先恢复工业，算了，停止工业", STOP_INDUSTRY);
        expect("先暂停开拓，恢复建城", RESUME);
    }

    @Test
    void questionsAndReferencesDoNotStartWork() {
        expect("砍城边的树能救饿吗", ADVICE);
        expect("打猎好吗？", ADVICE);
        expect("挖矿能补粮吗？", ADVICE);
        expect("挖矿，能补粮吗？", ADVICE);
        expect("我不想砍树", ADVICE);
        expect("我想问一下，明天能不能采矿？", ADVICE);
        expect("上次打猎的人回来了吗？", HUNT_REPORT);
        expect("看看工单进度", STATUS);
        expect("先别打猎", STOP_HUNT);
        expect("别停采矿", STATUS);
        expect("别叫打猎的人回来", STATUS);
        expect("我没让你挖矿", ADVICE);
        expect("我想了解挖矿", ADVICE);
        expect("帮我看看挖矿好吗", ADVICE);
    }

    @Test
    void refusalDoesNotAuthorizeWorkOrOverrideAnEarlierClause() {
        expect("我不希望你安排伐木", ADVICE);
        expect("请安排伐木，但我不同意现在安排伐木", ADVICE);
        expect("我没有想要你安排伐木", ADVICE);
        expect("不用安排伐木", ADVICE);
        expect("先别安排打猎", ADVICE);
        expect("先帮我砍树，不，再帮我挖矿", CLARIFY);
        expect("先帮我砍树，不对，再帮我挖矿", CLARIFY);
        expect("请安排伐木", WOOD);
        expect("停止伐木", STOP_WOOD);
        expect("先别打猎", STOP_HUNT);
        expect("先别建新城", HOLD);
    }

    @Test
    void uncertainScopeAndConditionsBlockTheWholeOrder() {
        expect("等到粮够了，帮我挖矿，再叫人打猎", CLARIFY);
        expect("帮我砍树，只砍两棵", CLARIFY);
        expect("砍树或者挖矿", CLARIFY);
        expect("帮我砍树挖矿", CLARIFY);
        expect("帮我种地，别动那块地", CLARIFY);
        expect("派三个人去挖矿", CLARIFY);
        expect("去砍树然后回来", CLARIFY);
        expect("打猎回来后，先种地", CLARIFY);
        expect("只挖煤", ORE);
        expect("不要只挖煤，铁也要挖", CLARIFY);
    }

    @Test
    void checksTheModelCandidateAgainstTheOriginalOrder() {
        String ore = "挖我点击的这个地方的矿";
        assertEquals(ore, CivicOrders.authorize(ORE, ore));
        assertEquals("请在本城收割成熟的麦子", CivicOrders.authorize(HARVEST, "请在本城收割成熟的麦子"));
        assertEquals("先别打猎", CivicOrders.authorize(STOP_HUNT, "先别打猎"));
        assertEquals("帮我新建一块农田", CivicOrders.authorize(EXPAND_FIELD, "帮我新建一块农田"));
        for (String words : List.of("不要挖我点击的这个地方的矿", "挖我点击的这个地方的矿可以吗",
                "等到粮够了再挖我点击的这个地方的矿", "帮我挖矿，明天再行动", "帮我砍树然后挖矿",
                "帮我新建一个矿场", "帮我挖矿场", "在我圈起来的地方挖矿")) {
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(ORE, words), words);
        }
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(FARM, "请收割成熟的麦子"));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(HUNT, "先别打猎"));
    }

    @Test
    void sequencePreservesTwoOriginalClausesAndTheirOrder() {
        assertEquals(List.of("那就去弄一点粮食去打猎", "种田"),
                CivicOrders.authorizeSequence("那就去弄一点粮食去打猎然后再种田", "hunt", "farm", "accepted"));
        assertEquals(List.of("先打猎", "种田。"),
                CivicOrders.authorizeSequence("先打猎，接着种田。", "hunt", "farm", "accepted"));
        assertEquals(List.of("打猎", "种田"),
                CivicOrders.authorizeSequence("等打猎送回粮再种田", "hunt", "farm", "delivered"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("先打猎再种田", "farm", "hunt", "accepted"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("先打猎再打猎", "hunt", "hunt", "accepted"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("先打猎再种田", "hunt", "farm", "delivered"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("先等打猎送回粮再种田", "hunt", "farm", "accepted"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("等打猎送回粮再决定要不要种田", "hunt", "farm", "delivered"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("等打猎送回粮再伐木", "hunt", "wood", "delivered"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("先打猎再种田然后伐木", "hunt", "farm", "accepted"));
    }

    @Test
    void distinguishesNewHuntOrdersFromWaitingForHuntersAlreadyOut() {
        String returned = "先派人打猎，等猎物送回仓库后再派人种田";
        assertEquals(List.of("先派人打猎", "派人种田"),
                CivicOrders.authorizeSequence(returned, "hunt", "farm", "delivered"));
        assertFalse(CivicOrders.existingHuntOnly(returned));
        assertTrue(CivicOrders.existingHuntOnly("等猎物送回仓库后再派人种田"));
        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence(returned, "hunt", "farm", "accepted"));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorizeSequence(
                "先派人打猎，等猎物送到别城仓库后再派人种田", "hunt", "farm", "delivered"));
        String dispatch = "先派人打猎，等猎人回城交粮后再种田";
        assertEquals(List.of("先派人打猎", "种田"), CivicOrders.authorizeSequence(dispatch, "hunt", "farm", "delivered"));
        assertFalse(CivicOrders.existingHuntOnly(dispatch));
        assertEquals(List.of("先派人去打猎", "收割"), CivicOrders.authorizeSequence(
                "先派人去打猎，然后等他们回城交粮后再收割", "hunt", "harvest", "delivered"));

        String existing = "等猎人把猎物交到仓里再种田";
        var clauses = CivicOrders.authorizeSequence(existing, "hunt", "farm", "delivered");
        assertEquals(List.of("等猎人把猎物交到仓里", "种田"), clauses);
        assertTrue(CivicOrders.existingHuntOnly(existing));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(HUNT, clauses.getFirst()));
        String existingWithStatus = "等已经出发的猎人把猎物带回来入库，再请收割。";
        assertTrue(CivicOrders.existingHuntOnly(existingWithStatus));
        assertEquals("请收割。", CivicOrders.authorizeSequence(existingWithStatus, "hunt", "harvest", "delivered").getLast());

        for (String words : List.of("不要派人打猎，等猎人回城交粮后再种田", "等猎人回城后再种田",
                "等别城的猎人把猎物交到仓里再种田", "等再派的猎人把猎物交到仓里再种田",
                "等猎人把猎物交到仓里再考虑种田")) {
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorizeSequence(words, "hunt", "farm", "delivered"), words);
        }
    }

    @Test
    void aTeamMentionedInsideTheWaitClauseCannotAuthorizeANewDispatch() {
        String wait = "等派人打猎的猎队带回猎物";
        String words = wait + "，再派人种田";
        assertEquals(List.of(wait, "派人种田"), CivicOrders.authorizeSequence(words, "hunt", "farm", "delivered"));
        assertTrue(CivicOrders.existingHuntOnly(words));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(HUNT, wait));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorizeSequence(words, "hunt", "farm", "accepted"));

        String local = "等本城的已经派人去打猎的猎队带回猎物，再收割";
        assertEquals("收割", CivicOrders.authorizeSequence(local, "hunt", "harvest", "delivered").getLast());
        assertTrue(CivicOrders.existingHuntOnly(local));

        String dispatch = "派人打猎，等猎队带回猎物，再派人种田";
        assertEquals(List.of("派人打猎", "派人种田"), CivicOrders.authorizeSequence(dispatch, "hunt", "farm", "delivered"));
        assertFalse(CivicOrders.existingHuntOnly(dispatch));
    }

    @Test
    void rejectsCrossCityAndNegatedWaitClauses() {
        for (String words : List.of("等别城的派人打猎的猎队带回猎物，再派人种田",
                "等河城的派人打猎的猎队带回猎物，再派人种田",
                "别等派人打猎的猎队带回猎物，再派人种田",
                "等派人打猎的猎队带回猎物，再别派人种田")) {
            assertThrows(IllegalArgumentException.class,
                    () -> CivicOrders.authorizeSequence(words, "hunt", "farm", "delivered"), words);
        }
    }

    @Test
    void completedGrainDeliveryIsNeverAnAcceptedSequence() {
        String dispatch = "派人去打猎，交粮后再种田";
        assertEquals(List.of("派人去打猎", "种田"), CivicOrders.authorizeSequence(dispatch, "hunt", "farm", "delivered"));
        assertFalse(CivicOrders.existingHuntOnly(dispatch));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorizeSequence(dispatch, "hunt", "farm", "accepted"));

        assertThrows(IllegalArgumentException.class, () ->
                CivicOrders.authorizeSequence("已派人去打猎，交粮后再种田", "hunt", "farm", "delivered"));
        for (String wait : List.of("等交完粮", "等猎人交完粮", "猎人交粮后")) {
            String words = wait + "再种田";
            assertEquals(List.of(wait, "种田"), CivicOrders.authorizeSequence(words, "hunt", "farm", "delivered"));
            assertTrue(CivicOrders.existingHuntOnly(words), words);
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(HUNT, wait), words);
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorizeSequence(words, "hunt", "farm", "accepted"), words);
        }
    }

    @Test
    void leavesOtherRoutesToTheirExistingParsers() {
        for (String words : List.of("派兵占领这个矿点", "看看矿点归谁", "恢复自动开拓委托", "第八天自动建新城",
                "请允许海国来本国挖矿并结盟", "现在该怎么开局", "普通的战略建议", "帮我建新城")) {
            assertTrue(CivicIntent.parse(words).isEmpty(), words);
        }
    }

    private static void expect(String words, CivicIntent.Action... actions) {
        assertEquals(List.of(actions), CivicIntent.parse(words).stream().map(CivicIntent.Part::action).toList(), words);
    }
}
