package com.yumo233.worldbox.client.render;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.net.SimSnapshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** One position source for resident paper sprites and the far zoom dots. */
final class ResidentSpritePositions {
    static final float FEET_LIFT = 0.03f;
    private static final float MAX_DAY_STEP = 2.01f;
    private static final float MAX_PACKET_STEP = 1.5f;
    private static final float MAX_LIVE_TICK_STEP = 2.0f;

    record Entry(SimSnapshot.ResidentInfo resident, SpriteMotion.Path path, float movedAt) {}
    record Live(AbstractResident entity, SpriteMotion.Path path) {}
    record Frame(Map<Integer, Entry> roster, Map<Integer, Live> live, float seconds, float partialTick,
                 VoxelSurface surface) {
        SpriteMotion.Point feet(SpriteMotion.Path path, boolean live) {
            SpriteMotion.Point point = path.at(live ? partialTick : seconds);
            if (live || surface == null) return point;
            int x = (int) Math.floor(point.x());
            int z = (int) Math.floor(point.z());
            // 原版方块仍会画。取脚下这一列和已提交的远景格顶，只加贴地间隙。
            float ground = Math.max(surface.fineHeight(x, z), surface.renderedTopY(x, z) - SeamMask.SINK_DEPTH);
            return new SpriteMotion.Point(point.x(), ground + FEET_LIFT, point.z());
        }
    }

    private ClientLevel level;
    private SimSnapshot snapshot;
    private ClientLevel sceneLevel;
    private SimSnapshot sceneSnapshot;
    private final SceneIdentities identities = new SceneIdentities();
    private long heightStamp = Long.MIN_VALUE;
    private long liveTick = Long.MIN_VALUE;
    private boolean liveForScene;
    private boolean sceneLiveDirty;
    private boolean heightReady;
    private SpriteMotion.Clock clock = new SpriteMotion.Clock();
    private Map<Integer, Entry> roster = Map.of();
    private Map<Integer, Live> live = Map.of();

    Frame frame(ClientLevel nextLevel, SimSnapshot next, long millis, float partialTick, boolean paused,
                boolean scene) {
        if (nextLevel != level || next == null || snapshot == null || next.day() < snapshot.day()
                || next.phase() != snapshot.phase() || next.size() != snapshot.size()) {
            resetMotion();
            ResidentSprites.reset();
        }
        level = nextLevel;
        boolean running = !paused && next != null && next.phase() == SimSnapshot.PHASE_RUNNING && next.speed() > 0;
        float seconds = clock.advance(millis, running);
        refreshLive(nextLevel, scene);
        if (next != null) refreshRoster(next, seconds, running);
        return new Frame(roster, live, seconds, partialTick, scene ? FarTerrainClient.renderedSurface() : null);
    }

    void acceptSceneSnapshot(ClientLevel nextLevel, SimSnapshot next) {
        if (nextLevel != sceneLevel) {
            identities.clear();
            sceneLevel = nextLevel;
            sceneSnapshot = null;
        }
        if (next == sceneSnapshot) return;
        Set<Integer> bodies = new HashSet<>();
        for (var entity : nextLevel.entitiesForRendering()) {
            if (entity instanceof AbstractResident resident && resident.getResidentId() > 0 && !resident.isRemoved()) {
                bodies.add(resident.getId());
            }
        }
        boolean newBoard = replacesResidents(sceneSnapshot, next);
        identities.acceptSnapshot(newBoard, bodies);
        sceneSnapshot = next;
        if (newBoard) resetMotion();
    }

    static boolean replacesResidents(SimSnapshot before, SimSnapshot after) {
        if (before == null || after == null) return false;
        if (after.day() < before.day() || after.size() != before.size()) return true;
        if (after.cities().isEmpty()) return !before.cities().isEmpty();
        // 同层预设可以在第零天直接换城，编号会复用，已存在的城址不会移动。
        if (after.day() != 0 || before.cities().equals(after.cities())) return false;
        for (SimSnapshot.CityInfo city : after.cities()) {
            SimSnapshot.CityInfo old = before.city(city.id());
            if (old != null && (old.x() != city.x() || old.z() != city.z())) return true;
        }
        return false;
    }

    SceneIdentities sceneIdentities() {
        return identities;
    }

    boolean sceneRetired(AbstractResident resident) {
        return resident.level() == sceneLevel && !identities.eligible(resident.getId());
    }

    void invalidateSceneLive() {
        sceneLiveDirty = true;
    }

