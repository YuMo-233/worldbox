package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 一张「政体 → 疆域颜色」的表，按**图层**口径算出来（Item 218）。
 *
 * <p>三个图层各自的口径：</p>
 * <ul>
 *   <li>{@link MapLayerMode#KINGDOM}：政体自己的旗色（{@code PolityInfo.colorArgb()}），
 *       和加图层之前一模一样 —— 这是默认档，画面不许变。</li>
 *   <li>{@link MapLayerMode#ALLIANCE}：把「互相结盟」的政体连成连通块（一个联盟 = 一块），
 *       块按最小政体 id 排序后依次取 {@link #ALLIANCE_COLORS}，所以同联盟同色、异联盟异色；
 *       落单的政体（不在任何联盟里）保留自己的王国色 —— 这样两个没入盟的国也彼此不同色。</li>
 *   <li>{@link MapLayerMode#WAR}：交战对里的一侧取 {@link #WAR_COLORS} 的一个槽位（同一场战争的
 *       两侧取相邻两个槽位，红 / 紫），所以「A 与 B 在打」在图上就是两种战争色贴在一起；
 *       没在打的政体保留王国色。</li>
 * </ul>
 *
 * <p><b>两套配色的硬约束</b>：联盟色、战争色都不得与 {@code PolityPalette.COLORS}（王国色）
 * 以及彼此撞色，否则联盟图层会把某个王国色冒充成「盟友」、战争图层会把两国涂成一家。
 * 这条由 {@code MapLayerColorsTest} 钉住（逐通道绝对差之和 ≥ {@link #MIN_PALETTE_DISTANCE}）。</p>
 *
 * <p>纯 Java，不碰 MC 也不碰 GL：图层选择与取色必须能在普通 JUnit 里断言（渲染另说）。</p>
 */
public final class MapLayerColors {

    /**
     * 联盟图层配色：宝蓝 / 酸绿 / 薄荷。
     *
     * <p>与王国色 {@code PolityPalette.COLORS} 任一项的逐通道绝对差之和都不低于
     * {@link #MIN_PALETTE_DISTANCE}，且自身两两也不撞色（见 {@code MapLayerColorsTest}）。</p>
     */
    public static final int[] ALLIANCE_COLORS = {
            0xFF2A6BFF, 0xFF9CFF00, 0xFF00FFC8
    };

    /**
     * 战争图层配色：战红 / 战紫，按「一场战争两侧」成对取用。
     *
     * <p>选这两色的理由和联盟色一样：既远离全部王国色，也远离联盟色 —— 战争图层不许把
     * 联盟的蓝/绿当成「敌人」，联盟图层也不许把战争的红/紫当成「盟友」。</p>
     */
    public static final int[] WAR_COLORS = {
            0xFFFF2000, 0xFF7000FF
    };

    /**
     * 两套图层配色之间、以及与王国色之间的最小距离（RGB 逐通道绝对差之和）。
     *
     * <p>这个数不是拍脑袋的：疆域填充 alpha 只有 0.55（{@link TerritoryClaim#ART_ALPHA}），
     * 混过地形之后色差按 0.55 缩水，阈值定低了「异色」在画面上就看不出来。
     * 现在的三套色板（王国 7 色 / 联盟 3 色 / 战争 2 色）最小间距是 134
     * （宝蓝 {@code #2A6BFF} vs 王国紫 {@code #B06BFF}），所以下限钉在 120：
     * 以后再改色板，撞色会在单测里当场报出来，而不是等云端看图才发现。</p>
     */
    public static final int MIN_PALETTE_DISTANCE = 120;

    /** 快照里查不到的颜色（未知政体）。中性灰，和 {@code SimSnapshot.polityColor} 的兜底一致。 */
    public static final int UNKNOWN = 0xFF9E9E9E;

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
     * 按图层口径算一张取色表。
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给一张空表
     * @param mode     图层，{@code null} 按 {@link MapLayerMode#KINGDOM} 算
     */
    public static MapLayerColors of(SimSnapshot snapshot, MapLayerMode mode) {
        MapLayerMode layer = mode == null ? MapLayerMode.KINGDOM : mode;
        if (snapshot == null) {
            return new MapLayerColors(layer, new int[0], new int[0], List.of(), List.of());
        }
        Map<Integer, Integer> kingdom = new TreeMap<>();
        Map<Integer, List<Integer>> allies = new TreeMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            kingdom.put(polity.id(), polity.colorArgb());
            allies.put(polity.id(), polity.allyPolityIds());
        }
        int[] ids = new int[kingdom.size()];
        int cursor = 0;
        for (Integer id : kingdom.keySet()) {
            ids[cursor++] = id;
        }
        int[] colors = new int[ids.length];
        List<int[]> warPairs = warPairsOf(snapshot);
        List<int[]> groupList = List.of();
        switch (layer) {
            case KINGDOM -> {
                for (int i = 0; i < ids.length; i++) {
                    colors[i] = kingdom.get(ids[i]);
                }
            }
            case ALLIANCE -> {
                groupList = allianceGroups(kingdom.keySet(), allies);
                int[] groupColor = new int[groupList.size()];
                for (int g = 0; g < groupList.size(); g++) {
                    groupColor[g] = ALLIANCE_COLORS[g % ALLIANCE_COLORS.length];
                }
                for (int i = 0; i < ids.length; i++) {
                    int g = groupIndexOf(groupList, ids[i]);
                    colors[i] = g < 0 ? kingdom.get(ids[i]) : groupColor[g];
                }
            }
            case WAR -> {
                for (int i = 0; i < ids.length; i++) {
                    colors[i] = warColor(warPairs, ids[i], kingdom.get(ids[i]));
                }
            }
        }
        return new MapLayerColors(layer, ids, colors, groupList, warPairs);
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
     * 联盟分组：把「互相结盟」的政体连成连通块（并查集），按最小成员 id 升序。
     *
     * <p>只留成员 ≥2 的块：一个人自成一「联盟」不该有专属色，落单的政体按王国色画。</p>
     */
    private static List<int[]> allianceGroups(java.util.Set<Integer> polityIds,
                                              Map<Integer, List<Integer>> allies) {
        Map<Integer, Integer> parent = new LinkedHashMap<>();
        for (Integer id : polityIds) {
            parent.put(id, id);
        }
        for (Integer id : polityIds) {
            for (Integer ally : allies.getOrDefault(id, List.of())) {
                if (ally == null || !parent.containsKey(ally)) {
                    continue;
                }
                union(parent, id, ally);
            }
        }
        Map<Integer, List<Integer>> byRoot = new TreeMap<>();
        for (Integer id : polityIds) {
            int root = find(parent, id);
            byRoot.computeIfAbsent(root, key -> new ArrayList<>()).add(id);
        }
        List<int[]> groups = new ArrayList<>();
        for (Map.Entry<Integer, List<Integer>> entry : byRoot.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            List<Integer> members = entry.getValue();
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

    private static int find(Map<Integer, Integer> parent, int id) {
        int root = id;
        while (parent.get(root) != root) {
            root = parent.get(root);
        }
        int walk = id;
        while (parent.get(walk) != root) {
            int next = parent.get(walk);
            parent.put(walk, root);
            walk = next;
        }
        return root;
    }

    private static void union(Map<Integer, Integer> parent, int a, int b) {
        int rootA = find(parent, a);
        int rootB = find(parent, b);
        if (rootA == rootB) {
            return;
        }
        // 小 id 当根：分组顺序稳定，不受遍历顺序影响
        if (rootA < rootB) {
            parent.put(rootB, rootA);
        } else {
            parent.put(rootA, rootB);
        }
    }

    private static int groupIndexOf(List<int[]> groups, int polityId) {
        for (int g = 0; g < groups.size(); g++) {
            for (int member : groups.get(g)) {
                if (member == polityId) {
                    return g;
                }
            }
        }
        return -1;
    }

    /** 战争图层下某个政体的颜色：第一场牵涉它的战争里，a 侧取槽 2i、b 侧取槽 2i+1。 */
    private static int warColor(List<int[]> warPairs, int polityId, int kingdomColor) {
        for (int i = 0; i < warPairs.size(); i++) {
            int[] war = warPairs.get(i);
            if (war[0] == polityId) {
                return WAR_COLORS[(2 * i) % WAR_COLORS.length];
            }
            if (war[1] == polityId) {
                return WAR_COLORS[(2 * i + 1) % WAR_COLORS.length];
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