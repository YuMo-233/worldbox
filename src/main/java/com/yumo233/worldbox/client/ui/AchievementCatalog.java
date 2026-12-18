package com.yumo233.worldbox.client.ui;

import java.util.List;

/**
 * 7 个成就的<b>固定名册</b>：顺序 = 契约给的顺序 + Item 403 Phase 5 新增两项，界面只按这份名册排，不按服务端来的顺序。
 *
 * <p>{@code id} 是契约原文，一个都不许改：{@code world_united} / {@code time_survivor} /
 * {@code great_city} / {@code first_alliance} / {@code war_victor}。名字走语言文件，
 * 页面里没有写死的中文。</p>
 *
 * <p>服务端给的 {@code achievements[]} 里出现名册外的新 id 时，界面不显示（多出来的不画、
 * 少了的按「未达成」画）：列表永远是这 5 行，跨版本截图才能对得上。</p>
 */
public final class AchievementCatalog {

    /** 一条名册项：{@code id} + 名字语言键。 */
    public record Entry(String id, String nameKey) {}

    private static final List<Entry> ENTRIES = List.of(
            new Entry("world_united", "worldbox.ach.world_united"),
            new Entry("time_survivor", "worldbox.ach.time_survivor"),
            new Entry("great_city", "worldbox.ach.great_city"),
            new Entry("first_alliance", "worldbox.ach.first_alliance"),
            new Entry("war_victor", "worldbox.ach.war_victor"),
            new Entry("land_surveyor", "worldbox.ach.land_surveyor"),
            new Entry("plan_finisher", "worldbox.ach.plan_finisher"));

    private AchievementCatalog() {}

    public static List<Entry> entries() {
        return ENTRIES;
    }

    public static int size() {
        return ENTRIES.size();
    }

    /** 名册里第几项（0 起）；{@code id} 不在名册里返回 -1。 */
    public static int indexOf(String id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < ENTRIES.size(); i++) {
            if (ENTRIES.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** 这条 id 在不在名册里。 */
    public static boolean known(String id) {
        return indexOf(id) >= 0;
    }

    /** 名字语言键；名册外的 id 返回 {@code null}。 */
    public static String nameKey(String id) {
        int index = indexOf(id);
        return index < 0 ? null : ENTRIES.get(index).nameKey();
    }
}
