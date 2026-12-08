package com.yumo233.worldbox.client.ui;

import java.util.List;

/**
 * 对局设置界面按钮的命中判定：纯几何，不碰 AUI / Minecraft 类型，纯单测就能钉死。
 *
 * <p>为什么要自己算：AUI 的 click 事件在真机上点按钮不触发（{@code mcadb tap} 走 screen-event 层返回
 * false，玩家真手点也一样），所以 {@link GameSetupScreen} 拿 DOM 包围盒自己判命中，脚本与真人鼠标
 * 走同一份判定（2026-12-08 主人拍板）。</p>
 */
public final class SetupHitTest {

    /** 一个可点区域的屏幕矩形（GUI 像素，左上角原点）。 */
    public record Box(String id, double x, double y, double width, double height) {

        public boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
    }

    private SetupHitTest() {
    }

    /**
     * 返回 (x, y) 命中的 id；一个都没命中返回 {@code null}（调用方要把这次点击交回 AUI / 原版处理）。
     *
     * <p>倒序遍历：DOM 里靠后的元素盖在上面，命中判定也就该先问它。宽高非正的区域不可点。</p>
     */
    public static String hit(List<Box> boxes, double x, double y) {
        if (boxes == null) {
            return null;
        }
        for (int i = boxes.size() - 1; i >= 0; i--) {
            Box box = boxes.get(i);
            if (box == null || box.width() <= 0 || box.height() <= 0) {
                continue;
            }
            if (box.contains(x, y)) {
                return box.id();
            }
        }
        return null;
    }
}
