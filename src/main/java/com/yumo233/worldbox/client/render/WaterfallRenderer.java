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
 * 世界域边缘的水幕瀑布渲染层。
 *
 * <p>几何在 {@link #upload} 时一次性传上显卡，每帧只在 {@link ViewFx#waterfall()} 打开时画一次。
 * 关开关时 {@link #draw} 首行直接返回，<b>零 GL 状态改动</b> —— 这是「关开关逐像素一致」的唯一保证。</p>
 *
 * <p>画在主帧缓冲、不进艺术缓冲：艺术缓冲的合成着色器会把 alpha &lt; 0.5 的像素整片丢弃，
 * 而水幕坠底 alpha 只有 0.06，进艺术缓冲会被掐掉。合成之后主帧的深度是合成后的场景深度，
 * 水幕按 LEQUAL 叠在场景上，depthMask(false) 不写深度。</p>
 */
public final class WaterfallRenderer {

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    private static volatile MeshUploader.MeshHandle handle;
    private static volatile float maskSize;
    /** 诊断：保存几何，好在日志里报顶点数 / 颜色 alpha 范围 / 投影后的屏幕行段。 */
    private static volatile FarGeometry diagGeom;
    private static final int[] DIAG_ROW_HITS = new int[480];
    private static int diagFrames;

    private WaterfallRenderer() {
    }

    /**
     * 诊断：把同一个屏幕像素在「画水幕之前 / 之后」的帧缓冲 RGB 打出来。
     *
     * <p>目的只有一个 —— 分清「水幕没画到这些像素」和「画了但把像素压黑」。
     * before 亮蓝、after 近黑 = 这一层自己压黑的；两边都黑 = 黑在别处。同时报几何顶点数
     * 与顶点色 alpha 范围，便于把「alpha 太大/太小」和「颜色本身太暗」分开看。</p>
     */
    private static void diagProbe(String tag, Matrix4f modelView, Matrix4f projection) {
        FarGeometry geo = diagGeom;
        int vcount = geo == null ? -1 : geo.vertexCount();
        int quads = geo == null ? -1 : geo.quadCount();
        int aMin = 255;
        int aMax = 0;
        if (geo != null) {
            for (int c : geo.colors) {
                int a = (c >>> 24) & 0xFF;
                if (a < aMin) {
                    aMin = a;
                }
                if (a > aMax) {
                    aMax = a;
                }
            }
        }
        var main = Minecraft.getInstance().getMainRenderTarget();
        int w = main.width;
        int h = main.height;
        java.nio.ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        int[] rows = {140, 200, 300, 400, 450, 470};
        StringBuilder sb = new StringBuilder();
        for (int row : rows) {
            int gy = h - 1 - row;
            if (gy < 0 || gy >= h) {
                continue;
            }
            int o = (gy * w + w / 2) * 4;
            sb.append(" y").append(row).append("=(")
              .append(buf.get(o) & 0xFF).append(',').append(buf.get(o + 1) & 0xFF).append(',')
              .append(buf.get(o + 2) & 0xFF).append(',')
              .append(buf.get(o + 3) & 0xFF).append(')');
        }
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info(
                "[worldbox] 水幕探针[{}] vtx={} quads={} alpha={}..{} size={}x{}{}",
                tag, vcount, quads, aMin, aMax, w, h, sb);
    }

    /** 把当前海平面 / 棋盘边长下的水幕几何传上显卡。换世界 / 换尺寸时调。 */
    public static void upload(int seaLevel, int boardSize) {
        release();
        FarGeometry geometry = WaterfallCurtain.build(seaLevel, boardSize);
        handle = UPLOADER.upload(geometry, false);
        maskSize = boardSize;
        diagGeom = geometry;
    }

    /** 释放 GL 资源（换世界 / 退出时调）。 */
    public static void release() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
    }

    /**
     * 每帧画一次水幕。关开关时首行返回，不碰任何 GL 状态。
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
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        boolean diag = (diagFrames++ % 60) == 0;
        if (diag) {
            diagProbe("before", modelView, projection);
        }
        try {
            shader.safeGetUniform("BoardSize").set(maskSize);
            shader.safeGetUniform("ShoulderRadius").set(WaterfallCurtain.SHOULDER_RADIUS);
            shader.safeGetUniform("DropDepth").set(WaterfallCurtain.DROP_DEPTH);
            shader.safeGetUniform("Time").set((float) (System.nanoTime() / 1.0e9));
            var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            shader.safeGetUniform("CameraPos").set((float) camera.x, (float) camera.y, (float) camera.z);
            UPLOADER.draw(handle, modelView, projection, shader);
        } finally {
            if (diag) {
                diagProbe("after", modelView, projection);
            }
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }
}
