package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.IntercityTraffic;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Cell;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Demand;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Depot;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Link;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 同国粮运有需求才勘测、铺路。勘测和施工都只走已加载的沙盘地块。 */
public final class IntercityWorks {
    private static final Logger LOGGER = LoggerFactory.getLogger(IntercityWorks.class);
    private static final int SURVEY_INTERVAL = 100;
    private static final int SURVEY_NODES_PER_TICK = 40;
    private static final int BUILD_STEPS_PER_TICK = 4;
    private static final int MAX_SURVEY_NODES = 4096;
    private static final int MAX_ROAD_LENGTH = 257;
    private static final int MAX_ROADS = 128;
    private static final int PLAYER_BUFFER = 3;
    private static final BlockState ROAD = Blocks.POLISHED_ANDESITE.defaultBlockState();
    private static final BlockState BRIDGE = Blocks.OAK_SLAB.defaultBlockState()
            .setValue(SlabBlock.TYPE, SlabType.TOP).setValue(SlabBlock.WATERLOGGED, true);
    private static final Map<MinecraftServer, Works> SERVERS = new WeakHashMap<>();

    private IntercityWorks() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        SandboxSim sim = SimHost.peek(server);
        if (level == null || sim == null || !sim.usesPhysicalFood()) {
            clear(server);
            return;
        }
        Works works = SERVERS.get(server);
        if (works == null || works.level != level || works.sim != sim) {
            clear(server);
            works = new Works(level, sim);
            SERVERS.put(server, works);
        }
        if (sim.speed() > 0 && sim.ending() == null) works.tick();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) { clear(event.getServer()); }

    private static void clear(MinecraftServer server) {
        Works old = SERVERS.remove(server);
        if (old != null) IntercityTraffic.detach(old.sim);
    }

    private static final class Works {
        final ServerLevel level;
        final SandboxSim sim;
        final Ledger ledger;
        final IntercityTraffic.Network network;
        final Map<Link, Long> retryAfter = new HashMap<>();
        long surveyAfter;
        Job job;

        Works(ServerLevel level, SandboxSim sim) {
            this.level = level;
            this.sim = sim;
            ledger = Ledger.get(level);
            network = IntercityTraffic.attach(sim, cell -> paved(level, cell),
                    (link, cell) -> existingApproach(this, link, top(level, cell)));
            ledger.roads.forEach(network::opened);
        }

        void tick() {
            long now = level.getGameTime();
            if (job == null && now >= surveyAfter) {
                surveyAfter = now + SURVEY_INTERVAL;
                retryAfter.values().removeIf(until -> until <= now);
                ledger.roads.keySet().removeIf(link -> {
                    if (link.valid(sim)) return false;
                    network.closed(link);
                    ledger.setDirty();
                    return true;
                });
                for (Demand demand : IntercityTraffic.demands(sim)) {
                    if (retryAfter.containsKey(demand.link()) || network.connected(sim, demand.link())) continue;
                    if (ledger.roads.size() >= MAX_ROADS && !ledger.roads.containsKey(demand.link())) continue;
                    if (sim.city(demand.payerId()) == null) continue;
                    job = Job.start(this, demand);
                    if (job != null) break;
                    retryAfter.put(demand.link(), now + 4 * SURVEY_INTERVAL);
                }
            }
            if (job == null) return;
            if (!job.link.valid(sim) || !job.tick()) {
                retryAfter.put(job.link, now + 4 * SURVEY_INTERVAL);
                job = null;
            }
        }
    }

    private record Surface(BlockPos pos, BlockState old, BlockState replacement) {
        boolean paved() { return old.is(ROAD.getBlock()) || old.equals(BRIDGE); }
    }

    private record Node(Cell cell, Surface surface, Node parent, int steps, int cost, int estimate) {}

    private static final class Job {
        final Works works;
        final Link link;
        final int payerId;
        final Cell first;
        final Cell last;
        final Map<Cell, Integer> costs = new HashMap<>();
        final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingInt(Node::estimate)
                .thenComparingInt(node -> node.cell.x()).thenComparingInt(node -> node.cell.z()));
        List<Surface> route;
        int next = 1;
        int visited;
        final List<String> entranceSurvey = new ArrayList<>(4);

        static Job start(Works works, Demand demand) {
            Link link = demand.link();
            Surface first = street(works, link.first(), link.second());
            Surface last = street(works, link.second(), link.first());
            if (first == null || last == null) {
                LOGGER.debug("城际道路 {} 街口未就绪：{} -> {}", link, first, last);
                return null;
            }
            return new Job(works, demand, first, last);
        }

        Job(Works works, Demand demand, Surface first, Surface last) {
            this.works = works;
            this.link = demand.link();
            this.payerId = demand.payerId();
            this.first = cell(first.pos);
            this.last = cell(last.pos);
            open.add(new Node(this.first, first, null, 0, 0, this.first.distance(this.last)));
            costs.put(this.first, 0);
        }

        boolean tick() {
            if (route == null) return survey();
            for (int count = 0; count < BUILD_STEPS_PER_TICK && next < route.size() - 1; count++, next++) {
                Surface planned = route.get(next);
                Surface current = candidate(cell(planned.pos));
                if (current == null || !current.pos.equals(planned.pos)) return false;
                if (current.paved() || current.replacement == null) continue;
                if (!current.old.equals(planned.old) || nearPlayer(works.level, current.pos)) return false;
                City payer = works.sim.city(payerId);
                int wood = current.replacement.equals(BRIDGE) ? 1 : 0;
                int stone = 1 - wood;
                if (payer == null || payer.polityId != link.polityId()) return false;
                if (payer.wood < wood || payer.stone < stone) {
                    CivicWork.stock(works.level, works.sim, payer, wood > 0, stone > 0, false);
                    return false;
                }
                if (!neighborsLoaded(works.level, current.pos)) return false;
                if (!payer.consumeConstructionResources(wood, stone)) return false;
                if (!works.level.setBlock(current.pos, current.replacement, Block.UPDATE_ALL)) {
                    payer.wood += wood;
                    payer.stone += stone;
                    return false;
                }
                SimHost.refreshTerrainSurface(works.level, current.pos.getX(), current.pos.getZ());
                OverlayRefreshQueue.markColumns(current.pos.getX(), current.pos.getZ());
            }
            if (next < route.size() - 1) return true;
            for (Surface surface : route) {
                Surface actual = top(works.level, cell(surface.pos));
                if (actual == null || !actual.pos.equals(surface.pos)
                        || !paved(works.level, cell(surface.pos)) && !existingApproach(works, link, actual)) {
                    LOGGER.debug("城际道路 {} 路面验收未通过：计划 {}，实际 {}", link, surface, actual);
                    return false;
                }
            }
            List<Cell> cells = route.stream().map(surface -> cell(surface.pos)).toList();
            works.ledger.roads.put(link, cells);
            works.ledger.setDirty();
            works.network.opened(link, cells);
            LOGGER.debug("城际道路 {} 通车，共 {} 格", link, cells.size());
            return false;
        }

        private boolean survey() {
            for (int examined = 0; examined < SURVEY_NODES_PER_TICK && !open.isEmpty(); examined++) {
                Node node = open.remove();
                if (node.cost != costs.get(node.cell)) continue;
                if (++visited > MAX_SURVEY_NODES) {
                    LOGGER.debug("城际道路 {} 勘测达 {} 格上限：{} -> {}", link, MAX_SURVEY_NODES, first, last);
                    return false;
                }
                if (node.cell.equals(last)) {
                    List<Surface> reverse = new ArrayList<>();
                    for (Node step = node; step != null; step = step.parent) reverse.add(step.surface);
                    if (reverse.size() < 3) return false;
                    route = List.copyOf(reverse.reversed());
                    return true;
                }
                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    Cell adjacent = new Cell(node.cell.x() + direction.getStepX(), node.cell.z() + direction.getStepZ());
                    enqueue(node, adjacent);
                }
            }
            if (!open.isEmpty()) return true;
            LOGGER.debug("城际道路 {} 勘测 {} 格后无路：{} -> {}，起点四邻 {}",
                    link, visited, first, last, entranceSurvey);
            return false;
        }

        private void enqueue(Node node, Cell adjacent) {
            int steps = node.steps + 1;
            int remaining = adjacent.distance(last);
            if (steps + remaining >= MAX_ROAD_LENGTH) return;
            Surface surface = candidate(adjacent);
            if (node.steps == 0 && LOGGER.isDebugEnabled()) {
                entranceSurvey.add(describeEntrance(node, adjacent, surface));
            }
            if (surface == null || Math.abs(surface.pos.getY() - node.surface.pos.getY()) > 1) return;
            int cost = node.cost + (surface.paved() ? 1 : BRIDGE.equals(surface.replacement) ? 4 : 2);
            if (cost >= costs.getOrDefault(adjacent, Integer.MAX_VALUE)) return;
            costs.put(adjacent, cost);
            open.add(new Node(adjacent, surface, node, steps, cost, cost + remaining));
        }

        private Surface candidate(Cell cell) {
            if (cell.equals(first)) return street(works, link.first(), link.second());
            if (cell.equals(last)) return street(works, link.second(), link.first());
            if (IntercityTraffic.foreignProtected(works.sim, link.polityId(), cell)) return null;
            Surface surface = top(works.level, cell);
            if (surface == null) return null;
            if (existingApproach(works, link, surface)) return new Surface(surface.pos, surface.old, null);
            if (protectedColumn(works, surface.pos)) return null;
            if (surface.paved() || naturalRoadbed(surface.old)
                    || surface.old.is(Blocks.WATER) && surface.old.getFluidState().isSource()) return surface;
            return null;
        }

        private String describeEntrance(Node node, Cell adjacent, Surface candidate) {
            var level = works.level;
            LevelChunk chunk = level.getChunkSource().getChunkNow(adjacent.x() >> 4, adjacent.z() >> 4);
            if (chunk == null) return adjacent + " 区块未加载";
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, adjacent.x() & 15, adjacent.z() & 15);
            var pos = new BlockPos(adjacent.x(), y, adjacent.z());
            Surface top = top(level, adjacent);
            var plan = CityBuilder.planOf(level.getServer(), link.first().cityId());
            return adjacent + " y=" + y + " 起点y=" + node.surface.pos.getY()
                    + " 方块=" + chunk.getBlockState(pos) + " 上方=" + chunk.getBlockState(pos.above())
                    + "/" + chunk.getBlockState(pos.above(2)) + " 城建=" + CityBuilder.ownsBlock(level.getServer(), pos)
                    + " 计划=" + (plan == null ? null : plan.blocks().get(pos.asLong()))
                    + " 外国保护=" + IntercityTraffic.foreignProtected(works.sim, link.polityId(), adjacent)
                    + " 本地保护=" + protectedColumn(works, pos) + " 接驳=" + existingApproach(works, link, top)
                    + " 候选=" + (candidate != null);
        }
    }

    private static Surface street(Works works, Depot home, Depot other) {
        City city = works.sim.city(home.cityId());
        if (city == null) return null;
        CityLayout.Plan plan = CityBuilder.planOf(works.level.getServer(), city.id);
        if (plan == null || plan.cityPlan() == null) return null;
        int radius = plan.cityPlan().innerRadius();
        Surface best = null;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            Cell cell = new Cell(city.x + direction.getStepX() * radius, city.z + direction.getStepZ() * radius);
            Surface surface = top(works.level, cell);
            if (surface == null || !surface.old.equals(CityMaterial.of(city.tier).road())
                    || !CityBuilder.ownsBlock(works.level.getServer(), surface.pos)
                    || HarvestSite.playerPlaced(works.level, surface.pos)) continue;
            if (best == null || cell.distance(other.center()) < cell(best.pos).distance(other.center())) best = surface;
        }
        return best;
    }

    /** 允许沿两个端点城市已铺的街道和平台接驳，施工时保留这些方块。 */
    private static boolean existingApproach(Works works, Link link, Surface surface) {
        if (surface == null || !CityBuilder.ownsBlock(works.level.getServer(), surface.pos)) return false;
        BlockPos pos = surface.pos;
        for (int offset = 0; offset <= 2; offset++) {
            BlockPos at = pos.above(offset);
            if (HarvestSite.playerPlaced(works.level, at) || HarvestSite.reserved(works.level, at)) return false;
        }
        return cityApproach(works, link.first(), surface) || cityApproach(works, link.second(), surface);
    }

    private static boolean cityApproach(Works works, Depot depot, Surface surface) {
        City city = works.sim.city(depot.cityId());
        if (city == null) return false;
        CityLayout.Plan plan = CityBuilder.planOf(works.level.getServer(), city.id);
        if (plan == null || plan.cityPlan() == null || !surface.old.equals(plan.blocks().get(surface.pos.asLong())))
            return false;
        CityMaterial.Palette material = CityMaterial.of(city.tier);
        int radius = Math.max(Math.abs(surface.pos.getX() - city.x), Math.abs(surface.pos.getZ() - city.z));
        int edge = plan.cityPlan().innerRadius();
        if (surface.old.equals(material.road()) && radius <= edge) return true;
        return plan.platform() != null && radius > edge && radius <= plan.platform().columnDelta().length / 2
                && (surface.old.equals(material.groundTop()) || surface.old.equals(material.slope()));
    }

    private static boolean protectedColumn(Works works, BlockPos pos) {
        for (City city : works.sim.cities()) {
            CityLayout.Plan plan = CityBuilder.planOf(works.level.getServer(), city.id);
            int radius = plan != null && plan.cityPlan() != null ? plan.cityPlan().innerRadius() : CityLayout.buildRadius(city.tier);
            if (Math.max(Math.abs(pos.getX() - city.x), Math.abs(pos.getZ() - city.z)) <= radius)
                return true;
            if (plan == null) continue;
            for (var annex : plan.annexes()) {
                if (pos.getX() >= annex.minX() && pos.getX() <= annex.maxX() && pos.getZ() >= annex.minZ()
                        && pos.getZ() <= annex.maxZ()) return true;
            }
            for (var farm : CityBuilder.farmSlotsOf(works.level.getServer(), city.id)) {
                if (pos.getX() >= farm.minX() && pos.getX() <= farm.maxX() && pos.getZ() >= farm.minZ()
                        && pos.getZ() <= farm.maxZ()) return true;
                if (farm.waterSource() != null && cell(pos).equals(cell(farm.waterSource()))) return true;
            }
        }
        for (int offset = -1; offset <= 2; offset++) {
            BlockPos at = pos.above(offset);
            if (HarvestSite.playerPlaced(works.level, at) || HarvestSite.reserved(works.level, at)
                    || CityBuilder.ownsBlock(works.level.getServer(), at)) return true;
        }
        return false;
    }

    private static Surface top(ServerLevel level, Cell cell) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cell.x() >> 4, cell.z() >> 4);
        if (chunk == null) return null;
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, cell.x() & 15, cell.z() & 15);
        BlockPos pos = new BlockPos(cell.x(), y, cell.z());
        if (!HarvestSite.inside(level, pos) || !chunk.getBlockState(pos.above()).isAir()
                || !chunk.getBlockState(pos.above(2)).isAir()) return null;
        BlockState block = chunk.getBlockState(pos);
        if (block.isAir() || block.hasBlockEntity()) return null;
        return new Surface(pos, block, block.is(Blocks.WATER) ? BRIDGE : ROAD);
    }

    private static boolean paved(ServerLevel level, Cell cell) {
        Surface top = top(level, cell);
        if (top == null || HarvestSite.playerPlaced(level, top.pos)) return false;
        if (top.paved()) return true;
        if (!CityBuilder.ownsBlock(level.getServer(), top.pos)) return false;
        for (int tier = 1; tier <= 4; tier++) {
            if (top.old.equals(CityMaterial.of(tier).road())) return true;
        }
        return false;
    }

    private static boolean naturalRoadbed(BlockState block) {
        return block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.DIRT) || block.is(Blocks.COARSE_DIRT)
                || block.is(Blocks.PODZOL) || block.is(Blocks.ROOTED_DIRT) || block.is(Blocks.MUD)
                || block.is(Blocks.SAND) || block.is(Blocks.RED_SAND) || block.is(Blocks.GRAVEL)
                || block.is(Blocks.STONE) || block.is(Blocks.ANDESITE) || block.is(Blocks.DIORITE)
                || block.is(Blocks.GRANITE) || block.is(Blocks.DIRT_PATH);
    }

    private static boolean neighborsLoaded(ServerLevel level, BlockPos pos) {
        for (int x = (pos.getX() - 1) >> 4; x <= (pos.getX() + 1) >> 4; x++) {
            for (int z = (pos.getZ() - 1) >> 4; z <= (pos.getZ() + 1) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    private static boolean nearPlayer(ServerLevel level, BlockPos pos) {
        return level.players().stream().anyMatch(player -> player.blockPosition().distSqr(pos)
                <= PLAYER_BUFFER * PLAYER_BUFFER);
    }

    private static Cell cell(BlockPos pos) { return new Cell(pos.getX(), pos.getZ()); }

    /** 路线只存地图坐标，每次使用还会核验现场方块。未竣工的方块由区块存档保留。 */
    private static final class Ledger extends SavedData {
        final Map<Link, List<Cell>> roads = new LinkedHashMap<>();

        static Ledger get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(Ledger::new, Ledger::load),
                    "worldbox_intercity_roads");
        }

        static Ledger load(CompoundTag tag, HolderLookup.Provider registries) {
            Ledger ledger = new Ledger();
            ListTag entries = tag.getList("roads", Tag.TAG_COMPOUND);
            for (int i = 0; i < Math.min(MAX_ROADS, entries.size()); i++) {
                CompoundTag entry = entries.getCompound(i);
                int[] coordinates = entry.getIntArray("cells");
                if (coordinates.length < 6 || coordinates.length > 2 * MAX_ROAD_LENGTH || coordinates.length % 2 != 0)
                    continue;
                List<Cell> cells = new ArrayList<>();
                for (int index = 0; index < coordinates.length; index += 2)
                    cells.add(new Cell(coordinates[index], coordinates[index + 1]));
                ledger.roads.put(new Link(entry.getInt("owner"), readDepot(entry, "from"), readDepot(entry, "to")),
                        List.copyOf(cells));
            }
            return ledger;
        }

        private static Depot readDepot(CompoundTag tag, String key) {
            CompoundTag depot = tag.getCompound(key);
            return new Depot(depot.getInt("id"), new Cell(depot.getInt("x"), depot.getInt("z")));
        }

        private static void saveDepot(CompoundTag tag, String key, Depot depot) {
            CompoundTag data = new CompoundTag();
            data.putInt("id", depot.cityId());
            data.putInt("x", depot.center().x());
            data.putInt("z", depot.center().z());
            tag.put(key, data);
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag entries = new ListTag();
            roads.forEach((link, cells) -> {
                CompoundTag entry = new CompoundTag();
                entry.putInt("owner", link.polityId());
                saveDepot(entry, "from", link.first());
                saveDepot(entry, "to", link.second());
                int[] coordinates = new int[cells.size() * 2];
                for (int i = 0; i < cells.size(); i++) {
                    coordinates[2 * i] = cells.get(i).x();
                    coordinates[2 * i + 1] = cells.get(i).z();
                }
                entry.putIntArray("cells", coordinates);
                entries.add(entry);
            });
            tag.put("roads", entries);
            return tag;
        }
    }
}
