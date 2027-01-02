package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxChunkManager;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/** 近景工人在沙盘主线程使用的采集地点。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID)
public final class HarvestSite {
    static final int SEARCH_RADIUS = 88;
    static final int MIN_TREE_LOGS = 3;
    private static final int MAX_TREE_CHECKS = 72;
    private static final int MAX_TREE_HEIGHT = 24;
    static final int MAX_TREE_WIDTH = 5;
    private static final int MAX_LOGS = 96;
    private static final int QUARRY_COOLDOWN = 120;
    private static final int QUARRY_STONE = 4;
    private static final int MAX_SHALLOW_ROCK_DEPTH = 4;
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private HarvestSite() {}

    /** 返回树干底格或石料点。坐标是采集目标，工人站位用 {@link #approach}。 */
    public static BlockPos find(ServerLevel level, City city, boolean wood, BlockPos from) {
        if (!SandboxDimension.isSandbox(level) || city == null || from == null) return null;
        Survey survey = new Survey(level, city);
        if (wood) return findTree(survey, from, null);
        return findStone(survey, from, null);
    }

    /** 二次检查成功后才采集。木材按移除的原木数入账，石料取自裸岩或有冷却的露天料点。 */
    public static int take(ServerLevel level, City city, boolean wood, BlockPos pos) {
        if (!SandboxDimension.isSandbox(level) || city == null || pos == null || !inside(level, pos)
                || horizontalDistance(city.x, city.z, pos) > SEARCH_RADIUS * 2 || approach(level, pos, pos) == null) {
            return 0;
        }
        Survey survey = new Survey(level, city);
        if (wood) {
            return removeLogs(level, tree(survey, pos));
        }
        if (looseRock(survey, pos) && removeLooseRock(level, pos) > 0) return 1;
        if (!survey.ledger.ready(city.id, pos, level.getGameTime())) return 0;
        if (exposedRock(survey, pos)) {
            // 薄层裸岩不挖掉原石，按露天矿口节流出料，避免形成一格陷阱。
            survey.ledger.cooldown(city.id, pos, level.getGameTime());
            return QUARRY_STONE;
        }
        if (!mineMouth(survey, pos) && !markedQuarry(survey, pos)) {
            if (!(quarryGround(survey, pos) || flattenedGround(survey, pos))
                    || !level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), Block.UPDATE_ALL)) return 0;
            survey.ledger.quarries.add(pos.asLong());
            survey.ledger.setDirty();
            OverlayRefreshQueue.markColumns(pos.getX(), pos.getZ());
        }
        survey.ledger.cooldown(city.id, pos, level.getGameTime());
        return QUARRY_STONE;
    }

    /** 在采集点四周找带净空和支撑的站位，交给实体导航确认实际路径。 */
    public static BlockPos approach(ServerLevel level, BlockPos site, BlockPos from) {
        return approach(level, site, from, ignored -> true);
    }

    static BlockPos approach(ServerLevel level, BlockPos site, BlockPos from, Predicate<BlockPos> allowed) {
        if (!SandboxDimension.isSandbox(level) || site == null || from == null || !inside(level, site)
                || loaded(level, site) == null) return null;
        BlockPos best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Direction side : SIDES) {
            BlockPos neighbor = site.relative(side);
            for (int dy = 0; dy <= 1; dy++) {
                BlockPos feet = neighbor.offset(0, dy, 0);
                if (inside(level, feet) && standable(level, feet) && allowed.test(feet)) {
                    double distance = feet.distSqr(from);
                    if (distance < nearest) {
                        nearest = distance;
                        best = feet;
                    }
                }
            }
        }
        return best;
    }

    static BlockPos findMaterial(ServerLevel level, City city, boolean wood, BlockPos from, BlockPos avoid) {
        Survey survey = new Survey(level, city);
        return wood ? findTree(survey, from, avoid) : findStone(survey, from, avoid);
    }

    private static BlockPos findTree(Survey survey, BlockPos from, BlockPos avoid) {
        return treeRoots(survey, from.getX(), from.getZ(), SEARCH_RADIUS).stream()
                .sorted(Comparator.comparingDouble((BlockPos pos) -> from.distSqr(pos))
                        .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ))
                .filter(pos -> !pos.equals(avoid)
                        && horizontalDistance(survey.city.x, survey.city.z, pos) <= SEARCH_RADIUS * 2
                        && rawLog(state(survey.level, pos)) && survey.unclaimed(pos))
                .limit(MAX_TREE_CHECKS)
                .filter(pos -> approach(survey.level, pos, from) != null && !tree(survey, pos).isEmpty())
                .findFirst().orElse(null);
    }

    static TimberYield harvestNearbyTrees(ServerLevel level, SimView sim, City city, int radius, int limit, int space) {
        return harvestNearbyTrees(level, sim, city, radius, limit, space, pos -> true);
    }

    static TimberYield harvestNearbyTrees(ServerLevel level, SimView sim, City city, int radius, int limit, int space,
                                          java.util.function.Predicate<BlockPos> area) {
        Survey survey = new Survey(level, city, sim);
        List<City> neighbors = sim.cities().stream().filter(other -> other.id != city.id
                && horizontalDistance(city.x, city.z, new BlockPos(other.x, 0, other.z))
                        <= radius + other.territoryRadius()).toList();
        int trees = 0;
        int wood = 0;
        for (BlockPos root : treeRoots(survey, city.x, city.z, radius).stream()
                .filter(area).filter(pos -> allowsTimber(city, neighbors, radius, pos))
                .sorted(Comparator.comparingLong((BlockPos pos) -> distanceSquared(city, pos))
                        .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ))
                .filter(pos -> rawLog(state(level, pos)) && survey.unclaimed(pos))
                .limit(MAX_TREE_CHECKS).toList()) {
            if (trees >= limit || space - wood < MIN_TREE_LOGS) break;
            if (approach(level, root, root) == null) continue;
            List<BlockPos> logs = tree(survey, root);
            if (logs.isEmpty() || logs.size() > space - wood
                    || !logs.stream().allMatch(pos -> area.test(pos) && allowsTimber(city, neighbors, radius, pos))) continue;
            int removed = removeLogs(level, logs);
            wood += removed;
            if (removed == logs.size()) trees++;
        }
        return new TimberYield(trees, wood);
    }

    record TimberYield(int trees, int wood) {}

    private static boolean allowsTimber(City city, List<City> neighbors, int radius, BlockPos pos) {
        long distance = distanceSquared(city, pos);
        if (distance > (long) radius * radius) return false;
        long ownRadius = city.territoryRadius();
        for (City neighbor : neighbors) {
            long otherRadius = neighbor.territoryRadius();
            long otherDistance = distanceSquared(neighbor, pos);
            if (otherDistance <= otherRadius * otherRadius
                    && (distance > ownRadius * ownRadius || otherDistance < distance
                            || (otherDistance == distance && neighbor.id < city.id))) return false;
        }
        return true;
    }

    private static long distanceSquared(City city, BlockPos pos) {
        long dx = (long) city.x - pos.getX();
        long dz = (long) city.z - pos.getZ();
        return dx * dx + dz * dz;
    }

    private static Set<BlockPos> treeRoots(Survey survey, int centerX, int centerZ, int radius) {
        return treeRoots(survey, centerX - radius, centerZ - radius, centerX + radius, centerZ + radius);
    }

    static Set<BlockPos> treeRoots(Survey survey, int minX, int minZ, int maxX, int maxZ) {
        Set<BlockPos> candidates = new HashSet<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                for (long column : SandboxTreeIndex.indexedColumns(survey.level, cx, cz)) {
                    int x = (int) (column >> 32);
                    int z = (int) column;
                    if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
                        candidates.add(new BlockPos(x, survey.naturalTop(x, z) + 1, z));
                    }
                }
            }
        }
        return candidates;
    }

    /** 民生工单直接查已加载区块，避免远景树表的排队、漏记和旧位置影响派工。 */
    static List<BlockPos> loadedTreeRoots(Survey survey, int minX, int minZ, int maxX, int maxZ) {
        var candidates = new ArrayList<BlockPos>();
        var cursor = new BlockPos.MutableBlockPos();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                var chunk = survey.level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null || Arrays.stream(chunk.getSections())
                        .noneMatch(section -> !section.hasOnlyAir() && section.maybeHas(HarvestSite::rawLog))) continue;
                var pos = chunk.getPos();
                for (int x = Math.max(minX, pos.getMinBlockX()); x <= Math.min(maxX, pos.getMaxBlockX()); x++) {
                    for (int z = Math.max(minZ, pos.getMinBlockZ()); z <= Math.min(maxZ, pos.getMaxBlockZ()); z++) {
                        int y = survey.naturalTop(x, z) + 1;
                        BlockState trunk = chunk.getBlockState(cursor.set(x, y, z));
                        if (rawLog(trunk) && trunk.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y) {
                            candidates.add(cursor.immutable());
                        }
                    }
                }
            }
        }
        return candidates;
    }

    static int removeLogs(ServerLevel level, List<BlockPos> logs) {
        return removeLogs(level, logs, ignored -> {});
    }

    static int removeLogs(ServerLevel level, List<BlockPos> logs, java.util.function.Consumer<BlockPos> removed) {
        TimberRegrowth.Site regrowth = TimberRegrowth.capture(level, logs);
        Set<ChunkPos> changed = new HashSet<>();
        int count = 0;
        // 保留原版邻居更新，让非永久树叶自行衰退。树根在最后移除。
        for (int i = logs.size() - 1; i >= 0; i--) {
            BlockPos log = logs.get(i);
            if (level.removeBlock(log, false)) {
                removed.accept(log);
                changed.add(new ChunkPos(log));
                count++;
            }
        }
        for (ChunkPos chunk : changed) {
            SandboxTreeIndex.queueChunk(level, chunk);
            SandboxChunkManager.markTreesDirty(chunk);
        }
        if (regrowth != null && count == logs.size()) TimberRegrowth.schedule(level, regrowth);
        return count;
    }

    static List<BlockPos> tree(Survey survey, BlockPos root) {
        ServerLevel level = survey.level;
        BlockState trunk = state(level, root);
        if (!inside(level, root) || !rawLog(trunk) || trunk.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y
                || root.getY() != survey.naturalTop(root.getX(), root.getZ()) + 1
                || !soil(state(level, root.below()))) return List.of();

        List<BlockPos> logs = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        pending.add(root);
        seen.add(root);
        BlockPos crown = root;
        while (!pending.isEmpty()) {
            BlockPos log = pending.removeFirst();
            if (!inside(level, log) || !survey.unclaimed(log) || !neighborsLoaded(level, log) || logs.size() >= MAX_LOGS
                    || log.getY() < root.getY() - 1 || log.getY() >= root.getY() + MAX_TREE_HEIGHT
                    || horizontalDistance(root.getX(), root.getZ(), log) > MAX_TREE_WIDTH) return List.of();
            if (soil(state(level, log.below())) && horizontalDistance(root.getX(), root.getZ(), log) > 1) return List.of();
            logs.add(log);
            if (log.getY() > crown.getY()) crown = log;
            // 斜着相连的枝干也要一起查。碰到异种原木或人工材料时，整棵跳过。
            for (BlockPos around : BlockPos.betweenClosed(log.offset(-1, -1, -1), log.offset(1, 1, 1))) {
                BlockState neighbor = state(level, around);
                if (neighbor == null) return List.of();
                if (neighbor.is(trunk.getBlock())) {
                    BlockPos branch = around.immutable();
                    if (seen.add(branch)) pending.add(branch);
                } else if (!naturalTreeNeighbor(neighbor) || survey.ledger.playerBlocks.contains(around.asLong())
                        || CityBuilder.ownsBlock(level.getServer(), around)) {
                    return List.of();
                }
            }
        }
        if (logs.size() < MIN_TREE_LOGS || crown.getY() < root.getY() + 2) return List.of();
        int leaves = 0;
        for (BlockPos around : BlockPos.betweenClosed(crown.offset(-2, -1, -2), crown.offset(2, 2, 2))) {
            BlockState neighbor = state(level, around);
            if (neighbor != null && neighbor.is(BlockTags.LEAVES) && neighbor.hasProperty(LeavesBlock.PERSISTENT)
                    && !neighbor.getValue(LeavesBlock.PERSISTENT) && ++leaves >= 4) return logs;
        }
        return List.of();
    }

    static boolean rawLog(BlockState state) {
        return state != null && (state.is(Blocks.OAK_LOG) || state.is(Blocks.BIRCH_LOG)
                || state.is(Blocks.SPRUCE_LOG) || state.is(Blocks.ACACIA_LOG) || state.is(Blocks.JUNGLE_LOG)
                || state.is(Blocks.DARK_OAK_LOG) || state.is(Blocks.CHERRY_LOG));
    }

    private static boolean naturalTreeNeighbor(BlockState state) {
        return state.getFluidState().isEmpty() && (state.isAir() || soil(state) || stone(state)
                || state.is(Blocks.SAND) || state.is(Blocks.SANDSTONE) || state.is(Blocks.SNOW_BLOCK)
                || state.canBeReplaced() || state.is(BlockTags.FLOWERS)
                || (state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT)
                    && !state.getValue(LeavesBlock.PERSISTENT)));
    }

    static BlockPos findOre(ServerLevel level, City city, BlockPos from, BlockPos avoid) {
        if (!(level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator)
                || generator.boardTerrain() == null) return null;
        Survey survey = new Survey(level, city);
        BlockPos best = null;
        double score = Double.MAX_VALUE;
        for (int cx = (city.x - SEARCH_RADIUS) >> 4; cx <= (city.x + SEARCH_RADIUS) >> 4; cx++) {
            for (int cz = (city.z - SEARCH_RADIUS) >> 4; cz <= (city.z + SEARCH_RADIUS) >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) continue;
                for (var block : oreFootprint(level, cx, cz)) {
                    BlockPos pos = new BlockPos(block.x(), block.y(), block.z());
                    if (pos.equals(avoid) || horizontalDistance(city.x, city.z, pos) > SEARCH_RADIUS) continue;
                    BlockState actual = state(level, pos);
                    if (actual == null) continue;
                    int stored = actual.is(Blocks.COAL_ORE) ? city.coal : actual.is(Blocks.IRON_ORE) ? city.iron
                            : actual.is(Blocks.DIAMOND_ORE) ? city.diamond : Integer.MAX_VALUE;
                    double cost = pos.distSqr(from) + stored * 128.0;
                    if (stored >= 16 || cost >= score || !survey.unclaimed(pos) || !isAir(state(level, pos.above()))
                            || approach(level, pos, from) == null) continue;
                    score = cost;
                    best = pos;
                }
            }
        }
        return best;
    }

    static List<SandboxSurfaceOres.Position> oreFootprint(ServerLevel level, int chunkX, int chunkZ) {
        if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null
                || !(level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator)
                || generator.boardTerrain() == null) return List.of();
        // 旧档仍可采到真实地表矿石，但候选矿脉不会因此登记再生。
        return NaturalOreRegrowth.veinInLoadedChunk(level, chunkX, chunkZ)
                .map(NaturalOreRegrowth.Vein::blocks)
                .or(() -> SandboxSurfaceOres.candidateInChunk(generator.boardTerrain(), chunkX, chunkZ)
                        .map(SandboxSurfaceOres.Candidate::blocks))
                .orElseGet(List::of);
    }

    static boolean mineable(Survey survey, BlockPos pos, BlockState expected) {
        return expected != null && inside(survey.level, pos) && state(survey.level, pos) == expected
                && (expected.is(Blocks.COAL_ORE) || expected.is(Blocks.IRON_ORE) || expected.is(Blocks.DIAMOND_ORE))
                && horizontalDistance(survey.city.x, survey.city.z, pos) <= SEARCH_RADIUS
                && isAir(state(survey.level, pos.above())) && survey.unclaimed(pos) && survey.naturalSurface(pos);
    }

    static int mine(ServerLevel level, City city, BlockPos pos, BlockState expected) {
        if (!SandboxDimension.isSandbox(level) || !mineable(new Survey(level, city), pos, expected)
                || approach(level, pos, pos) == null) return 0;
        return removeOre(level, pos, expected);
    }

    // 顶层矿石变成母岩，不挖坑。只在真实替换成功时返回产量。
    static int removeOre(ServerLevel level, BlockPos pos, BlockState expected) {
        if (!level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL)) return 0;
        NaturalOreRegrowth.recordResidentMining(level, pos, expected);
        OverlayRefreshQueue.markColumns(pos.getX(), pos.getZ());
        return 1;
    }

    private static BlockPos findStone(Survey survey, BlockPos from, BlockPos avoid) {
        BlockPos exposed = null;
        BlockPos ground = null;
        BlockPos flattened = null;
        BlockPos quarry = null;
        long now = survey.level.getGameTime();
        // 近处逐列查，远处每三列采样。整个搜索的候选上限随固定半径确定。
        for (int range = 1; range <= SEARCH_RADIUS; range += range < 13 ? 1 : 3) {
            int step = range < 13 ? 1 : 3;
            for (int offset = -range; offset < range; offset += step) {
                for (int side = 0; side < 4; side++) {
                    int x = from.getX() + switch (side) { case 0 -> offset; case 1 -> range; case 2 -> -offset; default -> -range; };
                    int z = from.getZ() + switch (side) { case 0 -> -range; case 1 -> offset; case 2 -> range; default -> -offset; };
                    LevelChunk chunk = survey.level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    if (chunk == null) continue;
                    // 区块高度是表面实心格；只有 Level#getHeight 才返回它上面一格。
                    BlockPos pos = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z);
                    if (pos.equals(avoid) || !inside(survey.level, pos) || horizontalDistance(survey.city.x, survey.city.z, pos) > SEARCH_RADIUS * 2
                            || !survey.unclaimed(pos)) continue;
                    if (looseRock(survey, pos) && approach(survey.level, pos, from) != null) return pos;
                    if (!survey.ledger.ready(survey.city.id, pos, now)) continue;
                    if (quarry == null && markedQuarry(survey, pos) && approach(survey.level, pos, from) != null) quarry = pos;
                    if (exposed == null && exposedRock(survey, pos) && approach(survey.level, pos, from) != null) exposed = pos;
                    if (ground == null && quarryGround(survey, pos) && approach(survey.level, pos, from) != null) ground = pos;
                    if (flattened == null && flattenedGround(survey, pos) && approach(survey.level, pos, from) != null) {
                        flattened = pos;
                    }
                }
            }
        }
        for (BlockPos mouth : survey.mines) {
            if (!mouth.equals(avoid) && horizontalDistance(from.getX(), from.getZ(), mouth) <= SEARCH_RADIUS
                    && survey.ledger.ready(survey.city.id, mouth, now) && mineMouth(survey, mouth)
                    && approach(survey.level, mouth, from) != null) return mouth;
        }
        if (quarry != null) return quarry;
        if (exposed != null) return exposed;
        return ground != null ? ground : flattened;
    }

    private static boolean flattenedGround(Survey survey, BlockPos pos) {
        if (survey.city.tier < 3 || survey.naturalSurface(pos) || !safeDryTerrain(state(survey.level, pos))
                || !isAir(state(survey.level, pos.above())) || !survey.safeToChange(pos)) return false;
        int edge = Math.max(8, CityPlots.platformRadius(survey.city.tier) - 2);
        return horizontalDistance(survey.city.x, survey.city.z, pos) >= edge;
    }

    static int removeLooseRock(ServerLevel level, BlockPos pos) {
        if (!level.removeBlock(pos, false)) return 0;
        SculptService.recordColumnOverride(level.getServer(), pos.getX(), pos.getZ(), pos.getY() - 1);
        OverlayRefreshQueue.markColumns(pos.getX(), pos.getZ());
        return 1;
    }

    /** 只移除表土以下的原岩，地表高度和覆盖层保留。 */
    static int removeShallowRock(ServerLevel level, BlockPos pos, BlockState expected) {
        return stone(expected) && state(level, pos) == expected && level.removeBlock(pos, false) ? 1 : 0;
    }

    static BlockPos shallowRock(Survey survey, BlockPos surface) {
        var level = survey.level;
        if (!inside(level, surface) || !isAir(state(level, surface.above()))
                || !quarryCover(state(level, surface))) return null;
        for (int depth = 1; depth <= MAX_SHALLOW_ROCK_DEPTH; depth++) {
            BlockPos pos = surface.below(depth);
            BlockState block = state(level, pos);
            if (stone(block)) return pos;
            if (!quarryCover(block)) return null;
        }
        return null;
    }

    /** 最下方留连续岩底。四周留实心隔壁，采空格不接通地表、洞穴或水体。 */
    static boolean safeShallowRock(Survey survey, BlockPos rock, BlockPos surface, Predicate<BlockPos> open) {
        var level = survey.level;
        if (!inside(level, rock.below()) || !stone(state(level, rock.below()))
                || !neighborsLoaded(level, rock)) return false;
        for (BlockPos column : BlockPos.betweenClosed(surface.offset(-1, 0, -1), surface.offset(1, 0, 1))) {
            if (!open.test(column) || !survey.clearOfStructures(column)) return false;
        }
        for (BlockPos pos : BlockPos.betweenClosed(rock.offset(-1, -1, -1), surface.offset(1, 2, 1))) {
            if (!inside(level, pos) || !survey.clearOfPlans(pos)) return false;
            BlockState block = state(level, pos);
            if (block == null || !block.getFluidState().isEmpty()) return false;
            if (pos.getY() <= rock.getY() + 1) {
                if (!(stone(block) || quarryCover(block)) || !block.isFaceSturdy(level, pos, Direction.UP)) {
                    return false;
                }
            } else if (!(isAir(block) || stone(block) || quarryCover(block) || block.canBeReplaced())) {
                return false;
            }
        }
        return true;
    }

    private static boolean quarryCover(BlockState block) {
        return soil(block) || block != null && (block.is(Blocks.SAND) || block.is(Blocks.SANDSTONE)
                || block.is(Blocks.SNOW_BLOCK));
    }

    static boolean looseRock(Survey survey, BlockPos pos) {
        if (!exposedRock(survey, pos) || !stone(state(survey.level, pos.below()))) return false;
        // 至少一侧与采后地面齐平，确保采后这格连向已有低地。
        for (Direction side : SIDES) {
            BlockPos beside = pos.relative(side);
            if (safeDryTerrain(state(survey.level, beside.below())) && standable(survey.level, beside)) return true;
        }
        return false;
    }

    private static boolean exposedRock(Survey survey, BlockPos pos) {
        return stone(state(survey.level, pos)) && survey.naturalSurface(pos) && isAir(state(survey.level, pos.above()))
                && survey.safeToChange(pos);
    }

    private static boolean quarryGround(Survey survey, BlockPos pos) {
        BlockState floor = state(survey.level, pos);
        // 材料点必须位于真正的自然地面。改同一格表面材质，工人可在相邻格站立。
        return safeDryTerrain(floor) && survey.naturalSurface(pos)
                && isAir(state(survey.level, pos.above())) && survey.safeToChange(pos);
    }

    private static boolean markedQuarry(Survey survey, BlockPos pos) {
        BlockState state = state(survey.level, pos);
        return survey.ledger.quarries.contains(pos.asLong()) && state != null && state.is(Blocks.COBBLED_DEEPSLATE)
                && isAir(state(survey.level, pos.above())) && survey.safeToChange(pos);
    }

    private static boolean mineMouth(Survey survey, BlockPos pos) {
        BlockState rail = state(survey.level, pos);
        return survey.mines.contains(pos) && rail != null && rail.is(Blocks.RAIL);
    }

    static boolean standable(ServerLevel level, BlockPos feet) {
        BlockState foot = state(level, feet);
        BlockState head = state(level, feet.above());
        if (foot == null || head == null || !foot.getFluidState().isEmpty() || !head.getFluidState().isEmpty()
                || !(foot.isAir() || foot.canBeReplaced() || foot.is(Blocks.RAIL))
                || !head.isAir()) return false;
        BlockPos floor = feet.below();
        BlockState support = state(level, floor);
        return support != null && support.getFluidState().isEmpty() && !support.is(Blocks.MAGMA_BLOCK)
                && support.isFaceSturdy(level, floor, Direction.UP);
    }

    private static boolean safeDryTerrain(BlockState state) {
        return soil(state) || stone(state) || (state != null && (state.is(Blocks.SAND) || state.is(Blocks.SANDSTONE)
                || state.is(Blocks.SNOW_BLOCK)));
    }

    static boolean soil(BlockState state) {
        return state != null && (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL));
    }

    static boolean stone(BlockState state) {
        return state != null && (state.is(Blocks.STONE) || state.is(Blocks.ANDESITE)
                || state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE));
    }

    private static boolean isAir(BlockState state) {
        return state != null && state.isAir();
    }

    static boolean inside(ServerLevel level, BlockPos pos) {
        SandboxParams params = SandboxParams.get();
        return params.containsBlock(pos.getX(), pos.getZ()) && !params.isBorderBlock(pos.getX(), pos.getZ())
                && pos.getY() > level.getMinBuildHeight() && pos.getY() < level.getMaxBuildHeight() - 2
                && level.getWorldBorder().isWithinBounds(pos);
    }

    private static int horizontalDistance(int x, int z, BlockPos pos) {
        return Math.max(Math.abs(x - pos.getX()), Math.abs(z - pos.getZ()));
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static boolean neighborsLoaded(ServerLevel level, BlockPos pos) {
        for (int x = (pos.getX() - 2) >> 4; x <= (pos.getX() + 2) >> 4; x++) {
            for (int z = (pos.getZ() - 2) >> 4; z <= (pos.getZ() + 2) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    static BlockState state(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = loaded(level, pos);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    static boolean reserved(ServerLevel level, BlockPos pos) {
        return reserved(SimHost.peek(level.getServer()), pos, -1);
    }

    static boolean playerPlaced(ServerLevel level, BlockPos pos) {
        return Ledger.get(level).playerBlocks.contains(pos.asLong());
    }

    private static boolean reserved(SimView sim, BlockPos pos, int excludingJobId) {
        if (!(sim instanceof SimControl control)) return false;
        var book = control.civic();
        if (book == null) return false;
        if (book.reserved(pos.getX(), pos.getZ(), excludingJobId)) return true;
        // 登记即保护整座工棚的承重地面和浅层石料，棚体本身在基面以上施工。
        for (var mine : book.sites.mines()) {
            if (mine.stopped && !mine.paid) continue;
            if (pos.getY() <= mine.baseY && Math.abs(pos.getX() - mine.baseX) <= 2
                    && Math.abs(pos.getZ() - mine.baseZ) <= 2) return true;
        }
        return false;
    }

    static final class Survey {
        final ServerLevel level;
        final City city;
        final Ledger ledger;
        private final SimView sim;
        private final int excludingJobId;
        private final CityLayout.Plan ownPlan;
        final List<CityLayout.Plan> foreignPlans = new ArrayList<>();
        final List<BlockPos> mines = new ArrayList<>();

        Survey(ServerLevel level, City city) {
            this(level, city, SimHost.peek(level.getServer()));
        }

        Survey(ServerLevel level, City city, SimView sim) {
            this(level, city, sim, -1);
        }

        Survey(ServerLevel level, City city, SimView sim, int excludingJobId) {
            this.level = level;
            this.city = city;
            this.sim = sim;
            this.excludingJobId = excludingJobId;
            this.ledger = Ledger.get(level);
            this.ownPlan = CityBuilder.planOf(level.getServer(), city.id);
            if (sim != null) {
                for (City neighbor : sim.cities()) {
                    if (neighbor.id != city.id) addPlan(neighbor);
                }
            }
            addPlan(city);
        }

        private void addPlan(City neighbor) {
            if (Math.max(Math.abs(neighbor.x - city.x), Math.abs(neighbor.z - city.z)) > SEARCH_RADIUS * 3) return;
            CityLayout.Plan plan = neighbor.id == city.id ? ownPlan : CityBuilder.planOf(level.getServer(), neighbor.id);
            if (plan == null) return;
            if (neighbor.id != city.id) {
                foreignPlans.add(plan);
                return;
            }
            for (CityLayout.Annex annex : plan.annexes()) {
                if (annex.kind() != CityPlots.AnnexKind.MINE) continue;
                int x = annex.minX() + annex.size() / 2;
                int z = annex.minZ() + annex.size() / 2;
                int[] facing = CityPlots.annexFacing(city.x, city.z, x, z);
                mines.add(new BlockPos(x - facing[0] * 2, annex.floorY(), z - facing[1] * 2));
            }
        }

        boolean unclaimed(BlockPos pos) {
            if (reserved(sim, pos, excludingJobId) || ledger.playerBlocks.contains(pos.asLong())
                    || CityBuilder.ownsBlock(level.getServer(), pos)) return false;
            for (CityLayout.Plan plan : foreignPlans) {
                BlockState planned = plan.at(pos.getX(), pos.getY(), pos.getZ());
                if (planned != null && !planned.isAir()) return false;
            }
            return true;
        }

        private boolean clearOfPlans(BlockPos pos) {
            if (!unclaimed(pos) || ownPlan != null && ownPlan.at(pos.getX(), pos.getY(), pos.getZ()) != null) return false;
            for (CityLayout.Plan plan : foreignPlans) {
                if (plan.at(pos.getX(), pos.getY(), pos.getZ()) != null) return false;
            }
            return true;
        }

        private boolean clearOfStructures(BlockPos column) {
            if (containsStructure(ownPlan, column)) return false;
            return foreignPlans.stream().noneMatch(plan -> containsStructure(plan, column));
        }

        static boolean containsStructure(CityLayout.Plan plan, BlockPos column) {
            if (plan == null) return false;
            return plan.houses().stream().anyMatch(house -> inFootprint(column, house.minX(), house.maxX(), house.minZ(), house.maxZ()))
                    || plan.farmSlots().stream().anyMatch(farm -> inFootprint(column, farm.minX(), farm.maxX(), farm.minZ(), farm.maxZ()))
                    || plan.annexes().stream().anyMatch(annex -> inFootprint(column, annex.minX(), annex.maxX(), annex.minZ(), annex.maxZ()));
        }

        private static boolean inFootprint(BlockPos pos, int minX, int maxX, int minZ, int maxZ) {
            return pos.getX() >= minX && pos.getX() <= maxX && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }

        boolean safeToChange(BlockPos pos) {
            if (!unclaimed(pos) || !neighborsLoaded(level, pos)) return false;
            for (BlockPos neighbor : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
                BlockState state = state(level, neighbor);
                if (state == null || !(isAir(state) || safeDryTerrain(state) || state.canBeReplaced()
                        || (neighbor.equals(pos) && state.is(Blocks.COBBLED_DEEPSLATE)))
                        || ledger.playerBlocks.contains(neighbor.asLong())
                        || CityBuilder.ownsBlock(level.getServer(), neighbor)) return false;
            }
            return true;
        }

        boolean naturalSurface(BlockPos pos) {
            return pos.getY() == naturalTop(pos.getX(), pos.getZ());
        }

        int naturalTop(int x, int z) {
            var source = level.getChunkSource();
            var generator = source.getGenerator();
            if (generator instanceof SandboxChunkGenerator sandbox && sandbox.boardTerrain() != null) {
                return sandbox.boardTerrain().topSolidAt(x, z);
            }
            return generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, source.randomState()) - 1;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof Player) || !(event.getLevel() instanceof ServerLevel level)
                || !SandboxDimension.isSandbox(level)) return;
        Ledger ledger = Ledger.get(level);
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snapshot : multi.getReplacedBlockSnapshots()) ledger.protect(snapshot.getPos());
        } else {
            ledger.protect(event.getPos());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) return;
        Ledger ledger = Ledger.get(level);
        long pos = event.getPos().asLong();
        boolean changed = ledger.playerBlocks.remove(pos);
        if (ledger.quarries.remove(pos) || changed) ledger.setDirty();
    }

    /** 放在棋盘自己的存档目录中，换棋盘不会把旧坐标带进新地图。 */
    private static final class Ledger extends SavedData {
        private record Cooldown(long pos, long until) {}

        final Set<Long> playerBlocks = new HashSet<>();
        final Set<Long> quarries = new HashSet<>();
        final Map<Integer, Cooldown> cityReady = new HashMap<>();
        final Map<Long, Long> siteReady = new HashMap<>();

        static Ledger get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(Ledger::new, Ledger::load),
                    "worldbox_harvest_sites");
        }

        private static Ledger load(CompoundTag tag, HolderLookup.Provider registries) {
            Ledger ledger = new Ledger();
            for (long pos : tag.getLongArray("playerBlocks")) ledger.playerBlocks.add(pos);
            for (long pos : tag.getLongArray("quarries")) ledger.quarries.add(pos);
            ListTag cooldowns = tag.getList("cooldowns", Tag.TAG_COMPOUND);
            for (int i = 0; i < cooldowns.size(); i++) {
                CompoundTag cooldown = cooldowns.getCompound(i);
                long pos = cooldown.getLong("pos");
                long until = cooldown.getLong("until");
                ledger.cityReady.put(cooldown.getInt("city"), new Cooldown(pos, until));
                ledger.siteReady.put(pos, until);
            }
            return ledger;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putLongArray("playerBlocks", playerBlocks.stream().mapToLong(Long::longValue).toArray());
            tag.putLongArray("quarries", quarries.stream().mapToLong(Long::longValue).toArray());
            ListTag cooldowns = new ListTag();
            for (Map.Entry<Integer, Cooldown> entry : cityReady.entrySet()) {
                CompoundTag cooldown = new CompoundTag();
                cooldown.putInt("city", entry.getKey());
                cooldown.putLong("pos", entry.getValue().pos());
                cooldown.putLong("until", entry.getValue().until());
                cooldowns.add(cooldown);
            }
            tag.put("cooldowns", cooldowns);
            return tag;
        }

        void protect(BlockPos pos) {
            if (playerBlocks.add(pos.asLong())) setDirty();
        }

        boolean ready(int city, BlockPos pos, long now) {
            Cooldown cooldown = cityReady.get(city);
            return (cooldown == null || now >= cooldown.until()) && now >= siteReady.getOrDefault(pos.asLong(), 0L);
        }

        void cooldown(int city, BlockPos pos, long now) {
            cityReady.values().removeIf(cooldown -> cooldown.until() <= now);
            siteReady.values().removeIf(until -> until <= now);
            long until = now + QUARRY_COOLDOWN;
            cityReady.put(city, new Cooldown(pos.asLong(), until));
            siteReady.put(pos.asLong(), until);
            setDirty();
        }
    }
}
