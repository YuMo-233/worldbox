package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 联盟图例的名册（纯逻辑，不碰 DOM、不碰 AUI）。
 *
 * <p>一项 = 一条<b>快照里带真名、且有成员在场</b>的联盟。名字取 {@code 快照.AllianceInfo.name()}
 * 本体（服务端结盟时定下、可改名的那一个），<b>不拿政体名拼、不拿政体名顶替</b>；
 * 色块取 {@link MapLayerColors#colorOf(int)}，也就是这一刻**画在疆域上的那个颜色** ——
 * 图例和地图同源，不会各说各话。</p>
 *
 * <p>排序固定按联盟编号升序（{@link TreeMap}），所以同一帧里图例顺序稳定，
 * 门禁可以逐行对账。</p>
 */
public final class MapLayerLegend {

    /** 图例里的一行：联盟编号 + 服务端真名 + 该联盟疆域的填充色（ARGB）。 */
    public record Row(int allianceId, String name, int colorArgb) {}

    private MapLayerLegend() {}

    /**
     * 列出当前快照该显示的图例行。
     *
     * <p>只认 {@link MapLayerMode#ALLIANCE} 档：别的档传进来一律给空表 ——
     * 「切走图层图例就得消失」这条由这里兜住，不靠调用方记得清。</p>
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给空表
     * @param colors   当前图层的取色表；{@code null} 或非联盟档给空表
     */
    public static List<Row> rows(SimSnapshot snapshot, MapLayerColors colors) {
        if (snapshot == null || colors == null || colors.mode() != MapLayerMode.ALLIANCE) {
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
                    colors.colorOf(entry.getValue())));
        }
        return rows;
    }

    /** {@code #RRGGBB}（和 {@link MapLayerColors#diagnosticLine()} 同一个写法，方便并排读）。 */
    public static String hex(int argb) {
        return String.format(Locale.ROOT, "#%06X", argb & 0xFFFFFF);
    }
}
