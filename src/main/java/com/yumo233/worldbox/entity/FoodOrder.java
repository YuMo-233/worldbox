package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

/** 玩家直接下达的粮食任务，由调用方核验城市权限。 */
public final class FoodOrder {
    private FoodOrder() {}

    private record Report(int owner, java.lang.ref.WeakReference<ResidentBehaviourGoal> hunter,
                          java.lang.ref.WeakReference<ResidentWork> work, ResidentWork.HuntReceipt receipt) {}
    private static final java.util.Map<City, Report> recent = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static String recall(SimControl sim, City city) {
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return "未安排新的出猎，本城没有可核对的派猎记录。";
        var hunter = last.hunter.get();
        var work = last.work.get();
        if (last.receipt.delivered == 0 && !last.receipt.recalled && hunter != null && work != null) {
            hunter.recallHunt(sim, city, work);
        }
        return report(city);
    }

    public static String report(City city) {
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return city.name + "这次进游戏后还没有可核对的派猎记录。";
        if (last.receipt.interrupted) return "已停猎，回程中断，未确认到家。";
        if (last.receipt.arrived) return "已召回，这次出猎的人已回到家。";
        if (last.receipt.inTown) return "已停猎，确认人在城内，未确认到家。";
        if (last.receipt.recalled) return "已停猎并通知回城，尚未确认到家。";
        if (last.receipt.delivered > 0) return city.name + "上次派人打猎，已打到猎物，实际入库 " + last.receipt.delivered + " 份粮。";
        var hunter = last.hunter.get();
        var work = last.work.get();
        if (hunter != null && work != null && hunter.tracking(work)) return "上次派的人还在打猎，暂时没有猎获入库。";
        return "上一次出猎已经结束，没有猎获入库。";
    }

    public static String run(ServerLevel level, SimControl sim, City city, String goal) {
        if (city == null || sim.city(city.id) != city || city.population <= 0) {
            throw new IllegalArgumentException("这座城现在没有可调动的居民，可以改选一座有人住的城。");
        }
        return switch (goal) {
            case "hunt" -> hunt(level, sim, city, false);
            case "farm" -> farm(level, sim, city);
            case "relief" -> {
                int grain = FarmProduction.workField(level, sim, city, false).grain();
                yield grain > 0 ? "已收割本城成熟小麦，" + grain + " 份粮食入库。" : hunt(level, sim, city, true);
            }
            default -> throw new IllegalArgumentException("请说明是要派人打猎、增产，还是先找粮救急。");
        };
    }

    private static String farm(ServerLevel level, SimControl sim, City city) {
        if (!sim.usesPhysicalFood()) {
            throw new IllegalArgumentException("这局没有启用实体农田产粮，可以先派人打猎。");
        }
        var result = FarmProduction.workField(level, sim, city, true);
        var actions = new ArrayList<String>();
        if (result.planted() > 0) actions.add("补种了 " + result.planted() + " 株小麦");
        if (result.grain() > 0) actions.add("收下 " + result.grain() + " 份成熟小麦入库");
        if (result.tended() > 0) actions.add("照料了 " + result.tended() + " 格小麦");
        if (actions.isEmpty()) {
            throw new IllegalArgumentException("本城眼下没有能补种、照料或收割的田。可等田建好或小麦长熟，缺粮也可以先派人打猎。");
        }
        return String.join("，", actions) + "。";
    }

    private static String hunt(ServerLevel level, SimControl sim, City city, boolean relief) {
        var last = recent.get(city);
        if (last != null && last.owner == city.polityId) {
            var hunter = last.hunter.get();
            var work = last.work.get();
            if (hunter != null && work != null && hunter.tracking(work)) return "本城已有一人出猎，未重复派人。";
        }
        double range = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var area = new AABB(city.x - range, level.getMinBuildHeight(), city.z - range,
                city.x + range + 1, level.getMaxBuildHeight(), city.z + range + 1);
        var candidates = new ArrayList<Hunter>();
        for (var resident : level.getEntitiesOfClass(AbstractResident.class, area, r -> r.getCityId() == city.id)) {
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || !behaviour.canOrderHunt(level, sim)) continue;
            var work = ResidentWork.prepareHunt(level, resident, sim, city);
            boolean trained = resident.getJob() == ResidentJob.HUNTER;
            if (trained || work.hasHuntPrey()) candidates.add(new Hunter(behaviour, work, trained));
        }
        candidates.sort(Comparator.comparing((Hunter hunter) -> !hunter.work().hasHuntPrey())
                .thenComparing(hunter -> !hunter.trained()));
        for (var hunter : candidates) {
            if (relief && !hunter.work().hasHuntPrey()) continue;
            if (!hunter.behaviour().orderHunt(level, sim, city, hunter.work())) continue;
            recent.put(city, new Report(city.polityId, new java.lang.ref.WeakReference<>(hunter.behaviour()),
                    new java.lang.ref.WeakReference<>(hunter.work()), hunter.work().receipt));
            String action = hunter.work().hasHuntPrey()
                    ? (hunter.trained() ? "已派猎人追猎" : "已派一位成年居民临时追猎")
                    : "已派猎人去猎场找猎物";
            return (relief ? "眼下没有熟粮可收，" : "") + action + "，打到猎物才会入库。";
        }
        throw new IllegalArgumentException(relief
                ? "眼下没有熟粮可收，也没有能马上追猎的人手和猎物。可等小麦成熟，或等看到猎物再派人。"
                : "眼下没有能安全出猎的居民，或找不到可追猎的动物。可把视角移到城边，等附近安全、猎人空闲后再试。");
    }

    private record Hunter(ResidentBehaviourGoal behaviour, ResidentWork work, boolean trained) {}
}
