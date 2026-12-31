package com.yumo233.worldbox.client;

import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.ui.SandboxCameraController;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** 在相机定向和投影取值前推进视角，地形、合成和本帧投影共用同一个进度。 */
@OnlyIn(Dist.CLIENT)
public final class ViewStateClient {

    /** 上一次看到的 {@link ViewState#transitionGeneration()}：变了就说明刚起了一次视角段渐变。 */
    private static long lastGeneration;

    private ViewStateClient() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        var camera = event.getCamera();
        if (camera != minecraft.gameRenderer.getMainCamera() || camera.isDetached()) {
            return;
        }
        // Camera.setup 此时只换了实体，position 还是上一帧。按本帧插值眼位先于俯瞰定向更新。
        update(minecraft, camera.getEntity().getEyePosition((float) event.getPartialTick()).y
                + SandboxCameraController.cameraOffset(camera));
    }

    @SubscribeEvent
    public static void onFov(ViewportEvent.ComputeFov event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.usedConfiguredFov() && event.getCamera() == minecraft.gameRenderer.getMainCamera()
                && event.getCamera().isDetached()) {
            // 第三人称的碰撞退距要等 setup 完成才知道，主投影前只更新一次。
            update(minecraft, event.getCamera().getPosition().y);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            FarTerrainClient.reset();
            ViewState.get().forget();
        }
    }

    private static void update(Minecraft minecraft, double cameraY) {
        if (minecraft.level == null || minecraft.player == null
                || !SandboxDimension.KEY.equals(minecraft.level.dimension())) {
            // 不在沙盘里：状态机复位，别在别的维度把地形藏了
            ViewState.get().forget();
            return;
        }
        FarTerrainClient.bindLevel(minecraft.level);
        ViewState state = ViewState.get();
        state.update(cameraY, System.nanoTime() / 1_000_000L);
        // 原有中心渐变只由视角段切换触发。区块到达、网格上传不会重启或延长它。
        long generation = state.transitionGeneration();
        if (generation != lastGeneration) {
            lastGeneration = generation;
            ViewTransition.beginView();
        }
    }
}
