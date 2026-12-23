package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ViewFx;
import com.yumo233.worldbox.client.WaterfallParticleShaders;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.far.WaterfallParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * 世界域边缘瀑布的粒子渲染层（Item 426）：海洋边缘翻腾白沫 / 落点水花 / 水雾 / 丝状水束。
 *
 * <p>和水幕本体同一套画法规矩：画在主帧缓冲、不进艺术缓冲；关开关（水幕关或粒子关）
 * 首行直接返回，<b>零 GL 状态改动</b>。粒子每个面向相机拼成四边形（billboard），
 * 每帧把存活粒子打包进顶点缓冲重传 —— 池容量有硬上限 {@link WaterfallParticles#MAX_PARTICLES}，
 * 每帧顶点数因此有界，不会无限增长。</p>
 */
public final class WaterfallParticlesRenderer {

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    private static volatile WaterfallParticles pool;
    private static long lastNanos;
    private static long lastLogNanos;

    private WaterfallParticlesRenderer() {
    }

    /** 换世界 / 换尺寸时调：重建粒子池。 */
    public static void upload(int seaLevel, int boardSize) {
        WaterfallParticles particles = new WaterfallParticles();
        particles.configure(seaLevel, boardSize);
        pool = particles;
        lastNanos = 0L;
        lastLogNanos = 0L;
    }

    /** 释放粒子池（换世界 / 退出时调）。 */
    public static void release() {
        pool = null;
    }

    /**
     * 每帧画一次粒子。水幕关或粒子关时首行返回，不碰任何 GL 状态。
     *
     * @param modelView 已含 -cameraPos 平移的观察矩阵
     * @param projection 投影矩阵（宽屏投影，和水幕一致）
     */
    public static void draw(Matrix4f modelView, Matrix4f projection) {
        if (!ViewFx.waterfall() || !ViewFx.waterfallParticles()) {
            return;
        }
        WaterfallParticles particles = pool;
        if (particles == null) {
            return;
        }
        ShaderInstance shader = WaterfallParticleShaders.shader();
        if (shader == null) {
            return;
        }
        long now = System.nanoTime();
        float dt = lastNanos == 0L ? 1.0f / 60.0f : Math.min(0.1f, (now - lastNanos) / 1.0e9f);
        lastNanos = now;
        // Item 426 返工：把镜头位置与水平朝向喂给粒子池 —— 多层翻滚水幕块只在正对镜头的边、镜头附近的 u 窗里发射。
        float m00 = modelView.m00(), m01 = modelView.m01(), m02 = modelView.m02();
        float m20 = modelView.m20(), m21 = modelView.m21(), m22 = modelView.m22();
        float m30 = modelView.m30(), m31 = modelView.m31(), m32 = modelView.m32();
        float camX = -(m00 * m30 + m01 * m31 + m02 * m32);
        float camZ = -(m20 * m30 + m21 * m31 + m22 * m32);
        particles.setCamera(camX, camZ, -m02, -m22);
        particles.update(dt);
        int n = particles.activeCount();
        if (n == 0) {
            return;
        }
        logCounts(particles, now);

        int verts = n * 4;
        float[] positions = new float[verts * 3];
        int[] colors = new int[verts];
        int[] quadVerts = new int[verts];
        float[] centers = new float[verts * 2];
        float[] hashes = new float[verts];
        int waterRgb = VoxelFarColors.packed(VoxelFarColors.water()) & 0x00FFFFFF;

        // 观察矩阵旋转部分的行就是相机基（世界系）：行 0 = 右、行 1 = 上。
        // JOML 列主序，mIJ() = 第 I 列第 J 行：右 = (m00, m10, m20)、上 = (m01, m11, m21)。
        float rx = modelView.m00(), ry = modelView.m10(), rz = modelView.m20();
        float ux = modelView.m01(), uy = modelView.m11(), uz = modelView.m21();

        int v = 0;
        for (int i = 0; i < WaterfallParticles.MAX_PARTICLES; i++) {
            if (!particles.activeAt(i)) {
                continue;
            }
            float alpha = particles.alphaAt(i);
            float hw = particles.sizeWAt(i) * 0.5f;
            float hh = particles.sizeHAt(i) * 0.5f;
            float x = particles.xAt(i);
            float y = particles.yAt(i);
            float z = particles.zAt(i);
            byte t = particles.typeAt(i);
            int rgb = t == WaterfallParticles.TYPE_MIST ? 0xE8F0F8
                    : (t == WaterfallParticles.TYPE_SPLASH ? 0xFFF4E8
                            : (t == WaterfallParticles.TYPE_CREST ? 0xFFFFFF
                                    : (t == WaterfallParticles.TYPE_SHEET ? 0xD8ECFF : waterRgb)));
            int color = (Math.max(0, Math.min(255, Math.round(alpha * 255.0f))) << 24) | rgb;
            // 四边形四角：c ± 右*hw ± 上*hh，顺序 v00, v10, v11, v01（和 FarGeometry 约定一致）。
            // Item 426 返工：水幕块带翻滚角（风滚草式自转），把广告牌基向量绕视轴转 angle；其余类型 angle 恒 0。
            float ang = particles.angleAt(i);
            float cs = (float) Math.cos(ang);
            float sn = (float) Math.sin(ang);
            float rrx = rx * cs + ux * sn;
            float rry = ry * cs + uy * sn;
            float rrz = rz * cs + uz * sn;
            float rux = ux * cs - rx * sn;
            float ruy = uy * cs - ry * sn;
            float ruz = uz * cs - rz * sn;
            putVertex(positions, colors, centers, hashes, quadVerts, v + 0, color,
                    x - rrx * hw - rux * hh, y - rry * hw - ruy * hh, z - rrz * hw - ruz * hh, 0.0f, 0.0f, particles.seedAt(i));
            putVertex(positions, colors, centers, hashes, quadVerts, v + 1, color,
                    x + rrx * hw - rux * hh, y + rry * hw - ruy * hh, z + rrz * hw - ruz * hh, 1.0f, 0.0f, particles.seedAt(i));
            putVertex(positions, colors, centers, hashes, quadVerts, v + 2, color,
                    x + rrx * hw + rux * hh, y + rry * hw + ruy * hh, z + rrz * hw + ruz * hh, 1.0f, 1.0f, particles.seedAt(i));
            putVertex(positions, colors, centers, hashes, quadVerts, v + 3, color,
                    x - rrx * hw + rux * hh, y - rry * hw + ruy * hh, z - rrz * hw + ruz * hh, 0.0f, 1.0f, particles.seedAt(i));
            quadVerts[v] = v;
            quadVerts[v + 1] = v + 1;
            quadVerts[v + 2] = v + 2;
            quadVerts[v + 3] = v + 3;
            v += 4;
        }

        FarGeometry geometry = new FarGeometry(positions, colors, quadVerts, centers, hashes);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        MeshUploader.MeshHandle handle = null;
        try {
            // Item 426 返工（像素水）：水花用 Minecraft 自带的水花精灵，水幕块用自带水纹素，都是 NEAREST + 硬边。
            RenderSystem.setShaderTexture(0, PixelWaterTextures.splash());
            RenderSystem.setShaderTexture(1, PixelWaterTextures.water());
            shader.safeGetUniform("Time").set((float) (System.nanoTime() / 1.0e9));
            var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            shader.safeGetUniform("CameraPos").set((float) camera.x, (float) camera.y, (float) camera.z);
            handle = UPLOADER.upload(geometry, false);
            UPLOADER.draw(handle, modelView, projection, shader);
        } finally {
            if (handle != null) {
                UPLOADER.close(handle);
            }
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static void putVertex(float[] positions, int[] colors, float[] centers, float[] hashes,
            int[] quadVerts, int vi, int color, float x, float y, float z, float u, float vv, float seed) {
        positions[vi * 3] = x;
        positions[vi * 3 + 1] = y;
        positions[vi * 3 + 2] = z;
        colors[vi] = color;
        centers[vi * 2] = u;
        centers[vi * 2 + 1] = vv;
        hashes[vi] = seed;
    }

    /** 结构读数（5 秒节流）：门禁拿它证明三层粒子都真的在跑。 */
    private static void logCounts(WaterfallParticles particles, long now) {
        if (lastLogNanos != 0L && now - lastLogNanos < 5_000_000_000L) {
            return;
        }
        lastLogNanos = now;
        WorldBoxMod.LOGGER.info("[worldbox] 瀑布粒子：splash={} mist={} streak={} crest={} sheet={} layers={} active={}/{}",
                particles.countOfType(WaterfallParticles.TYPE_SPLASH),
                particles.countOfType(WaterfallParticles.TYPE_MIST),
                particles.countOfType(WaterfallParticles.TYPE_STREAK),
                particles.countOfType(WaterfallParticles.TYPE_CREST),
                particles.countOfType(WaterfallParticles.TYPE_SHEET), WaterfallParticles.SHEET_LAYERS,
                particles.activeCount(), WaterfallParticles.MAX_PARTICLES);
    }
}
