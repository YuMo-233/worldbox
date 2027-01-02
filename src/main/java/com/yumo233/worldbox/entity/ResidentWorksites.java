package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentRoutine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/** 工位取自已加载的实体世界，靠近后再次验证方块和原料。 */
final class ResidentWorksites {
    private static final org.slf4j.Logger FAMDBG = com.mojang.logging.LogUtils.getLogger();
    private static final CropBlock WHEAT = (CropBlock) Blocks.WHEAT;
    private static final int FARM_PROBE_LIMIT = 32;
    private static final int HEARTH_DEPTH_LIMIT = 16;
    private static final int BREAD_COST = 3;
    private static final int[][] HEARTH_STANDS = {
            {2, 0}, {2, 2}, {0, 2}, {-2, 2}, {-2, 0}, {-2, -2}, {0, -2}, {2, -2},
            {3, 1}, {-1, 3}, {-3, -1}, {1, -3}
    };

    private ResidentWorksites() {}

    record Site(BlockPos feet, BlockPos focus) {}

    @Nullable
    static Site farm(ServerLevel level, CityLayout.Plan plan, AbstractResident worker, int offset) {
        if (plan.farmSlots().isEmpty()) return null;
        var field = plan.farmSlots().get(Math.floorMod(worker.getResidentId(), plan.farmSlots().size()));
        int width = field.width() - 2;
        int depth = field.depth() - 2;
        if (width <= 0 || depth <= 0) return null;
        int cells = width * depth;
        Site nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < Math.min(cells, FARM_PROBE_LIMIT); i++) {
            int index = Math.floorMod(offset + i, cells);
            int x = field.minX() + 1 + index % width;
            int z = field.minZ() + 1 + index / width;
            BlockPos crop = surface(level, x, z);
            if (crop == null || !canHarvest(level, crop)) continue;
            var planned = plan.at(x, crop.getY(), z);
            if (planned == null || !planned.is(Blocks.WHEAT)) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos feet = crop.relative(side);
                double distance = worker.distanceToSqr(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
                if (distance < best && standable(level, feet)) {
                    best = distance;
                    nearest = new Site(feet, crop);
                }
            }
        }
        return nearest;
    }

    static boolean canHarvest(ServerLevel level, BlockPos crop) {
        LevelChunk chunk = loaded(level, crop.getX(), crop.getZ());
        if (chunk == null) return false;
        var state = chunk.getBlockState(crop);
        return state.is(Blocks.WHEAT) && WHEAT.isMaxAge(state)
                && chunk.getBlockState(crop.below()).is(Blocks.FARMLAND);
    }

    static boolean harvest(ServerLevel level, BlockPos crop) {
        if (!canHarvest(level, crop)) return false;
        var mature = level.getBlockState(crop);
        // 重种成功才算收成。调用方负责入账，方块不会产生额外掉落。
        if (!level.setBlock(crop, WHEAT.getStateForAge(0), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return false;
        level.levelEvent(2001, crop, Block.getId(mature));
        return true;
    }

    @Nullable
    static Site hearth(ServerLevel level, City city, int residentId, boolean lit) {
        BlockPos top = surface(level, city.x, city.z);
        if (top == null) return null;
        BlockPos fire = top;
        // 成熟城市的中心篝火在宫殿屋顶下。沿中心列检查，再用火炉高度找可站的位置。
        for (int i = 0; i < HEARTH_DEPTH_LIMIT && fire.getY() >= level.getMinBuildHeight(); i++, fire = fire.below()) {
            if (hearthPresent(level, fire, lit)) {
                for (int j = 0; j < HEARTH_STANDS.length; j++) {
                    int[] offset = HEARTH_STANDS[Math.floorMod(residentId + j, HEARTH_STANDS.length)];
                    BlockPos feet = fire.offset(offset[0], 0, offset[1]);
                    if (standable(level, feet)) return new Site(feet, fire);
                    if (standable(level, feet.above())) return new Site(feet.above(), fire);
                    if (standable(level, feet.below())) return new Site(feet.below(), fire);
                }
                return null;
            }
        }
        return null;
    }

    static boolean hearthPresent(ServerLevel level, BlockPos fire, boolean lit) {
        LevelChunk chunk = loaded(level, fire.getX(), fire.getZ());
        if (chunk == null) return false;
        var state = chunk.getBlockState(fire);
        return state.is(Blocks.CAMPFIRE) && (!lit || state.getValue(CampfireBlock.LIT));
    }

    static boolean hasCookingGrain(City city) {
        // 先保留两日口粮，只把余粮转换成一份玩家可拾取的熟食。
        return city.food >= (long) city.population * 2 + BREAD_COST;
    }

    static boolean canCook(ServerLevel level, City city, Site site) {
        BlockPos fire = site.focus();
        return hasCookingGrain(city) && hearthPresent(level, fire, true)
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(fire).inflate(6, 3, 6),
                    item -> item.getItem().is(Items.BREAD)).isEmpty();
    }

    static boolean cook(ServerLevel level, City city, Site site) {
        if (!canCook(level, city, site)) return false;
        BlockPos fire = site.focus();
        BlockPos feet = site.feet();
        ItemEntity serving = new ItemEntity(level, feet.getX() + 0.5, feet.getY() + 0.25, feet.getZ() + 0.5,
                new ItemStack(Items.BREAD), 0, 0, 0);
        serving.setDefaultPickUpDelay();
        if (!level.addFreshEntity(serving)) return false;
        city.food -= BREAD_COST;
        level.playSound(null, fire, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.25F, 1.6F);
        level.sendParticles(ParticleTypes.SMOKE, fire.getX() + 0.5, fire.getY() + 0.9, fire.getZ() + 0.5,
                6, 0.16, 0.1, 0.16, 0.01);
        return true;
    }

    /** 在门后的室内找可站立的位置。还在施工或被拆开的房间先不用。 */
    @Nullable
    static BlockPos homeInterior(ServerLevel level, AbstractResident resident, ResidentRoutine.Address address) {
        int diagId = resident.getResidentId();
        boolean fam = diagId == 12 || diagId == 162;
        if (!homeDoorPresent(level, address)) {
            if (fam) FAMDBG.info("[FAMDBG] homeInterior id={} doorMissing door={}", diagId, address.door());
            return null;
        }
        var house = address.house();
        BlockPos door = address.door();
        var targets = new HashSet<BlockPos>();
        var grid = new StringBuilder();
        for (int z = house.minZ() + 1; z < house.maxZ(); z++) {
            for (int x = house.minX() + 1; x < house.maxX(); x++) {
                BlockPos feet = new BlockPos(x, door.getY(), z);
                boolean usable = usableHomeFoot(level, feet);
                boolean available = availableHomeFoot(level, resident, feet);
                if (available) targets.add(feet);
                if (fam) grid.append(available ? 'A' : usable ? 'U' : standable(level, feet) ? 's' : '-');
            }
            if (fam) grid.append('/');
        }
        if (fam) FAMDBG.info("[FAMDBG] homeInterior id={} from=({},{},{}) door={} house=[x{}..{} z{}..{}] targets={} grid={}",
                diagId, String.format("%.2f", resident.getX()), String.format("%.2f", resident.getY()), String.format("%.2f", resident.getZ()),
                door, house.minX(), house.maxX(), house.minZ(), house.maxZ(), targets.size(), grid);
        if (targets.isEmpty()) return null;
        var path = resident.getNavigation().createPath(targets, 0);
        if (fam) FAMDBG.info("[FAMDBG] homeInterior id={} path={} canReach={} target={} nodes={}",
                diagId, path == null ? "null" : "ok", path != null && path.canReach(), path == null ? "-" : path.getTarget(), famNodes(path));
        if (path == null || !path.canReach() || !targets.contains(path.getTarget())) return null;
        BlockPos from = resident.blockPosition();
        if (from.getY() == door.getY() && from.getX() > house.minX() && from.getX() < house.maxX()
                && from.getZ() > house.minZ() && from.getZ() < house.maxZ()) return path.getTarget();
        // 进屋要走当前地址的门。缺墙或破窗不能让别处的洞口冒充入口。
        for (int i = 0; i < path.getNodeCount(); i++) {
            var step = path.getNode(i);
            if (step.x == door.getX() && step.y == door.getY() && step.z == door.getZ()) return path.getTarget();
        }
        if (fam) FAMDBG.info("[FAMDBG] homeInterior id={} reject=noDoorNode door={}", diagId, door);
        return null;
    }

    private static String famNodes(@Nullable net.minecraft.world.level.pathfinder.Path path) {
        if (path == null) return "[]";
        var out = new StringBuilder("[");
        for (int i = 0; i < Math.min(path.getNodeCount(), 24); i++) {
            var n = path.getNode(i);
            if (i > 0) out.append(' ');
            out.append(n.x).append(',').append(n.y).append(',').append(n.z);
        }
        return out.append(']').toString();
    }

    /** 先走过自家门槛，再选工位。远处工位在另一层时，直线中间点常会落在屋墙内。 */
    @Nullable
    static BlockPos homeExit(ServerLevel level, AbstractResident resident, ResidentRoutine.Address address) {
        if (!homeDoorPresent(level, address)) return null;
        var house = address.house();
        var from = resident.blockPosition();
        BlockPos door = address.door();
        if (Math.abs(resident.getY() - door.getY()) > 0.75 || from.getX() <= house.minX()
                || from.getX() >= house.maxX() || from.getZ() <= house.minZ() || from.getZ() >= house.maxZ()) return null;
        var outside = door.relative(house.doorFacing());
        var targets = new HashSet<BlockPos>();
        for (int step = 0; step < 3; step++) {
            BlockPos column = outside.relative(house.doorFacing(), step);
            for (int dy = -1; dy <= 1; dy++) {
                var feet = column.above(dy);
                if (approachFoot(level, feet) && level.isPositionEntityTicking(feet)) targets.add(feet);
            }
        }
        if (targets.isEmpty()) return null;
        var path = resident.getNavigation().createPath(targets, 0);
        if (path == null || !path.canReach() || !targets.contains(path.getTarget())) return null;
        for (int i = 0; i < path.getNodeCount(); i++) {
            var node = path.getNode(i);
            if (node.x == door.getX() && node.y == door.getY() && node.z == door.getZ()) return path.getTarget();
        }
        return null;
    }

    /** 接近住宅时优先走到门口正前方，绕屋角时允许路线长于普通闲逛视距。 */
    @Nullable
    static BlockPos doorstep(ServerLevel level, AbstractResident resident, ResidentRoutine.Address address) {
        if (!homeDoorPresent(level, address)) return null;
        var door = address.door();
        var front = door.relative(address.house().doorFacing());
        if (resident.distanceToSqr(front.getX() + 0.5, front.getY(), front.getZ() + 0.5) < 2.25) return null;
        if (!level.isPositionEntityTicking(front)) return null;
        boolean fam = resident.getResidentId() == 12 || resident.getResidentId() == 162;
        for (int dy : new int[] {0, -1, -2, 1}) {
            var foot = front.above(dy);
            boolean ap = approachFoot(level, foot);
            if (fam) FAMDBG.info("[FAMDBG] doorstep id={} pos=({},{},{}) front={} dy={} foot={} approachFoot={}",
                    resident.getResidentId(), String.format("%.2f", resident.getX()), String.format("%.2f", resident.getY()),
                    String.format("%.2f", resident.getZ()), front, dy, foot, ap);
            if (!ap) continue;
            var path = resident.getNavigation().createPath(foot, 0, 44);
            if (fam) FAMDBG.info("[FAMDBG] doorstep id={} foot={} path={} canReach={} target={} nodes={}",
                    resident.getResidentId(), foot, path == null ? "null" : "ok", path != null && path.canReach(),
                    path == null ? "-" : path.getTarget(), famNodes(path));
            if (path != null && path.canReach() && path.getTarget().equals(foot)) return foot;
        }
        return null;
    }

    /** 逐段走到实地门前。院子的二维锚点可能落在较低一层，或恰好位于台阶边缘。 */
    @Nullable
    static BlockPos homeApproach(ServerLevel level, AbstractResident resident, ResidentRoutine.Address address) {
        BlockPos door = address.door();
        Direction out = address.house().doorFacing();
        Direction side = out.getClockWise();
        double currentDistance = resident.distanceToSqr(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
        var candidates = new ArrayList<BlockPos>();
        for (int ahead = 1; ahead <= 5; ahead++) {
            for (int across = -3; across <= 3; across++) {
                BlockPos column = door.relative(out, ahead).relative(side, across);
                // 不靠高度图猜脚位：从门槛高度向下找该列最高的实地/台阶顶面，允许台阶和整块地面混用。
                for (int dy = 0; dy >= -8; dy--) {
                    BlockPos feet = column.above(dy);
                    if (feet.getY() > door.getY() || !approachFoot(level, feet)) continue;
                    if (feet.distSqr(door) + 2 < currentDistance && level.isPositionEntityTicking(feet)) {
                        candidates.add(feet);
                    }
                    break;
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(feet -> feet.distSqr(door)));
        boolean fam = resident.getResidentId() == 12 || resident.getResidentId() == 162;
        if (fam) FAMDBG.info("[FAMDBG] homeApproach id={} from=({},{},{}) door={} candidates={}",
                resident.getResidentId(), String.format("%.2f", resident.getX()), String.format("%.2f", resident.getY()),
                String.format("%.2f", resident.getZ()), door, candidates);
        // 远道而来也要能绕到自家门前：逐个用归家视距验证真实可达，不能只信几何最近。
        int idx = 0;
        for (BlockPos feet : candidates) {
            var path = resident.getNavigation().createPath(feet, 0, 44);
            boolean hit = path != null && path.canReach() && path.getTarget().equals(feet);
            if (fam && (hit || idx < 6)) FAMDBG.info("[FAMDBG] homeApproach id={} idx={} foot={} path={} canReach={} target={} nodes={}",
                    resident.getResidentId(), idx, feet, path == null ? "null" : "ok", path != null && path.canReach(),
                    path == null ? "-" : path.getTarget(), famNodes(path));
            if (hit) return feet;
            idx++;
        }
        return null;
    }

    static boolean homeDoorPresent(ServerLevel level, ResidentRoutine.Address address) {
        if (address.house() == null) return false;
        BlockPos door = address.door();
        LevelChunk chunk = loaded(level, door.getX(), door.getZ());
        if (chunk == null) return false;
        var lower = chunk.getBlockState(door);
        var upper = chunk.getBlockState(door.above());
        if (address.openShelter()) return lower.isAir() && upper.isAir() && standable(level, door);
        return lower.is(BlockTags.WOODEN_DOORS) && lower.getBlock() instanceof DoorBlock && upper.is(lower.getBlock())
                && lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                && lower.getValue(DoorBlock.FACING) == upper.getValue(DoorBlock.FACING);
    }

    static boolean availableHomeFoot(ServerLevel level, AbstractResident resident, BlockPos feet) {
        if (!usableHomeFoot(level, feet)) return false;
        var body = resident.getBoundingBox().move(feet.getX() + 0.5 - resident.getX(),
                feet.getY() - resident.getY(), feet.getZ() + 0.5 - resident.getZ());
        return level.noCollision(resident, body) && level.getEntities(resident, body,
                other -> other instanceof AbstractResident && other.isAlive()).isEmpty();
    }

    /** 门前落脚点：整块地面，或实际可踩的楼梯顶面（台阶不是整块地面，普通站立判定不收）。 */
    static boolean approachFoot(ServerLevel level, BlockPos feet) {
        if (standable(level, feet)) return true;
        if (!HarvestSite.inside(level, feet)) return false;
        LevelChunk chunk = loaded(level, feet.getX(), feet.getZ());
        if (chunk == null) return false;
        var foot = chunk.getBlockState(feet);
        return foot.getBlock() instanceof StairBlock && foot.getValue(StairBlock.HALF) == Half.BOTTOM
                && foot.getFluidState().isEmpty()
                && chunk.getBlockState(feet.above()).isAir() && chunk.getBlockState(feet.above(2)).isAir();
    }

    static boolean usableHomeFoot(ServerLevel level, BlockPos feet) {
        if (!standable(level, feet)) return false;
        LevelChunk chunk = loaded(level, feet.getX(), feet.getZ());
        for (int above = 2; above <= 10; above++) {
            BlockPos ceiling = feet.above(above);
            var state = chunk.getBlockState(ceiling);
            if (!state.getCollisionShape(level, ceiling).isEmpty()) return true;
        }
        return false;
    }

    static boolean standable(ServerLevel level, BlockPos feet) {
        if (!HarvestSite.inside(level, feet)) return false;
        LevelChunk chunk = loaded(level, feet.getX(), feet.getZ());
        if (chunk == null) return false;
        var foot = chunk.getBlockState(feet);
        var head = chunk.getBlockState(feet.above());
        var ground = chunk.getBlockState(feet.below());
        return foot.getFluidState().isEmpty() && (foot.isAir() || foot.is(Blocks.WHEAT)) && head.isAir()
                && (ground.is(Blocks.FARMLAND) || ground.is(Blocks.DIRT_PATH)
                    || (!ground.is(Blocks.MAGMA_BLOCK) && ground.isFaceSturdy(level, feet.below(), Direction.UP)));
    }

    @Nullable
    private static BlockPos surface(ServerLevel level, int x, int z) {
        LevelChunk chunk = loaded(level, x, z);
        if (chunk == null) return null;
        return new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z);
    }

    @Nullable
    private static LevelChunk loaded(ServerLevel level, int x, int z) {
        return level.getChunkSource().getChunkNow(x >> 4, z >> 4);
    }
}
