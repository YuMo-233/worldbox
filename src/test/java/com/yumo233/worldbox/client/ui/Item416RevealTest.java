package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Item 416：王座栏 / 联盟图例的 hover 展开必须落在设计语言 D5 的红线内，且减少动效时直达终态。
 *
 * <p>两条硬判据，都可机验：</p>
 * <ul>
 *   <li>展开时长 ≤150ms —— {@link HudReveal#DURATION_MS} 必须落在 80-150ms 反馈带内（上限 200ms）；</li>
 *   <li>{@code /worldbox ui motion off}（减少动效）时一帧到终态，不做缓动。</li>
 * </ul>
 *
 * <p>王座（{@code RoyalHud}）与图例（{@code MapLayerHud}）的 hover 展开都复用这一套 {@link HudReveal}，
 * 所以这里把时长与回退钉死，等于同时钉住两处。</p>
 */
class Item416RevealTest {

    @Test
    void duration_within_design_band_and_completes_within_150ms() {
        // 设计语言 D5：反馈动效 80-150ms，上限 200ms。王座 / 图例展开不许超过 150ms。
        assertTrue(HudReveal.DURATION_MS >= 80L && HudReveal.DURATION_MS <= 150L,
                "展开时长必须落在 80-150ms 反馈带内，当前 " + HudReveal.DURATION_MS + "ms");
        HudReveal reveal = new HudReveal();
        assertEquals(0.0d, reveal.update(true, 0L, true), 1e-9d, "起点必须是 0");
        // 150ms 这条红线内必然到达终态（缓动在 140ms 内走完）。
        assertEquals(1.0d, reveal.update(true, 150L, true), 1e-9d, "150ms 内必须完成展开");
        assertEquals(1.0d, reveal.update(true, HudReveal.DURATION_MS, true), 1e-9d);
    }

    @Test
    void reduced_motion_snaps_to_final_state() {
        // /worldbox ui motion off：不做缓动，一帧直达终态。
        HudReveal reveal = new HudReveal();
        assertEquals(1.0d, reveal.update(true, 1000L, false), 1e-9d, "减少动效展开必须直达终态");
        assertEquals(1.0d, reveal.progress(), 1e-9d);
        assertEquals(0.0d, reveal.update(false, 1001L, false), 1e-9d, "减少动效收起必须直达 0");
    }

    @Test
    void collapse_back_to_closed_state() {
        // hover 移出后收回 0，供「展开 → 收起」的截图差分用。
        // HudReveal 第一次 update 会把 startMs 记成当帧，得先给一个起点帧再推进。
        HudReveal reveal = new HudReveal();
        reveal.update(true, 0L, true);
        assertEquals(1.0d, reveal.update(true, HudReveal.DURATION_MS, true), 1e-9d);
        reveal.update(false, HudReveal.DURATION_MS, true);
        assertEquals(0.0d, reveal.update(false, HudReveal.DURATION_MS * 2L, true), 1e-9d);
    }
}
