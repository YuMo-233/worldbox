package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.entity.TimberRegrowth.Change;
import com.yumo233.worldbox.entity.TimberRegrowth.Data;
import com.yumo233.worldbox.entity.TimberRegrowth.Plant;
import com.yumo233.worldbox.entity.TimberRegrowth.Site;
import com.yumo233.worldbox.entity.TimberRegrowth.SiteStatus;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

class TimberRegrowthTest {
    @BeforeAll
    static void bootstrap() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), java.util.List.of(), java.util.Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void waitsAndReloadsOnlyTheOriginalRootAndTreeStates() {
        long due = 100L + TimberRegrowth.GROW_TICKS;
        Site site = tree(new BlockPos(-17, 72, -3), due);
        Data data = new Data();
        data.schedule(site);
        data.schedule(tree(site.root(), due + 40));
        Data loaded = Data.load(data.save(new CompoundTag(), null), null);

        loaded.advance(due - 1, ignored -> fail("砍伐后应等待恢复"));
        List<Site> finished = new ArrayList<>();
        loaded.advance(due, finished::add);
        assertEquals(List.of(site), finished);
        assertFalse(loaded.ready(due + 40));
    }

    @Test
    void capsDueWorkAndRetriesAnUnloadedSiteWithoutLosingIt() {
        Data data = new Data();
        for (int i = 0; i <= TimberRegrowth.SITE_BUDGET; i++) {
            data.schedule(tree(new BlockPos(i * 16, 72, 0), 120L));
        }
        List<Site> attempts = new ArrayList<>();
        data.advance(120L, site -> {
            attempts.add(site);
            return site.root().getX() != 0;
        });
        assertEquals(TimberRegrowth.SITE_BUDGET, attempts.size());
        assertTrue(data.ready(121L));
        List<Site> finished = new ArrayList<>();
        data.advance(121L, finished::add);
        assertEquals(1, finished.size());
        assertFalse(data.ready(119L + TimberRegrowth.RETRY_TICKS));
        data.advance(120L + TimberRegrowth.RETRY_TICKS, finished::add);
        assertEquals(new BlockPos(0, 72, 0), finished.getLast().root());
        assertFalse(data.ready(Long.MAX_VALUE));
    }

    @Test
    void preparesOriginalLogsAndLeavesAndKeepsExistingNaturalLeaves() {
        Site site = tree(new BlockPos(4, 72, 8), 0L);
        Map<BlockPos, BlockState> world = new HashMap<>();
        world.put(site.root().below(), Blocks.GRASS_BLOCK.defaultBlockState());
        List<Change> changes = new ArrayList<>();
        assertEquals(SiteStatus.READY, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), pos -> false, changes));
        assertEquals(site.blocks(), changes.stream().map(Change::plant).toList());

        Plant leaf = site.blocks().getLast();
        world.put(leaf.pos(), leaf.state().setValue(LeavesBlock.DISTANCE, 3));
        changes.clear();
        assertEquals(SiteStatus.READY, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), pos -> false, changes));
        assertEquals(3, changes.size());
    }

    @Test
    void defersUnknownTerrainAndRejectsOccupiedOrProtectedFootprints() {
        Site site = tree(new BlockPos(4, 72, 8), 0L);
        Map<BlockPos, BlockState> world = new HashMap<>();
        world.put(site.root().below(), Blocks.DIRT.defaultBlockState());
        assertEquals(SiteStatus.UNLOADED, TimberRegrowth.prepare(site, world::get, pos -> false, new ArrayList<>()));
        assertEquals(SiteStatus.BLOCKED, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), site.root()::equals, new ArrayList<>()));

        world.put(site.root().below(), Blocks.FARMLAND.defaultBlockState());
        assertEquals(SiteStatus.BLOCKED, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), pos -> false, new ArrayList<>()));
        world.put(site.root().below(), Blocks.DIRT.defaultBlockState());
        world.put(site.root().above(2), Blocks.OAK_PLANKS.defaultBlockState());
        assertEquals(SiteStatus.BLOCKED, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), pos -> false, new ArrayList<>()));
        world.remove(site.root().above(2));
        Plant leaf = site.blocks().getLast();
        world.put(leaf.pos(), leaf.state().setValue(LeavesBlock.PERSISTENT, true));
        assertEquals(SiteStatus.BLOCKED, TimberRegrowth.prepare(site,
                pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), pos -> false, new ArrayList<>()));
    }

    private static Site tree(BlockPos root, long due) {
        BlockState log = Blocks.BIRCH_LOG.defaultBlockState();
        return new Site(root, Blocks.DIRT.defaultBlockState(), List.of(
                new Plant(root, log), new Plant(root.above(), log),
                new Plant(root.above(2), log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)),
                new Plant(root.above(3), Blocks.BIRCH_LEAVES.defaultBlockState())), due);
    }
}
