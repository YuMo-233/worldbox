package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * {@code /worldbox travel} 的落点选择：**纯逻辑，不引用任何 Minecraft 类型**。
 *
 * <p>这样传送规则（最近城、环状切城、名字前缀解析、落点高度）可以脱离服务端单独跑单元测试，
 * 指令层只负责把 {@code City} 翻译成 {@link CityRef}、再照着结果做一次 teleport。</p>
 *
 * <p>坐标约定：{@code x}/{@code z} 是城的格坐标（一格一个方块），距离一律用水平平方距离，
 * 平局按 id 小的优先 —— 保证同样的输入永远给同一个答案。</p>
 */
public final class TravelTargets {

    /** 城里跟传送有关的那几项。名字可以为空（模拟核心保证有，但这里不依赖）。 */
    public record CityRef(int id, String name, int x, int z, int tier, int population) {
        /** 显示用的一行：{@code #3 河湾镇}。 */
        public String label() {
            String n = this.name == null ? "" : this.name;
            return "#" + this.id + (n.isEmpty() ? "" : " " + n);
        }
    }

    /**
     * {@link #resolveCity(String, List)} 的结果。
     *
     * <p>成功时 {@link #city()} 非空、{@link #ambiguous()} 为空；歧义时反过来；
     * 啥都没命中时两边都空。{@link #error()} 给指令层直接拿去当失败提示。</p>
     */
    public record Resolution(CityRef city, List<CityRef> ambiguous) {

        public boolean ok() {
            return this.city != null;
        }

        public String error() {
            if (this.city != null) {
                return "";
            }
            if (this.ambiguous != null && !this.ambiguous.isEmpty()) {
                StringBuilder sb = new StringBuilder("名字对上了 ").append(this.ambiguous.size()).append(" 座城，写清楚点：");
                for (int i = 0; i < this.ambiguous.size(); i++) {
                    if (i > 0) {
                        sb.append("、");
                    }
                    sb.append(this.ambiguous.get(i).label());
                }
                return sb.toString();
            }
            return "没找到这座城（用 /worldbox travel 看全部城）";
        }
    }

    private TravelTargets() {}

    /**
     * 离 {@code (x, z)} 最近的城，跳过 {@code excludeId}。平局取 id 小的。
     *
     * @return 没有候选（空表或全被排除）时返回 {@code null}
     */
    public static CityRef nearest(List<CityRef> cities, double x, double z, int excludeId) {
        CityRef best = null;
        double bestDist = Double.MAX_VALUE;
        for (CityRef city : cities) {
            if (city.id() == excludeId) {
                continue;
            }
            double dx = city.x() - x;
            double dz = city.z() - z;
            double dist = dx * dx + dz * dz;
            if (best == null || dist < bestDist || (dist == bestDist && city.id() < best.id())) {
                best = city;
                bestDist = dist;
            }
        }
        return best;
    }

    /** 城 id 升序。next/prev 的输入。 */
    public static List<Integer> sortedIds(List<CityRef> cities) {
        List<Integer> ids = new ArrayList<>(cities.size());
        for (CityRef city : cities) {
            ids.add(city.id());
        }
        ids.sort(Comparator.naturalOrder());
        return ids;
    }

    /**
     * 环状下一座。{@code currentId} 不在表里（比如 -1、城被打没了）时从最小 id 开始。
     *
     * @return 空表返回 -1
     */
    public static int next(List<Integer> ids, int currentId) {
        if (ids.isEmpty()) {
            return -1;
        }
        int index = ids.indexOf(currentId);
        if (index < 0) {
            return ids.get(0);
        }
        return ids.get((index + 1) % ids.size());
    }

    /**
     * 环状上一座。{@code currentId} 不在表里时给最大 id（与 {@link #next} 对称）。
     *
     * @return 空表返回 -1
     */
    public static int prev(List<Integer> ids, int currentId) {
        if (ids.isEmpty()) {
            return -1;
        }
        int index = ids.indexOf(currentId);
        if (index < 0) {
            return ids.get(ids.size() - 1);
        }
        return ids.get((index - 1 + ids.size()) % ids.size());
    }

    /**
     * 把玩家输入解析成一座城：<b>id 精确 &gt; 名字完全同名 &gt; 名字前缀唯一命中 &gt; 歧义报错</b>。
     *
     * <p>{@code id} 允许写 {@code 3} 或 {@code #3}。名字比较不分大小写（中文当然无所谓，
     * 主要照顾玩家自己起的英文名）。</p>
     */
    public static Resolution resolveCity(String query, List<CityRef> cities) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            return new Resolution(null, List.of());
        }

        String idText = text.startsWith("#") ? text.substring(1).trim() : text;
        try {
            int id = Integer.parseInt(idText);
            for (CityRef city : cities) {
                if (city.id() == id) {
                    return new Resolution(city, List.of());
                }
            }
            // 纯数字但不是合法 id：不再退化成名字匹配，直接算没找到。
            return new Resolution(null, List.of());
        } catch (NumberFormatException ignored) {
            // 不是数字，按名字走。
        }

        String lower = text.toLowerCase(Locale.ROOT);
        List<CityRef> prefixHits = new ArrayList<>();
        for (CityRef city : cities) {
            String name = city.name() == null ? "" : city.name().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                continue;
            }
            if (name.equals(lower)) {
                return new Resolution(city, List.of());
            }
            if (name.startsWith(lower)) {
                prefixHits.add(city);
            }
        }
        if (prefixHits.isEmpty()) {
            return new Resolution(null, List.of());
        }
        if (prefixHits.size() == 1) {
            return new Resolution(prefixHits.get(0), List.of());
        }
        return new Resolution(null, List.copyOf(prefixHits));
    }

    /**
     * 落点高度：旁观者 (0,0,0) 的视角在 {@code topY + 30} 俯瞰，普通人脚踩 {@code topY + 1}。
     *
     * @param topY 该列最高实体阻挡方块的 y
     */
    public static double landingY(double topY, boolean spectator) {
        return spectator ? topY + 30.0 : topY + 1.0;
    }
}
