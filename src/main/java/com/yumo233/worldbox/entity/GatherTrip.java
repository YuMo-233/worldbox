package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.City;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 近处要走到资源点，连续工作后才能收取。离开视野的城市仍然消耗真实方块。 */
final class GatherTrip {
    enum Kind { WOOD, STONE, ORE }
    enum Result { WORKING, COLLECTED, FAILED }
    static final int MATERIAL_CAPACITY = 4096;

    final AbstractResident worker;
    final Kind kind;
    final BlockPos site;
    final BlockPos foot;
    final boolean housingWood;
    private final BlockState expected;
    private final long started;
    private int strokes;

    GatherTrip(AbstractResident worker, Kind kind, BlockPos site, BlockPos foot, BlockState expected, long now,
               boolean housingWood) {
        this.worker = worker;
        this.kind = kind;
        this.site = site;
        this.foot = foot;
        this.housingWood = housingWood;
        this.expected = expected;
        this.started = now;
    }

    Result advance(ServerLevel level, City city, long day) {
        if (HarvestSite.reserved(level, site)
                || level.getChunkSource().getChunkNow(site.getX() >> 4, site.getZ() >> 4) == null
                || level.getBlockState(site) != expected) return Result.FAILED;
        if (worker != null) {
            if (!worker.canWorkConstruction() || worker.level() != level || worker.getCityId() != city.id
                    || level.getGameTime() - started > 960 || !HarvestSite.standable(level, foot)) return Result.FAILED;
            worker.setConstructionDestination(foot);
            worker.holdTool(kind == Kind.WOOD);
            if (!ConstructionCrewRules.arrived(worker.getX() - foot.getX() - 0.5, worker.getY() - foot.getY(),
                    worker.getZ() - foot.getZ() - 0.5)) {
                strokes = 0;
                return Result.WORKING;
            }
            worker.getLookControl().setLookAt(site.getX() + 0.5, site.getY() + 0.5, site.getZ() + 0.5);
            if (strokes % 10 == 0) {
                worker.swing(InteractionHand.MAIN_HAND);
                worker.gesture(false);
                level.playSound(null, site, expected.getSoundType(level, site, worker).getHitSound(),
                        SoundSource.BLOCKS, 0.6f, 1.0f);
            }
            if (++strokes < (kind == Kind.WOOD ? 40 : 50)) return Result.WORKING;
        }
        if ((kind == Kind.WOOD && city.wood >= MATERIAL_CAPACITY)
                || (kind == Kind.STONE && city.stone >= MATERIAL_CAPACITY)) return Result.FAILED;
        int amount = kind == Kind.ORE ? HarvestSite.mine(level, city, site, expected)
                : HarvestSite.take(level, city, kind == Kind.WOOD, site);
        if (amount <= 0) return Result.FAILED;
        switch (kind) {
            case WOOD -> city.wood = Math.min(MATERIAL_CAPACITY, city.wood + amount);
            case STONE -> city.stone = Math.min(MATERIAL_CAPACITY, city.stone + amount);
            case ORE -> {
                if (expected.is(Blocks.COAL_ORE)) city.coal++;
                else if (expected.is(Blocks.IRON_ORE)) city.iron++;
                else city.diamond++;
            }
        }
        city.lastConstructionCollectionDay = day;
        level.levelEvent(2001, site, Block.getId(expected));
        level.playSound(null, site, expected.getSoundType(level, site, null).getBreakSound(),
                SoundSource.BLOCKS, 0.7f, 0.95f);
        return Result.COLLECTED;
    }

    void release() {
        if (worker != null) worker.clearConstructionDestination();
    }
}
