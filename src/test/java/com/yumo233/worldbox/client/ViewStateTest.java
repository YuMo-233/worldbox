package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.sandbox.SandboxParams;

import org.junit.jupiter.api.Test;

/**
 * G40/G41：视角状态机的判定、停留、渐变和「一个进度派生所有档位」。
 *
 * <p>构造器 {@code ViewState(overviewAbove, nearBelow, dwellMillis, fadeMillis)} 直接给阈值和时间，
 * 不读系统属性；测试全用假时钟喂时间戳（不用真实时钟，跑得稳）。相机高度统一写成
 * 「海平面 + 相对高度」，跟实机同口径。</p>
 */
class ViewStateTest {

    private static final float SEAM_RADIUS = 100.0f;

    private static ViewState machine() {
        return new ViewState(120, 80, 400, 300);
    }

    /** 相机高度：海平面 + 相对高度（跟实机同口径，海平面来自 SandboxParams）。 */
    private static double at(double relative) {
        return SandboxParams.get().seaLevel() + relative;
    }

    /** 从 t=from 到 t=to（含）每毫秒喂一帧，模拟站在某个高度不动。 */
    private static void hold(ViewState view, double relative, long from, long to) {
        for (long t = from; t <= to; t++) {
            view.update(at(relative), t);
        }
    }

    /** 进世界时按当时高度直接定状态：不播渐变。 */
    @Test
    void initialisesToTheCurrentHeightWithoutFading() {
        ViewState view = machine();
        view.update(at(200.0), 0L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        assertEquals(1.0f, view.progress(), 1.0e-6f, "进世界就该直接到位，不许从 0 渐入");
        assertFalse(view.transitioning());

        view.forget();
        view.update(at(10.0), 1000L);
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertEquals(0.0f, view.progress(), 1.0e-6f, "忘了一次，回到近景段不该带尾巴");
        assertFalse(view.transitioning(), "换维度/进世界不许带着上一次的渐变");
        assertFalse(ViewState.HIDE_REAL_BLOCKS, "不在沙盘里，mixin 开关必须是关的");

        // 首帧在缓冲带高端也先用近景，直到高度超过入口。
        ViewState buffered = machine();
        buffered.update(at(119.0), 0L);
        assertEquals(ViewState.Phase.NEAR, buffered.phase());
        assertEquals(0.0f, buffered.progress(), 1.0e-6f);
    }

    @Test
    void configuredFractionalEntryAppliesOnTheFirstFrameAndAfterReload() {
        double[] entry = {120.5D};
        ViewState view = new ViewState(() -> entry[0], 400L, 300L);
        view.update(at(120.5D), 0L);
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertNull(view.phaseAtHeight(120.5D));
        assertEquals(ViewState.Phase.OVERVIEW, view.phaseAtHeight(120.51D));

        entry[0] = 119.25D;
        view.update(at(120.5D), 1L);
        assertEquals(ViewState.Phase.OVERVIEW, view.candidate());
        assertNull(view.phaseAtHeight(79.5D));
        assertEquals(ViewState.Phase.NEAR, view.phaseAtHeight(79.49D));

        view.forget();
        view.update(at(120.5D), 2L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        assertFalse(view.transitioning());
    }

    @Test
    void minimumEntryKeepsAReachableExitBelowIt() {
        ViewState view = new ViewState(() -> 2.0D, 400L, 300L);
        assertEquals(4.0D / 3.0D, view.nearBelow());
        assertEquals(ViewState.Phase.NEAR, view.phaseAtHeight(1.0D));
        assertNull(view.phaseAtHeight(1.5D));
        assertEquals(ViewState.Phase.OVERVIEW, view.phaseAtHeight(2.01D));
    }

    /** G40 第一条：候选俯瞰要连续挂 400 ms 才切，399 ms 还不动。 */
    @Test
    void overviewNeedsTheFullDwell() {
        ViewState view = machine();
        view.update(at(10.0), -1L);
        view.update(at(121.0), 0L);            // 候选俯瞰从 t=0 开始挂
        hold(view, 121.0, 1L, 399L);           // 已挂满 399 ms
        assertEquals(ViewState.Phase.NEAR, view.phase(), "399 ms 之前都不该切");
        assertEquals(0.0f, view.progress(), 1.0e-6f);
        assertFalse(view.transitioning(), "没开始切就不该在渐变");

        view.update(at(121.0), 400L);          // 挂满 400 ms
        assertTrue(view.transitioning(), "挂满 400 ms 就该起渐变");
        assertEquals(0.0f, view.progress(), 1.0e-6f, "渐变刚起步，进度还是 0");

        hold(view, 121.0, 401L, 700L);         // 300 ms 渐变走完
        assertEquals(ViewState.Phase.OVERVIEW, view.phase(), "渐变走完就是俯瞰段");
        assertEquals(1.0f, view.progress(), 1.0e-6f);
        assertFalse(view.transitioning());
    }

    /** G40 第二条：80 ~ 120 是缓冲带，什么都不算候选，保持原状态。 */
    @Test
    void theBufferBandKeepsTheCurrentState() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        hold(view, 94.0, 1L, 2000L);
        assertEquals(ViewState.Phase.NEAR, view.phase(), "缓冲带不能把近景段改成别的");

        hold(view, 121.0, 2001L, 3000L);       // 到俯瞰段
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        hold(view, 94.0, 3001L, 6000L);        // 又落回缓冲带，挂着不动
        assertEquals(ViewState.Phase.OVERVIEW, view.phase(), "俯瞰段也要扛住缓冲带");
        assertEquals(1.0f, view.progress(), 1.0e-6f, "缓冲带不改变进度");
    }

    /** G40 第三条：候选近景连续挂 400 ms 就切回近景。 */
    @Test
    void nearNeedsTheFullDwell() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        hold(view, 121.0, 1L, 1000L);          // 进俯瞰段
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());

