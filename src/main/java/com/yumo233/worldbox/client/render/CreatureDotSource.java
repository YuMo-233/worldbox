package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureSpecies;

/** 纸片和地图点共用名册与真实体。只有旧版无编号的快照才需按距离配对。 */
public final class CreatureDotSource {
    public static final int SHEEP_COLOR = 0xFFEDEDED;
    public static final int WOLF_COLOR = 0xFF6E6E6E;
    public static final int MAX_DOTS = SimSnapshot.MAX_CREATURES_IN_SNAPSHOT;

    public record Dot(float x, float y, float z, int color, boolean wolf) {
        /** Iris 使用原始 ARGB，两种原生顶点缓冲均按 ABGR 存放。 */
        public int abgr() { return TerritoryClaim.packColor(color, 255); }
    }
    public record InspectionDot(Dot dot, CreatureEntity entity, SimSnapshot.CreatureInfo creature) {}
    record Animal(CreatureEntity entity, SimSnapshot.CreatureInfo info, SpriteMotion.Path path) {
        int id() { return entity != null ? entity.getCreatureId() : info.id(); }
        CreatureSpecies species() { return entity != null ? entity.getSpecies() : info.species(); }
        boolean live() { return entity != null; }
    }

    private static ClientLevel cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static long heightStamp;
    private static SimSnapshot cachedSnapshot;
    private static List<Animal> animals = List.of();
    private static List<InspectionDot> inspectionDots = List.of();

    private CreatureDotSource() {}

    static List<Animal> sample(ClientLevel level, SimSnapshot snapshot, float seconds) {
        long tick = level.getGameTime();
        long stamp = FarTerrainClient.heightmapStamp();
        if (level == cachedLevel && tick == cachedTick && snapshot == cachedSnapshot && stamp == heightStamp) {
            return animals;
        }
        List<SimSnapshot.CreatureInfo> roster = snapshot == null ? List.of() : snapshot.creatures();
        boolean legacy = !roster.isEmpty() && roster.getFirst().id() <= 0;
        boolean[] replaced = legacy ? new boolean[roster.size()] : null;
        Set<Integer> ids = new HashSet<>();
        List<Animal> next = new ArrayList<>(roster.size());
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof CreatureEntity creature) || creature.isRemoved()) continue;
            int id = creature.getCreatureId() > 0 ? creature.getCreatureId() : -creature.getId();
            if (!ids.add(id)) continue;
            if (legacy) replaceLegacy(roster, replaced, creature);
            if (!creature.isAlive() || creature.isInvisible()) continue;
            next.add(new Animal(creature, null, ResidentSpritePositions.livePath(creature)));
            if (next.size() >= MAX_DOTS) break;
        }
        if (snapshot != null && FarTerrainClient.heightmap() != null) {
            Map<Integer, Animal> previous = new HashMap<>();
            if (!legacy && level == cachedLevel && stamp == heightStamp && cachedSnapshot != null
                    && snapshot.day() >= cachedSnapshot.day() && snapshot.day() - cachedSnapshot.day() <= 1
                    && snapshot.phase() == cachedSnapshot.phase() && snapshot.size() == cachedSnapshot.size()) {
                for (Animal old : animals) if (!old.live()) previous.put(old.info.id(), old);
            }
            for (int i = 0; i < roster.size() && next.size() < MAX_DOTS; i++) {
                var info = roster.get(i);
                if (legacy ? replaced[i] : !ids.add(info.id())) continue;
                if (!(info.x() >= 0 && info.z() >= 0 && info.x() < snapshot.size() && info.z() < snapshot.size())) continue;
                int y = FarTerrainClient.surfaceYAt((int) info.x(), (int) info.z());
                var point = new SpriteMotion.Point(info.x(), y + 1 + ResidentSpritePositions.FEET_LIFT, info.z());
                Animal old = previous.get(info.id());
                SpriteMotion.Path path = old == null || old.species() != info.species() ? SpriteMotion.Path.still(point)
                        : SpriteMotion.observe(old.path, point, seconds, snapshot.speed() > 0 ? 0.15f : 0,
                                (float) info.species().moveSpeed() + 0.1f, ResidentSpritePositions::followsGround);
                next.add(new Animal(null, info, path));
            }
        }
        cachedTick = tick;
        cachedLevel = level;
        cachedSnapshot = snapshot;
        heightStamp = stamp;
        if (!next.equals(animals)) animals = List.copyOf(next);
        return animals;
    }

    private static void replaceLegacy(List<SimSnapshot.CreatureInfo> roster, boolean[] replaced, CreatureEntity entity) {
        int match = -1;
        double nearest = 4.0;
        for (int i = 0; i < roster.size(); i++) {
            var info = roster.get(i);
            if (replaced[i] || info.species() != entity.getSpecies()) continue;
            double dx = info.x() - entity.getX(), dz = info.z() - entity.getZ();
            double distance = dx * dx + dz * dz;
            if (distance < nearest) {
                nearest = distance;
                match = i;
            }
        }
        if (match >= 0) replaced[match] = true;
    }

    public static List<Dot> collect(Minecraft minecraft) {
        if (minecraft == null || minecraft.level == null) return List.of();
        float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
        List<Dot> dots = new ArrayList<>();
        List<InspectionDot> targets = new ArrayList<>();
        for (var animal : sample(minecraft.level, SimClientState.snapshot(), 0)) {
            var feet = animal.live() ? animal.path.at(partial) : animal.path.end();
            Dot dot = dot(animal.species(), feet.x(), feet.y() - ResidentSpritePositions.FEET_LIFT, feet.z());
            dots.add(dot);
            targets.add(new InspectionDot(dot, animal.entity, animal.info));
        }
        inspectionDots = targets;
        return dots;
    }

    static Dot dot(CreatureSpecies species, float x, float y, float z) {
        int color = species == CreatureSpecies.SHEEP ? SHEEP_COLOR : species == CreatureSpecies.WOLF ? WOLF_COLOR
                : species == CreatureSpecies.LOCUST ? 0xffafc351 : species == CreatureSpecies.BOAR ? 0xff9f6343
                : species == CreatureSpecies.RAT ? 0xffb79a9b : 0xffd55049;
        return new Dot(x, y + 0.5f, z, color, species == CreatureSpecies.WOLF);
    }

    static void reset() {
        cachedLevel = null;
        cachedSnapshot = null;
        cachedTick = Long.MIN_VALUE;
        animals = List.of();
        clearInspectionDots();
    }

    public static void clearInspectionDots() {
        inspectionDots = List.of();
    }

    public static List<InspectionDot> inspectionDots(ClientLevel level) {
        return level == cachedLevel ? inspectionDots : List.of();
    }
}
