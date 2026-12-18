package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
/**
 * 联盟色板（Item 248）：联盟的颜色由<b>联盟编号</b>索引，不再借创始国 / 发起国的王国色。
 *
 * <p>为什么要独立一张表：{@code DiplomacyOffice} 以前建盟时直接把创始国或发起国的
 * {@code Polity.colorArgb} 抄成 {@code Alliance.colorArgb}，于是「同一个国家先后拉起来的两个盟」
 * 生下来就是同一个颜色，图上分不出是两个盟。联盟是跨王国的政治实体，配色不该由某个成员国的旗色决定。</p>
 *
 * <p>取色规则：</p>
 * <ul>
 *   <li>按 {@code allianceId} 取色，编号从 1 起（{@code DiplomacyOffice.nextAllianceId}）；</li>
 *   <li>相邻编号必不同色：下标就是编号对色板长度取模，长度大于 1 就不会相邻同色；</li>
 *   <li>超出色板长度就循环取用 —— 同屏联盟数不超过 {@link #COLORS} 的长度时每个盟都能拿到不同色；
 *       超过之后必然出现「第 N 个盟与第 N-6 个盟」同色，这是循环取用躲不掉的；</li>
 *   <li>6 个槽与 {@link PolityPalette#COLORS} 的 7 个王国色、以及客户端的战争色（战红
 *       {@code #FF2000} / 战紫 {@code #7000FF}）都拉开了距离，免得「盟友」被看成「某个王国」
 *       或「正在交战」。</li>
 * </ul>
 *
 * <p>纯 Java，不碰 MC / GL：服务端建盟与客户端取色用<b>同一张表</b>，
 * 所以存档里的 {@code Alliance.colorArgb} 与画面上的疆域色不会各说各话。</p>
 */
public final class AlliancePalette {

    /**
     * 联盟色板。选色口径：色相尽量散开，且每个槽与 {@link PolityPalette#COLORS} 的 7 个王国色、
     * 以及战争色（战红 {@code #FF2000} / 战紫 {@code #7000FF}）逐通道绝对差之和都 ≥ 120。
     */
    public static final int[] COLORS = {
            0xFF2A6BFF, // 宝蓝
            0xFF3AAE3A, // 草绿
            0xFFB85C0A, // 赭橙
            0xFF8E24AA, // 紫红
            0xFF9CCC00, // 黄绿
            0xFF546E7A, // 蓝灰
    };

    private AlliancePalette() {
    }

    /**
     * 按联盟编号取色。
     *
     * @param allianceId 联盟编号（从 1 起）；0 或负数按 1 算，业务上不会出现
     * @return 该联盟的 ARGB 颜色
     */
    public static int colorOf(int allianceId) {
        int id = Math.max(1, allianceId);
        return COLORS[(id - 1) % COLORS.length];
    }
}
