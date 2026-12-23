package com.yumo233.worldbox.client.ui;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 事件档位（item 525 D 方案一期）。
 *
 * <p>33 类事件分三档，档位表是这一功能的唯一真源：面板画不画某条事件、
 * 折进摘要行多少条，都只问这张表，别在别处再抄一份分类。</p>
 *
 * <p>三档的口径抄自方案文档 {@code docs/reports/item-525-世界面板事件颗粒度方案.md} 的 L1/L2/L3：</p>
 * <ul>
 *   <li>{@link #KEY} 要事 18 类：改变格局、漏掉会后悔（城破、宣战、六灾、袭城…）</li>
 *   <li>{@link #NORMAL} 常规 6 类：想知道但不急（建城、人口里程碑、战斗结算…）</li>
 *   <li>{@link #TRIVIAL} 细碎 9 类：野兽出现 / 死亡、圈地、定计、成事，以及 Item 538 后加的政令级 4 类
 *       （改名 / 改国号 / 迁都 / 弃城，#328 引入；按「新类别没进上表就默认不吵人」口径落细碎）</li>
 * </ul>
 *
 * <p>纯类：不碰 Minecraft、不碰 ApricityUI，单测直接跑（本仓规矩：构建与测试只在云端跑）。</p>
 */
public enum EventTier {
    /** 要事。 */
    KEY,
    /** 常规。 */
    NORMAL,
    /** 细碎（面板里叫「杂事」）。 */
    TRIVIAL;

    // ---- 档位表（静态初始化按声明顺序跑，两张集合必须先于 TABLE）----

    /** 要事 18 类。 */
    private static final Set<SimEventKind> KEY_KINDS = EnumSet.of(
            SimEventKind.CITY_CAPTURED,
            SimEventKind.CITY_DESTROYED,
            SimEventKind.WAR_DECLARED,
            SimEventKind.WAR_ENDED,
            SimEventKind.ALLIANCE_FORMED,
            SimEventKind.ALLIANCE_LEVEL_UP,
            SimEventKind.POLITY_DESTROYED,
            SimEventKind.CAPITAL_FALL,
            SimEventKind.DISASTER_FIRE,
            SimEventKind.DISASTER_QUAKE,
            SimEventKind.DISASTER_PLAGUE,
            SimEventKind.DISASTER_DROUGHT,
            SimEventKind.DISASTER_FLOOD,
            SimEventKind.DISASTER_SWARM,
            SimEventKind.RAID_STARTED,
            SimEventKind.RAID_ENDED,
            SimEventKind.RAID_WARNED,
            SimEventKind.STRATEGIC_ALERT);

    /** 常规 6 类。 */
    private static final Set<SimEventKind> NORMAL_KINDS = EnumSet.of(
            SimEventKind.CITY_FOUNDED,
            SimEventKind.POPULATION_MILESTONE,
            SimEventKind.BATTLE,
            SimEventKind.CREATURE_KILLED_RESIDENT,
            SimEventKind.VANILLA_THREAT_KILLED_RESIDENT,
            SimEventKind.ENVIRONMENT_HAZARD);

    /** 33 类 → 档位，缺省落细碎（新加的类别没进上面两张表就是「杂事」，默认不吵人）。 */
    private static final Map<SimEventKind, EventTier> TABLE = build();

    private static Map<SimEventKind, EventTier> build() {
        Map<SimEventKind, EventTier> map = new EnumMap<>(SimEventKind.class);
        for (SimEventKind kind : SimEventKind.values()) {
            map.put(kind, TRIVIAL);
        }
        for (SimEventKind kind : KEY_KINDS) {
            map.put(kind, KEY);
        }
        for (SimEventKind kind : NORMAL_KINDS) {
            map.put(kind, NORMAL);
        }
        return Collections.unmodifiableMap(map);
    }

    /** 一类事件的档位。{@code null} 当细碎处理（快照里出现未知编号时不至于崩）。 */
    public static EventTier of(SimEventKind kind) {
        return kind == null ? TRIVIAL : TABLE.getOrDefault(kind, TRIVIAL);
    }

    /** 这一类是不是「杂事」（面板摘要行折起来的就是这些）。 */
    public static boolean isTrivial(SimEventKind kind) {
        return of(kind) == TRIVIAL;
    }

    /**
     * 三档预设。数字（18 / 24 / 33）是「切过去会多看到多少类」，
     * 菜单文案里要写出来，所以在这里算一遍，别让文案里的数字和档位表对不上。
     */
    public enum Preset {
        /** 要事：只看 18 类。默认档。 */
        KEY,
        /** 常规：要事 + 常规 = 24 类。 */
        NORMAL,
        /** 全部：33 类。 */
        ALL;

        /** 这一档显示哪些类别的事件。 */
        public boolean shows(SimEventKind kind) {
            EventTier tier = EventTier.of(kind);
            return switch (this) {
                case KEY -> tier == EventTier.KEY;
                case NORMAL -> tier != EventTier.TRIVIAL;
                case ALL -> true;
            };
        }

        /** 这一档折进摘要行的条数（不显示的那些）。 */
        public boolean folds(SimEventKind kind) {
            return !shows(kind);
        }

        /** 这一档一共显示多少类（菜单文案「常规 24 类」里的数字）。 */
        public int shownKinds() {
            int n = 0;
            for (SimEventKind kind : SimEventKind.values()) {
                if (shows(kind)) {
                    n++;
                }
            }
            return n;
        }
    }
}
