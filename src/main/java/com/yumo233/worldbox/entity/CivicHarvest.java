package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.FieldDestinations;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Position;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** 只定位与移除真实资源。居民往返、入库和结算由工单处理。 */
final class CivicHarvest {
    private static final int CROWN_REACH = 6;

    private record Bounds(int minX, int minZ, int maxX, int maxZ) {
        boolean empty() { return minX > maxX || minZ > maxZ; }
    }

    private record Source(BlockPos site, String item, List<BlockPos> blocks, BlockState state) {}
    private record Leaf(BlockPos pos, int distance) {}

    private CivicHarvest() {}

    static boolean locate(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (!validRequest(level, sim, city, job)) return false;
        var search = new Search(level, sim, city, job);
        for (BlockPos pos : search.candidates()) {
            Source source = search.source(pos);
            if (source == null) continue;
            BlockPos foot = HarvestSite.approach(level, pos, search.origin, search::open);
            if (foot == null) continue;
            job.x = pos.getX();
            job.y = pos.getY();
            job.z = pos.getZ();
            job.footX = foot.getX();
            job.footY = foot.getY();
            job.footZ = foot.getZ();
            job.item = source.item();
            job.reason = "";
            return true;
        }
        job.reason = job.locked ? "原采集点已无可取资源，或落脚处、占用及采集权限有变。"
                : "指定范围内暂未确认有符合要求、可站立且无争夺的采集点。";
        return false;
    }

    static int take(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (!validRequest(level, sim, city, job)) return 0;
        if (job.hasCargo()) {
            job.reason = "这趟已有待交付的货物。";
            return 0;
        }
        var search = new Search(level, sim, city, job);
        BlockPos site = new BlockPos(job.x, job.y, job.z);
        BlockPos foot = new BlockPos(job.footX, job.footY, job.footZ);
        Source source = search.source(site);
        long horizontal = Math.abs((long) job.footX - job.x) + Math.abs((long) job.footZ - job.z);
        long height = (long) job.footY - job.y;
        if (source == null || !source.item().equals(job.item) || horizontal != 1 || height < 0 || height > 1
                || !search.open(foot) || !HarvestSite.standable(level, foot)) {
            job.reason = "采集点、资源类型、落脚处或采集权限有变。";
            return 0;
        }
        job.sourceBlocks = source.blocks().stream().mapToLong(BlockPos::asLong).toArray();
        int removed = switch (job.kind) {
            case WOOD -> HarvestSite.removeLogs(level, source.blocks());
            case ORE -> HarvestSite.removeOre(level, site, source.state());
            case STONE -> HarvestSite.removeLooseRock(level, site);
            default -> 0;
        };
        job.reason = removed > 0 ? "" : "现场未能移除可用资源。";
        return removed;
    }

    private static boolean validRequest(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (job == null) return false;
        if (level != null && SandboxDimension.isSandbox(level) && sim != null && city != null
                && sim.city(city.id) == city && job.cityId == city.id && job.owner == city.polityId
                && job.active() && job.area != null && job.kind != null && job.kind != CivicJob.Kind.FARM) return true;
        job.reason = "采集工单、出发城或所属王国已失效。";
        return false;
    }

    private static final class Search {
        private final ServerLevel level;
        private final SimControl sim;
        private final City city;
        private final CivicJob job;
        private final CivicArea area;
        private final boolean pointed;
        private final BlockPos origin;
        private final HarvestSite.Survey survey;
        private final List<City> friendlyCities;
        private final List<Army> foreignArmies;
        private Set<BlockPos> pointedLogs;

        private Search(ServerLevel level, SimControl sim, City city, CivicJob job) {
            this.level = level;
            this.sim = sim;
            this.city = city;
            this.job = job;
            area = job.area;
            pointed = area.point();
            int originX = "NEAR".equals(area.source()) ? city.x : midpoint(area.x0(), area.x1());
            int originZ = "NEAR".equals(area.source()) ? city.z : midpoint(area.z0(), area.z1());
            origin = new BlockPos(originX, cityY(), originZ);
            survey = new HarvestSite.Survey(level, city, sim, job.id);
            friendlyCities = sim.cities().stream().filter(other -> other.polityId == job.owner).toList();
            foreignArmies = sim.armies().stream().filter(army -> army.polityId != job.owner && army.strength > 0).toList();
        }

