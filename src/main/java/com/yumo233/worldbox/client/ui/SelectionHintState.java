package com.yumo233.worldbox.client.ui;

/**
 * 选中面板那行上手引导的一次性状态（item 255）。
 *
 * <p>规则一句话：本次进沙盘还没选过任何城市 / 军队、而且现在也没选中，就把
 * 「左键点城 / 军队，Tab 切城」这行摆在面板标题下面；只要选过一次，这行就再也不出现。</p>
 *
 * <p>状态只活在客户端内存里，不进服务端快照、不落盘：重进沙盘时由
 * {@link SandboxHud} 调 {@link #reset()} 清一次，引导重新给一遍。</p>
 */
public final class SelectionHintState {

    private static boolean everSelected;

    private SelectionHintState() {}

    /** 本次会话里选过一次城 / 军队没有。 */
    public static boolean everSelected() {
        return everSelected;
    }

    /** 记下「选过一次」，引导行从此不再出现。 */
    public static void markSelected() {
        everSelected = true;
    }

    /** 重进沙盘时清一次，引导重新给一遍。 */
    public static void reset() {
        everSelected = false;
    }

    /**
     * 引导行现在该不该露。
     *
     * @param hasSelection 当前选中类型是不是城 / 军队
     */
    public static boolean shouldShow(boolean hasSelection) {
        return !everSelected && !hasSelection;
    }
}
