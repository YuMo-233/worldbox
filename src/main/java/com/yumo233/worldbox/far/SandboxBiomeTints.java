package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.server.level.ServerLevel;

/**
 * 服务端按列采群系草色/叶色，装进高度图的群系 tint 段（版本 3）。
 *
 * <p>群系分辨率是 4×4 格，按 4 格宽的 quart 采一次就够。已加载的区块走 {@code level.getBiome}
 * （这样 {@code /fillbiome} 改过的群系能读到）；没加载的区块直接问生成器的 BiomeSource，
 * 不为了取色去强制加载区块。</p>
 *
 * <p>只能在服务端主线程调用（{@link #canSample} 返回 false 时调用方保留旧的 tint）。</p>
 */
public final class SandboxBiomeTints {
    private SandboxBiomeTints() {}

    /** 一格的群系色调色板：每格存下标，调色板条目是 (草色, 叶色)。 */
    public record Sample(byte[] index, int[] grass, int[] foliage) {}

    public static boolean canSample(ServerLevel level) {
        return level != null && level.getServer() != null && level.getServer().isSameThread();
    }

    /** 采整张图的群系 tint；调色板超过 256 条时返回 null（实际地形不可能）。 */
    public static Sample sample(ServerLevel level, SandboxHeightmap base) {
        if (!canSample(level) || base == null) {
            return null;
        }
        int size = base.size();
        byte[] index = new byte[size * size];
        Map<Long, Integer> paletteIds = new LinkedHashMap<>();
        Map<Long, int[]> palette = new LinkedHashMap<>();
        int qCount = (size + 3) / 4;
        for (int qz = 0; qz < qCount; qz++) {
            int z0 = qz * 4;
            int z1 = Math.min(size, z0 + 4);
            for (int qx = 0; qx < qCount; qx++) {
                int x0 = qx * 4;
                int x1 = Math.min(size, x0 + 4);
                long key = -1L;
                for (int z = z0; z < z1; z++) {
                    for (int x = x0; x < x1; x++) {
                        if (key < 0) {
                            int y = Math.max(-64, Math.min(319, base.topSolidAt(x0, z0)));
                            key = tintKey(level, x0, y, z0);
                            Integer id = paletteIds.get(key);
                            if (id == null) {
                                if (paletteIds.size() >= 256) {
                                    return null;
                                }
                                id = paletteIds.size();
                                paletteIds.put(key, id);
                                palette.put(key, new int[] {(int) (key >>> 24) & 0xFFFFFF, (int) key & 0xFFFFFF});
                            }
                        }
                        index[z * size + x] = (byte) paletteIds.get(key).intValue();
                    }
                }
            }
        }
        int[] grass = new int[palette.size()];
        int[] foliage = new int[palette.size()];
        int i = 0;
        for (int[] pair : palette.values()) {
            grass[i] = pair[0];
            foliage[i] = pair[1];
            i++;
        }
        return new Sample(index, grass, foliage);
    }

    private static long tintKey(ServerLevel level, int x, int y, int z) {
        Holder<Biome> holder = biomeAt(level, x, y, z);
        Biome biome = holder.value();
        int grass = biome.getGrassColor(x, z) & 0xFFFFFF;
        int foliage = biome.getFoliageColor() & 0xFFFFFF;
        return ((long) grass << 24) | (long) foliage;
    }

    private static Holder<Biome> biomeAt(ServerLevel level, int x, int y, int z) {
        ChunkPos chunkPos = new ChunkPos(x >> 4, z >> 4);
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (chunk != null) {
            return level.getBiome(new BlockPos(x, y, z));
        }
        var generator = level.getChunkSource().getGenerator();
        RandomState randomState = generator instanceof SandboxChunkGenerator sandbox
                ? sandbox.randomState(level.getChunkSource().randomState())
                : level.getChunkSource().randomState();
        return generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), randomState.sampler());
    }
}
