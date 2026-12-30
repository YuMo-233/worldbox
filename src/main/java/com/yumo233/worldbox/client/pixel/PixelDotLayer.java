package com.yumo233.worldbox.client.pixel;

import java.util.List;

import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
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
    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 一个 1x1 格点（0.475 屏幕像素）盖不满一个屏幕像素时，按这个半径补一圈，让点站得住。 */
    private static final int DOT_FOOTPRINT_PX = 1;
    /** 补出来的点总数上限：名册可能爆量（云端一轮名册 1427 人），顶点不受控会拖垮帧率。 */
    private static final int MAX_DOTS = 20000;
    private static List<CityDot> cityDots = List.of();
    private static MeshUploader.MeshHandle cityMesh;
    private record CityDot(int x, int z, int y, int color, int footprint) {}

    /** 这一帧画了多少点（诊断行用）：居民点数、城点数、一个点盖住几格。 */
    public record Result(int residentDots, int cityDots, int footprint) {
        public static final Result EMPTY = new Result(0, 0, 1);
    }

    private PixelDotLayer() {}

    /**
     * 把居民点和城市点画进当前绑定的缓冲（精灵画布）。必须在渲染线程、有 GL 上下文时调用。
     */
    public static Result render(Matrix4f modelView, Matrix4f projection, double pixelsPerCell) {
        // Item 384：光影启用时像素点不画（会破坏 Iris 的合成 / 深度约定）。
        if (IrisCompat.active()) {
            return Result.EMPTY;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return Result.EMPTY;
        }
        int footprint = dotFootprint(pixelsPerCell);
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA,
                SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        try {
            int residents = ResidentRenderer.drawFarDots(snapshot, modelView, projection, footprint, MAX_DOTS);
            updateCities(snapshot, footprint, MAX_DOTS - residents);
            if (cityMesh != null) {
                ShaderInstance shader = GameRenderer.getPositionColorShader();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                UPLOADER.draw(cityMesh, modelView, projection, shader);
            }
            return new Result(residents, cityDots.size(), footprint);
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    private static void updateCities(SimSnapshot snapshot, int footprint, int limit) {
        int count = Math.min(snapshot.cities().size(), limit);
        List<CityDot> dots = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            SimSnapshot.CityInfo city = snapshot.cities().get(i);
            int ground = FarTerrainClient.renderedTopYAt(city.x(), city.z());
            if (ground < 0) ground = TerritoryClaim.FALLBACK_Y;
            dots.add(new CityDot(city.x(), city.z(), ground,
                    TerritoryClaim.packColor(snapshot.polityColor(city.polityId()), 255), footprint));
        }
        if (dots.equals(cityDots)) return;
        reset();
        cityDots = dots;
        if (count == 0) return;
        float[] positions = new float[count * 12];
        int[] colors = new int[count * 4];
        int[] vertices = new int[count * 4];
        for (int i = 0; i < count; i++) {
            CityDot dot = dots.get(i);
            addQuad(positions, colors, vertices, i, dot.x + 0.5f, dot.y + 0.6f, dot.z + 0.5f,
                    footprint, dot.color);
        }
        cityMesh = UPLOADER.upload(new FarGeometry(positions, colors, vertices), false);
    }

    public static void reset() {
        if (cityMesh != null) UPLOADER.close(cityMesh);
        cityMesh = null;
        cityDots = List.of();
    }

    /**
     * 一个居民点该盖多大：让它在屏幕上至少占 {@link #DOT_FOOTPRINT_PX} 个物理像素。
     *
     * @param pixelsPerCell 一格的屏幕投影（文案「一格投影」那个数）
     * @return 边长（格），奇数（1/3/5…）；相机折回 2 避免忽大忽小
     */
    static int dotFootprint(double pixelsPerCell) {
        if (!(pixelsPerCell > 1.0E-4)) {
            return DOT_FOOTPRINT_PX;
        }
        int raw = (int) Math.ceil(DOT_FOOTPRINT_PX / pixelsPerCell);
        return Math.max(DOT_FOOTPRINT_PX, raw | 1);
    }

    /** 写一个水平四边形。 */
    private static void addQuad(float[] positions, int[] colors, int[] quadVerts, int q,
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
    }

}
