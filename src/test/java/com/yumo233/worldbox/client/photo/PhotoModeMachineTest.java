package com.yumo233.worldbox.client.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.photo.PhotoModeMachine.Mode;
import com.yumo233.worldbox.client.photo.PhotoModeMachine.Step;

/**
 * 拍照 / 标点模式的状态迁移（工单 item 121 §1.2 / §1.3 / G263）。
 *
 * <p>只钉状态与动作，不碰截图源——真正截图那一步在 {@link PhotoCaptureTest} 里用假源验。</p>
 */
class PhotoModeMachineTest {

    @Test
    void startsOffAndIgnoresClicks() {
        PhotoModeMachine machine = new PhotoModeMachine();

        assertEquals(Mode.OFF, machine.mode());
        assertFalse(machine.active());

        Step left = machine.button(PhotoModeMachine.LEFT);
        assertEquals(Mode.OFF, left.mode());
        assertFalse(left.capture());
        assertFalse(left.placePin());
        assertFalse(left.exit());
    }

    @Test
    void enterPhotoThenLeftCaptures() {
        PhotoModeMachine machine = new PhotoModeMachine();

        Step entered = machine.enter(Mode.PHOTO);
        assertEquals(Mode.PHOTO, entered.mode());
        assertFalse(entered.capture(), "进模式本身不拍照");
        assertTrue(machine.active());

        Step clicked = machine.button(PhotoModeMachine.LEFT);
        assertEquals(Mode.PHOTO, clicked.mode());
        assertTrue(clicked.capture());
        assertFalse(clicked.placePin());
        assertFalse(clicked.exit());
        // 拍完还留在取景框里，等玩家右键退出
        assertEquals(Mode.PHOTO, machine.mode());
    }

    @Test
    void rightClickExitsPhoto() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PHOTO);

        Step step = machine.button(PhotoModeMachine.RIGHT);

        assertEquals(Mode.OFF, step.mode());
        assertTrue(step.exit());
        assertFalse(step.capture());
        assertFalse(machine.active());
    }

    @Test
    void enterPinThenLeftPlacesPin() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PIN);

        Step step = machine.button(PhotoModeMachine.LEFT);

        assertEquals(Mode.PIN, step.mode());
        assertTrue(step.placePin());
        assertFalse(step.capture());
        assertFalse(step.exit());
        assertEquals(Mode.PIN, machine.mode());
    }

    @Test
    void rightClickExitsPin() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PIN);

        Step step = machine.button(PhotoModeMachine.RIGHT);

        assertEquals(Mode.OFF, step.mode());
        assertTrue(step.exit());
        assertFalse(step.placePin());
    }

    @Test
    void middleButtonDoesNothing() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PHOTO);

        Step step = machine.button(2);

        assertEquals(Mode.PHOTO, step.mode());
        assertFalse(step.capture());
        assertFalse(step.placePin());
        assertFalse(step.exit());
    }

    @Test
    void exitWhenOffDoesNotReopenChat() {
        PhotoModeMachine machine = new PhotoModeMachine();

        Step step = machine.exit();

        assertEquals(Mode.OFF, step.mode());
        assertFalse(step.exit(), "本来就不在模式里，不该触发回聊天框");
    }

    @Test
    void enterOffIsExit() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PHOTO);

        Step step = machine.enter(Mode.OFF);

        assertEquals(Mode.OFF, step.mode());
        assertTrue(step.exit());
    }

    @Test
    void enterNullIsExit() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PIN);

        Step step = machine.enter(null);

        assertEquals(Mode.OFF, step.mode());
        assertTrue(step.exit());
    }

    @Test
    void switchingModeFromPhotoToPinKeepsActive() {
        PhotoModeMachine machine = new PhotoModeMachine();
        machine.enter(Mode.PHOTO);

        machine.enter(Mode.PIN);

        assertEquals(Mode.PIN, machine.mode());
        assertTrue(machine.active());
    }
}
