package com.yumo233.worldbox.client.render;

import java.util.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.ResidentEntityTypes;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.ResidentDuty;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** 名册里的近景居民只作展示，不加入世界、寻路或参与采集。真实体一到即让位。 */
final class ResidentModels {
    private static final int LIMIT = 96;
    private static final Map<Integer, AbstractResident> models = new HashMap<>();
    private static ClientLevel level;

    static void reset() {
        models.clear();
        level = null;
    }

    // 原版实体着色器在乘视图矩阵前用顶点坐标算雾距。把相机平移移到模型上，保留视图中的倾角和偏移。
    static void setModelView(Matrix4f target, Matrix4f view, Vec3 eye) {
        target.set(view).translate((float) eye.x, (float) eye.y, (float) eye.z);
    }

    static void placeModel(PoseStack pose, Vec3 eye, double x, double y, double z) {
        pose.translate(x - eye.x, y - eye.y, z - eye.z);
    }

    static int draw(Minecraft mc, Camera camera, Matrix4f view, Matrix4f projection,
                    ResidentSpritePositions.Frame frame, SimSnapshot snapshot, Collection<Integer> drawn) {
        if (mc.level != level) { reset(); level = mc.level; }
        var occupied = new HashSet<>(drawn);
        occupied.addAll(frame.live().keySet());
        var visible = new HashSet<Integer>();
        var clip = new Matrix4f(projection).mul(view);
        var point = new Vector4f();
        var eye = camera.getPosition();
        var stack = RenderSystem.getModelViewStack();
        try (var storage = new ByteBufferBuilder(32768)) {
            setModelView(stack.pushMatrix(), view, eye);
            RenderSystem.applyModelViewMatrix();
            try {
                var buffers = MultiBufferSource.immediate(storage);
                var pose = new PoseStack();
                for (var entry : frame.roster().values()) {
                    var info = entry.resident();
                    if (entry.path() == null || occupied.contains(info.id())) continue;
                    var feet = frame.feet(entry.path(), false);
                    if (Math.hypot(feet.x() - eye.x, feet.z() - eye.z) > 128) continue;
                    point.set(feet.x(), feet.y() + 0.9f, feet.z(), 1).mul(clip);
                    if (point.w <= 0 || Math.abs(point.x) > point.w + 2 || Math.abs(point.y) > point.w + 2
                            || Math.abs(point.z) > point.w + 2) continue;
                    var city = snapshot.city(info.cityId());
                    if (city == null) continue;
                    var polity = snapshot.polity(city.polityId());
                    String race = polity == null ? "human" : polity.race();
                    var type = ResidentEntityTypes.typeFor(race);
                    var model = models.get(info.id());
                    if (model == null || model.getType() != type) {
                        model = type.create(level);
                        if (model == null) continue;
                        model.setResidentId(info.id());
                        model.setRaceKey(race);
                        models.put(info.id(), model);
                    }
                    visible.add(info.id());
                    model.setCityId(city.id());
                    model.setOwnerUuid(polity == null ? "" : polity.playerUuid());
                    model.setDuty(ResidentDuty.fromOrdinal(info.duty()));
                    model.setOutfit(info.job(), city.tier());
                    model.setAppearance(info.appearance());
                    model.setPos(feet.x(), feet.y(), feet.z());
                    model.tickCount = (int) level.getGameTime();
                    float dx = entry.path().end().x() - entry.path().start().x();
                    float dz = entry.path().end().z() - entry.path().start().z();
                    float yaw = dx == 0 && dz == 0 ? info.id() * 137 % 360 : (float) Math.toDegrees(Math.atan2(-dx, dz));
                    model.yBodyRotO = model.yBodyRot = model.yHeadRotO = model.yHeadRot = yaw;
                    pose.pushPose();
                    placeModel(pose, eye, feet.x(), feet.y(), feet.z());
                    var renderer = mc.getEntityRenderDispatcher().getRenderer(model);
                    renderer.render(model, yaw, frame.partialTick(), pose, buffers,
                            renderer.getPackedLightCoords(model, frame.partialTick()));
                    pose.popPose();
                    if (visible.size() >= LIMIT) break;
                }
                buffers.endBatch();
            } finally {
                stack.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
        models.keySet().retainAll(visible);
        return visible.size();
    }
}
