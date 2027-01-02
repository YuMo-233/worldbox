package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.entity.CivicHarvest;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FishingShore;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.net.PlayerToolsNetwork.WorkItem;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;

/** 勘察地图中的实物并自动选择出发城，一次确认只派一项。 */
final class MapGather {
    private static final String CHANGED = "出发城或采集目标已变，请重新勘察。";

    record Target(int cityId, int homeX, int homeZ, GatherResource resource,
                  CivicHarvest.Target land, FishingShore.Site fish) {}

    record Plan(int owner, CivicArea area, GatherResource preferred, Target target, BlockPos water) {}

    record Preview(Plan plan, String message, List<WorkItem> jobs) {
        private static Preview refused(String message) { return new Preview(null, message, List.of()); }
    }

    record Outcome(boolean ok, String message) {}

    private MapGather() {}

    static Preview preview(ServerLevel level, SimControl sim, int owner, CivicArea area, GatherResource preferred) {
        if (area == null) return Preview.refused("请在地图上选择采集点或范围。");
        if (!sim.usesPhysicalFood() || level == null || !SandboxDimension.isSandbox(level)) {
            return Preview.refused("当前对局未启用实物采集工单。");
        }
        var cities = sourceCities(sim, owner, area);
        if (cities.isEmpty()) return Preview.refused("所选地点附近没有可出工的本国城市。");
        BlockPos water = null;
        if (area.point()) {
            var chunk = level.getChunkSource().getChunkNow(area.x0() >> 4, area.z0() >> 4);
            if (chunk == null) return Preview.refused("目标地块尚未加载，请靠近后再勘察。");
            water = selectedWater(level, area);
        }
        var resources = candidates(area, preferred, water != null);
        var targets = new ArrayList<Target>();
        for (GatherResource resource : resources) {
            for (City city : cities) {
                var target = inspect(level, sim, city, resource, area, water);
                if (target == null) continue;
                targets.add(target);
                break;
            }
            if (area.point() && !targets.isEmpty()) break;
        }
        if (targets.isEmpty()) {
            return Preview.refused(water != null ? "所选水域没有可按当前方式采集的资源。"
                    : "这里没有本国居民能采集的这类资源。");
        }
        var selected = select(targets);
        if (selected == null) {
            return Preview.refused("请选择伐木或采矿。选区内两种资源均可采集。\n"
                    + String.join("\n", targets.stream().map(target -> label(sim, target)).toList()));
        }
        String label = label(sim, selected);
        var others = targets.stream().filter(target -> target != selected).map(target -> label(sim, target)).toList();
        String message = "确认后安排采集 " + label;
        if (!others.isEmpty()) message += "\n其余发现：" + String.join("、", others);
        return new Preview(new Plan(owner, area, preferred, selected, water), message,
                List.of(new WorkItem(selected.resource().id(), label)));
    }

    static Outcome start(ServerLevel level, SimControl sim, int owner, Plan approved) {
        if (approved == null || approved.owner() != owner) return new Outcome(false, CHANGED);
        var current = preview(level, sim, owner, approved.area(), approved.preferred());
        if (!approved.equals(current.plan())) return new Outcome(false, CHANGED);

        Target target = approved.target();
        City city = sim.city(target.cityId());
        var result = target.resource() == GatherResource.FISH
                ? FoodOrder.fishAtConfirmed(level, sim, city, approved.area(), approved.water(), target.fish())
                : CivicWork.requestConfirmed(level, sim, city, kind(target.resource()), approved.area(), target.land());
        return new Outcome(result.accepted(), result.message());
    }

