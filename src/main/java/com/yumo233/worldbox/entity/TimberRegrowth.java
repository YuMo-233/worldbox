package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sandbox.SandboxChunkManager;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** 只恢复居民完整砍下的树。根位、原木方向、树冠随棋盘存档。 */
public final class TimberRegrowth {
    static final int GROW_TICKS = 2 * 60 * 20;
    static final int RETRY_TICKS = 30 * 20;
    static final int SITE_BUDGET = 4;
    private static final int STEP_TICKS = 20;
    private static final int MAX_FOOTPRINT = 96 + 5 * 4 * 5;

    private TimberRegrowth() {}

    static Site capture(ServerLevel level, List<BlockPos> logs) {
        if (logs.isEmpty() || !SandboxDimension.isSandbox(level)) return null;
        BlockPos root = logs.getFirst();
        BlockState ground = HarvestSite.state(level, root.below());
        if (!HarvestSite.soil(ground)) return null;
        List<Plant> blocks = new ArrayList<>();
        BlockPos crown = root;
        for (BlockPos pos : logs) {
            BlockState log = HarvestSite.state(level, pos);
            if (!HarvestSite.rawLog(log)) return null;
            blocks.add(new Plant(pos, log));
            if (pos.getY() > crown.getY()) crown = pos;
        }
        for (BlockPos pos : BlockPos.betweenClosed(crown.offset(-2, -1, -2), crown.offset(2, 2, 2))) {
            BlockState leaf = HarvestSite.state(level, pos);
            if (HarvestSite.inside(level, pos) && naturalLeaf(leaf)) {
                blocks.add(new Plant(pos.immutable(), leaf));
            }
        }
        return new Site(root, ground, blocks, level.getGameTime() + GROW_TICKS);
    }

