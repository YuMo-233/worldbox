package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.entity.CivicFarms;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.sim.*;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import net.minecraft.server.level.ServerLevel;

/** 点位取自玩家发送时的选择，动作和权限只由服务器裁定。 */
final class CivicOrders {
    static final String KIND = "civic_orders_v1";
    private CivicOrders() {}

    static List<String> pack(int round, int owner, int city, String words, CivicArea site) {
        var args = new ArrayList<>(List.of(Integer.toString(round), Integer.toString(owner),
                Integer.toString(city), words));
        if (site != null) args.addAll(List.of(site.source(), Integer.toString(site.x0()),
                Integer.toString(site.z0()), Integer.toString(site.x1()), Integer.toString(site.z1())));
        return args;
    }

    private static CivicArea area(List<String> args, int size) {
        if (args.size() == 4) return null;
        var a = new CivicArea(args.get(4), Integer.parseInt(args.get(5)), Integer.parseInt(args.get(6)),
                Integer.parseInt(args.get(7)), Integer.parseInt(args.get(8)));
        if (a.source().equals("NEAR") || a.x0() < 0 || a.z0() < 0 || a.x1() >= size || a.z1() >= size)
            throw new IllegalArgumentException("选点不在当前沙盘内，请在地图上重新标点。");
        return a;
    }

    static String run(ServerLevel level, SimControl sim, int owner, int round, List<String> args) {
        if (!sim.usesPhysicalFood() || level == null || sim.ending() != null
                || args.size() != 4 && args.size() != 9 || !args.get(0).equals(Integer.toString(round))
                || !args.get(1).equals(Integer.toString(owner))) throw new IllegalArgumentException("对局已变化，未下令。");
        int selected = Integer.parseInt(args.get(2));
        String words = args.get(3);
        var site = area(args, sim.size());
        var actions = CivicIntent.parse(words);
        if (actions.isEmpty() || actions.size() > 8) return "请分开说明这次要做的事。";
        var lines = new java.util.LinkedHashSet<String>();
        for (var part : actions) {
            try {
                switch (part.action()) {
                    case CLARIFY -> lines.add(part.clause());
                    case HOLD, RESUME -> {
                        var realm = sim.polity(owner);
                        realm.expansionPaused = part.action() == CivicIntent.Action.HOLD;
                        boolean onRoad = sim.armies().stream().anyMatch(a -> a.polityId == owner && a.settling);
                        lines.add(realm.expansionPaused ? "已暂停外出建城。" + (onRoad ? "在途开拓队未召回。" : "")
                                : "已允许外出建城，条件合适才出发。");
                    }
                    default -> {
                        var city = PlayerGoals.home(sim, owner, part.clause(), selected);
                        if (city == null || city.polityId != owner || city.population < 1) {
                            lines.add("没有找到可用的本国出发城。");
                        } else lines.add(act(level, sim, city, site, part));
                    }
                }
            } catch (IllegalArgumentException e) {
                lines.add(e.getMessage());
            }
        }
        return String.join("\n", lines);
    }

    private static String act(ServerLevel level, SimControl sim, City city, CivicArea site, CivicIntent.Part part) {
        var book = sim.civic();
        String clause = part.clause();
        return switch (part.action()) {
            case STATUS, ADVICE -> report(level, sim, city, clause, part.action() == CivicIntent.Action.ADVICE);
            case HUNT_REPORT -> FoodOrder.report(sim, city);
            case INDUSTRY, RESUME_INDUSTRY -> {
                var town = book.manage(city);
                town.industry = true;
                town.stopOre = false;
                yield city.name + "会持续安排煤铁开采，粮食紧张时先保口粮。";
            }
            case STOP_INDUSTRY -> {
                book.manage(city).industry = false;
                yield "已暂停工业发展。" + CivicWork.stop(level, sim, city, Kind.ORE, true);
            }
            case STOP_ORE, STOP_WOOD -> {
                boolean ore = part.action() == CivicIntent.Action.STOP_ORE;
                var town = book.manage(city);
                if (ore) town.stopOre = true; else town.stopWood = true;
                yield CivicWork.stop(level, sim, city, ore ? Kind.ORE : Kind.WOOD, false);
            }
            case STOP_HUNT -> {
                book.manage(city).stopHunt = true;
                yield FoodOrder.recall(sim, city);
            }
            case HUNT -> {
                book.manage(city).stopHunt = false;
                yield FoodOrder.run(level, sim, city, "hunt");
            }
            case RELIEF -> CivicWork.requestFood(level, sim, city, true);
            case EXPAND_FIELD -> {
                if (site != null) yield "指定地块不能自动改作农田，请说明是否允许在城边另选水源。";
                book.manage(city);
                yield CivicFarms.expand(level, sim, city);
            }
            case FARM, HARVEST -> CivicWork.request(level, sim, city, Kind.FARM, site, clause);
            case ORE, WOOD -> {
                if (site == null && clause.matches(".*(?:那片|这片|这里|那个地方|这个地方|点选|点击|圈选|标点|照片|图中|选中|坐标).*"))
                    yield "还没有确定目标，请点选具体位置。";
                yield CivicWork.request(level, sim, city, part.action() == CivicIntent.Action.ORE ? Kind.ORE : Kind.WOOD, site, clause);
            }
            default -> throw new IllegalArgumentException("还缺少可执行的安排。");
        };
    }

    private static String report(ServerLevel level, SimControl sim, City city, String question, boolean advice) {
        var t = sim.civic().town(city.id);
        var result = new StringBuilder(city.name).append("存粮 ").append(AdvisorContext.foodAmount(city.food))
                .append("，木材 ").append(city.wood).append("，煤 ").append(city.coal).append("，铁 ").append(city.iron)
                .append("。 ").append(sim.polity(city.polityId).expansionPaused ? "已暂停外出建城。" : "允许外出建城。");
        if (t != null && t.owner == city.polityId) {
            if (t.industry) result.append(t.stopOre ? "工业采矿已叫停。" : t.conserve ? "暂缓工业采矿，优先保粮。" : "工业发展中。");
            result.append("累计交回煤 ").append(t.coal).append("、铁 ").append(t.iron).append("、钻石 ").append(t.diamond)
                    .append("、木材 ").append(t.wood).append("、粮食 ").append((long) t.grain + t.game).append("。");
            if (!t.issue.isBlank()) result.append(t.issue);
            var recent = sim.civic().jobs().stream().filter(j -> j.owner == city.polityId && j.cityId == city.id)
                    .sorted(java.util.Comparator.comparing((CivicJob j) -> !j.active()).thenComparing(j -> j.automatic)
                            .thenComparingInt(j -> -j.id)).limit(3).toList();
            for (var job : recent) result.append("\n").append(CivicWork.describe(job));
        }
        if (question.matches(".*(?:猎人|打猎|出猎|猎获).*")) result.append(FoodOrder.report(sim, city));
        if (advice || question.matches(".*(?:攒粮|救荒|种田|收麦|怎么|农田).*")) {
            result.append("\n").append(CivicFarms.status(level, city));
            if (PlayerGoals.mentionsWood(question)) result.append("伐木只能补充木材，不能直接补粮。");
            if (FoodOrder.hunting(sim, city)) result.append(FoodOrder.report(sim, city));
            result.append("本次只查情况，未派人。");
        }
        return result.toString();
    }
}
