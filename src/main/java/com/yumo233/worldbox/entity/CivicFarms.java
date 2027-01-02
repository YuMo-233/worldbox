package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout.FarmSlot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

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

    private record Plot(FarmSlot field, BlockPos crop, boolean mature, boolean scouting) {}
    record Stand(BlockPos crop, BlockPos feet, int score) {
        void select(CivicJob job) {
            job.x = crop.getX();
            job.y = crop.getY();
            job.z = crop.getZ();
            job.footX = feet.getX();
            job.footY = feet.getY();
            job.footZ = feet.getZ();
            job.reason = "";
        }
    }

    record Worksites(Map<BlockPos, Stand> harvest, Map<BlockPos, Stand> upcoming, Map<BlockPos, Stand> sow) {
        Stand find(BlockPos departure, Predicate<BlockPos> allowed,
                   BiFunction<BlockPos, Set<BlockPos>, BlockPos> pathEnd) {
            for (var stands : List.of(harvest, upcoming, sow)) {
                Stand stand = reachableStand(departure, stands, allowed, pathEnd);
                if (stand != null) return stand;
            }
            return null;
        }
    }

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
        var selected = worksites(level, sim, city, job).find(null, feet -> true, (focus, candidates) -> null);
        if (selected == null) {
            job.reason = available(level, city, job) ? "指定范围内没有空闲且能站到田边的收麦或补种位置。"
                    : unavailable(level, city, job);
            return false;
        }
        selected.select(job);
        return true;
    }

    static Worksites worksites(ServerLevel level, SimControl sim, City city, CivicJob job) {
        boolean scout = job.automatic && Action.HARVEST.name().equals(job.preferred);
        var plots = orderPlots(level, sim, city, job, scout);
        var lockedTarget = job.locked ? new BlockPos(job.x, job.y, job.z) : null;
        Map<BlockPos, Stand> harvest = new HashMap<>();
        Map<BlockPos, Stand> upcoming = new HashMap<>();
        Map<BlockPos, Stand> sow = new HashMap<>();
        for (Plot plot : plots) {
            BlockPos crop = plot.crop();
            if (lockedTarget != null && !crop.equals(lockedTarget)) continue;
            for (BlockPos search : workFeet(crop)) {
                BlockPos feet = search.immutable();
                if (distance(feet, crop) > REACH || !canWorkFrom(level, feet, crop)) continue;
                if (sim.foreignProtected(city.polityId, feet.getX(), feet.getZ())) continue;
                var candidates = plot.mature() ? harvest : plot.scouting() ? upcoming : sow;
                int score = (int) plots.stream().filter(other -> canBatch(plot, feet, other)).count() * 32
                        - Math.abs(feet.getX() - city.x) - Math.abs(feet.getZ() - city.z);
                var prior = candidates.get(feet);
                if (prior == null || score > prior.score()) {
                    candidates.put(feet, new Stand(crop, feet, score));
                }
            }
        }
        return new Worksites(harvest, upcoming, sow);
    }

    static Iterable<BlockPos> workFeet(BlockPos crop) {
        return BlockPos.withinManhattan(crop, REACH, 1, REACH);
    }

    private static Stand reachableStand(BlockPos departure, Map<BlockPos, Stand> stands, Predicate<BlockPos> allowed,
                                        BiFunction<BlockPos, Set<BlockPos>, BlockPos> pathEnd) {
        var order = Comparator.comparingInt(Stand::score).reversed().thenComparing(Stand::feet);
        var candidates = new HashMap<BlockPos, Stand>();
        stands.forEach((feet, stand) -> { if (allowed.test(feet)) candidates.put(feet, stand); });
        var preferred = candidates.values().stream().min(order).orElse(null);
        if (preferred == null || departure == null) return preferred;
        var feet = pathEnd.apply(preferred.feet(), candidates.keySet());
        if (feet == null) {
            // 搜索有步数上限。最佳脚位那侧走不通时，再从出发点就近找田边入口。
            var near = candidates.values().stream().min(Comparator
                    .comparingInt((Stand stand) -> distance(departure, stand.feet())).thenComparing(order)).orElseThrow();
            if (!near.feet().equals(preferred.feet())) feet = pathEnd.apply(near.feet(), candidates.keySet());
        }
        return feet == null ? null : candidates.get(feet);
    }

    private static boolean canWorkFrom(ServerLevel level, BlockPos feet, BlockPos crop) {
        return (ResidentWorksites.standable(level, feet) || HarvestSite.standable(level, feet))
                && CivicRemoteRoute.clearLine(level, Vec3.atBottomCenterOf(feet).add(0, 1.5, 0),
                        Vec3.atBottomCenterOf(crop).add(0, 0.5, 0));
    }

    static int work(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (job.hasCargo()) return 0;
        BlockPos target = new BlockPos(job.x, job.y, job.z);
        BlockPos feet = new BlockPos(job.footX, job.footY, job.footZ);
        var plots = orderPlots(level, sim, city, job, false);
        var anchor = plots.stream().filter(p -> p.crop().equals(target)).findFirst().orElse(null);
        if (anchor == null || distance(feet, target) > REACH || !canWorkFrom(level, feet, target)) {
            job.reason = "到场时目标田格已变化，等待重新派工。";
            return 0;
        }
        int planted = 0;
        List<Long> harvested = new ArrayList<>();
        List<Long> replanted = new ArrayList<>();
        for (Plot plot : plots) {
            if (!canBatch(anchor, feet, plot) || !canWorkFrom(level, feet, plot.crop())) continue;
            if (anchor.mature()) {
                long source = plot.crop().asLong();
                if (FarmProduction.reap(level, plot.crop()) > 0) {
                    harvested.add(source);
                    // 农户收完就地播下保留的种子。缺水、缺光时留下空格，日后再派补种工。
                    if (FarmProduction.plant(level, plot.field(), plot.crop())) replanted.add(source);
                }
            } else if (FarmProduction.plant(level, plot.field(), plot.crop())) {
                planted++;
            }
        }
        int grain = 0;
        if (!harvested.isEmpty()) {
            job.sourceBlocks = harvested.stream().mapToLong(Long::longValue).toArray();
            job.replantedBlocks = replanted.stream().mapToLong(Long::longValue).toArray();
            job.researchedHarvest = FarmProduction.researched(sim, city);
            grain = Math.toIntExact(FarmProduction.harvestYield(harvested.size(), job.researchedHarvest));
        }
        job.reason = planted > 0 ? "已实际补种 " + planted + " 格小麦，待成熟后收割。"
                : grain > 0 ? "" : "本次没有收成，田格需要重新核查。";
        return grain;
    }

    private static List<Plot> readyPlots(ServerLevel level, City city) {
        return readyPlots(level, city, false);
    }

    private static List<Plot> readyPlots(ServerLevel level, City city, boolean scout) {
        var plots = new ArrayList<Plot>();
        for (var field : CityBuilder.farmSlotsOf(level.getServer(), city.id)) {
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    var crop = new BlockPos(x, field.cropY(), z);
                    if (!CityBuilder.ownsFarmCrop(level.getServer(), city.id, crop)) continue;
                    boolean mature = ResidentWorksites.canHarvest(level, crop);
                    // 只在去程规划中预留临熟地块。实际动手和库存只认现场成熟麦。
                    if (!mature && scout && FarmProduction.nearlyRipe(level, crop)
                            && FarmProduction.waterPresent(level, field.waterSource())
                            && FarmProduction.hasCanalWater(level, field, x, field.minZ() + field.depth() / 2)) {
                        plots.add(new Plot(field, crop, false, true));
                        continue;
                    }
                    if (mature || FarmProduction.canPlant(level, field, crop)) plots.add(new Plot(field, crop, mature, false));
                }
            }
        }
        return plots;
    }

    private static List<Plot> orderPlots(ServerLevel level, SimControl sim, City city, CivicJob job, boolean scout) {
        return readyPlots(level, city, scout).stream().filter(plot -> matchesWork(job, plot) && inOrder(job, plot.crop())
                && !reserved(sim, job, plot.crop())).toList();
    }

    private static boolean matchesWork(CivicJob job, Plot plot) {
        if (Action.HARVEST.name().equals(job.preferred)) return plot.mature() || plot.scouting();
        if (Action.SOW.name().equals(job.preferred)) return !plot.mature() && !plot.scouting();
        return true;
    }

    private static boolean canBatch(Plot anchor, BlockPos feet, Plot plot) {
        return plot.field().equals(anchor.field()) && plot.mature() == anchor.mature()
                && plot.scouting() == anchor.scouting()
                && distance(feet, plot.crop()) <= REACH;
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
            // 重叠的作业范围归先到场的工人收割，其他人已锁定的目标格仍由下方逐格预约保护。
            if (!job.locked && (other.stage == CivicJob.Stage.OUTBOUND || other.stage == CivicJob.Stage.WORKING)
                    && Math.abs(other.footX - crop.getX()) + Math.abs(other.footY - crop.getY())
                        + Math.abs(other.footZ - crop.getZ()) <= REACH) return true;
        }
        return sim.civic().reserved(crop.getX(), crop.getZ(), job.id);
    }

    private static int distance(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }
}
