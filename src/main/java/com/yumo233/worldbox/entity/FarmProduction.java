package com.yumo233.worldbox.entity;

import java.util.Comparator;
import java.util.HashSet;
import java.util.OptionalInt;
import java.util.Set;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** 试玩农田用真实的作物年龄记生长进度，由居民到田采收。 */
public final class FarmProduction {
    private static final CropBlock WHEAT = (CropBlock) Blocks.WHEAT;
    private static final int AGE_PER_DAY = 2;
    static final int GRAIN_PER_CROP = 6;
    private static final int IRRIGATION_REACH = 4;
    private static final int FIELD_UPDATE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    // 票据覆盖最慢一整天，避免远田在每次结算前卸载。
    private static final TicketType<ChunkPos> FARM_TICKET =
            TicketType.create("worldbox_farm", Comparator.comparingLong(ChunkPos::toLong), com.yumo233.worldbox.sim.SimControl.TRIAL_DAY_TICKS + 40);

    private FarmProduction() {}

    /** 可耕位在供水和光照持续满足时的日均产粮，用于选址预估。 */
    public static double averageDailyYield(int cropCount) {
        return Math.max(0, cropCount) * (double) GRAIN_PER_CROP / daysPerHarvest();
    }

    static int daysPerHarvest() {
        return Math.ceilDiv(WHEAT.getMaxAge(), AGE_PER_DAY);
    }

    static boolean researched(SimControl sim, City city) {
        return sim instanceof SandboxSim sandbox && city.tech >= sandbox.techFoodThreshold();
    }

    static double yieldMultiplier(boolean researched) {
        return researched ? 1 + SimRules.TECH_FOOD_BONUS : 1;
    }

    static long harvestYield(int crops, boolean researched) {
        return Math.round(crops * (double) GRAIN_PER_CROP * yieldMultiplier(researched));
    }

