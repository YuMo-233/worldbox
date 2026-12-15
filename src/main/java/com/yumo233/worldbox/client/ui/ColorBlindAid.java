package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * Item 308 色盲辅助（只靠线型、不靠色相就能分辨疆域）。
 *
 * <p>同一联盟的成员共用一种线型（按联盟序号在实线 / 虚线 / 点线之间轮换），独立王国固定用第四种
 * 「双线」。{@link #enabled()} 默认开（无障碍默认开启，普通玩家也能受益）；关掉后全部线型回到
 * {@link LineStyle#NONE}（纯色块）。</p>
 */
public final class ColorBlindAid {

    /** 四种（加「无」）线型：id 给日志 / 门禁读，label 给人看，glyph 给图例小预览块。 */
    public enum LineStyle {
        NONE("none", "无", ""),
        SOLID("solid", "实线", "──"),
        DASHED("dashed", "虚线", "╌╌"),
        DOTTED("dotted", "点线", "··"),
        DOUBLE("double", "双线", "══");

        private final String id;
        private final String label;
        private final String glyph;

        LineStyle(String id, String label, String glyph) {
            this.id = id;
            this.label = label;
            this.glyph = glyph;
        }

        public String id() {
            return this.id;
        }

        public String label() {
            return this.label;
        }

        /** 图例预览块里显示的线型样本（纯文本，DOM 能回读）。 */
        public String glyph() {
            return this.glyph;
        }
    }

    /** 联盟按序号轮换的三种线型。 */
    public static final LineStyle[] ALLIANCE_STYLES = {LineStyle.SOLID, LineStyle.DASHED, LineStyle.DOTTED};
    /** 独立王国（没入盟）固定第四种：双线。 */
    public static final LineStyle INDEPENDENT_STYLE = LineStyle.DOUBLE;

    /** 默认开：无障碍默认开启，普通玩家也能受益。 */
    private static volatile boolean enabled = true;

    private ColorBlindAid() {}

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** 某个政体此刻在图上的线型（开关关掉 = {@link LineStyle#NONE}）。 */
    public static LineStyle styleOf(int polityId, SimSnapshot snapshot) {
        return enabled ? styleFor(polityId, snapshot) : LineStyle.NONE;
    }

    /** 不考虑开关的「该长什么线型」：独立王国 = 双线；联盟成员 = 按联盟序号取三种之一。 */
    public static LineStyle styleFor(int polityId, SimSnapshot snapshot) {
        int allianceId = allianceIdOf(polityId, snapshot);
        return allianceId <= 0 ? INDEPENDENT_STYLE : styleForAlliance(allianceId, snapshot);
    }

    public static int allianceIdOf(int polityId, SimSnapshot snapshot) {
        if (snapshot == null) {
            return 0;
        }
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            if (polity.id() == polityId) {
                return polity.allianceId();
            }
        }
        return 0;
    }

    public static LineStyle styleForAlliance(int allianceId, SimSnapshot snapshot) {
        if (allianceId <= 0) {
            return INDEPENDENT_STYLE;
        }
        return ALLIANCE_STYLES[Math.floorMod(allianceRank(allianceId, snapshot), ALLIANCE_STYLES.length)];
    }

    /** 联盟在快照里的确定性序号（联盟编号升序，第 0 个取实线、第 1 个虚线、第 2 个点线）。 */
    public static int allianceRank(int allianceId, SimSnapshot snapshot) {
        List<Integer> ids = new ArrayList<>();
        if (snapshot != null) {
            for (SimSnapshot.AllianceInfo alliance : snapshot.alliances()) {
                if (!ids.contains(alliance.allianceId())) {
                    ids.add(alliance.allianceId());
                }
            }
            for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
                if (polity.allianceId() > 0 && !ids.contains(polity.allianceId())) {
                    ids.add(polity.allianceId());
                }
            }
        }
        Collections.sort(ids);
        int index = ids.indexOf(allianceId);
        return index >= 0 ? index : Math.floorMod(allianceId - 1, ALLIANCE_STYLES.length);
    }

    /**
     * 状态探针（写客户端日志，门禁读这一行判线型字段，不靠看图）：
     * {@code [colorblind] enabled=on, polity=1 alliance=2 line=solid label=实线, ...}
     */
    public static String probeLine(SimSnapshot snapshot) {
        StringBuilder out = new StringBuilder();
        out.append("enabled=").append(enabled ? "on" : "off");
        if (snapshot != null) {
            List<SimSnapshot.PolityInfo> polities = new ArrayList<>(snapshot.polities());
            polities.sort(Comparator.comparingInt(SimSnapshot.PolityInfo::id));
            for (SimSnapshot.PolityInfo polity : polities) {
                LineStyle style = styleOf(polity.id(), snapshot);
                out.append(", polity=").append(polity.id())
                        .append(" alliance=").append(polity.allianceId())
                        .append(" line=").append(style.id())
                        .append(" label=").append(style.label());
            }
        }
        return out.toString();
    }
}
