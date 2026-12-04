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
 * <p>挂在 {@link RenderLevelStageEvent.Stage#AFTER_ENTITIES}：这时区块各层（含半透明）都画完了，
 * 深度缓冲已经填好，远景网格照常吃深度测试 ⇒ 真方块在渲染距离内会把网格挡掉，缝隙自动由网格补。</p>
 *
 * <p>每帧先让 {@link FarTerrainClient} 处理收包 / 上传 / 剔除，再交给
 * {@link SandboxPixelRenderer} 画（像素风；它自己会退回直画路径）。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class FarTerrainRenderer {
    private FarTerrainRenderer() {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        FarTerrainClient.frame(minecraft);
        // 远景层走像素风（低分辨率离屏 + 调色板量化 + 抖动）；着色器/调色板加载失败时自动退回直画
        SandboxPixelRenderer.render(event);
    }
}
