package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;

import com.yumo233.worldbox.build.CityBuilder;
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
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** 只定位与移除真实资源。居民往返、入库和结算由工单处理。 */
public final class CivicHarvest {
    private static final int CROWN_REACH = 6;
    private static final int WOOD_SURVEY_DISTANCE = 2;
    static final int WOOD_SURVEY_MAX_WAIT = 400;
    static final int WOOD_SURVEY_RETRY_TICKS = 480;
    private static final TicketType<Integer> WOOD_SURVEY_TICKET = TicketType.create(
            "worldbox_civic_wood_survey", Integer::compare, WOOD_SURVEY_MAX_WAIT + 100);
    private static final WeakHashMap<City, WoodSurveyState> WOOD_SURVEYS = new WeakHashMap<>();
    private static final String WOOD_SURVEY_PENDING = "正在勘察附近林地，等区块就绪后重新查找。";
    private static final String WOOD_SURVEY_INCOMPLETE = "本轮林地勘察结束，部分区块加载超时，稍后复查。";
    private static final String NO_WAREHOUSE_SPACE = "剩余仓位不足，须先为这批物资腾出位置。";
    private enum StoneSource { LOOSE, EXPOSED, SHALLOW }

    private record Bounds(int minX, int minZ, int maxX, int maxZ) {
        boolean empty() { return minX > maxX || minZ > maxZ; }
    }

    private record Source(BlockPos surface, String item, List<BlockPos> blocks, BlockState state) {}
    private record Leaf(BlockPos pos, int distance) {}
    private record WoodSurveyState(int owner, Bounds bounds, WoodSurvey survey) {}

    /** 每轮按距离遍历一次。就绪的格子已经随当次定位检查过。 */
    static final class WoodSurvey {
        private final List<ChunkPos> cells;
        private int next;
        private ChunkPos pending;
        private long deadline;
        private boolean timedOut;

        WoodSurvey(List<ChunkPos> cells) {
            this.cells = cells;
        }

        ChunkPos advance(long now, Predicate<ChunkPos> ready) {
            if (coolingDown(now)) return null;
            if (pending != null) {
                if (!ready.test(pending)) {
                    if (now < deadline) return pending;
                    timedOut = true;
                }
                pending = null;
            } else if (next == cells.size()) {
                next = 0;
                timedOut = false;
            }
            while (next < cells.size()) {
                ChunkPos center = cells.get(next++);
                if (ready.test(center)) continue;
                pending = center;
                deadline = now + WOOD_SURVEY_MAX_WAIT;
                return pending;
            }
            deadline = now + WOOD_SURVEY_RETRY_TICKS;
            return null;
        }

        boolean coolingDown(long now) {
            return pending == null && next == cells.size() && now < deadline;
        }
    }

    private CivicHarvest() {}

    public record Target(int x, int y, int z, String item) {}

    /** 使用临时工单查实物和落脚处，无须登记工单或改变现场。 */
    public static Target inspect(ServerLevel level, SimControl sim, City city, CivicJob.Kind kind, CivicArea area) {
        if (!CivicWork.validCity(sim, city)) return null;
        var probe = new CivicJob();
        probe.id = -1;
        probe.cityId = city.id;
        probe.owner = city.polityId;
        probe.kind = kind;
        probe.area = area == null ? CivicArea.near(city) : area;
        if (kind == CivicJob.Kind.FARM) {
            probe.preferred = com.yumo233.worldbox.sim.CivicStrategy.Action.HARVEST.name();
            if (CivicRecovery.availableForHarvest(sim, city, probe, "GRAIN") < FarmProduction.GRAIN_PER_CROP) return null;
        }
        boolean found = kind == CivicJob.Kind.FARM ? CivicFarms.locate(level, sim, city, probe)
                : locate(level, sim, city, probe);
        return found ? new Target(probe.x, probe.y, probe.z, kind == CivicJob.Kind.FARM ? "GRAIN" : probe.item) : null;
    }

    static boolean locate(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (!validRequest(level, sim, city, job)) return false;
        var search = new Search(level, sim, city, job);
        job.reason = "";
        var candidates = search.candidates(false);
        if (select(search, candidates, StoneSource.LOOSE)
                || search.canUseExposedRock() && select(search, candidates, StoneSource.EXPOSED)
                || search.canUseShallowRock() && select(search, search.candidates(true), StoneSource.SHALLOW)) {
            return true;
        }
        if (job.reason.isEmpty()) search.surveyWood();
        if (job.reason.isEmpty()) {
            job.reason = job.locked ? "原采集点已无可取资源，或落脚处、占用及采集权限有变。"
                    : "指定范围内暂未确认有符合要求、可站立且无争夺的采集点。";
        }
        return false;
    }

