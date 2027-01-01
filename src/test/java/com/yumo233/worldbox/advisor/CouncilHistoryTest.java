package com.yumo233.worldbox.advisor;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CouncilHistoryTest {
    @Test void keepsPlansAlongsideStaleMeasurements() {
        String old = "玩家：首都人口 47 人，等人口到50人再走，至少留5名守军。｜回复：当前城策为守城，驻军 8 人，粮库至少174，当前 279。";
        var projection = CouncilHistory.discussion(old);
        for (String stale : new String[]{"47", "守城", "8 人", "279"}) assertFalse(projection.contains(stale), projection);
        assertTrue(projection.contains("等人口到50人再走，至少留5名守军"));
        assertEquals("现在3号城去增援", CouncilHistory.discussion("现在3号城去增援"));
        assertFalse(CouncilHistory.discussion("开拓预览，当前城策为扩张。预计迁出 12 人，迁出居民后实际留守人数。").contains("12"));
    }

    @Test void preservesTargetsAndLocations() {
        var words = "人口达到 60 人提醒我，驻军至少 10 人，去(161,92)建城，第25天派出5人。";
        assertEquals(words, CouncilHistory.discussion(words));
        var goal = "保证至少有10名守军，等人口50人再动，目标人口100，保持城策为守城。";
        assertEquals(goal, CouncilHistory.discussion(goal));
        var readout = CouncilHistory.discussion("**人口**：83人，存粮 1759，现有10名守军。建议往东。" );
        assertEquals("**人口（旧读数），存粮（旧读数），（旧读数）。建议往东。", readout);
    }

    @Test void filtersColonyBillsEvenWhenTruncated() {
        String header = "第 8 天 · 洛阳（#3）开拓预览，当前城策为扩张。 ";
        String costs = "已知：若达到出发门槛，预计迁出 12 人，母城账面余 54 人，携粮 78，派出护卫 9 人。";
        String thresholds = "当前驻军 17 人，扣除护卫后账面最多留 8 人。 出发门槛：人口至少 66，当前 66；粮库至少 174（含母城留粮 96），当前 279；守军下限 8 人（含生效委托），派遣前至少需 17 名驻军。";
        String status = "快照所列门槛已满足。 待勘察：实际出发城、落点、陆路和供给距离。服务端还需核对分城冷却、外方保护、城数限额、本国是否已有开拓队在途，以及迁出居民后实际留守人数。";
        String history = "第 8 天 · 洛阳（#3）曾核算开拓成本，需重新查询";
        assertEquals(history + "。", CouncilHistory.discussion(header + costs + thresholds + status));
        assertEquals(history, CouncilHistory.discussion(header + costs.substring(0, costs.indexOf("，派出护卫"))));
        String plan = "｜玩家：如果驻军达到 20 名，就去(161,92)建城。";
        assertEquals(history + plan,
                CouncilHistory.discussion(header + costs + thresholds.substring(0, thresholds.length() - 1) + plan));
        assertEquals(history + "，另外承诺给齐国粮食 100。",
                CouncilHistory.discussion(header + "预计迁出 12 人，另外承诺给齐国粮食 100。"));
    }

    @Test void filtersTrendReadingsAndRetainsAdvice() {
        String old = "洛阳（第 4—7 天）：人口 20→24，粮食 1,160→1,100，驻军 4→8。原因：缺粮、人口迁移。粮食约可用 5 天。";
        String advice = "建议：补充粮食并暂缓扩军，今后保持粮食 300。";
        assertEquals("洛阳（第 4—7 天）：人口（旧读数），粮食（旧读数），驻军（旧读数）。原因：缺粮、人口迁移。粮食约可用（旧读数）。" + advice,
                CouncilHistory.discussion(old + advice));
        assertEquals("库存粮食（旧读数）、产粮（旧读数）、耗粮（旧读数）",
                CouncilHistory.discussion("库存粮食 １，１８０、产粮 +44、耗粮 －23"));
    }

    @Test void keepsDiplomaticCommitmentsAndActualDestinations() {
        String old = "当前粮库 279。驻军 17 人。当前城策为扩张。";
        String commitment = "我们已答应齐国粮食 100，驻军 30 人时再出兵。约定 5 天内不宣战。对燕国承诺保持城策为守城。";
        String orders = "现在 3 号城增援，去坐标 161,92 集结，驻军有 25 人才开拓。携粮 80，派出护卫 9 人。";
        assertEquals("当前粮库（旧读数）。驻军（旧读数）。（旧城策）。" + commitment + orders,
                CouncilHistory.discussion(old + commitment + orders));
    }

    @Test void filtersTaggedTrendReceiptsWithoutCrossingIntoOtherMessages() {
        String oldTrend = "【国事走势】" + System.lineSeparator()
                + "洛阳：净耗粮 80，只有第 7 天的数据。" + System.lineSeparator() + "【走势结束】";
        String plan = "｜玩家：如果存粮到 300 再出发，并承诺给齐国粮食 100。｜回复：";
        String marker = "曾查询国事走势，需重新查询";
        assertEquals(marker + plan + marker, CouncilHistory.discussion(oldTrend + plan + oldTrend));
        assertEquals("【国事走势】洛阳：｜玩家：去(161,92)建城。｜回复：" + marker,
                CouncilHistory.discussion("【国事走势】洛阳：｜玩家：去(161,92)建城。｜回复：" + oldTrend));
    }
}
