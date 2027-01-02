package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;

/** Selects small, paid upgrades for occupied wooden homes. CityBuilder owns physical construction. */
public final class HomeImprovement extends SavedData {
    public static final String NAME = "worldbox_home_improvements";
    static final int WOOD_RESERVE = 12;
    static final int STONE_RESERVE = 8;
    private static final int MIN_CHANGES = 2;
    private static final int MAX_CHANGES = 8;

    public record Change(BlockPos position, BlockState expected, BlockState replacement) {}

    public record Project(int cityId, CityLayout.House house, long day, int woodCost, int stoneCost,
                          List<Change> changes) {
        public Project {
            changes = List.copyOf(changes);
        }
    }

    @FunctionalInterface
    public interface Payment {
        boolean consume(int wood, int stone);
    }

    private static final class CityProjects {
        long lastStartedDay = Long.MIN_VALUE;
        Project active;
        final Map<CityLayout.House, Project> completed = new LinkedHashMap<>();
    }

    private final Map<Integer, CityProjects> cities = new LinkedHashMap<>();

    public static HomeImprovement get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(HomeImprovement::new, HomeImprovement::load), NAME);
    }

    /** A paid project can resume after loading. Retrying its blocks requires no further payment. */
    public Optional<Project> active(int cityId) {
        CityProjects city = cities.get(cityId);
        return city == null ? Optional.empty() : Optional.ofNullable(city.active);
    }

    /** Read-only snapshot of the finished projects and the subset of changes actually placed. */
    public List<Project> completed(int cityId) {
        CityProjects city = cities.get(cityId);
        return city == null ? List.of() : List.copyOf(city.completed.values());
    }

    /** Households occupy the first plots in layout order. Only surplus can fund a new project. */
    public Optional<Project> next(CityLayout.Plan plan, long day, int householdsNeedingHomes,
                                  int wood, int stone, LongPredicate canChange) {
        if (plan.tier() > 2 || householdsNeedingHomes <= 0 || wood < WOOD_RESERVE || stone < STONE_RESERVE) {
            return Optional.empty();
        }
        CityProjects city = cities.get(plan.cityId());
        if (city != null && (city.active != null || day <= city.lastStartedDay)) return Optional.empty();
        int occupied = Math.min(householdsNeedingHomes, plan.houses().size());
        for (CityLayout.House house : plan.houses().subList(0, occupied)) {
            if (city != null && city.completed.containsKey(house)) continue;
            List<Change> changes = changesFor(plan, house, canChange);
            if (changes.size() < MIN_CHANGES) continue;
            int stoneCost = (int) changes.stream().filter(change -> change.replacement().is(Blocks.COBBLESTONE)
                    || change.replacement().is(Blocks.STONE_BRICKS)).count();
            int woodCost = changes.size() - stoneCost;
            if (wood - WOOD_RESERVE >= woodCost && stone - STONE_RESERVE >= stoneCost) {
                return Optional.of(new Project(plan.cityId(), house, day, woodCost, stoneCost, changes));
            }
        }
        return Optional.empty();
    }

    /** Call on the server thread. A successful deduction is recorded before returning to the builder. */
    public boolean start(Project project, Payment payment) {
        CityProjects city = cities.get(project.cityId());
        if (city != null && (city.active != null || project.day() <= city.lastStartedDay
                || city.completed.containsKey(project.house()))) return false;
        if (!payment.consume(project.woodCost(), project.stoneCost())) return false;
        city = cities.computeIfAbsent(project.cityId(), ignored -> new CityProjects());
        city.active = project;
        city.lastStartedDay = project.day();
        setDirty();
        return true;
    }

    /** Call once each change has been built or rejected. Only actually built blocks survive replanning. */
    public void finish(Project project, Predicate<Change> wasPlaced) {
        CityProjects city = cities.get(project.cityId());
        if (city == null || !project.equals(city.active)) return;
        List<Change> placed = project.changes().stream().filter(wasPlaced).toList();
        city.completed.put(project.house(), new Project(project.cityId(), project.house(), project.day(),
                project.woodCost(), project.stoneCost(), placed));
        city.active = null;
        setDirty();
    }

    /** Overlay completed work while the same house and source blocks still occur in the new layout. */
    public CityLayout.Plan preserve(CityLayout.Plan base) {
        CityProjects city = cities.get(base.cityId());
        if (city == null || city.completed.isEmpty()) return base;
        Map<Long, BlockState> blocks = new HashMap<>();
        for (CityLayout.House house : base.houses()) {
            Project project = city.completed.get(house);
            if (project == null) continue;
            for (Change change : project.changes()) {
                long key = change.position().asLong();
                if (change.expected() == base.blocks().get(key) && isHouseBlock(base, key)
                        && !inFarm(base, change.position().getX(), change.position().getZ())) {
                    blocks.put(key, change.replacement());
                }
            }
        }
        if (blocks.isEmpty()) return base;
        Map<Long, BlockState> combined = new HashMap<>(base.blocks());
        combined.putAll(blocks);
        return new CityLayout.Plan(base.cityId(), base.tier(), base.population(), base.plotsTotal(), base.filledPlots(),
                base.gates(), base.towers(), base.farms(), base.planted(), base.clippedBlocks(), base.blockCount(),
                base.fingerprint(), base.platform(), base.annexes(), base.farmSlots(), Map.copyOf(combined),
                base.houses(), base.rings(), base.cityPlan(), base.placements());
    }

    public void clearCity(int cityId) {
        if (cities.remove(cityId) != null) setDirty();
    }

    public void clear() {
        if (cities.isEmpty()) return;
        cities.clear();
        setDirty();
    }

    private static List<Change> changesFor(CityLayout.Plan plan, CityLayout.House house, LongPredicate canChange) {
        // Mix a short stone plinth with details from the existing facade, all within its footprint.
        List<Change> masonry = new ArrayList<>();
        List<Change> details = new ArrayList<>();
        int floor = house.floorY();
        for (int z = house.minZ(); z <= house.maxZ(); z++) {
            for (int x = house.minX(); x <= house.maxX(); x++) {
                if (x != house.minX() && x != house.maxX() && z != house.minZ() && z != house.maxZ()) continue;
                if (Math.abs(x - house.doorX()) + Math.abs(z - house.doorZ()) <= 1 || inFarm(plan, x, z)) continue;
                BlockState foot = plan.at(x, floor, z);
                if (foot != null && (foot.is(Blocks.DIRT) || foot.is(Blocks.OAK_PLANKS) || foot.is(Blocks.COBBLESTONE))) {
                    BlockState stone = foot.is(Blocks.COBBLESTONE) ? Blocks.STONE_BRICKS.defaultBlockState()
                            : Blocks.COBBLESTONE.defaultBlockState();
                    addIfAccessible(plan, canChange, masonry, new BlockPos(x, floor, z), foot, stone);
                }
                for (int y = floor + 1; y <= floor + 6; y++) {
                    BlockState current = plan.at(x, y, z);
                    if (current == null) continue;
                    BlockState trim = trimAt(plan, house, x, y, z, current);
                    if (trim != null) addIfAccessible(plan, canChange, details, new BlockPos(x, y, z), current, trim);
                }
            }
        }
        // Spread the limited budget along the plinth instead of paving only its first short edge.
        List<Change> changes = new ArrayList<>();
        int plinth = Math.min(masonry.size(), MAX_CHANGES - Math.min(MAX_CHANGES / 2, details.size()));
        for (int i = 0; i < plinth; i++) changes.add(masonry.get(i * masonry.size() / plinth));
        changes.addAll(details.subList(0, Math.min(MAX_CHANGES - changes.size(), details.size())));
        return changes;
    }

    private static BlockState trimAt(CityLayout.Plan plan, CityLayout.House house, int x, int y, int z, BlockState state) {
        if (y >= house.floorY() + 3 && state.is(Blocks.OAK_STAIRS)) return Blocks.SPRUCE_STAIRS.withPropertiesOf(state);
        if (y >= house.floorY() + 3 && state.is(Blocks.SPRUCE_STAIRS)) return Blocks.DARK_OAK_STAIRS.withPropertiesOf(state);
        BlockState above = plan.at(x, y + 1, z);
        if (state.is(Blocks.OAK_PLANKS) && above != null && (above.is(Blocks.GLASS_PANE) || above.is(Blocks.GLASS))) {
            return Blocks.SPRUCE_PLANKS.defaultBlockState();
        }
        return null;
    }

    private static void addIfAccessible(CityLayout.Plan plan, LongPredicate canChange, List<Change> changes,
                                        BlockPos pos, BlockState expected, BlockState replacement) {
        long key = pos.asLong();
        if (isHouseBlock(plan, key) && canChange.test(key)) changes.add(new Change(pos, expected, replacement));
    }

    private static boolean isHouseBlock(CityLayout.Plan plan, long key) {
        CityLayout.Placement part = plan.placements().get(key);
        return part != null && part.stage() == CityBuilder.Stage.HOUSE && !part.groundwork();
    }

    private static boolean inFarm(CityLayout.Plan plan, int x, int z) {
        return plan.farmSlots().stream().anyMatch(farm -> farm.contains(x, z));
    }

    public static HomeImprovement load(CompoundTag root, HolderLookup.Provider registries) {
        HomeImprovement data = new HomeImprovement();
        ListTag savedCities = root.getList("cities", Tag.TAG_COMPOUND);
        for (int i = 0; i < savedCities.size(); i++) {
            CompoundTag tag = savedCities.getCompound(i);
            int cityId = tag.getInt("id");
            CityProjects city = new CityProjects();
            city.lastStartedDay = tag.getLong("lastDay");
            if (tag.contains("active", Tag.TAG_COMPOUND)) city.active = readProject(cityId, tag.getCompound("active"), registries);
            ListTag completed = tag.getList("completed", Tag.TAG_COMPOUND);
            for (int j = 0; j < completed.size(); j++) {
                Project project = readProject(cityId, completed.getCompound(j), registries);
                if (project != null) city.completed.put(project.house(), project);
            }
            data.cities.put(cityId, city);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag savedCities = new ListTag();
        cities.forEach((id, city) -> {
            CompoundTag tag = new CompoundTag();
            tag.putInt("id", id);
            tag.putLong("lastDay", city.lastStartedDay);
            if (city.active != null) tag.put("active", writeProject(city.active));
            ListTag completed = new ListTag();
            city.completed.values().forEach(project -> completed.add(writeProject(project)));
            tag.put("completed", completed);
            savedCities.add(tag);
        });
        root.put("cities", savedCities);
        return root;
    }

    private static CompoundTag writeProject(Project project) {
        CompoundTag tag = new CompoundTag();
        var house = project.house();
        tag.putIntArray("house", new int[] {house.index(), house.minX(), house.minZ(), house.size(),
                house.floorY(), house.doorX(), house.doorZ(), house.doorFacing().get2DDataValue()});
        tag.putLong("day", project.day());
        tag.putInt("wood", project.woodCost());
        tag.putInt("stone", project.stoneCost());
        ListTag changes = new ListTag();
        for (Change change : project.changes()) {
            CompoundTag block = new CompoundTag();
            block.putLong("position", change.position().asLong());
            block.put("expected", NbtUtils.writeBlockState(change.expected()));
            block.put("replacement", NbtUtils.writeBlockState(change.replacement()));
            changes.add(block);
        }
        tag.put("changes", changes);
        return tag;
    }

    private static Project readProject(int cityId, CompoundTag tag, HolderLookup.Provider registries) {
        int[] h = tag.getIntArray("house");
        if (h.length != 8) return null;
        CityLayout.House house = new CityLayout.House(h[0], h[1], h[2], h[3], h[4], h[5], h[6], Direction.from2DDataValue(h[7]));
        var states = registries.lookupOrThrow(Registries.BLOCK);
        ListTag blocks = tag.getList("changes", Tag.TAG_COMPOUND);
        List<Change> changes = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag block = blocks.getCompound(i);
            BlockState expected = NbtUtils.readBlockState(states, block.getCompound("expected"));
            BlockState replacement = NbtUtils.readBlockState(states, block.getCompound("replacement"));
            if (!expected.isAir() && !replacement.isAir()) {
                changes.add(new Change(BlockPos.of(block.getLong("position")), expected, replacement));
            }
        }
        return new Project(cityId, house, tag.getLong("day"), tag.getInt("wood"), tag.getInt("stone"), changes);
    }
}
