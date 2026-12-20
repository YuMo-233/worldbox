package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiPlan;

/**
 * 计划卡点「就这么干」之后到底走哪条路（工单 §5 方案 B + 协调者定案）。
 *
 * <p>三条路，按优先级：</p>
 * <ol>
 *   <li><b>执行暂存</b>：模型调 {@code send_mail} 说宣战/背叛，或调 {@code order_army} / {@code set_city_policy}
 *       下令调兵、改城策时，客户端先把参数原样记下来、不执行。
 *       玩家点确认 → 按那份参数直接发（带 {@value AiActionService#CONFIRMED}），不靠模型复述；</li>
 *   <li><b>兜底一轮</b>：暂存是空的（模型直接交了计划、没先调工具）→ 给模型发一句
 *       「这是玩家已确认的动作，直接执行」，让它重走一遍 {@code send_mail}。
 *       这一轮里允许宣战/背叛直接执行，凭据是这里发的「确认额度」，只能用一次、有有效期；</li>
 *   <li><b>什么都不做</b>：参谋还在上一轮里（发不了兜底）→ 必须明说「计划已确认但没有可执行的动作」，
 *       不许让玩家以为已经宣战。</li>
 * </ol>
 *
 * <p>纯 Java，不碰 Minecraft / 网络，单测直接调。</p>
 */
public final class PlanConfirm {

    /** 兜底那一轮的「已确认」额度能用多久：模型加载 + 一轮推理够用，又不至于久到玩家忘了。 */
    public static final long CREDIT_WINDOW_MILLIS = 480_000L;

    /** 0 = 没有额度；其它值是过期时刻（毫秒）。 */
    private static final AtomicLong CREDIT_UNTIL_MILLIS = new AtomicLong();

    /** 当前暂存的大动作（没有就是 null）。客户端与编排层共用这一个槽位。 */
    private static final AtomicReference<Stashed> PENDING = new AtomicReference<>();

    private PlanConfirm() {}

    /** 暂存一条大动作：玩家点确认后按这份参数原样重放。 */
    public static void stash(Stashed stashed) {
        PENDING.set(stashed);
    }

    /** 取出当前暂存的动作（取出即清空）。 */
    public static Stashed takeStash() {
        return PENDING.getAndSet(null);
    }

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
            return what + "第 " + mailId + " 号信";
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

    /** 确认之后要干的事。 */
    public enum Step {
        /** 有暂存：按原参数执行。 */
        EXECUTE,
        /** 没暂存：发一轮「已确认，直接执行」。 */
        ASK_MODEL,
        /** 什么都不做，并且要明说。 */
        NOTHING
    }

    /** 一次确认的结论：走哪条路、给玩家看的一句话、兜底时要发给模型的话。 */
    public record Outcome(Step step, Stashed action, String label, String prompt) {}

    /**
     * 确认那一刻的决策。
     *
     * @param pending 确认前暂存的动作（没有就 null）
     * @param plan    计划卡里的计划（可能 null）
     * @param busy    参谋是不是还在上一轮里
     */
    public static Outcome decide(Stashed pending, ApiPlan plan, boolean busy) {
        if (pending != null) {
            return new Outcome(Step.EXECUTE, pending, pending.label(), "");
        }
        String summary = plan == null || plan.summary == null ? "" : plan.summary.trim();
        if (busy) {
            return new Outcome(Step.NOTHING, null,
                    "计划已确认，但臣还在上一轮里，这次什么都没执行；等臣说完再问一次。", "");
        }
        return new Outcome(Step.ASK_MODEL, null, "计划已确认，臣这就照这份计划去办…", prompt(summary));
    }

    /** 兜底那一轮发给模型的话：必须写清「玩家已确认、直接执行」。 */
    public static String prompt(String summary) {
        String said = summary.isEmpty() ? "" : "，计划内容：" + summary;
        return "玩家刚在计划卡上点了「就这么干」，这份计划已经确认" + said
                + "。这是玩家已经点头的动作，直接执行，不用再交计划：该发信就用 send_mail 按计划里的目标国和动作发，"
                + "该改城策就用 set_city_policy、该调军队就用 order_army 照计划里的参数来，"
                + "调用时带上 confirmed=true（系统核对过玩家确认记录才会真的执行）。"
                + "计划里没写清目标就回一句「计划里没写目标，没执行」，别猜。";
    }

    // ---------------------------------------------------------------- 确认额度

    /** 开一个确认额度（兜底那一轮开始时调）。 */
    public static void grantCredit(long nowMillis) {
        CREDIT_UNTIL_MILLIS.set(nowMillis + CREDIT_WINDOW_MILLIS);
    }

    /** 有额度且没过期。 */
    public static boolean hasCredit(long nowMillis) {
        long until = CREDIT_UNTIL_MILLIS.get();
        return until > 0 && nowMillis <= until;
    }

    /** 用掉一次额度：成功返回 true，且同一个额度只能用一次。 */
    public static boolean consumeCredit(long nowMillis) {
        while (true) {
            long until = CREDIT_UNTIL_MILLIS.get();
            if (until <= 0 || nowMillis > until) {
                return false;
            }
            if (CREDIT_UNTIL_MILLIS.compareAndSet(until, 0L)) {
                return true;
            }
        }
    }

    /** 撤销额度（退出对局 / 兜底那一轮没执行 / 出错时）。 */
    public static void clearCredit() {
        CREDIT_UNTIL_MILLIS.set(0L);
    }
}
