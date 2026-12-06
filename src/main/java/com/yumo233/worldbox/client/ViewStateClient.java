package com.yumo233.worldbox.client;

import com.yumo233.worldbox.client.render.ViewTransition;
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

    /** 上一次看到的 {@link ViewState#transitionGeneration()}：变了就说明刚起了一次视角段渐变。 */
    private static long lastGeneration;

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
        ViewState state = ViewState.get();
        state.update(cameraY, System.nanoTime() / 1_000_000L);
        // 视角段切换（俯瞰↔近景）也走一遍中心渐变（ADR 0017，0.3 秒，和 ProjectionMorph 叠加）。
        // 这里只发个信号：真正抓帧要等本帧画完（GameRenderer.render 的 TAIL），抓到的才是旧画面。
        long generation = state.transitionGeneration();
        if (generation != lastGeneration) {
            lastGeneration = generation;
            ViewTransition.beginView();
        }
    }
}
