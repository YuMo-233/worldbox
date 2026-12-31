package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.function.Predicate;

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
    static final int LARGE_MINIMUM = 12;
    static final int LARGE_MAXIMUM = 20;
    private static final int LARGE_CHANCE = 8;
    private static final int LARGE_RADIUS = 4;
    private static final int[][] DIRECTIONS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    private static final int[][] OFFSETS = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {1, 1}};

    private SandboxSurfaceOres() {}

    /** 每个区块最多一簇。真实生成还会核对装饰后的方块和上方空间。 */
    public static Optional<Candidate> candidateInChunk(SandboxBoardTerrain terrain, int chunkX, int chunkZ) {
        return candidateInChunk(terrain, chunkX, chunkZ, ignored -> true);
    }

    static Optional<Candidate> candidateInChunk(SandboxBoardTerrain terrain, int chunkX, int chunkZ,
            Predicate<Position> exposed) {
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
            if (blocks.size() != count) continue;

            // 先保住原来的核心矿位。扩展遇到树或地形断层时沿其余方向找相连矿位。
            if (!blocks.stream().allMatch(exposed)) return Optional.empty();
            if (random.nextInt(LARGE_CHANCE) == 0) {
                int target = random.nextInt(LARGE_MINIMUM, LARGE_MAXIMUM + 1);
                List<Position> expanded = expand(terrain, blocks, chunkX, chunkZ, target, exposed);
                if (expanded.size() >= LARGE_MINIMUM) return Optional.of(new Candidate(ore, expanded));
            }
            if (ore != Ore.COAL && random.nextBoolean()) {
                List<Position> richer = footprint(terrain, x, z, direction, count + 1);
                if (richer.size() > count && exposed.test(richer.getLast())) blocks = richer;
            }
            return Optional.of(new Candidate(ore, blocks));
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
            Position site = suitableSite(terrain, blockX, blockZ, centerY);
            if (site == null) break;
            blocks.add(site);
        }
        return blocks;
    }

    private static List<Position> expand(SandboxBoardTerrain terrain, List<Position> core, int chunkX, int chunkZ,
            int target, Predicate<Position> exposed) {
        Position center = core.getFirst();
        int left = chunkX * CHUNK_SIZE + 3;
        int front = chunkZ * CHUNK_SIZE + 3;
        int right = left + CHUNK_SIZE - 7;
        int back = front + CHUNK_SIZE - 7;
        List<Position> blocks = new ArrayList<>(target);
        blocks.addAll(core);
        for (int i = 0; i < blocks.size() && blocks.size() < target; i++) {
            Position from = blocks.get(i);
            for (int[] direction : DIRECTIONS) {
                int x = from.x() + direction[0];
                int z = from.z() + direction[1];
                if (x < left || x > right || z < front || z > back
                        || Math.abs(x - center.x()) > LARGE_RADIUS || Math.abs(z - center.z()) > LARGE_RADIUS) continue;
                Position site = suitableSite(terrain, x, z, from.y());
                if (site == null || blocks.contains(site) || !exposed.test(site)) continue;
                blocks.add(site);
                if (blocks.size() == target) break;
            }
        }
        return blocks;
    }

    private static Position suitableSite(SandboxBoardTerrain terrain, int x, int z, int nearbyY) {
        if (x <= 0 || z <= 0 || x >= terrain.size() - 1 || z >= terrain.size() - 1) return null;
        int y = terrain.topSolidAt(x, z);
        if (y < SandboxParams.SEA_LEVEL + 2 || Math.abs(y - nearbyY) > 1) return null;
        int color = terrain.colorAt(x, z, y);
        if (color != TerrainPalette.GRASS && color != TerrainPalette.FOREST && color != TerrainPalette.ROCK) return null;
        return new Position(x, y, z);
    }
}
