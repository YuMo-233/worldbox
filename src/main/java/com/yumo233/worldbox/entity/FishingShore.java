package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 在已加载的真实地形上，为活鱼寻找可步行往返的涉水点。 */
public final class FishingShore {
    private static final double REACH_SQUARED = 4.0;
    private static final int WATER_SEARCH_STEPS = 4;
    private static final Direction[] WATER_NEIGHBORS = Direction.values();
    private static final int[] BANK_HEIGHTS = {0, 1, -1};

    public record Site(UUID fish, BlockPos bank, BlockPos shallows) {}

    private FishingShore() {}

    public static Site find(ServerLevel level, SimControl sim, City city, BlockPos start, CivicArea area) {
        return find(level, sim, city, start, area, null);
    }

    static Site find(ServerLevel level, SimControl sim, City city, BlockPos start, CivicArea area, BlockPos selectedWater) {
        if (start == null) return null;
        CivicArea searchArea = area == null ? CivicArea.near(city) : area;
        int radius = HarvestSite.SEARCH_RADIUS;
        int edge = sim.size() - 2;
        int padding = searchArea.point() ? 6 : 0;
        int left = (int) Math.max(Math.max(1, city.x - radius), (long) searchArea.x0() - padding);
        int right = (int) Math.min(Math.min(edge, city.x + radius), (long) searchArea.x1() + padding);
        int top = (int) Math.max(Math.max(1, city.z - radius), (long) searchArea.z0() - padding);
        int bottom = (int) Math.min(Math.min(edge, city.z + radius), (long) searchArea.z1() + padding);
        if (left > right || top > bottom || left == right && top == bottom) return null;

        var terrain = new LoadedTerrain(level);
        Predicate<BlockPos> legal = pos -> allowed(level, sim, city, pos);
        Predicate<BlockPos> inSearch = pos -> pos.getX() >= left && pos.getX() <= right
                && pos.getZ() >= top && pos.getZ() <= bottom && legal.test(pos)
                && FarHunt.matchesArea(searchArea, pos.getX() + 0.5, pos.getZ() + 0.5);
        Predicate<BlockPos> onLand = pos -> Math.abs(pos.getX() - city.x) <= radius + 1
                && Math.abs(pos.getZ() - city.z) <= radius + 1 && legal.test(pos) && dryStand(terrain, pos);
        if (!onLand.test(start)) return null;
        Set<BlockPos> connectedWater = new HashSet<>();
        if (selectedWater != null) {
            if (!inSearch.test(selectedWater) || !openWater(terrain, selectedWater)) return null;
            visitWater(terrain, selectedWater, inSearch, pos -> {
                connectedWater.add(pos);
                return false;
            });
        }

        var reserved = new HashSet<UUID>();
        for (var order : sim.civic().fishingOrders()) reserved.add(order.fish());
        var bounds = new AABB(left, level.getMinBuildHeight(), top, right + 1, level.getMaxBuildHeight(), bottom + 1);
        var fish = level.getEntitiesOfClass(AbstractFish.class, bounds, candidate -> RiverFish.edible(candidate)
                && !reserved.contains(candidate.getUUID()) && !sim.civic().fishCaught(candidate.getUUID())
                && inSearch.test(candidate.blockPosition())
                && FarHunt.matchesArea(searchArea, candidate.getX(), candidate.getZ())
                && openWater(terrain, candidate.blockPosition()));
        Vec3 origin = Vec3.atBottomCenterOf(start);
        fish.sort(Comparator.comparingDouble((AbstractFish candidate) -> candidate.distanceToSqr(origin))
                .thenComparing(Entity::getUUID));

        Map<BlockPos, Site> shores = new HashMap<>();
        var natural = new NaturalBank(terrain, sim, city);
        for (AbstractFish candidate : fish) {
            collectShore(terrain, candidate, inSearch, natural, shores,
                    selectedWater == null ? pos -> true : connectedWater::contains);
        }
        if (shores.containsKey(start)) return shores.get(start);
        BlockPos nearest = shores.keySet().stream().min(Comparator.comparingDouble((BlockPos pos) -> start.distSqr(pos))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ))
                .orElse(null);
        if (nearest == null) return null;
        var path = CivicRemoteRoute.findPath(start, nearest, onLand, pos -> dryClear(terrain, pos.above()), shores::containsKey);
        return path.isEmpty() ? null : shores.get(path.getLast());
    }

    private static void collectShore(BlockGetter terrain, AbstractFish fish, Predicate<BlockPos> allowed,
                                     NaturalBank natural, Map<BlockPos, Site> shores, Predicate<BlockPos> selectedWater) {
        visitWater(terrain, fish.blockPosition(), allowed, water -> {
            Vec3 feet = Vec3.atBottomCenterOf(water);
            if (selectedWater.test(water) && fish.distanceToSqr(feet) <= REACH_SQUARED && shallow(terrain, water, allowed)
                    && clearLine(terrain, feet.add(0, 1.5, 0), fish.getBoundingBox().getCenter())) {
                collectBanks(terrain, fish.getUUID(), water, allowed, natural, shores);
            }
            return false;
        });
    }

    /** 小范围只沿连通水格访问，裸露地面和水中障碍不会把两池水接起来。 */
    private static boolean visitWater(BlockGetter terrain, BlockPos start, Predicate<BlockPos> allowed,
                                      Predicate<BlockPos> reached) {
        var visited = new HashSet<BlockPos>();
        var frontier = new ArrayDeque<BlockPos>();
        frontier.add(start);
        visited.add(start);
        for (int step = 0; step <= WATER_SEARCH_STEPS && !frontier.isEmpty(); step++) {
            for (int count = frontier.size(); count > 0; count--) {
                BlockPos water = frontier.remove();
                if (reached.test(water)) return true;
                if (step == WATER_SEARCH_STEPS) continue;
                for (Direction side : WATER_NEIGHBORS) {
                    BlockPos next = water.relative(side);
                    if (visited.add(next) && allowed.test(next) && openWater(terrain, next)) frontier.add(next);
                }
            }
        }
        return false;
    }

    private static void collectBanks(BlockGetter terrain, UUID fish, BlockPos shallows, Predicate<BlockPos> allowed,
                                     NaturalBank natural, Map<BlockPos, Site> shores) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int height : BANK_HEIGHTS) {
                BlockPos bank = shallows.relative(side).above(height);
                if (!allowed.test(bank)) continue;
                if (dryStand(terrain, bank) && stepClear(terrain, bank, shallows)) {
                    var prior = shores.get(bank);
                    if (prior == null || !prior.bank().equals(bank)) shores.put(bank, new Site(fish, bank, shallows));
                } else if (height == 1 && natural.canPrepare(bank, shallows, allowed)) {
                    shores.putIfAbsent(bank.above(), new Site(fish, bank, shallows));
                }
            }
        }
    }

    /** 坡已成形时返回岸脚，原岸需动工时返回削前可站的上一格。 */
    public static BlockPos approach(ServerLevel level, SimControl sim, City city, Site site) {
        if (site == null) return null;
        Predicate<BlockPos> permitted = pos -> allowed(level, sim, city, pos);
        if (!permitted.test(site.bank()) || !permitted.test(site.shallows())) return null;
        var terrain = new LoadedTerrain(level);
        if (valid(terrain, site.bank(), site.shallows(), permitted)) return site.bank();
        return new NaturalBank(terrain, sim, city).canPrepare(site.bank(), site.shallows(), permitted)
                ? site.bank().above() : null;
    }

    public static boolean prepareBank(ServerLevel level, SimControl sim, City city, Site site, Entity worker) {
        FishingOrder order = matchingOrder(sim, city, site);
        if (order == null || !(worker instanceof AbstractResident body) || body.level() != level || !body.isAlive()
                || !body.onGround() || body.isPassenger() || !body.represents(sim.resident(order.worker()))) return false;
        return cutBank(level, sim, city, site, body.position(), body);
    }

    public static boolean prepareBank(ServerLevel level, SimControl sim, City city, Site site, Vec3 actualFeet) {
        FishingOrder order = matchingOrder(sim, city, site);
        if (order == null || actualFeet == null || !actualFeet.equals(new Vec3(order.lastX(), order.lastY(), order.lastZ()))
                || sim.nearby().hasResident(order.worker()) || FishingTrip.nearCamera(level, actualFeet.x, actualFeet.z)) {
            return false;
        }
        return cutBank(level, sim, city, site, actualFeet, null);
    }

    private static FishingOrder matchingOrder(SimControl sim, City city, Site site) {
        FishingOrder order = sim.civic().fishingOrder(city.id);
        if (order == null || site == null || order.owner() != city.polityId || !order.fish().equals(site.fish())
                || !site.bank().equals(new BlockPos(order.bankX(), order.bankY(), order.bankZ()))
                || !site.shallows().equals(new BlockPos(order.waterX(), order.waterY(), order.waterZ()))) return null;
        var worker = sim.resident(order.worker());
        return worker != null && worker.cityId == city.id ? order : null;
    }

    private static boolean cutBank(ServerLevel level, SimControl sim, City city, Site site, Vec3 feet,
                                   AbstractResident worker) {
        BlockPos top = site.bank().above();
        if (!BlockPos.containing(feet.x, feet.y + 0.125, feet.z).equals(top)
                || Math.abs(feet.x - top.getX() - 0.5) > 0.28 || Math.abs(feet.z - top.getZ() - 0.5) > 0.28
                || Math.abs(feet.y - top.getY()) > 0.125 || !top.equals(approach(level, sim, city, site))) return false;
        Entity fish = level.getEntity(site.fish());
        Vec3 shallows = Vec3.atBottomCenterOf(site.shallows());
        var terrain = new LoadedTerrain(level);
        if (!RiverFish.edible(fish) || !allowed(level, sim, city, fish.blockPosition())
                || !openWater(terrain, fish.blockPosition()) || fish.distanceToSqr(shallows) > REACH_SQUARED
                || !visitWater(terrain, fish.blockPosition(), pos -> allowed(level, sim, city, pos), site.shallows()::equals)
                || !clearLine(terrain, shallows.add(0, 1.5, 0), fish.getBoundingBox().getCenter())
                || !level.getEntities(worker, new AABB(site.bank()).expandTowards(0, 1, 0)).isEmpty()) return false;
        if (worker != null) worker.swing(InteractionHand.MAIN_HAND);
        return level.destroyBlock(site.bank(), true, worker) && valid(level, site);
    }

    private static boolean allowed(ServerLevel level, SimControl sim, City city, BlockPos pos) {
        return HarvestSite.inside(level, pos) && !sim.foreignProtected(city.polityId, pos.getX(), pos.getZ())
                && ResidentWork.allowedHuntingGround(sim, city, pos.getX() + 0.5, pos.getZ() + 0.5);
    }

    private static final class NaturalBank {
        private final LoadedTerrain terrain;
        private final SandboxBoardTerrain board;
        private final SimControl sim;
        private final City city;
        private HarvestSite.Survey survey;
        private CityLayout.Plan ownPlan;

        NaturalBank(LoadedTerrain terrain, SimControl sim, City city) {
            this.terrain = terrain;
            this.sim = sim;
            this.city = city;
            board = terrain.level().getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                    ? generator.boardTerrain() : null;
        }

        boolean canPrepare(BlockPos bank, BlockPos shallows, Predicate<BlockPos> allowed) {
            if (board == null || bank.getY() != SandboxParams.SEA_LEVEL || bank.getY() - shallows.getY() != 1
                    || Math.abs(bank.getX() - shallows.getX()) + Math.abs(bank.getZ() - shallows.getZ()) != 1
                    || board.topSolidAt(bank.getX(), bank.getZ()) != bank.getY()
                    || board.topSolidAt(shallows.getX(), shallows.getZ()) != shallows.getY() - 1
                    || !originalSurface(bank) || !shallow(terrain, shallows, allowed)
                    || !allowed.test(bank.above()) || !terrain.getBlockState(bank.above()).isAir()
                    || !terrain.getBlockState(bank.above(2)).isAir() || !stepClear(terrain, bank, shallows)) return false;
            if (!hasExit(bank) || !terrain.level().getEntities((Entity) null, new AABB(bank)).isEmpty()) return false;
            if (survey == null) {
                survey = new HarvestSite.Survey(terrain.level(), city, sim);
                ownPlan = CityBuilder.planOf(terrain.level().getServer(), city.id);
            }
            return survey.safeToChange(bank) && outsidePlan(ownPlan, bank)
                    && survey.foreignPlans.stream().allMatch(plan -> outsidePlan(plan, bank));
        }

        private boolean originalSurface(BlockPos bank) {
            int color = board.colorAt(bank.getX(), bank.getZ(), bank.getY());
            if (color == TerrainPalette.SAND) {
                return terrain.getBlockState(bank).is(Blocks.SAND) && terrain.getBlockState(bank.below()).is(Blocks.SANDSTONE);
            }
            return (color == TerrainPalette.GRASS || color == TerrainPalette.FOREST)
                    && terrain.getBlockState(bank).is(Blocks.GRASS_BLOCK) && terrain.getBlockState(bank.below()).is(Blocks.DIRT);
        }

        private boolean hasExit(BlockPos bank) {
            BlockPos top = bank.above();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos land = top.relative(side);
                if (allowed(terrain.level(), sim, city, land) && dryStand(terrain, land)) return true;
            }
            return false;
        }

        private static boolean outsidePlan(CityLayout.Plan plan, BlockPos bank) {
            if (plan == null) return true;
            int x = bank.getX();
            int z = bank.getZ();
            for (int y = bank.getY() - 1; y <= bank.getY() + 2; y++) {
                if (plan.at(x, y, z) != null) return false;
            }
            return plan.houses().stream().noneMatch(h -> within(bank, h.minX(), h.maxX(), h.minZ(), h.maxZ()))
                    && plan.farmSlots().stream().noneMatch(f -> within(bank, f.minX(), f.maxX(), f.minZ(), f.maxZ()))
                    && plan.annexes().stream().noneMatch(a -> within(bank, a.minX(), a.maxX(), a.minZ(), a.maxZ()));
        }

        private static boolean within(BlockPos pos, int minX, int maxX, int minZ, int maxZ) {
            return pos.getX() >= minX && pos.getX() <= maxX && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }
    }

    public static boolean valid(ServerLevel level, Site site) {
        return site != null && valid(level, site.bank(), site.shallows());
    }

    public static boolean valid(ServerLevel level, BlockPos bank, BlockPos shallows) {
        Predicate<BlockPos> inside = pos -> HarvestSite.inside(level, pos);
        return inside.test(bank) && inside.test(shallows) && valid(new LoadedTerrain(level), bank, shallows, inside);
    }

    public static boolean shallow(ServerLevel level, BlockPos feet) {
        return HarvestSite.inside(level, feet)
                && shallow(new LoadedTerrain(level), feet, pos -> HarvestSite.inside(level, pos));
    }

    static boolean valid(BlockGetter terrain, BlockPos bank, BlockPos shallows, Predicate<BlockPos> waterAllowed) {
        int horizontal = Math.abs(bank.getX() - shallows.getX()) + Math.abs(bank.getZ() - shallows.getZ());
        return horizontal == 1 && Math.abs(bank.getY() - shallows.getY()) <= 1
                && dryStand(terrain, bank) && shallow(terrain, shallows, waterAllowed)
                && stepClear(terrain, bank, shallows);
    }

    private static boolean stepClear(BlockGetter terrain, BlockPos bank, BlockPos shallows) {
        if (bank.getY() == shallows.getY()) return true;
        BlockPos lower = bank.getY() < shallows.getY() ? bank : shallows;
        return dryClear(terrain, lower.above(2));
    }

    private static boolean shallow(BlockGetter terrain, BlockPos feet, Predicate<BlockPos> allowed) {
        if (!openWater(terrain, feet) || !dryClear(terrain, feet.above()) || !support(terrain, feet.below())) return false;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos next = feet.relative(side);
            if (allowed.test(next) && openWater(terrain, next)) return true;
        }
        return false;
    }

    private static boolean openWater(BlockGetter terrain, BlockPos pos) {
        BlockState state = terrain.getBlockState(pos);
        var fluid = state.getFluidState();
        return (fluid.is(net.minecraft.world.level.material.Fluids.WATER) || fluid.is(FluidTags.WATER))
                && state.getCollisionShape(terrain, pos).isEmpty();
    }

    private static boolean dryStand(BlockGetter terrain, BlockPos feet) {
        return dryClear(terrain, feet) && dryClear(terrain, feet.above()) && support(terrain, feet.below());
    }

    private static boolean dryClear(BlockGetter terrain, BlockPos pos) {
        BlockState state = terrain.getBlockState(pos);
        return state.getFluidState().isEmpty() && !NodeEvaluator.isBurningBlock(state)
                && !state.is(Blocks.POWDER_SNOW) && !state.is(Blocks.SWEET_BERRY_BUSH)
                && state.getCollisionShape(terrain, pos).isEmpty();
    }

    private static boolean support(BlockGetter terrain, BlockPos pos) {
        BlockState state = terrain.getBlockState(pos);
        return state.getFluidState().isEmpty() && !NodeEvaluator.isBurningBlock(state) && !state.is(Blocks.MAGMA_BLOCK)
                && (state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH) || state.isFaceSturdy(terrain, pos, Direction.UP));
    }

    private static boolean clearLine(BlockGetter terrain, Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(from, to, terrain, (world, pos) ->
                world.getBlockState(pos).getCollisionShape(world, pos).clip(from, to, pos) != null
                        ? Boolean.FALSE : null, world -> Boolean.TRUE);
    }

    /** 碰撞形状也只能读取已加载区块，缺失区块按不可穿越处理。 */
    private record LoadedTerrain(ServerLevel level) implements BlockGetter {
        @Override public BlockState getBlockState(BlockPos pos) {
            BlockState state = HarvestSite.state(level, pos);
            return state != null ? state : Blocks.BEDROCK.defaultBlockState();
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            return chunk == null ? null : chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return level.getHeight(); }
        @Override public int getMinBuildHeight() { return level.getMinBuildHeight(); }
    }
}
