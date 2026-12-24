package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimEventKind;

class EventTierTest {

    /** 三档预设要显示的类别数：18 / 24 / 33，写死防回归（断言 a/b/c 的基础）。
     *  33 = 29（item 525 三档表原口径）+ 4（item 538 #328 追加的政令级事件：
     *  改名城 / 改国号 / 迁都 / 弃城，见 SimEventKind 末尾四项）。
     *  这 4 类没进 EventTier 的两张档位表，按既有口径落细碎：
     *  KEY 18 / NORMAL 24 / ALL 33 都是算出来的，这里写死防回归。 */
    @Test
    void presetCounts() {
        assertEquals(18, EventTier.Preset.KEY.shownKinds());
        assertEquals(24, EventTier.Preset.NORMAL.shownKinds());
        assertEquals(33, EventTier.Preset.ALL.shownKinds());
    }

    /** 要事档：杂事（细碎）一律不显示（断言 a 的一半）。 */
    @Test
    void keyHidesTrivial() {
        for (SimEventKind kind : EnumSet.of(SimEventKind.CREATURE_SPAWNED, SimEventKind.CREATURE_KILLED,
                SimEventKind.AREA_SELECTED, SimEventKind.PLAN_STARTED, SimEventKind.PLAN_COMPLETED)) {
            assertFalse(EventTier.Preset.KEY.shows(kind), kind + " 不该出现在要事档");
        }
    }

    /** 常规档 = 要事 + 常规，仍然不含杂事。 */
    @Test
    void regularShowsKeyAndNormalButNotTrivial() {
        assertTrue(EventTier.Preset.NORMAL.shows(SimEventKind.BATTLE));
        assertTrue(EventTier.Preset.NORMAL.shows(SimEventKind.RAID_WARNED));
        assertFalse(EventTier.Preset.NORMAL.shows(SimEventKind.CREATURE_SPAWNED));
    }

    /** 全部档：33 类都显示（断言 b）。 */
    @Test
    void allShowsEverything() {
        for (SimEventKind kind : SimEventKind.values()) {
            assertTrue(EventTier.Preset.ALL.shows(kind), kind + " 应该出现在全部档");
        }
    }

    /** of() 归类：要事 / 常规 / 杂事各举一例，null 不炸。 */
    @Test
    void ofMapsKinds() {
        assertEquals(EventTier.KEY, EventTier.of(SimEventKind.RAID_STARTED));
        assertEquals(EventTier.NORMAL, EventTier.of(SimEventKind.BATTLE));
        assertEquals(EventTier.TRIVIAL, EventTier.of(SimEventKind.CREATURE_KILLED));
        assertEquals(EventTier.TRIVIAL, EventTier.of(null));
    }

    /** 档位表里 18 + 6 = 24 是常规档，余下 9 是杂事（防表漏写）。
     *  杂事 9 = 原有 5（野兽出现 / 死亡、圈地、定计、成事）+
     *  item 538 追加的政令级 4 类（默认落细碎，见 presetCounts 注释）。 */
    @Test
    void tierTableSumsTo33() {
        int key = 0, normal = 0, trivial = 0;
        for (SimEventKind kind : SimEventKind.values()) {
            EventTier tier = EventTier.of(kind);
            if (tier == EventTier.KEY) key++;
            else if (tier == EventTier.NORMAL) normal++;
            else trivial++;
        }
        assertEquals(18, key);
        assertEquals(6, normal);
        assertEquals(9, trivial);
        assertEquals(33, key + normal + trivial);
    }
}
