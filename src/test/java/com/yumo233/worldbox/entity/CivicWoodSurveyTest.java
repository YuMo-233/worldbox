package com.yumo233.worldbox.entity;

import static com.yumo233.worldbox.entity.CivicHarvest.WOOD_SURVEY_MAX_WAIT;
import static com.yumo233.worldbox.entity.CivicHarvest.WOOD_SURVEY_RETRY_TICKS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.minecraft.world.level.ChunkPos;

class CivicWoodSurveyTest {
    @Test
    void unavailableCellsAreTriedOncePerSurveyAndCanBeRetriedAfterCooldown() {
        var near = new ChunkPos(5, 5);
        var far = new ChunkPos(8, 5);
        var survey = new CivicHarvest.WoodSurvey(List.of(near, far));

        assertEquals(near, survey.advance(0, chunk -> false));
        assertEquals(near, survey.advance(WOOD_SURVEY_MAX_WAIT - 1, chunk -> false));
        assertEquals(far, survey.advance(WOOD_SURVEY_MAX_WAIT, chunk -> false));
        assertEquals(far, survey.advance(2L * WOOD_SURVEY_MAX_WAIT - 1, chunk -> false));

        long exhausted = 2L * WOOD_SURVEY_MAX_WAIT;
        assertNull(survey.advance(exhausted, chunk -> false));
        assertTrue(survey.coolingDown(exhausted));
        long retry = exhausted + WOOD_SURVEY_RETRY_TICKS;
        assertNull(survey.advance(retry - 1, chunk -> {
            throw new AssertionError("冷却期间不应重新探查已走完的勘察格。");
        }));
        assertFalse(survey.coolingDown(retry));
        assertEquals(near, survey.advance(retry, chunk -> false));
    }

    @Test
    void readyCellsAreSkippedWithoutUsingTheirWaitBudget() {
        var loaded = new ChunkPos(5, 5);
        var loading = new ChunkPos(8, 5);
        var last = new ChunkPos(11, 5);
        var survey = new CivicHarvest.WoodSurvey(List.of(loaded, loading, last));
        var ready = new HashSet<>(Set.of(loaded, last));

        assertEquals(loading, survey.advance(0, ready::contains));
        ready.add(loading);
        assertNull(survey.advance(1, ready::contains));
        assertTrue(survey.coolingDown(1));
    }
}
