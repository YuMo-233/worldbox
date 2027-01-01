package com.yumo233.worldbox.client.ui;

import java.util.HashMap;
import java.util.Map;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.CouncilSite;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * 客户端这边「最近一份模拟快照」的落脚点（渲染线程只读）。
 *
 * <p>网络线程解码后在主线程把快照放进 {@link SimSnapshotInbox}，这里每刻 {@link #frame()} 取一次；
 * 军队坐标另按军号保存进行中的插值，收到同日的选中或命令快照也可以继续走完。</p>
 *
 * <p>选中用「本地乐观更新」：点下去立刻改本地面板（不用等一个来回），
 * 等服务端推回来的快照里选中一致了再把本地覆盖清掉。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SimClientState {

    private static volatile SimSnapshot current;
    private static volatile SimSnapshot previous;
    private static volatile long receivedNanos;
    private static volatile ArmyMotion armyMotion = ArmyMotion.EMPTY;
    private static Object snapshotLevel;
    private static long armyFrameNanos;

    /** -1 = 没有本地覆盖，跟随服务端快照。 */
    private static volatile int overrideKind = -1;
    private static volatile int overrideId;
    private static long selectionRevision;

    /** 地块和个体共用 SELECT_NONE，靠本地点选次数区分换目标与原目标刷新。 */
    static long selectionRevision() { return selectionRevision; }

    private static volatile CouncilSite site;
    private static GroundSelection ground;

    record GroundSelection(int cityId, ScreenRay.Hit hit) {
        boolean matches(int kind, int id) {
            return cityId == 0 ? kind == SimSnapshot.SELECT_NONE : kind == SimSnapshot.SELECT_CITY && id == cityId;
        }
    }

    static void pinGround(int cityId, ScreenRay.Hit hit) {
        ground = new GroundSelection(cityId, hit);
    }

    static ScreenRay.Hit groundHit() {
        return ground != null && !IndividualSelection.active() && ground.matches(selectedKind(), selectedId())
                ? ground.hit() : null;
    }

    public static void markSite(CouncilSite choice) { site = choice; }

    public static CouncilSite markedSite() {
        return selectedKind() == SimSnapshot.SELECT_NONE ? site : null;
    }

    private SimClientState() {}

    /** 包回调切回客户端主线程后，按当前连接与世界登记。 */
    public static void receive(Object source, SimSnapshot snapshot) {
        ClientAccess.receive(source, snapshot);
    }

    static void receive(Object source, Object connection, Object sandboxLevel, SimSnapshot snapshot) {
        SimSnapshotInbox.offer(source, connection, sandboxLevel, snapshot);
    }

    /** 客户端刻末把 inbox 里的最新快照收进来。 */
    public static void frame() {
        accept(ClientAccess.pollFrame());
    }

    static SimSnapshot pollFrame(Object connection, Object level) {
        if (snapshotLevel != level) {
            resetState();
            snapshotLevel = level;
        }
        return SimSnapshotInbox.poll(connection, level);
    }

    /** 收一份新快照（网络线程之外也可以直接调，测试用）。 */
    public static void accept(SimSnapshot snapshot) {
        accept(snapshot, System.nanoTime());
    }

    static void accept(SimSnapshot snapshot, long nanos) {
        if (snapshot == null) {
            return;
        }
        previous = current;
        updateArmyMotion(previous, snapshot, nanos);
        boolean newGame = previous == null || previous.size() != snapshot.size() || snapshot.day() < previous.day()
                || previous.phase() != snapshot.phase();
        if (newGame || snapshot.selectedKind() != SimSnapshot.SELECT_NONE && overrideKind < 0) site = null;
        if (newGame || ground != null && overrideKind < 0
                && !ground.matches(snapshot.selectedKind(), snapshot.selectedId())) ground = null;
        current = snapshot;
        if (previous == null || !java.util.Objects.equals(previous.ending(), snapshot.ending())) {
            EndingClientState.accept(snapshot);
        }
        receivedNanos = nanos;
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
        resetState();
        snapshotLevel = null;
        SimSnapshotInbox.clear();
    }

    @EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
    public static final class ClientAccess {
        private ClientAccess() {}

        private static void receive(Object source, SimSnapshot snapshot) {
            Minecraft client = Minecraft.getInstance();
            ClientLevel level = client.level;
            if (SandboxDimension.isSandbox(level)) {
                SimClientState.receive(source, client.getConnection(), level, snapshot);
            }
        }

        private static SimSnapshot pollFrame() {
            Minecraft client = Minecraft.getInstance();
            return SimClientState.pollFrame(client.getConnection(), client.level);
        }

        @SubscribeEvent
        public static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel() instanceof ClientLevel level) {
                unload(level, Minecraft.getInstance().level);
            }
        }
    }

    static void unload(Object level, Object currentLevel) {
        // 切维度的回调可在同一渲染帧完成，该帧可能没有客户端 tick。
        if (level != null && level == currentLevel) {
            reset();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    private static void resetState() {
        IndividualSelection.clear();
        current = null;
        site = null;
        ground = null;
        previous = null;
        receivedNanos = 0L;
        armyMotion = ArmyMotion.EMPTY;
        armyFrameNanos = 0L;
        overrideKind = -1;
        overrideId = 0;
        EndingClientState.reset();
    }

    // ---------------------------------------------------------------- 时间 / 插值

    /** 当前速度档位对应的一天多少毫秒；暂停时 0。 */
    public static long periodMillis() {
        return periodMillis(current);
    }

    private static long periodMillis(SimSnapshot snapshot) {
        if (snapshot == null) {
            return 0L;
        }
        if (snapshot.trialTime() >= 0 && snapshot.speed() > 0)
            return com.yumo233.worldbox.sim.SimControl.TRIAL_DAY_TICKS * 50L / snapshot.speed();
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

    /** 旗帜、行军线和点选在同一画面帧使用同一个坐标时刻。 */
    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        armyFrameNanos = System.nanoTime();
    }

    public static double armyX(int armyId) {
        return armyPosition(armyId, armySampleTime()).x();
    }

    public static double armyZ(int armyId) {
        return armyPosition(armyId, armySampleTime()).z();
    }

    private static long armySampleTime() {
        return armyFrameNanos == 0L ? System.nanoTime() : armyFrameNanos;
    }

    record ArmyPosition(double x, double z) {
        private static final ArmyPosition ABSENT = new ArmyPosition(0, 0);

        ArmyPosition toward(ArmyPosition target, double progress) {
            return new ArmyPosition(x + (target.x - x) * progress, z + (target.z - z) * progress);
        }

        double distance(ArmyPosition other) {
            return Math.hypot(x - other.x, z - other.z);
        }
    }

    private record ArmyTrack(ArmyPosition start, ArmyPosition turn, ArmyPosition end,
                             double startedAt, double turnsAt) {
        ArmyPosition at(double now) {
            if (now <= startedAt) return start;
            if (now >= startedAt + 1) return end;
            if (now < turnsAt) return start.toward(turn, (now - startedAt) / (turnsAt - startedAt));
            return turn.toward(end, (now - turnsAt) / (startedAt + 1 - turnsAt));
        }
    }

    private record ArmyMotion(Map<Integer, ArmyTrack> tracks, double days, long nanos, long period) {
        private static final ArmyMotion EMPTY = new ArmyMotion(Map.of(), 0, 0, 0);

        double at(long time) {
            return period == 0L ? days : days + Math.max(0L, time - nanos) / (period * 1_000_000.0);
        }
    }

    static ArmyPosition armyPosition(int armyId, long nanos) {
        ArmyMotion motion = armyMotion;
        ArmyTrack track = motion.tracks().get(armyId);
        if (track != null) return track.at(motion.at(nanos));
        SimSnapshot latest = current;
        SimSnapshot.ArmyInfo army = latest == null ? null : latest.army(armyId);
        return army == null ? ArmyPosition.ABSENT : new ArmyPosition(army.x(), army.z());
    }

    private static void updateArmyMotion(SimSnapshot before, SimSnapshot next, long nanos) {
        boolean sameGame = before != null && before.phase() == next.phase()
                && before.size() == next.size() && before.day() <= next.day();
        ArmyMotion previousMotion = sameGame ? armyMotion : ArmyMotion.EMPTY;
        double now = previousMotion.at(nanos);
        boolean nextDay = sameGame && next.day() - before.day() == 1;
        boolean keepTrack = sameGame && (next.day() == before.day() || nextDay);
        long period = periodMillis(next);
        int marchDistance = sameGame ? Math.max(before.marchSpeed(), next.marchSpeed()) : 0;
        Map<Integer, ArmyTrack> tracks = new HashMap<>();
        for (SimSnapshot.ArmyInfo army : next.armies()) {
            ArmyPosition end = new ArmyPosition(army.x(), army.z());
            ArmyTrack oldTrack = previousMotion.tracks().get(army.id());
            SimSnapshot.ArmyInfo old = sameGame ? before.army(army.id()) : null;
            boolean sameArmy = keepTrack && oldTrack != null && old != null && old.polityId() == army.polityId();
            ArmyTrack track = new ArmyTrack(end, end, end, now, now);
            if (sameArmy && oldTrack.end().equals(end)) {
                track = oldTrack;
            } else if (sameArmy && nextDay && period > 0
                    && Math.abs((long) army.x() - old.x()) <= marchDistance
                    && Math.abs((long) army.z() - old.z()) <= marchDistance) {
                ArmyPosition start = oldTrack.at(now);
                ArmyPosition turn = oldTrack.end();
                double first = start.distance(turn);
                double second = turn.distance(end);
                track = new ArmyTrack(start, turn, end, now, now + first / (first + second));
            }
            tracks.put(army.id(), track);
        }
        armyMotion = new ArmyMotion(Map.copyOf(tracks), now, nanos, period);
    }

    // ---------------------------------------------------------------- 选中

    public static void setLocalSelection(int kind, int id) {
        selectionRevision++;
        IndividualSelection.clear();
        site = null;
        ground = null;
        if (kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY) {
            overrideKind = kind;
            overrideId = id;
        } else {
            overrideKind = SimSnapshot.SELECT_NONE;
            overrideId = 0;
        }
    }

    public static int selectedKind() {
        if (IndividualSelection.active()) return SimSnapshot.SELECT_NONE;
        if (overrideKind >= 0) {
            return overrideKind;
        }
        SimSnapshot snapshot = current;
        return snapshot == null ? SimSnapshot.SELECT_NONE : snapshot.selectedKind();
    }

    public static int selectedId() {
        if (IndividualSelection.active()) return 0;
        if (overrideKind >= 0) {
            return overrideId;
        }
        SimSnapshot snapshot = current;
        return snapshot == null ? 0 : snapshot.selectedId();
    }
}
