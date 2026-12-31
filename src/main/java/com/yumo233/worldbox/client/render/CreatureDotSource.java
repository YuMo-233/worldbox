package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureSpecies;

/**
 * 野兽色点（Item 296）：远景 / 像素两层共用的取点口。
 *
 * <p>野兽在沙盘里是<b>真实体</b>（{@link CreatureEntity} 的子类），近景画得出来、一拉到远景就只剩
 * 几个像素、再远就整个消失 —— 玩家读到的是「世界是空的」。这里把羊 / 狼的实时位置整理成
 * 色点列表，两层各画一遍：远景层按树点同级的艺术像素画，像素层按画布像素画。</p>
 *
 * <p>颜色写死（工单 §3）：羊 {@code #EDEDED}、狼 {@code #6E6E6E}。不放配置项、不跟着王国色走 ——
 * 这是「有活物」的读数标记，不是势力信息。强盗不画（它只在袭城时存在，事件日志已经说得很清楚）。</p>
 */
public final class CreatureDotSource {

    /** 羊点颜色（ARGB），写死。 */
    public static final int SHEEP_COLOR = 0xFFEDEDED;
    /** 狼点颜色（ARGB），写死。 */
    public static final int WOLF_COLOR = 0xFF6E6E6E;
    /** 一帧最多取多少点：野兽表本身有上限，这里只是渲染侧的护栏。 */
    public static final int MAX_DOTS = 512;

    /**
     * 一个色点。
     *
     * @param x     世界 X
     * @param y     世界 Y（实体脚底 + 一点抬高，免得埋进地皮）
     * @param z     世界 Z
     * @param color ARGB 色（羊 / 狼二选一）
     * @param wolf  是不是狼
     */
    public record Dot(float x, float y, float z, int color, boolean wolf) {}
    public record InspectionDot(Dot dot, CreatureEntity entity) {}

    private static ClientLevel cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static List<CreatureEntity> cachedLive = List.of();
    private static List<InspectionDot> inspectionDots = List.of();

    private CreatureDotSource() {}

    /** 取当前要画的羊 / 狼位置；不在客户端世界且没有快照时返回空表。 */
    public static List<Dot> collect(Minecraft minecraft) {
        List<Dot> dots = new ArrayList<>();
        SimSnapshot snapshot = SimClientState.snapshot();
        List<SimSnapshot.CreatureInfo> roster = snapshot == null ? List.of() : snapshot.creatures();
        boolean[] replaced = new boolean[roster.size()];
        List<InspectionDot> targets = new ArrayList<>();
        if (minecraft != null && minecraft.level != null) {
            float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
            for (CreatureEntity creature : nearby(minecraft.level)) {
                if (dots.size() >= MAX_DOTS) break;
                if (creature.isRemoved()) continue;
                boolean wolf = creature.getSpecies() == CreatureSpecies.WOLF;
                var feet = creature.getPosition(partial);
                // Older snapshots carry no id. Replace at most one same-species roster dot,
                // and interpolate only the identified vanilla entity itself.
                int match = -1;
                double nearest = 4.0;
                for (int i = 0; i < roster.size(); i++) {
                    var candidate = roster.get(i);
                    if (replaced[i] || candidate.wolf() != wolf) continue;
                    double dx = candidate.x() - creature.getX();
                    double dz = candidate.z() - creature.getZ();
                    double distance = dx * dx + dz * dz;
                    if (distance < nearest) {
                        nearest = distance;
                        match = i;
                    }
                }
                if (match >= 0) replaced[match] = true;
                Dot dot = new Dot((float) feet.x, (float) feet.y + 0.5f, (float) feet.z,
                        wolf ? WOLF_COLOR : SHEEP_COLOR, wolf);
                dots.add(dot);
                targets.add(new InspectionDot(dot, creature));
            }
        }
        inspectionDots = targets;
        if (FarTerrainClient.heightmap() == null) return dots;
        for (int i = 0; i < roster.size() && dots.size() < MAX_DOTS; i++) {
            if (replaced[i]) continue;
            var info = roster.get(i);
            int y = FarTerrainClient.surfaceYAt((int) Math.floor(info.x()), (int) Math.floor(info.z()));
            Dot dot = new Dot(info.x(), y + 0.5f, info.z(), info.wolf() ? WOLF_COLOR : SHEEP_COLOR, info.wolf());
            dots.add(dot);
            targets.add(new InspectionDot(dot, null));
        }
        return dots;
    }

    private static List<CreatureEntity> nearby(ClientLevel level) {
        long tick = level.getGameTime();
        if (level == cachedLevel && tick == cachedTick) return cachedLive;
        List<CreatureEntity> found = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof CreatureEntity creature && !creature.isRemoved()
                    && (creature.getSpecies() == CreatureSpecies.WOLF || creature.getSpecies() == CreatureSpecies.SHEEP)
                    && ids.add(creature.getCreatureId() > 0 ? creature.getCreatureId() : -entity.getId())) {
                found.add(creature);
            }
        }
        cachedLevel = level;
        cachedTick = tick;
        cachedLive = found;
        return found;
    }

    static void reset() {
        cachedLevel = null;
        cachedTick = Long.MIN_VALUE;
        cachedLive = List.of();
        clearInspectionDots();
    }

    public static void clearInspectionDots() {
        inspectionDots = List.of();
    }

    public static List<InspectionDot> inspectionDots(ClientLevel level) {
        return level == cachedLevel ? inspectionDots : List.of();
    }
}
