package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SurfaceOre;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicSites.Mine;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Candidate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.NodeEvaluator;

/** 只勘察指定露头和附近脚位。施工计划由调用方在确认后登记。 */
public final class MineSurvey {
    private static final int SHED_HALF = 2;
    private static final int SHED_HEIGHT = 5;
    private static final int SHED_SEARCH = 14;
    private static final int NEARBY_RESULTS = 3;
    private static final int NEARBY_CHECKS = 24;
    private static final int LOAD_REQUESTS = 3;
    private static final Direction[] OPENINGS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    public record Site(boolean ok, String message, int x, int z, int baseX, int baseY, int baseZ, int turn) {}

    private record Vein(Candidate candidate) {
        boolean contains(int x, int z) {
            return candidate.blocks().stream().anyMatch(pos -> pos.x() == x && pos.z() == z);
        }
    }

    private record Walk(BlockPos approach, Set<Long> corridor) {}

    private MineSurvey() {}

    /** building 为 true 时同时核实施工用地，成功时 x/z 总是调用方所点的露头。 */
    public static Site inspect(ServerLevel level, SimControl sim, City city, int x, int z, boolean building) {
        SandboxBoardTerrain terrain = terrain(level);
        String invalid = invalid(sim, city, terrain);
        if (invalid != null) return failure(x, z, invalid);
        if (x < 0 || z < 0 || x >= terrain.size() || z >= terrain.size()
                || !HarvestSite.inside(level, new BlockPos(x, terrain.topSolidAt(x, z), z))) {
            return failure(x, z, "指定点在可用棋盘之外，请重选棋盘内的露头。");
        }
        if (!inRange(city, x, z)) return failure(x, z, "指定点超出" + city.name + "居民的往返范围。");
        if (sim.foreignProtected(city.polityId, x, z)) return failure(x, z, "指定点在别国保护范围内。");
        var survey = new Survey(level, sim, city, terrain);
        var chunk = new ChunkPos(x >> 4, z >> 4);
        if (!survey.loaded(chunk)) {
            survey.requestMissing();
            return failure(x, z, "指定矿点的区块尚未加载，已申请加载，请稍后重试原坐标。");
        }
        return survey.inspect(vein(level, terrain, chunk), x, z, building, true);
    }

    /** 只能说明指定格的地表读数，不代表可采、可达或能在这里施工。 */
    public static String surfaceReport(ServerLevel level, int x, int z) {
        var terrain = terrain(level);
        if (terrain == null || x < 0 || z < 0 || x >= terrain.size() || z >= terrain.size()) return "";
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return "该格区块未加载，尚未核实地表矿种。";
        var ore = SurfaceOre.at(chunk, x, SurfaceOre.topY(chunk, x, z), z, new BlockPos.MutableBlockPos());
        if (ore == null) return "这格地表没看到露出的矿石。";
        return switch (ore) {
            case COAL -> "这格地表有煤矿石。";
            case IRON -> "这格地表有铁矿石。";
            case DIAMOND -> "这格地表有钻石矿石。";
            default -> "这格地表有矿石，当前矿场不支持这一矿种。";
        };
    }

