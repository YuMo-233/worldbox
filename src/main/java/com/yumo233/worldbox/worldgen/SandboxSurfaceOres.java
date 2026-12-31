package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/** 按棋盘种子和区块坐标查找地表矿簇，无需加载区块。 */
public final class SandboxSurfaceOres {
    public enum Ore { COAL, IRON, DIAMOND }

    public record Position(int x, int y, int z) {}

    public record Candidate(Ore ore, List<Position> blocks) {
        public Candidate {
            blocks = List.copyOf(blocks);
        }
    }

    private static final int CHUNK_SIZE = SandboxParams.CHUNK_SIZE;
    private static final int[][] DIRECTIONS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    private static final int[][] OFFSETS = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {1, 1}};

    private SandboxSurfaceOres() {}

    /** 每个区块最多一簇。真实生成还会核对装饰后的方块和上方空间。 */
    public static Optional<Candidate> candidateInChunk(SandboxBoardTerrain terrain, int chunkX, int chunkZ) {
        int lastChunk = (terrain.size() - 1) / CHUNK_SIZE;
        if (chunkX < 0 || chunkZ < 0 || chunkX > lastChunk || chunkZ > lastChunk) {
            return Optional.empty();
        }

        long seed = terrain.seed() ^ 0x76F219B5A0D43C87L
                ^ (long) chunkX * 0x9E3779B97F4A7C15L ^ (long) chunkZ * 0xD1B54A32D192ED03L;
        SplittableRandom random = new SplittableRandom(seed);
        int roll = random.nextInt(64);
        Ore ore;
        if (roll < 2) {
            ore = Ore.DIAMOND;
        } else if (roll < 8) {
            ore = Ore.IRON;
        } else if (roll < 22) {
            ore = Ore.COAL;
        } else {
            return Optional.empty();
        }
        int count = switch (ore) {
            case DIAMOND -> 2;
            case IRON -> 3;
            case COAL -> random.nextInt(4, 6);
        };

        for (int attempt = 0; attempt < 6; attempt++) {
            // 矿簇放在区块中间，给邻区的树冠留空间。
            int x = chunkX * CHUNK_SIZE + random.nextInt(6, 10);
            int z = chunkZ * CHUNK_SIZE + random.nextInt(6, 10);
            int[] direction = DIRECTIONS[random.nextInt(DIRECTIONS.length)];
            List<Position> blocks = footprint(terrain, x, z, direction, count);
            if (blocks.size() == count) {
                return Optional.of(new Candidate(ore, blocks));
            }
        }
        return Optional.empty();
    }

    private static List<Position> footprint(SandboxBoardTerrain terrain, int x, int z, int[] direction, int count) {
        List<Position> blocks = new ArrayList<>(count);
        int centerY = terrain.topSolidAt(x, z);
        for (int i = 0; i < count; i++) {
            int[] offset = OFFSETS[i];
            int blockX = x + offset[0] * direction[0] - offset[1] * direction[1];
            int blockZ = z + offset[0] * direction[1] + offset[1] * direction[0];
            if (blockX <= 0 || blockZ <= 0 || blockX >= terrain.size() - 1 || blockZ >= terrain.size() - 1) {
                break;
            }
            int y = i == 0 ? centerY : terrain.topSolidAt(blockX, blockZ);
            if (y < SandboxParams.SEA_LEVEL + 2 || Math.abs(y - centerY) > 1) {
                break;
            }
            int color = terrain.colorAt(blockX, blockZ, y);
            if (color != TerrainPalette.GRASS && color != TerrainPalette.FOREST && color != TerrainPalette.ROCK) {
                break;
            }
            blocks.add(new Position(blockX, y, blockZ));
        }
        return blocks;
    }
}
