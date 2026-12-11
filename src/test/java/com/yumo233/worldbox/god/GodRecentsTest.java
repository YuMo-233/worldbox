package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 3D 快捷栏的「最近用过」顺序与确定性初填（{@link GodRecents}）。
 *
 * <p>两条必须钉死：① 新用的挪到最前、挤掉最旧的、长度恒 ≤ 9；② 初填**只由世界种子决定**，
 * 同一存档重放必须得到同一排（否则读档后栏位全变）。</p>
 */
@DisplayName("上帝快捷栏：最近用过 9 格 + 确定性初填")
class GodRecentsTest {

    @Test
    @DisplayName("新用的挪到最前面，旧的顺序不变")
    void touchMovesToFront() {
        List<String> list = GodRecents.touch(List.of(), "sculpt.raise");
        list = GodRecents.touch(list, "sculpt.lower");
        assertEquals(List.of("sculpt.lower", "sculpt.raise"), list);
    }

    @Test
    @DisplayName("同一种能力重复用只留一份，不会占两格")
    void touchDeduplicates() {
        List<String> list = GodRecents.touch(List.of("a", "sculpt.raise", "sculpt.lower"), "sculpt.raise");
        assertEquals(List.of("sculpt.raise", "sculpt.lower"), list, "重复用同一个只挪到最前，不多占格");
    }

    @Test
    @DisplayName("第 10 个把最旧的挤掉，长度恒为 9")
    void touchEvictsOldest() {
        List<String> list = List.of();
        List<String> ids = GodRecents.allIds();
        assertTrue(ids.size() > GodRecents.SLOTS, "能力总数要多于 9 格，这条才有意义");
        for (String id : ids) {
            list = GodRecents.touch(list, id);
        }
        assertEquals(GodRecents.SLOTS, list.size(), "栏位就是 9 格，超了必须挤掉最旧的");
        assertEquals(ids.get(ids.size() - 1), list.get(0), "最新的在最前");
        assertFalse(list.contains(ids.get(0)), "最早用的那个应当被挤掉");
    }

    @Test
    @DisplayName("认不出的协议值 / 空值不进栏位")
    void touchIgnoresUnknown() {
        List<String> before = GodRecents.touch(List.of("sculpt.raise"), "not.a.real.action");
        assertEquals(List.of("sculpt.raise"), before);
        assertEquals(List.of("sculpt.raise"), GodRecents.touch(List.of("sculpt.raise"), null));
    }

    @Test
    @DisplayName("初填：同一个种子两次完全一样（确定性），且不重复、正好 9 格")
    void initialFillIsDeterministic() {
        long seed = 20261206L;
        List<String> first = GodRecents.initialFill(seed);
        List<String> again = GodRecents.initialFill(seed);
        assertEquals(first, again, "同一种子必须得到同一排按钮");
        assertEquals(GodRecents.SLOTS, first.size());
        Set<String> unique = new HashSet<>(first);
        assertEquals(first.size(), unique.size(), "初填不许有重复格");
        for (String id : first) {
            assertTrue(GodActionKind.fromId(id) != null, "初填只能放真实能力：" + id);
        }
    }

    @Test
    @DisplayName("初填：换种子会换一排（不是恒定同一排）")
    void initialFillVariesWithSeed() {
        Set<List<String>> seen = new HashSet<>();
        for (long seed : new long[] {1L, 2L, 3L, 20261206L, -7L, 999999L}) {
            seen.add(GodRecents.initialFill(seed));
        }
        assertTrue(seen.size() > 1, "换种子应当得到不同的排布，否则种子没参与");
    }

    @Test
    @DisplayName("读档：存档非空就用存档，空的才初填")
    void orInitialPrefersSaved() {
        long seed = 20261206L;
        List<String> saved = List.of("disaster.fire", "sculpt.raise");
        assertEquals(saved, GodRecents.orInitial(saved, seed));

        List<String> filled = GodRecents.orInitial(List.of(), seed);
        assertEquals(GodRecents.initialFill(seed), filled, "空档按种子初填");
        assertEquals(GodRecents.initialFill(seed), GodRecents.orInitial(null, seed));
    }

    @Test
    @DisplayName("清洗：丢掉不认识的、重复的，并截到 9 格")
    void sanitizeDropsJunk() {
        List<String> raw = new ArrayList<>(List.of("sculpt.raise", "sculpt.raise", "gone.action", "sculpt.lower"));
        assertEquals(List.of("sculpt.raise", "sculpt.lower"), GodRecents.sanitize(raw));

        List<String> longList = new ArrayList<>(GodRecents.allIds());
        longList.add("sculpt.raise");
        assertEquals(GodRecents.SLOTS, GodRecents.sanitize(longList).size());
        assertTrue(GodRecents.sanitize(List.of()).isEmpty());
    }

    @Test
    @DisplayName("读数一行：n=… slots=9 ids=…")
    void describeShape() {
        assertEquals("n=0 slots=9 ids=-", GodRecents.describe(List.of()));
        assertEquals("n=2 slots=9 ids=sculpt.raise,sculpt.lower",
                GodRecents.describe(List.of("sculpt.raise", "sculpt.lower")));
    }
}