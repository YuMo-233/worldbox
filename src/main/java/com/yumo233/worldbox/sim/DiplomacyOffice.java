package com.yumo233.worldbox.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外交台账（item 99）：同盟 + 停战冷却。
 *
 * <p>这个类只记「账」，不改 {@code stance} 表 —— 关系表是 {@link SandboxSim} 的，
 * 这里负责回答「这两国还在停战期吗」「这个王国在哪个同盟、几级」，
 * 以及「哪些停战今天到期了」。所有集合都是 {@link LinkedHashMap}，遍历顺序确定。</p>
 *
 * <p><b>不进存档</b>：和 {@code stance} 表一样是运行期状态，读档后从零开始（v1 既有行为，
 * 见 {@code docs/reports/playability-batch1.md} 的已知限制）。</p>
 */
public final class DiplomacyOffice {

    /**
     * 一场攻城结束后双方停战多少天。期间不能互相宣战、不能互相下攻击令。
     * 到期自动回 {@link Stance#PEACE}。
     */
    public static final int PEACE_COOLDOWN_DAYS = 10;

    /** 同盟最高等级。 */
    public static final int MAX_ALLIANCE_LEVEL = 5;

    /** 同盟：key = 同盟 id。 */
    private final Map<Integer, Alliance> alliances = new LinkedHashMap<>();

    /** 停战：key = {@link SimRules#stanceKey(int, int)}，value = 停战到期那天（含当天仍算停战中）。 */
    private final Map<Long, Long> truceUntilDay = new LinkedHashMap<>();

    private int nextAllianceId = 1;

    // ---------------------------------------------------------------- 同盟

    /** 全部同盟（只读副本，按建立顺序）。 */
    public List<Alliance> alliances() {
        return List.copyOf(alliances.values());
    }

    /** 同盟数量。 */
    public int allianceCount() {
        return alliances.size();
    }

    /** 这个王国所属的同盟，没有返回 {@code null}。 */
    public Alliance allianceOf(int polityId) {
        if (polityId <= 0) {
            return null;
        }
        for (Alliance alliance : alliances.values()) {
            if (alliance.has(polityId)) {
                return alliance;
            }
        }
        return null;
    }

    /** 这个王国的同盟等级，没入盟返回 0（界面显示「无」）。 */
    public int allianceLevel(int polityId) {
        Alliance alliance = allianceOf(polityId);
        return alliance == null ? 0 : alliance.level;
    }

    /** 这个王国所属同盟的 id，没入盟返回 0。 */
    public int allianceIdOf(int polityId) {
        Alliance alliance = allianceOf(polityId);
        return alliance == null ? 0 : alliance.id;
    }

    /**
     * 让两个王国结盟：谁已经在某个同盟里就并进去，两边都在不同同盟里就并成一个
     * （保留 id 小的那个，成员按 id 升序并进去 —— 结果与调用顺序无关，确定性要求）。
     *
     * @return 合并后的同盟
     */
    public Alliance formAlliance(int polityA, int polityB, long day) {
        if (polityA <= 0 || polityB <= 0 || polityA == polityB) {
            throw new IllegalArgumentException("结盟对象不合法：" + polityA + " / " + polityB);
        }
        Alliance left = allianceOf(polityA);
        Alliance right = allianceOf(polityB);
        if (left != null && left == right) {
            return left;
        }
        if (left == null && right == null) {
            Alliance alliance = new Alliance(nextAllianceId++, day);
            alliance.members.add(Math.min(polityA, polityB));
            alliance.members.add(Math.max(polityA, polityB));
            alliances.put(alliance.id, alliance);
            return alliance;
        }
        if (left == null) {
            right.members.add(polityA);
            return right;
        }
        if (right == null) {
            left.members.add(polityB);
            return left;
        }
        // 两边都在同盟里：id 小的当主体，把另一个的成员并过来
        Alliance keep = left.id <= right.id ? left : right;
        Alliance drop = keep == left ? right : left;
        for (int member : List.copyOf(drop.members)) {
            keep.members.add(member);
        }
        alliances.remove(drop.id);
        return keep;
    }

