package com.yumo233.worldbox.client.postfx;

import java.io.File;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewFx;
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
 * （assets/worldbox/shaders/post/sandbox_post.json：blit → sandbox_fx → sandbox_pixel）。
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
    /** 后期总开关的上次状态：只在翻转时打一条日志（开关来回切时的证据行）。 */
    private static boolean lastEnabled = true;
    /** Item 428 探针：主帧计数 + 探针标志（run/worldbox-postfx-probe.flag 存在时整屏染洋红）。 */
    private static long frames;
    private static boolean probeTint;

    /** Item 522：run/worldbox-postfx-probe.flag 是否存在——每帧重读，删掉下一帧探针就关。 */
    private static boolean probeFlag(Minecraft mc) {
        return new File(mc.gameDirectory, "worldbox-postfx-probe.flag").exists();
    }

    /** Item 446 拆分单：像素化后处理的固定像素格大小（一个艺术像素 = 4×4 物理像素，与近段像素档同口径）。 */
    private static final float PIXEL_POST_SCALE = 4.0F;
    /** 像素后处理接入状态的上次值：只在翻转时打一条日志（开关/光影来回切时的证据行）。 */
    private static boolean pixelPostLogged;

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
        // 后期总开关：关=整帧不画后期链（场景里「后期关」基线与「后期开」同帧对照用）。
        if (!ViewFx.postFxEnabled()) {
            if (lastEnabled) {
                lastEnabled = false;
                WorldBoxMod.LOGGER.info("[postfx] master=off（总开关关：本帧起不画后期链）");
            }
            return;
        }
        if (!lastEnabled) {
            lastEnabled = true;
            WorldBoxMod.LOGGER.info("[postfx] master=on");
        }
        try {
            if (chain == null) {
                chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), target, POST);
                lastWidth = target.width;
                lastHeight = target.height;
                chain.resize(lastWidth, lastHeight);
                probeTint = new File(mc.gameDirectory, "worldbox-postfx-probe.flag").exists();
                WorldBoxMod.LOGGER.info("[worldbox-postfx] post chain 载入 {}", POST);
                WorldBoxMod.LOGGER.info("[postfx] chain=ok shader=sandbox_fx");
                WorldBoxMod.LOGGER.info("[worldbox-postfx] probe flag={} size={}x{}", probeTint, lastWidth, lastHeight);
            } else if (target.width != lastWidth || target.height != lastHeight) {
                lastWidth = target.width;
                lastHeight = target.height;
                chain.resize(lastWidth, lastHeight);
            }
            // 白色暗角本身只跟交战事件走；ViewFx.shockTest 是验证口（拍对照帧用）。
            chain.setUniform("Shock", ViewFx.shockTest() >= 0 ? ViewFx.shockTest() : PostFxState.shock());
            // 晨昏着色跟随本机沙盘的太阳，不能在固定白天时仍染上夜色。
            long dayTime = mc.level != null && Config.SANDBOX_DAYLIGHT_CYCLE.get() ? mc.level.getDayTime() : 6000L;
            chain.setUniform("AtmosHaze", ViewFx.atmosHaze() ? 1.0F : 0.0F);
            chain.setUniform("AtmosTimeTint", ViewFx.atmosTimeTint() ? 1.0F : 0.0F);
            chain.setUniform("PostTonemap", ViewFx.postTonemap() ? 1.0F : 0.0F);
            chain.setUniform("PostDof", ViewFx.postDof() ? 1.0F : 0.0F);
            chain.setUniform("AtmosTime", (float) dayTime);
            // Item 384 Phase C：浮尘微粒 / 体积光（默认关）。FxTime 用墙钟秒，粒子会缓漂。
            chain.setUniform("FxTime", (float) ((System.nanoTime() % 3_600_000_000_000L) / 1.0e9));
            chain.setUniform("DustParticles", ViewFx.dustParticles() ? 1.0F : 0.0F);
            chain.setUniform("GodRays", ViewFx.godRays() ? 1.0F : 0.0F);
            // Item 522：探针标志每帧重读（删掉 flag 下一帧就关），成品交付图才不会带紫块。
            chain.setUniform("Probe", (probeFlag(mc) || ViewFx.probe()) ? 2.0F : 0.0F);
            // Item 446 拆分单：像素化后处理。开关（client.pixelPostFx）开 且 光影在用 时，
            // 链的最后一遍把整屏压成像素格 —— 在光影处理完画面之后作为最后一步接入；
            // 其余情况（开关关 / 不开光影）这一遍逐像素直通，结果与改动前一致。
            // 每帧读配置与光影状态：来回切只影响后续帧，不重建链、无残留。
            boolean pixelPost = Config.PIXEL_POST_FX.get() && IrisCompat.active();
            if (pixelPost != pixelPostLogged) {
                pixelPostLogged = pixelPost;
                WorldBoxMod.LOGGER.info("[worldbox-postfx] 像素后处理{}（开关={}，光影={}）",
                        pixelPost ? "已接入：最后一遍压像素格" : "直通",
                        Config.PIXEL_POST_FX.get(), IrisCompat.active());
            }
            chain.setUniform("Pixelate", pixelPost ? 1.0F : 0.0F);
            chain.setUniform("PixelScale", PIXEL_POST_SCALE);
            chain.process(event.getPartialTick().getRealtimeDeltaTicks());
            frames++;
            if (frames == 1 || frames % 120 == 0) {
                WorldBoxMod.LOGGER.info("[worldbox-postfx] frame n={} probe={} probeFlag={} size={}x{}",
                        frames, probeFlag(mc) || ViewFx.probe(), probeTint, target.width, target.height);
            }
            // PostPass 结束时解绑了输出，后续阶段还要画，重新绑回主帧
            target.bindWrite(false);
        } catch (Exception e) {
            failed = true;
            WorldBoxMod.LOGGER.error("[worldbox-postfx] post chain 失败，已停用", e);
        }
    }
}
