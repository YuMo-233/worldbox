package com.yumo233.worldbox.client;

import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 每帧在<strong>画地形之前</strong>推进 {@link ViewState}。
 *
 * <p>挑 {@code AFTER_SKY} 这一档：它刚好在 {@code LevelRenderer} 开始逐个 section 画方块层之前，
 * 所以同一帧里 mixin 读到的 {@link ViewState#HIDE_REAL_BLOCKS} 和远景用的 {@code progress}
 * 是同一份值（放在 AFTER_ENTITIES 会晚一帧，红圈边缘会闪）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ViewStateClient {

    private ViewStateClient() {
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null
                || !SandboxDimension.KEY.equals(minecraft.level.dimension())) {
            // 不在沙盘里：状态机复位，别在别的维度把地形藏了
            ViewState.get().forget();
            return;
        }
        double cameraY = minecraft.gameRenderer.getMainCamera().getPosition().y;
        ViewState.get().update(cameraY, System.nanoTime() / 1_000_000L);
    }
}