    private void refreshRoster(SimSnapshot next, float seconds, boolean running) {
        long stamp = FarTerrainClient.heightmapStamp();
        boolean ready = FarTerrainClient.heightmap() != null;
        if (next == snapshot && ready == heightReady && stamp == heightStamp) return;
        boolean sameTerrain = ready && heightReady && stamp == heightStamp;
        long days = snapshot == null ? 0 : next.day() - snapshot.day();
        Map<Integer, Entry> updated = new TreeMap<>();
        for (SimSnapshot.ResidentInfo resident : next.residents()) {
            Entry old = roster.get(resident.id());
            SpriteMotion.Path path = null;
            float movedAt = seconds;
            if (ready && Float.isFinite(resident.x()) && Float.isFinite(resident.z())
                    && resident.x() >= 0 && resident.x() < next.size() && resident.z() >= 0 && resident.z() < next.size()) {
                int y = FarTerrainClient.surfaceYAt((int) Math.floor(resident.x()), (int) Math.floor(resident.z()));
                SpriteMotion.Point target = new SpriteMotion.Point(resident.x(), y + 1.0f + FEET_LIFT, resident.z());
                boolean sameResident = old != null && old.path != null && resident.cityId() == old.resident.cityId();
                if (sameResident && sameTerrain && days <= 1) {
                    float duration = days == 1 ? 2.0f / Math.max(1, next.speed())
                            : Math.max(0.05f, Math.min(0.15f, seconds - old.movedAt));
                    path = SpriteMotion.observe(old.path, target, running ? seconds : old.path.endAt(),
                            running ? duration : 0, days == 1 ? MAX_DAY_STEP : MAX_PACKET_STEP,
                            ResidentSpritePositions::followsGround);
                    if (path == old.path) movedAt = old.movedAt;
                    if (path != old.path && path.start().equals(path.end())) ResidentSprites.forget(resident.id());
                } else {
                    path = SpriteMotion.Path.still(target);
                    ResidentSprites.forget(resident.id());
                }
            }
            updated.put(resident.id(), new Entry(resident, path, movedAt));
        }
        for (int id : roster.keySet()) if (!updated.containsKey(id)) ResidentSprites.forget(id);
        if (!updated.equals(roster)) roster = updated;
        snapshot = next;
        heightReady = ready;
        heightStamp = stamp;
    }

    private void refreshLive(ClientLevel level, boolean scene) {
        long tick = level.getGameTime();
        if (tick == liveTick && scene == liveForScene && !sceneLiveDirty) return;
        liveTick = tick;
        liveForScene = scene;
        sceneLiveDirty = false;
        Map<Integer, Live> found = new TreeMap<>();
        for (var entity : level.entitiesForRendering()) {
            if (!(entity instanceof AbstractResident resident) || resident.isRemoved()) continue;
            if (scene && !identities.eligible(resident.getId())) continue;
            int id = resident.getResidentId() > 0 ? resident.getResidentId() : -resident.getId();
            found.putIfAbsent(id, new Live(resident, livePath(resident)));
        }
        if (!found.equals(live)) live = found;
    }

    static boolean followsGround(SpriteMotion.Point from, SpriteMotion.Point to) {
        return SpriteMotion.followsGround(from, to, FarTerrainClient::surfaceYAt, FarTerrainClient.seaLevel());
    }

    static SpriteMotion.Path livePath(net.minecraft.world.entity.Entity entity) {
        SpriteMotion.Point end = feet(entity.position());
        SpriteMotion.Point start = feet(entity.getPosition(0.0f));
        return start.distanceXZ(end) > MAX_LIVE_TICK_STEP || Math.abs(start.y() - end.y()) > 2
                ? SpriteMotion.Path.still(end) : SpriteMotion.Path.step(start, end, 0, 1);
    }

    private static SpriteMotion.Point feet(Vec3 point) {
        return new SpriteMotion.Point((float) point.x, (float) point.y + FEET_LIFT, (float) point.z);
    }

    void reset() {
        level = null;
        sceneLevel = null;
        sceneSnapshot = null;
        identities.clear();
        resetMotion();
    }

    private void resetMotion() {
        snapshot = null;
        heightStamp = Long.MIN_VALUE;
        liveTick = Long.MIN_VALUE;
        sceneLiveDirty = false;
        heightReady = false;
        clock = new SpriteMotion.Clock();
        roster = Map.of();
        live = Map.of();
    }

    /** 同层换局时，仍在客户端追踪的旧模型不能代表复用编号的新居民。 */
    static final class SceneIdentities {
        private Set<Integer> previousBodies = Set.of();
        private final Set<Integer> retired = new HashSet<>();

        void acceptSnapshot(boolean newBoard, Set<Integer> bodies) {
            if (newBoard) {
                for (int entityId : previousBodies) {
                    if (bodies.contains(entityId)) retired.add(entityId);
                }
            }
            retired.retainAll(bodies);
            previousBodies = bodies;
        }

        boolean eligible(int entityId) {
            return !retired.contains(entityId);
        }

        Set<Integer> represented(Map<Integer, Integer> drawn) {
            Set<Integer> residents = new HashSet<>();
            drawn.forEach((entityId, residentId) -> {
                if (residentId > 0 && eligible(entityId)) residents.add(residentId);
            });
            return residents;
        }

        void clear() {
            previousBodies = Set.of();
            retired.clear();
        }
    }
}
