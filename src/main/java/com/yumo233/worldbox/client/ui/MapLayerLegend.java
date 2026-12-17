package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 图层图例的名册（纯逻辑，不碰 DOM、不碰 AUI）。
 *
 * <p>每个档各有一套行：</p>
 * <ul>
 *   <li>{@link MapLayerMode#ALLIANCE}：一项 = 一条<b>快照里带真名、且有成员在场</b>的联盟。名字取
 *       {@code 快照.AllianceInfo.name()} 本体（服务端结盟时定下、可改名的那一个），
 *       <b>不拿政体名拼、不拿政体名顶替</b>；色块取 {@link MapLayerColors#legendColor}，
 *       也就是这一刻<b>画在疆域上的那个颜色</b> —— 图例和地图同源，不会各说各话。</li>
 *   <li>{@link MapLayerMode#WAR}：一项 = 一场在打的战争，{@code 战争 n：甲国 vs 乙国}，
 *       两个色块分别是甲、乙在图上的颜色（同一个出口），所以「哪两个色块是一对」直接照抄图例即可。</li>
 * </ul>
 *
 * <p>排序固定（联盟按编号、战争按交战对里较小的政体编号，都是 {@link TreeMap} / 快照顺序），
 * 所以同一帧里图例顺序稳定，门禁可以逐行对账。</p>
 */
public final class MapLayerLegend {

    /**
     * 图例里的一行。
     *
     * @param id        行号：联盟档是联盟编号，战争档是战争序号（1 起）
     * @param name      显示名（联盟真名 / {@code 战争 n：甲 vs 乙}）
     * @param colorArgb 主色块（联盟色 / 战争的甲侧）
     * @param colorArgbB 副色块（只有战争档用：乙侧）；{@code 0} = 这一行只有一个色块
     * @param lineStyle 这一行在图上的线型（Item 308 色盲辅助）；{@code NONE} = 只有色块、没有线型
     */
    public record Row(int id, String name, int colorArgb, int colorArgbB, ColorBlindAid.LineStyle lineStyle) {

        /** 没有线型字段的老构造：线型一律 {@code NONE}。 */
        public Row(int id, String name, int colorArgb, int colorArgbB) {
            this(id, name, colorArgb, colorArgbB, ColorBlindAid.LineStyle.NONE);
        }

        /** 单色块行（联盟档）：{@code colorArgbB = 0}，DOM 层据此只画一个色块。 */
        public Row(int id, String name, int colorArgb) {
            this(id, name, colorArgb, 0, ColorBlindAid.LineStyle.NONE);
        }
    }

    private MapLayerLegend() {}

    /**
     * 列出当前快照该显示的图例行。
     *
     * <p>档位由传入的取色表定：{@link MapLayerMode#ALLIANCE} 出联盟行，{@link MapLayerMode#WAR}
     * 出战争行，其它档（含默认的王国色档）一律给空表 —— 「切走图层图例就得消失」这条由这里兜住，
     * 不靠调用方记得清。</p>
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给空表
     * @param colors   当前图层的取色表（决定档位，也提供色块颜色）；{@code null} 给空表
     */
    public static List<Row> rows(SimSnapshot snapshot, MapLayerColors colors) {
        if (snapshot == null || colors == null) {
            return List.of();
        }
        if (colors.mode() == MapLayerMode.WAR) {
            return warRows(snapshot, colors);
        }
        if (colors.mode() == MapLayerMode.STRATEGIC) {
            return strategicRows(snapshot);
        }
        return allianceRows(snapshot, colors);
    }

    /** 联盟档：一条在场的联盟一行，色块是成员此刻在图上的颜色。 */
    private static List<Row> allianceRows(SimSnapshot snapshot, MapLayerColors colors) {
        if (colors.mode() != MapLayerMode.ALLIANCE) {
            return List.of();
        }
        Map<Integer, String> names = new TreeMap<>();
        for (SimSnapshot.AllianceInfo alliance : snapshot.alliances()) {
            names.put(alliance.allianceId(), alliance.name());
        }
        // 联盟编号 → 它最小的那个成员政体（拿来查「画在疆域上的颜色」）。
        Map<Integer, Integer> firstMember = new TreeMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            int allianceId = polity.allianceId();
            if (allianceId <= 0 || !names.containsKey(allianceId)) {
                // 没入盟的政体、或快照里没有这条盟的名册（老档）→ 不进图例。
                continue;
            }
            firstMember.putIfAbsent(allianceId, polity.id());
        }
        List<Row> rows = new ArrayList<>(firstMember.size());
        for (Map.Entry<Integer, Integer> entry : firstMember.entrySet()) {
            rows.add(new Row(entry.getKey(), names.get(entry.getKey()),
                    MapLayerColors.legendColor(colors, entry.getValue()), 0,
                    ColorBlindAid.styleOf(entry.getValue(), snapshot)));
        }
        return rows;
    }

    /**
     * 战略档（Item 373）：一个据点一行，名字是「档位 + 城名 + 战略价值」，色块是这一档位的固定色。
     *
     * <p>名字不拿政体名顶替、价值不拿人口顶替 —— 和急报那条事件里的参数同源，
     * 两边数值对不上会一眼看出来。</p>
     */
    private static List<Row> strategicRows(SimSnapshot snapshot) {
        List<MapLayerOverlay.Point> points = MapLayerOverlay.points(snapshot);
        List<Row> rows = new ArrayList<>(points.size());
        int n = 1;
        for (MapLayerOverlay.Point point : points) {
            rows.add(new Row(n, point.label(), MapLayerOverlay.colorOf(point.kind()), 0,
                    ColorBlindAid.LineStyle.NONE));
            n++;
        }
        return rows;
    }

    /** 战争档：一场战争一行，「战争 n：甲国 vs 乙国」，两个色块分别走同一个出口。 */
    private static List<Row> warRows(SimSnapshot snapshot, MapLayerColors colors) {
        Map<Integer, String> names = new TreeMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            names.put(polity.id(), polity.name());
        }
        // 一场战争一行；排序按「这对里较小的政体编号」，同一帧里顺序稳定。
        TreeMap<Integer, int[]> pairs = new TreeMap<>();
        for (SimSnapshot.WarInfo war : snapshot.wars()) {
            pairs.putIfAbsent(Math.min(war.polityA(), war.polityB()), new int[]{war.polityA(), war.polityB()});
        }
        List<Row> rows = new ArrayList<>(pairs.size());
        int n = 1;
        for (Map.Entry<Integer, int[]> entry : pairs.entrySet()) {
            int[] pair = entry.getValue();
            rows.add(new Row(n, "战争 " + n + "：" + names.getOrDefault(pair[0], "#" + pair[0])
                            + " vs " + names.getOrDefault(pair[1], "#" + pair[1]),
                    MapLayerColors.legendColor(colors, pair[0]),
                    MapLayerColors.legendColor(colors, pair[1]),
                    ColorBlindAid.LineStyle.NONE));
            n++;
        }
        return rows;
    }

    /** {@code #RRGGBB}（和 {@link MapLayerColors#diagnosticLine()} 同一个写法，方便并排读）。 */
    public static String hex(int argb) {
        return String.format(Locale.ROOT, "#%06X", argb & 0xFFFFFF);
    }
}
