package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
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

    private CreatureDotSource() {}

    /** 取当前要画的羊 / 狼位置；不在客户端世界且没有快照时返回空表。 */
    public static List<Dot> collect(Minecraft minecraft) {
        List<Dot> dots = new ArrayList<>();
        // v12：先按服务端快照的野兽表出点 —— 实体只在玩家 ACTIVE_RADIUS 格内实体化，
        // 俯瞰整张棋盘时远处的活物在客户端根本不存在，只能靠这一份。
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot != null) {
            for (SimSnapshot.CreatureInfo info : snapshot.creatures()) {
                if (dots.size() >= MAX_DOTS) {
                    break;
                }
                int y = FarTerrainClient.surfaceYAt((int) Math.floor(info.x()), (int) Math.floor(info.z()));
                dots.add(new Dot(info.x(), y + 0.5f, info.z(),
                        info.wolf() ? WOLF_COLOR : SHEEP_COLOR, info.wolf()));
            }
        }
        // 再补实体这一路：近景实体更准（y 跟着实体走），与快照点重合的跳过，免得一个活物俩点。
        if (minecraft != null && minecraft.level instanceof ClientLevel level) {
            for (Entity entity : level.entitiesForRendering()) {
                if (dots.size() >= MAX_DOTS) {
                    break;
                }
                if (!(entity instanceof CreatureEntity creature) || creature.isRemoved()) {
                    continue;
                }
                CreatureSpecies species = creature.getSpecies();
                boolean wolf;
                if (species == CreatureSpecies.WOLF) {
                    wolf = true;
                } else if (species == CreatureSpecies.SHEEP) {
                    wolf = false;
                } else {
                    continue;
                }
                if (nearAny(dots, creature.getX(), creature.getZ())) {
                    continue;
                }
                dots.add(new Dot((float) creature.getX(), (float) creature.getY() + 0.5f,
                        (float) creature.getZ(), wolf ? WOLF_COLOR : SHEEP_COLOR, wolf));
            }
        }
        return dots;
    }

    /** 已有某点离 (x,z) 很近（同一头活物的快照点 + 实体点）。 */
    private static boolean nearAny(List<Dot> dots, double x, double z) {
        for (Dot dot : dots) {
            double dx = dot.x() - x;
            double dz = dot.z() - z;
            if (dx * dx + dz * dz < 4.0d) {
                return true;
            }
        }
        return false;
    }
}
