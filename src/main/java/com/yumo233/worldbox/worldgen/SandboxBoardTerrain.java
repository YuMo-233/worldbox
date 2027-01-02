package com.yumo233.worldbox.worldgen;

import java.util.SplittableRandom;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/** 新图的棋盘地表。区块、高度图和群系源都在同一份棋盘上取样。 */
public final class SandboxBoardTerrain {
    public enum Biome { PLAINS, FOREST, DESERT, TAIGA, SAVANNA, MEADOW, RIVER }

    private static final Biome[] BIOMES = Biome.values();

    private record Lake(double x, double z, double radiusX, double radiusZ) {
        double distance(double u, double v) {
            double dx = (u - x) / radiusX;
            double dz = (v - z) / radiusZ;
            return (dx * dx + dz * dz - 1) * 0.045;
        }
    }

    private record Region(double x, double z, Biome biome) {}

    private final long seed;
    private final int size;
    private final boolean swapAxes;
    private final boolean flipX;
    private final boolean flipZ;
    private final Lake west;
    private final Lake east;
    private final double riverBend;
    private final double riverWidth;
    private final Region[] regions;
    private volatile byte[] quartBiomes;

    public SandboxBoardTerrain(long seed, int size) {
        this.seed = seed;
        this.size = SandboxParams.clamp(size);
        SplittableRandom random = new SplittableRandom(seed);
        swapAxes = random.nextBoolean();
        flipX = random.nextBoolean();
        flipZ = random.nextBoolean();
        west = lake(random, 0.29);
        east = lake(random, 0.71);
        riverBend = random.nextDouble(0.047, 0.082) * (random.nextBoolean() ? 1 : -1);
        riverWidth = random.nextDouble(0.017, 0.025);

        Biome[] biomes = {Biome.PLAINS, Biome.FOREST, Biome.DESERT, Biome.TAIGA, Biome.SAVANNA, Biome.MEADOW};
        for (int i = biomes.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Biome swap = biomes[i];
            biomes[i] = biomes[j];
            biomes[j] = swap;
        }
        regions = new Region[biomes.length];
        for (int i = 0; i < regions.length; i++) {
            double x = (i % 3 + 0.5) / 3 + random.nextDouble(-0.075, 0.075);
            double z = 0.21 + (i / 3) * 0.58 + random.nextDouble(-0.065, 0.065);
            regions[i] = new Region(x, z, biomes[i]);
        }
    }

    public long seed() {
        return seed;
    }

    public int size() {
        return size;
    }

    boolean isRim(int x, int z) {
        return x == 0 || z == 0 || x == size - 1 || z == size - 1;
    }

    private static Lake lake(SplittableRandom random, double x) {
        return new Lake(x + random.nextDouble(-0.055, 0.055), random.nextDouble(0.30, 0.70),
                random.nextDouble(0.079, 0.137), random.nextDouble(0.073, 0.128));
    }

    /** 最高固体方块。湿列至多到 64，干列至少到 66，65 必定是湿列的最上层水。 */
    public int topSolidAt(int x, int z) {
        double u = normalize(swapAxes ? z : x, flipX);
        double v = normalize(swapAxes ? x : z, flipZ);
        double shore = shoreDistance(u, v);
        if (shore < 0.0) {
            return SandboxParams.SEA_LEVEL - 2 - (int) (8 * smooth(-shore / 0.037));
        }
        double upland = smooth((noise(u * 3.8, v * 3.8, 3) + 0.30) / 1.06);
        double detail = noise(u * 9, v * 9, 4);
        double relief = 8 + 23 * upland + 3 * detail;
        int ground = SandboxParams.SEA_LEVEL + (int) (relief * smooth(shore / 0.085));
        return isRim(x, z) ? ground + 1 : ground;
    }

    /** 群系按 Minecraft 的 4×4 格子判定，湿群系取格子中心的真实地表。 */
    public Biome biomeAtQuart(int quartX, int quartZ) {
        int maxQuart = size / 4;
        int stride = maxQuart + 2;
        int x = Math.clamp(quartX, -1, maxQuart) + 1;
        int z = Math.clamp(quartZ, -1, maxQuart) + 1;
        byte[] biomes = quartBiomes;
        if (biomes == null) {
            biomes = initializeQuartBiomes();
        }
        return BIOMES[biomes[z * stride + x]];
    }

