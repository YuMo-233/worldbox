package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.render.TreeSiteStore;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.SiteResources;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** 俯瞰和营地预览共用的地块读数，只在客户端主线程读取已有数据。 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class LandInspection {
    // 现存资源与 SiteResources 共用以落点为圆心、棋盘内半径 6 格的窗口。
    private static final int RADIUS = 6;
    private static final int RADIUS_SQUARED = RADIUS * RADIUS;
    private static final Heightmap.Types SURFACE = Heightmap.Types.WORLD_SURFACE;
    private static final OptionalInt UNKNOWN = OptionalInt.empty();
    private static ClientLevel owner;
    private static Cache<LevelChunk> cache;

    private LandInspection() {}

    public enum Terrain { UNKNOWN, OUTSIDE, WATER, SAND, GRASS, FOREST, ROCK, SNOW }

    /** 坐标是世界方块坐标。空的资源项表示覆盖未知，数值零表示已确认没有。 */
    public record Reading(int x, int z, Terrain terrain, Optional<SiteResources> siteResources,
                          OptionalInt trees, OptionalInt coal, OptionalInt iron, OptionalInt diamond) {}

    /** 城里只有直接点到树或露天矿才优先看资源，不用周边六格的统计值代替。 */
    static boolean resourceAt(ClientLevel level, int x, int z) {
        TreeSiteStore.poll();
        return resourceAt(new ClientSurface(level), x, z);
    }

    static <T> boolean resourceAt(Surface<T> surface, int x, int z) {
        if (TreeSiteStore.hasTreeAt(x, z)) return true;
        var chunk = surface.loadedChunk(x >> 4, z >> 4);
        return chunk != null && surface.surfaceOre(chunk, x, z) != Ore.NONE;
    }

    /** 棋盘从 (0, 0) 起，调用方传未夹紧的整数坐标。 */
    public static Reading sample(int x, int z) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !SandboxDimension.isSandbox(level)) {
            return new Reading(x, z, Terrain.UNKNOWN, Optional.empty(), UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
        }
        if (owner != level) {
            owner = level;
            cache = new Cache<>(new ClientSurface(level));
        }
        TreeSiteStore.poll();
        SandboxHeightmap map = FarTerrainClient.heightmap();
        var setup = SetupClientState.grid();
        int size = map != null ? map.size() : setup != null ? setup.size() : 0;
        return cache.sample(map, size, x, z);
    }

    /** 原版在实际应用玩家预测和服务端方块更新后回调。 */
    public static void blockChanged(Level level, int x, int z) {
        if (level == owner && cache != null) {
            cache.blockChanged(x, z);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() == owner && cache != null) {
            ChunkPos pos = event.getChunk().getPos();
            cache.chunkChanged(pos.x, pos.z);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() == owner) {
            owner = null;
            cache = null;
        }
    }

    enum Ore { NONE, COAL, IRON, DIAMOND }

    interface Surface<T> {
        T loadedChunk(int chunkX, int chunkZ);
        Ore surfaceOre(T chunk, int x, int z);
    }

    private record ClientSurface(ClientLevel level, BlockPos.MutableBlockPos cursor) implements Surface<LevelChunk> {
        private ClientSurface(ClientLevel level) {
            this(level, new BlockPos.MutableBlockPos());
        }

        @Override
        public LevelChunk loadedChunk(int chunkX, int chunkZ) {
            LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
            return chunk != null && chunk.hasPrimedHeightmap(SURFACE) ? chunk : null;
        }

        @Override
        public Ore surfaceOre(LevelChunk chunk, int x, int z) {
            // WORLD_SURFACE 是最高非空气方块，矿石被方块或水盖住时自然不在这一层。
            int y = chunk.getHeight(SURFACE, x, z);
            if (y < chunk.getMinBuildHeight()) return Ore.NONE;
            var block = chunk.getBlockState(cursor.set(x, y, z));
            if (block.is(BlockTags.COAL_ORES)) return Ore.COAL;
            if (block.is(BlockTags.IRON_ORES)) return Ore.IRON;
            if (block.is(BlockTags.DIAMOND_ORES)) return Ore.DIAMOND;
            return Ore.NONE;
        }
    }

    private record Area(int x, int z, int size, List<ChunkPos> chunks) {
        static Area at(int x, int z, int size) {
            List<ChunkPos> chunks = new ArrayList<>(4);
            if (x >= 0 && z >= 0 && x < size && z < size) {
                for (int cz = Math.max(0, z - RADIUS) >> 4; cz <= Math.min(size - 1, z + RADIUS) >> 4; cz++) {
                    for (int cx = Math.max(0, x - RADIUS) >> 4; cx <= Math.min(size - 1, x + RADIUS) >> 4; cx++) {
                        ChunkPos pos = new ChunkPos(cx, cz);
                        int closestX = Math.clamp(x, pos.getMinBlockX(), pos.getMaxBlockX());
                        int closestZ = Math.clamp(z, pos.getMinBlockZ(), pos.getMaxBlockZ());
                        if (inRadius(x, z, closestX, closestZ)) chunks.add(pos);
                    }
                }
            }
            return new Area(x, z, size, chunks);
        }

        private static boolean inRadius(int x, int z, int otherX, int otherZ) {
            int dx = otherX - x;
            int dz = otherZ - z;
            return dx * dx + dz * dz <= RADIUS_SQUARED;
        }

        boolean contains(int otherX, int otherZ) {
            return otherX >= Math.max(0, x - RADIUS) && otherX <= Math.min(size - 1, x + RADIUS)
                    && otherZ >= Math.max(0, z - RADIUS) && otherZ <= Math.min(size - 1, z + RADIUS)
                    && inRadius(x, z, otherX, otherZ);
        }
    }

    private record Minerals(OptionalInt coal, OptionalInt iron, OptionalInt diamond) {
        private static final Minerals UNKNOWN_COUNTS = new Minerals(UNKNOWN, UNKNOWN, UNKNOWN);
    }

    static final class Cache<T> {
        private final Surface<T> surface;
        private Area area;
        private SandboxHeightmap heightmap;
        private Reading reading;
        private Terrain terrain;
        private Optional<SiteResources> siteResources;
        private OptionalInt trees;
        private int treeVersion;
        private List<T> oreChunks = List.of();
        private Minerals minerals;

        Cache(Surface<T> surface) {
            this.surface = surface;
        }

        Reading sample(SandboxHeightmap map, int size, int x, int z) {
            boolean moved = area == null || x != area.x() || z != area.z() || size != area.size();
            if (moved) {
                area = Area.at(x, z, size);
                oreChunks = new ArrayList<>(Collections.nCopies(area.chunks().size(), null));
                minerals = null;
            }
            if (moved || heightmap != map) {
                heightmap = map;
                terrain = terrainAt(map, size, x, z);
                siteResources = map == null || terrain == Terrain.OUTSIDE ? Optional.empty()
                        : Optional.of(SiteResources.sample(size, map.seaLevel(), x, z, map::topSolidAt, map::colorAt));
                reading = null;
            }

            int revision = treeRevision();
            if (moved || treeVersion != revision) {
                treeVersion = revision;
                trees = countTrees();
                reading = null;
            }

            refreshLoadedChunks();
            if (minerals == null) {
                minerals = countOres();
                reading = null;
            }
            if (reading == null) {
                reading = new Reading(x, z, terrain, siteResources, trees, minerals.coal(), minerals.iron(), minerals.diamond());
            }
            return reading;
        }

        void blockChanged(int x, int z) {
            if (area != null && !area.chunks().isEmpty() && area.contains(x, z)) minerals = null;
        }

        void chunkChanged(int chunkX, int chunkZ) {
            if (area == null) return;
            for (ChunkPos pos : area.chunks()) {
                if (pos.x == chunkX && pos.z == chunkZ) {
                    minerals = null;
                    return;
                }
            }
        }

        private int treeRevision() {
            int revision = 0;
            for (ChunkPos pos : area.chunks()) {
                revision = Math.max(revision, TreeSiteStore.chunkVersion(pos.x, pos.z));
            }
            return revision;
        }

        private OptionalInt countTrees() {
            if (area.chunks().isEmpty()) return UNKNOWN;
            for (ChunkPos chunk : area.chunks()) {
                if (!TreeSiteStore.knowsChunk(chunk.x, chunk.z)) return UNKNOWN;
            }
            int count = 0;
            for (int z = Math.max(0, area.z() - RADIUS); z <= Math.min(area.size() - 1, area.z() + RADIUS); z++) {
                for (int x = Math.max(0, area.x() - RADIUS); x <= Math.min(area.size() - 1, area.x() + RADIUS); x++) {
                    if (area.contains(x, z) && TreeSiteStore.hasTreeAt(x, z)) count++;
                }
            }
            return OptionalInt.of(count);
        }

        private void refreshLoadedChunks() {
            // 每帧最多四次本地哈希查找，也能发现视距变化造成的静默淘汰。方块只在失效后重读。
            for (int i = 0; i < area.chunks().size(); i++) {
                ChunkPos pos = area.chunks().get(i);
                T chunk = surface.loadedChunk(pos.x, pos.z);
                if (chunk != oreChunks.get(i)) {
                    oreChunks.set(i, chunk);
                    minerals = null;
                }
            }
        }

        private Minerals countOres() {
            if (oreChunks.isEmpty() || oreChunks.contains(null)) return Minerals.UNKNOWN_COUNTS;
            int coal = 0;
            int iron = 0;
            int diamond = 0;
            for (int i = 0; i < area.chunks().size(); i++) {
                ChunkPos pos = area.chunks().get(i);
                T chunk = oreChunks.get(i);
                for (int z = Math.max(pos.getMinBlockZ(), area.z() - RADIUS); z <= Math.min(pos.getMaxBlockZ(), area.z() + RADIUS); z++) {
                    for (int x = Math.max(pos.getMinBlockX(), area.x() - RADIUS); x <= Math.min(pos.getMaxBlockX(), area.x() + RADIUS); x++) {
                        if (!area.contains(x, z)) continue;
                        switch (surface.surfaceOre(chunk, x, z)) {
                            case COAL -> coal++;
                            case IRON -> iron++;
                            case DIAMOND -> diamond++;
                            case NONE -> {}
                        }
                    }
                }
            }
            return new Minerals(OptionalInt.of(coal), OptionalInt.of(iron), OptionalInt.of(diamond));
        }
    }

    private static Terrain terrainAt(SandboxHeightmap map, int size, int x, int z) {
        if (x < 0 || z < 0 || size > 0 && (x >= size || z >= size)) return Terrain.OUTSIDE;
        if (map == null) return Terrain.UNKNOWN;
        if (map.topSolidAt(x, z) < map.seaLevel()) return Terrain.WATER;
        return switch (map.colorAt(x, z)) {
            case TerrainPalette.SAND -> Terrain.SAND;
            case TerrainPalette.GRASS -> Terrain.GRASS;
            case TerrainPalette.FOREST -> Terrain.FOREST;
            case TerrainPalette.ROCK -> Terrain.ROCK;
            case TerrainPalette.SNOW -> Terrain.SNOW;
            default -> Terrain.UNKNOWN;
        };
    }
}