    static List<GatherResource> candidates(CivicArea area, GatherResource preferred, boolean water) {
        if (area.point() && water) {
            return preferred == null || preferred == GatherResource.FISH ? List.of(GatherResource.FISH) : List.of();
        }
        if (preferred != null) {
            return preferred == GatherResource.FISH && area.point() ? List.of() : List.of(preferred);
        }
        return area.point() ? List.of(GatherResource.WOOD, GatherResource.ORE, GatherResource.STONE, GatherResource.FOOD)
                : List.of(GatherResource.WOOD, GatherResource.ORE, GatherResource.STONE, GatherResource.FOOD, GatherResource.FISH);
    }

    static Target select(List<Target> targets) {
        boolean wood = targets.stream().anyMatch(target -> target.resource() == GatherResource.WOOD);
        boolean ore = targets.stream().anyMatch(target -> target.resource() == GatherResource.ORE);
        return targets.isEmpty() || wood && ore ? null : targets.getFirst();
    }

    static List<City> sourceCities(SimControl sim, int owner, CivicArea area) {
        if (owner <= 0 || sim.polity(owner) == null) return List.of();
        return sim.cities().stream()
                .filter(city -> city.polityId == owner && city.population > 0 && !sim.relocating(city.id))
                .filter(city -> covers(city, area))
                .sorted(Comparator.comparingLong((City city) -> distanceToArea(city, area)).thenComparingInt(city -> city.id))
                .toList();
    }

    private static boolean covers(City city, CivicArea area) {
        var reach = CivicArea.near(city);
        return area.x0() <= reach.x1() && area.z0() <= reach.z1() && area.x1() >= reach.x0() && area.z1() >= reach.z0();
    }

    private static long distanceToArea(City city, CivicArea area) {
        long dx = (long) city.x - Math.clamp(city.x, area.x0(), area.x1());
        long dz = (long) city.z - Math.clamp(city.z, area.z0(), area.z1());
        return dx * dx + dz * dz;
    }

    private static BlockPos selectedWater(ServerLevel level, CivicArea area) {
        if (!area.point()) return null;
        var chunk = level.getChunkSource().getChunkNow(area.x0() >> 4, area.z0() >> 4);
        if (chunk == null) return null;
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, area.x0() & 15, area.z0() & 15);
        var pos = new BlockPos(area.x0(), y, area.z0());
        return chunk.getBlockState(pos).getFluidState().is(FluidTags.WATER) ? pos : null;
    }

    private static Target inspect(ServerLevel level, SimControl sim, City city, GatherResource resource,
                                  CivicArea area, BlockPos water) {
        if (resource == GatherResource.FISH) {
            var site = FoodOrder.inspectFishing(level, sim, city, area, water);
            return site == null ? null : new Target(city.id, city.x, city.z, resource, null, site);
        }
        if (!sim.civic().canPost(city)) return null;
        var site = CivicHarvest.inspect(level, sim, city, kind(resource), area);
        return site == null ? null : new Target(city.id, city.x, city.z, resource, site, null);
    }

    private static CivicJob.Kind kind(GatherResource resource) {
        return switch (resource) {
            case WOOD -> CivicJob.Kind.WOOD;
            case ORE -> CivicJob.Kind.ORE;
            case STONE -> CivicJob.Kind.STONE;
            case FOOD -> CivicJob.Kind.FARM;
            case FISH -> throw new IllegalArgumentException("捕鱼由猎人执行。");
        };
    }

    private static String label(SimControl sim, Target target) {
        String name = sim.city(target.cityId()).name;
        if (target.resource() == GatherResource.FISH) {
            var water = target.fish().shallows();
            return "活鱼（下水点 " + water.getX() + "，" + water.getZ() + "），出发城「" + name + "」";
        }
        var site = target.land();
        return itemName(site.item()) + "（" + site.x() + "，" + site.z() + "），出发城「" + name + "」";
    }

    private static String itemName(String item) {
        return switch (item) {
            case "WOOD" -> "林木";
            case "STONE" -> "石料";
            case "COAL" -> "煤";
            case "IRON" -> "铁";
            case "DIAMOND" -> "钻石";
            case "GRAIN" -> "熟麦";
            default -> item;
        };
    }
}
