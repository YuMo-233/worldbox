package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout.FarmSlot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/** 农夫只在已经施工落地且有本城权属的田上劳动。 */
public final class CivicFarms {
    private static final int REACH = 4;

    private CivicFarms() {}

    public static String expand(ServerLevel level, SimControl sim, City city) {
        return expandResult(level, sim, city).message();
    }

    public static CivicWork.Result expandResult(ServerLevel level, SimControl sim, City city) {
        if (!SandboxDimension.isSandbox(level) || !sim.usesPhysicalFood())
            return CivicWork.Result.blocked("本局没有启用实体农田。");
        if (city == null || sim.city(city.id) != city || city.population <= 0)
            return CivicWork.Result.blocked("这座城没有可组织施工的居民。");
        var book = sim.civic();
        int approved = book.extraFields(city.id);
        String message = CityBuilder.requestFarmExpansion(level, sim, city);
        // Checking a site can load chunks or report a delay. Approval itself adds a field.
        return new CivicWork.Result(book.extraFields(city.id) > approved, message);
    }

    private record Plot(FarmSlot field, BlockPos crop, boolean mature) {}

    static boolean available(ServerLevel level, City city) {
        return !readyPlots(level, city).isEmpty();
    }

    static boolean available(ServerLevel level, City city, CivicJob job) {
        if (job.preferred.isEmpty()) return available(level, city);
        return readyPlots(level, city).stream().anyMatch(plot -> matchesWork(job, plot) && inOrder(job, plot.crop()));
    }

    static String unavailable(ServerLevel level, City city, CivicJob job) {
        if (Action.HARVEST.name().equals(job.preferred)) return "指定范围内暂时没有可收割的成熟小麦。";
        if (Action.SOW.name().equals(job.preferred)) return "指定范围内暂时没有可播种的空田格。";
        return status(level, city);
    }