    /**
     * 同盟升一级（最高 {@link #MAX_ALLIANCE_LEVEL}）。
     *
     * @return 真升了返回 {@code true}；没入盟或已经满级返回 {@code false}
     */
    public boolean raiseAllianceLevel(int polityId) {
        Alliance alliance = allianceOf(polityId);
        if (alliance == null || alliance.level >= MAX_ALLIANCE_LEVEL) {
            return false;
        }
        alliance.level++;
        return true;
    }

    /**
     * 把某个王国从所有同盟里摘掉（灭国时调）。成员摘空了就把同盟整个删掉。
     *
     * @return 有改动返回 {@code true}
     */
    public boolean removePolity(int polityId) {
        boolean changed = false;
        List<Integer> empty = null;
        for (Alliance alliance : alliances.values()) {
            if (alliance.members.remove(polityId)) {
                changed = true;
                if (alliance.members.isEmpty()) {
                    if (empty == null) {
                        empty = new ArrayList<>();
                    }
                    empty.add(alliance.id);
                }
            }
        }
        if (empty != null) {
            for (int id : empty) {
                alliances.remove(id);
            }
        }
        return changed;
    }

    // ---------------------------------------------------------------- 停战

    /**
     * 记一笔停战：从 {@code day} 起 {@link #PEACE_COOLDOWN_DAYS} 天内这对王国不能开战。
     * 重复调用会刷新到期日（取更晚的那个）。
     */
    public void startTruce(int polityA, int polityB, long day) {
        if (polityA == polityB) {
            return;
        }
        long key = SimRules.stanceKey(polityA, polityB);
        long until = day + PEACE_COOLDOWN_DAYS;
        Long old = truceUntilDay.get(key);
        if (old == null || until > old) {
            truceUntilDay.put(key, until);
        }
    }

    /** 这对王国现在还在停战期里吗。 */
    public boolean inTruce(int polityA, int polityB, long day) {
        if (polityA == polityB) {
            return false;
        }
        Long until = truceUntilDay.get(SimRules.stanceKey(polityA, polityB));
        return until != null && day < until;
    }

    /** 停战到期日（那天起可以再宣战），没停战返回 0。 */
    public long truceUntilDay(int polityA, int polityB) {
        Long until = truceUntilDay.get(SimRules.stanceKey(polityA, polityB));
        return until == null ? 0L : until;
    }

    /**
     * 取走今天到期的停战（到期日 &le; 今天），返回它们的 stance key。
     * 调用方（{@link SandboxSim}）负责把对应关系改回 {@link Stance#PEACE}。
     *
     * @return 到期的 key 列表（按建立的先后顺序）
     */
    public List<Long> takeExpiredTruces(long day) {
        List<Long> expired = null;
        var it = truceUntilDay.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Long> entry = it.next();
            if (entry.getValue() <= day) {
                if (expired == null) {
                    expired = new ArrayList<>();
                }
                expired.add(entry.getKey());
                it.remove();
            }
        }
        return expired == null ? List.of() : expired;
    }

    /** 清掉所有跟这个王国有关的停战记录（灭国时调）。 */
    public void clearTrucesFor(int polityId) {
        truceUntilDay.keySet().removeIf(key -> lowIdOf(key) == polityId || highIdOf(key) == polityId);
    }

    /** 把 stance key 拆回两个王国 id。 */
    public static int lowIdOf(long key) {
        return (int) (key >> 32);
    }

    /** 把 stance key 拆回两个王国 id（大的那个）。 */
    public static int highIdOf(long key) {
        return (int) (key & 0xFFFFFFFFL);
    }

    /** 清空（{@link SandboxSim#resetToEmpty()} 用）。 */
    public void clear() {
        alliances.clear();
        truceUntilDay.clear();
        nextAllianceId = 1;
    }
}
