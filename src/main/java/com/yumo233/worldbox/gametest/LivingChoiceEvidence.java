package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.yumo233.worldbox.gametest.LivingChoiceGameTest.require;

/** 读取生产工单、库存、施工账本和已加载地块，记录玩家能看到的变化。 */
final class LivingChoiceEvidence {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private final ServerLevel level;
    private final City city;
    private final String group;
    private final Map<Integer, Integer> pickedUp = new HashMap<>();
    private final Map<Building, Integer> firstComplete = new LinkedHashMap<>();
    private final Map<Building, List<Part>> buildingParts = new LinkedHashMap<>();
    private CityLayout.Plan plan;
    private Sample decision;
    private Sample end;
    private long lastLoggedDay = -1;

    LivingChoiceEvidence(ServerLevel level, City city, String group) {
        this.level = level;
        this.city = city;
        this.group = group;
    }

    void trackWood(SimControl sim) {
        for (CivicJob job : sim.civic().jobs()) {
            if (isCityWood(job)) pickedUp.merge(job.id, job.amount + job.delivered, Math::max);
        }
    }

    CivicJob workingJob(SimControl sim) {
        return sim.civic().jobs().stream().filter(job -> isCityWood(job) && job.automatic
                && job.stage == CivicJob.Stage.WORKING && job.assigned()).findFirst().orElse(null);
    }

    void decision(SimControl sim, int tick, CivicJob job) {
        observeBuildings(tick);
        decision = sample(sim, tick);
        if (job == null) {
            LOGGER.info("[living-choice] group={} openingCheckpoint={}", group, decision);
            return;
        }
        LOGGER.info("[living-choice] group={} checkpoint={} woodJob={} worker={} source=({},{},{})",
                group, decision, job.id, job.worker, job.x, job.y, job.z);
    }

    void observe(SimControl sim, int tick) {
        observeBuildings(tick);
        if (sim.day() != lastLoggedDay) {
            lastLoggedDay = sim.day();
            LOGGER.info("[living-choice] group={} daily={}", group, sample(sim, tick));
        }
    }

    void complete(SimControl sim, int tick, boolean pause) {
        observeBuildings(tick);
        end = sample(sim, tick);
        if (pause) {
            require(end.harvested == decision.harvested && end.woodOrders == decision.woodOrders,
                    "停伐后出现了新伐木工单或新采下的木材：" + decision + " / " + end);
            require(end.delivered - decision.delivered <= decision.inTransit, "停伐后入库超过停令时的在途木料");
        }
    }

    Result result() {
        var result = new Result(decision, end, Map.copyOf(firstComplete));
        LOGGER.info("[living-choice] group={} followUp={} firstComplete={}", group,
                change(result), firstComplete);
        return result;
    }

    static void compare(Result control, Result pause) {
        LOGGER.info("[living-choice] compare controlCheckpoint={} pauseCheckpoint={}", control.decision, pause.decision);
        LOGGER.info("[living-choice] compare controlChange={} pauseChange={}", change(control), change(pause));
        require(control.decision.tick == pause.decision.tick && control.decision.day == pause.decision.day
                        && control.decision.trialTime == pause.decision.trialTime
                        && control.decision.wood == pause.decision.wood && control.decision.food == pause.decision.food,
                "两组决策时机或原始库存不一致");
        require(change(control).delivered > change(pause).delivered && change(control).finishedHomes > change(pause).finishedHomes,
                "对照组未在实际木料入库和住宅完工上同时产生差异");
        int delayed = 0;
        int missing = 0;
        for (var entry : control.firstComplete.entrySet()) {
            var building = entry.getKey();
            int controlTick = entry.getValue() - control.decision.tick;
            Integer pauseTick = pause.firstComplete.get(building);
            if (controlTick <= 0) continue;
            if (pauseTick == null) {
                missing++;
                LOGGER.info("[living-choice] building={} controlCompletedAfter={} pauseUnobservedThrough={}",
                        building, controlTick, pause.end.tick - pause.decision.tick);
            } else if (pauseTick - pause.decision.tick > controlTick) {
                delayed++;
                LOGGER.info("[living-choice] building={} controlCompletedAfter={} pauseCompletedAfter={}",
                        building, controlTick, pauseTick - pause.decision.tick);
            }
        }
        LOGGER.info("[living-choice] compare buildingsLater={} buildingsUnobserved={} controlFinish={} pauseFinish={}",
                delayed, missing, control.end, pause.end);
    }

