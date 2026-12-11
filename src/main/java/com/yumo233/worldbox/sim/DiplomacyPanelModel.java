package com.yumo233.worldbox.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 外交面板的<b>数据模型</b>：把「沙盘 + 外交台账」折算成界面要画的几组行（我的附庸 / 我的宗主 /
 * 目标列表（含立场与兵力）/ 联盟 / 停战）。
 *
 * <p>为什么单独拆一层、而不是让 {@code DiplomacyScreen} 直接读 {@code SandboxSim} 再拼字符串：
 * 界面那层只有 {@code DiplomacyViewPayload}（网络包），拿不到 {@code SandboxSim}；而单测源集
 * <b>看不见</b> {@code net.minecraft}（{@code DiplomacyViewPayload} 实现了
 * {@code CustomPacketPayload}），也就拿不到包。所以「谁是我的附庸、目标该标什么立场」这段判定
 * 放在这里：既不碰 Minecraft，又能被界面（间接经网络包）与单测同时使用。</p>
 *
 * <p>纯 Java，不碰 {@code net.minecraft}。</p>
 */
public final class DiplomacyPanelModel {

    /**
     * 目标行上的立场标签。渲染时再翻成语言键，这里只给中性代号，单测按代号断言，
     * 不会被翻译文案拖住。
     *
     * <p>{@link #WAR} 同时收 {@link Stance#WAR} 与 {@link Stance#TENSION}：界面只列
     * 中立 / 宣战 / 停战 / 盟友 / 我是其宗主 / 我为其附庸 这六档，备战（TENSION）属于「正在走向
     * 敌对」，归进宣战档，不留成第七种。</p>
     */
    public enum StanceLabel {
        NEUTRAL,
        WAR,
        TRUCE,
        ALLIANCE,
        MY_VASSAL,
        MY_SUZERAIN
    }

    /** 「我的附庸」栏一行。 */
    public record VassalRow(int polityId, String name, int troops, int cities) {
    }

    /** 「我的宗主」栏一行；整份快照的 {@code suzerain == null} 表示自己独立。 */
    public record SuzerainRow(int polityId, String name) {
    }

    /** 目标行一行：立场 + 兵力 / 城数 + 「已被 X 附庸」标记。 */
    public record TargetRow(int polityId, String name, StanceLabel stance, int troops, int cities,
                            int blockedByPolityId, String blockedByName) {

        /** 已被别的国附庸（不能对它发起附庸要求）。{@code blockedByPolityId == 0} 表示没有这种标记。 */
        public boolean blocked() {
            return blockedByPolityId != 0;
        }
    }

    /** 联盟栏一行；{@code members} 已经是人话名字，不是 id 列表。 */
    public record AllianceRow(int id, String name, int level, List<String> members) {
    }

    /** 停战栏一行。 */
    public record TruceRow(int polityId, String name, long untilDay) {
    }

    /**
     * 一次折算的结果。面板要画的每一组行都在这里；界面、网络包、判据（云端画面 / 单测）
     * 都从它读「行数」，不各算一份。
     */
    public record Snapshot(int myPolityId, List<VassalRow> vassals, SuzerainRow suzerain,
                           List<AllianceRow> alliances, List<TruceRow> truces,
                           List<TargetRow> targets) {

        /** 我自己是独立国（不是任何国家的附庸）。 */
        public boolean independent() {
            return suzerain == null;
        }

        /** 面板实际会画出来的目标行数。 */
        public int visibleTargets() {
            return targets.size();
        }

        /** 面板实际会画出来的联盟行数。 */
        public int visibleAlliances() {
            return alliances.size();
        }
    }

    /** 每类最多列几行：跟面板的行池同一口径，别让界面有行却取不到数。 */
    public static final int VASSAL_LIMIT = 8;
    public static final int ALLIANCE_LIMIT = 8;
    public static final int TRUCE_LIMIT = 8;
    public static final int TARGET_LIMIT = 8;
    /** 联盟成员名最多显示几个（和网络包的 {@code MEMBER_LIMIT} 同口径）。 */
    public static final int MEMBER_LIMIT = 16;

    private DiplomacyPanelModel() {
    }

    /**
     * 按 {@code myPolityId} 的视角折一份面板数据。{@code myPolityId <= 0}（还没进对局 / 没有王国）
     * 时返回全空快照，界面照常渲染「暂无 / 独立」。
     */
    public static Snapshot of(SandboxSim sim, int myPolityId) {
        if (sim == null || myPolityId <= 0 || sim.polity(myPolityId) == null) {
            return new Snapshot(Math.max(0, myPolityId), List.of(), null, List.of(), List.of(), List.of());
        }
        DiplomacyOffice office = sim.diplomacy();
        return new Snapshot(myPolityId,
                vassals(sim, myPolityId),
                suzerain(sim, myPolityId),
                alliances(sim, office),
                truces(sim, office, myPolityId),
                targets(sim, myPolityId));
    }

    // ------------------------------------------------------------------ 我的附庸 / 我的宗主

    /** 我的附庸们（名字 + 兵力 + 城数），按王国号升序。 */
    private static List<VassalRow> vassals(SandboxSim sim, int myPolityId) {
        List<VassalRow> out = new ArrayList<>();
        for (Polity polity : sortedPolities(sim)) {
            if (polity.vassalOf != myPolityId || out.size() >= VASSAL_LIMIT) {
                continue;
            }
            out.add(new VassalRow(polity.id, name(sim, polity.id), polity.totalTroops(), polity.cityIds.size()));
        }
        return List.copyOf(out);
    }