    private synchronized byte[] initializeQuartBiomes() {
        if (quartBiomes != null) {
            return quartBiomes;
        }
        int stride = size / 4 + 2;
        byte[] biomes = new byte[stride * stride];
        // 两端保留原取样的方块 0 和 size - 1，中间按 quart 中心取样。
        for (int z = 0; z < stride; z++) {
            int blockZ = Math.clamp(z * 4 - 2, 0, size - 1);
            for (int x = 0; x < stride; x++) {
                int blockX = Math.clamp(x * 4 - 2, 0, size - 1);
                biomes[z * stride + x] = (byte) sampleBiome(blockX, blockZ).ordinal();
            }
        }
        quartBiomes = biomes;
        return biomes;
    }

    private Biome sampleBiome(int x, int z) {
        if (topSolidAt(x, z) < SandboxParams.SEA_LEVEL) {
            return Biome.RIVER;
        }
        double u = (x + 0.5) / size;
        double v = (z + 0.5) / size;
        double scale = 5.5;
        double warpedU = u + 0.061 * noise(u * scale, v * scale, 5);
        double warpedV = v + 0.061 * noise(u * scale, v * scale, 6);
        Region closest = regions[0];
        double closestDistance = Double.POSITIVE_INFINITY;
        for (Region region : regions) {
            double dx = warpedU - region.x();
            double dz = warpedV - region.z();
            double distance = dx * dx + dz * dz;
            if (distance < closestDistance) {
                closest = region;
                closestDistance = distance;
            }
        }
        return closest.biome();
    }

    /** 地表方块与远景/模拟色号共用这个分类。 */
    public int colorAt(int x, int z, int topSolid) {
        int aboveWater = topSolid - SandboxParams.SEA_LEVEL - (isRim(x, z) ? 1 : 0);
        if (aboveWater < 0) {
            return TerrainPalette.SEABED;
        }
        if (aboveWater <= 1) {
            return TerrainPalette.SAND;
        }
        Biome biome = biomeAtQuart(x >> 2, z >> 2);
        if (biome == Biome.DESERT) {
            return TerrainPalette.SAND;
        }
        if (aboveWater >= 29) {
            return TerrainPalette.SNOW;
        }
        if (aboveWater >= 23) {
            return TerrainPalette.ROCK;
        }
        return biome == Biome.FOREST || biome == Biome.TAIGA ? TerrainPalette.FOREST : TerrainPalette.GRASS;
    }

    private double normalize(int block, boolean flip) {
        double normalized = (block + 0.5) / size;
        return flip ? 1 - normalized : normalized;
    }

    private double shoreDistance(double u, double v) {
        // 整个水系先共同扭曲，再取湖盆与河槽的并集，接合处随种子改变但始终连在一起。
        double warpedU = u + 0.039 * noise(u * 4, v * 4, 1);
        double warpedV = v + 0.039 * noise(u * 4, v * 4, 2);
        double basin = Math.min(west.distance(warpedU, warpedV), east.distance(warpedU, warpedV));
        double progress = (warpedU - west.x()) / (east.x() - west.x());
        if (progress <= 0 || progress >= 1) {
            return basin;
        }
        double center = lerp(west.z(), east.z(), progress)
                + riverBend * Math.sin(2 * Math.PI * progress);
        double channel = Math.abs(warpedV - center) - riverWidth;
        return Math.min(basin, channel);
    }

    private double noise(double u, double v, int layer) {
        int x = (int) Math.floor(u);
        int z = (int) Math.floor(v);
        double tx = smooth(u - x);
        double tz = smooth(v - z);
        double north = lerp(hash(x, z, layer), hash(x + 1, z, layer), tx);
        double south = lerp(hash(x, z + 1, layer), hash(x + 1, z + 1, layer), tx);
        return lerp(north, south, tz);
    }

    private double hash(int x, int z, int layer) {
        long value = seed ^ (long) x * 0x9E3779B97F4A7C15L ^ (long) z * 0xD1B54A32D192ED03L
                ^ (long) layer * 0x94D049BB133111EBL;
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return (value >>> 11) * 0x1.0p-52 - 1.0;
    }

    private static double smooth(double value) {
        double t = Math.clamp(value, 0.0, 1.0);
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double start, double end, double t) {
        return start + (end - start) * t;
    }
}
