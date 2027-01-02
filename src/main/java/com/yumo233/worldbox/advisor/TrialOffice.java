package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Receipt;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Result;
import com.yumo233.worldbox.build.CityBuilder.Stage;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.DevelopmentFocus;

/** 问策与手动入口共用同一勘察、确认与服务端工单，不用模拟玩家发话。 */
final class TrialOffice {
    private static final Pattern LANDING = Pattern.compile("(0|[1-9][0-9]{0,9}),(0|[1-9][0-9]{0,9})");

    private TrialOffice() {}

    /** 小窗卡片只列出动作与对象，详情和聊天仍展示完整预览。 */
    static String cardTitle(PlanConfirm.Stashed action, String detail) {
        if (!(action instanceof PlanConfirm.Orders orders) || orders.orders().size() != 1) return detail;
        var step = orders.orders().getFirst();
        var args = step.args();
        return switch (step.kind()) {
            case AiActionService.KIND_BUILD_MINE -> args.size() == 7
                    ? "城 #" + args.get(2) + " 建矿场（" + args.get(3) + "，" + args.get(4) + "）" : detail;
            case AiActionService.KIND_SETTLE -> args.size() == 5
                    ? "母城 #" + args.get(3) + " 开拓（" + args.get(0) + "，" + args.get(1) + "）" : detail;
            case AiActionService.KIND_OPEN_FIELD -> args.size() == 6 ? "城 #" + args.get(2) + " 开新田" : detail;
            case AiActionService.KIND_DEVELOP_REALM -> args.size() == 4 && args.get(2).equals(DevelopmentFocus.RESEARCH.name())
                    && args.get(3).matches("[1-9][0-9]*") && detail.length() > 32 ? "城 #" + args.get(3) + " 优先科研" : detail;
            default -> detail;
        };
    }

    static CityInfo home(SimSnapshot board, int self, int target) {
        if (target > 0) {
            CityInfo town = board.city(target);
            if (town != null && town.polityId() == self && town.population() > 0) return town;
            throw new IllegalArgumentException("只能安排本国仍有居民的城市。");
        }
        var own = board.cities().stream().filter(c -> c.polityId() == self && c.population() > 0).toList();
        if (own.size() != 1) throw new IllegalArgumentException("请在地图选一座本国出发城，或说清城名。没有派人。");
        return own.getFirst();
    }

    static List<String> args(PlanBinding.Scope scope, int city, CivicArea point, String topic) {
        if (city <= 0) throw new IllegalArgumentException("请指定一座有居民的本国城市。");
        checkPoint(point);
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
        checkCity(scope, city);
        checkPoint(point);
        if (result == null || result.isBlank()) throw new IllegalArgumentException("服务端还没有给出勘察预览。");
        if (result.length() > AiActionPayload.MAX_ARG_CHARS) {
            throw new IllegalArgumentException("勘察结果太长，无法绑定确认单。");
        }
        if (topic.equals("auto")) return colonyPreview(city, point, result);
        if (!topic.equals("build_mine")) throw new IllegalArgumentException("不认识的试玩建设动作。");
        if (point == null) throw new IllegalArgumentException("请先在地图上点一处矿脉露头。");
        String outcrop = "矿场建造预览。绑定露头（" + point.x0() + "，" + point.z0() + "），工棚基座（";
        if (!result.startsWith(outcrop)) throw new IllegalArgumentException("矿场预览与标记不符，请重新勘察。");
        var params = new ArrayList<>(args(scope, city.id(), point, topic));
        params.add(result);
        return order(AiActionService.KIND_BUILD_MINE, params, cityLabel(city) + " · " + result);
    }

    private static PlanConfirm.Orders colonyPreview(CityInfo city, CivicArea point, String result) {
        String[] lines = result.split("\n", 2);
        var landing = LANDING.matcher(lines[0]);
        if (lines.length != 2 || !landing.matches() || !lines[1].startsWith("开拓预览。")) {
            throw new IllegalArgumentException("尚未核实建城落点。");
        }
        String x = landing.group(1);
        String z = landing.group(2);
        if (Long.parseLong(x) > Integer.MAX_VALUE || Long.parseLong(z) > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("勘察回执里的建城坐标无效。");
        }
        if (point != null && (point.x0() != Integer.parseInt(x) || point.z0() != Integer.parseInt(z))) {
            throw new IllegalArgumentException("勘察位置不一致，请重新选点。");
        }
        // The empty third slot leaves naming to the game. It must not be filled from the mother city or preview text.
        return order(AiActionService.KIND_SETTLE, List.of(x, z, "", String.valueOf(city.id()), result),
                lines[1] + "（母城 #" + city.id() + "）");
    }

