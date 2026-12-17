package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;

/**
 * 「这格坐标是谁的」纯函数（Item 373 · 玩法深度 Phase 1 · 活 B）。
 *
 * <p>拍照轮原来只把取景坐标交给模型，模型只能猜图上那座城叫什么；这里把坐标翻译成
 * 「城名 + 归属国 + cityId」，或者如实说「无主格 / 水面 / 山」。这是「打它」落到具体
 * {@code cityId} 的入口。</p>
 *
 * <p>判定口径跟沙盘一致：先看是否落在某城 {@link CityInfo#territoryRadius()} 内
 * （平面欧氏距离，取包含该格的最近一座城，同距按 cityId 小的赢）；不在任何城疆域内才看
 * 地形——地表高度 ≤ 海平面是水面，高出海平面 &gt; {@value #MOUNTAIN_ABOVE_SEA} 格是山
 * （对齐 {@code SimRules.terrainFoodYield} 的「高山」档），其余是无主格。高度未知
 * （查询返回负数）时不乱猜，按无主格报。</p>
 */
public final class WhoAt {

    /** 判定为「山」的阈值：高出海平面超过这么多格（对齐 SimRules.terrainFoodYield 的高山档）。 */
    public static final int MOUNTAIN_ABOVE_SEA = 40;

    /** 坐标落在哪儿。 */
    public enum Kind { CITY, UNCLAIMED, WATER, MOUNTAIN }

    /** 地形高度查询：返回 (x, z) 处地表 y；未知返回负数。 */
    @FunctionalInterface
    public interface Terrain {
        int surfaceY(int x, int z);
    }

    /**
     * 查询结果。
     *
     * @param kind       类别
     * @param cityId     城的 id（非城为 0）
     * @param cityName   城名（非城为空串）
     * @param polityId   归属国 id（非城为 0）
     * @param polityName 归属国名（非城 / 查不到为空串）
     */
    public record Result(Kind kind, int cityId, String cityName, int polityId, String polityName) {

        public Result {
            cityName = cityName == null ? "" : cityName;
            polityName = polityName == null ? "" : polityName;
        }

        public boolean isCity() {
            return kind == Kind.CITY;
        }

        /** 给模型 / 玩家看的一句：城名 + 归属国 + cityId，或者地形。 */
        public String text() {
            return switch (kind) {
                case CITY -> "城「" + cityName + "」（"
                        + (polityName.isBlank() ? "未知国家" : polityName) + "，#" + cityId + "）";
                case WATER -> "水面";
                case MOUNTAIN -> "山";
                default -> "无主格";
            };
        }

        static Result plain(Kind kind) {
            return new Result(kind, 0, "", 0, "");
        }
    }

    private WhoAt() {}

    /**
     * 只按快照里的城判归属：落在某城疆域内报城名 + 归属国，否则报「无主格」。
     *
     * @param snapshot 模拟快照，{@code null} 当无主格
     * @param x        世界 x（格）
     * @param z        世界 z（格）
     */
    public static Result whoAt(SimSnapshot snapshot, int x, int z) {
        return whoAt(snapshot, x, z, null, 0);
    }

    /**
     * 城疆域优先，其次按地形高度分「水面 / 山 / 无主格」。
     *
     * @param snapshot 模拟快照
     * @param x        世界 x（格）
     * @param z        世界 z（格）
     * @param terrain  地表高度查询，{@code null} = 不看地形（城外一律无主格）
     * @param seaLevel 海平面高度
     */
    public static Result whoAt(SimSnapshot snapshot, int x, int z, Terrain terrain, int seaLevel) {
        if (snapshot == null) {
            return Result.plain(Kind.UNCLAIMED);
        }
        CityInfo best = null;
        long bestD2 = Long.MAX_VALUE;
        for (CityInfo city : snapshot.cities()) {
            long dx = (long) x - city.x();
            long dz = (long) z - city.z();
            long d2 = dx * dx + dz * dz;
            long radius = Math.max(0, city.territoryRadius());
            if (d2 > radius * radius) {
                continue;
            }
            if (best == null || d2 < bestD2 || (d2 == bestD2 && city.id() < best.id())) {
                best = city;
                bestD2 = d2;
            }
        }
        if (best != null) {
            PolityInfo polity = snapshot.polity(best.polityId());
            return new Result(Kind.CITY, best.id(), best.name(), best.polityId(),
                    polity == null ? "" : polity.name());
        }
        if (terrain != null) {
            int y = terrain.surfaceY(x, z);
            if (y >= 0) {
                if (y <= seaLevel) {
                    return Result.plain(Kind.WATER);
                }
                if (y - seaLevel > MOUNTAIN_ABOVE_SEA) {
                    return Result.plain(Kind.MOUNTAIN);
                }
            }
        }
        return Result.plain(Kind.UNCLAIMED);
    }
}
