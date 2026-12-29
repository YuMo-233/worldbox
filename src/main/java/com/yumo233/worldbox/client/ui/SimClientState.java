package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.advisor.CouncilSite;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotInbox;

/**
 * 客户端这边「最近一份模拟快照」的落脚点（渲染线程只读）。
 *
 * <p>网络线程把快照丢进 {@link SimSnapshotInbox}，这里每帧 {@link #frame()} 取一次；
 * 拿到新的一份时把旧的挪去 {@link #previous()}，渲染层就能在两份之间插值 ——
 * 行军旗帜之所以看起来是滑的，靠的就是这个（工单 §army flag）。</p>
 *
 * <p>选中用「本地乐观更新」：点下去立刻改本地面板（不用等一个来回），
 * 等服务端推回来的快照里选中一致了再把本地覆盖清掉。</p>
 */
public final class SimClientState {

    private static volatile SimSnapshot current;
    private static volatile SimSnapshot previous;
    private static volatile long receivedNanos;

    /** -1 = 没有本地覆盖，跟随服务端快照。 */
    private static volatile int overrideKind = -1;
    private static volatile int overrideId;
    private static volatile CouncilSite site;

    public static void markSite(CouncilSite choice) { site = choice; }

    public static CouncilSite markedSite() {
        return selectedKind() == SimSnapshot.SELECT_NONE ? site : null;
    }

    private SimClientState() {}

    /** 每帧开头调一次：把 inbox 里的最新快照收进来。 */
    public static void frame() {
        SimSnapshot fresh = SimSnapshotInbox.poll();
        if (fresh != null) {
            accept(fresh);
        }
    }

    /** 收一份新快照（网络线程之外也可以直接调，测试用）。 */
    public static void accept(SimSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        previous = current;
        if (previous == null || previous.size() != snapshot.size() || snapshot.day() < previous.day()
                || previous.phase() != snapshot.phase() || snapshot.selectedKind() != SimSnapshot.SELECT_NONE
                && overrideKind < 0) site = null;
        current = snapshot;
        if (previous == null || !java.util.Objects.equals(previous.ending(), snapshot.ending())
                || !previous.achievements().equals(snapshot.achievements())) {
            EndingClientState.accept(snapshot);
        }
        receivedNanos = System.nanoTime();
        if (overrideKind >= 0 && overrideKind == snapshot.selectedKind() && overrideId == snapshot.selectedId()) {
            overrideKind = -1;
            overrideId = 0;
        }
    }

    public static SimSnapshot snapshot() {
        return current;
    }

    public static SimSnapshot previous() {
        return previous;
    }

    public static boolean hasSnapshot() {
        return current != null;
    }

    public static void reset() {
        current = null;
        site = null;
        previous = null;
        receivedNanos = 0L;
        overrideKind = -1;
        overrideId = 0;
        EndingClientState.reset();
        SimSnapshotInbox.clear();
    }

    // ---------------------------------------------------------------- 时间 / 插值

    /** 当前速度档位对应的一天多少毫秒；暂停时 0。 */
    public static long periodMillis() {
        SimSnapshot snapshot = current;
        if (snapshot == null) {
            return 0L;
        }
        return switch (snapshot.speed()) {
            case 1 -> 2000L;
            case 2 -> 1000L;
            case 4 -> 500L;
            case 8 -> 250L;
            default -> 0L;
        };
    }

    /** 收到这份快照到现在过了多少毫秒。 */
    public static long elapsedMillis() {
        if (receivedNanos == 0L) {
            return 0L;
        }
        return Math.max(0L, (System.nanoTime() - receivedNanos) / 1_000_000L);
    }

    /** 距离下一次自动推进还剩多少毫秒；暂停或没数据返回 0。 */
    public static long countdownMillis() {
        SimSnapshot snapshot = current;
        if (snapshot == null) {
            return 0L;
        }
        long declared = snapshot.nextTickInMillis();
        if (declared <= 0L || declared == Long.MAX_VALUE) {
            return 0L;
        }
        return Math.max(0L, declared - elapsedMillis());
    }

    /** 两份快照之间的插值系数：刚收到是 0，快推进到下一天时逼近 1。 */
    public static double interpFraction() {
        long period = periodMillis();
        if (period <= 0L) {
            return 1.0;
        }
        double fraction = elapsedMillis() / (double) period;
        return Math.max(0.0, Math.min(1.0, fraction));
    }

    /**
     * 军队的插值坐标：上一份快照里有这支队就线性插值，没有就直接用当前坐标。
     */
    public static double armyX(int armyId) {
        SimSnapshot now = current;
        if (now == null) {
            return 0.0;
        }
        SimSnapshot.ArmyInfo army = now.army(armyId);
        if (army == null) {
            return 0.0;
        }
        SimSnapshot before = previous;
        SimSnapshot.ArmyInfo old = before == null ? null : before.army(armyId);
        if (old == null) {
            return army.x();
        }
        double t = interpFraction();
        return old.x() + (army.x() - old.x()) * t;
    }

    public static double armyZ(int armyId) {
        SimSnapshot now = current;
        if (now == null) {
            return 0.0;
        }
        SimSnapshot.ArmyInfo army = now.army(armyId);
        if (army == null) {
            return 0.0;
        }
        SimSnapshot before = previous;
        SimSnapshot.ArmyInfo old = before == null ? null : before.army(armyId);
        if (old == null) {
            return army.z();
        }
        double t = interpFraction();
        return old.z() + (army.z() - old.z()) * t;
    }

    // ---------------------------------------------------------------- 选中

    public static void setLocalSelection(int kind, int id) {
        site = null;
        if (kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY) {
            overrideKind = kind;
            overrideId = id;
        } else {
            overrideKind = SimSnapshot.SELECT_NONE;
            overrideId = 0;
        }
    }

    public static int selectedKind() {
        if (overrideKind >= 0) {
            return overrideKind;
        }
        SimSnapshot snapshot = current;
        return snapshot == null ? SimSnapshot.SELECT_NONE : snapshot.selectedKind();
    }

    public static int selectedId() {
        if (overrideKind >= 0) {
            return overrideId;
        }
        SimSnapshot snapshot = current;
        return snapshot == null ? 0 : snapshot.selectedId();
    }
}
