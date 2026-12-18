package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.EventLog;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * G143：事件序列的确定性。
 *
 * <p>同样的 seed、同样的指令、同样的 tick 序列跑两遍，事件必须逐条相同 —— 时间、种类、两个王国、
 * 坐标、文案 key、参数，全部要一样。这条门禁是事件日志「可回放」的地基：只要有一处用了墙钟
 * 或没种子的随机，这条就红。</p>
 */
class EventLogDeterminismTest {

    private static final int SIZE = 256;
    private static final int DAYS = 200;
    private static final long SEED = 20261206L;

    /** 一段会打出战争的剧本：两个王国、三座城、明确宣战 + 攻城令。 */
    private static List<String> runAndTrace(long seed, int days) {
        SandboxSim sim = new SandboxSim(seed, SIZE);
        sim.setSettleMinDistance(60);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int redCity = sim.foundCity(red, 90, 90, 200, "赤城");
        sim.foundCity(red, 90, 150, 80, "赤二城");
        int blueCity = sim.foundCity(blue, 150, 90, 200, "蓝城");
        sim.setStance(red, blue, Stance.WAR);
        sim.orderAttack(redCity, blueCity);

        List<String> trace = new ArrayList<>();
        long seen = sim.eventCount();
        for (SimEvent event : sim.recentEvents(EventLog.MAX_EVENTS)) {
            trace.add(event.stableKey() + "|" + event.kind().name());
        }
        for (int i = 0; i < days; i++) {
            sim.tick();
            long total = sim.eventCount();
            if (total <= seen) {
                continue;
            }
            long fresh = total - seen;
            seen = total;
            int window = (int) Math.min(fresh, EventLog.MAX_EVENTS);
            List<SimEvent> newOnes = sim.recentEvents(window);
            for (int k = newOnes.size() - window; k < newOnes.size(); k++) {
                trace.add(newOnes.get(k).stableKey() + "|" + newOnes.get(k).kind().name());
            }
        }
        return trace;
    }

    @Test
    void sameSeedSameEventSequence() {
        List<String> first = runAndTrace(SEED, DAYS);
        List<String> second = runAndTrace(SEED, DAYS);

        assertTrue(first.size() >= 10, "剧本应该至少产出 10 条事件，现在只有 " + first.size());
        assertEquals(first.size(), second.size(), "同 seed 跑两遍，事件条数必须一样");
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i), second.get(i), "第 " + i + " 条事件必须逐字相同");
        }
        assertTrue(first.stream().anyMatch(key -> key.contains("WAR")),
                "剧本里有宣战，事件序列里应该能找到战争类事件");
    }

    /** 反向对照：换 seed 就该不一样，说明事件真的由模拟状态派生，不是拍脑袋。 */
    @Test
    void differentSeedCanDiffer() {
        List<String> first = runAndTrace(SEED, 120);
        List<String> other = runAndTrace(SEED + 1, 120);
        assertTrue(!first.equals(other), "换个 seed 事件序列不该完全一样");
    }
}