    public static String status(ServerLevel level, City city) {
        if (city == null || CityBuilder.farmSlotsOf(level.getServer(), city.id).isEmpty()) return "本城没有农田。";
        var plots = readyPlots(level, city);
        long mature = plots.stream().filter(Plot::mature).count();
        long bare = plots.size() - mature;
        if (mature > 0 && bare > 0) return "有 " + mature + " 格熟麦可收，另有 " + bare + " 格可补种。";
        if (mature > 0) return "有 " + mature + " 格成熟小麦可收。";
        if (bare > 0) return "有 " + bare + " 格田可补种，补种暂时没有粮食。";
        for (var field : CityBuilder.farmSlotsOf(level.getServer(), city.id)) {
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    var crop = new BlockPos(x, field.cropY(), z);
                    var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    if (chunk != null && CityBuilder.ownsFarmCrop(level.getServer(), city.id, crop)
                            && chunk.getBlockState(crop).is(Blocks.WHEAT)) return "本城的小麦尚未成熟。";
                }
            }
        }
        return "本城有规划农田，当前没有已就绪的可种作物格，请等施工完成、田块加载或恢复供水。";
    }

    static boolean locate(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var plots = orderPlots(level, sim, city, job);
        var lockedTarget = job.locked ? new BlockPos(job.x, job.y, job.z) : null;
        Plot selected = null;
        BlockPos feet = null;
        int bestScore = Integer.MIN_VALUE;
        for (Plot plot : plots) {
            BlockPos crop = plot.crop();
            if (lockedTarget != null && !crop.equals(lockedTarget)) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos stand = crop.relative(side);
                if (!ResidentWorksites.standable(level, stand)) continue;
                var batch = batch(plots, plot, stand);
                int distance = Math.abs(stand.getX() - city.x) + Math.abs(stand.getZ() - city.z);
                int score = (plot.mature() ? 100_000 : 0) + batch.size() * 32 - distance;
                if (score > bestScore) {
                    selected = plot;
                    feet = stand;
                    bestScore = score;
                }
            }
        }
        if (selected == null) {
            job.reason = available(level, city, job) ? "指定范围内没有空闲且能站到田边的收麦或补种位置。"
                    : unavailable(level, city, job);
            return false;
        }
        job.x = selected.crop().getX();
        job.y = selected.crop().getY();
        job.z = selected.crop().getZ();
        job.footX = feet.getX();
        job.footY = feet.getY();
        job.footZ = feet.getZ();
        job.reason = "";
        return true;
    }

    static int work(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (job.hasCargo()) return 0;
        BlockPos target = new BlockPos(job.x, job.y, job.z);
        BlockPos feet = new BlockPos(job.footX, job.footY, job.footZ);
        var plots = orderPlots(level, sim, city, job);
        var anchor = plots.stream().filter(p -> p.crop().equals(target)).findFirst().orElse(null);
        if (anchor == null || !ResidentWorksites.standable(level, feet) || distance(feet, target) != 1) {
            job.reason = "到场时目标田格已变化，等待重新派工。";
            return 0;
        }
        int grain = 0;
        int planted = 0;
        List<Long> harvested = new ArrayList<>();
        for (Plot plot : batch(plots, anchor, feet)) {
            if (anchor.mature()) {
                long source = plot.crop().asLong();
                int collected = FarmProduction.reap(level, plot.crop());
                if (collected > 0) {
                    harvested.add(source);
                    grain += collected;
                    // 农户收完就地播下保留的种子。缺水、缺光时留下空格，日后再派补种工。
                    FarmProduction.plant(level, plot.field(), plot.crop());
                }
            } else if (FarmProduction.plant(level, plot.field(), plot.crop())) {
                planted++;
            }
        }
        if (grain > 0) job.sourceBlocks = harvested.stream().mapToLong(Long::longValue).toArray();
        job.reason = planted > 0 ? "已实际补种 " + planted + " 格小麦，待成熟后收割。"
                : grain > 0 ? "" : "本次没有收成，田格需要重新核查。";
        return grain;
    }

    private static List<Plot> readyPlots(ServerLevel level, City city) {
        var plots = new ArrayList<Plot>();
        for (var field : CityBuilder.farmSlotsOf(level.getServer(), city.id)) {
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    var crop = new BlockPos(x, field.cropY(), z);
                    if (!CityBuilder.ownsFarmCrop(level.getServer(), city.id, crop)) continue;
                    boolean mature = ResidentWorksites.canHarvest(level, crop);
                    if (mature || FarmProduction.canPlant(level, field, crop)) plots.add(new Plot(field, crop, mature));
                }
            }
        }
        return plots;
    }

    private static List<Plot> orderPlots(ServerLevel level, SimControl sim, City city, CivicJob job) {
        return readyPlots(level, city).stream().filter(plot -> matchesWork(job, plot) && inOrder(job, plot.crop())
                && !reserved(sim, job, plot.crop())).toList();
    }

    private static boolean matchesWork(CivicJob job, Plot plot) {
        if (Action.HARVEST.name().equals(job.preferred)) return plot.mature();
        if (Action.SOW.name().equals(job.preferred)) return !plot.mature();
        return true;
    }

    private static List<Plot> batch(List<Plot> plots, Plot anchor, BlockPos feet) {
        var batch = new ArrayList<Plot>();
        for (Plot plot : plots) {
            if (plot.field().equals(anchor.field()) && plot.mature() == anchor.mature()
                    && distance(feet, plot.crop()) <= REACH) batch.add(plot);
        }
        return batch;
    }

    private static boolean inOrder(CivicJob job, BlockPos crop) {
        return job.area == null || job.area.contains(crop.getX(), crop.getZ());
    }

    private static boolean reserved(SimControl sim, CivicJob job, BlockPos crop) {
        for (CivicJob other : sim.civic().jobs()) {
            if (other.id == job.id || other.kind != CivicJob.Kind.FARM) continue;
            if (other.stage == CivicJob.Stage.RETURNING && other.hasCargo()) {
                for (long source : other.sourceBlocks) {
                    if (source == crop.asLong()) return true;
                }
            }
            if ((other.stage == CivicJob.Stage.OUTBOUND || other.stage == CivicJob.Stage.WORKING)
                    && Math.abs(other.footX - crop.getX()) + Math.abs(other.footY - crop.getY())
                        + Math.abs(other.footZ - crop.getZ()) <= REACH) return true;
        }
        return sim.civic().reserved(crop.getX(), crop.getZ(), job.id);
    }

    private static int distance(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }
}
