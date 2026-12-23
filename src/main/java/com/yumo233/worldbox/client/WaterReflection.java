package com.yumo233.worldbox.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;

/**
 * Item 522：城市倒影 RT。把远景地形（含城市）按「关于水面 y=海平面镜像」渲进一张小 RT，
 * 水面片元在 far_voxel.fsh 里按屏幕 UV 采样它 + 法线扭曲，就得到城市倒影。
 *
 * <p>失败静默：RT 建不出来或绘制出错时，水面照常按普通材质画，不影响整帧。</p>
 */
public final class WaterReflection {
    private static final Logger LOGGER = LoggerFactory.getLogger(WaterReflection.class);
    /** 倒影 RT 分辨率（低分辨率换性能；够看出城市倒影的色块即可）。 */
    private static final int RT_W = 512;

    private static RenderTarget target;
    private static int dummyTexture;
    private static long logAt = 0L;
    private static volatile boolean initFailed = false;

    private WaterReflection() {
    }

    /** 倒影 RT；建不出来返回 null（水面照常画）。 */
    public static RenderTarget target() {
        if (target == null && !initFailed) {
            try {
                com.mojang.blaze3d.platform.Window win = Minecraft.getInstance().getWindow();
                int screenW = Math.max(1, win.getWidth());
                int screenH = Math.max(1, win.getHeight());
                int rtH = Math.max(64, Math.round((float) RT_W * (float) screenH / (float) screenW));
                target = new TextureTarget(RT_W, rtH, true, Minecraft.ON_OSX);
                target.setClearColor(0.55F, 0.70F, 0.95F, 1.0F);
                // 倒影 RT 会被放大到全屏：默认 NEAREST 过滤会放大成 3~4px 的方块团（云端出图实测穿帮）。
                // 改成 LINEAR 后倒影是柔和的色块轮廓，不再是硬方块。
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.getColorTextureId());
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            } catch (Throwable t) {
                initFailed = true;
                LOGGER.warn("[worldbox] 倒影 RT 创建失败，城市倒影关闭：{}", t.toString());
            }
        }
        return target;
    }

    /** 水面着色器要绑的倒影纹理；RT 不可用时绑 1x1 白（水面块不会被采样）。 */
    public static int textureId() {
        RenderTarget t = target();
        return t == null ? dummyWhite() : t.getColorTextureId();
    }

    /**
     * 把镜像地形渲进倒影 RT。失败静默，水面照常画。
     *
     * <p>不改调用方的帧缓冲/视口：渲完按进函数前抓到的 FBO + 视口原样恢复（像素画布路径也不受影响）。</p>
     */
    public static void render(Matrix4f modelView, Matrix4f wide,
                              MeshUploader.MeshHandle[] handles,
                              MeshUploader.MeshHandle solidHandle,
                              ShaderInstance shader, MeshUploader uploader, float seaLevel) {
        if (initFailed) return;
        RenderTarget t = target();
        if (t == null) return;
        try {
            // 进函数前的帧缓冲 / 视口（像素画布路径绑的是 artTarget，不是 main，必须原样还回去）。
            // Iris 的 gbuffer 可能用分离的 DRAW/READ 绑定，分别抓分别还，别用合并的 GL_FRAMEBUFFER。
            int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            IntBuffer vp = BufferUtils.createIntBuffer(16);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
            int vx = vp.get(0);
            int vy = vp.get(1);
            int vw = vp.get(2);
            int vh = vp.get(3);

            // 镜像矩阵：关于水面 y=seaLevel 翻折。modelView * T(0,2sea,0) * S(1,-1,1)。
            Matrix4f mirror = new Matrix4f(modelView)
                    .translate(0.0F, 2.0F * seaLevel, 0.0F)
                    .scale(1.0F, -1.0F, 1.0F);

            boolean cullWas = GL11.glIsEnabled(GL11.GL_CULL_FACE);
            boolean blendWas = GL11.glIsEnabled(GL11.GL_BLEND);
            boolean depthTestWas = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            IntBuffer dm = BufferUtils.createIntBuffer(16);
            GL11.glGetIntegerv(GL30.GL_DEPTH_WRITEMASK, dm);
            boolean depthMaskWas = dm.get(0) != 0;
            float fogStartWas = RenderSystem.getShaderFogStart();
            float fogEndWas = RenderSystem.getShaderFogEnd();
            // 裸 GL 绑 RT + 清屏：绕开 RenderTarget.bindWrite/clear 在 Iris 下的拦截，避免误清主帧缓冲。
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, t.frameBufferId);
            GL11.glClearColor(0.55F, 0.70F, 0.95F, 1.0F);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GL11.glViewport(0, 0, t.width, t.height);
            RenderSystem.disableCull();   // 镜像翻面，关掉背面剔除
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.setShaderFogStart(0.0F);
            RenderSystem.setShaderFogEnd(1.0E7F);
            RenderSystem.setProjectionMatrix(wide, VertexSorting.DISTANCE_TO_ORIGIN);
            // 倒影 RT 里只画地形（不画海），ReflectionTex 绑个白避免 feedback / 未绑定告警。
            RenderSystem.setShaderTexture(0, dummyWhite());

            if (handles != null) {
                for (MeshUploader.MeshHandle handle : handles) {
                    if (handle != null && handle.quadCount() > 0) {
                        uploader.draw(handle, mirror, wide, shader);
                    }
                }
            }
            if (solidHandle != null && solidHandle.quadCount() > 0) {
                uploader.draw(solidHandle, mirror, wide, shader);
            }

            RenderSystem.disableBlend();
            if (depthMaskWas) RenderSystem.depthMask(true); else RenderSystem.depthMask(false);
            if (depthTestWas) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            if (cullWas) RenderSystem.enableCull(); else RenderSystem.disableCull();
            RenderSystem.setShaderFogStart(fogStartWas);
            RenderSystem.setShaderFogEnd(fogEndWas);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL11.glViewport(vx, vy, vw, vh);
            if (blendWas) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            if (logAt == 0L) {
                logAt = System.nanoTime();
                LOGGER.info("[worldbox] Item 522：城市倒影 RT 已渲染 {}x{}（镜像地形 {} 块 + 实心）",
                        t.width, t.height, handles == null ? 0 : handles.length);
            }
        } catch (Throwable t2) {
            LOGGER.warn("[worldbox] Item 522：倒影 RT 渲染失败，城市倒影关闭：{}", t2.toString());
            initFailed = true;
        }
    }

    private static int dummyWhite() {
        if (dummyTexture == 0) {
            dummyTexture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, dummyTexture);
            java.nio.ByteBuffer white = java.nio.ByteBuffer.allocateDirect(4)
                    .order(java.nio.ByteOrder.nativeOrder());
            white.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255).flip();
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, white);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        return dummyTexture;
    }
}
