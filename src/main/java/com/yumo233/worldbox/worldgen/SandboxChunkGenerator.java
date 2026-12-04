package com.yumo233.worldbox.worldgen;

import java.util.concurrent.CompletableFuture;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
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
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;

/**
 * 沙盘区块生成器：地形算法 100% 是原版噪声（{@link NoiseBasedChunkGenerator} + {@code worldbox:sandbox} 的
 * noise_settings），本类只做一件事——**棋盘外面不出地形**。
 *
 * <p>原版密度函数拿不到方块 x/z 坐标（只有 y 和若干噪声），所以「边界外是虚空」没法写进数据包，
 * 只能在这里拦截：落在棋盘外的区块直接跳过填充、地表和雕刻，交出一个空区块；高度查询也返回空列，
 * 免得树、花草这类特征跑到虚空里长出来。</p>
 */
public class SandboxChunkGenerator extends NoiseBasedChunkGenerator {
    public static final MapCodec<SandboxChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            BiomeSource.CODEC.fieldOf("biome_source").forGetter(generator -> generator.biomeSource),
                            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings))
                    .apply(instance, SandboxChunkGenerator::new));

    public SandboxChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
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

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState, StructureManager structureManager, ChunkAccess chunk) {
        if (outsideBoard(chunk)) {
            return CompletableFuture.completedFuture(chunk);
        }
        return super.fillFromNoise(blender, randomState, structureManager, chunk);
    }

    @Override
    public void buildSurface(WorldGenRegion level, StructureManager structureManager, RandomState random, ChunkAccess chunk) {
        if (outsideBoard(chunk)) {
            return;
        }
        super.buildSurface(level, structureManager, random, chunk);
    }

    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomeManager, StructureManager structureManager,
            ChunkAccess chunk, GenerationStep.Carving step) {
        // 沙盘不开洞穴：一来沙盘要的是「一眼看得清的地形」，二来 aquifers 关掉之后
        // 海平面以下的洞会被灌满水，看上去像一堆水母洞。M5 做地形工具时再考虑。
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
        // 棋盘外的区块连花草、晶洞这类特征也不生成——只靠高度查询拦不住不依赖地表高度的特征。
        if (outsideBoard(chunk)) {
            return;
        }
        super.applyBiomeDecoration(level, chunk, structureManager);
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
            return level.getMinBuildHeight();
        }
        return super.getBaseHeight(x, z, type, level, random);
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor height, RandomState random) {
        if (outsideBoard(x, z)) {
            return new NoiseColumn(height.getMinBuildHeight(), new BlockState[0]);
        }
        return super.getBaseColumn(x, z, height, random);
    }
}
