package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.AlliancePalette;

/**
 * 一张「政体 → 疆域颜色」的表，按**图层**口径算出来（Item 218）。
 *
 * <p>三个图层各自的口径：</p>
 * <ul>
 *   <li>{@link MapLayerMode#KINGDOM}：政体自己的旗色（{@code PolityInfo.colorArgb()}），
 *       和加图层之前一模一样 —— 这是默认档，画面不许变。</li>
 *   <li>{@link MapLayerMode#ALLIANCE}：把「互相结盟」的政体连成连通块（一个联盟 = 一块），
 *       联盟 id 取 {@code SimSnapshot.PolityInfo#allianceId()}，颜色按联盟编号从
 *       {@link AlliancePalette} 取（不读快照里那个 {@code AllianceInfo.colorArgb()}：老档里它握着当年
 *       抄来的王国色），所以同联盟同色、异联盟异色、第 N 个盟也不会借第 1 个盟的颜色；
 *       没入盟（{@code allianceId == 0}）或快照里没有这条盟时保留自己的王国色 ——
 *       两个没入盟的国因此也彼此不同色。</li>
 *   <li>{@link MapLayerMode#WAR}：交战对里的一侧取 {@link #WAR_COLORS} 的一个槽位（同一场战争的
 *       两侧取相邻两个槽位，第 n 场 = {@code (2n)%6} 与 {@code (2n+1)%6}），所以「A 与 B 在打」
 *       在图上就是两种战争色贴在一起，且相邻两场的四色互不重合；
 *       没在打的政体保留王国色。</li>
 * </ul>
 *
 * <p><b>配色的硬约束</b>：{@link #WAR_COLORS}（战争色）不得与 {@code PolityPalette.COLORS}
 * （王国色）撞色，也不得彼此撞色，否则战争图层会把两国涂成一家、或者把某个王国色冒充成「在打」。
 * 联盟色走 {@link AlliancePalette}（按联盟编号取），它自己的间距在 {@code AlliancePaletteTest} 里钉，
 * 这条由 {@code MapLayerColorsTest} 钉住（逐通道绝对差之和 ≥ {@link #MIN_PALETTE_DISTANCE}）。</p>
 *
 * <p>纯 Java，不碰 MC 也不碰 GL：图层选择与取色必须能在普通 JUnit 里断言（渲染另说）。</p>
 */
public final class MapLayerColors {

    /**
     * 战争图层配色：战红 / 战紫，按「一场战争两侧」成对取用。
     *
     * <p>6 槽 = 3 场战争的两侧：第 n 场用 {@code (2n) % 6}（红侧）与 {@code (2n+1) % 6}（紫侧），
     * 相邻两场共用槽位，任意两场战争的四个颜色因此互不重合 —— 图上不会把两场不同的仗
     * 涂成同一对颜色。槽 0 / 1 是战红 {@code #FF2000} / 战紫 {@code #7000FF}（第 1 场，也是
     * {@code MapLayerColorsTest} 与诊断行钉的两色），后 4 槽仍属战红 / 战紫家族。</p>
     *
     * <p>选色理由和联盟色一样：既远离全部 16 个王国色，也远离联盟色 —— 战争图层不许把
     * 联盟的蓝 / 绿当成「敌人」，联盟图层也不许把战争的红 / 紫当成「盟友」。</p>
     */
    public static final int[] WAR_COLORS = {
            0xFFFF2000, 0xFF7000FF,
            0xFF450C1B, 0xFFCC0058,
            0xFFAD4E1F, 0xFFFF85BA
    };

    /**
     * 图层配色与王国色之间的最小距离（RGB 逐通道绝对差之和）。
     *
     * <p>这个数不是拍脑袋的：疆域填充 alpha 只有 0.55（{@link TerritoryClaim#ART_ALPHA}），
     * 混过地形之后色差按 0.55 缩水，阈值定低了「异色」在画面上就看不出来。联盟色现在是服务端
     * 给的（不进这张表），所以这条只管 {@link #WAR_COLORS}：6 个战争色与 16 个王国色的最小间距是
     * 132（战粉 {@code #FF85BA} vs 王国灰 {@code #FFB0B0B0}），战争色两两最小间距是 159，
     * 战红 vs 战紫是 430，所以下限钉在 120：
     * 以后再改色板，撞色会在单测里当场报出来，而不是等云端看图才发现。</p>
     */
    public static final int MIN_PALETTE_DISTANCE = 120;

