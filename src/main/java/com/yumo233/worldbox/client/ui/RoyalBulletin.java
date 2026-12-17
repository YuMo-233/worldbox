package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Item 373 Phase 2B：战报演出（纯 Java，不碰 net.minecraft / AUI，便于 JUnit 直测）。
 *
 * <p>只看「赢了的那一场」：每赢一仗出一条战报，一句人话 + 兵数对比。没有按钮、没有待办清单。</p>
 *
 * <p><b>出征 / 归家兵力的口径</b>（快照里 {@code BATTLE} 事件只有双方折损与是否破城，
 * 不带战前兵力，所以出征数只能由客户端自己盯着上一帧的行军军队记）：</p>
 * <ol>
 *   <li>每帧把「自己 polity 且正在行军（marching）」的军队按 id 记下 strength；
 *       战报事件到达时取其中最大的一支作为「出征 X」。</li>
 *   <li>「归家 Y」= 出征 X − 攻方折损（钳到 ≥0）。</li>
 *   <li>没赶上行军帧（直攻、同 tick 结算）时的兜底：出征数 = 攻方折损 + 战后驻军
 *       （调用方传入自己最大的一支驻军 / 军队兵力，破城后城里驻军就是攻方战后兵力）。</li>
 * </ol>
 */
public final class RoyalBulletin {

    /** 一条战报在画面上停多久（毫秒）。 */
    public static final long SHOW_MILLIS = 6000L;

    /** 事件去重集合上限（避免长局无限涨）。 */
    private static final int SEEN_CAP = 256;

    /** 一帧里的一支军队（只取战报要用的字段）。 */
    public record Army(int id, int polityId, int strength, boolean marching) {}

    /**
     * 一条战斗事件（来自快照的 BATTLE 事件）。
     *
     * @param seq 快照事件的序号（{@code EventInfo.seq()}，跨帧去重用；≤0 时退成按字段拼的 key）
     */
    public record Battle(long seq, long day, int attacker, int defender,
                         int attackerLosses, int defenderLosses, boolean captured) {}

    /**
     * 一条战报。
     *
     * @param day      事件所在天
     * @param foeId    对手 polity id
     * @param defended true = 我方守城取胜（走守城口径），false = 我方出征取胜（走出征 / 归家口径）
     * @param sent     出征兵力（仅 defended=false 有意义）
     * @param returned 归家兵力（仅 defended=false 有意义）
     * @param ownLoss  我方折损
     * @param foeLoss  敌方折损
     */
    public record Report(long day, int foeId, boolean defended,
                         int sent, int returned, int ownLoss, int foeLoss) {}

    /** 一次对局内跟踪行军与已报战斗的游标。 */
    public static final class Tracker {
        private final int selfPolityId;
        private final Map<Integer, Integer> marching = new LinkedHashMap<>();
        private final Set<String> seen = new LinkedHashSet<>();

        public Tracker(int selfPolityId) {
            this.selfPolityId = selfPolityId;
        }

        /**
         * 吃一帧快照（军队列表 + 最近事件里的战斗列表），返回这一帧新产生的战报。
         *
         * @param armies             本帧全量军队
         * @param battles            本帧最近事件里的战斗（事件窗口会跨帧重复，这里按 key 去重）
         * @param postBattleGarrison 破城后攻方战后兵力 / 己方最大军队兵力（没赶上行军帧时的兜底），传 ≤0 表示没有
         */
        public List<Report> observe(List<Army> armies, List<Battle> battles, int postBattleGarrison) {
            int garrison = Math.max(0, postBattleGarrison);
            List<Report> out = new ArrayList<>();
            for (Battle b : battles) {
                String key = b.seq() > 0L
                        ? "s" + b.seq()
                        : b.day() + "|" + b.attacker() + "|" + b.defender()
                                + "|" + b.attackerLosses() + "|" + b.defenderLosses() + "|" + b.captured();
                if (!seen.add(key)) {
                    continue;
                }
                if (seen.size() > SEEN_CAP) {
                    var it = seen.iterator();
                    it.next();
                    it.remove();
                }
                if (b.attacker() != selfPolityId && b.defender() != selfPolityId) {
                    continue;
                }
                if (winnerOf(b) != selfPolityId) {
                    continue;
                }
                if (b.attacker() == selfPolityId) {
                    int fallback = b.attackerLosses() + garrison;
                    int sent = pickSent(fallback);
                    int returned = Math.max(0, sent - b.attackerLosses());
                    out.add(new Report(b.day(), b.defender(), false,
                            sent, returned, b.attackerLosses(), b.defenderLosses()));
                } else {
                    out.add(new Report(b.day(), b.attacker(), true,
                            0, 0, b.defenderLosses(), b.attackerLosses()));
                }
            }
            // 战斗结算完之后再刷新行军表：本帧事件配的是上一帧还在路上的那支军队。
            Map<Integer, Integer> next = new LinkedHashMap<>();
            if (armies != null) {
                for (Army a : armies) {
                    if (a == null || a.polityId() != selfPolityId) {
                        continue;
                    }
                    if (a.marching() && a.strength() > 0) {
                        next.merge(a.id(), a.strength(), Math::max);
                    }
                }
            }
            marching.clear();
            marching.putAll(next);
            return out;
        }

        /** 兵力少的一方胜；破城（captured）则攻方胜；折损相等时判守方胜（与 WorldVoice 同口径）。 */
        public static int winnerOf(Battle b) {
            if (b.captured()) {
                return b.attacker();
            }
            return b.attackerLosses() < b.defenderLosses() ? b.attacker() : b.defender();
        }

        /** 出征数：优先取上一帧还在路上的最大那支己方军队（同兵力取 id 小的），没有才用兜底值。 */
        private int pickSent(int fallback) {
            int sent = 0;
            int bestId = Integer.MAX_VALUE;
            for (Map.Entry<Integer, Integer> e : marching.entrySet()) {
                int v = e.getValue();
                if (v > sent || (v == sent && v > 0 && e.getKey() < bestId)) {
                    sent = v;
                    bestId = e.getKey();
                }
            }
            return sent > 0 ? sent : Math.max(0, fallback);
        }
    }
}
