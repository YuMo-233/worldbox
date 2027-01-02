package com.yumo233.worldbox.gametest;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import com.yumo233.worldbox.build.CityLayout.FarmSlot;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class TrialLifeConstructionEvidenceTest {
    private static final FarmSlot STARTER_FIELD = new FarmSlot(0, 12, 24, 7, 7, 69, new BlockPos(11, 68, 24));
    private static final FarmSlot EXPANSION = new FarmSlot(-1, 30, 24, 7, 7, 69, new BlockPos(29, 68, 24));
    private static final FarmSlot SECOND_EXPANSION = new FarmSlot(-2, 42, 24, 7, 7, 69, new BlockPos(41, 68, 24));
    private static final List<FarmSlot> FIELDS = List.of(STARTER_FIELD, EXPANSION, SECOND_EXPANSION);

    @Test
    void attributesTheWholeHarvestBatchToOneExpansionField() {
        assertSame(EXPANSION, TrialLifeEvidence.expansionSource(FIELDS,
                new long[] {BlockPos.asLong(31, 69, 25), BlockPos.asLong(34, 69, 28)}));
        assertSame(SECOND_EXPANSION, TrialLifeEvidence.expansionSource(FIELDS,
                new long[] {BlockPos.asLong(43, 69, 25)}));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS,
                new long[] {BlockPos.asLong(31, 69, 25), BlockPos.asLong(43, 69, 25)}));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS,
                new long[] {BlockPos.asLong(13, 69, 25), BlockPos.asLong(31, 69, 25)}));
    }

    @Test
    void ignoresMissingSourcesAndNonCropPositions() {
        assertNull(TrialLifeEvidence.expansionSource(FIELDS, new long[0]));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS, new long[] {BlockPos.asLong(13, 69, 25)}));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS, new long[] {BlockPos.asLong(30, 69, 25)}));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS, new long[] {BlockPos.asLong(31, 69, 27)}));
        assertNull(TrialLifeEvidence.expansionSource(FIELDS, new long[] {BlockPos.asLong(31, 68, 25)}));
    }
}
