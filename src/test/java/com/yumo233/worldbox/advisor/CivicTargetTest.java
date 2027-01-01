package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import com.yumo233.worldbox.sim.CivicArea;
import org.junit.jupiter.api.Test;

class CivicTargetTest {
    @Test
    void photoReferenceWithoutAttachmentCannotFallBackToLocalWork() {
        for (String words : List.of("请在图上种田", "请去截图里收麦", "请在这张照片上的地块伐木",
                "请在照片里的这一格采矿")) {
            var problem = assertThrows(IllegalArgumentException.class, () -> CivicTarget.capture(words, List.of()));
            assertEquals("请把要取地点的照片附在这条消息里。", problem.getMessage(), words);
        }
    }

    @Test
    void mapWordingAloneDoesNotRequireAnAttachment() {
        assertNull(CivicTarget.capture("请在地图上种田", List.of()));
        assertNull(CivicTarget.capture("请在城边种田", List.of()));
        assertNull(CivicTarget.capture("请让我点击的这座城种田", List.of()));
    }

    @Test
    void coordinatesAndPhotoCannotNameDifferentSources() {
        for (String words : List.of("在照片里种田，坐标：12，34", "看截图里（12、34）去砍树")) {
            var problem = assertThrows(IllegalArgumentException.class, () -> CivicTarget.capture(words, List.of()));
            assertEquals("这条消息指向多个地点，请只指定一个点或附上一张目标照片。", problem.getMessage(), words);
        }
    }

    @Test
    void explicitBoxRefusesEvenWhenAnotherTargetIsGiven() {
        for (String words : List.of("在我刚圈的地上种田", "在选区收麦", "圈出一块地采矿",
                "去框选的地方伐木，坐标是（10，20）", "在照片里我圈起来的那片收麦")) {
            assertTrue(CivicTarget.removedSelection(words), words);
            var problem = assertThrows(IllegalArgumentException.class, () -> CivicTarget.capture(words, List.of()));
            assertEquals("圈地功能已取消，请在地图上点选地面，或拍下目标格。", problem.getMessage(), words);
        }
    }

    @Test
    void ordinaryPlaceReferencesAreNotBoxSelections() {
        for (String words : List.of("在这片地种田", "去那片地收麦", "请在这个点采矿", "请在图上种田")) {
            assertFalse(CivicTarget.removedSelection(words), words);
        }
    }

    @Test
    void spokenPlaceReferencesUseTheSelectedGridCell() {
        var board = new CivicTarget.Board(null, 1, 128);
        var area = new CivicArea("POINT", 12, 34, 12, 34);
        var selection = new CivicTarget.Selection(board, area, 0);
        long beforeExpiry = TimeUnit.MINUTES.toNanos(2) - 1;
        for (String words : List.of("就在那造一个建筑去挖矿", "我点击的这个地方")) {
            assertEquals(area, CivicTarget.capture(words, List.of(), () -> board, selection, beforeExpiry), words);
        }
        assertNull(CivicTarget.capture("就在那个建筑附近造矿场", List.of(), () -> board, selection, beforeExpiry));
    }

    @Test
    void aClickExpiresAfterTwoMinutesAndCannotCrossBoards() {
        var board = new CivicTarget.Board(null, 1, 128);
        var nextBoard = new CivicTarget.Board(null, 2, 128);
        var selection = new CivicTarget.Selection(board, new CivicArea("POINT", 12, 34, 12, 34), 0);
        String words = "就在那造一个建筑去挖矿";
        String expected = "没有可用的地块，请在地图上点选地面，或拍下目标格。";
        var expired = assertThrows(IllegalArgumentException.class,
                () -> CivicTarget.capture(words, List.of(), () -> board, selection, TimeUnit.MINUTES.toNanos(2)));
        var changedBoard = assertThrows(IllegalArgumentException.class,
                () -> CivicTarget.capture(words, List.of(), () -> nextBoard, selection, 0));
        var missing = assertThrows(IllegalArgumentException.class,
                () -> CivicTarget.capture(words, List.of(), () -> board, null, 0));
        assertEquals(expected, expired.getMessage());
        assertEquals(expected, changedBoard.getMessage());
        assertEquals(expected, missing.getMessage());
    }

    @Test
    void anotherPlaceDoesNotReuseTheSelectedGridCell() {
        var board = new CivicTarget.Board(null, 1, 128);
        var selection = new CivicTarget.Selection(board, new CivicArea("POINT", 12, 34, 12, 34), 0);
        for (String words : List.of("在别的地方造矿场", "我的意思是去别的地方再建一座城")) {
            assertNull(CivicTarget.capture(words, List.of()), words);
            assertNull(CivicTarget.capture(words, List.of(), () -> board, selection, 0), words);
        }
        var problem = assertThrows(IllegalArgumentException.class, () -> CivicTarget.capture(
                "去别的地方造，不用我点击的这个地方", List.of(), () -> board, selection, 0));
        assertEquals("这条消息指向多个地点，请只指定一个点或附上一张目标照片。", problem.getMessage());
        assertEquals(new CivicArea("POINT", 50, 60, 50, 60),
                CivicTarget.capture("去别的地方造，坐标（50，60）", List.of(), () -> board, selection, 0));
    }
}
