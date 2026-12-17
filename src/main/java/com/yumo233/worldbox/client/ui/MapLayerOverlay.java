package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 战略图层的据点名册（Item 373，纯逻辑：不碰 DOM、不碰 GL、不起 MC）。
 *
 * <p>服务端每天扫一遍弱城，够分量就发一条急报（{@code worldbox.log.strategic_alert}）。
 * 客户端这一档就是它的<b>读侧</b>：把「此刻值得看的城」按优先级列出来给玩家看 ——
 * 急报命中的城最要紧（金色），其次都城、前线（交战国里的城）、粮仓（存粮 ≥ 5 倍人口）。
 * 排序先按档位、再按战略价值（{@link #valueOf}，和服务端急报同一个口径），一屏最多
 * {@link #MAX_POINTS} 个，图例就压不到状态条上。</p>
 *
 * <p>纯数据：这一类只吃 {@link SimSnapshot}，所以 JUnit 能直接钉住「哪座城上榜、排第几、
 * 价值几个字」。渲染那边（{@link MapLayerHud} 的 DOM 行）只是把它抄下来。</p>
 */
public final class MapLayerOverlay {

    /** 据点档位，{@link #ordinal} 顺序即优先级（急报 &gt; 都城 &gt; 前线 &gt; 粮仓）。 */
    public enum Kind {
        /** 服务端急报命中的那座城（窗口期内城防打折，攻方更容易破）。 */
        ALERT,
        /** 王国都城（{@code capitalCityId} 指的那座）。 */
        CAPITAL,
        /** 前线：正在交战的政体底下的城。 */
        FRONTLINE,
        /** 粮仓：存粮 ≥ 5 倍人口。 */
        GRANARY
    }

    /** 急报金。 */
    public static final int ALERT_COLOR = 0xFFFFC21F;
    /** 都城青。 */
    public static final int CAPITAL_COLOR = 0xFF29E0E0;
    /** 前线红。 */
    public static final int FRONTLINE_COLOR = 0xFFFF3B3B;
    /** 粮仓绿。 */
    public static final int GRANARY_COLOR = 0xFF8BE04B;

    /** 一屏最多列几个据点（再多图例就压到状态条上了）。 */
    public static final int MAX_POINTS = 8;

    /** 粮仓门槛：存粮至少是这个倍数的人口。 */
    public static final int GRANARY_FOOD_PER_POP = 5;

    /**
     * 一个据点。
     *
     * @param cityId  城 id（图例行号另有含义，行号另给）
     * @param polityId 所属王国 id
     * @param name    城名（服务端定的那一个）
     * @param x       平面坐标 x
     * @param z       平面坐标 z
     * @param value   战略价值（{@link #valueOf}）
     * @param kind    档位，决定颜色
     */
    public record Point(int cityId, int polityId, String name, int x, int z, int value, Kind kind) {

        /** 图例里那一行字：{@code 急报 弱城（价值 50）}。 */
        public String label() {
            return kindLabel(kind) + " " + name + "（价值 " + value + "）";
        }
    }

    private MapLayerOverlay() {}

    /**
     * 当前快照的据点名册，已按优先级排好（{@link Kind} 档位 → 战略价值 → 城 id）。
     *
     * @param snapshot 客户端那份世界快照；{@code null} 给空表
     */
    public static List<Point> points(SimSnapshot snapshot) {
        if (snapshot == null || snapshot.cities().isEmpty()) {
            return List.of();
        }
        Set<Integer> capitals = new HashSet<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            if (polity.capitalCityId() > 0) {
                capitals.add(polity.capitalCityId());
            }
        }
        Set<Integer> atWar = new HashSet<>();
        for (SimSnapshot.WarInfo war : snapshot.wars()) {
            atWar.add(war.polityA());
            atWar.add(war.polityB());
        }
        int[] alertPos = latestAlert(snapshot);

        List<Point> points = new ArrayList<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            Kind kind = classify(city, capitals, atWar, alertPos);
            if (kind != null) {
                points.add(new Point(city.id(), city.polityId(), city.name(), city.x(), city.z(),
                        valueOf(city), kind));
            }
        }
        points.sort(Comparator.comparingInt((Point point) -> point.kind().ordinal())
                .thenComparing(Comparator.comparingInt(Point::value).reversed())
                .thenComparingInt(Point::cityId));
        if (points.size() > MAX_POINTS) {
            points.subList(MAX_POINTS, points.size()).clear();
        }
        return List.copyOf(points);
    }

    /**
     * 给一座城定档：急报 &gt; 都城 &gt; 前线 &gt; 粮仓；都不沾返回 {@code null}（不上榜）。
     *
     * <p>都城 / 前线优先于粮仓：一座都城同时很富，它该被当成「看一眼就够」的据点，
     * 不该被粮仓的绿盖过去。</p>
     */
    private static Kind classify(SimSnapshot.CityInfo city, Set<Integer> capitals, Set<Integer> atWar,
                                 int[] alertPos) {
        if (alertPos != null && city.x() == alertPos[0] && city.z() == alertPos[1] && valueOf(city) == alertPos[2]) {
            return Kind.ALERT;
        }
        if (capitals.contains(city.id())) {
            return Kind.CAPITAL;
        }
        if (atWar.contains(city.polityId())) {
            return Kind.FRONTLINE;
        }
        if (city.population() > 0 && city.food() >= (long) city.population() * GRANARY_FOOD_PER_POP) {
            return Kind.GRANARY;
        }
        return null;
    }

    /**
     * 快照里最近一条急报的落点与价值；一条都没有返回 {@code null}。
     *
     * <p>只认 {@link SimEventKind#STRATEGIC_ALERT}，参数取「城名 / 战略价值 / 剩余天数」，
     * 所以第 2 个参数就是价值（{@code long} 传过来的，自己转）。</p>
     */
    private static int[] latestAlert(SimSnapshot snapshot) {
        int[] found = null;
        for (SimSnapshot.EventInfo event : snapshot.events()) {
            if (event.eventKind() != SimEventKind.STRATEGIC_ALERT) {
                continue;
            }
            int value = 0;
            if (event.params().size() > 1) {
                try {
                    value = Integer.parseInt(event.params().get(1).trim());
                } catch (NumberFormatException ignored) {
                    value = 0;
                }
            }
            found = new int[] {event.x(), event.z(), value};
        }
        return found;
    }

    /**
     * 战略价值：人口 / 4 + 档位 × 10 + 城墙 × 5。
     *
     * <p>和服务端 {@code StrategicAlertScanner} 同一个口径 —— 客户端只是<b>照着同一把尺子
     * 把据点排个序</b>，不参与服务端那条急报的判定（判定在服务端，客户端只呈现），
     * 两边数值对不上会一眼看出来。</p>
     */
    public static int valueOf(SimSnapshot.CityInfo city) {
        return city.population() / 4 + city.tier() * 10 + city.walls() * 5;
    }

    /** 档位对应的色块（图例那一个小色块走这个出口）。 */
    public static int colorOf(Kind kind) {
        return switch (kind) {
            case ALERT -> ALERT_COLOR;
            case CAPITAL -> CAPITAL_COLOR;
            case FRONTLINE -> FRONTLINE_COLOR;
            case GRANARY -> GRANARY_COLOR;
        };
    }

    /** 图例里那一段字（档位中文名 + 城名）。 */
    private static String kindLabel(Kind kind) {
        return switch (kind) {
            case ALERT -> "急报";
            case CAPITAL -> "都城";
            case FRONTLINE -> "前线";
            case GRANARY -> "粮仓";
        };
    }
}