    private boolean isCityWood(CivicJob job) {
        return job.cityId == city.id && job.owner == city.polityId && job.kind == CivicJob.Kind.WOOD;
    }

    private Sample sample(SimControl sim, int tick) {
        var server = level.getServer();
        var town = sim.civic().town(city.id);
        int cargo = sim.civic().jobs().stream().filter(this::isCityWood).filter(CivicJob::active).mapToInt(j -> j.amount).sum();
        var active = sim.civic().jobs().stream().filter(this::isCityWood).filter(CivicJob::active)
                .map(job -> job.id + ":" + job.stage + (job.stopAfterDelivery ? ":返仓即停" : "")).toList();
        var demand = CityBuilder.materialDemand(server, city.id);
        var target = CityBuilder.nextConstruction(server, city.id);
        return new Sample(tick, sim.day(), sim.trialTime(), city.population, city.food, city.wood, city.stone,
                pickedUp.size(), pickedUp.values().stream().mapToInt(Integer::intValue).sum(),
                town == null ? 0 : town.wood, cargo, active, CityBuilder.constructionStage(server, city.id),
                demand, target == null ? null : target.pos(), CityBuilder.placedOf(server, city.id),
                CityBuilder.finishedHomes(server, city.id), List.copyOf(buildingParts.keySet()));
    }

    private void observeBuildings(int tick) {
        var current = CityBuilder.planOf(level.getServer(), city.id);
        if (plan != current) {
            plan = current;
            buildingParts.clear();
            if (plan != null) {
                for (var house : plan.houses()) {
                    addBuilding(new Building("住宅", house.index(), house.minX(), house.minZ()), house.size(), house.floorY());
                }
                for (var annex : plan.annexes()) {
                    addBuilding(new Building("附属建筑", annex.index(), annex.minX(), annex.minZ()), annex.size(), annex.floorY());
                }
            }
        }
        buildingParts.forEach((building, parts) -> {
            if (!firstComplete.containsKey(building) && parts.stream().allMatch(this::landed)) {
                firstComplete.put(building, tick);
            }
        });
    }

    private void addBuilding(Building building, int size, int floor) {
        // 地块内地面以上的可见实体部件。不计地基、门外踏步或挖空的方块。
        var parts = new ArrayList<Part>();
        plan.blocks().forEach((key, state) -> {
            int x = BlockPos.getX(key);
            int z = BlockPos.getZ(key);
            if (!state.isAir() && BlockPos.getY(key) >= floor && x >= building.x && x < building.x + size
                    && z >= building.z && z < building.z + size) {
                parts.add(new Part(BlockPos.of(key), state));
            }
        });
        if (!parts.isEmpty()) buildingParts.put(building, parts);
    }

    private boolean landed(Part part) {
        var pos = part.pos;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && CityBuilder.ownsBlock(level.getServer(), pos)
                && chunk.getBlockState(pos).is(part.state.getBlock());
    }

    private static Change change(Result result) {
        var from = result.decision;
        var to = result.end;
        return new Change(to.woodOrders - from.woodOrders, to.harvested - from.harvested, to.delivered - from.delivered,
                to.wood - from.wood, to.placedBlocks - from.placedBlocks, to.finishedHomes - from.finishedHomes);
    }

    record Result(Sample decision, Sample end, Map<Building, Integer> firstComplete) {}
    private record Sample(int tick, long day, int trialTime, int population, int food, int wood, int stone,
                          int woodOrders, int harvested, int delivered, int inTransit, List<String> activeWood,
                          CityBuilder.Stage stage, CityBuilder.MaterialDemand demand, BlockPos nextBlock,
                          int placedBlocks, int finishedHomes, List<Building> plannedBuildings) {}
    private record Building(String kind, int plot, int x, int z) {}
    private record Part(BlockPos pos, BlockState state) {}
    private record Change(int woodOrders, int harvested, int delivered, int woodStock, int placedBlocks, int finishedHomes) {}
}
