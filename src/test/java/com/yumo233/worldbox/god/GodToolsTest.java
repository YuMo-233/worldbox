package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * M5 门禁 M5-3 的权限判定单测：{@link GodTools#allowed(int)} 和状态文本。
 */
class GodToolsTest {

    @Test
    void onlyPermissionTwoAndAboveMayTouchTheWorld() {
        assertFalse(GodTools.allowed(-1));
        assertFalse(GodTools.allowed(0), "普通玩家不能动世界");
        assertFalse(GodTools.allowed(1), "1 级也不行");
        assertTrue(GodTools.allowed(GodTools.REQUIRED_PERMISSION));
        assertTrue(GodTools.allowed(3));
        assertTrue(GodTools.allowed(4));
    }

    @Test
    void denyMessageIsExact() {
        assertEquals("只有裁判能动这个世界", GodTools.DENY_MESSAGE);
    }

    @Test
    void statusLineMatchesGateFormat() {
        SculptPlan.Result result = SculptPlan.plan(256, 128, 128, 2, SculptPlan.Mode.RAISE, 3,
                40, 95, (x, z) -> 70, SculptPlan.NOTHING_FORBIDDEN);

        String line = GodTools.status(true, 3, result, 7);
        assertTrue(line.contains("allowed=true"), line);
        assertTrue(line.contains("undoDepth=3"), line);
        assertTrue(line.contains("lastSculpt=raise@128,128 r=2 cols="), line);
        assertTrue(line.contains("clamped=0"), line);
        assertTrue(line.contains("skipped=0"), line);
        assertTrue(line.contains("heightmapSeq=7"), line);

        String empty = GodTools.status(false, 0, null, 0);
        assertTrue(empty.contains("allowed=false"), empty);
        assertTrue(empty.contains("undoDepth=0"), empty);
        assertTrue(empty.contains("lastSculpt=none"), empty);
        assertTrue(empty.contains("heightmapSeq=0"), empty);
    }
}