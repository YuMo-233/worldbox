package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class HomeImprovementTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        net.neoforged.fml.loading.FMLPaths.loadAbsolutePaths(java.nio.file.Path.of("build", "tmp", "test-world").toAbsolutePath());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void needsOccupiedWoodenHomesAndSpareMaterials() {
        var data = new HomeImprovement();
        var plan = plan(1, 2, List.of());
        assertTrue(data.next(plan, 1, 0, 100, 100, key -> true).isEmpty());
        assertTrue(data.next(plan, 1, 2, 8, 100, key -> true).isEmpty());
        assertTrue(data.next(plan, 1, 2, 100, 8, key -> true).isEmpty());
        assertTrue(data.next(plan(3, 2, List.of()), 1, 2, 100, 100, key -> true).isEmpty());
        assertTrue(data.next(plan, 1, 2, 100, 100, key -> false).isEmpty());
        var first = data.next(plan, 1, 1, 100, 100, key -> true).orElseThrow();
        assertEquals(plan.houses().getFirst(), first.house());
        assertTrue(first.changes().size() <= 8);
        assertEquals(first.changes().size(), first.stoneCost() + first.woodCost());
        assertTrue(data.start(first, (wood, stone) -> true));
        data.finish(first, change -> true);
        assertTrue(data.next(plan, 2, 1, 100, 100, key -> true).isEmpty());
        assertEquals(plan.houses().get(1), data.next(plan, 2, 2, 100, 100, key -> true).orElseThrow().house());
    }

    @Test
    void upgradesARealCompactArchigenxHouseUsingCityLayoutPositions() {
        var plan = CityLayout.plan(0x51EDL, 5, 500, 500, 1, 8, 1024, 66, (x, z) -> 76,
                0, List.of(), farm -> true, true, true);
        var project = new HomeImprovement().next(plan, 1, 1, 100, 100, key -> true).orElseThrow();
        assertEquals(plan.houses().getFirst(), project.house());
        assertTrue(project.stoneCost() >= 2);
        for (var change : project.changes()) {
            assertSame(change.expected(), plan.blocks().get(change.position().asLong()));
            assertEquals(CityBuilder.Stage.HOUSE, plan.placements().get(change.position().asLong()).stage());
        }
    }

    @Test
    void avoidsFarmAndOccupiedPositionsAndKeepsEaveOrientation() {
        var protectedBlock = new BlockPos(4, 64, 4);
        var farm = new CityLayout.FarmSlot(0, 0, 3, 1, 2, 65, new BlockPos(-1, 64, 4));
        var plan = plan(1, 1, List.of(farm));
        var project = new HomeImprovement().next(plan, 2, 1, 100, 100, key -> key != protectedBlock.asLong()).orElseThrow();
        assertTrue(project.changes().stream().noneMatch(change -> change.position().equals(protectedBlock)));
        assertTrue(project.changes().stream().noneMatch(change -> farm.contains(change.position().getX(), change.position().getZ())));
        assertTrue(project.changes().stream().noneMatch(change -> Math.abs(change.position().getX() - 2)
                + Math.abs(change.position().getZ()) <= 1));
        var eave = project.changes().stream().filter(change -> change.replacement().is(Blocks.SPRUCE_STAIRS))
                .findFirst().orElseThrow();
        assertEquals(Direction.EAST, eave.replacement().getValue(StairBlock.FACING));
        assertTrue(project.changes().stream().anyMatch(change -> change.replacement().is(Blocks.SPRUCE_PLANKS)));
        assertTrue(project.changes().stream().anyMatch(change -> change.replacement().is(Blocks.COBBLESTONE)));
    }

    @Test
    void chargesOnceAndRestoresOnlyInstalledChangesAfterReloadAndReplan() {
        var data = new HomeImprovement();
        var plan = plan(1, 1, List.of());
        var project = data.next(plan, 3, 1, 100, 100, key -> true).orElseThrow();
        assertFalse(data.start(project, (wood, stone) -> false));
        assertTrue(data.active(plan.cityId()).isEmpty());
        var payments = new AtomicInteger();
        HomeImprovement.Payment pay = (wood, stone) -> {
            payments.incrementAndGet();
            return true;
        };
        assertTrue(data.start(project, pay));
        assertFalse(data.start(project, pay));
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        data = HomeImprovement.load(data.save(new CompoundTag(), registries), registries);
        var resumed = data.active(plan.cityId()).orElseThrow();
        assertEquals(project, resumed);
        assertFalse(data.start(resumed, pay));
        assertEquals(1, payments.get());
        var installed = resumed.changes().getFirst();
        var skipped = resumed.changes().get(1);
        data.finish(resumed, installed::equals);
        assertTrue(data.active(plan.cityId()).isEmpty());
        assertTrue(data.next(plan, 4, 1, 100, 100, key -> true).isEmpty());
        data = HomeImprovement.load(data.save(new CompoundTag(), registries), registries);
        var rebuilt = plan(1, 2, List.of());
        assertTrue(data.next(rebuilt, 3, 2, 100, 100, key -> true).isEmpty());
        assertNotEquals(plan.fingerprint(), rebuilt.fingerprint());
        var preserved = data.preserve(rebuilt);
        assertSame(installed.replacement(), preserved.blocks().get(installed.position().asLong()));
        assertSame(skipped.expected(), preserved.blocks().get(skipped.position().asLong()));
        assertSame(rebuilt.placements(), preserved.placements());
        assertSame(preserved, data.preserve(preserved));
        data.clearCity(plan.cityId());
        assertSame(rebuilt, data.preserve(rebuilt));
    }

    private static CityLayout.Plan plan(int tier, int houseCount, List<CityLayout.FarmSlot> farms) {
        var homes = new ArrayList<CityLayout.House>();
        Map<Long, BlockState> blocks = new HashMap<>();
        Map<Long, CityLayout.Placement> placements = new HashMap<>();
        for (int i = 0; i < houseCount; i++) {
            int left = i * 10;
            homes.add(new CityLayout.House(i, left, 0, 5, 64, left + 2, 0, Direction.NORTH));
            for (int z = 0; z < 5; z++) {
                for (int x = left; x < left + 5; x++) {
                    blocks.put(BlockPos.asLong(x, 64, z), Blocks.OAK_PLANKS.defaultBlockState());
                }
            }
            blocks.put(BlockPos.asLong(left + 4, 65, 2), Blocks.OAK_PLANKS.defaultBlockState());
            blocks.put(BlockPos.asLong(left + 4, 66, 2), Blocks.GLASS_PANE.defaultBlockState());
            blocks.put(BlockPos.asLong(left + 4, 68, 2),
                    Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
            for (long block : blocks.keySet()) {
                placements.putIfAbsent(block, new CityLayout.Placement(CityBuilder.Stage.HOUSE, i, false));
            }
        }
        return new CityLayout.Plan(5, tier, houseCount, houseCount, houseCount, 0, 0, farms.size(), false, 0,
                blocks.size(), houseCount, null, List.of(), farms, Map.copyOf(blocks), List.copyOf(homes),
                List.of(), null, Map.copyOf(placements));
    }
}
