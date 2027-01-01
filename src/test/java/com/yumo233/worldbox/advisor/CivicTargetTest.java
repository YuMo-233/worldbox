package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class CivicTargetTest {
    @Test
    void photoReferenceWithoutAttachmentCannotFallBackToLocalWork() {
        for (String words : List.of("请在图上种田", "请去截图里收麦", "请在这张照片上的地块伐木")) {
            var problem = assertThrows(IllegalArgumentException.class, () -> CivicTarget.capture(words, List.of()));
            assertEquals("请把要取地点的照片附在这条消息里。", problem.getMessage(), words);
        }
    }

    @Test
    void mapWordingAloneDoesNotRequireAnAttachment() {
        assertNull(CivicTarget.capture("请在地图上种田", List.of()));
        assertNull(CivicTarget.capture("请在城边种田", List.of()));
    }
}
