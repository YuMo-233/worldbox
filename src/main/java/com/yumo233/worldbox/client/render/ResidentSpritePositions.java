package com.yumo233.worldbox.client.render;

import java.util.Map;
import java.util.TreeMap;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.net.SimSnapshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** One position source for resident paper sprites and the far zoom dots. */
final class ResidentSpritePositions {
    private static final float FEET_LIFT = 0.03f;
    private static final float MAX_DAY_STEP = 2.01f;
    private static final float MAX_PACKET_STEP = 1.5f;
    private static final float MAX_LIVE_TICK_STEP = 2.0f;

    record Entry(SimSnapshot.ResidentInfo resident, SpriteMotion.Path path, float movedAt) {}
    record Live(AbstractResident entity, SpriteMotion.Path path) {}
    record Frame(Map<Integer, Entry> roster, Map<Integer, Live> live, float seconds, float partialTick) {}

    private ClientLevel level;
    private SimSnapshot snapshot;
    private long heightStamp = Long.MIN_VALUE;
    private long liveTick = Long.MIN_VALUE;
    private boolean heightReady;
    private SpriteMotion.Clock clock = new SpriteMotion.Clock();
    private Map<Integer, Entry> roster = Map.of();
    private Map<Integer, Live> live = Map.of();

    Frame frame(ClientLevel nextLevel, SimSnapshot next, long millis, float partialTick, boolean paused) {
        if (nextLevel != level || next == null || snapshot == null
                || next.day() < snapshot.day() || next.phase() != snapshot.phase() || next.size() != snapshot.size()) {
            reset();
            level = nextLevel;
            ResidentSprites.reset();
        }
        boolean running = !paused && next != null && next.phase() == SimSnapshot.PHASE_RUNNING && next.speed() > 0;
        float seconds = clock.advance(millis, running);
        refreshLive(nextLevel);
        if (next != null) refreshRoster(next, seconds, running);
        return new Frame(roster, live, seconds, partialTick);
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
                            (from, to) -> SpriteMotion.followsGround(from, to, FarTerrainClient::surfaceYAt,
                                    FarTerrainClient.seaLevel()));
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

    private void refreshLive(ClientLevel level) {
        long tick = level.getGameTime();
        if (tick == liveTick) return;
        liveTick = tick;
        Map<Integer, Live> found = new TreeMap<>();
        for (var entity : level.entitiesForRendering()) {
            if (!(entity instanceof AbstractResident resident) || resident.isRemoved()) continue;
            int id = resident.getResidentId() > 0 ? resident.getResidentId() : -resident.getId();
            SpriteMotion.Point end = feet(resident.position());
            SpriteMotion.Point start = feet(resident.getPosition(0.0f));
            SpriteMotion.Path path = start.distanceXZ(end) > MAX_LIVE_TICK_STEP || Math.abs(start.y() - end.y()) > 2
                    ? SpriteMotion.Path.still(end) : SpriteMotion.Path.step(start, end, 0, 1);
            found.putIfAbsent(id, new Live(resident, path));
        }
        if (!found.equals(live)) live = found;
    }

    private static SpriteMotion.Point feet(Vec3 point) {
        return new SpriteMotion.Point((float) point.x, (float) point.y + FEET_LIFT, (float) point.z);
    }

    void reset() {
        level = null;
        snapshot = null;
        heightStamp = Long.MIN_VALUE;
        liveTick = Long.MIN_VALUE;
        heightReady = false;
        clock = new SpriteMotion.Clock();
        roster = Map.of();
        live = Map.of();
    }
}
