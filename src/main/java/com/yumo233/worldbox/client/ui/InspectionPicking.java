package com.yumo233.worldbox.client.ui;

import java.util.HashSet;
import java.util.Set;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.render.CreatureDotSource;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.client.setup.PlacementOverlay;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.net.SimSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** 读取当前画面的个体命中，所有距离均使用 GUI 逻辑像素。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
final class InspectionPicking {
    private static final double DOT_RADIUS = 4.0;

    private InspectionPicking() {}

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        CreatureDotSource.clearInspectionDots();
    }

    record Individual(LivingEntity entity, int rosterId, SimSnapshot.CreatureInfo creature, ScreenRay.Hit site) {
        Individual(LivingEntity entity, int rosterId) { this(entity, rosterId, null, null); }

        static Individual animal(LivingEntity entity, SimSnapshot.CreatureInfo info, double x, double y, double z) {
            ScreenRay.Hit site = info != null && info.id() <= 0
                    ? new ScreenRay.Hit((int) Math.floor(x), (int) Math.floor(z), x, y, z) : null;
            return new Individual(entity, 0, info, site);
        }
    }

    record Hit(Individual target, double left, double top, double right, double bottom, double depth, int layer) {
        Hit(Individual target, double left, double top, double right, double bottom, double depth) {
            this(target, left, top, right, bottom, depth, 0);
        }

        double distance(double x, double y) {
            double dx = Math.max(0, Math.max(left - x, x - right));
            double dy = Math.max(0, Math.max(top - y, y - bottom));
            return dx * dx + dy * dy;
        }
    }

    static Individual individual(Minecraft minecraft, ScreenProjector.Camera camera, double x, double y,
                                 boolean useCrosshair) {
        boolean overview = ViewPhase.overview(minecraft);
        LivingEntity crosshair = useCrosshair ? IndividualSelection.underCrosshair(minecraft) : null;
        if (!overview && crosshair != null && crosshair.isAlive()) return new Individual(crosshair, 0);

        double blockDepth = Double.POSITIVE_INFINITY;
        if (!overview && useCrosshair && minecraft.hitResult != null
                && minecraft.hitResult.getType() == HitResult.Type.BLOCK) {
            var point = minecraft.hitResult.getLocation();
            var block = ScreenProjector.project(camera, point.x, point.y, point.z);
            if (block != null) blockDepth = block.depth();
        }

        ScreenRay.Canvas canvas = overview ? PlacementOverlay.lockedCanvas(minecraft, camera) : null;
        Hit best = null;
        Set<Integer> spriteIds = new HashSet<>();
        int layer = 0;
        for (var sprite : ResidentRenderer.inspectionSprites(minecraft)) {
            if (sprite.entity() != null) {
                spriteIds.add(sprite.entity().getId());
                if (!sprite.entity().isAlive() || sprite.entity().isInvisible()) continue;
            }
            Hit candidate = sprite(camera, canvas, sprite, ++layer);
            if (candidate != null && candidate.depth() < blockDepth && better(candidate, best, x, y)) best = candidate;
        }
        if (overview) {
            for (var inspectionDot : CreatureDotSource.inspectionDots(minecraft.level)) {
                LivingEntity entity = inspectionDot.entity();
                if (entity != null && (!entity.isAlive() || entity.isInvisible())) continue;
                var dot = inspectionDot.dot();
                var point = project(camera, canvas, dot.x(), dot.y(), dot.z());
                if (!ScreenProjector.visible(camera, point, Double.POSITIVE_INFINITY)) continue;
                Hit candidate = dot(Individual.animal(entity, inspectionDot.creature(), dot.x(), dot.y(), dot.z()), point);
                if (better(candidate, best, x, y)) best = candidate;
            }
        }
        if (overview || !useCrosshair) {
            float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
            for (Entity entity : minecraft.level.entitiesForRendering()) {
                if (!IndividualSelection.selectable(entity) || !entity.isAlive() || entity.isInvisible()
                        || entity.isSpectator() || spriteIds.contains(entity.getId())) continue;
                if (ResidentRenderer.showingSprites() && (entity instanceof com.yumo233.worldbox.entity.AbstractResident
                        || entity instanceof com.yumo233.worldbox.entity.CreatureEntity)) continue;
                var living = (LivingEntity) entity;
                var position = entity.getPosition(partial);
                double distance = position.distanceToSqr(camera.x(), camera.y(), camera.z());
                if (!entity.shouldRenderAtSqrDistance(distance)) continue;
                Hit candidate = model(camera, living, entity.getBoundingBox().move(position.subtract(entity.position())));
                if (candidate != null && better(candidate, best, x, y)) best = candidate;
            }
        }
        return best == null ? null : best.target();
    }

    static Hit sprite(ScreenProjector.Camera camera, ScreenRay.Canvas canvas, ResidentRenderer.InspectionSprite sprite) {
        return sprite(camera, canvas, sprite, 0);
    }

    private static Hit sprite(ScreenProjector.Camera camera, ScreenRay.Canvas canvas,
                              ResidentRenderer.InspectionSprite sprite, int layer) {
        var feet = project(camera, canvas, sprite.x(), sprite.y(), sprite.z());
        if (feet == null) return null;
        Individual target = sprite.creature() == null ? new Individual(sprite.entity(), sprite.id())
                : Individual.animal(null, sprite.creature(), sprite.x(), sprite.y(), sprite.z());
        if (sprite.dot()) {
            return ScreenProjector.visible(camera, feet, Double.POSITIVE_INFINITY) ? dot(target, feet) : null;
        }
        float[] basis = new float[4];
        SpriteMath.uprightBasis(sprite.yaw(), basis);
        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        for (double h : new double[]{-sprite.halfWidth(), sprite.halfWidth()}) {
            for (double v : new double[]{sprite.bottom(), sprite.top()}) {
                var corner = project(camera, canvas, sprite.x() + h * basis[0] + v * basis[2],
                        sprite.y(), sprite.z() + h * basis[1] + v * basis[3]);
                if (corner == null) continue;
                left = Math.min(left, corner.screenX());
                right = Math.max(right, corner.screenX());
                top = Math.min(top, corner.screenY());
                bottom = Math.max(bottom, corner.screenY());
            }
        }
        if (right < 0 || bottom < 0 || left >= camera.screenWidth() || top >= camera.screenHeight()) return null;
        return new Hit(target, left, top, right, bottom, canvas == null ? feet.depth() : feet.distance(), layer);
    }

    private static Hit dot(Individual target, ScreenProjector.Projected point) {
        return new Hit(target, point.screenX(), point.screenY(), point.screenX(), point.screenY(), point.depth());
    }

    private static ScreenProjector.Projected project(ScreenProjector.Camera camera, ScreenRay.Canvas canvas,
                                                    double x, double y, double z) {
        return canvas == null ? ScreenProjector.project(camera, x, y, z) : canvas.project(x, z);
    }

    static Hit model(ScreenProjector.Camera camera, LivingEntity entity, AABB box) {
        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        double depth = Double.POSITIVE_INFINITY;
        for (double x : new double[]{box.minX, box.maxX}) {
            for (double y : new double[]{box.minY, box.maxY}) {
                for (double z : new double[]{box.minZ, box.maxZ}) {
                    var point = ScreenProjector.project(camera, x, y, z);
                    if (point == null) continue;
                    left = Math.min(left, point.screenX());
                    right = Math.max(right, point.screenX());
                    top = Math.min(top, point.screenY());
                    bottom = Math.max(bottom, point.screenY());
                    depth = Math.min(depth, point.depth());
                }
            }
        }
        if (right < 0 || bottom < 0 || left >= camera.screenWidth() || top >= camera.screenHeight()) return null;
        return new Hit(new Individual(entity, 0), left, top, right, bottom, depth);
    }

    static boolean better(Hit candidate, Hit best, double x, double y) {
        double distance = candidate.distance(x, y);
        if (distance > DOT_RADIUS * DOT_RADIUS) return false;
        if (best == null) return true;
        double previous = best.distance(x, y);
        if (distance != previous) return distance < previous;
        if (candidate.layer() != best.layer()) return candidate.layer() > best.layer();
        return candidate.depth() < best.depth();
    }

    static int[] ground(Minecraft minecraft, ScreenProjector.Camera camera, SimSnapshot snapshot, double x, double y) {
        var hit = groundHit(minecraft, camera, snapshot, x, y);
        return hit == null ? null : new int[]{hit.blockX(), hit.blockZ()};
    }

    static ScreenRay.Hit selectedGround(Minecraft mc, ScreenProjector.Camera camera, SimSnapshot snapshot,
                                        double x, double y, boolean useCrosshair) {
        if (ViewPhase.overview(mc)) {
            var canvas = PlacementOverlay.lockedCanvas(mc, camera);
            var ore = ResidentRenderer.pickOre(mc, icon -> {
                var bounds = sprite(camera, canvas, icon);
                return bounds != null && bounds.distance(x, y) == 0;
            });
            if (ore != null) return new ScreenRay.Hit(ore.x(), ore.z(), ore.x() + 0.5, ore.y() + 1, ore.z() + 0.5);
        } else if (useCrosshair && mc.hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            var block = hit.getBlockPos();
            var pos = hit.getLocation();
            if (block.getX() < 0 || block.getZ() < 0 || block.getX() >= snapshot.size()
                    || block.getZ() >= snapshot.size()) return null;
            return new ScreenRay.Hit(block.getX(), block.getZ(), pos.x, pos.y, pos.z);
        }
        return groundHit(mc, camera, snapshot, x, y);
    }

    static ScreenRay.Hit groundHit(Minecraft minecraft, ScreenProjector.Camera camera, SimSnapshot snapshot,
                                   double x, double y) {
        ScreenRay.Canvas canvas = ViewPhase.overview(minecraft) ? PlacementOverlay.lockedCanvas(minecraft, camera) : null;
        int size = snapshot.size();
        var point = canvas != null ? canvas.trace(x, y, FarTerrainClient.seaLevel())
                : ScreenRay.trace(camera, x, y, size, (bx, bz) -> {
                    int surface = FarTerrainClient.surfaceYAt(bx, bz);
                    return surface < 0 ? -1 : Math.max(surface, FarTerrainClient.seaLevel());
                });
        if (point == null || point.blockX() < 0 || point.blockZ() < 0
                || point.blockX() >= size || point.blockZ() >= size) return null;
        if (canvas == null) return point;
        int surface = FarTerrainClient.surfaceYAt(point.blockX(), point.blockZ());
        return new ScreenRay.Hit(point.blockX(), point.blockZ(), point.x(), Math.max(surface, point.y()), point.z());
    }
}
