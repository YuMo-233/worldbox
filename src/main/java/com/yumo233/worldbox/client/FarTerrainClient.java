package com.yumo233.worldbox.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.ShaderInstance;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import org.slf4j.Logger;

import com.yumo233.worldbox.client.far.BlockAverageColors;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.render.WaterfallRenderer;
import com.yumo233.worldbox.client.render.WaterfallParticlesRenderer;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.FarTerrainInbox;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.far.SeamStability;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.far.VoxelFarPlane;
import com.yumo233.worldbox.far.VoxelLod;
import com.yumo233.worldbox.far.VoxelSurface;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 客户端这边的远景网格总管：
 * <ol>
 *   <li>把服务端发来的高度图<b>解包 + 建几何</b>（放在后台线程，别卡主线程）；</li>
 *   <li>在主线程/渲染线程把几何<b>传上显卡</b>；</li>
 *   <li>按 LOD 决定细层格宽，格宽或细层窗口大改时整盘重建；</li>
 *   <li>每帧把整盘画满——<b>不按视距剔除、也不按区块剔除</b>（§2.3 / §3.10），
 *       交界处的远景只在真实深度已写入时让位（{@code far_voxel} 与 {@code sandbox_post}）。</li>
 * </ol>
 *
 * <p>坐标全是世界坐标（棋盘左下角在 x=0, z=0），渲染时整体平移 -相机位置。</p>
 *
 * <p><b>远裁剪面</b>：MC 默认 {@code getDepthFar() = renderDistance * 4}（视距 8 只有 512 格），
 * 而 1024 沙盘的对角线有 1448 格，画远景时会被裁掉。所以画之前换成
 * {@code max(2048, size*1.6+512)} 的投影矩阵，画完恢复（§2.1）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class FarTerrainClient {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Item 422 诊断节流：确认近景水格外扩路径真的被吃到（每 5 秒最多一条）。 */
    private static long lastWaterPadDiagMillis;
    private static final MeshUploader UPLOADER = new VanillaMeshUploader();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-far-mesh");
        thread.setDaemon(true);
        return thread;
    });

    /** 远景画多远的绝对下限（格）。 */
    public static final float MIN_FAR_PLANE = VoxelFarPlane.MIN_FAR_PLANE;
    /** 画远景期间把雾推到多远（等同关雾）。 */
    public static final float FOG_OFF = VoxelFarPlane.FOG_OFF;

    // 只有渲染线程更换、消费任务。后台只返回结果，卸载或换请求后旧任务没有发布入口。
    private record Decoded(SandboxHeightmap map, long nanos) {}
    private static CompletableFuture<Decoded> decoding;
    private static CompletableFuture<FarTerrainMap> building;
    private static ClientLevel owner;
    private static long uploadedStamp;
    private static int uploadedPaletteGeneration;
    /** 已经在显卡上的几何（null = 没网格）。 */
    private static volatile FarTerrainMap ready;

    /** 已上显卡网格的采样面（窗口 / LOD 跟网格一模一样），贴地靠它。 */
    private static volatile VoxelSurface renderedSurface;
    /** 最近一次收到的原始高度图（M4 贴地圆盘 / 名牌 / 军队按地表取高度；LOD 切换也拿它重建）。 */
    private static volatile SandboxHeightmap heightmap;
    /** 高度图换过几次（M4 用它判断贴地圆盘要不要重建）。 */
    private static volatile long heightmapStamp;
    private static MeshUploader.MeshHandle[] regionHandles;
    private static MeshUploader.MeshHandle solidHandle;
    /** 盘外那圈回字形的海（世界坐标，棋盘那块是洞；不跟相机走）。 */
    private static MeshUploader.MeshHandle oceanHandle;
    private static RenderTarget sceneDepth;
    /** Item 428：光影下单独用的海面环几何——水面恰好压在 seaLevel（原版水体顶面），好和真水方块同高。 */
    private static MeshUploader.MeshHandle irisOceanHandle;
    /** 光影下「画了远景海面 LOD」这条日志只打一次。 */
    private static long irisDrawLogAt;

    /** LOD 滞回跟踪器。 */
    private static final VoxelLod.Hysteresis LOD = new VoxelLod.Hysteresis();
    /**
     * 最后一次<b>发出去的请求</b>要的细层窗口原点（格宽 + X + Z），三者都相同才算「不漂」。
     *
     * <p>漂移判据必须比这里，不能比 {@link #ready}。拿旧的已上传窗口比较会每帧重发，
     * 后台永远建不完（实测 1 秒 110+ 次）。
     */
    private static volatile int requestedLod = -1;
    private static volatile int requestedX0 = Integer.MIN_VALUE;
    private static volatile int requestedZ0 = Integer.MIN_VALUE;
    /** 最后一次重建请求发起时的调色板代数：对不上说明资源包换了色，顶点色烘在缓冲里得整盘重烘。 */
    private static volatile int requestedPaletteGeneration = -1;
    private static long lastIndexRefreshMillis = -1L;

    /** G38 的「同一格啃不啃不翻转」探针，每秒抽一批格子比对。 */
    private static final SeamStability SEAM_PROBE = new SeamStability();
    private static long lastSeamProbeMillis;

    private FarTerrainClient() {}

    /** 服务端发来一整张（已拼好的）压缩高度图。 */
    public static void acceptCompressedHeightmap(byte[] compressed) {
        if (compressed == null || compressed.length == 0) {
            return;
        }
        if (decoding != null) {
            decoding.cancel(false);
        }
        decoding = CompletableFuture.supplyAsync(() -> {
            try {
                long start = System.nanoTime();
                SandboxHeightmap map = SandboxHeightmap.decode(compressed);
                return new Decoded(map, System.nanoTime() - start);
            } catch (RuntimeException e) {
                LOGGER.error("[worldbox] 远景高度图解包失败", e);
                return null;
            }
        }, WORKER);
    }

    /** 窗口或格宽反转时，允许回到仍在显卡上的同一张图。 */
    private static void requestBuild(SandboxHeightmap map, int lod, double cameraX, double cameraZ, long decodeNanos) {
        if (building != null) {
            building.cancel(false);
            building = null;
        }
        // 先记下这次请求要的窗口，windowDrifted 以此为准（见 requestedLod 的注释）。
        int span = VoxelLod.fineSpan(lod, map.size());
        requestedLod = lod;
        requestedX0 = span >= map.size() ? 0 : VoxelSurface.windowOrigin(map.size(), span, cameraX);
        requestedZ0 = span >= map.size() ? 0 : VoxelSurface.windowOrigin(map.size(), span, cameraZ);
        requestedPaletteGeneration = VoxelFarColors.generation();
        if (ready != null && uploadedStamp == heightmapStamp && uploadedPaletteGeneration == requestedPaletteGeneration
                && ready.lod() == lod && ready.fineX0() == requestedX0 && ready.fineZ0() == requestedZ0) {
            return;
        }
        building = CompletableFuture.supplyAsync(() -> {
            try {
                FarTerrainMap built = FarTerrainMap.build(map, lod, cameraX, cameraZ);
                LOGGER.info("[worldbox] 远景网格建好：{}×{}，V={}，区域 {} 块，四边形 {}（平顶 {} / 侧壁 {} / 水面 {}），"
                                + "顶点 {}，解包 {} ms，建网格 {} ms",
                        map.size(), map.size(), built.lod(), built.regionCount(),
                        built.quadCount(), built.topQuads(), built.wallQuads(), built.waterQuads(),
                        built.vertexCount(), decodeNanos / 1_000_000L, built.buildNanos() / 1_000_000L);
                return built;
            } catch (RuntimeException e) {
                LOGGER.error("[worldbox] 远景网格重建失败（V={}）", lod, e);
                return null;
            }
        }, WORKER);
    }

    private static void publishMeshStats(FarTerrainMap built) {
        FarDebugStats.lod = built.lod();
        FarDebugStats.fineX0 = built.fineX0();
        FarDebugStats.fineZ0 = built.fineZ0();
        FarDebugStats.fineSpan = built.fineSpan();
        FarDebugStats.cells = built.cellCount();
        FarDebugStats.topQuads = built.topQuads();
        FarDebugStats.wallQuads = built.wallQuads();
        FarDebugStats.waterQuads = built.waterQuads();
        FarDebugStats.quadCount = built.quadCount();
        FarDebugStats.vertexCount = built.vertexCount();
        FarDebugStats.buildMillis = built.buildNanos() / 1_000_000L;
        FarDebugStats.bytes = estimateBytes(built);
    }

    private static long estimateBytes(FarTerrainMap built) {
        return built.estimatedBytes();
    }

    static void bindLevel(ClientLevel level) {
        if (owner != level) {
            if (owner != null) {
                reset();
                ViewState.get().forget();
            }
            owner = level;
        }
    }

    /** 只消费当前世界已经完成的任务。getNow 不等待解包、建网格或区块编译。 */
    public static void frame(Minecraft minecraft) {
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            if (owner != null) {
                reset();
            }
            return;
        }
        bindLevel(minecraft.level);
        // 远景基色 = 方块贴图平均色 × tint：先把活动调色板备好再去建网格（只在脏时真算）。
        BlockAverageColors.ensure();
        byte[] freshlyReceived = FarTerrainInbox.poll();
        if (freshlyReceived != null) {
            acceptCompressedHeightmap(freshlyReceived);
        }
        Vec3 pos = minecraft.gameRenderer.getMainCamera().getPosition();
        if (decoding != null && decoding.isDone()) {
            Decoded decoded = decoding.getNow(null);
            decoding = null;
            if (decoded != null) {
                heightmap = decoded.map();
                heightmapStamp++;
                int lod = ViewState.get().terrainGridWidth();
                LOD.reset(lod);
                requestBuild(heightmap, lod, pos.x, pos.z, decoded.nanos());
            }
        }
        // 先判反转和窗口漂移，不为已经过时的结果再付一次整盘上传。首张图不因移动饿死。
        updateLod(minecraft);
        if (building != null && building.isDone()) {
            FarTerrainMap built = building.getNow(null);
            building = null;
            if (requestedPaletteGeneration != VoxelFarColors.generation()) {
                requestBuild(heightmap, LOD.current(), pos.x, pos.z, 0L);
            } else if (built != null) {
                upload(built);
                uploadedStamp = heightmapStamp;
                uploadedPaletteGeneration = requestedPaletteGeneration;
                publishMeshStats(built);
            }
        }
        probeSeamStability(minecraft);
        publishViewStats(minecraft);
    }

    /**
     * 把这一帧视角状态机的值抄到 {@link FarDebugStats}：
     * {@code /worldbox view info} 是通用代码（服务端也能注册），不能直接摸客户端类。
     */
    private static void publishViewStats(Minecraft minecraft) {
        ViewState view = ViewState.get();
        float radius = SeamMask.radiusInBlocks(minecraft.options.getEffectiveRenderDistance());
        long now = System.nanoTime() / 1_000_000L;
        ViewState.Snapshot snap = view.snapshot(now, radius);
        FarDebugStats.viewPhase = snap.phase().name();
        FarDebugStats.viewProgress = snap.progress();
        FarDebugStats.viewTransitioning = snap.transitioning();
        FarDebugStats.viewDwellMillis = snap.dwellHeldMillis();
        FarDebugStats.viewGridWidth = snap.gridWidth();
        FarDebugStats.viewPixelScale = snap.pixelScale();
        FarDebugStats.viewQuantize = snap.quantize();
        FarDebugStats.viewSeamStart = snap.seamStart();
        FarDebugStats.viewSinkDepth = snap.sinkDepth();
        FarDebugStats.viewHideRealBlocks = snap.hideRealBlocks();
        FarDebugStats.viewHiddenCalls = ViewState.hiddenLayerCalls.get();
        FarDebugStats.viewSeamRadius = radius;
        FarDebugStats.viewCameraY = (float) minecraft.gameRenderer.getMainCamera().getPosition().y;
        FarDebugStats.viewFadeMillis = view.fadeMillis();
        FarDebugStats.viewDwellTargetMillis = view.dwellMillis();
    }

    /**
     * G38 探针：每秒抽一批格子，记下「格子 + 距离档 → 啃不啃」，同键不同值就记一次翻转。
     *
     * <p>判定只依赖格子固定 hash 与到相机的距离，两者都没变结论就该一样，
     * 所以这个计数只要非 0 就说明判定链路上混进了随机源。镜头来回移动 20 秒后应为 0。
     */
    private static void probeSeamStability(Minecraft minecraft) {
        long now = System.currentTimeMillis();
        if (now - lastSeamProbeMillis < 1000L) {
            return;
        }
        lastSeamProbeMillis = now;
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 pos = camera.getPosition();
        int renderDistance = minecraft.options.getEffectiveRenderDistance();
        float radius = SeamMask.radiusInBlocks(renderDistance);
        SEAM_PROBE.sample(pos.x, pos.z, radius, 8);
        FarDebugStats.seamFlipCount = SEAM_PROBE.flips();
    }

    /** 算这一帧的 LOD，够久没变就重建整盘。 */
    private static void updateLod(Minecraft minecraft) {
        FarTerrainMap map = ready;
        SandboxHeightmap source = heightmap;
        if (map == null || source == null) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 pos = camera.getPosition();

        // 格宽不再自己算：近景 V=1 / 俯瞰 V=4，由视角状态机的同一个 progress 给
        ViewState view = ViewState.get();
        int target = view.terrainGridWidth();
        FarDebugStats.cameraY = (float) pos.y;
        FarDebugStats.targetLod = target;

        boolean lodChanged = LOD.update(target);
        int lod = LOD.current();
        // 注意：窗口漂移重建时**不能** reset 滞回计数器，否则目标格宽永远攒不满 10 帧。
        boolean drifted = windowDrifted(source.size(), lod, pos.x, pos.z);
        // 资源重载换了贴图平均色（没有格宽/窗口变化也要重建）：顶点色烘在 GPU 缓冲里，光换 uniform 追不回来
        boolean paletteChanged = requestedPaletteGeneration != VoxelFarColors.generation();
        if (!lodChanged && !drifted && !paletteChanged) {
            return;
        }
        FarDebugStats.rebuildCount++;
        String reason = lodChanged ? "格宽变了" : (drifted ? "细层窗口漂移" : "调色板换了");
        LOGGER.info("[worldbox] 远景 LOD 重建：V={}（目标 {}，相机高度 {}，progress {}，原因 {}）",
                lod, target, String.format("%.1f", pos.y), String.format("%.2f", view.progress()), reason);
        requestBuild(source, lod, pos.x, pos.z, 0L);
    }

    /**
     * 相机走远了、细层窗口该挪窝了就该重建。
     *
     * <p>判据是「按当前相机算出来的窗口原点」和「<b>最后一次发出去的请求</b>要的窗口原点」不一致，
     * 而不是和「已上传的网格」比——后台请求一发出就作废前一个，已上传的窗口可能永远追不上，
     * 拿它当基线会每帧重发。也不比「相机离窗口中心太远」——后者在相机飞出棋盘外时永远成立。
     */
    private static boolean windowDrifted(int size, int lod, double cameraX, double cameraZ) {
        int span = VoxelLod.fineSpan(lod, size);
        if (span >= size) {
            return false;
        }
        int wantX = VoxelSurface.windowOrigin(size, span, cameraX);
        int wantZ = VoxelSurface.windowOrigin(size, span, cameraZ);
        return lod != requestedLod || wantX != requestedX0 || wantZ != requestedZ0;
    }

    /** 当前帧的投影模式（正交接管后的远景要跟着换投影）。 */
    public enum ProjectionMode {
        PERSPECTIVE,
        BLEND,
        ORTHO
    }

    /** 正交远景的远裁剪面：1024 盘对角 1448，8192 留足余量。 */
    public static final float ORTHO_FAR_PLANE = 8192.0f;

    /** 取当前投影的 fovY（弧度）：{@code GameRenderer.getFov} 是私有的，只能从投影矩阵反解。 */
    public static float fovY(Minecraft minecraft) {
        if (currentProjectionMode() != ProjectionMode.PERSPECTIVE) {
            // 正交矩阵的 m11 是 1/halfHeight，反解会得到垃圾值；正交下没有视场角，用活 fov
            // （旁观者飞行 77°，不是配置里的 70°）——必须和 GameRendererMixin 同一份，接缝才对得上
            return (float) Math.toRadians(LiveFov.fovY(minecraft));
        }
        return VoxelFarPlane.fovYFromM11(currentProjection(minecraft).m11());
    }

    /**
     * 当前帧远景该走哪种投影：透视 / 渐变 / 纯正交。读的是和
     * {@code GameRendererMixin} 同一份 {@link ViewState#orthoWeight()}，排障开关也一致。
     */
    public static ProjectionMode currentProjectionMode() {
        if (ProjectionMorph.isOrthoDisabled()) {
            return ProjectionMode.PERSPECTIVE;
        }
        float weight = ViewState.get().orthoWeight();
        if (weight <= 0.0f) {
            return ProjectionMode.PERSPECTIVE;
        }
        if (weight >= 1.0f) {
            return ProjectionMode.ORTHO;
        }
        return ProjectionMode.BLEND;
    }

    private static Matrix4f currentProjection(Minecraft minecraft) {
        return RenderSystem.getProjectionMatrix();
    }

    /** 当前相机的正交视野半高（和主投影同一公式：离海平面高度 × tan(fov/2)，fov 取活的）。 */
    public static float viewHalfHeight(Minecraft minecraft) {
        return ProjectionMorph.viewHalfHeight(
                minecraft.gameRenderer.getMainCamera().getPosition().y,
                SandboxParams.get().seaLevel(),
                LiveFov.fovY(minecraft));
    }

    /** 棋盘边长（格）；高度图还没到时返回 0。世界锁死画布的宽高就取这个数。 */
    public static int boardSize() {
        FarTerrainMap map = ready;
        return map == null ? 0 : map.size();
    }

    /**
     * 世界锁死画布用的<b>正北朝上</b>俯视视图矩阵：把棋盘 [0,size)² 摆进观察空间，
     * 棋盘中心在 {@code (0,0)}，{@code +X 朝右、-Z 朝上}（屏幕上方是北）。
     *
     * <p>和相机 yaw 无关 —— 画出来的画布是固定的世界地图，合成时再按相机 yaw 旋转采样
     * （见 {@code sandbox_post.fsh} 的 {@code WorldLocked} 分支）。俯视时 {@code forward = (0,-1,0)}，
     * 所以行主序是 {@code [1 0 0 -half; 0 0 -1 +half; 0 1 0 -eyeY]}。</p>
     */
    public static Matrix4f boardView(float eyeY, int boardSize) {
        float half = boardSize * 0.5f;
        Matrix4f view = new Matrix4f();
        // JOML 字段名是 m<列><行>：这里按行写，写完 16 个分量就是整张矩阵。
        view.m00(1.0f).m10(0.0f).m20(0.0f).m30(-half);
        view.m01(0.0f).m11(0.0f).m21(-1.0f).m31(half);
        view.m02(0.0f).m12(1.0f).m22(0.0f).m32(-eyeY);
        view.m03(0.0f).m13(0.0f).m23(0.0f).m33(1.0f);
        return view;
    }

    /**
     * 世界锁死画布的正交投影：纵向正好覆盖整张棋盘（半高 = 边长 / 2），宽高比 1（画布是正方形）。
     *
     * <p>近 / 远裁剪面和远景投影保持一致，深度口径才和主画面可比。</p>
     */
    public static Matrix4f boardProjection(int boardSize) {
        return ProjectionMorph.ortho(boardSize * 0.5f, 1.0f,
                VoxelFarPlane.NEAR_PLANE, ORTHO_FAR_PLANE);
    }

    /**
     * 远景专用投影：把小近裁剪、超大远裁剪面配上和当前画面一样的视锥。
     *
     * <p>正交段（含渐变）不能用 {@code m11} 反解 fovY——正交的 {@code m11 = 1/halfHeight}，
     * 反解出来是垃圾值。直接用同一 halfHeight/aspect 生成正交矩阵；渐变段把「用户 fov 的
     * 透视远景」和正交远景按同一个 weight 插值，和主画面同步。</p>
     *
     * @param base       事件给的投影矩阵（透视时只用来反解 fovY）
     * @param boardSize  沙盘边长（格）
     * @param aspect     画面宽高比
     */
    public static Matrix4f farProjection(Matrix4f base, int boardSize, float aspect) {
        ProjectionMode mode = currentProjectionMode();
        if (mode != ProjectionMode.PERSPECTIVE) {
            Minecraft minecraft = Minecraft.getInstance();
            float halfHeight = viewHalfHeight(minecraft);
            if (mode == ProjectionMode.ORTHO) {
                return ProjectionMorph.ortho(halfHeight, aspect, VoxelFarPlane.NEAR_PLANE, ORTHO_FAR_PLANE);
            }
            float fovY = (float) Math.toRadians(LiveFov.fovY(minecraft));
            Matrix4f perspective = new Matrix4f().perspective(fovY, aspect,
                    VoxelFarPlane.NEAR_PLANE, ORTHO_FAR_PLANE);
            return ProjectionMorph.blend(perspective, ViewState.get().orthoWeight(), halfHeight, aspect,
                    VoxelFarPlane.NEAR_PLANE, ORTHO_FAR_PLANE);
        }
        float fovY = VoxelFarPlane.fovYFromM11(base.m11());
        float far = farPlane(boardSize);
        return new Matrix4f().perspective(fovY, aspect, VoxelFarPlane.NEAR_PLANE, far);
    }

    /** 远景的远裁剪面：至少 2048 格，1024 盘要 2150 格才装得下对角线。 */
    public static float farPlane(int boardSize) {
        return VoxelFarPlane.farPlane(boardSize);
    }

    /** 把任意投影换成远景专用投影；没有网格时原样返回。 */
    public static Matrix4f wideProjection(Matrix4f base) {
        FarTerrainMap map = ready;
        if (map == null) {
            return base;
        }
        Minecraft minecraft = Minecraft.getInstance();
        float aspect = (float) minecraft.getWindow().getWidth() / Math.max(1.0f, minecraft.getWindow().getHeight());
        return farProjection(base, map.size(), aspect);
    }

    /** 画远景（老路径：直接画进主帧缓冲）。画之前换投影 + 关雾，画完恢复。 */
    public static void draw(RenderLevelStageEvent event) {
        FarTerrainMap map = ready;
        MeshUploader.MeshHandle[] handles = regionHandles;
        if (map == null || handles == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        // 事件给的是「只有相机旋转、没有平移」的视图矩阵，所以这里自己补上 -相机位置。
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        // 远裁剪面、关雾都在 drawMeshes 里统一处理（两条渲染路径共用）。
        Matrix4f wide = wideProjection(event.getProjectionMatrix());
        if (IrisCompat.active()) {
            // 光影自行计算日夜。仅在包没有可用水程序时，才画自绘海环。
            int texture = RenderSystem.getShaderTexture(0);
            int light = RenderSystem.getShaderTexture(2);
            float[] color = RenderSystem.getShaderColor().clone();
            int active = GlStateManager._getActiveTexture();
            int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            boolean waterDrawn;
            try {
                minecraft.gameRenderer.lightTexture().turnOnLightLayer();
                IrisLodCompat.drawTerrainLod(map, modelView, wide);
                waterDrawn = IrisLodCompat.drawWaterLod(map, modelView, wide);
            } finally {
                RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
                RenderSystem.setShaderTexture(0, texture);
                RenderSystem.setShaderTexture(2, light);
                RenderSystem.activeTexture(active);
                GlStateManager._bindTexture(binding);
            }
            if (!waterDrawn) {
                drawMeshesWith(modelView, wide, true, false, 0.0F, 0.0F, false);
            }
        } else {
            drawMeshesWith(modelView, wide, true, true, 0.0F, 0.0F, false);
        }
    }

    /**
     * 用给定的视图/投影矩阵把远景网格画进<b>当前绑定的帧缓冲</b>，并保证画的时候雾是关的。
     *
     * <p>像素风那条路（{@code SandboxPixelRenderer}）也会调这里：它自己算矩阵、自己换帧缓冲，
     * 其余（几何、绘制状态、关雾）完全一致。</p>
     *
     * <p>接缝毛边全在显卡里算（{@code worldbox:far_voxel}）：这里只把相机位置、过渡带区间、
     * 下压量、海面淡出半径这几个 uniform 传进去，几何一次上传再也不重建。着色器没加载成功时
     * 退回原版 {@code position_color}（多出来的两个属性没人读，不碍事），只是没有毛边。</p>
     */
    public static void drawMeshes(Matrix4f modelView, Matrix4f projection) {
        // 2 参重载给非像素档旧路径用：不做水格外扩。
        drawMeshes(modelView, projection, 0.0F, 0.0F);
    }

    /** 近景像素档专用：带水格屏幕外扩量（裁剪空间每边像素数）的远景绘制。 */
    public static void drawMeshes(Matrix4f modelView, Matrix4f projection,
            float waterPadX, float waterPadY) {
        drawMeshesWith(modelView, wideProjection(projection), true, true, waterPadX, waterPadY, true);
    }

    /**
     * 只画<b>棋盘内</b>的地形网格（区域 + 固体块），不画海面「回」字环 —— 世界锁死画布那一遍用。
     *
     * <p>画布只有棋盘那么大，海面环整块在棋盘外，画进去纯属浪费；让海面留在主画面里直接画，
     * 反而保住了它原本的平滑观感（世界锁死画布的一格可能还不到一个屏幕像素）。</p>
     *
     * @param modelView  {@link #boardView} 那个正北朝上视图
     * @param projection {@link #boardProjection} 那个棋盘正交投影（已是「远景投影」，不再套 wideProjection）
     */
    public static void drawBoardTerrain(Matrix4f modelView, Matrix4f projection) {
        drawMeshesWith(modelView, projection, false, true, 0.0F, 0.0F, true);
    }

    /** 只画海面「回」字环（世界锁死画布时它留在主画面里）。 */
    public static void drawOceanOnly(Matrix4f modelView, Matrix4f projection) {
        drawMeshesWith(modelView, wideProjection(projection), true, false, 0.0F, 0.0F, false);
    }

    /** 画世界域边缘的水幕瀑布（只在 ViewFx 开关打开时由 SandboxPixelRenderer 调）。 */
    public static void drawWaterfall(Matrix4f modelView, Matrix4f projection) {
        Matrix4f wide = wideProjection(projection);
        WaterfallRenderer.draw(modelView, wide);
        // Item 426：粒子层画在水幕后面（同套 draw 规矩：主帧缓冲、合成后叠加、深度写关）。
        WaterfallParticlesRenderer.draw(modelView, wide);
    }

    /** 直画时主深度附件不可同时当纹理读。只在有近景交接时复制深度，始终留在 GPU。 */
    private static int copySceneDepth() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        try {
            if (sceneDepth == null || sceneDepth.isStencilEnabled() != main.isStencilEnabled()) {
                releaseSceneDepth();
                sceneDepth = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
                if (main.isStencilEnabled()) {
                    sceneDepth.enableStencil();
                }
            } else if (sceneDepth.width != main.width || sceneDepth.height != main.height) {
                sceneDepth.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            sceneDepth.copyDepthFrom(main);
            return sceneDepth.getDepthTextureId();
        } finally {
            main.bindWrite(true);
        }
    }

    private static void releaseSceneDepth() {
        if (sceneDepth == null) {
            return;
        }
        // 直画切换到像素路径时，调用方已经绑定了画布。destroyBuffers 会把读写目标都改成 0。
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            sceneDepth.destroyBuffers();
            sceneDepth = null;
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    private static void drawMeshesWith(Matrix4f modelView, Matrix4f wide, boolean withOcean, boolean withTerrain,
                                       float waterPadX, float waterPadY, boolean canvas) {
        // 所有像素 / 世界锁死画布路径最终都汇聚到这里：光影启用时只放行「只画海环」这一种。
        if (IrisCompat.active() && (withTerrain || !withOcean)) {
            return;
        }
        MeshUploader.MeshHandle[] handles = regionHandles;
        FarTerrainMap map = ready;
        if (handles == null || map == null) {
            return;
        }
        FarDebugStats.farPlane = farPlane(map.size());

        int depth = !canvas && withTerrain && ViewState.get().progress() < 1.0f ? copySceneDepth() : 0;
        if (canvas && sceneDepth != null) {
            releaseSceneDepth();
        }
        float oldFogStart = RenderSystem.getShaderFogStart();
        float oldFogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(FOG_OFF);
        RenderSystem.setShaderFogEnd(FOG_OFF + 1.0f);
        FarDebugStats.fogStartDuringDraw = RenderSystem.getShaderFogStart();
        FarDebugStats.fogEndDuringDraw = RenderSystem.getShaderFogEnd();

        long start = System.nanoTime();
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        RenderSystem.disableBlend(); // 画布 alpha 是交接标记，不是透明度。
        // 全局投影也换成远景投影（与传给 drawWithShader 的一致）：有任何没显式传矩阵的绘制
        // （比如调试线框）也不会被 512 格的老远裁剪面切掉。画完恢复。
        Matrix4f previousProjection = RenderSystem.getProjectionMatrix();
        VertexSorting previousSorting = RenderSystem.getVertexSorting();
        // ShaderInstance.apply / clear 占用物理纹理单元 0、1，Sampler2 从原版逻辑槽 2 取值。
        int active = GlStateManager._getActiveTexture();
        int oldLight = RenderSystem.getShaderTexture(2);
        RenderSystem.activeTexture(GL13.GL_TEXTURE1);
        int texture1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        int texture0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        RenderSystem.setProjectionMatrix(wide, VertexSorting.DISTANCE_TO_ORIGIN);
        try {
            ShaderInstance shader = FarVoxelShaders.shader();
            if (shader == null) {
                shader = RenderSystem.getShader();
            } else {
                Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
                // 不使用深度副本时仍绑定有效纹理，避免读写同一附件或未完成的采样器。
                shader.setSampler("SceneDepth", depth != 0 ? depth : RenderSystem.getShaderTexture(2));
                shader.safeGetUniform("DirectDepth").set(canvas ? 0 : (depth != 0 ? 1 : 2));
                shader.safeGetUniform("OceanPass").set(withOcean ? 1 : 0);
                applyFarUniforms(shader, waterPadX, waterPadY);
                long nowDiag = System.currentTimeMillis();
                if (nowDiag - lastWaterPadDiagMillis >= 5000L) {
                    lastWaterPadDiagMillis = nowDiag;
                    LOGGER.info("[worldbox] [water-pad] shader={} padX={} padY={} ocean={} terrain={}",
                            shader.getClass().getSimpleName(), waterPadX, waterPadY, withOcean, withTerrain);
                }
            }
            // 海先画：几何在世界坐标里（回字形，棋盘那块是洞），先铺海再铺地形，
            // 万一深度精度打平也是地形赢，海盖不住棋盘。
            if (withOcean && IrisCompat.active() && irisOceanHandle == null) {
                irisOceanHandle = UPLOADER.upload(OceanPlane.build(map.seaLevel(), map.size(), 0.0f));
            }
            MeshUploader.MeshHandle oceanToDraw = IrisCompat.active() ? irisOceanHandle : oceanHandle;
            if (withOcean && oceanToDraw != null) {
                if (IrisCompat.active() && irisDrawLogAt == 0L) {
                    irisDrawLogAt = System.nanoTime();
                    LOGGER.info("[worldbox] 光影下画远景海面 LOD：面数={} 水面 y={} 原版水体顶面 y={} 高度差={}",
                            oceanToDraw.quadCount(), OceanPlane.height(map.seaLevel(), 0.0f),
                            (float) map.seaLevel(),
                            Math.abs(OceanPlane.height(map.seaLevel(), 0.0f) - map.seaLevel()));
                }
                UPLOADER.draw(oceanToDraw, modelView, wide, shader);
            }
            if (withTerrain) {
                for (MeshUploader.MeshHandle handle : handles) {
                    if (handle != null) {
                        UPLOADER.draw(handle, modelView, wide, shader);
                    }
                }
                if (solidHandle != null) {
                    // 岩壁也沿用了负 hash（免接缝），不能给它套海面波纹。
                    if (FarVoxelShaders.shader() != null) {
                        shader.safeGetUniform("OceanPass").set(0);
                    }
                    UPLOADER.draw(solidHandle, modelView, wide, shader);
                }
            }
        } finally {
            RenderSystem.setShaderTexture(2, oldLight);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(texture0);
            RenderSystem.activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(texture1);
            RenderSystem.activeTexture(active);
            renderType.clearRenderState();
            RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
            RenderSystem.setShaderFogStart(oldFogStart);
            RenderSystem.setShaderFogEnd(oldFogEnd);
            FarDebugStats.drawMicros = (System.nanoTime() - start) / 1000L;
        }
    }

    /** 把接缝与海面要的几个 uniform 塞进远景着色器（没登记的名字会静默忽略）。 */
    private static void applyFarUniforms(ShaderInstance shader, float waterPadX, float waterPadY) {
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 cameraPos = minecraft.gameRenderer.getMainCamera().getPosition();
        float radius = SeamMask.radiusInBlocks(minecraft.options.getEffectiveRenderDistance());
        ViewState view = ViewState.get();
        // 视角只缩放近景权重，接缝起点始终处在视距内。
        shader.safeGetUniform("CameraXZ").set((float) cameraPos.x, (float) cameraPos.z);
        shader.safeGetUniform("SeamStart").set(SeamMask.fadeStart(radius));
        shader.safeGetUniform("NearWeight").set(SeamMask.nearWeight(view.progress()));
        shader.safeGetUniform("SeamSpan").set(SeamMask.fadeEnd(radius) - SeamMask.fadeStart(radius));
        shader.safeGetUniform("SinkDepth").set(view.sinkDepth());
        float far = farPlane(ready == null ? 1024 : ready.size());
        if (IrisCompat.active()) {
            // 光影下近景是原版水方块，只加载到区块渲染距离为止：LOD 海环在渲染距离之内整块挖掉，
            // 从那儿往外才是 LOD；挖掉的边界上按屏幕抖动淡入，接缝藏进淡入带。
            shader.safeGetUniform("OceanInnerStart").set(radius * 0.90f);
            shader.safeGetUniform("OceanInnerEnd").set(radius * 1.25f);
            shader.safeGetUniform("OceanFadeStart").set(far * 0.55f);
            shader.safeGetUniform("OceanFadeEnd").set(far * 0.92f);
        } else {
            shader.safeGetUniform("OceanInnerStart").set(0.0f);
            shader.safeGetUniform("OceanInnerEnd").set(0.0f);
            shader.safeGetUniform("OceanFadeStart").set(far * 0.55f);
            shader.safeGetUniform("OceanFadeEnd").set(far * 0.92f);
        }
        // Item 384 Phase A：视差 / 水体着色开关与参数（默认全关，旧场景零回归）。
        shader.safeGetUniform("ViewParallax").set(view.orthoWeight() * (float) ViewFx.parallax());
        shader.safeGetUniform("SeaLevel").set((float) seaLevel());
        shader.safeGetUniform("BoardSize").set((float) (ready == null ? 1024 : ready.size()));
        shader.safeGetUniform("Time").set((float) ((System.nanoTime() % 3_600_000_000_000L) / 1.0e9));
        shader.safeGetUniform("CameraPos").set(
                (float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);
        shader.safeGetUniform("WaterRipple").set(ViewFx.waterRipple() ? 1.0f : 0.0f);
        shader.safeGetUniform("WaterDepth").set(ViewFx.waterDepth() ? 1.0f : 0.0f);
        shader.safeGetUniform("WaterFoam").set(ViewFx.waterFoam() ? 1.0f : 0.0f);
        // Item 384 Phase C：浪缘水花（默认关）。注意 far_voxel.fsh 的早退要把这开关算进去，
        // 否则关的时候也会走慢路径。
        shader.safeGetUniform("WaterParticles").set(ViewFx.waterParticles() ? 1.0f : 0.0f);
        // Item 422：近景水格屏幕外扩量（裁剪空间每边像素数）。非近景档传 0，着色器此步恒等。
        shader.safeGetUniform("WaterPadClip").set(waterPadX, waterPadY);
    }

    /**
     * 该格的地表 y（和远景网格同一张高度图）。还没收到高度图时返回 -1。
     * M4 的疆域圆盘、城市名牌、军队旗帜都用它贴地。
     */
    public static int surfaceYAt(int x, int z) {
        SandboxHeightmap map = heightmap;
        if (map == null) {
            return -1;
        }
        int size = map.size();
        int cx = Math.max(0, Math.min(size - 1, x));
        int cz = Math.max(0, Math.min(size - 1, z));
        return map.surfaceY(cx, cz);
    }

    /** 高度图换过几次（0 = 还没有）。 */
    public static long heightmapStamp() {
        return heightmapStamp;
    }

    /**
     * 当前高度图（只读，没人改它）；还没收到时返回 null。
     *
     * <p>像素精灵层要用它找森林格（{@code colorAt == FOREST}）和每格地表高度。
     * 别拿着它跨帧用：{@link #reset()} 会换掉引用。</p>
     */
    @Nullable
    public static SandboxHeightmap heightmap() {
        return heightmap;
    }

    /** 当前远景 LOD 档位（1..8，还没建过网格时是 1）。 */
    /**
     * 当前远景 LOD 档位（1..8，还没建过网格时是 1）。
     */
    public static int currentLod() {
        return LOD.current();
    }

    /**
     * 已经上显卡的那份网格的采样面（窗口 / LOD 完全一致），贴地要用它。
     * 还没上传过网格时返回 null。
     */
    @Nullable
    public static VoxelSurface renderedSurface() {
        return renderedSurface;
    }

    /**
     * 远景地形<b>画出来</b>的顶面在这根柱子上有多高（不是高度图里那一列的高度）。
     *
     * <p>细层取格原点那列、粗层取整格最高 —— 都和网格的建法一致。研发货：像素精灵贴地要的就是它，
     * 用 {@code map.surfaceY} 会站到格内低处被凸出来的地皮挡掉（Item 69 实机零像素就是这么来的）。</p>
     *
     * @return 还没高度图 / 还没网格时返回 -1
     */
    public static int renderedTopYAt(int x, int z) {
        VoxelSurface surface = renderedSurface;
        if (surface == null) {
            return surfaceYAt(x, z);
        }
        return surface.renderedTopY(x, z);
    }

    /** 海平面高度：有高度图就听高度图的，否则退回客户端参数（世界盒子的水线判据）。 */
    public static int seaLevel() {
        SandboxHeightmap map = heightmap;
        return map != null ? map.seaLevel() : SandboxParams.get().seaLevel();
    }

    /** 换世界 / 退出时清干净。 */
    public static void reset() {
        owner = null;
        FarTerrainInbox.clear();
        releaseSceneDepth();
        if (IrisCompat.irisLoaded()) {
            IrisLodCompat.release();
        }
        if (decoding != null) {
            decoding.cancel(false);
            decoding = null;
        }
        if (building != null) {
            building.cancel(false);
            building = null;
        }
        release();
        heightmap = null;
        heightmapStamp = 0L;
        LOD.reset(VoxelLod.MIN_LOD);
        requestedLod = -1;
        requestedX0 = Integer.MIN_VALUE;
        requestedZ0 = Integer.MIN_VALUE;
        requestedPaletteGeneration = -1;
        uploadedStamp = 0L;
        uploadedPaletteGeneration = -1;
        irisDrawLogAt = 0L;
        FarDebugStats.lod = -1;
        WaterfallRenderer.release();
        WaterfallParticlesRenderer.release();
        FarDebugStats.hasMesh = false;
        FarDebugStats.rebuildCount = 0;
    }

    private static void upload(FarTerrainMap map) {
        boolean boardChanged = ready == null || ready.size() != map.size() || ready.seaLevel() != map.seaLevel();
        release();
        long start = System.nanoTime();
        MeshUploader.MeshHandle[] handles = new MeshUploader.MeshHandle[map.regionCount()];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = UPLOADER.upload(map.region(i));
        }
        MeshUploader.MeshHandle solid = UPLOADER.upload(map.solid());
        MeshUploader.MeshHandle ocean = UPLOADER.upload(map.ocean());
        regionHandles = handles;
        solidHandle = solid;
        oceanHandle = ocean;
        irisOceanHandle = null; // 只有光影水程序缺失时才需要这份独立几何。
        ready = map;
        renderedSurface = map.surface();
        FarDebugStats.hasMesh = true;
        LOGGER.info("[worldbox] 远景网格上显卡：{} 块区域 + 岩壁 + 海面，共 {} 四边形 / {} 顶点，上传 {} ms",
                handles.length, map.quadCount(), map.vertexCount(), (System.nanoTime() - start) / 1_000_000L);
        if (boardChanged) {
            WaterfallRenderer.upload(map.seaLevel(), map.size());
            WaterfallParticlesRenderer.upload(map.seaLevel(), map.size());
        }
    }

    private static void release() {
        if (regionHandles != null) {
            for (MeshUploader.MeshHandle handle : regionHandles) {
                if (handle != null) {
                    UPLOADER.close(handle);
                }
            }
        }
        if (solidHandle != null) {
            UPLOADER.close(solidHandle);
        }
        if (oceanHandle != null) {
            UPLOADER.close(oceanHandle);
        }
        if (irisOceanHandle != null) {
            UPLOADER.close(irisOceanHandle);
        }
        regionHandles = null;
        solidHandle = null;
        oceanHandle = null;
        irisOceanHandle = null;
        ready = null;
        renderedSurface = null;
        FarDebugStats.hasMesh = false;
    }

    /** 最后一条剔除记录用了多少毫秒（远景层已不做剔除，恒为 -1；留着给老调用方）。 */
    public static long lastIndexRefreshMillis() {
        return lastIndexRefreshMillis;
    }

    /** 当前是否已经有网格画在屏幕上（调试用）。 */
    public static boolean hasMesh() {
        return ready != null && owner == Minecraft.getInstance().level && FarVoxelShaders.shader() != null;
    }
}