    public static String nearby(ServerLevel level, SimControl sim, City city) {
        SandboxBoardTerrain terrain = terrain(level);
        String invalid = invalid(sim, city, terrain);
        if (invalid != null) return invalid;
        var survey = new Survey(level, sim, city, terrain);
        var chunks = new ArrayList<ChunkPos>();
        int radius = HarvestSite.SEARCH_RADIUS;
        for (int cx = Math.max(0, city.x - radius) >> 4;
                cx <= Math.min(terrain.size() - 1, city.x + radius) >> 4; cx++) {
            for (int cz = Math.max(0, city.z - radius) >> 4;
                    cz <= Math.min(terrain.size() - 1, city.z + radius) >> 4; cz++) {
                chunks.add(new ChunkPos(cx, cz));
            }
        }
        chunks.sort(Comparator.comparingLong((ChunkPos pos) -> distance(city.x, city.z, pos.getMiddleBlockX(), pos.getMiddleBlockZ()))
                .thenComparingInt(pos -> pos.x).thenComparingInt(pos -> pos.z));
        var found = new ArrayList<String>();
        int checked = 0;
        for (ChunkPos chunk : chunks) {
            if (found.size() >= NEARBY_RESULTS || checked >= NEARBY_CHECKS) break;
            if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
                if (SandboxSurfaceOres.candidateInChunk(terrain, chunk.x, chunk.z).isPresent()) survey.loaded(chunk);
                continue;
            }
            Vein vein = vein(level, terrain, chunk);
            if (vein == null || survey.registered(vein) != null || survey.contested(vein)) continue;
            var cells = vein.candidate().blocks().stream().filter(pos -> inRange(city, pos.x(), pos.z()))
                    .sorted(Comparator.comparingLong(pos -> distance(city.x, city.z, pos.x(), pos.z()))).toList();
            for (var pos : cells) {
                if (checked >= NEARBY_CHECKS) break;
                checked++;
                Site site = survey.inspect(vein, pos.x(), pos.z(), false, false);
                if (!site.ok()) continue;
                found.add(oreName(vein.candidate()) + "（" + site.x() + "，" + site.z() + "）");
                break;
            }
        }
        if (!found.isEmpty()) {
            return city.name + "附近已核实可步行抵达的露头有" + String.join("、", found)
                    + "。要建矿场，可以点选其中一个露头，再核实旁边的施工用地。";
        }
        if (survey.requestMissing()) return "附近的候选矿区或沿途区块尚未加载，已申请加载，请稍后再勘察。";
        return "这次勘察在" + city.name + "附近未找到可步行抵达、可用的天然露头。";
    }

    private static SandboxBoardTerrain terrain(ServerLevel level) {
        if (level != null && SandboxDimension.isSandbox(level)
                && level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator) {
            return generator.boardTerrain();
        }
        return null;
    }

    private static String invalid(SimControl sim, City city, SandboxBoardTerrain terrain) {
        if (terrain == null || sim == null) return "这里没有可勘察的沙盘矿区。";
        if (city == null || sim.city(city.id) != city) return "请先选择本局的出发城。";
        if (sim.ending() != null) return "本局已经结束。";
        if (sim.relocating(city.id)) return city.name + "正在搬迁，暂时无法从原址派人去矿区。";
        return null;
    }

    private static Vein vein(ServerLevel level, SandboxBoardTerrain terrain, ChunkPos chunk) {
        return NaturalOreRegrowth.veinInLoadedChunk(level, chunk.x, chunk.z)
                .map(vein -> new Candidate(vein.ore(), vein.blocks()))
                .or(() -> SandboxSurfaceOres.candidateInChunk(terrain, chunk.x, chunk.z))
                .map(Vein::new).orElse(null);
    }

    private static boolean inRange(City city, int x, int z) {
        return Math.abs((long) x - city.x) <= HarvestSite.SEARCH_RADIUS
                && Math.abs((long) z - city.z) <= HarvestSite.SEARCH_RADIUS;
    }

    private static long distance(int x, int z, int otherX, int otherZ) {
        long dx = (long) x - otherX;
        long dz = (long) z - otherZ;
        return dx * dx + dz * dz;
    }

    private static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static Site failure(int x, int z, String message) {
        return new Site(false, message, x, z, 0, 0, 0, 0);
    }

    private static String oreName(Candidate candidate) {
        return switch (candidate.ore()) {
            case COAL -> "煤矿";
            case IRON -> "铁矿";
            case DIAMOND -> "钻石矿";
        };
    }

    private static Block oreBlock(Candidate candidate) {
        return switch (candidate.ore()) {
            case COAL -> Blocks.COAL_ORE;
            case IRON -> Blocks.IRON_ORE;
            case DIAMOND -> Blocks.DIAMOND_ORE;
        };
    }

    private static boolean contests(Army army, Vein vein) {
        if (army.strength <= 0) return false;
        if (vein.contains(army.x, army.z)) return true;
        FieldOrder order = army.fieldOrder;
        return order != null && order.mode() == FieldOrder.Mode.GARRISON
                && (order.state() == FieldOrder.State.OUTBOUND || order.state() == FieldOrder.State.GARRISONED)
                && vein.contains(order.targetX(), order.targetZ());
    }

    private static final class Survey {
        private final ServerLevel level;
        private final SimControl sim;
        private final City city;
        private final SandboxBoardTerrain terrain;
        private final HarvestSite.Survey harvest;
        private final CityLayout.Plan ownPlan;
        private final Set<ChunkPos> missing = new LinkedHashSet<>();
        private final Map<BlockPos, Boolean> walking = new HashMap<>();

        Survey(ServerLevel level, SimControl sim, City city, SandboxBoardTerrain terrain) {
            this.level = level;
            this.sim = sim;
            this.city = city;
            this.terrain = terrain;
            harvest = new HarvestSite.Survey(level, city, sim);
            ownPlan = CityBuilder.planOf(level.getServer(), city.id);
        }

        private Mine registered(Vein vein) {
            return sim.civic().sites.mines().stream().filter(mine -> vein.contains(mine.x, mine.z))
                    .findFirst().orElse(null);
        }

        private boolean contested(Vein vein) {
            return sim.armies().stream().anyMatch(army -> army.polityId != city.polityId && MineSurvey.contests(army, vein));
        }

        private Site inspect(Vein vein, int x, int z, boolean building, boolean requestLoads) {
            if (vein == null || !vein.contains(x, z)) {
                return failure(x, z, "指定坐标不在天然地表矿脉上，请点选露出的矿石格。");
            }
            if (vein.candidate().blocks().stream().anyMatch(pos -> sim.foreignProtected(city.polityId, pos.x(), pos.z()))) {
                return failure(x, z, "这簇矿脉伸入别国保护范围，当前无法使用。");
            }
            if (contested(vein)) return failure(x, z, "别国队伍已在矿脉上，或正前往该矿脉驻守。");
            var existing = registered(vein);
            if (existing != null && (building || existing.owner != city.polityId)) {
                return failure(x, z, "同一簇矿脉已有矿场 #" + existing.id + " 的记录（"
                        + existing.x + "，" + existing.z + "）。");
            }
            var selected = vein.candidate().blocks().stream().filter(pos -> pos.x() == x && pos.z() == z).findFirst().orElseThrow();
            var ore = new BlockPos(x, selected.y(), z);
            if (!harvest.unclaimed(ore) || !harvest.unclaimed(ore.above()) || !harvest.unclaimed(ore.above(2))
                    || planned(ore, 2)) {
                return failure(x, z, "指定露头受保护，或已被其他工作和城市布局占用。");
            }
            var actual = HarvestSite.state(level, ore);
            var above = HarvestSite.state(level, ore.above());
            if (above == null || !above.isAir()) return failure(x, z, "指定矿位被方块或液体覆盖，现场没有露头。");
            if (actual == null || !actual.is(oreBlock(vein.candidate()))) {
                return failure(x, z, "指定格当前没有露出的" + oreName(vein.candidate()) + "矿石，可能已采空或被替换。");
            }
            Walk walk = routeToCity(ore);
            if (walk == null) {
                if (requestLoads && requestMissing()) {
                    return failure(x, z, "矿点附近或沿途区块尚未加载，已申请加载，请稍后重试原坐标。");
                }
                return failure(x, z, "已确认露头，当前未找到从" + city.name + "通往露头的可步行陆路。");
            }
            String confirmed = "已核实" + oreName(vein.candidate()) + "露头（" + x + "，" + z + "）";
            if (!building) return new Site(true, confirmed + "，居民可步行抵达。", x, z, 0, 0, 0, 0);
            Site shed = shed(vein, ore, walk, confirmed);
            if (shed != null) return shed;
            if (requestLoads && requestMissing()) {
                return failure(x, z, "矿点旁可能施工的区块尚未加载，已申请加载，请稍后重试原坐标。");
            }
            return failure(x, z, "指定露头可达，旁边缺少避开矿面、通道和城内布局的 5×5 安全可达平地。");
        }

        private Walk routeToCity(BlockPos ore) {
            if (!loaded(new ChunkPos(city.x >> 4, city.z >> 4))) return null;
            var center = new BlockPos(city.x, terrain.topSolidAt(city.x, city.z) + 1, city.z);
            for (Direction side : OPENINGS) {
                for (int dy = 0; dy <= 1; dy++) {
                    BlockPos approach = ore.relative(side).above(dy);
                    if (!walkable(approach)) continue;
                    if (atDepot(approach)) return corridor(approach, List.of());
                    Deque<BlockPos> path = CivicRemoteRoute.findPath(approach, center, this::walkable, this::headClear, this::atDepot);
                    if (!path.isEmpty()) return corridor(approach, path);
                }
            }
            return null;
        }

        private boolean atDepot(BlockPos feet) {
            if (Math.abs(feet.getX() - city.x) > 4 || Math.abs(feet.getZ() - city.z) > 4) return false;
            var platform = ownPlan == null ? null : ownPlan.platform();
            int ground = terrain.topSolidAt(feet.getX(), feet.getZ());
            if (ownPlan == null) {
                var chunk = level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
                if (chunk != null) ground = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, feet.getX() & 15, feet.getZ() & 15);
            } else if (platform != null) {
                int[][] delta = platform.columnDelta();
                int dx = feet.getX() - city.x + delta.length / 2;
                int dz = feet.getZ() - city.z + delta.length / 2;
                if (dz >= 0 && dz < delta.length && dx >= 0 && dx < delta[dz].length) ground += delta[dz][dx];
            }
            return Math.abs(feet.getY() - ground - 1) <= 2;
        }

        private Walk corridor(BlockPos approach, Iterable<BlockPos> path) {
            var columns = new HashSet<Long>();
            columns.add(column(approach.getX(), approach.getZ()));
            for (BlockPos step : path) columns.add(column(step.getX(), step.getZ()));
            return new Walk(approach, columns);
        }

        private boolean walkable(BlockPos feet) {
            return walking.computeIfAbsent(feet, this::checkFooting);
        }

        private boolean checkFooting(BlockPos feet) {
            if (!inRange(city, feet.getX(), feet.getZ()) || !HarvestSite.inside(level, feet)
                    || sim.foreignProtected(city.polityId, feet.getX(), feet.getZ()) || !loaded(new ChunkPos(feet))) {
                return false;
            }
            if (!(HarvestSite.standable(level, feet) || ResidentWorksites.standable(level, feet))) return false;
            return !NodeEvaluator.isBurningBlock(HarvestSite.state(level, feet))
                    && !NodeEvaluator.isBurningBlock(HarvestSite.state(level, feet.below()));
        }

        private boolean headClear(BlockPos feet) {
            BlockState head = HarvestSite.state(level, feet.above());
            return head != null && head.isAir();
        }

        private Site shed(Vein vein, BlockPos ore, Walk walk, String confirmed) {
            var centers = new ArrayList<BlockPos>();
            for (int dx = -SHED_SEARCH; dx <= SHED_SEARCH; dx++) {
                for (int dz = -SHED_SEARCH; dz <= SHED_SEARCH; dz++) {
                    if (dx * dx + dz * dz > SHED_SEARCH * SHED_SEARCH) continue;
                    BlockPos center = ore.offset(dx, 0, dz);
                    if (vein.candidate().blocks().stream().anyMatch(cell -> besideShed(center, cell.x(), cell.z()))) continue;
                    centers.add(center);
                }
            }
            centers.sort(Comparator.<BlockPos>comparingDouble(ore::distSqr)
                    .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
            for (BlockPos center : centers) {
                if (!inRange(city, center.getX(), center.getZ()) || !HarvestSite.inside(level, center)
                        || sim.foreignProtected(city.polityId, center.getX(), center.getZ())) continue;
                var chunk = level.getChunkSource().getChunkNow(center.getX() >> 4, center.getZ() >> 4);
                if (chunk == null) {
                    loaded(new ChunkPos(center));
                    continue;
                }
                int y = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, center.getX() & 15, center.getZ() & 15);
                if (Math.abs(y - ore.getY()) > 4) continue;
                var base = new BlockPos(center.getX(), y, center.getZ());
                if (!clearFootprint(base, walk)) continue;
                int turn = entrance(base, walk);
                if (turn < 0 || !writeArea(base)) continue;
                return new Site(true, confirmed + "，工棚可建在（" + base.getX() + "，" + base.getZ() + "）。",
                        ore.getX(), ore.getZ(), base.getX(), base.getY(), base.getZ(), turn);
            }
            return null;
        }

        private boolean clearFootprint(BlockPos base, Walk walk) {
            for (BlockPos ground : BlockPos.betweenClosed(base.offset(-SHED_HALF, 0, -SHED_HALF),
                    base.offset(SHED_HALF, 0, SHED_HALF))) {
                int x = ground.getX();
                int z = ground.getZ();
                if (!HarvestSite.inside(level, ground) || !HarvestSite.inside(level, ground.above(SHED_HEIGHT))
                        || !inRange(city, x, z) || sim.foreignProtected(city.polityId, x, z)
                        || walk.corridor().contains(column(x, z)) || planned(ground, SHED_HEIGHT)
                        || sim.civic().sites.mines().stream().anyMatch(mine ->
                                Math.abs(mine.baseX - x) <= SHED_HALF + 1 && Math.abs(mine.baseZ - z) <= SHED_HALF + 1)
                        || !loaded(new ChunkPos(ground))) return false;
                var support = HarvestSite.state(level, ground);
                if (!dryGround(support) || !support.isFaceSturdy(level, ground, Direction.UP)) return false;
                for (int dy = 0; dy <= SHED_HEIGHT; dy++) {
                    BlockPos at = ground.above(dy);
                    if (!harvest.unclaimed(at)) return false;
                    if (dy > 0) {
                        BlockState state = HarvestSite.state(level, at);
                        if (state == null || !state.getFluidState().isEmpty()
                                || !(state.isAir() || state.canBeReplaced()) || NodeEvaluator.isBurningBlock(state)) return false;
                    }
                }
            }
            return true;
        }

        private boolean dryGround(BlockState state) {
            return state != null && state.getFluidState().isEmpty() && (HarvestSite.stone(state)
                    || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                    || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL) || state.is(Blocks.SANDSTONE)
                    || state.is(Blocks.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.SNOW_BLOCK));
        }

        private boolean planned(BlockPos pos, int height) {
            if (planned(ownPlan, pos, height)) return true;
            return harvest.foreignPlans.stream().anyMatch(plan -> planned(plan, pos, height));
        }

        private boolean planned(CityLayout.Plan plan, BlockPos pos, int height) {
            if (plan == null) return false;
            int x = pos.getX();
            int z = pos.getZ();
            for (int dy = -1; dy <= height; dy++) {
                if (plan.at(x, pos.getY() + dy, z) != null) return true;
            }
            if (plan.annexes().stream().anyMatch(annex -> x >= annex.minX() && x <= annex.maxX()
                    && z >= annex.minZ() && z <= annex.maxZ())
                    || plan.farmSlots().stream().anyMatch(farm -> x >= farm.minX() && x <= farm.maxX()
                            && z >= farm.minZ() && z <= farm.maxZ())) return true;
            var layout = plan.cityPlan();
            return layout != null && (layout.roads().stream().anyMatch(road -> road.x() == x && road.z() == z)
                    || layout.lots().stream().anyMatch(lot -> x >= lot.minX() && x < lot.minX() + lot.width()
                            && z >= lot.minZ() && z < lot.minZ() + lot.depth()));
        }

        private int entrance(BlockPos base, Walk walk) {
            var turns = new ArrayList<>(List.of(0, 1, 2, 3));
            turns.sort(Comparator.comparingDouble(turn -> entrance(base, turn).distSqr(walk.approach())));
            for (int turn : turns) {
                var entrance = entrance(base, turn);
                if (!walkable(entrance)) continue;
                if (walk.approach().equals(entrance) || !CivicRemoteRoute.findPath(walk.approach(), entrance,
                        pos -> !insideShed(base, pos) && walkable(pos), this::headClear).isEmpty()) return turn;
            }
            return -1;
        }

        private BlockPos entrance(BlockPos base, int turn) {
            return base.relative(OPENINGS[turn], SHED_HALF + 1).above();
        }

        private boolean insideShed(BlockPos base, BlockPos pos) {
            return Math.abs(base.getX() - pos.getX()) <= SHED_HALF && Math.abs(base.getZ() - pos.getZ()) <= SHED_HALF;
        }

        private boolean besideShed(BlockPos base, int x, int z) {
            return Math.abs(base.getX() - x) <= SHED_HALF + 1 && Math.abs(base.getZ() - z) <= SHED_HALF + 1;
        }

        private boolean writeArea(BlockPos base) {
            boolean ready = true;
            for (int x = (base.getX() - SHED_HALF) >> 4; x <= (base.getX() + SHED_HALF) >> 4; x++) {
                for (int z = (base.getZ() - SHED_HALF) >> 4; z <= (base.getZ() + SHED_HALF) >> 4; z++) {
                    ready &= loaded(new ChunkPos(x, z));
                    for (Direction side : OPENINGS) ready &= loaded(new ChunkPos(x + side.getStepX(), z + side.getStepZ()));
                }
            }
            return ready;
        }

        private boolean loaded(ChunkPos pos) {
            if (level.getChunkSource().getChunkNow(pos.x, pos.z) != null) return true;
            missing.add(pos);
            return false;
        }

        private boolean requestMissing() {
            missing.stream().limit(LOAD_REQUESTS).forEach(chunk -> CityBuilder.ensureWriteArea(level, chunk.x, chunk.z));
            return !missing.isEmpty();
        }
    }
}
