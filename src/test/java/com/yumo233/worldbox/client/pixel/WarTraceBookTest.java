package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * {@link WarTraceBook} 的纯 Java 测试（item 104 补丁）。
 *
 * <p>六条用例钉死水位线状态机的三条路径与痕迹表的两条边界：</p>
 *
 * <ul>
 *   <li>空快照不能吞掉下一场战斗（补丁的 bug 复现用例）；</li>
 *   <li>首条非空快照只记水位线，不补历史血迹；</li>
 *   <li>同一份快照重复喂不去重不加倍；</li>
 *   <li>破城标记从 params 第三位传播；</li>
 *   <li>10 秒生存期的边界（多 1 纳秒即过期）；</li>
 *   <li>65 条痕迹只留 64 条，丢的是最旧的。</li>
 * </ul>
 */
class WarTraceBookTest {

    private static final long BORN = 1_000_000_000L;

    /** 一条 BATTLE 事件：params 依次是攻方损失、守方损失、是否破城。 */
    private static SimSnapshot.EventInfo battle(long seq, int x, int z, String... params) {
        return new SimSnapshot.EventInfo(seq, 1L, SimEventKind.BATTLE.ordinal(), 1, 2, x, z,
                "worldbox.log.battle", List.of(params));
    }

    @Test
    void emptyFirstSnapshotThenBattleKeepsTrace() {
        WarTraceBook book = new WarTraceBook();
        book.harvest(List.of(), BORN);
        book.harvest(List.of(battle(5L, 60, 60)), BORN + 1_000L);

        assertEquals(1, book.size(), "空快照之后的第一场战斗必须留下痕迹，不能被当成首帧吞掉");
        assertEquals(5L, book.traces().get(0).seq(), "留下的就是那场 seq=5 的战斗");
    }

    @Test
    void firstNonEmptySnapshotOnlySetsWatermark() {
        WarTraceBook book = new WarTraceBook();
        book.harvest(List.of(battle(3L, 60, 60)), BORN);
        assertEquals(0, book.size(), "第一条快照里的历史战斗只当水位线，不补痕迹");

        book.harvest(List.of(battle(3L, 60, 60), battle(4L, 61, 61)), BORN + 1_000L);
        assertEquals(1, book.size(), "水位线之后的新战斗才入表");
        assertEquals(4L, book.traces().get(0).seq());
    }

    @Test
    void sameSnapshotTwiceNoDuplicate() {
        WarTraceBook book = new WarTraceBook();
        book.harvest(List.of(battle(2L, 60, 60)), BORN);

        List<SimSnapshot.EventInfo> snapshot = List.of(battle(2L, 60, 60), battle(5L, 63, 65));
        book.harvest(snapshot, BORN + 1_000L);
        book.harvest(snapshot, BORN + 2_000L);

        assertEquals(1, book.size(), "同一份快照连喂两次不许出重复痕迹");
        assertEquals(5L, book.traces().get(0).seq());
    }

    @Test
    void capturedFlagPropagates() {
        WarTraceBook book = new WarTraceBook();
        book.harvest(List.of(), BORN);
        book.harvest(List.of(
                battle(10L, 60, 60, "12", "7", "1"),
                battle(11L, 61, 61, "12", "7", "0"),
                battle(12L, 62, 62, "12", "7")), BORN + 1_000L);

        List<WarArtGeometry.Trace> traces = book.traces();
        assertEquals(3, traces.size());
        assertTrue(traces.get(0).captured(), "params 第三位是 1 → 破城，要画火焰");
        assertFalse(traces.get(1).captured(), "params 第三位是 0 → 没破城");
        assertFalse(traces.get(2).captured(), "缺参数 → 按没破城处理");
    }

    @Test
    void pruneAfterLifetime() {
        WarTraceBook kept = new WarTraceBook();
        kept.harvest(List.of(), BORN);
        kept.harvest(List.of(battle(5L, 60, 60)), BORN);
        kept.prune(BORN + 9_000_000_000L);
        assertEquals(1, kept.size(), "出生后 9 秒还在 10 秒生存期内");

        WarTraceBook expired = new WarTraceBook();
        expired.harvest(List.of(), BORN);
        expired.harvest(List.of(battle(5L, 60, 60)), BORN);
        expired.prune(BORN + 10_000_000_001L);
        assertEquals(0, expired.size(), "出生后 10 秒多 1 纳秒就必须清掉");
    }

    @Test
    void maxTracesDropsOldest() {
        WarTraceBook book = new WarTraceBook();
        book.harvest(List.of(), BORN);

        List<SimSnapshot.EventInfo> events = new ArrayList<>();
        for (long seq = 1L; seq <= 65L; seq++) {
            events.add(battle(seq, 60, 60));
        }
        book.harvest(events, BORN + 1_000L);

        assertEquals(WarTraceBook.MAX_TRACES, book.size(), "65 场只留上限 64 个");
        List<WarArtGeometry.Trace> traces = book.traces();
        assertEquals(2L, traces.get(0).seq(), "最旧的 seq=1 被丢掉");
        assertEquals(65L, traces.get(traces.size() - 1).seq(), "最新的 seq=65 还在");
    }
}
