package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 地图图层：疆域按什么口径取色（Item 218 / Item 373）。
 *
 * <ul>
 *   <li>{@link #KINGDOM} —— 王国色。默认值，画面与加图层之前逐像素一致。</li>
 *   <li>{@link #ALLIANCE} —— 联盟图层：同一个联盟的政体用同一种颜色，联盟之间换色；
 *       没入盟的政体保留自己的王国色（所以两个没入盟的国仍然彼此不同色）。</li>
 *   <li>{@link #WAR} —— 战争图层：正在交战的两方各取一种战争配色，一眼能看出「A 与 B 在打」；
 *       其余政体保留王国色。</li>
 *   <li>{@link #STRATEGIC} —— 战略图层（Item 373）：疆域仍按王国色（底子保持可读），
 *       换掉的是图例 —— 一屏按战略价值列出最值得看的据点，服务端那条急报命中的城单独标金色。</li>
 * </ul>
 *
 * <p>为什么是<b>客户端</b>状态：图层只换疆域顶点的颜色 / 图例的名册，不碰模拟、不碰他人世界，
 * 也不需要跟着存档走。切换入口是 {@code /worldbox view maplayer ...}（客户端命令树，
 * 和 {@code view ortho} / {@code view war} 同一套），这样云端场景脚本能直接敲。</p>
 *
 * <p>纯 Java，不碰 {@code net.minecraft}：{@link MapLayerColors} 的选择与取色要能被普通
 * JUnit 钉住（渲染不参与断言）。</p>
 */
public enum MapLayerMode {

    KINGDOM,
    ALLIANCE,
    WAR,
    /**
     * Item 373：战略图层。疆域色不动（王国色照旧），图例换成 {@link MapLayerOverlay} 的据点名册。
     */
    STRATEGIC;

    /** 进程内的当前图层。默认 {@link #KINGDOM}（= 改前的观感）。 */
    private static volatile MapLayerMode current = KINGDOM;

    /** 当前图层。 */
    public static MapLayerMode current() {
        return current;
    }

    /** 切到指定图层；{@code null} 视为默认档。 */
    public static void setCurrent(MapLayerMode mode) {
        current = mode == null ? KINGDOM : mode;
    }

    /**
     * 循环切换（键位 / 一次按键轮四档）：
     * 王国色 → 联盟 → 战争 → 战略 → 王国色。
     */
    public static MapLayerMode cycle() {
        MapLayerMode next = switch (current) {
            case KINGDOM -> ALLIANCE;
            case ALLIANCE -> WAR;
            case WAR -> STRATEGIC;
            case STRATEGIC -> KINGDOM;
        };
        current = next;
        return next;
    }

    /** 命令字面量（小写英文），日志与命令都用它。 */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** 解析命令参数，认不出来返回 {@code null}（不猜、不回退）。 */
    public static MapLayerMode parse(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim().toLowerCase(Locale.ROOT);
        for (MapLayerMode mode : values()) {
            if (mode.id().equals(text)) {
                return mode;
            }
        }
        return null;
    }

    /** 中文说明（回执文案）。 */
    public String label() {
        return switch (this) {
            case KINGDOM -> HudText.tr("worldbox.layer.kingdom");
            case ALLIANCE -> HudText.tr("worldbox.layer.alliance");
            case WAR -> HudText.tr("worldbox.layer.war");
            case STRATEGIC -> HudText.tr("worldbox.layer.strategic");
        };
    }
}
