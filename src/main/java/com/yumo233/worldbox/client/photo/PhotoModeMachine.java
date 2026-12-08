package com.yumo233.worldbox.client.photo;

/**
 * 拍照 / 标点两个模式的状态机（工单 item 121 §1.2 / §1.3）。
 *
 * <p>三态：{@link Mode#OFF}（正常游玩）、{@link Mode#PHOTO}（取景框，左键拍）、
 * {@link Mode#PIN}（取景框，左键落点）。右键一律退出。纯 Java，不碰输入设备也不碰渲染，
 * 单测直接喂 {@link #button(int)} 断言迁移与动作（G263）。</p>
 *
 * <p>左键在拍照模式给 {@code capture=true}，在标点模式给 {@code placePin=true}；
 * 右键给 {@code exit=true} 并回到 {@code OFF}。其它键不改变状态、不产生动作。</p>
 */
public final class PhotoModeMachine {

    /** 鼠标左键（GLFW 的 0）。 */
    public static final int LEFT = 0;

    /** 鼠标右键（GLFW 的 1）。 */
    public static final int RIGHT = 1;

    public enum Mode {
        OFF,
        PHOTO,
        PIN
    }

    /**
     * 一次状态迁移的结果。
     *
     * @param mode     迁移后的模式
     * @param capture  这次要不要拍照
     * @param placePin 这次要不要落标点
     * @param exit     这次是不是从某个模式退回 {@code OFF}
     */
    public record Step(Mode mode, boolean capture, boolean placePin, boolean exit) {}

    private Mode mode = Mode.OFF;

    public Mode mode() {
        return mode;
    }

    public boolean active() {
        return mode != Mode.OFF;
    }

    /** 进模式（聊天框点「标点」/「拍照」）。传 {@code OFF} 等同退出。 */
    public Step enter(Mode target) {
        if (target == null || target == Mode.OFF) {
            return exit();
        }
        mode = target;
        return new Step(mode, false, false, false);
    }

    /** 右键退出；本来就不在模式里时 {@code exit=false}，不重复触发回聊天框。 */
    public Step exit() {
        boolean wasActive = mode != Mode.OFF;
        mode = Mode.OFF;
        return new Step(mode, false, false, wasActive);
    }

    /** 按一次鼠标键；只认左/右，其它键原样返回。 */
    public Step button(int glfwButton) {
        if (mode == Mode.OFF) {
            return new Step(mode, false, false, false);
        }
        if (glfwButton == RIGHT) {
            return exit();
        }
        if (glfwButton == LEFT) {
            return new Step(mode, mode == Mode.PHOTO, mode == Mode.PIN, false);
        }
        return new Step(mode, false, false, false);
    }
}