        hold(view, 79.0, 1001L, 1400L);        // 已挂满 399 ms
        assertEquals(ViewState.Phase.OVERVIEW, view.phase(), "399 ms 之内都还不该切回近景");
        view.update(at(79.0), 1401L);
        assertTrue(view.transitioning(), "挂满 400 ms 就该切回近景");
        hold(view, 79.0, 1402L, 1701L);
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertEquals(0.0f, view.progress(), 1.0e-6f);
    }

    /**
     * 工单 G40 举的样本 {@code y=100}：海平面 66 下相对高度只有 34，{@code < 80} 本身就是近景候选，
     * 不是缓冲带。按公式实现，这里把两种口径都钉住：100 属于近景候选，真正落在缓冲带的是 y≈160。
     */
    @Test
    void belowTheBufferIsANearCandidateNotABuffer() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        hold(view, 121.0, 1L, 1000L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        hold(view, 34.0, 1001L, 1401L);        // 400 ms 停留到点，开始渐出
        hold(view, 34.0, 1402L, 1701L);        // 300 ms 渐变走完
        assertEquals(ViewState.Phase.NEAR, view.phase(), "y=100 在 sea+80 之下，属于近景候选");
    }

    /** G40 第四条：渐变 300 ms 之内条件翻回来，从当前进度往回走，不跳回起点；停留计时清零。 */
    @Test
    void reversesFromTheCurrentProgress() {
        ViewState view = machine();
        view.update(at(10.0), -1L);
        view.update(at(150.0), 0L);            // 候选俯瞰
        hold(view, 150.0, 1L, 400L);           // t=400 起渐变
        assertTrue(view.transitioning());

        view.update(at(150.0), 550L);          // 渐变走了 150/300
        assertEquals(0.5f, view.progress(), 0.02f, "150/300 应该过半");
        assertTrue(view.transitioning());

        // 条件翻回近景：从当前进度往回走
        view.update(at(10.0), 551L);
        float turnedAt = view.progress();
        assertTrue(turnedAt > 0.49f && turnedAt < 0.52f, "反向起点要在 0.5 附近，实际 " + turnedAt);
        assertTrue(view.transitioning(), "反向也要 300 ms 走完");

        hold(view, 10.0, 552L, 700L);          // 反向走到一半
        float halfway = view.progress();
        assertTrue(halfway > 0.2f && halfway < 0.3f, "反向途中进度要接着往下走，实际 " + halfway);
        assertFalse(view.shouldHideRealBlocks(), "渐变中途不许藏真方块");

        hold(view, 10.0, 701L, 851L);          // 551 + 300 = 851 走完
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertEquals(0.0f, view.progress(), 1.0e-6f, "反向渐变走到底就是近景段");
        assertFalse(view.transitioning());

        // 停留计时清零：得重新挂满 400 ms 才会再切
        hold(view, 150.0, 852L, 1251L);        // 已挂满 399 ms
        assertEquals(ViewState.Phase.NEAR, view.phase(), "反向刚结束，停留计时必须从零算");
        view.update(at(150.0), 1252L);
        assertTrue(view.transitioning(), "重新挂满 400 ms 才该再切");
    }

    @Test
    void handoffFollowsDescentAndReversalWithoutInterpolatingTheOffSentinel() {
        ViewState view = machine();
        view.update(at(200), 0L);
        assertEquals(0.0f, SeamMask.nearWeight(view.progress()));
        view.update(at(20), 1L);
        view.update(at(20), 401L);
        view.update(at(20), 476L);
        assertEquals(0.25f, SeamMask.nearWeight(view.progress()), 1.0e-6f);
        assertFalse(view.shouldHideRealBlocks());
        view.update(at(200), 551L);
        assertEquals(0.5f, SeamMask.nearWeight(view.progress()), 1.0e-6f);
        view.update(at(200), 701L);
        assertEquals(0.25f, SeamMask.nearWeight(view.progress()), 1.0e-6f);
        view.update(at(20), 701L);
        assertEquals(0.25f, SeamMask.nearWeight(view.progress()), 1.0e-6f);
        view.update(at(20), 1001L);
        assertEquals(1.0f, SeamMask.nearWeight(view.progress()));
        view.forget();
        view.update(at(200), 1002L);
        assertEquals(0.0f, SeamMask.nearWeight(view.progress()));
        assertFalse(view.transitioning());
    }

    /** force 是调试手段：不等 400 ms 停留，下一帧就起渐变。 */
    @Test
    void forceSkipsTheDwell() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        view.force(ViewState.Phase.OVERVIEW);
        assertEquals(ViewState.Phase.OVERVIEW, view.forced());
        view.update(at(10.0), 1L);
        assertTrue(view.transitioning(), "force 后立刻起渐变，不等停留");
        hold(view, 10.0, 2L, 301L);            // 300 ms 渐变走完（不解除 force）
        assertEquals(ViewState.Phase.OVERVIEW, view.phase(), "force 期间渐变照样走完");
        assertEquals(1.0f, view.progress(), 1.0e-6f);

        // 解除 force 之后回到自动：人还在低空，条件翻回来就又往回走
        view.clearForce();
        assertNull(view.forced());
        hold(view, 10.0, 302L, 1005L);         // 停留 400 + 渐变 300 都走完
        assertEquals(ViewState.Phase.NEAR, view.phase(), "退自动后按实际高度落回近景");
        assertEquals(0.0f, view.progress(), 1.0e-6f);
    }

    /** G41：一个进度派生所有档位，snapshot 和直接问值必须一致（/worldbox view info 打的就是 snapshot）。 */
    @Test
    void oneProgressDrivesEverything() {
        ViewState view = machine();
        view.update(at(10.0), -1L);
        view.update(at(150.0), 0L);
        hold(view, 150.0, 1L, 400L);

        for (long t = 400L; t <= 700L; t++) {
            view.update(at(150.0), t);
            ViewState.Snapshot snap = view.snapshot(t, SEAM_RADIUS);
            assertEquals(view.progress(), snap.progress(), 1.0e-6f, "progress 对不上 @" + t);
            assertEquals(view.phase(), snap.phase(), "phase 对不上 @" + t);
            assertEquals(view.transitioning(), snap.transitioning(), "transitioning 对不上 @" + t);
            assertEquals(view.dwellHeldMillis(t), snap.dwellHeldMillis(), "停留计时对不上 @" + t);
            assertEquals(view.pixelScale(), snap.pixelScale(), "像素 scale 对不上 @" + t);
            assertEquals(view.quantize(), snap.quantize(), 1.0e-6f, "量化对不上 @" + t);
            assertEquals(view.gridWidth(), snap.gridWidth(), "格宽对不上 @" + t);
            assertEquals(view.seamStart(SEAM_RADIUS), snap.seamStart(), 1.0e-4f, "SeamStart 对不上 @" + t);
            assertEquals(view.sinkDepth(), snap.sinkDepth(), 1.0e-6f, "SinkDepth 对不上 @" + t);
            assertEquals(view.shouldHideRealBlocks(), snap.hideRealBlocks(), "真方块显隐对不上 @" + t);
        }
    }

    /** G41/G45：端点（progress=0/1）和中间值的派生表。 */
    @Test
    void derivedValuesAtBothEnds() {
        float radius = SEAM_RADIUS;

        ViewState near = machine();
        near.update(at(10.0), 0L);
        assertEquals(1, near.pixelScale(), "近景 scale=1");
        assertEquals(0.0f, near.quantize(), 1.0e-6f, "近景不量化");
        assertEquals(ViewState.NEAR_GRID, near.gridWidth(), "近景 V=1");
        assertEquals(SeamMask.fadeStart(radius), near.seamStart(radius), 1.0e-4f, "近景 SeamStart=0.6R");
        assertEquals(SeamMask.SINK_DEPTH, near.sinkDepth(), 1.0e-6f, "近景 SinkDepth=0.15");
        assertFalse(near.shouldHideRealBlocks(), "近景照画真方块");

        ViewState overview = machine();
        overview.update(at(200.0), 0L);
        assertEquals(4, overview.pixelScale(), "俯瞰 scale=4");
        assertEquals(1.0f, overview.quantize(), 1.0e-6f, "俯瞰量化 1");
        assertEquals(ViewState.OVERVIEW_GRID, overview.gridWidth(), "俯瞰 V=4");
        assertTrue(overview.seamStart(radius) <= -1.0E5f,
                "俯瞰 SeamStart 得推到无穷远，实际 " + overview.seamStart(radius));
        assertEquals(0.0f, overview.sinkDepth(), 1.0e-6f, "俯瞰不啃格");
        assertTrue(overview.shouldHideRealBlocks(), "俯瞰段藏真方块");

        // 中间：接缝起点平顺插值，下压随进度收敛
        ViewState mid = machine();
        mid.update(at(10.0), -1L);
        mid.update(at(150.0), 0L);
        hold(mid, 150.0, 1L, 400L);
        mid.update(at(150.0), 550L);
        float p = mid.progress();
        assertEquals(0.5f, p, 0.02f);
        float expectedStart = SeamMask.fadeStart(radius) + (ViewState.SEAM_OFF - SeamMask.fadeStart(radius)) * p;
        assertEquals(expectedStart, mid.seamStart(radius), 1.0e-3f);
        assertEquals(SeamMask.SINK_DEPTH * (1.0f - p), mid.sinkDepth(), 1.0e-5f);
        assertEquals(3, mid.pixelScale(), "progress=0.5 时 scale=1+round(3*0.5)=3");
        assertTrue(mid.seamStart(radius) < SeamMask.fadeStart(radius), "过渡段接缝要往远处推");
        assertTrue(mid.seamStart(radius) > ViewState.SEAM_OFF, "过渡段接缝要小于无穷远");
    }

    /**
     * Item 88 / G103：{@code forget()}（换维度 / 重进世界）必须连 force 一起清掉。
     *
     * <p>原来的 bug：调试脚本发了 {@code /worldbox view force overview} 忘了收尾，
     * {@code forget()} 只重置进度、不清 forced，玩家回到近景相机高度仍按 forced 跑俯瞰——
     * 真方块全被藏、精灵按 4 倍格宽画，屏幕上一片巨大的像素房子。</p>
     */
    @Test
    void forgetClearsTheForcedViewAndRejudgesByHeight() {
        ViewState view = machine();
        // 先按近景高度起步，然后被强制成俯瞰段并跑满
        view.update(at(10.0), 0L);
        view.force(ViewState.Phase.OVERVIEW);
        assertEquals(ViewState.Phase.OVERVIEW, view.forced());
        hold(view, 150.0, 1L, 700L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase(), "force 后该立刻开始切俯瞰");
        assertTrue(view.shouldHideRealBlocks());

        // 换维度 / 重进世界：force 失效，回 auto
        view.forget();
        assertNull(view.forced(), "forget() 必须连 forced 一起清，否则下一个维度还被按住");
        assertEquals(0.0f, view.progress(), 1.0e-6f, "换维度不该带着上一次的渐变尾巴");

        // 回到近景相机高度（工单现场：69.6，海平面 66，relative 3.6）：按高度重判，判 NEAR
        view.update(at(3.6), 1000L);
        assertEquals(ViewState.Phase.NEAR, view.phase(), "forget 之后必须按当时高度重判，不该还在俯瞰");
        assertEquals(ViewState.SCALE_NEAR, view.pixelScale(), "近景段 scale 必须是 1（否则精灵被放大）");
        float radius = SEAM_RADIUS;
        assertEquals(SeamMask.fadeStart(radius), view.seamStart(radius), 1.0e-3f,
                "近景接缝该回到 0.6R 附近，不该留在 -1e6 的俯瞰值");
        assertFalse(view.shouldHideRealBlocks(), "近景段必须照画真方块，不能藏");

        // 高处的下一个维度照样按高度判到俯瞰：说明清 force 不是「永远关掉视角档」，只是不再粘住
        ViewState elsewhere = machine();
        elsewhere.update(at(200.0), 2000L);
        assertEquals(ViewState.Phase.OVERVIEW, elsewhere.phase());
        assertNull(elsewhere.forced());
    }

    /** 高停留缓冲带里被 force 的档，forget 之后不该靠残留 forced 顶住。 */
    @Test
    void forgetDropsForceEvenWhenTheCameraIsInTheBufferBand() {
        ViewState view = machine();
        view.update(at(200.0), 0L);
        view.force(ViewState.Phase.OVERVIEW);
        view.forget();

        // 清除强制后，缓冲带未超过入口阈值，首帧使用近景。
        view.update(at(119.0), 100L);
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertNull(view.forced());
    }

    /** 真方块只在「progress 满 1 且不在渐变」时藏。 */
    @Test
    void hidesRealBlocksOnlyWhenSettled() {
        ViewState view = machine();
        view.update(at(10.0), -1L);
        view.update(at(150.0), 0L);
        hold(view, 150.0, 1L, 400L);
        for (long t = 401L; t <= 700L; t++) {
            view.update(at(150.0), t);
            if (view.transitioning()) {
                assertFalse(view.shouldHideRealBlocks(), "渐变途中不许藏真方块 @" + t);
                assertFalse(ViewState.HIDE_REAL_BLOCKS, "静态开关也得跟着关 @" + t);
            }
        }
        assertTrue(view.shouldHideRealBlocks());
        assertTrue(ViewState.HIDE_REAL_BLOCKS, "每帧 publish 要把静态开关写好");
        assertTrue(ViewState.hiddenLayerCalls.get() >= 0L);
    }
}
