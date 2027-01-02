package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CityLayoutCapacityTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), java.util.List.of(), java.util.Map.of());
        }
        net.neoforged.fml.loading.FMLPaths.loadAbsolutePaths(
                java.nio.file.Path.of("build", "tmp", "test-world").toAbsolutePath());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void assignsEightResidentsPerHomeAndKeepsOneSpare() {
        for (int tier = 1; tier <= 4; tier++) {
            assertEquals(1, CityLayout.filledPlots(tier, 0));
            assertEquals(2, CityLayout.filledPlots(tier, 1));
            assertEquals(2, CityLayout.filledPlots(tier, 8));
            assertEquals(3, CityLayout.filledPlots(tier, 9));
            assertEquals(3, CityLayout.filledPlots(tier, 16));
            assertEquals(4, CityLayout.filledPlots(tier, 17));
            assertEquals(CityLayout.fingerprint(tier, 1), CityLayout.fingerprint(tier, 8));
            assertNotEquals(CityLayout.fingerprint(tier, 8), CityLayout.fingerprint(tier, 9));
        }
    }

    @Test
    void capsHousingAtEachTierLimit() {
        int[] limits = {12, 32, 112, 160};
        for (int tier = 1; tier <= 4; tier++) {
            int limit = limits[tier - 1];
            int belowLimit = (limit - 2) * 8;
            assertEquals(limit - 1, CityLayout.filledPlots(tier, belowLimit));
            assertEquals(limit, CityLayout.filledPlots(tier, belowLimit + 1));
            assertEquals(limit, CityLayout.filledPlots(tier, 10_000));
        }
    }
}
