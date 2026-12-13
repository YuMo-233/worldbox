package com.yumo233.worldbox.command;

/**
 * 沙盘里发给玩家的<b>操作提示文案</b>（Item 255 收敛到一处）。
 *
 * <p><b>为什么单拎一个类</b>：文案必须跟真实按键对得上，而「真实按键」散在客户端好几个类里
 * （{@code SandboxCameraController} 抢滚轮升降视角、{@code SandboxInputHandler} 右键拖平移 +
 * Tab 切城、{@code DiplomacyKeys} B、{@code GameSetupKeys} J、{@code MapLayerKeys} X）。
 * 以前这句话是 {@code WorldBoxCommands} 里的一个私有常量，写错了没有任何东西会红；
 * 现在它是 public 的、有单测钉着（{@code SandboxHintsTest}），改按键不改文案就红。</p>
 *
 * <p><b>对照关系</b></p>
 * <ul>
 *   <li>滚轮给的是<b>视角高度</b>，不是时间速度：{@code SandboxCameraController.onMouseScrolling}
 *       {@code setCanceled(true)} 之后改的是相机高度（ADR 0016 §1）。</li>
 *   <li>时间速度只有 {@code /worldbox speed} 一条路，所以它<b>不写进按键那行</b>，
 *       单独一行，免得玩家继续找那个不存在的滚轮调速。</li>
 * </ul>
 */
public final class SandboxHints {

    /** 俯瞰段的手势与快捷键：只有真的按得出来的东西。 */
    public static final String GOD_KEYBINDINGS = "WASD 移动 · 滚轮升降视角 · 右键拖平移 · Tab 切城 · B 外交 · J 开局设置 · X 图层";

    /** 时间速度单独一行：它不是按键。 */
    public static final String GOD_SPEED_HINT = "时间速度：/worldbox speed <0|1|2|4|8>";

    private SandboxHints() {}
}