    /** 只计已经铺好、当前能继续种麦的格子。核验需要的区块尚未加载时返回空值。 */
    public static OptionalInt effectiveCropCount(ServerLevel level, City city, Iterable<CityLayout.FarmSlot> fields) {
        int count = 0;
        var server = level.getServer();
        var chunks = level.getChunkSource();
        for (var field : fields) {
            var source = field.waterSource();
            if (source == null) continue;
            if (chunks.getChunkNow(source.getX() >> 4, source.getZ() >> 4) == null) return OptionalInt.empty();
            if (!waterPresent(level, source)) continue;
            for (int cx = (field.minX() + 1) >> 4; cx <= (field.maxX() - 1) >> 4; cx++) {
                for (int cz = (field.minZ() + 1) >> 4; cz <= (field.maxZ() - 1) >> 4; cz++) {
                    if (chunks.getChunkNow(cx, cz) == null) return OptionalInt.empty();
                }
            }
            int canalZ = field.minZ() + field.depth() / 2;
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                if (!hasCanalWater(level, field, x, canalZ)) continue;
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    if (z == canalZ || Math.abs(z - canalZ) > IRRIGATION_REACH) continue;
                    var crop = new BlockPos(x, field.cropY(), z);
                    if (!CityBuilder.ownsFarmCrop(server, city.id, crop)) continue;
                    var chunk = chunks.getChunkNow(x >> 4, z >> 4);
                    var state = chunk.getBlockState(crop);
                    var soil = chunk.getBlockState(crop.below());
                    boolean cultivable = state.isAir() && (soil.is(Blocks.DIRT) || soil.is(Blocks.FARMLAND))
                            || state.is(Blocks.WHEAT) && soil.is(Blocks.FARMLAND);
                    if (cultivable && level.getRawBrightness(crop, 0) >= 9) count++;
                }
            }
        }
        return OptionalInt.of(count);
    }

    /** 扫描施工账本已登记的田，只读取已加载世界。远侧农田的票据异步到齐后才开始计产。 */
    public static void growDay(ServerLevel level, City city) {
        var server = level.getServer();
        var fields = CityBuilder.farmSlotsOf(server, city.id);
        if (fields.isEmpty()) return;
        Set<ChunkPos> requested = new HashSet<>();
        for (var field : fields) {
            BlockPos water = field.waterSource();
            boolean sourcePresent = waterPresent(level, water);
            int canalZ = field.minZ() + field.depth() / 2;
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                boolean canalPresent = sourcePresent && hasCanalWater(level, field, x, canalZ);
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    BlockPos crop = new BlockPos(x, field.cropY(), z);
                    if (!CityBuilder.ownsFarmCrop(server, city.id, crop)) continue;
                    request(level, requested, crop);
                    if (water != null) request(level, requested, water);
                    boolean irrigated = canalPresent && Math.abs(z - canalZ) <= IRRIGATION_REACH;
                    growAndHarvest(level, crop, irrigated, false);
                }
            }
        }
    }

    private static void request(ServerLevel level, Set<ChunkPos> requested, BlockPos crop) {
        var chunkPos = new ChunkPos(crop);
        if (requested.add(chunkPos)) level.getChunkSource().addRegionTicket(FARM_TICKET, chunkPos, 1, chunkPos);
    }

    static boolean waterPresent(ServerLevel level, BlockPos water) {
        if (water == null) return false;
        var fluid = loadedFluid(level, water);
        return fluid.is(FluidTags.WATER) && fluid.isSource();
    }

    /** 田内渠水可流动；一格被堵时，四格以内的同一渠段仍能灌溉。 */
    static boolean hasCanalWater(ServerLevel level, CityLayout.FarmSlot field, int x, int canalZ) {
        int fromX = Math.max(field.minX() + 1, x - IRRIGATION_REACH);
        int toX = Math.min(field.maxX() - 1, x + IRRIGATION_REACH);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int channelX = fromX; channelX <= toX; channelX++) {
            if (loadedFluid(level, pos.set(channelX, field.cropY() - 1, canalZ)).is(FluidTags.WATER)) return true;
        }
        return false;
    }

    private static FluidState loadedFluid(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? Fluids.EMPTY.defaultFluidState() : chunk.getFluidState(pos);
    }

    static int growAndHarvest(ServerLevel level, BlockPos crop, boolean irrigated) {
        return growAndHarvest(level, crop, irrigated, true);
    }

    static int growAndHarvest(ServerLevel level, BlockPos crop, boolean irrigated, boolean harvest) {
        var chunk = level.getChunkSource().getChunkNow(crop.getX() >> 4, crop.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(crop.below()).is(Blocks.FARMLAND)) return 0;
        var state = chunk.getBlockState(crop);
        if (!state.is(Blocks.WHEAT)) return 0;
        if (irrigated && !WHEAT.isMaxAge(state) && level.getRawBrightness(crop, 0) >= 9) {
            int nextAge = Math.min(WHEAT.getMaxAge(), WHEAT.getAge(state) + AGE_PER_DAY);
            level.setBlock(crop, WHEAT.getStateForAge(nextAge), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        return harvest ? take(level, crop) : 0;
    }

    /** 可预派工的麦子，收割时仍须按实际年龄重新查验。 */
    static boolean nearlyRipe(ServerLevel level, BlockPos crop) {
        var chunk = level.getChunkSource().getChunkNow(crop.getX() >> 4, crop.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(crop.below()).is(Blocks.FARMLAND)) return false;
        var state = chunk.getBlockState(crop);
        return state.is(Blocks.WHEAT) && !WHEAT.isMaxAge(state)
                && WHEAT.getAge(state) + AGE_PER_DAY >= WHEAT.getMaxAge() && level.getRawBrightness(crop, 0) >= 9;
    }

    static boolean canPlant(ServerLevel level, CityLayout.FarmSlot field, BlockPos crop) {
        var chunk = level.getChunkSource().getChunkNow(crop.getX() >> 4, crop.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(crop).isAir()) return false;
        BlockState soil = chunk.getBlockState(crop.below());
        int canalZ = field.minZ() + field.depth() / 2;
        return (soil.is(Blocks.FARMLAND) || soil.is(Blocks.DIRT))
                && Math.abs(crop.getZ() - canalZ) <= IRRIGATION_REACH
                && waterPresent(level, field.waterSource()) && hasCanalWater(level, field, crop.getX(), canalZ)
                && level.getRawBrightness(crop, 0) >= 9;
    }

    static boolean plant(ServerLevel level, CityLayout.FarmSlot field, BlockPos crop) {
        if (!canPlant(level, field, crop)) return false;
        BlockPos ground = crop.below();
        if (level.getBlockState(ground).is(Blocks.DIRT) && !level.setBlock(ground,
                Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7), FIELD_UPDATE)) return false;
        return level.setBlock(crop, WHEAT.defaultBlockState(), FIELD_UPDATE);
    }

    static int reap(ServerLevel level, BlockPos crop) {
        if (!ResidentWorksites.canHarvest(level, crop)) return 0;
        BlockState mature = level.getBlockState(crop);
        if (!level.setBlock(crop, Blocks.AIR.defaultBlockState(), FIELD_UPDATE)) return 0;
        level.levelEvent(2001, crop, Block.getId(mature));
        return GRAIN_PER_CROP;
    }

    static int take(ServerLevel level, BlockPos crop) {
        return ResidentWorksites.harvest(level, crop) ? GRAIN_PER_CROP : 0;
    }
}
