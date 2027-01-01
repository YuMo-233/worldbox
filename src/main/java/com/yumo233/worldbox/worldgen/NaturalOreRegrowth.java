package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Candidate;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Ore;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Position;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/** 区块保存实际生成的原始矿位。只有采掉这些位置的天然矿，才触发逐块再生。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID)
public final class NaturalOreRegrowth {
    private static final int TICKS_PER_STEP = 20;
    private static final int BASE_SECONDS = 6;
    private static final int RICHNESS_SECONDS = 48;
    private static final Map<ServerLevel, Set<ChunkPos>> ACTIVE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final AttachmentType<Progress> ATTACHMENT = AttachmentType.<Progress>builder(() -> {
        throw new IllegalStateException("天然矿记录只能由区块生成器创建");
    }).serialize(new IAttachmentSerializer<CompoundTag, Progress>() {
        @Override
        public Progress read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider registries) {
            Progress progress = Progress.read(tag);
            if (!(holder instanceof ChunkAccess chunk) || progress.vein().blocks().stream().anyMatch(site -> {
                BlockPos pos = blockPos(site);
                return !new ChunkPos(pos).equals(chunk.getPos()) || chunk.isOutsideBuildHeight(pos);
            })) {
                throw new IllegalArgumentException("天然矿记录包含区块外的矿位");
            }
            return progress;
        }

        @Override
        public CompoundTag write(Progress progress, HolderLookup.Provider registries) {
            return progress.write();
        }
    }).build();

    public record Vein(Ore ore, List<Position> blocks) {
        public Vein {
            blocks = List.copyOf(blocks);
        }

        public int capacity() {
            return blocks.size();
        }

        /** 一簇矿每隔这些游戏刻最多补一块，原始容量大的矿簇补得更快。 */
        public int ticksPerBlock() {
            return (BASE_SECONDS + RICHNESS_SECONDS / capacity()) * TICKS_PER_STEP;
        }
    }

    private NaturalOreRegrowth() {}

    @SubscribeEvent
    public static void registerAttachment(RegisterEvent event) {
        event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "natural_ore_regrowth"), () -> ATTACHMENT);
    }

    /** 只读取已加载区块的生成记录，无记录时为空。存量应查询实际露出的方块。 */
    public static Optional<Vein> veinInLoadedChunk(ServerLevel level, int chunkX, int chunkZ) {
        if (!SandboxDimension.isSandbox(level)) return Optional.empty();
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null) return Optional.empty();
        return chunk.getExistingData(ATTACHMENT).map(Progress::vein);
    }

    static void recordGeneratedVein(ChunkAccess chunk, Candidate candidate) {
        chunk.setData(ATTACHMENT, Progress.generated(candidate));
    }

    static BlockState oreBlock(Ore ore) {
        return switch (ore) {
            case COAL -> Blocks.COAL_ORE.defaultBlockState();
            case IRON -> Blocks.IRON_ORE.defaultBlockState();
            case DIAMOND -> Blocks.DIAMOND_ORE.defaultBlockState();
        };
    }

    public static void recordResidentMining(ServerLevel level, BlockPos pos, BlockState ore) {
        if (!SandboxDimension.isSandbox(level)) return;
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk != null && chunk.getBlockState(pos).is(Blocks.STONE)) {
            recordMining(level, chunk, pos, ore, Site.MINED_STONE);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) return;
        LevelChunk chunk = loadedChunk(level, event.getPos());
        if (chunk != null) recordMining(level, chunk, event.getPos(), event.getState(), Site.PLAYER_BREAK);
    }

    private static void recordMining(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState ore, Site after) {
        Progress before = chunk.getExistingDataOrNull(ATTACHMENT);
        if (before == null || ore != oreBlock(before.vein().ore())) return;
        int site = before.indexOf(pos);
        if (site < 0) return;
        Site previous = before.sites().get(site);
        if (previous != Site.NATURAL && !(after == Site.MINED_STONE && previous == Site.PLAYER_BREAK)) return;
        chunk.setData(ATTACHMENT, before.withSite(site, after));
        track(level, chunk.getPos());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) return;
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snapshot : multi.getReplacedBlockSnapshots()) {
                distinguishPlacement(level, snapshot);
            }
        } else {
            distinguishPlacement(level, event.getBlockSnapshot());
        }
    }

    private static void distinguishPlacement(ServerLevel level, BlockSnapshot snapshot) {
        BlockPos pos = snapshot.getPos();
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk == null) return;
        Progress before = chunk.getExistingDataOrNull(ATTACHMENT);
        BlockState replaced = snapshot.getState();
        if (before == null || replaced == chunk.getBlockState(pos)) return;
        int site = before.indexOf(pos);
        if (site < 0) return;
        Site state = before.sites().get(site);
        Site placed = state.afterPlacement(replaced == oreBlock(before.vein().ore()));
        if (placed != state) chunk.setData(ATTACHMENT, before.withSite(site, placed));
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) return;
        Progress progress = event.getChunk().getExistingDataOrNull(ATTACHMENT);
        if (progress != null && progress.hasPendingSite()) track(level, event.getChunk().getPos());
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Set<ChunkPos> chunks = ACTIVE.get(level);
        if (chunks != null) chunks.remove(event.getChunk().getPos());
    }

    private static void track(ServerLevel level, ChunkPos chunk) {
        ACTIVE.computeIfAbsent(level, ignored -> ConcurrentHashMap.newKeySet()).add(chunk);
    }

    private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % TICKS_PER_STEP != 0) return;
        Set<ChunkPos> chunks = ACTIVE.get(level);
        if (chunks == null) return;
        Set<Long> inTransit = new HashSet<>();
        var sim = SimHost.peek(level.getServer());
        if (sim != null && sim.usesPhysicalFood()) {
            for (CivicJob job : sim.civic().jobs()) {
                if (job.kind != CivicJob.Kind.ORE || job.stage != CivicJob.Stage.RETURNING || !job.hasCargo()) continue;
                for (long source : job.sourceBlocks) inTransit.add(source);
            }
        }
        for (ChunkPos pos : chunks) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) continue;
            Progress before = chunk.getExistingDataOrNull(ATTACHMENT);
            if (before == null) {
                chunks.remove(pos);
                continue;
            }
            Progress after = regrow(level, chunk, before, inTransit);
            if (after != before) chunk.setData(ATTACHMENT, after);
            if (!after.hasPendingSite()) chunks.remove(pos);
        }
    }

    private static Progress regrow(ServerLevel level, LevelChunk chunk, Progress progress, Set<Long> inTransit) {
        BlockState ore = oreBlock(progress.vein().ore());
        for (int i = 0; i < progress.vein().capacity(); i++) {
            Site site = progress.sites().get(i);
            if (site != Site.PLAYER_BREAK && site != Site.MINED_STONE) continue;
            BlockState actual = chunk.getBlockState(blockPos(progress.vein().blocks().get(i)));
            progress = progress.withSite(i, site.afterObservation(actual == ore, actual.is(Blocks.STONE)));
        }
        Progress checked = progress;
        return checked.advance(i -> {
            BlockPos pos = blockPos(checked.vein().blocks().get(i));
            if (inTransit.contains(pos.asLong())) return false;
            BlockState actual = chunk.getBlockState(pos);
            boolean exposed = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX() & 15, pos.getZ() & 15) <= pos.getY();
            return checked.sites().get(i).canRegrow(actual.isAir(), actual.is(Blocks.STONE), exposed,
                    CityBuilder.ownsBlock(level.getServer(), pos));
        }, i -> {
            BlockPos pos = blockPos(checked.vein().blocks().get(i));
            if (!level.setBlock(pos, ore, Block.UPDATE_ALL)) return false;
            OverlayRefreshQueue.markColumns(pos.getX(), pos.getZ());
            return true;
        });
    }

    private static BlockPos blockPos(Position site) {
        return new BlockPos(site.x(), site.y(), site.z());
    }

    // 序号写入区块存档。
    enum Site {
        NATURAL, PLAYER_BREAK, EMPTY, MINED_STONE, REPLACED;

        Site afterObservation(boolean orePresent, boolean stonePresent) {
            // BreakEvent 先于方块改变，实际拆除失败则取消这次再生。
            if (this == PLAYER_BREAK) return orePresent ? NATURAL : EMPTY;
            if (this == MINED_STONE && !stonePresent) return EMPTY;
            return this;
        }

        Site afterPlacement(boolean replacedOre) {
            return switch (this) {
                case NATURAL -> REPLACED;
                case PLAYER_BREAK -> replacedOre ? REPLACED : EMPTY;
                case MINED_STONE -> EMPTY;
                default -> this;
            };
        }

        boolean depleted() {
            return this == EMPTY || this == MINED_STONE;
        }

        boolean canRegrow(boolean air, boolean stone, boolean exposed, boolean owned) {
            return depleted() && exposed && !owned && (air || (this == MINED_STONE && stone));
        }
    }

    record Progress(Vein vein, List<Site> sites, int ticksRemaining) {
        Progress {
            sites = List.copyOf(sites);
        }

        static Progress generated(Candidate candidate) {
            Vein vein = new Vein(candidate.ore(), candidate.blocks());
            return new Progress(vein, Collections.nCopies(vein.capacity(), Site.NATURAL), vein.ticksPerBlock());
        }

        int indexOf(BlockPos pos) {
            return vein.blocks().indexOf(new Position(pos.getX(), pos.getY(), pos.getZ()));
        }

        boolean hasPendingSite() {
            return sites.stream().anyMatch(site -> site.depleted() || site == Site.PLAYER_BREAK);
        }

        Progress withSite(int index, Site site) {
            if (sites.get(index) == site) return this;
            List<Site> changed = new ArrayList<>(sites);
            changed.set(index, site);
            return new Progress(vein, changed, ticksRemaining);
        }

        Progress advance(IntPredicate canRestore, IntPredicate restore) {
            for (int i = 0; i < sites.size(); i++) {
                if (!sites.get(i).depleted() || !canRestore.test(i)) continue;
                if (ticksRemaining > TICKS_PER_STEP) return new Progress(vein, sites, ticksRemaining - TICKS_PER_STEP);
                if (restore.test(i)) return new Progress(vein, withSite(i, Site.NATURAL).sites(), vein.ticksPerBlock());
            }
            return this;
        }

        CompoundTag write() {
            CompoundTag tag = new CompoundTag();
            tag.putString("ore", vein.ore().name());
            tag.putLongArray("positions", vein.blocks().stream().mapToLong(pos -> blockPos(pos).asLong()).toArray());
            tag.putIntArray("sites", sites.stream().mapToInt(Site::ordinal).toArray());
            tag.putInt("remaining", ticksRemaining);
            return tag;
        }

        static Progress read(CompoundTag tag) {
            long[] positions = tag.getLongArray("positions");
            int[] states = tag.getIntArray("sites");
            if (positions.length < 2 || positions.length > SandboxSurfaceOres.LARGE_MAXIMUM
                    || states.length != positions.length) {
                throw new IllegalArgumentException("天然矿记录的矿位数量不合法");
            }
            List<Position> blocks = new ArrayList<>(positions.length);
            List<Site> sites = new ArrayList<>(states.length);
            Site[] allSites = Site.values();
            for (int i = 0; i < positions.length; i++) {
                BlockPos pos = BlockPos.of(positions[i]);
                Position block = new Position(pos.getX(), pos.getY(), pos.getZ());
                if (blocks.contains(block) || states[i] < 0 || states[i] >= allSites.length) {
                    throw new IllegalArgumentException("天然矿记录包含无效矿位");
                }
                blocks.add(block);
                sites.add(allSites[states[i]]);
            }
            Vein vein = new Vein(Ore.valueOf(tag.getString("ore")), blocks);
            int remaining = Math.clamp(tag.getInt("remaining"), TICKS_PER_STEP, vein.ticksPerBlock());
            return new Progress(vein, sites, remaining);
        }
    }
}