    /** 快照里查不到的颜色（未知政体）。中性灰，和 {@code SimSnapshot.polityColor} 的兜底一致。 */
    public static final int UNKNOWN = 0xFF9E9E9E;

    /** 当前帧缓存的取色表（{@link #current} 与三个取色出口共用，同帧不重复算）。 */
    private static MapLayerColors cached;
    private static SimSnapshot cachedSnapshot;
    private static MapLayerMode cachedMode;

    private final MapLayerMode mode;
    private final int[] polityIds;
    private final int[] colors;
    /** 联盟分组（每个 int[] 是一组成员，升序）；只有 {@link MapLayerMode#ALLIANCE} 会填。 */
    private final List<int[]> groups;
    /** 交战对（{@code {a,b}}，a&lt;b）；任何图层都带，诊断行要打。 */
    private final List<int[]> wars;

    private MapLayerColors(MapLayerMode mode, int[] polityIds, int[] colors,
                           List<int[]> groups, List<int[]> wars) {
        this.mode = mode;
        this.polityIds = polityIds;
        this.colors = colors;
        this.groups = groups;
        this.wars = wars;
    }

    /**
     * 当前图层的取色表（按 {@link MapLayerMode#current()}），帧内缓存：
     * 同一快照同一图层只算一次（算 TableMap 要遍历快照里全部政体，名牌一帧画几百块，
     * 不能每块都重算）。快照是每帧新建的不可变记录，所以直接用身份判等即可。
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给一张空表
     */
    public static MapLayerColors current(SimSnapshot snapshot) {
        MapLayerMode mode = MapLayerMode.current();
        if (cached != null && snapshot == cachedSnapshot && mode == cachedMode) {
            return cached;
        }
        cached = of(snapshot, mode);
        cachedSnapshot = snapshot;
        cachedMode = mode;
        return cached;
    }

    /**
     * 名牌用色出口（名牌底板 / 顶栏 / 徽标、名牌文字层都走这，Item 256）。
     * 以前名牌直接读 {@code snapshot.polityColor}，图层换色时名牌不动；现在与图例、地面色
     * 共用同一个实现，三个图层口径再怎么变都不会产生漂移。
     */
    public static int nameplateColor(SimSnapshot snapshot, int polityId) {
        return colorUnderCurrentLayer(snapshot, polityId);
    }

    /**
     * 图例用色出口（{@code MapLayerLegend} 的每一行色块都走这）。
     *
     * <p>已有取色表的调用点（图例、疆域填充）直接给表：表本身就是「按哪个档算的」，
     * 不再去读一遍全局档位，免得表与档位在切档那一帧错开。</p>
     */
    public static int legendColor(SimSnapshot snapshot, int polityId) {
        return colorUnderCurrentLayer(snapshot, polityId);
    }

    /** 图例用色出口：给已经算好的取色表用。 */
    public static int legendColor(MapLayerColors colors, int polityId) {
        return colors == null ? UNKNOWN : colors.colorOf(polityId);
    }

    /** 地面色出口（疆域填充 {@code TerritoryClaim} 的格子色走这）。 */
    public static int groundColor(MapLayerColors colors, int polityId) {
        return colors == null ? UNKNOWN : colors.colorOf(polityId);
    }

