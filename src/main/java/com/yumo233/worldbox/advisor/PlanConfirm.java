package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.sim.CityPolicy;

/** 原样保留玩家可确认的动作和条件，并编码成服务端参数。 */
public final class PlanConfirm {
    private PlanConfirm() {}

    /** 暂存下来的一条大动作：确认后原样执行的参数。 */
    public sealed interface Stashed permits SendMail, ReplyMail, SetCityPolicy, OrderArmy, Orders {
        /** 计划卡上给玩家看的一句话。 */
        String label();
    }

    /** 发一封新信（只有宣战 / 背叛需要玩家点头）。 */
    public record SendMail(int toPolityId, AdvisorMailKind kind, String text) implements Stashed {
        @Override
        public String label() {
            return "对 " + toPolityId + " 号国" + kind.displayName();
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
                    ? label + "（" + counterKind.displayName() + "）" : label;
        }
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

    /** 给一支在外军队下令：先给玩家看预览（哪支军队、打哪座城还是驻守、带不带条件），点完头才执行。 */
    public record OrderArmy(int armyId, int targetCityId, int whenDay, int whenTroops) implements Stashed {
        @Override
        public String label() {
            String what = targetCityId <= 0 ? "原地驻守" : "攻打城 #" + targetCityId;
            String cond = conditionTail(whenDay, whenTroops);
            String base = "派军队 #" + armyId + " " + what;
            return cond == null ? base : base + "（" + cond + "）";
        }
    }

    /**
     * 一句话命令拆出来的多条命令（比如「先征兵、兵够了再打」= 改城策 + 有条件调兵）：
     * 玩家点一次头，按记下的顺序逐条执行，每条都带 {@value AiActionService#CONFIRMED}。
     */
    public record Orders(List<Spec> orders, String label) implements Stashed {
        public Orders {
            orders = orders == null ? List.of() : List.copyOf(orders);
        }

        /** 一条暂存的命令：kind 与参数原样记下，确认后在参数末尾补 confirmed 再发。 */
        public record Spec(String kind, List<String> args) {
            public Spec {
                args = args == null ? List.of() : List.copyOf(args);
            }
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
            case ReplyMail reply -> List.of(new Command(AiActionService.KIND_RESPOND_MAIL,
                    List.of(Long.toString(reply.mailId()), reply.option(),
                            reply.counterKind() == null ? "" : reply.counterKind().kind()), label));
            case SetCityPolicy policy -> {
                List<String> args = new ArrayList<>(policy.cityIds().size() + 2);
                args.add(policy.policy().id());
                for (int id : policy.cityIds()) {
                    args.add(Integer.toString(id));
                }
                yield List.of(conditional(AiActionService.KIND_SET_CITY_POLICY, args,
                        policy.whenDay(), policy.whenTroops(), label));
            }
            case OrderArmy army -> List.of(conditional(AiActionService.KIND_ORDER_ARMY,
                    new ArrayList<>(List.of(Integer.toString(army.armyId()),
                            Integer.toString(Math.max(0, army.targetCityId())))),
                    army.whenDay(), army.whenTroops(), label));
            case Orders orders -> orders.orders().stream()
                    .map(spec -> confirmed(spec.kind(), spec.args(), label)).toList();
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
