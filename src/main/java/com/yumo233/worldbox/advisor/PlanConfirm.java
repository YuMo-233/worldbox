package com.yumo233.worldbox.advisor;

import java.util.concurrent.atomic.AtomicLong;

import com.yumo233.yumoai.api.ApiPlan;

/**
 * 计划卡点「就这么干」之后到底走哪条路（工单 §5 方案 B + 协调者定案）。
 *
 * <p>三条路，按优先级：</p>
 * <ol>
 *   <li><b>执行暂存</b>：模型调 {@code send_mail} 说宣战/背叛时，客户端先把参数原样记下来、不执行。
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

    private PlanConfirm() {}

    /** 暂存下来的一条大动作：确认后原样执行的参数。 */
    public sealed interface Stashed permits SendMail, ReplyMail {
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
                    "计划已确认，但参谋还在上一轮里，这次什么都没执行；等它说完再问一次。", "");
        }
        return new Outcome(Step.ASK_MODEL, null, "计划已确认，正让参谋照这份计划执行…", prompt(summary));
    }

    /** 兜底那一轮发给模型的话：必须写清「玩家已确认、直接执行」。 */
    public static String prompt(String summary) {
        String said = summary.isEmpty() ? "" : "，计划内容：" + summary;
        return "玩家刚在计划卡上点了「就这么干」，这份计划已经确认" + said
                + "。这是玩家已经点头的动作，直接执行，不用再交计划：用 send_mail 把该发的信按计划里的目标国和动作发出去，"
                + "调用时带上 confirmed=true（系统核对过玩家确认记录才会真的执行）。"
                + "计划里没写清目标国就回一句「计划里没写目标，没执行」，别猜。";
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