    static CompletableFuture<Receipt> plan(PlanBinding.Scope scope, CityInfo town, CivicArea point, String action,
                                           BooleanSupplier valid) {
        Object modelTicket = TrialModel.ticket();
        if (modelTicket == null) return blocked("本轮没有有效的试玩模型，未下令。可从地图使用玩家工具。");
        return plan(scope, town, point, action, valid, modelTicket);
    }

    /** 手动办事传 null，模型办事沿用发起本轮安排时的票据。 */
    static CompletableFuture<Receipt> plan(PlanBinding.Scope scope, CityInfo town, CivicArea point, String action,
                                           BooleanSupplier valid, Object modelTicket) {
        if (!valid.getAsBoolean()) return blocked("操作已过期。");
        if (!scope.canIssueOrders()) return blocked("当前无法给王国下令。");
        if (modelTicket != null && modelTicket != TrialModel.ticket()) return staleModel();
        try {
            checkCity(scope, town);
            checkPoint(point);
        } catch (IllegalArgumentException ex) {
            return blocked(ex.getMessage());
        }
        if (action.equals("build_mine") && point == null) return blocked("请先在地图上点一处矿脉露头。");
        if (action.equals("expand_field")) return AdvisorClient.offerTrialPlan(scope,
                order(AiActionService.KIND_OPEN_FIELD, args(scope, town.id(), null, action),
                        "在" + cityLabel(town) + "附近登记开田，由居民选择有水的空地。施工需要木材 "
                                + Stage.FARM.woodCost + " 份、石料 " + Stage.FARM.stoneCost + " 份。"), valid, modelTicket);
        if (action.equals("research")) return AdvisorClient.offerTrialPlan(scope,
                order(AiActionService.KIND_DEVELOP_REALM, List.of(String.valueOf(scope.round()), String.valueOf(scope.polityId()),
                        DevelopmentFocus.RESEARCH.name(), String.valueOf(town.id())),
                        "让" + cityLabel(town) + "优先科研。研究间隔超过一天、城龄走到间隔中点且科技未封顶时，"
                                + "若日结留足种粮后还有一日口粮，可花掉这批余粮多积累 1 点科技。"), valid, modelTicket);
        if (!action.equals("auto") && !action.equals("build_mine")) return blocked("不认识的试玩建设动作。");
        return query(scope, town.id(), point, action).thenCompose(r -> {
            if (r.result() != Result.ADVANCE) return CompletableFuture.completedFuture(r);
            if (!valid.getAsBoolean()) return blocked("勘察期间目标已变化。没有提交计划。");
            if (modelTicket != null && modelTicket != TrialModel.ticket()) return staleModel();
            try {
                return AdvisorClient.offerTrialPlan(scope, preview(scope, town, point, action, r.message()), valid, modelTicket);
            } catch (IllegalArgumentException ex) {
                return blocked(ex.getMessage());
            }
        });
    }

    private static void checkPoint(CivicArea point) {
        if (point != null && (!point.point() || point.x0() < 0 || point.z0() < 0)) {
            throw new IllegalArgumentException("请在当前地图上点一下目标地块。");
        }
    }

    private static void checkCity(PlanBinding.Scope scope, CityInfo city) {
        if (city == null || city.id() <= 0 || scope.polityId() <= 0 || city.polityId() != scope.polityId()
                || city.population() <= 0) {
            throw new IllegalArgumentException("请指定一座有居民的本国城市。");
        }
    }

    private static String cityLabel(CityInfo city) {
        return "「" + city.name() + "」（#" + city.id() + "）";
    }

    private static CompletableFuture<Receipt> staleModel() {
        return blocked("本轮试玩模型已变化，未提交计划。可从地图使用玩家工具。");
    }

    private static CompletableFuture<Receipt> blocked(String message) {
        return CompletableFuture.completedFuture(new Receipt(Result.BLOCKED, message));
    }
}
