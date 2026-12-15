package com.yumo233.worldbox.client.pixel;

import java.util.List;

import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * Item 297：最远段的「像素点层」—— 居民和城市在像素画布上各画一个点。
 *
 * <p>以前 FAR 档（sprites=false）还调 ResidentRenderer.frame 把居民纸片直画进主帧缓冲：
 * 位置错位、不进像素管线，而且最远段没有城市点，就成了「有人没房」。现在 FAR 档把居民
 * 画成 1x1、城市画成 2x2 的画布像素点，画进和地形同一张精灵缓冲（合成时 Quantize=0，
 * 原色直出、不被调色板吃掉），和 MID 档同一条管线，最远段也有像素级的位置标记。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class PixelDotLayer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 居民点上限：名册可能爆量，顶点不受控会拖垮帧率。 */
    private static final int MAX_RESIDENT_DOTS = 4000;

    /** 这一帧画了多少点（诊断行用）。 */
    public record Result(int residentDots, int cityDots) {
        public static final Result EMPTY = new Result(0, 0);
    }

    private PixelDotLayer() {}

    /**
     * 把居民点和城市点画进当前绑定的缓冲（精灵画布）。必须在渲染线程、有 GL 上下文时调用。
     */
    public static Result render(Matrix4f modelView, Matrix4f projection) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return Result.EMPTY;
        }
        List<SimSnapshot.ResidentInfo> residents = snapshot.residents();
        List<SimSnapshot.CityInfo> cities = snapshot.cities();
        // 居民开关（/worldbox view residents off）照旧生效：关掉时只画城点，
        // 同机位 off/on 两拍的差分就只剩居民点，和以前纸片层的取证口径一致。
        int residentQuads = ResidentRenderer.enabled()
                ? Math.min(residents.size(), MAX_RESIDENT_DOTS) : 0;
        int cityQuads = cities.size();
        int quads = residentQuads + cityQuads;
        if (quads == 0) {
            return Result.EMPTY;
        }
        float[] positions = new float[quads * 12];
        int[] colors = new int[quads * 4];
        int[] quadVerts = new int[quads * 4];
        int q = 0;
        // 居民点：1x1 格、亮灰白、抬半格高，免得被地形挡住。
        for (int i = 0; i < residentQuads; i++) {
            SimSnapshot.ResidentInfo r = residents.get(i);
            int groundY = FarTerrainClient.surfaceYAt((int) r.x(), (int) r.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            q = addQuad(positions, colors, quadVerts, q,
                    r.x() + 0.5F, groundY + 0.5F, r.z() + 0.5F, 0.5F, 0xFFFCFCF8);
        }
        // 城点：2x2 格、政体色、抬得比居民点高一点（城的位置标记要更醒目）。
        for (SimSnapshot.CityInfo city : cities) {
            int groundY = FarTerrainClient.surfaceYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            q = addQuad(positions, colors, quadVerts, q,
                    city.x() + 0.5F, groundY + 0.6F, city.z() + 0.5F, 1.0F,
                    snapshot.polityColor(city.polityId()));
        }
        FarGeometry geometry = new FarGeometry(positions, colors, quadVerts);
        MeshUploader.MeshHandle handle = UPLOADER.upload(geometry, false);
        try {
            draw(handle, modelView, projection);
        } finally {
            UPLOADER.close(handle);
        }
        return new Result(residentQuads, cityQuads);
    }

    /** 写一个水平四边形（俯视逆时针 v00,v10,v11,v01），返回下一个写入位置。 */
    private static int addQuad(float[] positions, int[] colors, int[] quadVerts, int q,
                               float cx, float cy, float cz, float half, int color) {
        int base = q * 4;
        int p = q * 12;
        positions[p]      = cx - half; positions[p + 1]  = cy; positions[p + 2]  = cz - half;
        positions[p + 3]  = cx + half; positions[p + 4]  = cy; positions[p + 5]  = cz - half;
        positions[p + 6]  = cx + half; positions[p + 7]  = cy; positions[p + 8]  = cz + half;
        positions[p + 9]  = cx - half; positions[p + 10] = cy; positions[p + 11] = cz + half;
        colors[base] = color;
        colors[base + 1] = color;
        colors[base + 2] = color;
        colors[base + 3] = color;
        quadVerts[base] = base;
        quadVerts[base + 1] = base + 1;
        quadVerts[base + 2] = base + 2;
        quadVerts[base + 3] = base + 3;
        return q + 1;
    }

    /** 画一份点几何：状态和领土层那遍一致（position_color、分离 alpha 混合、不写深度）。 */
    private static void draw(MeshUploader.MeshHandle mesh, Matrix4f modelView, Matrix4f projection) {
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        ShaderInstance shader = GameRenderer.getPositionColorShader();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA,
                SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            UPLOADER.draw(mesh, modelView, projection, shader);
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }
}

