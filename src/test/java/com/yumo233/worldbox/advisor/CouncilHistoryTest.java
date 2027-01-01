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
}
