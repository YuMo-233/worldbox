package com.yumo233.worldbox.worldgen;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.OceanGenGate;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;

/**
 * 沙盘区块生成器。沿用旧维度的噪声入口，新建棋盘从种子和尺寸生成河湖、起伏与群系。
 *
 * <p>原版密度函数拿不到方块 x/z 坐标（只有 y 和若干噪声），所以「边界外是虚空」没法写进数据包，
 * 只能在这里拦截：落在棋盘外的区块直接跳过填充、地表和雕刻，交出一个空区块；高度查询也返回空列，
 * 免得树、花草这类特征跑到虚空里长出来。</p>
 */
public class SandboxChunkGenerator extends NoiseBasedChunkGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-ocean");

    /** 已铺过海水的环带区块数（只用于留痕，判据靠它确认海水真的生成了）。 */
    private static final java.util.concurrent.atomic.AtomicLong oceanChunks = new java.util.concurrent.atomic.AtomicLong();
    public static final MapCodec<SandboxChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            BiomeSource.CODEC.fieldOf("biome_source").forGetter(generator -> generator.biomeSource),
                            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings))
                    .apply(instance, SandboxChunkGenerator::new));

    /** 本局种子；0 表示没开对局，地形照旧跟服务器世界种子走。 */
    private long gameSeed;
    /** 按 {@link #gameSeed} 建的地形噪波状态；null 表示用调用方传进来的那个。 */
    private RandomState seededState;
    private final SandboxBoardTerrain boardTerrain;
    private final SandboxBoardDecoration boardDecoration;

    public SandboxChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
        this.boardTerrain = biomeSource instanceof SandboxBoardBiomeSource board ? board.terrain() : null;
        this.boardDecoration = biomeSource instanceof SandboxBoardBiomeSource board ? new SandboxBoardDecoration(board) : null;
    }

    /** 明确创建一张新图时，种子和尺寸同时绑定到区块和群系。 */
    public static SandboxChunkGenerator forNewBoard(long seed, int size, RegistryAccess registries,
                                                    Holder<NoiseGeneratorSettings> settings) {
        SandboxBoardTerrain terrain = new SandboxBoardTerrain(seed, size);
        return new SandboxChunkGenerator(new SandboxBoardBiomeSource(terrain, registries.lookupOrThrow(Registries.BIOME)),
                settings);
    }

    /** 新棋盘的共享模型。旧维度继续使用已持有的噪声路由。 */
    public SandboxBoardTerrain boardTerrain() {
        return boardTerrain;
    }

    /**
     * 钉住本生成器的地形种子。换过之后，区块填充/地表/高度查询全部按这个种子算，
     * 不再看 {@code ChunkMap} 用世界种子建的那个 {@link RandomState}。
     *
     * @param seed      对局种子，0 表示恢复原版行为
     * @param registries 取噪波参数表用（{@code server.registryAccess()}）
     */
    public void setGameSeed(long seed, RegistryAccess registries) {
        if (boardTerrain != null) {
            return; // 块高和群系共用不可变棋盘，换种子必须重建整层。
        }
        this.gameSeed = seed;
        if (seed == 0L || registries == null) {
            this.seededState = null;
        } else {
            this.seededState = RandomState.create(
                    generatorSettings().value(),
                    registries.lookupOrThrow(Registries.NOISE),
                    seed);
        }
    }

    /** 本局地形种子；0 表示没设过。 */
    public long gameSeed() {
        return boardTerrain == null ? gameSeed : boardTerrain.seed();
    }

    /** 真正生效的地形噪波状态：钉过对局种子就用那份，否则用调用方（ChunkMap 按世界种子建的）那份。 */
    public RandomState randomState(RandomState fallback) {
        return seededState != null ? seededState : fallback;
    }

    /**
     * 这层沙盘当前用的地形种子。<b>地形种子唯一事实来源就是生成器自己</b>：
     * 生成器钉过就对局种子，没钉过就是服务器世界种子。
     *
     * <p>高度图工厂、模拟核心派生种子都必须从这里取，否则会出现「方块按 A 种子的噪波生成、
     * 高度图按 B 种子算」的错位（第一批 GameTest 的 far_mesh_height_matches_terrain 就是这么翻的）。</p>
     */
    public static long effectiveSeed(ServerLevel level) {
        if (level == null) {
            return 0L;
        }
        if (level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                && (generator.boardTerrain != null || generator.gameSeed != 0L)) {
            return generator.gameSeed();
        }
        return level.getSeed();
    }

    /** 把这层沙盘真正在用的噪波状态交出去；不是沙盘生成器就原样返回 fallback。 */
    public static RandomState randomStateFor(ServerLevel level, RandomState fallback) {
        if (level != null && level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator) {
            return generator.randomState(fallback);
        }
        return fallback;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    /** 这个区块是不是落在棋盘外（棋盘外一律虚空）。 */
    private static boolean outsideBoard(ChunkAccess chunk) {
        return !SandboxParams.get().containsChunk(chunk.getPos().x, chunk.getPos().z);
    }

    private static boolean outsideBoard(int blockX, int blockZ) {
        return !SandboxParams.get().containsBlock(blockX, blockZ);
    }

    /**
     * 海洋环带每一边比棋盘外扩的宽度（格）：棋盘边长的一半。
     *
     * <p>默认棋盘 1024 → 环带宽 512 格 = 32 区块（Item 428 调研报告推荐值：Iris 下近处吃到原版
     * 水体光影，远处受原版渲染距离限制）。这个数刻意从棋盘边长推导而不是写死：Item 424 落地后
     * 世界域外沿正好是 {@code center + size}（{@code oceanRingWidth() = size / 2}），两边自动对齐，
     * 不需要再改这里。</p>
     */
    static int oceanRingWidth() {
        return Math.max(SandboxParams.CHUNK_SIZE, SandboxParams.get().size() / 2);
    }

    /** 区块是否压到海洋环带（棋盘外、环带内）的方块范围上。 */
    static boolean chunkTouchesOceanBand(int minBlockX, int minBlockZ) {
        int size = SandboxParams.get().size();
        int ring = oceanRingWidth();
        int lo = -ring;
        int hi = size + ring;
        return minBlockX < hi && minBlockX + SandboxParams.CHUNK_SIZE > lo
                && minBlockZ < hi && minBlockZ + SandboxParams.CHUNK_SIZE > lo;
    }

    /** 方块坐标是否落在海洋环带里（棋盘外、世界域内）。 */
    static boolean inOceanBand(int blockX, int blockZ) {
        if (SandboxParams.get().containsBlock(blockX, blockZ)) {
            return false;
        }
        int size = SandboxParams.get().size();
        int ring = oceanRingWidth();
        return blockX >= -ring && blockX < size + ring && blockZ >= -ring && blockZ < size + ring;
    }

    /**
     * 在海洋环带区块里填原版海水：水面 y = {@link SandboxParams#SEA_LEVEL}（水方块到 y=65），
     * 最底一层基岩兜底，其余全水。只在光影包在用时走到（见 {@link OceanGenGate}）。
     */
    private static void fillOceanBand(ChunkAccess chunk) {
        int minY = chunk.getMinBuildHeight();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        try (TerrainFill fill = new TerrainFill(chunk)) {
            for (int dx = 0; dx < SandboxParams.CHUNK_SIZE; dx++) {
                for (int dz = 0; dz < SandboxParams.CHUNK_SIZE; dz++) {
                    int x = minX + dx;
                    int z = minZ + dz;
                    if (!inOceanBand(x, z)) {
                        continue;
                    }
                    fill.put(x, minY, z, bedrock);
                    for (int y = minY + 1; y < Math.min(SandboxParams.SEA_LEVEL, chunk.getMaxBuildHeight()); y++) {
                        fill.put(x, y, z, water);
                    }
                }
            }
        }
        long n = oceanChunks.incrementAndGet();
        if (n == 1L || n % 256L == 0L) {
            LOGGER.info("[worldbox-ocean] 环带海水已生成 {} 个区块：chunk={},{} 环带宽 {} 格（{} 区块）水面 y={} 最底 y={}",
                    n, chunk.getPos().x, chunk.getPos().z, oceanRingWidth(),
                    oceanRingWidth() / SandboxParams.CHUNK_SIZE, SandboxParams.SEA_LEVEL, chunk.getMinBuildHeight());
        }
    }

    @Override
    public void refreshFeaturesPerStep() {
        super.refreshFeaturesPerStep();
        if (boardDecoration != null) {
            boardDecoration.invalidate();
        }
    }

    @Override
    public CompletableFuture<ChunkAccess> createBiomes(RandomState random, Blender blender,
                                                       StructureManager structureManager, ChunkAccess chunk) {
        if (boardTerrain == null) {
            return super.createBiomes(randomState(random), blender, structureManager, chunk);
        }
        chunk.fillBiomesFromNoise(getBiomeSource(), random.sampler());
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState, StructureManager structureManager, ChunkAccess chunk) {
        if (outsideBoard(chunk)) {
            // Item 428：光影开启时，棋盘外海洋环带铺原版海水（近处的海面交给 Iris 的水体管线）。
            if (OceanGenGate.shadersActive()
                    && chunkTouchesOceanBand(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ())) {
                fillOceanBand(chunk);
            }
            return CompletableFuture.completedFuture(chunk);
        }
        if (boardTerrain != null) {
            fillBoard(chunk);
            if (OceanGenGate.shadersActive() && (chunk.getPos().getMaxBlockX() >= boardTerrain.size()
                    || chunk.getPos().getMaxBlockZ() >= boardTerrain.size())) {
                fillOceanBand(chunk); // 非 16 倍数边长的最后一个区块包含一截海环。
            }
            return CompletableFuture.completedFuture(chunk);
        }
        return super.fillFromNoise(blender, randomState(randomState), structureManager, chunk);
    }

    private void fillBoard(ChunkAccess chunk) {
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int maxX = Math.min(minX + SandboxParams.CHUNK_SIZE, boardTerrain.size());
        int maxZ = Math.min(minZ + SandboxParams.CHUNK_SIZE, boardTerrain.size());
        int minY = Math.max(getMinY(), chunk.getMinBuildHeight());
        try (TerrainFill fill = new TerrainFill(chunk)) {
            for (int z = minZ; z < maxZ; z++) {
                for (int x = minX; x < maxX; x++) {
                    int top = boardTerrain.topSolidAt(x, z);
                    boolean rim = boardTerrain.isRim(x, z);
                    int color = boardTerrain.colorAt(x, z, top);
                    int maxY = Math.min(chunk.getMaxBuildHeight(), firstAirAbove(top));
                    for (int y = minY; y < maxY; y++) {
                        fill.put(x, y, z, boardBlock(y, top, color, rim));
                    }
                }
            }
        }
    }

    /** 仅用于 NOISE 阶段的无方块实体地层。和原版一样按段加锁，后续照明阶段统一算光。 */
    static final class TerrainFill implements AutoCloseable {
        private final ChunkAccess chunk;
        private final LevelChunkSection[] locked;
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        TerrainFill(ChunkAccess chunk) {
            this.chunk = chunk;
            locked = chunk instanceof ProtoChunk && !chunk.getPersistedStatus().isOrAfter(ChunkStatus.NOISE)
                    ? new LevelChunkSection[chunk.getSectionsCount()] : null;
        }

        void put(int x, int y, int z, BlockState state) {
            if (locked == null) {
                chunk.setBlockState(cursor.set(x, y, z), state, false);
                return;
            }
            int index = chunk.getSectionIndex(y);
            LevelChunkSection section = locked[index];
            if (section == null) {
                section = chunk.getSection(index);
                section.acquire();
                locked[index] = section;
            }
            section.setBlockState(x & 15, y & 15, z & 15, state, false);
        }

        @Override
        public void close() {
            if (locked == null) return;
            for (LevelChunkSection section : locked) {
                if (section != null) section.release();
            }
            Heightmap.primeHeightmaps(chunk, java.util.EnumSet.of(
                    Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));
        }
    }

    private int firstAirAbove(int topSolid) {
        return Math.max(topSolid + 1, getSeaLevel());
    }

    private static BlockState boardBlock(int y, int topSolid, int color, boolean rim) {
        if (rim && y == topSolid) {
            return Blocks.STONE_BRICKS.defaultBlockState();
        }
        int depth = topSolid - y - (rim ? 1 : 0);
        if (depth < 0) {
            return Blocks.WATER.defaultBlockState();
        }
        if (depth > 3) {
            return Blocks.STONE.defaultBlockState();
        }
        return switch (color) {
            case TerrainPalette.SEABED, TerrainPalette.SAND ->
                    (depth == 0 ? Blocks.SAND : Blocks.SANDSTONE).defaultBlockState();
            case TerrainPalette.ROCK -> Blocks.STONE.defaultBlockState();
            case TerrainPalette.SNOW -> (depth == 0 ? Blocks.SNOW_BLOCK : Blocks.STONE).defaultBlockState();
            default -> (depth == 0 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
        };
    }

    @Override
    public void buildSurface(WorldGenRegion level, StructureManager structureManager, RandomState random, ChunkAccess chunk) {
        if (outsideBoard(chunk) || boardTerrain != null) {
            return;
        }
        super.buildSurface(level, structureManager, randomState(random), chunk);
    }

    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomeManager, StructureManager structureManager,
            ChunkAccess chunk, GenerationStep.Carving step) {
        // 沙盘不开原版洞穴雕刻：vanilla carvers 会从地表往下挖，把地表最高固体挖低，
        // 直接破坏 far_mesh / 城市地坪 / relief 三处「地表最高固体 = 密度零点」的硬约束。
        // 洞穴改在 applyBiomeDecoration 里只挖 y<50 的深层（见 carveDeepCaves），不碰地表。
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
        // 棋盘外的区块连花草、晶洞这类特征也不生成——只靠高度查询拦不住不依赖地表高度的特征。
        if (outsideBoard(chunk)) {
            return;
        }
        // far_mesh 硬约束：地表最高固体由密度零点决定，高度图只按密度算。原版群系装饰（沙漠仙人掌、
        // 沙漠井等）会在地表上方放实心块，把「维度里最高固体」顶高，高度图就对不上（本轮失败就是
        // 沙漠格的 2 格仙人掌）。先记下每列装饰前的地形顶，装饰后把顶上方「会被 far_mesh 扫描算成
        // 固体」的方块清掉；树叶/原木保留（扫描跳过），森林照常长树。
        int[] terrainTops = captureTerrainTops(chunk);
        if (boardDecoration == null) {
            super.applyBiomeDecoration(level, chunk, structureManager);
        } else {
            boardDecoration.apply(level, chunk, this);
            placeSurfaceOres(chunk);
        }
        // Item 446：边缘区块的树冠会通过 WorldGenRegion 的相邻区块写入半径，把树叶落到棋盘外的相邻区块里。
        // 棋盘外区块自身不装饰，但挡不住这种“邻居写进来”的树叶，所以装饰完立刻把相邻的棋盘外区块里的树叶/原木清掉。
        clearOverhangIntoOutsideChunks(level, chunk);
        stripSurfaceDecoration(chunk, terrainTops);
        // Item 446：只挖 y<50 的深层洞穴（不碰地表，见 carveDeepCaves），再封边缘墙。
        carveDeepCaves(chunk);
        // 生成完立刻把棋盘最外一圈封成石砖墙。光在顶上放一格砖是挡不住流体的：边缘那一列里的
        // 水/岩浆会把棋盘外的空气当出口，贴边城市一施工扰动，海水/岩浆就顺着缝流到棋盘外，
        // M3 的 city_border 门禁（扫棋盘外有没有方块）就会红。在这里封是因为区块生成时还没有
        // 任何邻居更新，流体来不及流动；等区块加载后再补，早漏出去了。
        if (boardTerrain == null) {
            sealEdgeColumns(chunk);
        }
    }

    private void placeSurfaceOres(ChunkAccess chunk) {
        int highestSectionY = chunk.getSectionYFromSectionIndex(chunk.getHighestFilledSectionIndex());
        int highestY = SectionPos.sectionToBlockCoord(highestSectionY + 1) - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        var candidate = SandboxSurfaceOres.candidateInChunk(boardTerrain, chunk.getPos().x, chunk.getPos().z,
                block -> canPlaceSurfaceOre(chunk, pos, block, highestY));
        if (candidate.isEmpty()) {
            return;
        }
        var cluster = candidate.get();
        BlockState ore = NaturalOreRegrowth.oreBlock(cluster.ore());
        for (var block : cluster.blocks()) {
            chunk.setBlockState(pos.set(block.x(), block.y(), block.z()), ore, false);
        }
        NaturalOreRegrowth.recordGeneratedVein(chunk, cluster);
    }

    private boolean canPlaceSurfaceOre(ChunkAccess chunk, BlockPos.MutableBlockPos pos,
            SandboxSurfaceOres.Position block, int highestY) {
        int y = block.y();
        int color = boardTerrain.colorAt(block.x(), block.z(), y);
        BlockState naturalTop = boardBlock(y, y, color, false);
        if (chunk.getBlockState(pos.set(block.x(), y, block.z())) != naturalTop) return false;
        for (int above = y + 1; above <= highestY; above++) {
            if (!chunk.getBlockState(pos.setY(above)).isAir()) return false;
        }
        return true;
    }

    /**
     * Item 446：深层洞穴。只在 y<50 的深地层把实心格挖成空气，绝不碰地表（地表最高固体由密度零点决定，
     * 是 far_mesh / 城市地坪 / relief 的硬约束）。用确定性列哈希选列，同一种子永远同一洞，跨区块可复现。
     * 棋盘最外一圈不挖（留给 sealEdgeColumns 封墙，免得把边墙挖穿漏到盘外）。
     */
    private static void carveDeepCaves(ChunkAccess chunk) {
        SandboxParams params = SandboxParams.get();
        int last = params.size() - 1;
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int y0 = Math.max(chunk.getMinBuildHeight() + 2, 1);
        int y1 = 49; // y<50：低于 relief 带（地表 60~95），挖这里不动地表
        if (y1 - 4 <= y0) {
            return;
        }
        for (int offset = 0; offset < SandboxParams.CHUNK_SIZE; offset++) {
            int x = minX + offset;
            int z = minZ + offset;
            if (x < 0 || z < 0 || x > last || z > last) {
                continue;
            }
            if (params.isBorderBlock(x, z)) {
                continue;
            }
            int h = deepCaveHash(x, z);
            // 约 1/4 的列挖一条洞（确定性），保证扫描能数到足够的洞穴列
            if ((h & 0x3) != 0) {
                continue;
            }
            int span = Math.max(1, y1 - 4 - y0);
            int start = y0 + Math.floorMod(h >>> 2, span);
            int len = 4 + Math.floorMod(h >>> 5, 8);
            for (int y = start; y < start + len && y <= y1; y++) {
                chunk.setBlockState(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), false);
            }
        }
    }

    /** 确定性 32 位列哈希：同一 (x,z) 永远同一值，保证同一种子可复现、跨区块一致。 */
    private static int deepCaveHash(int x, int z) {
        long v = x * 374761393L + z * 668265263L;
        v = (v ^ (v >>> 13)) * 1274126177L;
        v ^= v >>> 16;
        return (int) (v & 0x7FFFFFFFL);
    }

    /** 地形顶的扫描上限：沙盘 relief 带地表 60~95，海平面 66，留足余量到 130。 */
    private static int terrainScanTop(ChunkAccess chunk) {
        return Math.min(chunk.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 64);
    }

    /**
     * 记下每列装饰前的地形顶（从顶往下第一个「会被 far_mesh 扫描算成固体」的方块），
     * 供 {@link #stripSurfaceDecoration} 用。装饰还没跑，此时区块里只有地形，顶就是密度零点。
     */
    private static int[] captureTerrainTops(ChunkAccess chunk) {
        int minY = chunk.getMinBuildHeight();
        int maxY = terrainScanTop(chunk);
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int[] tops = new int[SandboxParams.CHUNK_SIZE * SandboxParams.CHUNK_SIZE];
        Arrays.fill(tops, minY - 1);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dx = 0; dx < SandboxParams.CHUNK_SIZE; dx++) {
            for (int dz = 0; dz < SandboxParams.CHUNK_SIZE; dz++) {
                int x = minX + dx;
                int z = minZ + dz;
                if (!SandboxParams.get().containsBlock(x, z)) {
                    continue;
                }
                for (int y = maxY; y >= minY; y--) {
                    pos.set(x, y, z);
                    if (isTerrainSolid(chunk.getBlockState(pos))) {
                        tops[dz * SandboxParams.CHUNK_SIZE + dx] = y;
                        break;
                    }
                }
            }
        }
        return tops;
    }

    /**
     * Item 446：边缘区块装饰时，树冠可能跨过棋盘边界写进棋盘外的相邻区块（WorldGenRegion 允许向相邻区块写方块）。
     * 棋盘外区块自己跳过装饰，却拦不住这种邻居写入，所以装饰完把相邻棋盘外区块里的树叶/原木清回空气；
     * 只清树叶/原木，不碰棋盘内地形，也不碰环带海水。
     * 树冠越界只发生在贴棋盘边缘的窄条、且只在地表树冠所在的高度带，因此只扫相邻外块贴边的 8 格、
     * 高度限制在地形扫描带内，避免整块满高扫描把 1024 大盘的生成拖过 60 分钟。
     */
    private static void clearOverhangIntoOutsideChunks(WorldGenLevel level, ChunkAccess chunk) {
        int minY = Math.max(chunk.getMinBuildHeight(), SandboxParams.SEA_LEVEL - 32);
        int maxY = terrainScanTop(chunk);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        int band = 8;
        for (int dcx = -1; dcx <= 1; dcx++) {
            for (int dcz = -1; dcz <= 1; dcz++) {
                if (dcx == 0 && dcz == 0) {
                    continue;
                }
                int nx = chunkX + dcx;
                int nz = chunkZ + dcz;
                if (SandboxParams.get().containsChunk(nx, nz)) {
                    continue;
                }
                ChunkAccess neighbour;
                try {
                    neighbour = level.getChunk(nx, nz);
                } catch (RuntimeException e) {
                    continue;
                }
                if (neighbour == null) {
                    continue;
                }
                int baseX = nx << 4;
                int baseZ = nz << 4;
                int oxLo = dcx < 0 ? (SandboxParams.CHUNK_SIZE - band) : 0;
                int oxHi = dcx > 0 ? band : SandboxParams.CHUNK_SIZE;
                int ozLo = dcz < 0 ? (SandboxParams.CHUNK_SIZE - band) : 0;
                int ozHi = dcz > 0 ? band : SandboxParams.CHUNK_SIZE;
                for (int ox = oxLo; ox < oxHi; ox++) {
                    for (int oz = ozLo; oz < ozHi; oz++) {
                        for (int y = minY; y <= maxY; y++) {
                            pos.set(baseX + ox, y, baseZ + oz);
                            BlockState state = neighbour.getBlockState(pos);
                            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
                                neighbour.setBlockState(pos, air, false);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 把每列地形顶上方的「实心、非流体、非树叶/原木、非可替换」方块挖成空气，保住 far_mesh 的
     * 「最高固体 = 密度零点」硬约束。树叶/原木保留，森林树冠照常；沙漠仙人掌、沙漠井被清掉。
     */
    private static void stripSurfaceDecoration(ChunkAccess chunk, int[] terrainTops) {
        int maxY = terrainScanTop(chunk);
        int minY = chunk.getMinBuildHeight();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int dx = 0; dx < SandboxParams.CHUNK_SIZE; dx++) {
            for (int dz = 0; dz < SandboxParams.CHUNK_SIZE; dz++) {
                int top = terrainTops[dz * SandboxParams.CHUNK_SIZE + dx];
                if (top <= minY - 1) {
                    continue;
                }
                int x = minX + dx;
                int z = minZ + dz;
                for (int y = top + 1; y <= maxY; y++) {
                    pos.set(x, y, z);
                    BlockState state = chunk.getBlockState(pos);
                    if (isTerrainSolid(state)) {
                        // 生成阶段直接覆写方块不会自动移除待加载的蜂巢等方块实体。
                        if (state.hasBlockEntity()) chunk.removeBlockEntity(pos);
                        chunk.setBlockState(pos, air, false);
                    }
                }
            }
        }
    }

    /** far_mesh 扫描会算成固体的条件：非空气、非流体、非树叶/原木、不可替换。 */
    private static boolean isTerrainSolid(BlockState state) {
        if (state.isAir() || !state.getFluidState().isEmpty()) {
            return false;
        }
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
            return false;
        }
        return !state.canBeReplaced();
    }

    /** 把这一区块里落在棋盘最外一圈的列，从地基到墙顶的非实心格填成石砖。 */
    private static void sealEdgeColumns(ChunkAccess chunk) {
        int size = SandboxParams.get().size();
        int last = size - 1;
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        for (int offset = 0; offset < SandboxParams.CHUNK_SIZE; offset++) {
            int x = minX + offset;
            int z = minZ + offset;
            if (minX <= 0 && x == 0) {
                sealColumn(chunk, 0, z);
            }
            if (minX + SandboxParams.CHUNK_SIZE > last && x == last) {
                sealColumn(chunk, last, z);
            }
            if (minZ <= 0 && z == 0) {
                sealColumn(chunk, x, 0);
            }
            if (minZ + SandboxParams.CHUNK_SIZE > last && z == last) {
                sealColumn(chunk, x, last);
            }
        }
    }

    private static void sealColumn(ChunkAccess chunk, int x, int z) {
        int minY = chunk.getMinBuildHeight();
        int top = Math.min(chunk.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 64);
        int groundY = minY - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                continue;
            }
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
                continue;
            }
            groundY = y;
            break;
        }
        int sealTop = Math.max(groundY + 1, SandboxParams.SEA_LEVEL);
        for (int y = minY; y <= sealTop; y++) {
            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                chunk.setBlockState(pos, Blocks.STONE_BRICKS.defaultBlockState(), false);
            }
        }
        chunk.setBlockState(new BlockPos(x, sealTop, z), Blocks.STONE_BRICKS.defaultBlockState(), false);
    }

    @Override
    public void createStructures(RegistryAccess registryAccess, ChunkGeneratorStructureState structureState,
            StructureManager structureManager, ChunkAccess chunk, StructureTemplateManager structureTemplateManager) {
        // 空沙盘不生成任何原版建筑（村庄、矿井、掠夺者哨塔……）。M3 的城市建造器要自己摆房子，
        // 跟原版村庄抢地盘只会互相拆台。
    }

    @Override
    public void createReferences(WorldGenLevel level, StructureManager structureManager, ChunkAccess chunk) {
        // 没有结构就没有结构引用。
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random) {
        if (outsideBoard(x, z)) {
            // Item 428：环带里是海，高度查询按水面（海平面）作答，跟原版海一致。
            if (OceanGenGate.shadersActive() && inOceanBand(x, z)) {
                return SandboxParams.SEA_LEVEL;
            }
            return level.getMinBuildHeight();
        }
        if (boardTerrain != null) {
            int top = boardTerrain.topSolidAt(x, z);
            boolean rim = boardTerrain.isRim(x, z);
            int color = boardTerrain.colorAt(x, z, top);
            int minY = Math.max(getMinY(), level.getMinBuildHeight());
            int maxY = Math.min(level.getMaxBuildHeight(), firstAirAbove(top));
            for (int y = maxY - 1; y >= minY; y--) {
                if (type.isOpaque().test(boardBlock(y, top, color, rim))) {
                    return y + 1;
                }
            }
            return level.getMinBuildHeight();
        }
        return super.getBaseHeight(x, z, type, level, randomState(random));
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor height, RandomState random) {
        if (outsideBoard(x, z)) {
            if (OceanGenGate.shadersActive() && inOceanBand(x, z)) {
                int minY = height.getMinBuildHeight();
                int top = Math.min(Math.max(SandboxParams.SEA_LEVEL, minY + 1), height.getMaxBuildHeight());
                BlockState[] states = new BlockState[top - minY];
                for (int i = 0; i < states.length; i++) {
                    states[i] = (i == 0) ? Blocks.BEDROCK.defaultBlockState() : Blocks.WATER.defaultBlockState();
                }
                return new NoiseColumn(minY, states);
            }
            return new NoiseColumn(height.getMinBuildHeight(), new BlockState[0]);
        }
        if (boardTerrain != null) {
            int top = boardTerrain.topSolidAt(x, z);
            boolean rim = boardTerrain.isRim(x, z);
            int color = boardTerrain.colorAt(x, z, top);
            int minY = height.getMinBuildHeight();
            int maxY = Math.min(height.getMaxBuildHeight(), firstAirAbove(top));
            BlockState[] states = new BlockState[Math.max(0, maxY - minY)];
            for (int y = minY; y < maxY; y++) {
                states[y - minY] = y < getMinY() ? Blocks.AIR.defaultBlockState() : boardBlock(y, top, color, rim);
            }
            return new NoiseColumn(minY, states);
        }
        return super.getBaseColumn(x, z, height, randomState(random));
    }
}
