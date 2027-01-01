package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 时间加速的计量口径（工单「时间加速」验收 1）：速度档只改「每个服务端 tick 攒多少推进单位」，
 * 攒够 {@link SandboxSim#TICKS_PER_DAY_AT_1X} 个单位过一天。所以同样 N 个 tick，8× 推进的模拟日数
 * 正好是 1× 的 8 倍，跟墙钟快慢、掉不掉 TPS 都无关。
 */
class SpeedAdvanceTest {

    private static final int SIZE = 128;

    @Test void trialHasTimeToThink() {
        var city = sim(1);
        city.setTrialFrontier(true);
        assertEquals(24000, city.nextTickInMillis());
        assertEquals(0, advances(city, 324));
        assertEquals(16, city.trialTime() / 20);
        city.setSpeed(0);
        assertEquals(0, advances(city, 480));
        var loaded = sim(1);
        var saved = city.currentState();
        loaded.restoreState(SimStateRecord.decode(saved.encode()));
        assertEquals(324, loaded.trialTime());
        loaded.setSpeed(4);
        assertEquals(1950, loaded.nextTickInMillis());
        assertEquals(1, advances(loaded, 39));
        loaded.setSpeed(8);
        assertEquals(8, advances(loaded, 480));
        saved.dataVersion = 25;
        assertEquals(-1, SimStateRecord.decode(saved.encode()).trialTime);
    }

    private static SandboxSim sim(int speed) {
        SandboxSim sim = new SandboxSim(20261205L, SIZE, SimTerrain.allLand());
        sim.setSpeed(speed);
        return sim;
    }

    /** 跑 ticks 次 pollAdvance，返回成功推进的天数。 */
    private static int advances(SandboxSim sim, int ticks) {
        int days = 0;
        for (int i = 0; i < ticks; i++) {
            if (sim.pollAdvance()) {
                days++;
            }
        }
        return days;
    }

    @Test
    void eight_times_speed_advances_eight_times_as_fast() {
        int ticks = 400; // 40 的整数倍，账本正好不留余数

        int at1x = advances(sim(1), ticks);
        int at8x = advances(sim(8), ticks);

        assertEquals(10, at1x, "1× 下 400 tick 应过 10 天（400 / 40）");
        assertEquals(80, at8x, "8× 下 400 tick 应过 80 天（400 × 8 / 40）");
        assertEquals(at1x * 8, at8x, "同样 tick 数，8× 必须正好是 1× 的 8 倍");
    }

    @Test
    void every_speed_matches_the_pure_ledger() {
        for (int speed : new int[]{1, 2, 4, 8}) {
            SandboxSim sim = sim(speed);
            assertEquals(SandboxSim.daysForTicks(speed, 400), advances(sim, 400),
                    "速度 " + speed + " 的 pollAdvance 账本要和 daysForTicks 一致");
        }
        assertEquals(10, SandboxSim.daysForTicks(1, 400));
        assertEquals(20, SandboxSim.daysForTicks(2, 400));
        assertEquals(40, SandboxSim.daysForTicks(4, 400));
        assertEquals(80, SandboxSim.daysForTicks(8, 400));
        assertEquals(0, SandboxSim.daysForTicks(0, 400), "暂停不推进");
        assertEquals(0, SandboxSim.daysForTicks(8, 0));
        assertEquals(0, SandboxSim.daysForTicks(8, 4), "不满一天不推进");
    }

    @Test
    void pause_never_advances() {
        SandboxSim sim = sim(0);
        assertEquals(0, advances(sim, 400), "速度 0 跑多少 tick 都不能过天");
    }

    @Test
    void speed_periods_cover_the_new_eight_slot() {
        assertEquals(2000L, SandboxSim.speedPeriodMillis(1));
        assertEquals(1000L, SandboxSim.speedPeriodMillis(2));
        assertEquals(500L, SandboxSim.speedPeriodMillis(4));
        assertEquals(250L, SandboxSim.speedPeriodMillis(8), "8× 折算成 250 ms/天，只给倒计时用");
        assertEquals(0L, SandboxSim.speedPeriodMillis(0));
        assertEquals(-1L, SandboxSim.speedPeriodMillis(3), "3 不是合法档");
    }

    @Test
    void illegal_speed_is_rejected() {
        SandboxSim sim = sim(1);
        assertThrows(IllegalArgumentException.class, () -> sim.setSpeed(3));
        assertThrows(IllegalArgumentException.class, () -> sim.setSpeed(-8));
        assertEquals(1, sim.speed(), "非法档被拒后速度保持原样");
    }

    @Test
    void switching_speed_drops_partial_progress() {
        SandboxSim sim = sim(1);
        for (int i = 0; i < 39; i++) {
            assertFalse(sim.pollAdvance(), "第 " + (i + 1) + " tick 还不该过天");
        }
        // 换档清零：8× 只攒 8 个单位，不会带着 1× 留下的 39 个单位立刻过天。
        sim.setSpeed(8);
        assertFalse(sim.pollAdvance(), "换档后要重新攒，不能吃旧账");
        for (int i = 0; i < 3; i++) {
            assertFalse(sim.pollAdvance(), "8× 下第 " + (i + 2) + " tick 还没到 40 个单位");
        }
        assertTrue(sim.pollAdvance(), "8× 连跑 5 tick（5 × 8 = 40）正好过一天");
    }

    @Test
    void jump_queue_pays_out_in_batches() {
        SandboxSim sim = sim(0);
        sim.enqueueJumpDays(100);
        assertEquals(100, sim.pendingJumpDays());
        assertEquals(8, sim.takeJumpDays(8));
        assertEquals(92, sim.pendingJumpDays());
        assertEquals(92, sim.takeJumpDays(1000), "一次要得比剩下的多，只给剩下的");
        assertEquals(0, sim.pendingJumpDays());
        assertEquals(0, sim.takeJumpDays(8), "没余量了就是 0");

        sim.enqueueJumpDays(-5);
        assertEquals(0, sim.pendingJumpDays(), "负数忽略");
        sim.enqueueJumpDays(7);
        sim.resetToEmpty();
        assertEquals(0, sim.pendingJumpDays(), "清空世界要顺手清跳跃队列");
    }
}