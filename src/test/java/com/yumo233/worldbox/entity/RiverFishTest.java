package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class RiverFishTest {
    @Test
    void refusesIsolatedWaterIrrigationAndDeepChannelsWithoutEnoughWidth() {
        byte[] depth = new byte[RiverFish.WIDTH * RiverFish.WIDTH];
        int x = RiverFish.MARGIN;
        int z = RiverFish.MARGIN;
        depth[site(x, z)] = 2;
        depth[site(x - 1, z)] = -1;
        for (int offset = 0; offset < 8; offset++) {
            depth[site(x + offset, z + 3)] = 1;
            depth[site(x + offset, z + 6)] = 2;
        }

        var habitat = RiverFish.habitat(depth);
        assertEquals(0, habitat.capacity());
        assertTrue(habitat.sites().isEmpty());
    }

    @Test
    void keepsWideDeepWaterConnectedToTheOfferedShallows() {
        byte[] depth = new byte[RiverFish.WIDTH * RiverFish.WIDTH];
        int x = RiverFish.MARGIN + 2;
        int z = RiverFish.MARGIN + 2;
        int shore = site(x, z);
        depth[shore - 1] = -1;
        depth[shore] = 1;
        depth[shore + 1] = 1;
        for (int dz = 0; dz < 3; dz++) {
            for (int dx = 2; dx < 4; dx++) depth[site(x + dx, z + dz)] = 2;
        }

        assertEquals(List.of(shore), RiverFish.habitat(depth).sites());
        depth[shore + 1] = 0;
        var disconnected = RiverFish.habitat(depth);
        assertTrue(disconnected.sites().stream().allMatch(site -> depth[site] == 2));
        assertEquals(1, disconnected.capacity());
    }

    @Test
    void formalRiverLakesMapHasFishableShallowsNearTheNaturalBank() {
        var preset = RealmMapPreset.RIVER_LAKES;
        var terrain = new SandboxBoardTerrain(preset.seed(), preset.size());
        int surface = SandboxParams.SEA_LEVEL - 1;
        int shoreX = 379;
        int shoreZ = 501;
        int x0 = (shoreX & ~15) - RiverFish.MARGIN;
        int z0 = (shoreZ & ~15) - RiverFish.MARGIN;
        byte[] depth = new byte[RiverFish.WIDTH * RiverFish.WIDTH];
        for (int z = 0; z < RiverFish.WIDTH; z++) {
            for (int x = 0; x < RiverFish.WIDTH; x++) {
                int top = terrain.topSolidAt(x0 + x, z0 + z);
                if (top < surface) depth[site(x, z)] = (byte) Math.min(2, surface - top);
                else if (top <= surface + 1) depth[site(x, z)] = -1;
            }
        }

        var habitat = RiverFish.habitat(depth);
        assertTrue(habitat.capacity() > 0);
        assertTrue(habitat.sites().contains(site(shoreX - x0, shoreZ - z0)));
        assertTrue(habitat.sites().stream().allMatch(site -> depth[site] == 1));
    }

    @Test
    void savesUnloadedStockAndEnforcesSlowRecoveryAfterCapture() {
        var population = new RiverFish.Population();
        var caught = new UUID(0, 1);
        long home = 10L;
        population.spawned(caught, home, 100);
        population.spawned(new UUID(0, 2), home, 100);

        var restored = RiverFish.Population.load(population.save(new CompoundTag(), null), null);
        restored.remember(caught, home);
        assertEquals(2, restored.size());
        assertEquals(0, restored.available(home, 2, 100));
        restored.lost(caught, 500);

        var recovery = RiverFish.Population.load(restored.save(new CompoundTag(), null), null);
        long ready = 500 + RiverFish.RECOVERY_TICKS;
        assertEquals(0, recovery.available(home, 3, ready - 1));
        assertEquals(1, recovery.available(home, 3, ready));
        recovery.spawned(new UUID(0, 3), home, ready);
        assertEquals(0, recovery.available(home, 3, ready + 1));
    }

    @Test
    void unloadedFishConsumeTheSameFixedWorldCap() {
        var population = new RiverFish.Population();
        for (int i = 0; i < RiverFish.WORLD_CAP; i++) population.remember(new UUID(1, i), i);

        var restored = RiverFish.Population.load(population.save(new CompoundTag(), null), null);
        assertEquals(0, restored.available(999L, 3, RiverFish.RECOVERY_TICKS));
    }

    private static int site(int x, int z) {
        return z * RiverFish.WIDTH + x;
    }
}
