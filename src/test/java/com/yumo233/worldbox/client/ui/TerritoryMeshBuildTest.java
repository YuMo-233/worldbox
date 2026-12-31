package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TerritoryMeshBuildTest {
    @Test
    void emptyResultIsReusedUntilInputsChange() {
        TerritoryMeshBuild build = new TerritoryMeshBuild();
        Object surface = new Object();
        assertTrue(build.shouldRebuild(Long.MIN_VALUE, surface, false, 1_000, 500));
        build.remember(Long.MIN_VALUE, surface, 1_000);

        assertFalse(build.shouldRebuild(Long.MIN_VALUE, surface, false, 1_016, 500));
        assertFalse(build.shouldRebuild(Long.MIN_VALUE, surface, false, 2_000, 500));
        assertTrue(build.shouldRebuild(13, surface, false, 1_016, 500));
        assertTrue(build.shouldRebuild(Long.MIN_VALUE, new Object(), false, 1_016, 500));
    }

    @Test
    void visibleResultKeepsItsRebuildInterval() {
        TerritoryMeshBuild build = new TerritoryMeshBuild();
        Object surface = new Object();
        build.remember(12, surface, 1_000);

        assertFalse(build.shouldRebuild(13, surface, true, 1_499, 500));
        assertTrue(build.shouldRebuild(13, surface, true, 1_500, 500));
        assertFalse(build.shouldRebuild(12, surface, true, 1_500, 500));
    }

    @Test
    void releasingTheCacheAllowsTheSameSignatureToBuildAgain() {
        TerritoryMeshBuild build = new TerritoryMeshBuild();
        Object surface = new Object();
        build.remember(12, surface, 1_000);
        build.clear();

        assertTrue(build.shouldRebuild(12, surface, false, 1_016, 500));
    }
}
