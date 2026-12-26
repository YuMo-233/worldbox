package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 上帝面板的能力清单（{@link GodActionKind}）：协议值稳定、按钮 id 唯一、分类覆盖完整。
 *
 * <p>为什么这些要钉死：{@link GodActionKind#id()} 是发到线上的协议值，改了旧客户端就会
 * 点错按钮；{@link GodActionKind#htmlId()} 必须和 {@code god.html} 里的 12 个静态按钮对得上，
 * 对不上就是「按钮在屏上、点下去没反应」这种最难查的坏法。纯枚举，不起游戏。
 */
@DisplayName("上帝面板：能力清单与按钮 id")
class GodActionKindTest {

    /**
     * 面板必须能点到的 15 个能力（捏地形 / 建城 / 下令 / 六灾 / 旁观）。
     *
     * <p>写成字面量而不是引用枚举，是为了「有人悄悄改协议值」时当场红。</p>
     *
     * <p>Item 694：补齐旱 / 涝 / 虫三灾（原来只有火 / 瘟疫 / 地震）。</p>
     */
    private static final List<String> EXPECTED_IDS = List.of(
            "sculpt.raise", "sculpt.lower", "sculpt.flatten", "sculpt.undo",
            "settle", "order.expand", "order.attack",
            "disaster.fire", "disaster.plague", "disaster.quake",
            "disaster.drought", "disaster.flood", "disaster.swarm",
            "view.god_on", "view.god_off");

    /** 这些按钮要先选中一座城才有意义（其余不看选中态）。 */
    private static final Set<String> NEEDS_CITY = Set.of("order.expand", "order.attack");

    @Test
    @DisplayName("协议值齐全、唯一、可反查")
    void idsAreStableAndUnique() {
        Set<String> ids = new LinkedHashSet<>();
        for (GodActionKind kind : GodActionKind.values()) {
            String id = kind.id();
            assertNotNull(id, kind + " 没有协议值");
            assertFalse(id.isBlank(), kind + " 的协议值空白");
            assertTrue(ids.add(id), "协议值重复：" + id);
            assertSame(kind, GodActionKind.fromId(id), "fromId 反查不到自己：" + id);
        }
        assertEquals(new HashSet<>(EXPECTED_IDS), ids,
                "面板能力清单变了。改协议值 = 改线上协议，要同时改 god.html、GodActionService、报告");
    }

    @Test
    @DisplayName("认不出来的协议值返回 null（不抛异常，别把连接打崩）")
    void unknownIdIsNull() {
        assertNull(GodActionKind.fromId(null));
        assertNull(GodActionKind.fromId(""));
        assertNull(GodActionKind.fromId("sculpt.explode"));
        assertNull(GodActionKind.fromId("SCULPT.RAISE"), "大小写敏感：协议值一律小写点分");
    }

    @Test
    @DisplayName("页面按钮 id 唯一、和常量名一一对应")
    void htmlIdsAreUniqueAndDerivedFromNames() {
        Map<String, GodActionKind> byId = new HashMap<>();
        for (GodActionKind kind : GodActionKind.values()) {
            String htmlId = kind.htmlId();
            assertTrue(htmlId.startsWith("god-cell-"), "按钮 id 前缀不对：" + htmlId);
            assertEquals(kind.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'),
                    htmlId.substring("god-cell-".length()),
                    "按钮 id 必须由常量名推出来（页面里 15 个按钮是静态写死的行池）");
            assertNull(byId.put(htmlId, kind), "按钮 id 撞了：" + htmlId);
        }
        // 抽查两个跨了"点"和"杠"的，防止有人把 id() 和 htmlId() 混用
        assertEquals("god-cell-sculpt-raise", GodActionKind.SCULPT_RAISE.htmlId());
        assertEquals("god-cell-disaster-plague", GodActionKind.DISASTER_PLAGUE.htmlId());
        assertEquals("sculpt.raise", GodActionKind.SCULPT_RAISE.id());
    }

    @Test
    @DisplayName("五个分类都有内容，且每个能力只属于一个分类")
    void groupsAreComplete() {
        Map<GodActionKind.Group, Integer> counts = new HashMap<>();
        for (GodActionKind kind : GodActionKind.values()) {
            assertNotNull(kind.group(), kind + " 没有分类");
            counts.merge(kind.group(), 1, Integer::sum);
        }
        assertEquals(GodActionKind.Group.values().length, counts.size(),
                "有能力落在没人认的分类里，或者某个分类是空的：" + counts);
        for (GodActionKind.Group group : GodActionKind.Group.values()) {
            assertTrue(counts.getOrDefault(group, 0) > 0, "分类 " + group + " 一个能力都没有");
            assertFalse(group.htmlSuffix().isBlank(), "分类缺少页面 id 后缀：" + group);
        }
        // 页面里的分类 tab 就是这五个后缀，改了要跟着改 god.html
        // Item 694：新增第 5 个分类 calamity（气象类灾害），只加名字、没动别的。
        assertEquals(List.of("terrain", "civ", "disaster", "calamity", "view"),
                List.of(GodActionKind.Group.TERRAIN.htmlSuffix(), GodActionKind.Group.CIV.htmlSuffix(),
                        GodActionKind.Group.DISASTER.htmlSuffix(), GodActionKind.Group.CALAMITY.htmlSuffix(),
                        GodActionKind.Group.VIEW.htmlSuffix()));
    }

    @Test
    @DisplayName("只有下令类要城，「旁观 / 三灾 / 捏地形」不看选中态")
    void onlyOrdersNeedACity() {
        for (GodActionKind kind : GodActionKind.values()) {
            assertEquals(NEEDS_CITY.contains(kind.id()), kind.needsCity(),
                    kind.id() + " 的 needsCity 不对：面板靠它决定要不要置灰");
        }
    }

    @Test
    @DisplayName("每个分类的按钮数 ≤ 4，面板一行装得下（不用分页）")
    void everyGroupFitsInOneRow() {
        Map<GodActionKind.Group, Integer> counts = new HashMap<>();
        for (GodActionKind kind : GodActionKind.values()) {
            counts.merge(kind.group(), 1, Integer::sum);
        }
        for (Map.Entry<GodActionKind.Group, Integer> entry : counts.entrySet()) {
            assertTrue(entry.getValue() <= 4,
                    "分类 " + entry.getKey() + " 有 " + entry.getValue() + " 个按钮，一行装不下（面板按 4 格排）");
        }
    }
}
