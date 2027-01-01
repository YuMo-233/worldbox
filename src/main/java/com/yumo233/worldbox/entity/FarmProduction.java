package com.yumo233.worldbox.entity;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** 试玩农田用真实的作物年龄记生长进度，近景收割与日结共用同一次方块状态变更。 */
public final class FarmProduction {
    private static final CropBlock WHEAT = (CropBlock) Blocks.WHEAT;
    private static final int AGE_PER_DAY = 2;
    private static final int GRAIN_PER_CROP = 6;
    private static final int IRRIGATION_REACH = 4;
    // 票据覆盖最慢一整天，避免远田在每次结算前卸载。
    private static final TicketType<ChunkPos> FARM_TICKET =
            TicketType.create("worldbox_farm", Comparator.comparingLong(ChunkPos::toLong), com.yumo233.worldbox.sim.SimControl.TRIAL_DAY_TICKS + 40);

    private FarmProduction() {}

    /** 可耕位在供水和光照持续满足时的日均产粮，用于选址预估。 */
    public static double averageDailyYield(int cropCount) {
        int daysPerHarvest = Math.ceilDiv(WHEAT.getMaxAge(), AGE_PER_DAY);
        return Math.max(0, cropCount) * (double) GRAIN_PER_CROP / daysPerHarvest;
    }

    /** 扫描施工账本已登记的田，只读取已加载世界。远侧农田的票据异步到齐后才开始计产。 */
    public static int harvestDay(ServerLevel level, City city) {
        var server = level.getServer();
        var fields = CityBuilder.farmSlotsOf(server, city.id);
        if (fields.isEmpty()) return 0;
        Set<ChunkPos> requested = new HashSet<>();
        int grain = 0;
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
                    grain += growAndHarvest(level, crop, canalPresent && Math.abs(z - canalZ) <= IRRIGATION_REACH);
                }
            }
        }
        return grain;
    }

    /** 居民只收本城已经落地的田，采收动作使用与日结相同的单株入口。 */
    static int harvestByResident(ServerLevel level, City city, BlockPos crop) {
        var server = level.getServer();
        if (!CityBuilder.ownsFarmCrop(server, city.id, crop)) return 0;
        for (var field : CityBuilder.farmSlotsOf(server, city.id)) {
            if (field.cropY() == crop.getY()
                    && crop.getX() > field.minX() && crop.getX() < field.maxX()
                    && crop.getZ() > field.minZ() && crop.getZ() < field.maxZ()) {
                return take(level, crop);
            }
        }
        return 0;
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
        var chunk = level.getChunkSource().getChunkNow(crop.getX() >> 4, crop.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(crop.below()).is(Blocks.FARMLAND)) return 0;
        var state = chunk.getBlockState(crop);
        if (!state.is(Blocks.WHEAT)) return 0;
        if (irrigated && !WHEAT.isMaxAge(state) && level.getRawBrightness(crop, 0) >= 9) {
            int nextAge = Math.min(WHEAT.getMaxAge(), WHEAT.getAge(state) + AGE_PER_DAY);
            level.setBlock(crop, WHEAT.getStateForAge(nextAge), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        return take(level, crop);
    }

    static int take(ServerLevel level, BlockPos crop) {
        return ResidentWorksites.harvest(level, crop) ? GRAIN_PER_CROP : 0;
    }
}