    /** 我的宗主；不是附庸返回 {@code null}（界面显示「独立」）。 */
    private static SuzerainRow suzerain(SandboxSim sim, int myPolityId) {
        int overlordId = sim.polity(myPolityId).vassalOf;
        if (overlordId <= 0 || sim.polity(overlordId) == null) {
            return null;
        }
        return new SuzerainRow(overlordId, name(sim, overlordId));
    }

    // ------------------------------------------------------------------ 目标列表

    /**
     * 能写信的国家：除自己外的全部王国，按王国号升序。每行带立场、兵力 / 城数，
     * 以及「已被 X 附庸」这种不可发起附庸的标记。
     */
    private static List<TargetRow> targets(SandboxSim sim, int myPolityId) {
        List<TargetRow> out = new ArrayList<>();
        for (Polity other : sortedPolities(sim)) {
            if (other.id == myPolityId || out.size() >= TARGET_LIMIT) {
                continue;
            }
            int blockedBy = blockedBy(sim, myPolityId, other);
            out.add(new TargetRow(other.id, name(sim, other.id), label(sim, myPolityId, other),
                    other.totalTroops(), other.cityIds.size(), blockedBy,
                    blockedBy == 0 ? "" : name(sim, blockedBy)));
        }
        return List.copyOf(out);
    }

    /** 从 {@code myPolityId} 看 {@code other} 的立场：附庸关系优先于外交姿态。 */
    private static StanceLabel label(SandboxSim sim, int myPolityId, Polity other) {
        if (other.vassalOf == myPolityId) {
            return StanceLabel.MY_VASSAL;
        }
        Polity me = sim.polity(myPolityId);
        if (me.vassalOf == other.id) {
            return StanceLabel.MY_SUZERAIN;
        }
        return switch (sim.stance(myPolityId, other.id)) {
            case WAR, TENSION -> StanceLabel.WAR;
            case TRUCE -> StanceLabel.TRUCE;
            case ALLIANCE -> StanceLabel.ALLIANCE;
            default -> StanceLabel.NEUTRAL;
        };
    }

    /**
     * 「已被 X 附庸」标记里那个 X：目标是别国的附庸（且不是我的）才给值，否则 0。
     * 这正是 {@code DiplomacyOffice.requestVassal} 会拒的判据之一（「对方已是别国的附庸」），
     * 标在行上，玩家就不必等寄出去才碰壁。
     */
    private static int blockedBy(SandboxSim sim, int myPolityId, Polity other) {
        int overlord = other.vassalOf;
        if (overlord <= 0 || overlord == myPolityId || sim.polity(overlord) == null) {
            return 0;
        }
        return overlord;
    }

    // ------------------------------------------------------------------ 联盟 / 停战

    /**
     * 全服的联盟，最多 {@link #ALLIANCE_LIMIT}。
     *
     * <p>为什么是「全服」而不是「我参加的」：一个王国同时只属于一个联盟
     * （{@code DiplomacyOffice.formAlliance} 遇到任一方已在盟里就并进去），所以「我的联盟」最多只有
     * 一行 —— 那样 3 行硬上限永远碰不到，item 216「联盟一多就看不全」也就无从谈起。
     * 面板这一栏本来就该是「天下有哪几家联盟」，和 {@code /worldbox diplo alliance list}
     * 给 op 的视图一致。</p>
     */
    private static List<AllianceRow> alliances(SandboxSim sim, DiplomacyOffice office) {
        List<AllianceRow> out = new ArrayList<>();
        for (Alliance alliance : office.alliances()) {
            if (out.size() >= ALLIANCE_LIMIT) {
                break;
            }
            List<String> members = new ArrayList<>();
            for (int memberId : alliance.memberPolityIds) {
                if (members.size() >= MEMBER_LIMIT) {
                    break;
                }
                members.add(name(sim, memberId));
            }
            out.add(new AllianceRow(alliance.id, alliance.name, alliance.level, List.copyOf(members)));
        }
        return List.copyOf(out);
    }

    /** 我身上的停战期（到期日仍晚于当前天数才算）。 */
    private static List<TruceRow> truces(SandboxSim sim, DiplomacyOffice office, int myPolityId) {
        List<TruceRow> out = new ArrayList<>();
        long day = sim.day();
        for (Polity other : sortedPolities(sim)) {
            if (other.id == myPolityId || out.size() >= TRUCE_LIMIT) {
                continue;
            }
            long until = office.truceUntilDay(myPolityId, other.id);
            if (until > day) {
                out.add(new TruceRow(other.id, name(sim, other.id), until));
            }
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ 小工具

    /** 王国号升序，保证面板行序在重算后不变（不依赖底层 map 的迭代序）。 */
    private static List<Polity> sortedPolities(SandboxSim sim) {
        List<Polity> all = new ArrayList<>(sim.polities());
        all.sort(Comparator.comparingInt(polity -> polity.id));
        return all;
    }

    /** 「名字（N 号）」，与 {@code DiplomacyService} 的取名口径一致，面板与包里的文字对得上。 */
    private static String name(SandboxSim sim, int polityId) {
        Polity polity = sim.polity(polityId);
        String raw = polity == null ? null : polity.name;
        String plain = raw == null || raw.isBlank() ? polityId + " 号国" : raw;
        return plain + "（" + polityId + " 号）";
    }
}
