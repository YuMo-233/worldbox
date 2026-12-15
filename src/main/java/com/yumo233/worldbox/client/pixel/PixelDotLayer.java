package com.yumo233.worldbox.client.pixel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
import com.yumo233.worldbox.entity.AbstractResident;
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

    /** 一个 1x1 格点（0.475 屏幕像素）盖不满一个屏幕像素时，按这个半径补一圈，让点站得住。 */
    private static final int DOT_FOOTPRINT_PX = 1;
    /** 补出来的点总数上限：名册可能爆量（云端一轮名册 1427 人），顶点不受控会拖垮帧率。 */
    private static final int MAX_DOTS = 20000;
    /** 居民点颜色：亮灰白，已按 {@link FarGeometry} 的顶点格式 {@code 0xAABBGGRR} 打包（R=G=B 所以看不出序）。 */
    private static final int RESIDENT_DOT_COLOR = 0xFFFCFCF8;

    /** 这一帧画了多少点（诊断行用）：居民点数、城点数、一个点盖住几格。 */
    public record Result(int residentDots, int cityDots, int footprint) {
        public static final Result EMPTY = new Result(0, 0, 1);
    }

    private PixelDotLayer() {}

    /**
     * 把居民点和城市点画进当前绑定的缓冲（精灵画布）。必须在渲染线程、有 GL 上下文时调用。
     */
    public static Result render(Matrix4f modelView, Matrix4f projection, double pixelsPerCell) {
        return render(modelView, projection, pixelsPerCell, 0, 0);
    }

    /** 同上，但把当前绑定的画布尺寸带上，好让诊断探针知道要读多大一块（0 表示不探测）。 */
    public static Result render(Matrix4f modelView, Matrix4f projection, double pixelsPerCell,
                                int canvasWidth, int canvasHeight) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return Result.EMPTY;
        }
        List<SimSnapshot.ResidentInfo> residents = snapshot.residents();
        List<SimSnapshot.CityInfo> cities = snapshot.cities();
        // 居民开关（/worldbox view residents off）照旧生效：关掉时只画城点，
        // 同机位 off/on 两拍的差分就只剩居民点，和以前纸片层的取证口径一样。
        boolean showResidents = ResidentRenderer.enabled();
        int rosterCount = showResidents ? residents.size() : 0;
        // 实体型居民：相机附近已经实体化、但快照名册里还没列上的人（例如指令召出来的）。
        // 未锁画布的纸片路径会把这一路并进纸片列表（见 ResidentRenderer#ensureViews），
        // FAR 档改画点之后如果只认 residents()，这批人在最远段就彻底消失了
        // —— 实体本身被原版的 64 格剔除规则掐掉，点又不认识他们。
        List<AbstractResident> scanned = showResidents ? ResidentRenderer.farEntityResidents() : List.of();
        Set<Integer> known = new HashSet<>();
        for (int i = 0; i < rosterCount; i++) {
            known.add(residents.get(i).id());
        }
        int extraCount = 0;
        for (AbstractResident resident : scanned) {
            if (!known.contains(resident.getResidentId())) {
                extraCount++;
            }
        }
        // 一个画布像素在屏幕上占多大：最远段一格只有 0.47 屏幕像素，1x1 格的居民点连一个
        // 屏幕像素都盖不满，拉远了就「看不见人」。按 footprint 归整成覆盖块再画。
        int footprint = dotFootprint(pixelsPerCell);
        float size = footprint * 0.5F;
        float offset = ((footprint & 1) == 0) ? -0.5F : 0.0F;
        // 上限算的是「名册 + 实体型」的合并总数：两路都要受同一个顶点上限约束，
        // 不然名册爆量时实体那一路会把顶点数顶穿。
        int residentCap = Math.min(rosterCount + extraCount, MAX_DOTS);
        int cityCap = Math.min(cities.size(), MAX_DOTS - residentCap);
        int cap = residentCap + cityCap;
        if (cap == 0) {
            return Result.EMPTY;
        }
        float[] positions = new float[cap * 12];
        int[] colors = new int[cap * 4];
        int[] quadVerts = new int[cap * 4];
        int q = 0;
        // 居民点：亮灰白；盖成一整块，免得一个人画出几个点。
        for (int i = 0; i < Math.min(rosterCount, residentCap); i++) {
            SimSnapshot.ResidentInfo r = residents.get(i);
            // 落点高度必须用**地形画出来的顶面**（renderedTopYAt），不能用高度图的 surfaceYAt：
            // 细层只在格原点采一次高度、整格铺平顶，粗层取整格最高——用 surfaceYAt 算出来的
            // 点会落在格内凸起的地皮下面，正交俯视下被地形整片挡掉，一个像素都出不来
            // （Item 69 实机零像素就是这么来的，见 VoxelSurface#renderedTopY 的注释）。
            int groundY = FarTerrainClient.renderedTopYAt(
                    (int) Math.floor(r.x()), (int) Math.floor(r.z()));
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            // 居民坐标已经是连续世界坐标（SimSnapshot.ResidentInfo#x/z 是浮点格位置），
            // 画布 1 格 = 1 像素，直接用它定位；再加 0.5 会整体偏半格。
            q = addQuad(positions, colors, quadVerts, q,
                    r.x() + offset, groundY + 0.5F, r.z() + offset,
                    size, RESIDENT_DOT_COLOR);
        }
        int residentsDrawn = q;
        // 实体型居民补齐：名册没列到的人（指令召出来的等）也要有点，位置用它自己的实体坐标。
        for (AbstractResident resident : scanned) {
            if (q >= residentCap) {
                break;
            }
            if (known.contains(resident.getResidentId())) {
                continue;
            }
            q = addQuad(positions, colors, quadVerts, q,
                    (float) resident.getX() + offset, (float) resident.getY() + 0.05F,
                    (float) resident.getZ() + offset,
                    size, RESIDENT_DOT_COLOR);
        }
        residentsDrawn = q;
        // 城点：政体色，块比居民点大一圈（城的标记要更醒目，至少 2 格）。
        for (int i = 0; i < cityCap; i++) {
            SimSnapshot.CityInfo city = cities.get(i);
            // 城点同理：用渲染顶面，别用高度图（见居民点那段注释）。
            int groundY = FarTerrainClient.renderedTopYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            q = addQuad(positions, colors, quadVerts, q,
                    // 城的 x/z 是整格索引（CityInfo），补 +0.5 落到格心才对。
                    city.x() + 0.5F, groundY + 0.6F, city.z() + 0.5F,
                    size * 2.0F, TerritoryClaim.packColor(snapshot.polityColor(city.polityId()), 255));
        }
        if (q == 0) {
            return Result.EMPTY;
        }
        int quads = q;
        FarGeometry geometry = new FarGeometry(
                java.util.Arrays.copyOf(positions, quads * 12),
                java.util.Arrays.copyOf(colors, quads * 4),
                java.util.Arrays.copyOf(quadVerts, quads * 4));
        MeshUploader.MeshHandle handle = UPLOADER.upload(geometry, false);
        try {
            draw(handle, modelView, projection);
            probe(positions, quads, modelView, projection, canvasWidth, canvasHeight);
        } finally {
            UPLOADER.close(handle);
        }
        return new Result(residentsDrawn, quads - residentsDrawn, footprint);
    }

    /** 诊断探针已跑过几帧。 */
    private static int probeFrames;

    /**
     * 临时诊断：把精灵缓冲读回来数非透明像素，并打印前几个点的 NDC。
     * 排查完就删 —— 只在头两帧跑，免得每帧读 4 MB。
     */
    private static void probe(float[] positions, int quads, Matrix4f modelView, Matrix4f projection,
                              int canvasWidth, int canvasHeight) {
        if (probeFrames >= 2) {
            return;
        }
        probeFrames++;
        if (canvasWidth > 0 && canvasHeight > 0) {
            java.nio.ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(canvasWidth * canvasHeight * 4);
            org.lwjgl.opengl.GL11.glReadPixels(0, 0, canvasWidth, canvasHeight,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, buf);
            int opaque = 0;
            int bright = 0;
            for (int i = 0; i < canvasWidth * canvasHeight; i++) {
                int a = buf.get(i * 4 + 3) & 0xFF;
                if (a > 0) {
                    opaque++;
                    if ((buf.get(i * 4) & 0xFF) >= 240 && (buf.get(i * 4 + 1) & 0xFF) >= 240
                            && (buf.get(i * 4 + 2) & 0xFF) >= 240) {
                        bright++;
                    }
                }
            }
            LOGGER.info("[worldbox] [dot-probe] 精灵缓冲 {}x{} 非透明={} 亮白={} 四边形={}",
                    canvasWidth, canvasHeight, opaque, bright, quads);
        }
        if (canvasWidth > 0 && canvasHeight > 0) {
            java.nio.FloatBuffer dbuf = org.lwjgl.BufferUtils.createFloatBuffer(canvasWidth * canvasHeight);
            org.lwjgl.opengl.GL11.glReadPixels(0, 0, canvasWidth, canvasHeight,
                    org.lwjgl.opengl.GL11.GL_DEPTH_COMPONENT, org.lwjgl.opengl.GL11.GL_FLOAT, dbuf);
            float minD = 1.0F;
            float maxD = 0.0F;
            for (int i = 0; i < canvasWidth * canvasHeight; i++) {
                float d = dbuf.get(i);
                if (d < minD) {
                    minD = d;
                }
                if (d > maxD) {
                    maxD = d;
                }
            }
            LOGGER.info("[worldbox] [dot-probe] 精灵缓冲深度 min={} max={} 四边形={}", minD, maxD, quads);
        }
        Matrix4f mvp = new Matrix4f(projection).mul(modelView);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, quads); i++) {
            org.joml.Vector4f out = new org.joml.Vector4f(positions[i * 12], positions[i * 12 + 1],
                    positions[i * 12 + 2], 1.0F).mul(mvp);
            sb.append(' ').append('(').append(out.x).append(',').append(out.y).append(',').append(out.z)
                    .append('|').append('w').append('=').append(out.w).append(')');
        }
        LOGGER.info("[worldbox] [dot-probe] 前三点 NDC={}", sb);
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

    /**
     * 画一份点几何：状态和领土层那遍一致（position_color、分离 alpha 混合、不写深度）。
     *
     * <p><b>必须关深度测试</b>，理由和精灵点批（{@code FarSpriteRenderer} 的 {@code TREE_DOTS}
     * 那一段）完全一样，而且这里是双重理由：</p>
     * <ul>
     *   <li>点代表的就是这一格地皮，盖在自己的地形上才是对的；</li>
     *   <li>正交俯视的深度方向和直觉相反：{@code boardView} 把世界 Y 映射到观察空间的 Z
     *       （{@code view.z = world.y - eyeY}），相机看 -Z，所以世界 Y **越大越远**。点在
     *       {@code groundY + 0.5} 比地形顶面更远，开着 {@code GL_LEQUAL} 就会被整片丢掉，
     *       画多少点都是零像素。</li>
     * </ul>
     */
    private static void draw(MeshUploader.MeshHandle mesh, Matrix4f modelView, Matrix4f projection) {
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        ShaderInstance shader = GameRenderer.getPositionColorShader();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA,
                SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            UPLOADER.draw(mesh, modelView, projection, shader);
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }
}
