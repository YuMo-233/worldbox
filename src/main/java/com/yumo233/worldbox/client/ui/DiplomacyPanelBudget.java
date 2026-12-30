package com.yumo233.worldbox.client.ui;

/**
 * 外交面板的竖直预算（item 177，G372）。
 *
 * <p>为什么单独一个类、而且不 import Minecraft / AUI：单测的 classpath 上没有 Minecraft
 * （{@code build.gradle} 里 gson 那段注释写过），引用 {@link DiplomacyScreen} 会编译失败
 * （{@code 无法访问 Screen}），所以算数部分拔出来当纯函数，测试才钉得住。
 * 同款先例：{@code OverlayBudget}、{@code CameraDragMath}。</p>
 *
 * <p>为什么高度必须 Java 下发、不能写在 CSS 里：AUI 1.3.2 的 {@code max-height} 只认裸长度，
 * {@code calc()} / {@code min()} 的 {@code numberValue()} 是 null，夹紧会被静默跳过
 * （{@code Size.java:578 clampContentExtent}），矮视口下面板就长到屏幕外面去。</p>
 */
final class DiplomacyPanelBudget {

    /** 竖直预算：{@code top} 是离视口顶的距离，{@code maxHeight} 是面板最大高度，单位逻辑 px。 */
    record Budget(int top, int maxHeight) {
        /** 面板底边（不含滚动条余量）。 */
        int bottom() {
            return top + maxHeight;
        }
    }

    private DiplomacyPanelBudget() {
    }

    static final int TITLE_PX = 17;
    static final int HEADER_GAP = 5;

    record Header(int title, int keys) {}

    /** 用标题行的内容宽，不能从上一帧被挤小的提示框反推。 */
    static Header header(double available, String title) {
        int room = Math.max(0, (int) Math.floor(available) - HEADER_GAP);
        int label = Math.min(room, (int) Math.ceil(SetupPresets.boldWidth(title, TITLE_PX)) + 1);
        return new Header(label, room - label);
    }

    /**
     * 矮档（vh ≤ 400，含云端 ui-shots 的 240）贴顶 8px 省地方；高分辨率档留 20px 不顶到状态条。
     * 保底 32px 是「再挤也要留一行」的下限：视口矮到连 8 + 32 + 8 都放不下时，
     * 保留一行可用比整体藏起来强（这种档位不在任何门禁里跑）。
     */
    static Budget vertical(int viewportHeight) {
        int top = viewportHeight <= 400 ? 8 : 20;
        int maxHeight = Math.max(32, Math.min(320, viewportHeight - top - 8));
        return new Budget(top, maxHeight);
    }
}
