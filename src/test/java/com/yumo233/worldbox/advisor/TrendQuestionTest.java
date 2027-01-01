package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TrendQuestionTest {
    @Test void usesTheWindowFromTheQuestion() {
        assertEquals(7, TrendQuestion.requestedDays("过去七天人口是往上走还是往下走？", 12));
        assertEquals(12, TrendQuestion.requestedDays("这十二天粮食的起伏给我看看", 7));
        assertEquals(3, TrendQuestion.requestedDays("最近仨模拟日的人和粮怎么变的", 12));
        assertEquals(7, TrendQuestion.requestedDays("最近７个游戏日的变化", 12));
        assertEquals(14, TrendQuestion.requestedDays("看这两周的走势", 12));
        assertEquals(12, TrendQuestion.requestedDays("看人口趋势", 12));
        assertThrows(IllegalArgumentException.class, () -> TrendQuestion.requestedDays("最近四十天的人口走势", 12));
    }
}