    static void schedule(ServerLevel level, Site site) {
        Data.get(level).schedule(site);
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)
                || level.getGameTime() % STEP_TICKS != 0) return;
        Data data = Data.get(level);
        if (!data.ready(level.getGameTime())) return;
        var sim = SimHost.peek(level.getServer());
        List<CityLayout.Plan> plans = new ArrayList<>();
        if (sim != null) {
            for (var city : sim.cities()) {
                CityLayout.Plan plan = CityBuilder.planOf(level.getServer(), city.id);
                if (plan != null) plans.add(plan);
            }
        }
        data.advance(level.getGameTime(), site -> replant(level, site, plans));
    }

    private static boolean replant(ServerLevel level, Site site, List<CityLayout.Plan> plans) {
        List<Change> changes = new ArrayList<>();
        SiteStatus status = prepare(site, pos -> HarvestSite.state(level, pos), pos ->
                !HarvestSite.inside(level, pos) || HarvestSite.playerPlaced(level, pos)
                        || HarvestSite.reserved(level, pos) || CityBuilder.ownsBlock(level.getServer(), pos)
                        || plans.stream().anyMatch(plan -> HarvestSite.Survey.containsStructure(plan, pos)
                                || plan.at(pos.getX(), pos.getY(), pos.getZ()) != null)
                        || level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ())
                                > Math.max(pos.getY(), site.root().getY()), changes);
        if (status != SiteStatus.READY) return status == SiteStatus.BLOCKED;

        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            if (HarvestSite.state(level, change.plant().pos()) != change.before()
                    || !level.setBlock(change.plant().pos(), change.plant().state(), Block.UPDATE_ALL)) {
                for (int restored = i - 1; restored >= 0; restored--) {
                    Change previous = changes.get(restored);
                    if (HarvestSite.state(level, previous.plant().pos()) == previous.plant().state()) {
                        level.setBlock(previous.plant().pos(), previous.before(), Block.UPDATE_ALL);
                    }
                }
                return false;
            }
        }
        Set<ChunkPos> chunks = new HashSet<>();
        for (Change change : changes) chunks.add(new ChunkPos(change.plant().pos()));
        for (ChunkPos chunk : chunks) {
            SandboxTreeIndex.queueChunk(level, chunk);
            SandboxChunkManager.markTreesDirty(chunk);
        }
        return true;
    }

    static SiteStatus prepare(Site site, Function<BlockPos, BlockState> read, Predicate<BlockPos> protectedAt,
                              List<Change> changes) {
        BlockPos groundPos = site.root().below();
        BlockState ground = read.apply(groundPos);
        if (ground == null) return SiteStatus.UNLOADED;
        if (!sameSoil(site.ground(), ground) || protectedAt.test(groundPos)) return SiteStatus.BLOCKED;
        for (Plant plant : site.blocks()) {
            BlockState existing = read.apply(plant.pos());
            if (existing == null) return SiteStatus.UNLOADED;
            if (protectedAt.test(plant.pos())) return SiteStatus.BLOCKED;
            if (existing.isAir()) {
                changes.add(new Change(plant, existing));
            } else if (!naturalLeaf(plant.state()) || !naturalLeaf(existing) || !existing.is(plant.state().getBlock())) {
                return SiteStatus.BLOCKED;
            }
        }
        return SiteStatus.READY;
    }

    private static boolean sameSoil(BlockState before, BlockState after) {
        return before == after || before.is(Blocks.DIRT) && after.is(Blocks.GRASS_BLOCK)
                || before.is(Blocks.GRASS_BLOCK) && after.is(Blocks.DIRT);
    }

    private static boolean naturalLeaf(BlockState state) {
        return state != null && state.getBlock() instanceof LeavesBlock && state.getFluidState().isEmpty()
                && state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT);
    }

    enum SiteStatus { READY, BLOCKED, UNLOADED }

    record Plant(BlockPos pos, BlockState state) {}
    record Change(Plant plant, BlockState before) {}

    record Site(BlockPos root, BlockState ground, List<Plant> blocks, long due) {
        Site {
            blocks = List.copyOf(blocks);
        }

        CompoundTag write() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("root", root.asLong());
            tag.putLong("due", due);
            tag.put("ground", BlockState.CODEC.encodeStart(NbtOps.INSTANCE, ground).getOrThrow());
            ListTag footprint = new ListTag();
            for (Plant plant : blocks) {
                CompoundTag block = new CompoundTag();
                block.putLong("pos", plant.pos().asLong());
                block.put("state", BlockState.CODEC.encodeStart(NbtOps.INSTANCE, plant.state()).getOrThrow());
                footprint.add(block);
            }
            tag.put("blocks", footprint);
            return tag;
        }

        static Site read(CompoundTag tag) {
            BlockPos root = BlockPos.of(tag.getLong("root"));
            BlockState ground = BlockState.CODEC.parse(NbtOps.INSTANCE, tag.getCompound("ground")).result().orElse(null);
            ListTag footprint = tag.getList("blocks", Tag.TAG_COMPOUND);
            if (!HarvestSite.soil(ground) || footprint.size() < HarvestSite.MIN_TREE_LOGS
                    || footprint.size() > MAX_FOOTPRINT) return null;
            List<Plant> blocks = new ArrayList<>();
            for (int i = 0; i < footprint.size(); i++) {
                CompoundTag block = footprint.getCompound(i);
                BlockState state = BlockState.CODEC.parse(NbtOps.INSTANCE, block.getCompound("state")).result().orElse(null);
                if (!HarvestSite.rawLog(state) && !naturalLeaf(state)) return null;
                blocks.add(new Plant(BlockPos.of(block.getLong("pos")), state));
            }
            if (!blocks.getFirst().pos().equals(root) || !HarvestSite.rawLog(blocks.getFirst().state())) return null;
            return new Site(root, ground, blocks, tag.getLong("due"));
        }
    }

    static final class Data extends SavedData {
        private static final SavedData.Factory<Data> FACTORY = new SavedData.Factory<>(Data::new, Data::load);
        private final PriorityQueue<Site> pending = new PriorityQueue<>(Comparator.comparingLong(Site::due)
                .thenComparingLong(site -> site.root().asLong()));
        private final Set<BlockPos> roots = new HashSet<>();

        static Data get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(FACTORY, "worldbox_timber_regrowth");
        }

        void schedule(Site site) {
            if (roots.add(site.root())) {
                pending.add(site);
                setDirty();
            }
        }

        boolean ready(long now) {
            return !pending.isEmpty() && pending.element().due() <= now;
        }

        void advance(long now, Predicate<Site> complete) {
            for (int i = 0; i < SITE_BUDGET && ready(now); i++) {
                Site site = pending.remove();
                if (complete.test(site)) roots.remove(site.root());
                else pending.add(new Site(site.root(), site.ground(), site.blocks(), now + RETRY_TICKS));
                setDirty();
            }
        }

        static Data load(CompoundTag tag, HolderLookup.Provider registries) {
            Data data = new Data();
            ListTag trees = tag.getList("trees", Tag.TAG_COMPOUND);
            for (int i = 0; i < trees.size(); i++) {
                Site site = Site.read(trees.getCompound(i));
                if (site != null) data.schedule(site);
            }
            data.setDirty(false);
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag trees = new ListTag();
            for (Site site : pending) trees.add(site.write());
            tag.put("trees", trees);
            return tag;
        }
    }
}
