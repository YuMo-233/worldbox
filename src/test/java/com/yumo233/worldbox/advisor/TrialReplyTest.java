package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.TrialReceipts.State;
import com.yumo233.worldbox.advisor.TrialReceipts.View;

class TrialReplyTest {
    @Test void holdingAndCivilianExpansionFollowDifferentRules() {
        String facts = "守城时守军不自动出击。试玩只有扩张档允许居民自行分城，是否成行还要核对人口、留粮和陆路。";
        assertAllowed(facts, "改成守城后守军不会自动出击。");
        assertAllowed(facts, "扩张档允许居民自行分城，还要核对留粮和陆路。");
        assertRejected(facts, "守城后守军仍会自动出击。");
        assertRejected(facts, "征兵档居民可以自行分城。");
        assertRejected(facts, "只要改成扩张，居民就会自动分城。");
    }

    @Test void researchProgressAndIntervalCannotBorrowOtherNumbers() {
        String facts = "南城当前科技 4/10 点。常规研究每 6 天积累 1 点。库存煤 6、铁 4、钻石 3。";
        assertAllowed(facts, "目前科技4点，常规研究每6天积累1点。");
        assertRejected(facts, "目前科技10点，已经封顶。");
        assertRejected(facts, "常规研究每1天积累6点。");
        assertRejected(facts, "研究后可解锁科技树。");
        assertRejected(facts, "目前无矿无钻，需等粮或攒资源才能研究。");
        assertRejected(facts, "缺少矿材就无法继续科研。");
        assertAllowed(facts, "常规研究每6天积累1点。需要有矿材才能额外加点。");
    }

    @Test void pendingResearchCannotBeDescribedAsAlreadyApplied() {
        var pending = new View("科研", State.PENDING, "待确认，尚未下令。");
        var result = TrialReply.check("", "已将 Dev 城方向调为科技，进度待确认。等你确认。", List.of(pending), true);
        assertFalse(result.issue().isEmpty());
    }

    @Test void researchFocusDoesNotBorrowCityPolicyOrColonizationConditions() {
        String facts = "当前长期城策扩张。优先科研是独立的发展方向。";
        String invented = "当前长期城策为扩张，无法直接改为科研。需先通过游戏操作切换城策，且需满足和平、人口及粮食等条件。";
        var oldOrder = new View("建城", State.ACCEPTED, "游戏已受理建城命令。");
        for (String reply : List.of(invented, "还没改成科研。" + invented)) {
            var checked = TrialReply.check(facts, reply, List.of(oldOrder), false);
            assertTrue(checked.issue().contains("科研是独立的发展方向"), checked.issue());
            assertNull(checked.retry());
        }
        assertAllowed(facts, "科研是发展方向，设置它无需切换城策。日结要留足种粮并有余粮才可能额外加点。");
    }

    @Test void reachableOreDoesNotProveAnApprovedMineOrSwapDeposits() {
        String facts = "已核实铁矿露头（4，8），居民可步行抵达。附近另有煤矿（5，9）。";
        assertAllowed(facts, "铁矿露头（4，8）可步行抵达，要先核实施工用地。");
        assertAllowed(facts, "铁矿露头（4，8）和煤矿（5，9）各有落点，仍要核实施工用地。");
        assertRejected(facts, "煤矿露头（4，8）可步行抵达。");
        assertRejected(facts, "铁矿露头（5，9）可步行抵达，要先核实施工用地。");
        assertRejected(facts, "铁矿可步行抵达，可以直接建矿场。");
        assertRejected(facts, "铁矿露头（4，8）可步行抵达，要先核实施工用地，但这里保证能开工。");
        assertRejected(facts, "矿场已经开工。");
    }

    @Test void arrivalAndDeliveryRequireEvidenceForTheSameOrder() {
        String facts = "工单 #12 砍树，居民7携带 4 份木材返城，尚未交清。"
                + "最近结束的工单 #9 砍树，已交回 8 份木材。";
        assertAllowed(facts, "工单 #12 砍树，居民7携带 4 份木材返城，尚未交清。");
        assertRejected(facts, "工单 #12 携带 8 份木材返城。");
        assertRejected(facts, "工单 #12 已交回 8 份木材。");
        assertRejected(facts, "工单 #12 已交仓。");
        assertRejected("开拓预览。预计迁出 12 名居民。", "开拓队已经出发，正在路上。");
    }

    @Test void aCurrentDeliveryDoesNotBorrowOldAcceptanceAndHistoricalRepliesCannotBorrowIt() {
        var order = new View("南城的收割", State.ACCEPTED, "工单已登记。");
        String facts = "工单 #9 砍树，已交回 8 份木材。";
        var current = TrialReply.check(facts, facts, List.of(order), false);
        assertTrue(current.issue().isEmpty(), current.issue());
        assertNull(current.retry());
        var historical = TrialReply.check(facts, "【进度1】" + facts, List.of(order), false);
        assertFalse(historical.issue().isEmpty());
        assertFalse(TrialReply.check("", "已受理北城的收割工单。", List.of(order), false).issue().isEmpty());
        assertTrue(TrialReply.check("", "已受理南城的收割工单。", List.of(order), false).issue().isEmpty());
    }

    private static void assertAllowed(String facts, String reply) {
        var result = TrialReply.check(facts, reply, List.of(), false);
        assertTrue(result.issue().isEmpty(), result.issue());
    }

    private static void assertRejected(String facts, String reply) {
        assertFalse(TrialReply.check(facts, reply, List.of(), false).issue().isEmpty(), reply);
    }
}
