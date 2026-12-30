package com.yumo233.worldbox.client;

import net.minecraft.client.Minecraft;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.render.IrisSceneRenderer;

/**
 * 远景网格的渲染钩子。
 *
 * <p>光影路径在方块阶段提交远景地面，在实体阶段提交精灵，进入透明阶段后提交水面。
 * 近景与远景共用当前投影和深度。</p>
 *
 * <p>每帧先让 {@link FarTerrainClient} 处理收包 / 上传 / 剔除，再交给
 * {@link SandboxPixelRenderer} 画（像素风；它自己会退回直画路径）。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class FarTerrainRenderer {
    private FarTerrainRenderer() {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        var stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS
                && stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                && stage != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (IrisCompat.shadowPass()) return;
        boolean iris = IrisCompat.active();
        if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            if (iris) {
                FarTerrainClient.frame(Minecraft.getInstance());
                FarTerrainClient.drawWithIris(event, false);
            }
            return;
        }
        if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            if (iris) FarTerrainClient.drawWithIris(event, true);
            return;
        }
        if (iris) {
            IrisSceneRenderer.draw(event);
            return;
        }
        FarTerrainClient.frame(Minecraft.getInstance());
        IrisTerrainRenderer.release();
        // 远景用原有画布，基础着色器未就绪时回到直画。
        SandboxPixelRenderer.render(event);
    }
}
