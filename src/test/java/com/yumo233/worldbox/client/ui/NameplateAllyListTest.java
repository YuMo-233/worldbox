package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * Item 220「+N 展开看名单」的数据面判据（纯函数，不起游戏）。
 *
 * <p>三条要钉死的事：</p>
 * <ol>
 *   <li><b>同源</b>：名单每一项都来自 {@code polity.allyPolityIds()} 本身，同一顺序、同一批 polityId，
 *       不是渲染层自己攒的数组（渲染层只喂快照里的王国表查名字）；</li>
 *   <li><b>上限</b>：盟友数超过上限时，真画出来的行数 ≤ {@link NameplateAllyList#MAX_ROWS}，
 *       且「还有 M 个」的读数 = 总数 − 已列出的行数（不多不少，一个盟友都不许凭空消失）；</li>
 *   <li><b>+N 数值</b>：被折叠的盟友数 {@code N = 盟友数 − MAX_ALLY_CELLS}，与盟友块角标同一口径。</li>
 * </ol>
 */
class NameplateAllyListTest {

    /** a 的盟友数 = 7（> MAX_ALLY_CELLS=5），必然出「+2」。 */
    private static final int[] SEVEN = {2, 3, 4, 5, 6, 7, 8};

    private static SimSnapshot.PolityInfo polity(int id, String name, int color, int... allies) {
        List<Integer> list = new ArrayList<>();
        for (int ally : allies) {
            list.add(ally);
        }
        return new SimSnapshot.PolityInfo(id, name, color, 0, 1, 10,
                SimSnapshot.PolityInfo.DEFAULT_RACE, "", list, 0, 0);
    }

    /** 王国表：{@code 1=甲} 加 {@code ids} 里的每一个（名字 = 国#id）。 */
    private static Map<Integer, SimSnapshot.PolityInfo> table(int selfId, int... ids) {
        Map<Integer, SimSnapshot.PolityInfo> map = new LinkedHashMap<>();
        map.put(selfId, polity(selfId, "甲", 0xFF00FF00));
        for (int id : ids) {
            map.put(id, polity(id, "国#" + id, 0xFF000000 | id));
        }
        return map;
    }

    @Test
    void 每項都与盟友列表一致_同一顺序同一批polityId() {
        Map<Integer, SimSnapshot.PolityInfo> polities = table(1, SEVEN);
        SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, SEVEN);
        NameplateAllyList.ListData data = NameplateAllyList.of(self, polities);

        // 名单 = 盟友列表从第 MAX_ALLY_CELLS 项起的那一段，一个不少、顺序不变
        List<Integer> allies = NameplateAllyList.allyIds(self);
        assertEquals(SEVEN.length, allies.size(), "测试前提：盟友数要 > 5，不然没有角标");
        assertEquals(2, data.rows().size(), "7 个盟友折 2 个，名单该有 2 行");
        int expectedFirst = allies.get(NameplateLayout.MAX_ALLY_CELLS);
        assertEquals(expectedFirst, data.rows().get(0).polityId(),
                "名单第一项必须是盟友列表里「第 5 格之后」的那一个（不是按名字重排出来的）");
        for (int i = 0; i < data.rows().size(); i++) {
            assertEquals(allies.get(NameplateLayout.MAX_ALLY_CELLS + i), data.rows().get(i).polityId(),
                    "第 " + i + " 行 polityId 必须与盟友列表同一位置相等");
        }
        // 名字 / 颜色也来自同一份王国表，不是名单自己编的
        for (NameplateAllyList.AllyEntry row : data.rows()) {
            SimSnapshot.PolityInfo polity = polities.get(row.polityId());
            assertEquals(polity.name(), row.name(), "名字必须取自该政体本身");
            assertEquals(polity.colorArgb(), row.color(), "颜色必须是该政体的王国色");
        }
        assertEquals("国#7,国#8", data.names(), "名单名字串 == 被折叠的那两个盟友（第 6、7 个：id 7、8）");
    }

    @Test
    void 名单不吃渲染层的列表_只吃盟友列表() {
        // 渲染层能给的东西只有「王国表」（查名字用）。换一张只有名字的表、把盟友列表换掉，
        // 名单必须跟着盟友列表走 —— 这就证明它不是渲染层自己攒的数组。
        SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, 2, 3, 4, 5, 6, 7, 8);
        NameplateAllyList.ListData a = NameplateAllyList.of(self, table(1, SEVEN));

        SimSnapshot.PolityInfo other = polity(1, "甲", 0xFF00FF00, 9, 10, 11, 12, 13, 14, 15);
        Map<Integer, SimSnapshot.PolityInfo> otherTable = table(1, 9, 10, 11, 12, 13, 14, 15);
        NameplateAllyList.ListData b = NameplateAllyList.of(other, otherTable);

        // SEVEN = {2,3,4,5,6,7,8}：前 5 个（2..6）画成头像格，折叠的是第 6、7 个（7、8）
        assertEquals(List.of(7, 8), ids(a), "第一份名单 = 第一份盟友列表的第 6、7 项（id 7、8）");
        assertEquals(List.of(14, 15), ids(b), "换了盟友列表，名单必须跟着换（同样取第 6、7 项）");
        assertFalse(a.names().equals(b.names()), "两份名单不该是同一份缓存");
    }

    @Test
    void 盟友数超过上限时_行数等于上限且还有M个等于总数减已列出的() {
        int count = NameplateLayout.MAX_ALLY_CELLS + NameplateAllyList.MAX_ROWS + 12;
        int[] ids = new int[count];
        for (int i = 0; i < count; i++) {
            ids[i] = 100 + i;
        }
        SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, ids);
        NameplateAllyList.ListData data = NameplateAllyList.of(self, table(1, ids));

        assertEquals(count - NameplateLayout.MAX_ALLY_CELLS, data.collapsed(), "折叠数 = 盟友数 − 5");
        assertTrue(data.lines() <= NameplateAllyList.MAX_ROWS,
                "名单总行数 " + data.lines() + " 不许超过上限 " + NameplateAllyList.MAX_ROWS);
        assertEquals(NameplateAllyList.MAX_ROWS - 1, data.rows().size(),
                "真列出来的盟友行 = 上限 − 一行「还有 M 个」");
        assertTrue(data.hasMore(), "盟友比上限多得多，必须有「还有 M 个」");
        assertEquals(data.collapsed() - data.rows().size(), data.more(),
                "「还有 M 个」读数 = 折叠总数 − 已列出的行数");
        // 一个盟友都不许凭空消失：列出来的 + 还有的 == 折叠总数
        assertEquals(data.collapsed(), data.rows().size() + data.more(),
                "列出来的 + 「还有 M 个」必须正好等于折叠总数");
        // 前缀必须连着（不许跳着列，顺序也不许断）
        List<Integer> allies = NameplateAllyList.allyIds(self);
        for (int i = 0; i < data.rows().size(); i++) {
            assertEquals(allies.get(NameplateLayout.MAX_ALLY_CELLS + i), data.rows().get(i).polityId(),
                    "超上限时列出来的仍是盟友列表里的连续前缀");
        }
    }

    @Test
    void 六个盟友时折叠的是最后一个且N等于1() {
        // 6 个盟友 = 5 个头像格 + 「+1」；折叠的是盟友列表的第 6 个（最后那个）
        int[] six = {2, 3, 4, 5, 6, 7};
        SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, six);
        NameplateAllyList.ListData data = NameplateAllyList.of(self, table(1, six));
        assertEquals(1, data.collapsed(), "6 个盟友 → 「+1」");
        assertEquals(1, data.rows().size(), "名单只有一行");
        assertEquals(7, data.rows().get(0).polityId(), "折叠的是盟友列表的第 6 个（id 7）");
        assertEquals(0, data.more(), "没超过上限，不该有「还有 M 个」");
        assertEquals(6 - 5, NameplateTextLayout.allyListCollapsed(6), "N = 盟友数 − 5 = 1");
    }

    @Test
    void 刚好到上限时不展开() {
        // 盟友数 == 上限（5）时盟友块一格不折，也就没有「+N」可点
        int[] five = {2, 3, 4, 5, 6};
        assertFalse(NameplateAllyList.of(polity(1, "甲", 0xFF00FF00, five), table(1, five)).present(),
                "5 个盟友全画成格子，名单不该出现");
    }

    @Test
    void 角标N等于盟友数减5() {
        for (int count = NameplateLayout.MAX_ALLY_CELLS + 1; count <= 40; count++) {
            int[] ids = new int[count];
            for (int i = 0; i < count; i++) {
                ids[i] = 100 + i;
            }
            SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, ids);
            NameplateAllyList.ListData data = NameplateAllyList.of(self, table(1, ids));
            assertEquals(count - NameplateLayout.MAX_ALLY_CELLS, data.collapsed(),
                    count + " 个盟友时「+N」的 N 必须是 " + (count - NameplateLayout.MAX_ALLY_CELLS));
            // N 的算式钉死：总盟友数 − 显示出来的格数（城主/盟友格 5 个），不是「名单行数」
            assertEquals(count - 5, NameplateTextLayout.allyListCollapsed(count),
                    count + " 个盟友时 N 必须 = 盟友数 − 5");
            // 与盟友块角标同一口径：块里溢出的数也是 盟友数 − MAX_ALLY_CELLS
            assertEquals(NameplateLayout.allyCells(count)[1], data.collapsed(),
                    "名单折叠数必须等于盟友块角标的两数（同一口径，不许各算各的）");
        }
        // 具体点名的两档（主人报数里用的就是这两档）
        assertEquals(2, NameplateTextLayout.allyListCollapsed(7), "7 个盟友 → 「+2」");
        assertEquals(1, NameplateTextLayout.allyListCollapsed(6), "6 个盟友 → 「+1」");
    }

    @Test
    void 盟友列表里混了自己的id时先剔掉() {
        // 快照的 alliesOf 已经排掉自己，这里再兜一层：名单不能把本牌自己的王国列进去
        SimSnapshot.PolityInfo self = polity(1, "甲", 0xFF00FF00, 1, 2, 3, 4, 5, 6, 7);
        assertEquals(List.of(2, 3, 4, 5, 6, 7), NameplateAllyList.allyIds(self),
                "剔自己之后剩 6 个，顺序不变");
        NameplateAllyList.ListData data = NameplateAllyList.of(self, table(1, 2, 3, 4, 5, 6, 7));
        assertEquals(1, data.collapsed(), "6 个盟友 → 折 1 个");
        assertEquals(7, data.rows().get(0).polityId(), "折叠起来的是最后一个");
    }

    @Test
    void 查不到的王国用id兜底不跳过() {
        // 王国表里没有 #8（例如盟友政体这一帧不在表里）：名单照样列，名字退成「#8」。
        // SEVEN 的折叠段是第 6、7 个 = id 7、8，所以缺的是 #8。
        Map<Integer, SimSnapshot.PolityInfo> polities = table(1, 7);
        NameplateAllyList.ListData data = NameplateAllyList.of(
                polity(1, "甲", 0xFF00FF00, SEVEN), polities);
        assertEquals(2, data.rows().size(), "查不到名字也不许把这行吞掉（否则 N 与行数对不上）");
        assertEquals("#8", data.rows().get(1).name(), "查不到的王国用 #id 兜底");
        assertEquals(0, data.rows().get(1).color(), "查不到就没有王国色");
    }

    private static List<Integer> ids(NameplateAllyList.ListData data) {
        List<Integer> out = new ArrayList<>();
        for (NameplateAllyList.AllyEntry row : data.rows()) {
            out.add(row.polityId());
        }
        return out;
    }
}