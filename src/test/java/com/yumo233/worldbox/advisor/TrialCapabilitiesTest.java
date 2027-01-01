package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.SimRules;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TrialCapabilitiesTest {
    @Test
    void queriesOnlyAdvertiseAvailableTopicsAndTargets() {
        var base = TrialCapabilities.queries(false, false);
        var point = TrialCapabilities.queries(true, false);
        var alternatives = TrialCapabilities.queries(false, true);
        var both = TrialCapabilities.queries(true, true);

        assertEquals(Set.of("work", "research", "mine", "colony"), base.keySet());
        assertEquals(Set.of("work", "research", "mine", "build_mine", "colony"), point.keySet());
        assertEquals(Set.of("work", "research", "mine", "colony", "sites"), alternatives.keySet());
        assertEquals(List.of("work", "research", "mine", "build_mine", "colony", "sites"), List.copyOf(both.keySet()));

        assertEquals("target=current", target(both.get("work")));
        assertEquals("target=current", target(both.get("research")));
        assertEquals("target=current", target(base.get("mine")));
        assertEquals("target=current/point", target(both.get("mine")));
        assertEquals("target=point", target(both.get("build_mine")));
        assertEquals("target=current", target(base.get("colony")));
        assertEquals("target=current/point", target(point.get("colony")));
        assertEquals("target=current/a/b", target(alternatives.get("colony")));
        assertEquals("target=current/point/a/b", target(both.get("colony")));
        assertEquals("target=current", target(both.get("sites")));
        assertTrue(both.get("colony").contains("前轮 sites 实际返回的候选地"));
        assertThrows(UnsupportedOperationException.class, () -> both.put("auto", ""));
    }

    @Test
    void limitsCoverKnownRestrictionsWithinThePromptBudget() {
        String limits = TrialCapabilities.limits();

        assertTrue(limits.length() <= 220);
        assertTrue(limits.contains("码头是装饰，不能航运"));
        assertTrue(limits.contains("住宅由城市自动选址，不能指定地块"));
        assertTrue(limits.contains(SimRules.EXPAND_SHARE_PERCENT + "%"));
        assertTrue(limits.contains("不能指定人数"));
        assertTrue(limits.contains("带回本城入库"));
        assertTrue(limits.contains("没有通用运输"));
        assertTrue(limits.contains("施工") && limits.contains("需先确认"));
    }

    private static String target(String description) {
        return description.substring(0, description.indexOf("。"));
    }
}
