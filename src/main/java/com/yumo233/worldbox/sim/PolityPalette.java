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
 *
 * <p>16 槽 = 原 7 槽 + Item 256 新增 9 槽。新增槽一律追加在末尾，前 7 个值一个字节没动——
 * 先前的取色顺序（含 {@code GodTools#nextPolityColor} 的扫描起点）因此完全不变。
 * 新增 9 色与原 7 色（灰槽无色相，不参与）色相间隔 ≥ 25°，且与客户端战争色表
 * {@code com.yumo233.worldbox.client.ui.MapLayerColors#WAR_COLORS} 的任意一对
 * RGB 欧氏距离 ≥ 60：这两条由纯 JUnit 的
 * {@code com.yumo233.worldbox.sim.PolityPaletteTest} 钉住，改色必红。另有一条不在这份测试里、
 * 但同样不能破的：任一新增色与联盟色板 {@code AlliancePalette#COLORS} 的 RGB L1 距离 ≥ 120
 * （{@code AlliancePaletteTest#paletteAvoidsKingdomAndWarColors} 钉住）—— 蓝色一班就撞宝蓝，
 * 换色时务必一并核。
 * RGB 欧氏距离 ≥ 60：这两条由纯 JUnit 的
 * {@code com.yumo233.worldbox.sim.PolityPaletteTest} 钉住，改色必红。</p>
 */
public final class PolityPalette {

    /** 16 色：橙红 / 青绿 / 紫 / 黄 / 青 / 玫红 / 灰 + 亮绿 / 薄荷 / 深绿 / 米白 / 橄榄 / 靛蓝 / 荧光绿 / 洋红 / 深品红。 */
    public static final int[] COLORS = {
            0xFFFF6B4A, 0xFF00A693, 0xFFB06BFF, 0xFFFFC94A,
            0xFF4AD9E0, 0xFFE04A8F, 0xFFB0B0B0,
            0xFF33FF00, 0xFF7DF368, 0xFF006600, 0xFFE3F2EA,
            0xFF788820, 0xFF0D47A1, 0xFF00F858, 0xFFF906E0,
            0xFF700070
    };

    private PolityPalette() {
    }
}
