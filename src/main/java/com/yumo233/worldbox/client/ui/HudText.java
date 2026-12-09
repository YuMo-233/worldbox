package com.yumo233.worldbox.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * HUD 文案的唯一出口（item 175）：所有给人看的字都来自语言文件（{@code assets/worldbox/lang/*.json}），
 * 代码里不写死中文，切语言时整块跟着变。
 *
 * <p>为什么格式化成字符串再塞进 {@code %s}：{@code Component.translatable} 的参数走
 * {@code String.format}，把 {@code %.1f} 写进模板会让翻译者能改坏格式串；小数只数位，
 * 留在代码里（越界问 {@code AuiHud#oneDecimal}）。</p>
 *
 * <p>为什么 {@link #language()} 要参与去抖键：HUD 各面板都是「内容没变就不重写 DOM」，
 * 换语言时内容键本身没变，不把语言掺进键里就得等下一次数值变化才更新。</p>
 */
public final class HudText {

    private HudText() {}

    /** 取当前的翻译值：{@code tr("worldbox.hud.status.cities", 3)}。 */
    public static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    /** 占位短横（{@code worldbox.hud.dash}）。 */
    public static String dash() {
        return tr("worldbox.hud.dash");
    }

    /** 「无」（{@code worldbox.hud.none}）。 */
    public static String none() {
        return tr("worldbox.hud.none");
    }

    /** 客户端当前语言码（{@code zh_cn} / {@code en_us} …），用来给去抖键加盐。 */
    public static String language() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft == null ? "" : minecraft.getLanguageManager().getSelected();
    }
}
