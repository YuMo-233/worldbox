package com.yumo233.worldbox.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.worldgen.NaturalOreRegrowth.Progress;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth.Site;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Candidate;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Ore;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Position;

class NaturalOreRegrowthTest {
    private static final List<Position> IRON_SITES = List.of(
            new Position(6, 71, 7), new Position(7, 71, 7), new Position(6, 70, 8), new Position(5, 71, 7));

    @Test
    void usesOriginalRichnessAfterAllOreIsGone() {
        Progress poor = generated(3).withSite(0, Site.EMPTY).withSite(1, Site.EMPTY).withSite(2, Site.EMPTY);
        Progress rich = generated(4).withSite(0, Site.EMPTY).withSite(1, Site.EMPTY)
                .withSite(2, Site.EMPTY).withSite(3, Site.EMPTY);
        assertEquals(3, poor.vein().capacity());
        assertEquals(4, rich.vein().capacity());
        assertTrue(rich.vein().ticksPerBlock() < poor.vein().ticksPerBlock());
        assertEquals(generated(3).vein(), poor.vein());
        assertEquals(generated(4).vein(), rich.vein());
    }

    @Test
    void restoresOnlyOriginalDepletedSlotsOneAtATimeAndStopsAtCapacity() {
        Progress progress = generated(3).withSite(0, Site.MINED_STONE).withSite(1, Site.EMPTY);
        List<Position> restored = new ArrayList<>();
        IntPredicate place = index -> restored.add(IRON_SITES.get(index));
        int secondsPerBlock = progress.vein().ticksPerBlock() / 20;

        progress = advance(progress, secondsPerBlock - 1, ignored -> true, place);
        assertTrue(restored.isEmpty());
        progress = progress.advance(ignored -> true, place);
        assertEquals(List.of(IRON_SITES.get(0)), restored);
        assertEquals(List.of(Site.NATURAL, Site.EMPTY, Site.NATURAL), progress.sites());
        progress = advance(progress, secondsPerBlock, ignored -> true, place);
        assertEquals(List.of(IRON_SITES.get(0), IRON_SITES.get(1)), restored);
        assertFalse(progress.hasPendingSite());
        assertSame(progress, advance(progress, secondsPerBlock * 2, ignored -> true, place));
        assertEquals(2, restored.size());
    }

    @Test
    void pausesUnderAHighCoverOrBuildingAndResumesAfterUncovering() {
        Progress progress = generated(3).withSite(0, Site.EMPTY);
        progress = progress.advance(ignored -> true, ignored -> fail("尚未等够"));
        IntPredicate covered = index -> Site.EMPTY.canRegrow(true, false, false, false);
        IntPredicate owned = index -> Site.EMPTY.canRegrow(true, false, true, true);
        assertSame(progress, advance(progress, 60, covered, ignored -> fail("不应覆盖上层建筑")));
        assertSame(progress, advance(progress, 60, owned, ignored -> fail("不应占据归属建筑的空位")));
        Progress resumed = advance(progress, progress.ticksRemaining() / 20,
                index -> Site.EMPTY.canRegrow(true, false, true, false), index -> true);
        assertFalse(resumed.hasPendingSite());
    }

    @Test
    void acceptsOnlyAirAndStoneProvenToBeLeftByMining() {
        assertTrue(Site.EMPTY.canRegrow(true, false, true, false));
        assertFalse(Site.EMPTY.canRegrow(false, false, true, false));
        assertFalse(Site.EMPTY.canRegrow(false, true, true, false));
        assertTrue(Site.MINED_STONE.canRegrow(false, true, true, false));
        assertFalse(Site.MINED_STONE.canRegrow(false, true, true, true));
        Site playerStone = Site.MINED_STONE.afterPlacement(false);
        assertFalse(playerStone.canRegrow(false, true, true, false));
        assertTrue(playerStone.canRegrow(true, false, true, false));
        assertFalse(Site.NATURAL.afterPlacement(false).canRegrow(true, false, true, false));
        assertEquals(Site.NATURAL, Site.PLAYER_BREAK.afterObservation(true, false));
        assertEquals(Site.EMPTY, Site.PLAYER_BREAK.afterObservation(false, false));
        assertEquals(Site.EMPTY, Site.PLAYER_BREAK.afterPlacement(false));
    }

    @Test
    void roundTripsMiningProvenanceAndPartialProgressInChunkNbt() {
        Progress original = generated(4).withSite(0, Site.MINED_STONE).withSite(2, Site.EMPTY);
        original = advance(original, 3, index -> index == 2, ignored -> fail("尚未等够"));
        Progress loaded = Progress.read(original.write());
        assertEquals(original, loaded);
        assertEquals(4, loaded.vein().capacity());
        assertEquals(loaded.vein().ticksPerBlock() - 60, loaded.ticksRemaining());
        assertEquals(IRON_SITES, loaded.vein().blocks());
    }

    @Test
    void failedBlockWriteLeavesTheSitePendingForRetry() {
        Progress progress = generated(3).withSite(0, Site.EMPTY);
        Progress ready = advance(progress, progress.vein().ticksPerBlock() / 20 - 1, ignored -> true,
                ignored -> fail("尚未等够"));
        assertSame(ready, ready.advance(ignored -> true, ignored -> false));
        assertFalse(ready.advance(ignored -> true, ignored -> true).hasPendingSite());
    }

    @Test
    void biggestVeinPersistsAndRestoresAtMostOneBlockEveryEightSeconds() {
        List<Position> positions = IntStream.range(0, SandboxSurfaceOres.LARGE_MAXIMUM)
                .mapToObj(index -> new Position(3 + index % 5, 71, 3 + index / 5)).toList();
        Progress progress = Progress.generated(new Candidate(Ore.IRON, positions));
        for (int i = 0; i < positions.size(); i++) progress = progress.withSite(i, Site.EMPTY);
        Progress loaded = Progress.read(progress.write());
        assertEquals(positions, loaded.vein().blocks());
        assertEquals(160, loaded.vein().ticksPerBlock());
        List<Integer> restored = new ArrayList<>();
        advance(loaded, 16, ignored -> true, restored::add);
        assertEquals(List.of(0, 1), restored);
    }

    private static Progress generated(int capacity) {
        return Progress.generated(new Candidate(Ore.IRON, IRON_SITES.subList(0, capacity)));
    }

    private static Progress advance(Progress progress, int seconds, IntPredicate canRestore, IntPredicate place) {
        for (int second = 0; second < seconds; second++) progress = progress.advance(canRestore, place);
        return progress;
    }
}
