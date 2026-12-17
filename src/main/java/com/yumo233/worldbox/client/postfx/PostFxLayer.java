package com.yumo233.worldbox.client.postfx;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 全屏后期链（Item 372 P4）：关卡的 AFTER_LEVEL 阶段把主帧过一条 PostChain
 * （assets/worldbox/shaders/post/sandbox_post.json：sandbox_fx → blit）。
 * 只在沙盘维度生效；载入失败就记一条日志停用，不影响原版画面。
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PostFxLayer {
    private static final ResourceLocation POST = ResourceLocation.fromNamespaceAndPath(
            WorldBoxMod.MODID, "shaders/post/sandbox_post.json");

    private static PostChain chain;
    private static boolean failed;
    private static int lastWidth;
    private static int lastHeight;

    private PostFxLayer() {
    }

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !SandboxDimension.isSandbox(mc.level) || failed) {
            return;
        }
        RenderTarget target = mc.getMainRenderTarget();
        try {
            if (chain == null) {
                chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), target, POST);
                lastWidth = target.width;
                lastHeight = target.height;
                chain.resize(lastWidth, lastHeight);
                WorldBoxMod.LOGGER.info("[worldbox-postfx] post chain 载入 {}", POST);
            } else if (target.width != lastWidth || target.height != lastHeight) {
                lastWidth = target.width;
                lastHeight = target.height;
                chain.resize(lastWidth, lastHeight);
            }
            chain.setUniform("Shock", PostFxState.shock());
            chain.process(event.getPartialTick().getRealtimeDeltaTicks());
            // PostPass 结束时解绑了输出，后续阶段还要画，重新绑回主帧
            target.bindWrite(false);
        } catch (Exception e) {
            failed = true;
            WorldBoxMod.LOGGER.error("[worldbox-postfx] post chain 失败，已停用", e);
        }
    }
}
