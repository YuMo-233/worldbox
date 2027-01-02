package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.yumoai.client.photo.PhotoModeClient;

import net.minecraft.client.Minecraft;

/** 王国工具的悬停预览和地图点击共用同一个指针落点。 */
final class RealmHover {
    private RealmHover() {}

    static void tick(Minecraft minecraft) {
        PlayerTools.Target target = null;
        if ((minecraft.isWindowActive() || GodAim.pointerInjected()) && PlayerTools.targeting()) {
            target = pick(minecraft, GodAim.cursorX(minecraft), GodAim.cursorY(minecraft));
        }
        PlayerTools.hover(target);
    }

    static PlayerTools.Target pick(Minecraft minecraft, double guiX, double guiY) {
        boolean useCrosshair = minecraft.mouseHandler.isMouseGrabbed()
                && guiX == minecraft.getWindow().getGuiScaledWidth() / 2.0D
                && guiY == minecraft.getWindow().getGuiScaledHeight() / 2.0D;
        return pick(minecraft, guiX, guiY, useCrosshair);
    }

    static PlayerTools.Target pick(Minecraft minecraft, double guiX, double guiY, boolean useCrosshair) {
        if (!ViewPhase.inSandbox(minecraft) || minecraft.screen != null
                || minecraft.getOverlay() != null || minecraft.options.hideGui || PhotoModeClient.active()
                || ViewTransition.active() || SetupClientState.selecting() || EndingPanel.available()
                || SandboxInputHandler.godMapCovered(minecraft, guiX, guiY)) {
            return null;
        }

        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) return null;

        if (snapshot.labels()) {
            var plate = NameplateOverlay.pick(minecraft, guiX, guiY);
            if (plate != null) {
                if (plate.kind() != SimSnapshot.SELECT_CITY) return null;
                var city = snapshot.city(plate.id());
                return city == null ? null : PlayerTools.Target.city(city);
            }
        }

        var camera = SandboxInputHandler.camera(minecraft);
        var ground = InspectionPicking.selectedGround(minecraft, camera, snapshot, guiX, guiY, useCrosshair);
        return ground == null ? null : PlayerTools.Target.point(ground.blockX(), ground.blockZ());
    }
}
