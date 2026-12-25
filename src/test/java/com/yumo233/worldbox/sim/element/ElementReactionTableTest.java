package com.yumo233.worldbox.sim.element;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** {@link ElementReactionTable} 的反应规则与方向对称性（Item 694 · 649）。 */
class ElementReactionTableTest {

    @Test
    void fireAndWaterExtinguishOrSteam() {
        List<ElementReaction> fw = ElementReactionTable.react(Element.FIRE, Element.WATER);
        assertFalse(fw.isEmpty(), "fire+water must react");
        // 无论哪个方向，火这一格都必须熄灭（变蒸汽或清空），水这一格留下或成汽。
        for (ElementReaction r : fw) {
            assertTrue(r.self() == Element.STEAM || r.self() == Element.NONE,
                    "fire cell must not survive water");
            assertTrue(r.neighbor() == Element.WATER || r.neighbor() == Element.STEAM,
                    "water cell must persist or become steam");
        }
    }

    @Test
    void lavaAndWaterMakesStone() {
        List<ElementReaction> r = ElementReactionTable.react(Element.LAVA, Element.WATER);
        assertEquals(1, r.size());
        assertEquals(Element.STONE, r.get(0).self());
        assertEquals(Element.STEAM, r.get(0).neighbor());
    }

    @Test
    void fireIgnitesPlant() {
        List<ElementReaction> r = ElementReactionTable.react(Element.FIRE, Element.PLANT);
        assertEquals(1, r.size());
        assertEquals(Element.FIRE, r.get(0).self());
        assertEquals(Element.FIRE, r.get(0).neighbor());
    }

    @Test
    void directionIsSymmetric() {
        // react(a,b) 与 react(b,a) 的结果应互为镜像。
        List<ElementReaction> ab = ElementReactionTable.react(Element.WATER, Element.DIRT);
        List<ElementReaction> ba = ElementReactionTable.react(Element.DIRT, Element.WATER);
        assertEquals(ab.size(), ba.size());
        for (int i = 0; i < ab.size(); i++) {
            assertEquals(ab.get(i).self(), ba.get(i).neighbor());
            assertEquals(ab.get(i).neighbor(), ba.get(i).self());
        }
    }

    @Test
    void unknownPairsDoNotReact() {
        assertTrue(ElementReactionTable.react(Element.STONE, Element.STONE).isEmpty());
        assertTrue(ElementReactionTable.react(Element.NONE, Element.FIRE).isEmpty());
        assertTrue(ElementReactionTable.react(Element.STONE, Element.WATER).isEmpty());
        assertFalse(ElementReactionTable.hasReaction(Element.STONE, Element.WATER));
    }
}
