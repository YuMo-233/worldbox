package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;

import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 俯瞰段不画真方块地形层（ADR 0009 §2.3）。
 *
 * <p>只掐 {@code renderSectionLayer}：这个私有方法在 1.21.1 里被
 * {@code solid / cutoutMipped / cutout / translucent / tripwire} 五档地形层各调一次
 * （{@code LevelRenderer.java:972-976} 与 {@code 1184-1207}），实体、方块实体、天气、粒子
 * 走的是别的路径，掐了它不会连带消失。</p>
 *
 * <p><strong>不许改成 {@code @Overwrite}</strong>：Sodium 0.8.13 的
 * {@code net.caffeinemc.mods.sodium.mixin.core.render.world.LevelRendererMixin}
 * 已经 Overwrite 了同一个方法。我们靠 mixin 优先级 {@code 1500}（高于 Sodium 默认的 1000）
 * 保证自己的 HEAD 注入先跑；装不装 Sodium 都要实测。</p>
 */
@Mixin(value = LevelRenderer.class, priority = 1500)
public abstract class LevelRendererMixin {
    /** 沙盘相机升到云层上方时，原版云片会整块挡住城市。只在该维度俯视时略过。 */
    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void worldbox$clearBoardView(CallbackInfo ci) {
        IrisCompat.refreshForRender();
        if (!ViewState.MIXIN_ENABLED || IrisCompat.active()) return;
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (com.yumo233.worldbox.sandbox.SandboxDimension.isSandbox(level)
                && (ViewState.get().overviewCameraLocked()
                || com.yumo233.yumoai.client.photo.PhotoModeClient.active())) {
            ci.cancel();
        }
    }


    @Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true)
    private void worldbox$hideRealTerrain(RenderType renderType, double x, double y, double z,
                                          Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        // 总开关只给 G47 的 before 截图用：关掉等于回到交付 A 的行为（俯瞰段也画真方块）
        if (!ViewState.MIXIN_ENABLED) {
            return;
        }
        // 影子通道由 Iris 发起，远景相机的可见性门控只用于主场景。
        if (IrisCompat.shadowPass()) return;
        IrisCompat.refreshForRender();
        if (IrisCompat.active()) {
            if (isTerrainLayer(renderType)) {
                IrisCompat.noteTerrainPassThrough();
            }
            return;
        }
        // 首次进入和切局时远景还在后台构建。当前世界有可用网格以后才能接管真实层。
        if (!ViewState.HIDE_REAL_BLOCKS || !isTerrainLayer(renderType) || !FarTerrainClient.hasMesh()) {
            return;
        }
        ViewState.hiddenLayerCalls.incrementAndGet();
        ci.cancel();
    }

    /** 只认这五档地形层；别的 RenderType 万一也走这个方法，照常画。 */
    private static boolean isTerrainLayer(RenderType type) {
        return type == RenderType.solid()
                || type == RenderType.cutoutMipped()
                || type == RenderType.cutout()
                || type == RenderType.translucent()
                || type == RenderType.tripwire();
    }
}
