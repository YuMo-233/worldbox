package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sandbox.SandboxParams;

import org.junit.jupiter.api.Test;

/**
 * G115-6 的触发侧：视角段每次真切换都让 {@link ViewState#transitionGeneration()} 加一，
 * 客户端据此抓一帧做中心渐变（ADR 0017）。计数器只增不减——{@code forget()} 也不回退，
 * 免得重进世界时把上一局的旧计数当成新触发。
 */
class ViewStateTransitionGenerationTest {

    private static ViewState machine() {
        return new ViewState(120, 80, 400, 300);
    }

    private static double at(double relative) {
        return SandboxParams.get().seaLevel() + relative;
    }

    /** 从 t=from 到 t=to（含）每毫秒喂一帧。 */
    private static void hold(ViewState view, double relative, long from, long to) {
        for (long t = from; t <= to; t++) {
            view.update(at(relative), t);
        }
    }

    @Test
    void everyViewPhaseSwitchBumpsTheGeneration() {
        ViewState view = machine();
        // 进世界先定在俯瞰（不渐变）
        view.update(at(200.0), 0L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        assertEquals(0L, view.transitionGeneration(), "进世界的初始化不算切换");

        // 降到近景：挂满 400ms 停留后开始 300ms 渐变 → 计数器 +1
        hold(view, 10.0, 1L, 900L);
        assertTrue(view.transitionGeneration() >= 1L, "俯瞰→近景应该让计数器涨");
        assertEquals(1L, view.transitionGeneration(), "一次切换只算一次");

        // 再升回俯瞰
        hold(view, 200.0, 901L, 1_800L);
        assertEquals(2L, view.transitionGeneration());

        // 一直不动：不再涨
        hold(view, 200.0, 1_801L, 2_400L);
        assertEquals(2L, view.transitionGeneration());
    }

    @Test
    void forgetDoesNotRewindTheGeneration() {
        ViewState view = machine();
        view.update(at(200.0), 0L);
        hold(view, 10.0, 1L, 900L);
        long before = view.transitionGeneration();
        assertTrue(before > 0L);

        view.forget();
        assertFalse(view.initialized());
        assertEquals(before, view.transitionGeneration(), "forget 不许把计数器打回 0");

        // 重新进世界定状态也不会误触发
        view.update(at(10.0), 2_000L);
        assertEquals(before, view.transitionGeneration());
    }
}