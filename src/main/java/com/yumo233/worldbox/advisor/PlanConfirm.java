package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.order.EmperorCommand;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Stance;

/** 原样保留玩家可确认的动作和条件，并编码成服务端参数。 */
public final class PlanConfirm {
    private PlanConfirm() {}

    /** 暂存下来的一条大动作：确认后原样执行的参数。 */
    public sealed interface Stashed permits SendMail, ReplyMail, SetCityPolicy, OrderArmy, Orders, Relief {
        /** 计划卡上给玩家看的一句话。 */
        String label();
    }

    /** 发一封经玩家确认的新信。 */
    public record SendMail(int toPolityId, AdvisorMailKind kind, String text) implements Stashed {
        @Override
        public String label() {
            return "对 " + toPolityId + " 号国" + kind.displayName() + mailBody(text);
        }
    }

    /** 对收到的某封信做出答复（接受 / 拒绝 / 反提）。 */
    public record ReplyMail(long mailId, String option, AdvisorMailKind counterKind, String text)
            implements Stashed {
        @Override
        public String label() {
            String what = "accept".equals(option) ? "接受" : "reject".equals(option) ? "拒绝" : "反提";
            String label = what + "第 " + mailId + " 号信";
            return "counter".equals(option) && counterKind != null
                    ? label + "（" + counterKind.displayName() + "）" + mailBody(text) : label;
        }
    }

    private static String mailBody(String text) {
        return text == null || text.isBlank() ? "" : "。正文「" + text + "」";
    }

