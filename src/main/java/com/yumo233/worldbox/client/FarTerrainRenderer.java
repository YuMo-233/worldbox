package com.yumo233.worldbox.client;

import net.minecraft.client.Minecraft;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;

/**
 * 远景网格的渲染钩子。
 *
 * <p>挂在 {@link RenderLevelStageEvent.Stage#AFTER_ENTITIES}：此时不透明方块和实体已写深度，
 * 半透明水面稍后才画。近景接手依据是这一帧的深度，不能根据收包或编译状态挖洞。</p>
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
        if (stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                && stage != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (IrisCompat.shadowPass()) return;
        if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            if (IrisCompat.active()) FarTerrainClient.drawWithIris(event, true);
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        FarTerrainClient.frame(minecraft);
        if (IrisCompat.active()) {
            FarTerrainClient.drawWithIris(event, false);
            return;
        }
        IrisTerrainRenderer.release();
        // 远景层走像素风（低分辨率离屏 + 调色板量化 + 抖动）；着色器/调色板加载失败时自动退回直画
        SandboxPixelRenderer.render(event);
    }
}
