package com.yumo233.worldbox.sim;

/**
 * 王国旗色调色板（唯一的正本）。
 *
 * <p>{@link SimHost#AI_COLORS}（AI 王国按顺序取色）与
 * {@code com.yumo233.worldbox.god.GodTools#nextPolityColor}（玩家新开王国挑色）都读这里，
 * 不再各抄一份——抄本一定会漂：Item 166 之前两份都留着 {@code #59C36A} / {@code #8FD34A}，
 * 这两个绿压在草地亮槽上 dE76 只有 10.9 / 11.0，玩家建出来的国照样糊在草里。</p>
 *
 * <p>这个类不碰 Minecraft，纯 JUnit 就能钉住（{@code SimHost} 带 MC 依赖，纯 JUnit 加载会
 * {@code NoClassDefFoundError: net/minecraft/network/chat/Component}，测不动）。</p>
 *
 * <p>槽位有语义：第 2 槽同时被 {@code SetupService} 的三国场景引用，换色不换位置。</p>
 */
public final class PolityPalette {

    /** 7 色：橙红 / 青绿 / 紫 / 黄 / 青 / 玫红 / 灰。 */
    public static final int[] COLORS = {
            0xFFFF6B4A, 0xFF00A693, 0xFFB06BFF, 0xFFFFC94A,
            0xFF4AD9E0, 0xFFE04A8F, 0xFFB0B0B0
    };

    private PolityPalette() {
    }
}
