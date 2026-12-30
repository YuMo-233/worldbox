package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.far.VoxelFarPlane;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;

import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 沙盘俯瞰段把相机投影换成正交（ADR 0011 / 工单 §4）。
 *
 * <p>只包 {@code GameRenderer.getProjectionMatrix(double)} 的返回值：原版在
 * {@code renderLevel} 里拿到矩阵后 {@code RenderSystem.setProjectionMatrix}，
 * 地形 / 实体 / 粒子 / 天空全走同一个矩阵；GUI 用另外的投影，不受影响。
 * 裁剪视锥用的第二次调用也走这里，所以远裁剪面与可见性一致。</p>
 *
 * <p>非沙盘维度、{@code orthoWeight == 0}（近景段）、系统属性
 * {@code worldbox.view.ortho.off=true} 时原样返回，近景投影逐位等于改动前（G62）。</p>
 *
 * <p>GameRenderer 的 {@code getProjectionMatrix} 不被 Sodium 覆盖，不需要抢优先级；
 * 但装 Sodium 的默认性能档仍要实机验证（G69）。</p>
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {

    /** 和原版手部渲染一个量级的近裁剪面。 */
    private static final float ORTHO_NEAR = 0.05f;
    /** 俯瞰段远裁剪面：1024 盘对角线 1448，留足余量。 */
    private static final float ORTHO_FAR = 4096.0f;

    /** G66 按帧记录渐变权重与 m33；只在 300 ms 渐变期间打，平时不刷屏。 */
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-ortho");

    @Inject(method = "getDepthFar()F", at = @At("RETURN"), cancellable = true)
    private void worldbox$includeFarTerrainWithIris(CallbackInfoReturnable<Float> cir) {
        if (IrisCompat.active() && SandboxDimension.isSandbox(Minecraft.getInstance().level)) {
            // 近景、远景和 Iris 的深度重建使用同一个远裁剪面。区块加载距离由原版选项单独决定。
            cir.setReturnValue(Math.max(cir.getReturnValueF(), VoxelFarPlane.farPlane(SandboxParams.get().size())));
        }
    }

    @Inject(method = "getProjectionMatrix(D)Lorg/joml/Matrix4f;", at = @At("RETURN"), cancellable = true)
    private void worldbox$orthoProjection(double partialTick, CallbackInfoReturnable<Matrix4f> cir) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        // 排障开关：强制回到纯透视
        if (ProjectionMorph.isOrthoDisabled()) {
            return;
        }
        float weight = ViewState.get().orthoWeight();
        if (!(weight > 0.0f)) {
            return;
        }
        float aspect = (float) minecraft.getWindow().getWidth()
                / Math.max(1.0f, (float) minecraft.getWindow().getHeight());
        // 用活 fov（旁观者飞行是 77°，不是配置里的 70°）：渐变起点要和透视投影接得上
        double fovYDegrees = LiveFov.fovY(minecraft);
        double cameraY = minecraft.gameRenderer.getMainCamera().getPosition().y;
        float halfHeight = ProjectionMorph.viewHalfHeight(cameraY,
                SandboxParams.get().seaLevel(), fovYDegrees);
        Matrix4f result;
        if (weight >= 1.0f) {
            result = ProjectionMorph.ortho(halfHeight, aspect, ORTHO_NEAR, ORTHO_FAR);
        } else {
            // 中间态：orig 是原版透视矩阵（本 mixin 只改返回值，不把结果再灌回来）
            result = ProjectionMorph.blend(cir.getReturnValue(), weight, halfHeight, aspect,
                    ORTHO_NEAR, ORTHO_FAR);
            LOGGER.info("[worldbox] 投影过渡 weight={} m33={}",
                    String.format(java.util.Locale.ROOT, "%.3f", weight),
                    String.format(java.util.Locale.ROOT, "%.4f", result.m33()));
        }
        cir.setReturnValue(result);
    }

    /**
     * 中心渐变过渡的落笔点（ADR 0017 / Item 115）：放在 {@code render} 的 TAIL。
     *
     * <p>这一行是「本帧所有像素都画完、但还没 {@code blitToScreen} 上屏」的唯一位置：
     * 旧帧抓下来的是完整的一帧，遮罩盖上去也在同一帧就生效，不会晚一帧抖。
     * 抓帧（离屏 blit）和画遮罩都在这儿，{@link com.yumo233.worldbox.client.render.ViewTransition}
     * 自己判该不该画。</p>
     */
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("TAIL"))
    private void worldbox$transitionOverlay(net.minecraft.client.DeltaTracker deltaTracker,
            boolean renderLevel, CallbackInfo ci) {
        com.yumo233.worldbox.client.render.ViewTransition.onFrameEnd(renderLevel);
    }
}