        private int cityY() {
            var chunk = level.getChunkSource().getChunkNow(city.x >> 4, city.z >> 4);
            return chunk == null ? SandboxParams.SEA_LEVEL
                    : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, city.x & 15, city.z & 15) + 1;
        }

        private List<BlockPos> candidates() {
            if (job.locked) return List.of(new BlockPos(job.x, job.y, job.z));
            int extra = pointed && job.kind == CivicJob.Kind.WOOD ? HarvestSite.MAX_TREE_WIDTH + CROWN_REACH : 0;
            Bounds bounds = bounds(extra);
            if (bounds.empty()) return List.of();
            List<BlockPos> candidates = switch (job.kind) {
                case WOOD -> new ArrayList<>(HarvestSite.treeRoots(survey, bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ()));
                case ORE -> oreCandidates(bounds);
                case STONE -> stoneCandidates(bounds);
                default -> new ArrayList<>();
            };
            if (pointed && job.kind == CivicJob.Kind.WOOD) {
                Set<BlockPos> logs = pointedLogs();
                var matched = candidates.stream().filter(root -> HarvestSite.tree(survey, root).stream().anyMatch(logs::contains)).toList();
                return matched.size() == 1 ? matched : List.of();
            }
            return candidates.stream().sorted(Comparator
                    .comparingInt((BlockPos pos) -> pointed || friendlyCities.stream().anyMatch(home -> inTerritory(home, pos)) ? 0 : 1)
                    .thenComparingDouble(pos -> horizontalDistanceSquared(pos, origin))
                    .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getY))
                    .toList();
        }

        private Bounds bounds(int extra) {
            int radius = HarvestSite.SEARCH_RADIUS;
            int edge = SandboxParams.get().size() - 2;
            return new Bounds(
                    (int) Math.max(Math.max(1, city.x - radius), (long) area.x0() - extra),
                    (int) Math.max(Math.max(1, city.z - radius), (long) area.z0() - extra),
                    (int) Math.min(Math.min(edge, city.x + radius), (long) area.x1() + extra),
                    (int) Math.min(Math.min(edge, city.z + radius), (long) area.z1() + extra));
        }

        private List<BlockPos> oreCandidates(Bounds bounds) {
            var candidates = new ArrayList<BlockPos>();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    var vein = HarvestSite.oreFootprint(level, cx, cz);
                    if (pointed && vein.stream().noneMatch(this::inArea)) continue;
                    for (Position pos : vein) {
                        if (pointed || inArea(pos)) candidates.add(new BlockPos(pos.x(), pos.y(), pos.z()));
                    }
                }
            }
            return candidates;
        }

        private List<BlockPos> stoneCandidates(Bounds bounds) {
            var candidates = new ArrayList<BlockPos>();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    if (level.getChunkSource().getChunkNow(cx, cz) == null) continue;
                    for (int x = Math.max(bounds.minX(), cx << 4); x <= Math.min(bounds.maxX(), (cx << 4) + 15); x++) {
                        for (int z = Math.max(bounds.minZ(), cz << 4); z <= Math.min(bounds.maxZ(), (cz << 4) + 15); z++) {
                            if (!area.contains(x, z)) continue;
                            BlockPos pos = new BlockPos(x, survey.naturalTop(x, z), z);
                            if (HarvestSite.stone(HarvestSite.state(level, pos))) candidates.add(pos);
                        }
                    }
                }
            }
            return candidates;
        }

        private Source source(BlockPos pos) {
            if (!open(pos) || !survey.unclaimed(pos)) return null;
            if (job.kind == CivicJob.Kind.WOOD) {
                List<BlockPos> logs = HarvestSite.tree(survey, pos);
                if (logs.isEmpty() || logs.stream().anyMatch(log -> !open(log))) return null;
                boolean matches = pointed ? logs.stream().anyMatch(pointedLogs()::contains)
                        : logs.stream().allMatch(log -> area.contains(log.getX(), log.getZ()));
                return matches ? new Source(pos, "WOOD", logs, null) : null;
            }
            if (job.kind == CivicJob.Kind.STONE) {
                return area.contains(pos.getX(), pos.getZ()) && HarvestSite.looseRock(survey, pos)
                        ? new Source(pos, "STONE", List.of(pos), null) : null;
            }
            BlockState state = HarvestSite.state(level, pos);
            if (!HarvestSite.mineable(survey, pos, state)) return null;
            String item = state.is(Blocks.COAL_ORE) ? "COAL" : state.is(Blocks.IRON_ORE) ? "IRON" : "DIAMOND";
            if (job.preferred != null && !job.preferred.isBlank() && !job.preferred.equals(item)) return null;
            if (job.locked && job.item != null && !job.item.isBlank() && !job.item.equals(item)) return null;
            var vein = HarvestSite.oreFootprint(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (vein.stream().noneMatch(block -> block.x() == pos.getX() && block.y() == pos.getY() && block.z() == pos.getZ())) return null;
            if (!(pointed ? vein.stream().anyMatch(this::inArea) : area.contains(pos.getX(), pos.getZ()))) return null;
            for (Position block : vein) {
                if (foreignArmyAt(block.x(), block.z())) return null;
            }
            return new Source(pos, item, List.of(pos), state);
        }

        private boolean inArea(Position pos) { return area.contains(pos.x(), pos.z()); }

        private boolean open(BlockPos pos) {
            int x = pos.getX();
            int z = pos.getZ();
            if (!HarvestSite.inside(level, pos) || Math.abs((long) city.x - x) > HarvestSite.SEARCH_RADIUS
                    || Math.abs((long) city.z - z) > HarvestSite.SEARCH_RADIUS || foreignArmyAt(x, z)) return false;
            if (sim instanceof SandboxSim sandbox) return FieldDestinations.open(sandbox, job.owner, x, z);
            return sim.cities().stream().noneMatch(other -> other.polityId != job.owner && inTerritory(other, pos));
        }

        private boolean foreignArmyAt(int x, int z) {
            for (Army army : foreignArmies) {
                if (army.x == x && army.z == z) return true;
                FieldOrder order = army.fieldOrder;
                if (order != null && order.mode() == FieldOrder.Mode.GARRISON
                        && (order.state() == FieldOrder.State.OUTBOUND || order.state() == FieldOrder.State.GARRISONED)
                        && order.targetX() == x && order.targetZ() == z) return true;
            }
            return false;
        }

        private Set<BlockPos> pointedLogs() {
            if (pointedLogs != null) return pointedLogs;
            pointedLogs = new HashSet<>();
            int x = origin.getX();
            int z = origin.getZ();
            if (!SandboxParams.get().containsBlock(x, z)) return pointedLogs;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) return pointedLogs;
            BlockPos visible = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z);
            BlockState state = HarvestSite.state(level, visible);
            if (state != null && state.is(BlockTags.LOGS)) pointedLogs.add(visible);
            if (!naturalLeaf(state)) return pointedLogs;
            Set<BlockPos> seen = new HashSet<>();
            ArrayDeque<Leaf> pending = new ArrayDeque<>();
            seen.add(visible);
            pending.add(new Leaf(visible, 0));
            while (!pending.isEmpty()) {
                Leaf leaf = pending.removeFirst();
                for (Direction side : Direction.values()) {
                    BlockPos neighbor = leaf.pos().relative(side);
                    if (!seen.add(neighbor)) continue;
                    BlockState neighborState = HarvestSite.state(level, neighbor);
                    if (neighborState != null && neighborState.is(BlockTags.LOGS)) pointedLogs.add(neighbor);
                    else if (leaf.distance() + 1 < CROWN_REACH && naturalLeaf(neighborState)) {
                        pending.addLast(new Leaf(neighbor, leaf.distance() + 1));
                    }
                }
            }
            return pointedLogs;
        }
    }

    private static boolean naturalLeaf(BlockState state) {
        return state != null && state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT)
                && !state.getValue(LeavesBlock.PERSISTENT);
    }

    private static int midpoint(int min, int max) { return (int) Math.floorDiv((long) min + max, 2L); }

    private static boolean inTerritory(City city, BlockPos pos) {
        long radius = city.territoryRadius();
        long dx = (long) pos.getX() - city.x;
        long dz = (long) pos.getZ() - city.z;
        return dx * dx + dz * dz <= radius * radius;
    }

    private static double horizontalDistanceSquared(BlockPos left, BlockPos right) {
        double dx = (double) left.getX() - right.getX();
        double dz = (double) left.getZ() - right.getZ();
        return dx * dx + dz * dz;
    }
}
