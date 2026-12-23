package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ViewFx;
import com.yumo233.worldbox.client.WaterfallShaders;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.WaterfallCurtain;

/**
 * 世界域边缘的水幕瀑布渲染层（Item 425/426）。
 *
 * <p>Item 426 立体化：三层水幕（内层主体 + 外层两层扇开）各上传一份几何，每帧从内到外依次画，
 * 每层带自己的扇开量与流速 uniform——层间速度差与空间扇开产生层层递进的体积感。</p>
 *
 * <p>几何在 {@link #upload} 时一次性传上显卡，每帧只在 {@link ViewFx#waterfall()} 打开时画一次。
 * 关开关时 {@link #draw} 首行直接返回，<b>零 GL 状态改动</b> —— 这是「关开关逐像素一致」的唯一保证。</p>
 *
 * <p>画在主帧缓冲、不进艺术缓冲：艺术缓冲的合成着色器会把 alpha &lt; 0.5 的像素整片丢弃，
 * 而水幕坠底 alpha 只有 0.06，进艺术缓冲会被掐掉。合成之后主帧的深度是合成后的场景深度，
 * 水幕按 LEQUAL 叠在场景上，并写深度（depthMask(true)）——幕体在 shader 里抬到近不透明，
 * 后面的地形不再从水幕里透出来。</p>
 */
public final class WaterfallRenderer {

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 三层网格句柄：0 = 内层主体幕，1 / 2 = 外层扇开层。 */
    private static volatile MeshUploader.MeshHandle handle;
    private static volatile MeshUploader.MeshHandle handleFan1;
    private static volatile MeshUploader.MeshHandle handleFan2;
    private static volatile float maskSize;

    private WaterfallRenderer() {
    }

    /** 把当前海平面 / 棋盘边长下的三层水幕几何传上显卡。换世界 / 换尺寸时调。 */
    public static void upload(int seaLevel, int boardSize) {
        release();
        FarGeometry core = WaterfallCurtain.buildLayer(seaLevel, boardSize, 0);
        handle = UPLOADER.upload(core, false);
        handleFan1 = UPLOADER.upload(WaterfallCurtain.buildLayer(seaLevel, boardSize, 1), false);
        handleFan2 = UPLOADER.upload(WaterfallCurtain.buildLayer(seaLevel, boardSize, 2), false);
        maskSize = boardSize;
    }

    /** 释放 GL 资源（换世界 / 退出时调）。 */
    public static void release() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
        if (handleFan1 != null) {
            UPLOADER.close(handleFan1);
            handleFan1 = null;
        }
        if (handleFan2 != null) {
            UPLOADER.close(handleFan2);
            handleFan2 = null;
        }
    }

    /**
     * 每帧画一次三层水幕。关开关时首行返回，不碰任何 GL 状态。
     *
     * @param modelView 已含 -cameraPos 平移的观察矩阵
     * @param projection 投影矩阵（宽屏投影，和远景一致）
     */
    public static void draw(Matrix4f modelView, Matrix4f projection) {
        if (!ViewFx.waterfall() || handle == null) {
            return;
        }
        ShaderInstance shader = WaterfallShaders.shader();
        if (shader == null) {
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        try {
            // Item 426 返工（像素水）：水幕采样 Minecraft 自带的水纹素，NEAREST 采样、按屏幕像素格铺砖。
            RenderSystem.setShaderTexture(0, PixelWaterTextures.water());
            shader.safeGetUniform("BoardSize").set(maskSize);
            shader.safeGetUniform("ShoulderRadius").set(WaterfallCurtain.SHOULDER_RADIUS);
            shader.safeGetUniform("DropDepth").set(WaterfallCurtain.DROP_DEPTH);
            shader.safeGetUniform("Time").set((float) (System.nanoTime() / 1.0e9));
            var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            shader.safeGetUniform("CameraPos").set((float) camera.x, (float) camera.y, (float) camera.z);
            drawLayer(handle, 0, shader, modelView, projection);
            if (handleFan1 != null) {
                drawLayer(handleFan1, 1, shader, modelView, projection);
            }
            if (handleFan2 != null) {
                drawLayer(handleFan2, 2, shader, modelView, projection);
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    /** 画一层：先设该层的扇开量 / 流速 uniform 再画。 */
    private static void drawLayer(MeshUploader.MeshHandle layerHandle, int layer,
            ShaderInstance shader, Matrix4f modelView, Matrix4f projection) {
        shader.safeGetUniform("LayerFan").set(WaterfallCurtain.layerFan(layer));
        shader.safeGetUniform("LayerSpeed").set(WaterfallCurtain.layerSpeed(layer));
        UPLOADER.draw(layerHandle, modelView, projection, shader);
    }
}
