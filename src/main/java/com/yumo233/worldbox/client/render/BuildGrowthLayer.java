package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.BuildGrowthInbox;
import com.yumo233.worldbox.net.BuildGrowthViewPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.util.Arrays;
import java.util.List;

/**
 * Item 372 P2 建城生长覆盖层（纯视觉插值，服务端只读 {@link BuildGrowth} 快照）：
 * <ul>
 *   <li><b>落城网格浮现</b>：贴地网格线由内向外散开（{@link BuildGrowthClient.Anim#gridReveal}），
 *       显形后留一会儿淡出；</li>
 *   <li><b>建造生长</b>：道路按已铺占比铺开、围墙绕方环一段段长出、每栋房屋按自己的已铺占比
 *       从地基往上冒；</li>
 *   <li><b>旗帜摆动</b>：外环四角插旗，走 {@code worldbox:banner} 顶点着色器（{@link BannerShaders}），
 *       旗杆端固定、自由端随时间摆。</li>
 * </ul>
 *
 * <p>几何每帧按当前显示进度重建（只在城刚落成那十几秒有活），画法跟 {@code PlacementOverlay} 的
 * 贴地叠加层一致：{@code RenderType.debugQuads()} + 关深度写 + 关剔除。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class BuildGrowthLayer {
    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();
    private static final float LIFT = 0.06f;

    private static VanillaMeshUploader.MeshHandle handle;
    private static VertexBuffer bannerBuffer;
    private static int bannerQuads;
    private static ClientPacketListener viewingConnection;
    private static ClientLevel viewingLevel;
    private static LocalPlayer viewingPlayer;
    private static long nextViewId;

    private BuildGrowthLayer() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();
        boolean canSend = connection != null && connection.getConnection().isConnected()
                && connection.hasChannel(BuildGrowthViewPayload.TYPE);
        if (!canSend || minecraft.player == null || !showsGrowth(minecraft)) {
            if (viewingConnection != null) {
                boolean close = canSend && connection == viewingConnection;
                stopViewing();
                if (close) {
                    connection.send(new BuildGrowthViewPayload(0));
                }
            }
            return;
        }
        if (connection != viewingConnection || minecraft.level != viewingLevel || minecraft.player != viewingPlayer) {
            stopViewing();
            viewingConnection = connection;
            viewingLevel = minecraft.level;
            viewingPlayer = minecraft.player;
            long viewId = ++nextViewId;
            BuildGrowthInbox.CLIENT.watch(connection.getConnection(), viewId);
            connection.send(new BuildGrowthViewPayload(viewId));
        }
        BuildGrowthClient.poll();
    }

    private static boolean showsGrowth(Minecraft minecraft) {
        return SandboxDimension.isSandbox(minecraft.level);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        stopViewing();
    }

    private static void stopViewing() {
        viewingConnection = null;
        viewingLevel = null;
        viewingPlayer = null;
        BuildGrowthClient.reset();
        releaseGeometry();
        releaseBanners();
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        var stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_LEVEL && stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        boolean iris = IrisCompat.active();
        if (stage != (iris ? RenderLevelStageEvent.Stage.AFTER_PARTICLES : RenderLevelStageEvent.Stage.AFTER_LEVEL)
                || IrisCompat.shadowPass()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!showsGrowth(minecraft) || minecraft.level != viewingLevel
                || minecraft.player != viewingPlayer) {
            releaseGeometry();
            releaseBanners();
            return;
        }
        BuildGrowth.Report report = BuildGrowthClient.report();
        if (report == null || report.cities().isEmpty()) {
            releaseGeometry();
            releaseBanners();
            return;
        }
        long now = System.nanoTime();
        BuildGrowthClient.advance(now);

        Geo geo = new Geo();
        BannerGeo banners = new BannerGeo();
        for (BuildGrowth.City city : report.cities()) {
            BuildGrowthClient.Anim anim = BuildGrowthClient.anim(city.cityId());
            if (anim == null) {
                continue;
            }
            double gridAlpha = anim.gridAlpha(now);
            if (gridAlpha > 0.01) {
                addGrid(geo, city, anim, now, gridAlpha);
            }
            // 覆盖层（道路/围墙/房屋盒）建完就淡出并停画：纯色盒和真墙共面（深度相等），
            // 一直挂着会压在石砖纹理上打架。
            double overlayAlpha = anim.overlayAlpha(now);
            if (overlayAlpha > 0.01) {
                addRoads(geo, city, anim, overlayAlpha);
                addWalls(geo, city, anim, overlayAlpha);
                addHouses(geo, city, anim, overlayAlpha);
            }
            if (anim.wallShown() > 0.2) {
                addBanners(banners, city);
            }
        }

        releaseGeometry();
        releaseBanners();
        if (iris) {
            if (geo.quadCount() > 0 || !banners.isEmpty()) {
                IrisSceneRenderer.drawGrowth(event, geo.toGeometry(), banners.pos, banners.col,
                        banners.quads, banners.quadCount() * 4);
            }
            return;
        }
        if (geo.quadCount() > 0) {
            handle = UPLOADER.upload(geo.toGeometry(), false);
        }
        ShaderInstance bannerShader = BannerShaders.shader();
        if (bannerShader != null && !banners.isEmpty()) {
            bannerBuffer = banners.upload();
            bannerQuads = banners.quadCount();
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            if (handle != null) {
                UPLOADER.draw(handle, modelView, event.getProjectionMatrix(), RenderSystem.getShader());
            }
            if (bannerShader != null && bannerBuffer != null) {
                var timeUniform = bannerShader.getUniform("GameTime");
                if (timeUniform != null) {
                    timeUniform.set((float) ((now / 1_000_000_000.0) % 3600.0));
                }
                var ampUniform = bannerShader.getUniform("SwayAmp");
                if (ampUniform != null) {
                    ampUniform.set(1.0f);
                }
                bannerBuffer.bind();
                bannerBuffer.drawWithShader(modelView, event.getProjectionMatrix(), bannerShader);
                VertexBuffer.unbind();
            }
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    private static void releaseGeometry() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
    }

    private static void releaseBanners() {
        if (bannerBuffer != null) {
            bannerBuffer.close();
            bannerBuffer = null;
        }
        bannerQuads = 0;
    }

    // ---------------------------------------------------------------- 网格 / 道路 / 围墙 / 房屋

    private static int sy(int x, int z) {
        return FarTerrainClient.surfaceYAt(x, z);
    }

    /** 0xAABBGGRR。 */
    private static int pack(int r, int g, int b, int a) {
        return ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }

    /** 0..255 的 alpha 乘上整层不透明度 k。 */
    private static int scaled(int a, double k) {
        int v = (int) Math.round(a * Math.max(0.0, Math.min(1.0, k)));
        return Math.max(0, Math.min(255, v));
    }

    private static void addGrid(Geo geo, BuildGrowth.City city, BuildGrowthClient.Anim anim,
                                long now, double alpha) {
        int radius = Math.max(8, Math.min(160, city.buildRadius()));
        int step = 8;
        double reveal = anim.gridReveal(now);
        int limit = (int) Math.floor(radius * reveal);
        if (limit <= 0) {
            return;
        }
        int color = pack(120, 220, 255, (int) Math.round(210 * alpha));
        int cx = city.centerX();
        int cz = city.centerZ();
        for (int dx = -radius; dx <= radius; dx += step) {
            int x = cx + dx;
            for (int dz = -radius; dz < radius; dz += step) {
                double mid = Math.max(Math.abs(dx), Math.abs(dz + step / 2.0));
                if (mid > limit) {
                    continue;
                }
                int z0 = cz + dz;
                int z1 = z0 + step;
                int lo = Math.max(z0, cz - limit);
                int hi = Math.min(z1, cz + limit);
                if (lo >= hi) {
                    continue;
                }
                strip(geo, x - 0.45f, lo, x + 0.45f, hi, color);
            }
        }
        for (int dz = -radius; dz <= radius; dz += step) {
            int z = cz + dz;
            for (int dx = -radius; dx < radius; dx += step) {
                double mid = Math.max(Math.abs(dz), Math.abs(dx + step / 2.0));
                if (mid > limit) {
                    continue;
                }
                int x0 = cx + dx;
                int x1 = x0 + step;
                int lo = Math.max(x0, cx - limit);
                int hi = Math.min(x1, cx + limit);
                if (lo >= hi) {
                    continue;
                }
                strip(geo, lo, z - 0.45f, hi, z + 0.45f, color);
            }
        }
    }

    private static void addRoads(Geo geo, BuildGrowth.City city, BuildGrowthClient.Anim anim, double alpha) {
        double shown = anim.roadShown();
        List<BuildGrowth.RoadCell> roads = city.roads();
        if (shown <= 0.001 || roads.isEmpty()) {
            return;
        }
        int color = pack(214, 198, 160, scaled(215, alpha));
        int upto = Math.min(roads.size(), (int) Math.ceil(shown * roads.size()));
        for (int i = 0; i < upto; i++) {
            BuildGrowth.RoadCell rc = roads.get(i);
            groundQuad(geo, rc.x(), rc.z(), rc.x() + 2, rc.z() + 2, color);
        }
    }

    private static void addWalls(Geo geo, BuildGrowth.City city, BuildGrowthClient.Anim anim, double alpha) {
        double shown = anim.wallShown();
        List<BuildGrowth.Ring> rings = city.rings();
        if (shown <= 0.001 || rings.isEmpty()) {
            return;
        }
        int totalSegs = 0;
        for (BuildGrowth.Ring r : rings) {
            totalSegs += Math.max(1, 8 * Math.max(1, r.radius()));
        }
        double budget = shown * totalSegs;
        int colNS = pack(202, 196, 186, scaled(235, alpha));
        int colEW = pack(168, 162, 152, scaled(235, alpha));
        for (BuildGrowth.Ring r : rings) {
            int ring = Math.max(1, r.radius());
            int count = 8 * ring;
            int height = Math.max(1, r.height());
            int baseY = r.baseY();
            for (int k = 0; k < count && budget > 0.02; k++) {
                float f = (float) Math.min(1.0, budget);
                int[] cell = ringCell(ring, k);
                float x = city.centerX() + cell[0];
                float z = city.centerZ() + cell[1];
                box(geo, x, z, x + 1, z + 1, baseY, baseY + height * f, colNS, colEW);
                budget -= 1.0;
            }
            if (budget <= 0.02) {
                break;
            }
        }
    }

    private static void addHouses(Geo geo, BuildGrowth.City city, BuildGrowthClient.Anim anim, double alpha) {
        double shown = anim.houseShown();
        List<BuildGrowth.House> houses = city.houses();
        if (shown <= 0.001 || houses.isEmpty()) {
            return;
        }
        int colNS = pack(206, 156, 104, scaled(236, alpha));
        int colEW = pack(166, 120, 78, scaled(236, alpha));
        for (int i = 0; i < houses.size(); i++) {
            BuildGrowth.House h = houses.get(i);
            double f = anim.houseFrac(i);
            if (f <= 0.02) {
                continue;
            }
            float yBottom = h.floorY();
            float yTop = h.floorY() + Math.max(0.3f, (float) (h.height() * f));
            box(geo, h.minX(), h.minZ(), h.minX() + h.size(), h.minZ() + h.size(), yBottom, yTop, colNS, colEW);
        }
    }

    /** 方环上第 k 格（从西北角起顺时针一段接一段）。 */
    private static int[] ringCell(int ring, int k) {
        int side = 2 * ring + 1;
        int n = k % (8 * ring);
        if (n < side) {
            return new int[] {-ring + n, -ring};
        }
        n -= side;
        if (n < side - 1) {
            return new int[] {ring, -ring + 1 + n};
        }
        n -= side - 1;
        if (n < side - 1) {
            return new int[] {ring - 1 - n, ring};
        }
        n -= side - 1;
        return new int[] {-ring, ring - 1 - n};
    }

    private static void groundQuad(Geo geo, int x0, int z0, int x1, int z1, int color) {
        int h00 = sy(x0, z0);
        int h10 = sy(x1, z0);
        int h11 = sy(x1, z1);
        int h01 = sy(x0, z1);
        if (h00 < 0 || h10 < 0 || h11 < 0 || h01 < 0) {
            return;
        }
        geo.quad(x0, h00 + LIFT, z0, x1, h10 + LIFT, z0, x1, h11 + LIFT, z1, x0, h01 + LIFT, z1, color);
    }

    private static void strip(Geo geo, float x0, float z0, float x1, float z1, int color) {
        int ix0 = (int) Math.floor(x0);
        int iz0 = (int) Math.floor(z0);
        int ix1 = (int) Math.ceil(x1);
        int iz1 = (int) Math.ceil(z1);
        int h00 = sy(ix0, iz0);
        int h10 = sy(ix1, iz0);
        int h11 = sy(ix1, iz1);
        int h01 = sy(ix0, iz1);
        if (h00 < 0 || h10 < 0 || h11 < 0 || h01 < 0) {
            return;
        }
        geo.quad(x0, h00 + LIFT, z0, x1, h10 + LIFT, z0, x1, h11 + LIFT, z1, x0, h01 + LIFT, z1, color);
    }

    /** 一个竖直的方块盒子（只画四面，顶底不画）。 */
    private static void box(Geo geo, float x0, float z0, float x1, float z1,
                            float yBottom, float yTop, int colNS, int colEW) {
        if (yTop - yBottom < 0.02f) {
            return;
        }
        geo.quad(x0, yBottom, z0, x1, yBottom, z0, x1, yTop, z0, x0, yTop, z0, colNS);
        geo.quad(x0, yBottom, z1, x1, yBottom, z1, x1, yTop, z1, x0, yTop, z1, colNS);
        geo.quad(x0, yBottom, z0, x0, yBottom, z1, x0, yTop, z1, x0, yTop, z0, colEW);
        geo.quad(x1, yBottom, z0, x1, yBottom, z1, x1, yTop, z1, x1, yTop, z0, colEW);
    }

    // ---------------------------------------------------------------- 旗帜

    private static void addBanners(BannerGeo banners, BuildGrowth.City city) {
        int cx = city.centerX();
        int cz = city.centerZ();
        int offset;
        int topY;
        List<BuildGrowth.Ring> rings = city.rings();
        if (!rings.isEmpty()) {
            BuildGrowth.Ring outer = rings.get(0);
            for (BuildGrowth.Ring r : rings) {
                if (r.radius() > outer.radius()) {
                    outer = r;
                }
            }
            offset = Math.max(4, outer.radius());
            topY = outer.baseY() + Math.max(1, outer.height());
        } else {
            offset = 7;
            int ground = sy(cx + offset, cz + offset);
            topY = ground < 0 ? 80 : ground;
        }
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                int bx = cx + sx * offset;
                int bz = cz + sz * offset;
                int ground = sy(bx, bz);
                float baseY = Math.max(ground < 0 ? topY - 1 : ground, topY - 1);
                bannerAt(banners, bx + 0.42f, baseY, bz + 0.42f, 3.2f, 1.8f);
            }
        }
    }

    private static void bannerAt(BannerGeo banners, float px, float baseY, float pz, float height, float width) {
        int poleColor = pack(72, 62, 52, 255);
        int flagColor = pack(208, 48, 48, 255);
        float top = baseY + height;
        float poleHalf = 0.09f;
        // 旗杆：UV.x = 0 → 不摆
        banners.quad(px - poleHalf, baseY, pz, 0f, px + poleHalf, baseY, pz, 0f,
                px + poleHalf, top, pz, 0f, px - poleHalf, top, pz, 0f, poleColor);
        // 旗面：X-Y 竖直面，自由端在 +X；UV.x 0 旗杆 → 1 自由端
        float y0 = baseY + height * 0.42f;
        float x1 = px + width;
        banners.quad(px, y0, pz, 0f, x1, y0, pz, 1f, x1, top, pz, 1f, px, top, pz, 0f, flagColor);
    }

    // ---------------------------------------------------------------- 几何缓冲

    /** 四边形汤（只填位置 + 颜色），交给 {@link VanillaMeshUploader}。 */
    private static final class Geo {
        private float[] pos = new float[3 * 4 * 64];
        private int[] col = new int[4 * 64];
        private int[] quads = new int[4 * 64];
        private int vertexCount;
        private int quadCount;

        int quadCount() {
            return quadCount;
        }

        void quad(float x0, float y0, float z0, float x1, float y1, float z1,
                  float x2, float y2, float z2, float x3, float y3, float z3, int color) {
            int a = vertex(x0, y0, z0, color);
            int b = vertex(x1, y1, z1, color);
            int c = vertex(x2, y2, z2, color);
            int d = vertex(x3, y3, z3, color);
            if ((quadCount + 1) * 4 > quads.length) {
                quads = Arrays.copyOf(quads, quads.length * 2);
            }
            int o = quadCount * 4;
            quads[o] = a;
            quads[o + 1] = b;
            quads[o + 2] = c;
            quads[o + 3] = d;
            quadCount++;
        }

        private int vertex(float x, float y, float z, int color) {
            if ((vertexCount + 1) * 3 > pos.length) {
                int capacity = Math.max(64, pos.length / 3 * 2);
                pos = Arrays.copyOf(pos, capacity * 3);
                col = Arrays.copyOf(col, capacity);
            }
            int i = vertexCount++;
            pos[i * 3] = x;
            pos[i * 3 + 1] = y;
            pos[i * 3 + 2] = z;
            col[i] = color;
            return i;
        }

        FarGeometry toGeometry() {
            return new FarGeometry(Arrays.copyOf(pos, vertexCount * 3),
                    Arrays.copyOf(col, vertexCount), Arrays.copyOf(quads, quadCount * 4));
        }
    }

    /** 旗帜的一批顶点：{@link BannerFormat} 布局，直写显存后走 {@link BannerShaders}。 */
    private static final class BannerGeo {
        private float[] pos = new float[3 * 4 * 16];
        private int[] col = new int[4 * 16];
        private float[] uv = new float[2 * 4 * 16];
        private int[] quads = new int[4 * 16];
        private int vertexCount;
        private int quadCount;

        boolean isEmpty() {
            return quadCount == 0;
        }

        int quadCount() {
            return quadCount;
        }

        void quad(float ax, float ay, float az, float au,
                  float bx, float by, float bz, float bu,
                  float cx, float cy, float cz, float cu,
                  float dx, float dy, float dz, float du, int color) {
            int a = vertex(ax, ay, az, au, color);
            int b = vertex(bx, by, bz, bu, color);
            int c = vertex(cx, cy, cz, cu, color);
            int d = vertex(dx, dy, dz, du, color);
            if ((quadCount + 1) * 4 > quads.length) {
                quads = Arrays.copyOf(quads, quads.length * 2);
            }
            int o = quadCount * 4;
            quads[o] = a;
            quads[o + 1] = b;
            quads[o + 2] = c;
            quads[o + 3] = d;
            quadCount++;
        }

        private int vertex(float x, float y, float z, float u, int color) {
            if ((vertexCount + 1) * 3 > pos.length) {
                int capacity = Math.max(16, pos.length / 3 * 2);
                pos = Arrays.copyOf(pos, capacity * 3);
                col = Arrays.copyOf(col, capacity);
                uv = Arrays.copyOf(uv, capacity * 2);
            }
            int i = vertexCount++;
            pos[i * 3] = x;
            pos[i * 3 + 1] = y;
            pos[i * 3 + 2] = z;
            col[i] = color;
            uv[i * 2] = u;
            uv[i * 2 + 1] = 0f;
            return i;
        }

        VertexBuffer upload() {
            int vertices = vertexCount;
            int quadsN = quadCount;
            ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertices * BannerFormat.STRIDE));
            ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, quadsN * 24));
            ByteBufferBuilder.Result vertexResult;
            ByteBufferBuilder.Result indexResult;
            try {
                long pointer = vertexBuilder.reserve(vertices * BannerFormat.STRIDE);
                for (int i = 0; i < vertices; i++) {
                    long offset = pointer + (long) i * BannerFormat.STRIDE;
                    MemoryUtil.memPutFloat(offset, pos[i * 3]);
                    MemoryUtil.memPutFloat(offset + 4L, pos[i * 3 + 1]);
                    MemoryUtil.memPutFloat(offset + 8L, pos[i * 3 + 2]);
                    MemoryUtil.memPutInt(offset + 12L, col[i]);
                    MemoryUtil.memPutFloat(offset + 16L, uv[i * 2]);
                    MemoryUtil.memPutFloat(offset + 20L, uv[i * 2 + 1]);
                }
                vertexResult = vertexBuilder.build();
                long indexPointer = indexBuilder.reserve(quadsN * 24);
                for (int q = 0; q < quadsN; q++) {
                    int a = quads[q * 4];
                    int b = quads[q * 4 + 1];
                    int c = quads[q * 4 + 2];
                    int d = quads[q * 4 + 3];
                    long o = indexPointer + q * 24L;
                    MemoryUtil.memPutInt(o, a);
                    MemoryUtil.memPutInt(o + 4L, b);
                    MemoryUtil.memPutInt(o + 8L, c);
                    MemoryUtil.memPutInt(o + 12L, c);
                    MemoryUtil.memPutInt(o + 16L, d);
                    MemoryUtil.memPutInt(o + 20L, a);
                }
                indexResult = indexBuilder.build();
            } catch (RuntimeException e) {
                vertexBuilder.close();
                indexBuilder.close();
                throw e;
            }
            MeshData.DrawState drawState = new MeshData.DrawState(BannerFormat.FORMAT, vertices, quadsN * 6,
                    VertexFormat.Mode.QUADS, VertexFormat.IndexType.INT);
            MeshData mesh = new MeshData(vertexResult, drawState);
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            buffer.bind();
            buffer.upload(mesh);
            buffer.uploadIndexBuffer(indexResult);
            VertexBuffer.unbind();
            mesh.close();
            indexResult.close();
            vertexBuilder.close();
            indexBuilder.close();
            return buffer;
        }
    }
}
