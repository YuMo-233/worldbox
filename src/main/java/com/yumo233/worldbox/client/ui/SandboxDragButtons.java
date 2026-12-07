package com.yumo233.worldbox.client.ui;

/**
 * 俯瞰段的按键路由（ADR 0021）：<b>右键拖动 = 平移相机</b>，左键只做点选 / 放置预览。
 *
 * <p>纯常量与判断，不引用任何 {@code net.minecraft} 类，JUnit 直接喂 GLFW 键值
 * （{@code GLFW_MOUSE_BUTTON_LEFT=0} / {@code RIGHT=1} 是编译期常量，这里写死避免加载 GLFW）。</p>
 *
 * <p>左键仍然要进手势跟踪：4px 阈值用来区分「单击点选」与「拖动」，
 * 但越过阈值后<b>不平移</b>，松手也不点选（一次拖动不算一次点击）。</p>
 */
public final class SandboxDragButtons {

    /** GLFW 左键。 */
    public static final int LEFT = 0;
    /** GLFW 右键。 */
    public static final int RIGHT = 1;

    private SandboxDragButtons() {}

    /** 这个键要不要进「按下-拖动-松开」手势跟踪（左键点选 / 右键平移都要跟）。 */
    public static boolean gestureButton(int button) {
        return button == LEFT || button == RIGHT;
    }

    /** 这个键拖起来会不会平移相机：只有右键。 */
    public static boolean panButton(int button) {
        return button == RIGHT;
    }

    /** 松手（且没拖过）时这个键算不算一次「点选」：只有左键。 */
    public static boolean clickSelectButton(int button) {
        return button == LEFT;
    }
}
