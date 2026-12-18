package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.EventLog;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G144：事件环形缓冲的容量与顺序。
 *
 * <p>加 500 条，只留最近 {@link EventLog#MAX_EVENTS}=200 条，且 {@code recent(n)} / {@code all()}
 * 一律按时间正序（最早的在最前）。</p>
 */
class EventLogCapacityTest {

    private static SimEvent make(int index) {
        return new SimEvent(index, SimEventKind.CITY_FOUNDED, 1, 0, index, index,
                SimEvent.KEY_CITY_FOUNDED, "城" + index, "王国");
    }

    @Test
    void keepsOnlyNewestTwoHundredInOrder() {
        EventLog log = new EventLog();
        for (int i = 0; i < 500; i++) {
            log.add(make(i));
        }

        assertEquals(EventLog.MAX_EVENTS, log.size(), "加 500 条之后缓冲应该正好满 200");
        assertEquals(500L, log.addedCount(), "历史总条数只增不减，应该是 500");

        List<SimEvent> all = log.all();
        assertEquals(200, all.size(), "all() 给满 200 条");
        assertEquals(300L, all.get(0).day(), "最旧一条应该是第 300 条（0 起的下标 300）");
        assertEquals(499L, all.get(199).day(), "最新一条应该是第 499 条");
        for (int i = 1; i < all.size(); i++) {
            assertEquals(all.get(i - 1).day() + 1, all.get(i).day(), "必须严格按时间正序、不跳号");
        }

        List<SimEvent> latestTen = log.recent(10);
        assertEquals(10, latestTen.size(), "recent(10) 给 10 条");
        assertEquals(490L, latestTen.get(0).day(), "recent 取的是最新的一段，不是最旧的");
        assertEquals(499L, latestTen.get(9).day(), "最后一条是最新那条");
    }

    @Test
    void recentHandlesEdges() {
        EventLog log = new EventLog();
        assertTrue(log.recent(5).isEmpty(), "空缓冲怎么要都是空");
        assertTrue(log.recent(0).isEmpty(), "n <= 0 返回空表");
        assertTrue(log.recent(-3).isEmpty(), "负数也返回空表");

        log.add(make(7));
        assertEquals(1, log.recent(99).size(), "要的比有的多，就给全部");
        assertEquals(7L, log.recent(99).get(0).day(), "就一条，正序也是它");
    }

    @Test
    void clearKeepsTotalCount() {
        EventLog log = new EventLog();
        for (int i = 0; i < 12; i++) {
            log.add(make(i));
        }
        log.clear();
        assertEquals(0, log.size(), "clear() 之后缓冲是空的");
        assertEquals(12L, log.addedCount(), "clear() 不清历史总条数（客户端靠它算序号）");
        assertTrue(log.recent(12).isEmpty(), "清空后读不到旧事件");
    }

    /** 顺手记一条：被挤掉的最旧事件不应该再被 recent 捞出来。 */
    @Test
    void evictedEventsNeverComeBack() {
        EventLog log = new EventLog();
        for (int i = 0; i < 201; i++) {
            log.add(make(i));
        }
        List<Long> days = new ArrayList<>();
        for (SimEvent event : log.all()) {
            days.add(event.day());
        }
        assertFalse(days.contains(0L), "第 0 条已经被挤掉，不该还在里面");
        assertTrue(days.contains(1L), "第 1 条正好挤到最旧位置，还在");
    }
}
