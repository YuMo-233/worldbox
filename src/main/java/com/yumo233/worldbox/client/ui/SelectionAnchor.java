package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.render.CreatureDotSource;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.client.setup.PlacementOverlay;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.ui.SelectionPlacement.Anchor;
import com.yumo233.worldbox.net.SimSnapshot;
import net.minecraft.client.Minecraft;

/** 与点击共用本帧相机、远景画布和已经插值的目标位置。 */
final class SelectionAnchor {
    private SelectionAnchor() {}

    static Anchor current(Minecraft mc, SimSnapshot snapshot, int kind, int id, double scale) {
        var camera = SandboxInputHandler.camera(mc);
        boolean overview = ViewPhase.overview(mc);
        var canvas = overview ? PlacementOverlay.lockedCanvas(mc, camera) : null;
        var spot = SimClientState.groundHit();
        if (spot == null) spot = IndividualSelection.distantPoint();
        if (spot != null) return project(camera, canvas, spot.x(), spot.y(), spot.z(), scale);

        if (IndividualSelection.active()) {
            int resident = IndividualSelection.residentId();
            int creature = IndividualSelection.creatureId();
            var entity = IndividualSelection.liveEntity();
            var sprite = resident > 0 ? ResidentRenderer.inspectionSprite(mc, resident)
                    : ResidentRenderer.inspectionCreature(mc, creature, entity);
            if (sprite != null) {
                var box = InspectionPicking.sprite(camera, canvas, sprite);
                if (box == null) return null;
                return new Anchor((box.left() + box.right()) / (2 * scale),
                        (box.top() + box.bottom()) / (2 * scale), (box.right() - box.left()) / (2 * scale));
            }
            if (overview) {
                for (var item : CreatureDotSource.inspectionDots(mc.level)) {
                    boolean match = item.entity() != null
                            ? item.entity() == entity || creature > 0 && item.entity().getCreatureId() == creature
                            : creature > 0 && item.creature() != null && item.creature().id() == creature;
                    if (match) {
                        var dot = item.dot();
                        return project(camera, canvas, dot.x(), dot.y(), dot.z(), scale);
                    }
                }
            }
            if (entity == null || entity.isRemoved() || !entity.isAlive() || entity.isInvisible()) {
                var previous = IndividualSelection.lastResidentPosition();
                return previous == null ? null : project(camera, canvas, previous.x, previous.y, previous.z, scale);
            }
            var pos = entity.getPosition(mc.getTimer().getGameTimeDeltaPartialTick(false));
            var head = project(camera, null, pos.x, pos.y + entity.getBbHeight() * 0.85, pos.z, scale);
            if (head == null) return null;
            var bounds = InspectionPicking.model(camera, entity, entity.getBoundingBox().move(pos.subtract(entity.position())));
            if (bounds == null) return head;
            // 近景留出人物自身的宽度，面板不能盖住头部或挡住再次点选。
            double radius = Math.max(head.x() - bounds.left() / scale, bounds.right() / scale - head.x());
            return new Anchor(head.x(), head.y(), Math.max(0, radius));
        }

        var plate = snapshot.labels() ? NameplateOverlay.displayed(kind, id) : null;
        if (plate != null) {
            return new Anchor((plate.left() + plate.width() / 2) / scale,
                    (plate.top() + plate.height() / 2) / scale, plate.width() / (2 * scale));
        }
        if (kind == SimSnapshot.SELECT_CITY) {
            var city = snapshot.city(id);
            if (city != null) return aboveGround(camera, canvas, city.x() + 0.5, city.z() + 0.5, 6, scale);
        } else if (kind == SimSnapshot.SELECT_ARMY && snapshot.army(id) != null) {
            return aboveGround(camera, canvas, SimClientState.armyX(id), SimClientState.armyZ(id), 4, scale);
        }
        return null;
    }

    private static Anchor aboveGround(ScreenProjector.Camera camera, ScreenRay.Canvas canvas,
                                      double x, double z, double offset, double scale) {
        int height = FarTerrainClient.surfaceYAt((int) Math.floor(x), (int) Math.floor(z));
        return project(camera, canvas, x, Math.max(height, FarTerrainClient.seaLevel()) + offset, z, scale);
    }

    static Anchor project(ScreenProjector.Camera camera, ScreenRay.Canvas canvas,
                          double x, double y, double z, double scale) {
        var point = canvas == null ? ScreenProjector.project(camera, x, y, z) : canvas.project(x, z);
        if (!ScreenProjector.visible(camera, point, Double.POSITIVE_INFINITY)) return null;
        return new Anchor(point.screenX() / scale, point.screenY() / scale, 0);
    }
}
