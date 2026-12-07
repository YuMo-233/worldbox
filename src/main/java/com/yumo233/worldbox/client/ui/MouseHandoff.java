package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ViewState;

/**
 * 沙盘两段之间「鼠标交给谁」的纯逻辑（Item 146）。
 *
 * <p>主人口径：俯瞰段脱离鼠标（自由光标），近景段<em>完全交还原版</em>；两个方向各只在
 * <b>段切换那一帧</b>动一次光标，切换帧之外一个光标写操作都不发，禁止每帧轮询重试。</p>
 *
 * <p>本类只看「上一帧的段 → 这一帧的段」，两个方向各最多产出一次动作：</p>
 * <ul>
 *   <li>{@code NEAR → OVERVIEW} 且鼠标还抓着 → {@link Action#RELEASE_ONCE}（脱离鼠标）。</li>
 *   <li>{@code OVERVIEW → NEAR} 且鼠标自由 → {@link Action#GRAB_ONCE}（交还原版）。</li>
 * </ul>
 *
 * <p>为什么 NEAR 方向要补这一次 grab，而不是「什么都不做」：原版<strong>只在这些地方</strong>
 * 调 {@code MouseHandler.grabMouse()}——{@code Minecraft.setScreen(null)}（关界面 / 进世界，
 * 1.21.1 字节码 {@code Minecraft.setScreen} 里 screen==null 分支）、{@code MouseHandler.onPress}
 * （screen==null 且没抓时点一下才抓）、以及 {@code PauseScreen} 的「回到游戏」按钮。
 * 视角段切换只改状态机 phase、<b>不经过 setScreen</b>，所以原版不会在切段那一刻抓，
 * 不补这一下玩家从俯瞰滚回近景后鼠标就是不跟手的，得先点一下才恢复（体验回退）。
 * 补的仍是「交还原版」那一下：之后近景段我方一个光标操作都不发，抓没抓、什么时候抓全归原版。</p>
 *
 * <p>不引用 Minecraft：调用方把「在不在沙盘 / 有没有开界面 / 鼠标抓没抓着」传进来，
 * 这样「非切换帧不碰光标」是可单测的硬事实。</p>
 */
public final class MouseHandoff {

    /** 切换帧要做的光标动作。 */
    public enum Action {
        /** 什么都不做（绝大多数帧）。 */
        NONE,
        /** 放一次光标（俯瞰段脱离鼠标）。 */
        RELEASE_ONCE,
        /** 抓一次光标（近景段交还原版的那一下，只在切段帧发）。 */
        GRAB_ONCE
    }

    private MouseHandoff() {
    }

    /**
     * 段切换时该做哪一次光标动作。
     *
     * @param prev      上一帧的段（第一帧传 {@code null}，任何 {@code null} 都算「没切换」）
     * @param now       这一帧的段
     * @param inSandbox 现在在沙盘维度里
     * @param screenOpen 有没有开界面（开了界面光标归界面，谁都别碰）
     * @param grabbed   鼠标现在抓着没有
     */
    public static Action onPhaseChange(ViewState.Phase prev, ViewState.Phase now,
            boolean inSandbox, boolean screenOpen, boolean grabbed) {
        if (prev == null || now == null || prev == now) {
            return Action.NONE;
        }
        if (!inSandbox || screenOpen) {
            return Action.NONE;
        }
        if (prev == ViewState.Phase.NEAR && now == ViewState.Phase.OVERVIEW) {
            return grabbed ? Action.RELEASE_ONCE : Action.NONE;
        }
        // OVERVIEW → NEAR：只补交还那一次，之后全归原版（不再每帧重试）。
        return grabbed ? Action.NONE : Action.GRAB_ONCE;
    }
}