    /** 地面色出口：只有快照的调用点用。 */
    public static int groundColor(SimSnapshot snapshot, int polityId) {
        return colorUnderCurrentLayer(snapshot, polityId);
    }
    /** 三个出口的唯一实现：按当前图层取这个政体的颜色。 */
    private static int colorUnderCurrentLayer(SimSnapshot snapshot, int polityId) {
        return current(snapshot).colorOf(polityId);
    }
    /**
     * 按图层口径算一张取色表。
     * <p>联盟色不从外交面板那个包拿：它只在玩家发起外交动作时下发，而图层是常驻渲染，
     * 两者生命周期对不上。盟色跟 {@code PolityInfo.allianceId} 一起在快照里，这里直接查快照。</p>
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给一张空表
     * @param mode     图层，{@code null} 按 {@link MapLayerMode#KINGDOM} 算
     */
    public static MapLayerColors of(SimSnapshot snapshot, MapLayerMode mode) {
        Map<Integer, Integer> allianceColors = allianceColorsOf(snapshot);
        MapLayerMode layer = mode == null ? MapLayerMode.KINGDOM : mode;
        if (snapshot == null) {
            return new MapLayerColors(layer, new int[0], new int[0], List.of(), List.of());
        }
        Map<Integer, Integer> kingdom = new TreeMap<>();
        Map<Integer, Integer> joined = new TreeMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            kingdom.put(polity.id(), polity.colorArgb());
            joined.put(polity.id(), polity.allianceId());
        }
        int[] ids = new int[kingdom.size()];
        int cursor = 0;
        for (Integer id : kingdom.keySet()) {
            ids[cursor++] = id;
        }
        // 先全填王国色：没入盟的、盟色还没收到的，都落在这一档（这是唯一允许的兜底）。
        Map<Integer, Integer> picked = new TreeMap<>(kingdom);
        List<int[]> warPairs = warPairsOf(snapshot);
        List<int[]> groupList = List.of();
        switch (layer) {
            case KINGDOM -> { /* 默认档就是王国色：picked 生下来就是它，不用动 */ }
            case ALLIANCE -> {
                groupList = allianceGroups(joined, allianceColors);
                for (int[] group : groupList) {
                    Integer color = allianceColors.get(joined.get(group[0]));
                    for (int member : group) {
                        picked.put(member, color);
                    }
                }
            }
            case STRATEGIC -> { /* 战略档不换疆域色（王国色照旧）：换的是图例里的据点名册 */ }
            case WAR -> {
                for (int i = 0; i < ids.length; i++) {
                    picked.put(ids[i], warColor(warPairs, ids[i], kingdom.get(ids[i])));
                }
            }
        }
        int[] colors = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            colors[i] = picked.get(ids[i]);
        }
        return new MapLayerColors(layer, ids, colors, groupList, warPairs);
    }

    /**
     * 联盟取色表（{@code allianceId → ARGB}），按联盟编号从 {@link AlliancePalette} 取。
     *
     * <p><b>不读</b>快照里那条 {@code AllianceInfo.colorArgb}：颜色应该是联盟自己的属性，不是
     * 某个成员国旗色的副本。新档里两个值本来就一致（服务端建盟时用的同一张表）；
     * 老档里那个字段还握着当年抄来的王国色，照抄就会把旧毛病继续画在图上。</p>
     *
     * <p>只认「快照里出现的盟」：快照里没有这个盟时不进表中，成员退回王国色。
     * 与 {@link #allianceGroups} 的收盟口径一致，两个图层不会各说各话。</p>
     */
    private static Map<Integer, Integer> allianceColorsOf(SimSnapshot snapshot) {
        Map<Integer, Integer> colors = new TreeMap<>();
        if (snapshot == null) {
            return colors;
        }
        for (SimSnapshot.AllianceInfo alliance : snapshot.alliances()) {
            colors.put(alliance.allianceId(), alliancePaletteColor(alliance.allianceId()));
        }
        return colors;
    }

    /** 按联盟编号取色：联盟有独立色板（{@link AlliancePalette}），不借成员国的王国色。 */
    private static int alliancePaletteColor(int allianceId) {
        return AlliancePalette.colorOf(allianceId);
    }

    /** 交战对：{@code a<b}、按 (a,b) 升序 —— 快照里已经是这个口径，这里只做兜底拷贝。 */
    private static List<int[]> warPairsOf(SimSnapshot snapshot) {
        List<int[]> pairs = new ArrayList<>();
        for (SimSnapshot.WarInfo war : snapshot.wars()) {
            pairs.add(new int[] {Math.min(war.polityA(), war.polityB()), Math.max(war.polityA(), war.polityB())});
        }
        pairs.sort((left, right) -> left[0] != right[0]
                ? Integer.compare(left[0], right[0]) : Integer.compare(left[1], right[1]));
        return List.copyOf(pairs);
    }

    /**
     * 联盟分组：按服务端给的 {@code PolityInfo.allianceId()} 归堆（一个联盟 = 一块），
     * 块内成员 id 升序、块按最小成员 id 升序。
     *
     * <p>只收「快照里拿得到盟色」的盟：快照没带这个盟的取色（老档或服务端没填）时，
     * 成员按王国色画，也就不该出现在「同色块」里。</p>
     */
    private static List<int[]> allianceGroups(Map<Integer, Integer> joined,
                                              Map<Integer, Integer> allianceColors) {
        Map<Integer, List<Integer>> byAlliance = new TreeMap<>();
        for (Map.Entry<Integer, Integer> entry : joined.entrySet()) {
            int allianceId = entry.getValue();
            if (allianceId <= 0 || !allianceColors.containsKey(allianceId)) {
                continue;
            }
            byAlliance.computeIfAbsent(allianceId, key -> new ArrayList<>()).add(entry.getKey());
        }
        List<int[]> groups = new ArrayList<>();
        for (List<Integer> members : byAlliance.values()) {
            java.util.Collections.sort(members);
            int[] group = new int[members.size()];
            for (int i = 0; i < members.size(); i++) {
                group[i] = members.get(i);
            }
            groups.add(group);
        }
        groups.sort((left, right) -> Integer.compare(left[0], right[0]));
        return List.copyOf(groups);
    }

    /**
     * 第 {@code i} 场战争的某个侧的颜色：甲侧取槽 {@code 2i}、乙侧取槽 {@code 2i + 1}。
     *
     * <p>这是「战争 n 用哪两个槽」的<b>唯一出处</b>：{@link #warColor} 按场序取，
     * 门禁（G262）也直接调它来核对两场战争不撞色，两边不可能各算一套。</p>
     *
     * @param warIndex   战争序号（0 起）
     * @param secondSide {@code true} 取乙侧
     */
    public static int warColorFor(int warIndex, boolean secondSide) {
        return WAR_COLORS[(2 * warIndex + (secondSide ? 1 : 0)) % WAR_COLORS.length];
    }

    /** 战争图层下某个政体的颜色：第一场牵涉它的战争里，a 侧取槽 2i、b 侧取槽 2i+1。 */
    private static int warColor(List<int[]> warPairs, int polityId, int kingdomColor) {
        for (int i = 0; i < warPairs.size(); i++) {
            int[] war = warPairs.get(i);
            if (war[0] == polityId) {
                return warColorFor(i, false);
            }
            if (war[1] == polityId) {
                return warColorFor(i, true);
            }
        }
        return kingdomColor;
    }

    /** 当前图层。 */
    public MapLayerMode mode() {
        return mode;
    }

    /**
     * 某个政体在本图层下的疆域色（ARGB）。表里没有的政体给 {@link #UNKNOWN}
     * （和 {@code SimSnapshot.polityColor} 的兜底同色，不至于把未知政体画成别人的地盘）。
     */
    public int colorOf(int polityId) {
        for (int i = 0; i < polityIds.length; i++) {
            if (polityIds[i] == polityId) {
                return colors[i];
            }
        }
        return UNKNOWN;
    }

    /** 联盟分组（副本语义：每个 int[] 只读用）。 */
    public List<int[]> groups() {
        return groups;
    }

    /** 交战对。 */
    public List<int[]> wars() {
        return wars;
    }

    /** 参与取色的政体数。 */
    public int size() {
        return polityIds.length;
    }

    /**
     * 一行图层诊断（门禁抓这行，不靠肉眼）。
     *
     * <p>格式（前缀固定，字段顺序固定）：</p>
     * <pre>
     * [map-layer] mode=alliance groups=1,2 colors=1:#2A6BFF,2:#2A6BFF,3:#B06BFF,4:#FFC94A wars=3-4
     * </pre>
     *
     * <p>{@code groups} 是同色块的成员表（联盟图层「A=B 同色」的机器读法），{@code colors}
     * 是逐政体最终颜色（判「异盟异色」「两边不同色」看这里），{@code wars} 是交战对。
     * 没有分组 / 没有战争时该字段留空，不写「无」之类的占位词 —— 空就是空。</p>
     */
    public String diagnosticLine() {
        StringBuilder text = new StringBuilder("[map-layer] mode=").append(mode.id());
        text.append(" groups=");
        for (int g = 0; g < groups.size(); g++) {
            if (g > 0) {
                text.append('/');
            }
            int[] group = groups.get(g);
            for (int i = 0; i < group.length; i++) {
                if (i > 0) {
                    text.append(',');
                }
                text.append(group[i]);
            }
        }
        text.append(" colors=");
        for (int i = 0; i < polityIds.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(polityIds[i]).append(':').append(String.format(Locale.ROOT, "#%06X", colors[i] & 0xFFFFFF));
        }
        text.append(" wars=");
        for (int i = 0; i < wars.size(); i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(wars.get(i)[0]).append('-').append(wars.get(i)[1]);
        }
        return text.toString();
    }
}