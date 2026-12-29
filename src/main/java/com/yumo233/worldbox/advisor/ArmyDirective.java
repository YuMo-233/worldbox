package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.Stance;

/** 服务端保存下令时的目标所属国，执行前复核。驻守没有目标，不能受外交关系限制。 */
record ArmyDirective(int armyId, int targetCityId, int targetPolityId, ArmyOrderMode mode) {
    static ArmyDirective parse(SimControl sim, int polityId, List<String> args) {
        if (args.isEmpty() || args.size() > 3) {
            throw new IllegalArgumentException("调兵需要军队编号，可指定目标城和军令类型");
        }
        int armyId = number(args.get(0), "军队编号", 1);
        String rawTarget = args.size() == 1 ? null : args.get(1);
        int targetId = rawTarget == null || rawTarget.isBlank() ? 0 : number(rawTarget, "目标城编号", 0);
        var guard = ArmyOrderMode.Guard.decode(targetId, args.size() == 3 ? args.get(2) : null);
        if ((targetId == 0) != (guard.mode() == ArmyOrderMode.HOLD)) {
            throw new IllegalArgumentException("原地驻守目标须为 0，行军须指定正整数城号");
        }
        City target = targetId == 0 ? null : sim.city(targetId);
        int targetOwner = guard.expectedPolityId();
        if (targetOwner == 0 && target != null) targetOwner = target.polityId;
        ArmyDirective order = new ArmyDirective(armyId, targetId, targetOwner, guard.mode());
        String problem = order.problem(sim, polityId);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        return order;
    }

    private static int number(String raw, String label, int min) {
        if (raw != null) {
            try {
                int id = Integer.parseInt(raw.trim());
                if (id >= min) {
                    return id;
                }
            } catch (NumberFormatException ignored) {
                // 与越界编号使用同一条回执。
            }
        }
        throw new IllegalArgumentException(label + "不合法：" + raw);
    }

    String problem(SimControl sim, int polityId) {
        Army army = sim.army(armyId);
        if (army == null || army.strength <= 0) {
            return "军队 #" + armyId + " 不存在或已无兵力";
        }
        if (army.polityId != polityId || polityId <= 0 || sim.polity(polityId) == null) {
            return "军队 #" + armyId + " 不是你的，不能调动";
        }
        if (targetCityId == 0) {
            return null;
        }
        City target = sim.city(targetCityId);
        if (target == null || sim.polity(target.polityId) == null) {
            return "目标城 #" + targetCityId + " 或所属王国已不存在";
        }
        String name = "目标城 #" + targetCityId + "「" + target.name + "」";
        if (target.polityId != targetPolityId) {
            return name + "已易主，现在属于王国 #" + target.polityId + "，请重新确认目标";
        }
        if (mode.friendly()) {
            if (target.polityId != polityId) {
                return name + "已不属于你的王国，不能" + (mode == ArmyOrderMode.RETURN_HOME ? "撤回" : "增援");
            }
            if (mode == ArmyOrderMode.RETURN_HOME && targetCityId != army.homeCityId) {
                return name + "不是军队 #" + armyId + " 的母城";
            }
            return null;
        }
        if (target.polityId == polityId) {
            return name + "已经是自己的了，不能进攻";
        }
        Stance stance = sim.stance(polityId, targetPolityId);
        if (sim.isInTruce(polityId, targetPolityId) || stance == Stance.TRUCE) {
            int days = sim.truceDaysLeft(polityId, targetPolityId);
            return name + "处于停战期" + (days > 0 ? "，还剩 " + days + " 天" : "") + "，不能出兵";
        }
        int alliance = sim.allianceId(polityId);
        if (stance == Stance.ALLIANCE || (alliance > 0 && alliance == sim.allianceId(targetPolityId))) {
            return name + "属于盟友，不能直接进攻";
        }
        if (stance == Stance.VASSAL || sim.polity(polityId).vassalOf == targetPolityId
                || sim.polity(targetPolityId).vassalOf == polityId) {
            return name + "与我方有附庸关系，不能直接进攻";
        }
        return null;
    }

    String label(SimControl sim) {
        return "让军队 #" + armyId + " " + mode.label(targetCityId)
                + (targetCityId == 0 ? "" : "「" + sim.city(targetCityId).name + "」");
    }

    PendingOrders.Outcome execute(SimControl sim, int polityId) {
        return execute(sim, polityId, null);
    }

    PendingOrders.Outcome execute(SimControl sim, int polityId, UUID playerId) {
        PendingOrders.Outcome result = applyRoute(sim, polityId);
        if (!result.ok() || (mode != ArmyOrderMode.HOLD && mode != ArmyOrderMode.RETURN_HOME)) return result;
        int cancelled = PendingOrders.cancelArmyOrders(sim, playerId, polityId, armyId);
        return cancelled == 0 ? result : PendingOrders.Outcome.ok(result.message()
                + "，已取消该军队的 " + cancelled + " 条待执行军令");
    }

    private PendingOrders.Outcome applyRoute(SimControl sim, int polityId) {
        String problem = problem(sim, polityId);
        if (problem != null) {
            return PendingOrders.Outcome.fail(problem);
        }
        try {
            sim.orderArmy(armyId, targetCityId);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return PendingOrders.Outcome.fail("军队 #" + armyId + " 未能接令：" + e.getMessage());
        }
        Army army = sim.army(armyId);
        if (army == null || army.targetCityId != targetCityId || army.marching != (targetCityId != 0)
                || army.reinforcing != mode.friendly()) {
            return PendingOrders.Outcome.fail("军队 #" + armyId + " 状态与军令不符，未确认生效，请核对战况");
        }
        String unit = "军队 #" + armyId + "（" + army.strength + " 兵）";
        if (targetCityId == 0) {
            return PendingOrders.Outcome.ok(unit + "已在 (" + army.x + "," + army.z + ") 原地驻守");
        }
        City city = sim.city(targetCityId);
        int distance = Math.max(Math.abs(army.x - city.x), Math.abs(army.z - city.z));
        int speed = Math.max(1, sim.marchSpeed());
        int days = Math.max(1, Math.ceilDiv(distance, speed));
        if (mode.friendly()) {
            String destination = (mode == ArmyOrderMode.RETURN_HOME ? "已奉命撤回母城" : "已奉命增援城")
                    + " #" + targetCityId + "「" + city.name + "」";
            return PendingOrders.Outcome.ok(unit + destination + "，预计约 " + days + " 天，尚未抵达");
        }
        return PendingOrders.Outcome.ok(unit + "已向城 #" + targetCityId + "「" + city.name + "」行军，约 "
                + days + " 天后接敌。守军 " + city.troops + "，城墙 " + city.walls + " 级，尚未结算战果");
    }
}