    /**
     * 批量改城策：先给玩家看预览（改哪些城、改成什么、带不带条件），点完头才执行。
     * Item 495：和宣战 / 背叛同一套确认闸门，只是参数不同。
     */
    public record SetCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops)
            implements Stashed {
        public SetCityPolicy {
            cityIds = cityIds == null ? List.of() : List.copyOf(cityIds);
        }

        @Override
        public String label() {
            StringBuilder sb = new StringBuilder();
            sb.append("把城 ");
            for (int i = 0; i < cityIds.size(); i++) {
                sb.append(i == 0 ? "" : "、").append("#").append(cityIds.get(i));
            }
            sb.append(" 的城策改成").append(policy.displayName());
            String cond = conditionTail(whenDay, whenTroops);
            return cond == null ? sb.toString() : sb.append("（").append(cond).append("）").toString();
        }
    }

    /** 给一支在外军队下令。确认卡保存军队和目的地编号，服务端按原意复核。 */
    public record OrderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
            ArmyOrderMode mode, int expectedTargetPolityId, ArmyRoute route) implements Stashed {
        public OrderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                ArmyOrderMode mode, int expectedTargetPolityId) {
            this(armyId, targetCityId, whenDay, whenTroops, mode, expectedTargetPolityId, null);
        }

        public OrderArmy(int armyId, int targetCityId, int whenDay, int whenTroops) {
            this(armyId, Math.max(0, targetCityId), whenDay, whenTroops,
                    ArmyOrderMode.legacy(Math.max(0, targetCityId)), 0);
        }

        public static OrderArmy prepare(SimSnapshot snapshot, int selfPolityId, int armyId, int targetCityId,
                int whenDay, int whenTroops, ArmyOrderMode mode, int expectedTargetPolityId) {
            if (snapshot == null || selfPolityId <= 0) {
                throw new IllegalArgumentException("你还没有可调兵的王国");
            }
            var army = snapshot.army(armyId);
            if (army == null || army.strength() <= 0) {
                throw new IllegalArgumentException("军队 #" + armyId + " 不存在或已无兵力");
            }
            if (army.polityId() != selfPolityId) {
                throw new IllegalArgumentException("军队 #" + armyId + " 不是你的，不能调动");
            }
            new ArmyOrderMode.Guard(mode, expectedTargetPolityId);
            if (mode == ArmyOrderMode.HOLD) {
                if (targetCityId != 0) throw new IllegalArgumentException("原地驻守不指定目标城");
                return new OrderArmy(armyId, 0, whenDay, whenTroops, mode, 0, ArmyRoute.of(army));
            }
            if (mode == ArmyOrderMode.RETURN_HOME) {
                if (targetCityId != 0 && targetCityId != army.homeCityId()) {
                    throw new IllegalArgumentException("指定的城不是军队 #" + armyId + " 的母城");
                }
                targetCityId = army.homeCityId();
            }
            int destination = targetCityId;
            CityInfo target = snapshot.city(destination);
            if (target == null || destination <= 0) {
                throw new IllegalArgumentException(destination > 0 ? "目标城 #" + destination + " 已不在了"
                        : "请指定目标城编号");
            }
            if (expectedTargetPolityId != 0 && target.polityId() != expectedTargetPolityId) {
                throw new IllegalArgumentException("目标城 #" + destination + " 已易主，请重新下令");
            }
            if (mode.friendly() && target.polityId() != selfPolityId) {
                throw new IllegalArgumentException("目标城 #" + destination + " 已不属于你的王国");
            }
            if (mode == ArmyOrderMode.ATTACK && target.polityId() == selfPolityId) {
                throw new IllegalArgumentException("目标城 #" + destination + " 是自己的，可改用增援");
            }
            if (mode == ArmyOrderMode.ATTACK) {
                checkDiplomacy(snapshot, selfPolityId, target);
            }
            return new OrderArmy(armyId, destination, whenDay, whenTroops, mode,
                    mode == ArmyOrderMode.ATTACK ? target.polityId() : 0, ArmyRoute.of(army));
        }

        public String situation(SimSnapshot snapshot) {
            ArmyInfo army = snapshot == null ? null : snapshot.army(armyId);
            if (army == null) return "";
            CityInfo previous = army.marching() ? snapshot.city(army.targetCityId()) : null;
            String current = !army.marching() ? "原地驻守" : "正向城 #" + army.targetCityId()
                    + (previous == null ? "" : "「" + previous.name() + "」") + "行军";
            CityInfo target = snapshot.city(targetCityId);
            String defense = mode == ArmyOrderMode.ATTACK && target != null
                    ? "目标守军 " + target.troops() + "，城墙 " + target.walls() + " 级。" : "";
            return "军队 #" + armyId + " 当前有 " + army.strength() + " 兵，" + current + "。" + defense;
        }

        public EmperorCommand command() {
            return EmperorCommand.orderArmy(armyId, targetCityId, whenDay, whenTroops, mode, expectedTargetPolityId);
        }

        @Override
        public String label() {
            String cond = conditionTail(whenDay, whenTroops);
            String base = "派军队 #" + armyId + " " + mode.label(targetCityId);
            return cond == null ? base : base + "（" + cond + "）";
        }
    }

    /**
     * 一句话命令拆出来的多条命令（比如「先征兵、兵够了再打」= 改城策 + 有条件调兵）：
     * 玩家点一次头，按记下的顺序逐条执行，每条都带 {@value AiActionService#CONFIRMED}。
     */
    public record Orders(List<Spec> orders, String label, List<ArmyRoute> routes) implements Stashed {
        public Orders(List<Spec> orders, String label) {
            this(orders, label, List.of());
        }

        public Orders {
            orders = orders == null ? List.of() : List.copyOf(orders);
            routes = List.copyOf(routes);
        }

        static Orders atSnapshot(List<Spec> orders, String label, SimSnapshot snapshot) {
            var routes = orders.stream().filter(spec -> AiActionService.KIND_ORDER_ARMY.equals(spec.kind()))
                    .map(spec -> ArmyRoute.of(snapshot.army(Integer.parseInt(spec.args().getFirst()))))
                    .distinct().toList();
            return new Orders(orders, label, routes);
        }

        /** 一条暂存的命令：kind 与参数原样记下，确认后在参数末尾补 confirmed 再发。 */
        public record Spec(String kind, List<String> args) {
            public Spec {
                args = args == null ? List.of() : List.copyOf(args);
            }
        }
    }

    /** 只记命令状态，正常行军造成的坐标变化不影响确认。 */
    public record ArmyRoute(int armyId, int homeCityId, int targetCityId, boolean marching) {
        private static ArmyRoute of(ArmyInfo army) {
            return new ArmyRoute(army.id(), army.homeCityId(), army.targetCityId(), army.marching());
        }

        private String problem(SimSnapshot snapshot, int selfPolityId) {
            ArmyInfo army = snapshot == null ? null : snapshot.army(armyId);
            if (army == null || army.strength() <= 0 || army.polityId() != selfPolityId) {
                return "军队 #" + armyId + " 已不在你的指挥下，请重新下令。";
            }
            return equals(of(army)) ? null : "军队 #" + armyId + " 的行军命令或母城已变更，请重新下令。";
        }
    }

    record Relief(OrderArmy army, ReliefWatch.Route route, long day) implements Stashed {
        @Override public String label() { return army.label(); }
    }

    static String confirmationProblem(Stashed action, SimSnapshot snapshot, int selfPolityId) {
        try {
            if (action instanceof Relief relief) {
                if (!relief.route().canReturn(snapshot, selfPolityId) || snapshot.day() < relief.day()
                        || snapshot.day() - relief.day() > 3) return "军情已变或命令已过期，请重看防务";
                action = relief.army();
            }
            if (action instanceof OrderArmy army && army.route() != null) {
                String problem = army.route().problem(snapshot, selfPolityId);
                if (problem != null) return problem;
                OrderArmy.prepare(snapshot, selfPolityId, army.armyId(), army.targetCityId(),
                        army.whenDay(), army.whenTroops(), army.mode(), army.expectedTargetPolityId());
            } else if (action instanceof Orders orders && !orders.routes().isEmpty()) {
                for (ArmyRoute route : orders.routes()) {
                    String problem = route.problem(snapshot, selfPolityId);
                    if (problem != null) return problem;
                }
                for (Orders.Spec spec : orders.orders()) {
                    if (!AiActionService.KIND_ORDER_ARMY.equals(spec.kind())) continue;
                    List<String> args = new EmperorCommand(spec.kind(), spec.args()).plainArgs();
                    int cityId = Integer.parseInt(args.get(1));
                    var guard = ArmyOrderMode.Guard.decode(cityId, args.size() == 3 ? args.get(2) : null);
                    OrderArmy.prepare(snapshot, selfPolityId, Integer.parseInt(args.getFirst()), cityId,
                            0, 0, guard.mode(), guard.expectedPolityId());
                }
            }
            if (action instanceof Orders orders) {
                for (Orders.Spec spec : orders.orders()) {
                    if (AiActionService.KIND_POLITY_ATTACK.equals(spec.kind())) {
                        RealmDirective.validateEnemy(snapshot, selfPolityId, Integer.parseInt(spec.args().getFirst()),
                                Integer.parseInt(spec.args().getLast()));
                    }
                }
            }
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    static void checkDiplomacy(SimSnapshot snapshot, int selfPolityId, CityInfo target) {
        var self = snapshot.polity(selfPolityId);
        var owner = snapshot.polity(target.polityId());
        if (self == null || owner == null) {
            throw new IllegalArgumentException("目标城或所属王国已不存在，请重新下令");
        }
        var pair = AdvisorContext.stanceBetween(snapshot, selfPolityId, owner.id());
        Stance stance = pair == null ? Stance.PEACE : pair.stanceEnum();
        String city = "目标城 #" + target.id() + "「" + target.name() + "」";
        if (stance == Stance.TRUCE) throw new IllegalArgumentException(city + "处于停战期，不能出兵");
        if (stance == Stance.ALLIANCE || (self.allianceId() > 0 && self.allianceId() == owner.allianceId())) {
            throw new IllegalArgumentException(city + "属于盟友，不能直接进攻");
        }
        if (stance == Stance.VASSAL || self.vassalOf() == owner.id() || owner.vassalOf() == selfPolityId) {
            throw new IllegalArgumentException(city + "与我方有附庸关系，不能直接进攻");
        }
    }

    /** 条件的白话写法；没条件回 {@code null}。 */
    private static String conditionTail(int whenDay, int whenTroops) {
        if (whenDay <= 0 && whenTroops <= 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (whenDay > 0) {
            sb.append("第 ").append(whenDay).append(" 天以后");
        }
        if (whenTroops > 0) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append("兵至少 ").append(whenTroops);
        }
        return sb.toString();
    }

    /** 客户端确认后交给服务端的动作，附带对玩家显示的具体名称。 */
    record Command(String kind, List<String> args, String label) {}

    static List<Command> commands(Stashed action) {
        String label = action.label();
        return switch (action) {
            case SendMail send -> List.of(confirmed(AiActionService.KIND_SEND_MAIL,
                    List.of(Integer.toString(send.toPolityId()), send.kind().kind(), send.text()), label));
            case ReplyMail reply -> List.of(confirmed(AiActionService.KIND_RESPOND_MAIL,
                    List.of(Long.toString(reply.mailId()), reply.option(),
                            reply.counterKind() == null ? "" : reply.counterKind().kind(), reply.text()), label));
            case SetCityPolicy policy -> {
                List<String> args = new ArrayList<>(policy.cityIds().size() + 2);
                args.add(policy.policy().id());
                for (int id : policy.cityIds()) {
                    args.add(Integer.toString(id));
                }
                yield List.of(conditional(AiActionService.KIND_SET_CITY_POLICY, args,
                        policy.whenDay(), policy.whenTroops(), label));
            }
            case OrderArmy army -> List.of(confirmed(AiActionService.KIND_ORDER_ARMY, army.command().args(), label));
            case Relief relief -> {
                var args = new ArrayList<>(relief.army().command().args());
                args.add(relief.route().guard(relief.day()));
                yield List.of(confirmed(AiActionService.KIND_ORDER_ARMY, args, label));
            }
            case Orders orders -> orders.orders().stream()
                    .map(spec -> AiActionService.KIND_DEVELOP_REALM.equals(spec.kind())
                            || AiActionService.KIND_FIELD_REPORT.equals(spec.kind())
                            ? new Command(spec.kind(), spec.args(), label)
                            : confirmed(spec.kind(), spec.args(), label)).toList();
        };
    }

    private static Command conditional(String kind, List<String> args, int whenDay, int whenTroops, String label) {
        String condition = PendingOrders.encodeCondition(whenDay, whenTroops);
        if (!condition.isEmpty()) {
            args.add(condition);
        }
        return confirmed(kind, args, label);
    }

    private static Command confirmed(String kind, List<String> args, String label) {
        List<String> confirmed = new ArrayList<>(args);
        confirmed.add(AiActionService.CONFIRMED);
        return new Command(kind, List.copyOf(confirmed), label);
    }
}
