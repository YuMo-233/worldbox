package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Receipt;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Result;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

/** 问策与手动入口共用同一勘察、确认与服务端工单，不用模拟玩家发话。 */
final class TrialOffice {
    private TrialOffice() {}

    static CityInfo home(SimSnapshot board, int self, int target) {
        if (target > 0) {
            CityInfo town = board.city(target);
            if (town != null && town.polityId() == self && town.population() > 0) return town;
            throw new IllegalArgumentException("只能安排本国仍有居民的城市。");
        }
        var own = board.cities().stream().filter(c -> c.polityId() == self && c.population() > 0).toList();
        if (own.size() != 1) throw new IllegalArgumentException("请在办事面板选一座出发城。没有派人。");
        return own.getFirst();
    }

    static List<String> args(PlanBinding.Scope scope, int city, CivicArea point, String topic) {
        if (point != null && !point.point()) throw new IllegalArgumentException("请在地图上点一下目标地块。");
        return List.of(String.valueOf(scope.round()), String.valueOf(scope.polityId()), String.valueOf(city),
                point == null ? "-1" : String.valueOf(point.x0()), point == null ? "-1" : String.valueOf(point.z0()), topic);
    }

    static CompletableFuture<Receipt> send(PlanBinding.Scope scope, String kind, List<String> args) {
        return AdvisorClient.exchange(scope, kind, args).thenApply(result ->
                new Receipt(result.ok() ? Result.ADVANCE : Result.BLOCKED, result.message()));
    }

    static CompletableFuture<Receipt> query(PlanBinding.Scope scope, int city, CivicArea area, String topic) {
        return send(scope, AiActionService.QUERY_TRIAL, args(scope, city, area, topic));
    }

    static PlanConfirm.Orders order(String kind, List<String> args, String title) {
        return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(kind, args)), title);
    }

    static PlanConfirm.Orders preview(PlanBinding.Scope scope, CityInfo city, CivicArea point, String topic, String result) {
        if (result.length() > 256) throw new IllegalArgumentException("勘察结果太长，请重新选点。");
        if (topic.equals("auto")) {
            String[] lines = result.split("\n", 2);
            if (lines.length != 2 || !lines[0].matches("[0-9]+,[0-9]+") || lines[1].isBlank())
                throw new IllegalArgumentException("尚未核实建城落点。");
            String[] pair = lines[0].split(",");
            if (point != null && (point.x0() != Integer.parseInt(pair[0]) || point.z0() != Integer.parseInt(pair[1])))
                throw new IllegalArgumentException("勘察位置不一致，请重新选点。");
            return order(AiActionService.KIND_SETTLE, List.of(pair[0], pair[1], "", String.valueOf(city.id()), result), lines[1]);
        }
        if (!topic.equals("build_mine") || point == null || result.isBlank())
            throw new IllegalArgumentException("需要先在地图上点一处矿脉。");
        var params = new ArrayList<>(args(scope, city.id(), point, topic));
        params.add(result);
        return order(AiActionService.KIND_BUILD_MINE, params, city.name() + " · " + result);
    }

    static CompletableFuture<Receipt> plan(PlanBinding.Scope scope, CityInfo town, CivicArea point, String action,
                                           BooleanSupplier valid) {
        if (!valid.getAsBoolean()) return blocked("操作已过期。");
        if (action.equals("build_mine") && point == null) return blocked("请先在地图上点一处矿脉露头。");
        if (action.equals("expand_field")) return AdvisorClient.offerTrialPlan(scope,
                order(AiActionService.KIND_OPEN_FIELD, args(scope, town.id(), null, action),
                        "在「" + town.name() + "」附近开田，由居民选择有水的空地。需要 1 木材和 1 石料。"), valid);
        if (action.equals("research")) return AdvisorClient.offerTrialPlan(scope,
                order(AiActionService.KIND_DEVELOP_REALM, List.of(String.valueOf(scope.round()), String.valueOf(scope.polityId()),
                        "RESEARCH", String.valueOf(town.id())), "让「" + town.name() + "」优先科研。满足加速条件时会花费余粮。"), valid);
        return query(scope, town.id(), point, action).thenCompose(r -> {
            if (r.result() != Result.ADVANCE) return CompletableFuture.completedFuture(r);
            if (!valid.getAsBoolean()) return blocked("勘察期间目标已变化。没有提交计划。");
            try {
                return AdvisorClient.offerTrialPlan(scope, preview(scope, town, point, action, r.message()), valid);
            } catch (IllegalArgumentException ex) {
                return blocked(ex.getMessage());
            }
        });
    }

    private static CompletableFuture<Receipt> blocked(String message) {
        return CompletableFuture.completedFuture(new Receipt(Result.BLOCKED, message));
    }
}
