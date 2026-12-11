package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 名牌「+N」角标展开出来的盟友名单（Item 220）。
 *
 * <p>名牌的盟友块挂不下时只画一个 {@code +N} 角标（{@link NameplateLayout#allyCells} 的 overflow），
 * 玩家看不出被折起来的是哪几个盟友。这里把角标变成一次<b>展开</b>：鼠标怼在角标上，
 * 就在牌下弹一张名单，列出被折叠的盟友。</p>
 *
 * <p><b>数据同源</b>：名单的每一项都从 {@code polity.allyPolityIds()} 直接映射出来 ——
 * 与盟友块里那些格子同一份来源、同一个顺序（见 {@code NameplateRenderer#allyCells}：先剔掉自己、
 * 再按快照里的 id 升序铺开）。这里<b>不攒第二份名单</b>，也不按名字重排，所以「块里画了哪几个」
 * 与「名单里列了哪几个」永远对得上。角标展开的是<b>第 5 格之后</b>的那一段（与
 * {@link NameplateLayout#MAX_ALLY_CELLS} 同一口径：前 5 个盟友已经画成格子了）。</p>
 *
 * <p>纯数据 + 纯函数（不 import 任何 net.minecraft），单测直接喂 {@link SimSnapshot.PolityInfo}。</p>
 */
public final class NameplateAllyList {

    /**
     * 名单最多列几行。盟友再多也不许把屏幕撑爆：多出来的折成末尾一行「还有 M 个」。
     *
     * <p>20 行 × 9 字体像素的字在 GUI 缩放 1 下约 200 个设备像素高，加上标题与内边距仍在
     * 720p 屏高的一半以内。</p>
     */
    public static final int MAX_ROWS = 20;

    /** 名单里的一个盟友：只留画名单要用的三样东西。 */
    public record AllyEntry(int polityId, String name, int color) {
        public AllyEntry {
            name = name == null ? "" : name;
        }
    }

    /**
     * 名单展开结果。
     *
     * @param polityId 谁的名单（这块牌所属王国）
     * @param collapsed 被角标折叠起来的盟友总数（= {@code N}）
     * @param rows     真要画出来的行（≤ {@link #MAX_ROWS}，顺序 = 盟友列表顺序）
     * @param more     还没列出来的行数（{@code collapsed - rows.size() - 1}，末行「还有 M 个」占一行）
     */
    public record ListData(int polityId, int collapsed, List<AllyEntry> rows, int more) {

        public ListData {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }

        /** 没有要展开的东西（没有角标 / 名单空了）。 */
        public static final ListData NONE = new ListData(0, 0, List.of(), 0);

        public boolean present() {
            return !rows.isEmpty();
        }

        /** 总共列了几行（含末尾「还有 M 个」那一行）。 */
        public int lines() {
            return rows.size() + (more > 0 ? 1 : 0);
        }

        /** 有没有「还有 M 个」那一行。 */
        public boolean hasMore() {
            return more > 0;
        }

        /** 诊断（{@code [allylist]} 那一行）里的名字串：{@code 名字1,名字2,…}，不含「还有 M 个」行。 */
        public String names() {
            StringBuilder sb = new StringBuilder();
            for (AllyEntry row : rows) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(row.name());
            }
            return sb.toString();
        }

        public String firstName() {
            return rows.isEmpty() ? "" : rows.get(0).name();
        }

        public String lastName() {
            return rows.isEmpty() ? "" : rows.get(rows.size() - 1).name();
        }
    }

    private NameplateAllyList() {
    }

    /**
     * 这块牌该展开的名单：从盟友列表里取<b>第 {@code firstHidden} 项之后</b>的那一段。
     *
     * @param self 这块牌所属王国（{@code null} = 没有王国，返回 {@link ListData#NONE}）
     * @param polities 快照里的王国表（查盟友名字用；查不到就用 {@code #id} 兜底，绝不跳过）
     * @return 名单；盟友数没超过 {@link NameplateLayout#MAX_ALLY_CELLS} 时返回 {@link ListData#NONE}
     */
    public static ListData of(SimSnapshot.PolityInfo self,
            java.util.Map<Integer, SimSnapshot.PolityInfo> polities) {
        if (self == null) {
            return ListData.NONE;
        }
        // 盟友列表 = 与盟友块同一份来源、同一个筛选口径（先剔自己，顺序原样不动）
        List<Integer> allies = allyIds(self);
        return of(self.id(), allies, polities);
    }

    /**
     * 名单本体（纯函数，单测直接喂 id 列表）。
     *
     * @param polityId 谁的名单
     * @param allies   该政体的盟友 id 列表（顺序 = 快照里的顺序；与盟友块同源）
     * @param polities 王国表（查名字 / 王国色）
     */
    public static ListData of(int polityId, List<Integer> allies,
            java.util.Map<Integer, SimSnapshot.PolityInfo> polities) {
        if (allies == null || allies.size() <= NameplateLayout.MAX_ALLY_CELLS) {
            return ListData.NONE;
        }
        // 前 MAX_ALLY_CELLS 个已经画成格子了，角标「+N」折叠的就是剩下的这一段
        int from = NameplateLayout.MAX_ALLY_CELLS;
        int collapsed = allies.size() - from;
        List<AllyEntry> all = new ArrayList<>(collapsed);
        for (int i = from; i < allies.size(); i++) {
            int id = allies.get(i);
            SimSnapshot.PolityInfo polity = polities == null ? null : polities.get(id);
            String name = polity == null || polity.name() == null || polity.name().isBlank()
                    ? "#" + id
                    : polity.name();
            int color = polity == null ? 0 : polity.colorArgb();
            all.add(new AllyEntry(id, name, color));
        }
        // 上限保护：先留一行给「还有 M 个」，剩下才是真列出来的盟友
        int listed = Math.min(all.size(), MAX_ROWS - 1);
        List<AllyEntry> rows = new ArrayList<>(listed);
        for (int i = 0; i < listed; i++) {
            rows.add(all.get(i));
        }
        int more = all.size() - listed;
        return new ListData(polityId, collapsed, rows, more);
    }

    /** 盟友 id 列表：剔掉自己，顺序原样（与 {@code NameplateRenderer#allyCells} 同一口径）。 */
    public static List<Integer> allyIds(SimSnapshot.PolityInfo self) {
        if (self == null) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(self.allyPolityIds().size());
        for (int allyId : self.allyPolityIds()) {
            if (allyId == self.id()) {
                continue;
            }
            out.add(allyId);
        }
        return List.copyOf(out);
    }
}