    static boolean awaitingWoodSurvey(CivicJob job) {
        return WOOD_SURVEY_PENDING.equals(job.reason);
    }

    static boolean woodSurveyCoolingDown(ServerLevel level, City city) {
        var state = WOOD_SURVEYS.get(city);
        return state != null && state.owner() == city.polityId
                && state.bounds().equals(bounds(city, CivicArea.near(city), 0))
                && state.survey().coolingDown(level.getServer().getTickCount());
    }

    private static boolean select(Search search, List<BlockPos> candidates, StoneSource stoneSource) {
        var level = search.level;
        var job = search.job;
        for (BlockPos pos : candidates) {
            Source source = search.source(pos, stoneSource);
            if (source == null) continue;
            BlockPos foot = HarvestSite.approach(level, source.surface(), search.origin,
                    feet -> search.open(feet) && (stoneSource != StoneSource.SHALLOW || search.shallowFoot(feet)));
            if (foot == null) continue;
            if (!search.hasWarehouseSpace(source)) continue;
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
        Source source = search.source(site, search.canUseExposedRock() ? StoneSource.EXPOSED : StoneSource.LOOSE);
        if (source == null && search.canUseShallowRock()) source = search.source(site, StoneSource.SHALLOW);
        if (source == null || !source.item().equals(job.item) || !validFoot(search, site, source.surface(), foot)
                || !search.open(foot) || !HarvestSite.standable(level, foot)) {
            job.reason = "采集点、资源类型、落脚处或采集权限有变。";
            return 0;
        }
        if (!search.hasWarehouseSpace(source)) return 0;
        var cut = new java.util.ArrayList<BlockPos>();
        int removed = switch (job.kind) {
            case WOOD -> HarvestSite.removeLogs(level, source.blocks(), cut::add);
            case ORE -> HarvestSite.removeOre(level, site, source.state());
            case STONE -> site.equals(source.surface()) ? HarvestSite.removeLooseRock(level, site)
                    : HarvestSite.removeShallowRock(level, site, source.state());
            default -> 0;
        };
        if (removed > 0) job.sourceBlocks = (job.kind == CivicJob.Kind.WOOD ? cut : source.blocks())
                .stream().mapToLong(BlockPos::asLong).toArray();
        job.reason = removed > 0 ? "" : "现场未能移除可用资源。";
        return removed;
    }

    private static boolean validFoot(Search search, BlockPos site, BlockPos surface, BlockPos foot) {
        long horizontal = Math.abs((long) foot.getX() - surface.getX()) + Math.abs((long) foot.getZ() - surface.getZ());
        long height = (long) foot.getY() - surface.getY();
        return horizontal == 1 && height >= 0 && height <= 1 && (site.equals(surface) || search.shallowFoot(foot));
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
        private final HashMap<String, Integer> warehouseRoom = new HashMap<>();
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

        private boolean hasWarehouseSpace(Source source) {
            int free = warehouseRoom.computeIfAbsent(source.item(),
                    item -> CivicRecovery.availableForHarvest(sim, city, job, item));
            if (free >= source.blocks().size()) return true;
            job.reason = NO_WAREHOUSE_SPACE;
            return false;
        }

        private int cityY() {
            var chunk = level.getChunkSource().getChunkNow(city.x >> 4, city.z >> 4);
            return chunk == null ? SandboxParams.SEA_LEVEL
                    : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, city.x & 15, city.z & 15) + 1;
        }

        private List<BlockPos> candidates(boolean shallow) {
            if (job.locked) return List.of(new BlockPos(job.x, job.y, job.z));
            int extra = pointed && job.kind == CivicJob.Kind.WOOD ? HarvestSite.MAX_TREE_WIDTH + CROWN_REACH : 0;
            Bounds bounds = bounds(city, area, extra);
            if (bounds.empty()) return List.of();
            List<BlockPos> candidates = switch (job.kind) {
                case WOOD -> HarvestSite.loadedTreeRoots(survey, bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ());
                case ORE -> oreCandidates(bounds);
                case STONE -> stoneCandidates(bounds, shallow);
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

        private void surveyWood() {
            if (job.kind != CivicJob.Kind.WOOD || !job.automatic || job.locked || !"NEAR".equals(area.source())) return;
            var town = sim.civic().town(city.id);
            if (town == null || town.owner != city.polityId || town.stopWood) return;
            Bounds bounds = bounds(city, area, 0);
            if (bounds.empty()) return;
            var chunks = level.getChunkSource();
            var state = WOOD_SURVEYS.get(city);
            if (state == null || state.owner() != job.owner || !state.bounds().equals(bounds)) {
                if (state != null && state.survey().pending != null) {
                    chunks.removeRegionTicket(WOOD_SURVEY_TICKET, state.survey().pending, WOOD_SURVEY_DISTANCE, city.id);
                }
                state = new WoodSurveyState(job.owner, bounds, new WoodSurvey(surveyCells(bounds, origin)));
                WOOD_SURVEYS.put(city, state);
            }
            WoodSurvey survey = state.survey();
            ChunkPos previous = survey.pending;
            ChunkPos pending = survey.advance(level.getServer().getTickCount(), center -> surveyChunksReady(level, center));
            if (!Objects.equals(previous, pending)) {
                if (previous != null) chunks.removeRegionTicket(WOOD_SURVEY_TICKET, previous, WOOD_SURVEY_DISTANCE, city.id);
                // 服务器区块管理器沿此票据异步推进到 FULL，覆盖勘察格及核验用的外圈。
                if (pending != null) chunks.addRegionTicket(WOOD_SURVEY_TICKET, pending, WOOD_SURVEY_DISTANCE, city.id);
            }
            if (pending != null) job.reason = WOOD_SURVEY_PENDING;
            else if (survey.timedOut) job.reason = WOOD_SURVEY_INCOMPLETE;
        }

        private List<BlockPos> oreCandidates(Bounds bounds) {
            var candidates = new ArrayList<BlockPos>();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    var vein = HarvestSite.oreFootprint(level, cx, cz);
                    for (Position pos : vein) {
                        if (inArea(pos)) candidates.add(new BlockPos(pos.x(), pos.y(), pos.z()));
                    }
                }
            }
            return candidates;
        }

        private List<BlockPos> stoneCandidates(Bounds bounds, boolean shallow) {
            var candidates = new ArrayList<BlockPos>();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    if (level.getChunkSource().getChunkNow(cx, cz) == null) continue;
                    for (int x = Math.max(bounds.minX(), cx << 4); x <= Math.min(bounds.maxX(), (cx << 4) + 15); x++) {
                        for (int z = Math.max(bounds.minZ(), cz << 4); z <= Math.min(bounds.maxZ(), (cz << 4) + 15); z++) {
                            if (!area.contains(x, z)) continue;
                            BlockPos surface = new BlockPos(x, survey.naturalTop(x, z), z);
                            BlockPos pos = shallow ? HarvestSite.shallowRock(survey, surface) : surface;
                            if (pos != null && HarvestSite.stone(HarvestSite.state(level, pos))) candidates.add(pos);
                        }
                    }
                }
            }
            return candidates;
        }

        private Source source(BlockPos pos, StoneSource stoneSource) {
            if (!open(pos) || !survey.unclaimed(pos)) return null;
            if (job.kind == CivicJob.Kind.WOOD) {
                List<BlockPos> logs = HarvestSite.tree(survey, pos);
                if (logs.isEmpty() || logs.stream().anyMatch(log -> !open(log))) return null;
                boolean matches = pointed ? logs.stream().anyMatch(pointedLogs()::contains)
                        : logs.stream().allMatch(log -> area.contains(log.getX(), log.getZ()));
                return matches ? new Source(pos, "WOOD", logs, null) : null;
            }
            if (job.kind == CivicJob.Kind.STONE) {
                if (stoneSource == StoneSource.SHALLOW) {
                    BlockPos surface = new BlockPos(pos.getX(), survey.naturalTop(pos.getX(), pos.getZ()), pos.getZ());
                    return area.contains(pos.getX(), pos.getZ()) && pos.equals(HarvestSite.shallowRock(survey, surface))
                            && HarvestSite.safeShallowRock(survey, pos, surface, this::open)
                            ? new Source(surface, "STONE", List.of(pos), HarvestSite.state(level, pos)) : null;
                }
                boolean loose = HarvestSite.looseRock(survey, pos);
                return area.contains(pos.getX(), pos.getZ())
                        && (loose || stoneSource == StoneSource.EXPOSED && exposedStone(pos))
                        && (loose && !job.automatic || safeStoneArea(pos))
                        ? new Source(pos, "STONE", List.of(pos), null) : null;
            }
            if (!area.contains(pos.getX(), pos.getZ())) return null;
            BlockState state = HarvestSite.state(level, pos);
            if (!HarvestSite.mineable(survey, pos, state)) return null;
            String item = state.is(Blocks.COAL_ORE) ? "COAL" : state.is(Blocks.IRON_ORE) ? "IRON" : "DIAMOND";
            if (job.preferred != null && !job.preferred.isBlank() && !job.preferred.equals(item)) return null;
            if (job.locked && job.item != null && !job.item.isBlank() && !job.item.equals(item)) return null;
            var vein = HarvestSite.oreFootprint(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (vein.stream().noneMatch(block -> block.x() == pos.getX() && block.y() == pos.getY() && block.z() == pos.getZ())) return null;
            for (Position block : vein) {
                if (foreignArmyAt(block.x(), block.z())) return null;
            }
            return new Source(pos, item, List.of(pos), state);
        }

        private boolean canUseExposedRock() {
            return job.kind == CivicJob.Kind.STONE && (!job.automatic || "NEAR".equals(area.source()));
        }

        private boolean canUseShallowRock() {
            return canUseExposedRock() && "NEAR".equals(area.source()) && sim.usesPhysicalFood();
        }

        private boolean shallowFoot(BlockPos feet) {
            return survey.naturalSurface(feet.below()) && survey.unclaimed(feet)
                    && survey.unclaimed(feet.below()) && survey.unclaimed(feet.above());
        }

        /** 只削下一格天然露头，保留其下的实心岩层供通行。 */
        private boolean exposedStone(BlockPos pos) {
            var above = HarvestSite.state(level, pos.above());
            return survey.naturalSurface(pos) && above != null && above.isAir()
                    && HarvestSite.stone(HarvestSite.state(level, pos))
                    && HarvestSite.stone(HarvestSite.state(level, pos.below()))
                    && survey.safeToChange(pos);
        }

        private boolean safeStoneArea(BlockPos pos) {
            var ownPlan = CityBuilder.planOf(level.getServer(), city.id);
            for (BlockPos neighbor : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
                var state = HarvestSite.state(level, neighbor);
                if (state == null || !state.getFluidState().isEmpty() || !survey.unclaimed(neighbor)
                        || ownPlan != null && ownPlan.at(neighbor.getX(), neighbor.getY(), neighbor.getZ()) != null) {
                    return false;
                }
            }
            return true;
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

    /** 每个勘察点覆盖 3×3 个区块，外侧再留一圈供树冠和相邻落脚点核验。 */
    private static List<ChunkPos> surveyCells(Bounds bounds, BlockPos origin) {
        var cells = new ArrayList<ChunkPos>();
        int maxX = bounds.maxX() >> 4;
        int maxZ = bounds.maxZ() >> 4;
        for (int x = bounds.minX() >> 4; x <= maxX; x += 3) {
            for (int z = bounds.minZ() >> 4; z <= maxZ; z += 3) {
                cells.add(new ChunkPos(Math.min(maxX, x + 1), Math.min(maxZ, z + 1)));
            }
        }
        cells.sort(Comparator.comparingLong(cell -> {
            long dx = (cell.x * 16L + 8) - origin.getX();
            long dz = (cell.z * 16L + 8) - origin.getZ();
            return dx * dx + dz * dz;
        }));
        return cells;
    }

    private static Bounds bounds(City city, CivicArea area, int extra) {
        int radius = HarvestSite.SEARCH_RADIUS;
        int edge = SandboxParams.get().size() - 2;
        return new Bounds(
                (int) Math.max(Math.max(1, city.x - radius), (long) area.x0() - extra),
                (int) Math.max(Math.max(1, city.z - radius), (long) area.z0() - extra),
                (int) Math.min(Math.min(edge, city.x + radius), (long) area.x1() + extra),
                (int) Math.min(Math.min(edge, city.z + radius), (long) area.z1() + extra));
    }

    private static boolean surveyChunksReady(ServerLevel level, ChunkPos center) {
        var chunks = level.getChunkSource();
        for (int x = center.x - WOOD_SURVEY_DISTANCE; x <= center.x + WOOD_SURVEY_DISTANCE; x++) {
            for (int z = center.z - WOOD_SURVEY_DISTANCE; z <= center.z + WOOD_SURVEY_DISTANCE; z++) {
                if (chunks.getChunkNow(x, z) == null) return false;
            }
        }
        return true;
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
