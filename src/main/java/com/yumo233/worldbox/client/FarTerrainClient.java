package com.yumo233.worldbox.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.ShaderInstance;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 客户端这边的远景网格总管：
 * <ol>
 *   <li>把服务端发来的高度图<b>解包 + 建几何</b>（放在后台线程，别卡主线程）；</li>
 *   <li>在主线程/渲染线程把几何<b>传上显卡</b>；</li>
 *   <li>按 LOD 决定细层格宽，格宽或细层窗口大改时整盘重建；</li>
 *   <li>每帧把整盘画满——<b>不按视距剔除、也不按区块剔除</b>（§2.3 / §3.10），
 *       与真方块交界处的毛边交给显卡按距离啃（{@code far_voxel} 着色器）。</li>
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

    /** 后台线程建好的几何，等主线程上传。 */
    private static final AtomicReference<FarTerrainMap> PENDING = new AtomicReference<>();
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
    /** Item 428：光影下单独用的海面环几何——水面恰好压在 seaLevel（原版水体顶面），好和真水方块同高。 */
    private static MeshUploader.MeshHandle irisOceanHandle;
    /** 光影下「画了远景海面 LOD」这条日志只打一次。 */
    private static long irisDrawLogAt;

    /** 建网格的请求序号，避免旧请求覆盖新结果。 */
    private static volatile int buildRequest;
    /** LOD 滞回跟踪器。 */
    private static final VoxelLod.Hysteresis LOD = new VoxelLod.Hysteresis();
    /**
     * 最后一次<b>发出去的请求</b>要的细层窗口原点（格宽 + X + Z），三者都相同才算「不漂」。
     *
     * <p>漂移判据必须比这里，不能比 {@link #ready}：{@link #requestBuild} 每发一次就自增
     * {@link #buildRequest} 作废上一次后台任务，若拿「已上传的窗口」当基线，后台永远建不完、
     * 基线永远不动，于是每帧都判漂移、每帧重发（实测 1 秒 110+ 次）。
     */
    private static volatile int requestedLod = -1;
    private static volatile int requestedX0 = Integer.MIN_VALUE;
    private static volatile int requestedZ0 = Integer.MIN_VALUE;
    /** 最后一次重建请求发起时的调色板代数：对不上说明资源包换了色，顶点色烘在缓冲里得整盘重烘。 */
    private static volatile int requestedPaletteGeneration = -1;
    /**
     * 建到一半调色板换代被丢弃的那次请求参数，等主线程按当前世代重排一次（首块网格时 ready 还是 null，updateLod 会早退）。
     *
     * <p>带着发起时的 {@code mapStamp}：补排前要核对它还是不是最新那张高度图。
     * <b>反证</b>：不做核对时，被拒的旧请求（图 A）排进这里，若期间新高度图 B 已到并换了
     * {@link #heightmap}、发了新构建，主线程的补排会把 B 的请求作废、把旧图 A 的网格请回来——
     * 画面退回上一张地形甚至一直卡在旧图。核过 stamp 后旧补排直接丢弃，B 的构建不受影响。</p>
     */
    private static volatile PaletteRetry pendingPaletteRetry;

    private record PaletteRetry(SandboxHeightmap map, long mapStamp, int lod, double cameraX, double cameraZ, long decodeNanos) {}

    /** 上一次剔除时的相机区块，没动就不用重算。 */
    private static int lastCameraChunkX = Integer.MIN_VALUE;
    private static int lastCameraChunkZ = Integer.MIN_VALUE;
    /** 上一帧相机水平位置（WORKER 线程建初始网格时要用，避免从中心开始建错窗口）。 */
    private static volatile double lastCameraX = Double.NaN;
    private static volatile double lastCameraZ = Double.NaN;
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
        WORKER.execute(() -> {
            try {
                long decodeStart = System.nanoTime();
                SandboxHeightmap map = SandboxHeightmap.decode(compressed);
                long decodeNanos = System.nanoTime() - decodeStart;
                heightmap = map;
                heightmapStamp++;
                // 初始网格按当前视角状态给的格宽建（以前固定 MAX_LOD=8，现在只有 V=1 / V=4 两档）
                int lod = ViewState.get().terrainGridWidth();
                LOD.reset(lod);
                double cx = Double.isNaN(lastCameraX) ? map.size() * 0.5 : lastCameraX;
                double cz = Double.isNaN(lastCameraZ) ? map.size() * 0.5 : lastCameraZ;
                requestBuild(map, lod, cx, cz, decodeNanos);
            } catch (RuntimeException e) {
                LOGGER.error("[worldbox] 远景网格建失败", e);
            }
        });
    }

    /** 在 WORKER 线程上按给定 LOD 重建，结果丢进 PENDING。 */
    private static void requestBuild(SandboxHeightmap map, int lod, double cameraX, double cameraZ, long decodeNanos) {
        int request = ++buildRequest;
        // 先记下这次请求要的窗口，windowDrifted 以此为准（见 requestedLod 的注释）。
        int span = VoxelLod.fineSpan(lod, map.size());
        requestedLod = lod;
        requestedX0 = span >= map.size() ? 0 : VoxelSurface.windowOrigin(map.size(), span, cameraX);
        requestedZ0 = span >= map.size() ? 0 : VoxelSurface.windowOrigin(map.size(), span, cameraZ);
        int paletteGeneration = VoxelFarColors.generation();
        requestedPaletteGeneration = paletteGeneration;
        long mapStamp = heightmapStamp;
        WORKER.execute(() -> {
            if (request != buildRequest) {
                return;
            }
            try {
                FarTerrainMap built = FarTerrainMap.build(map, lod, cameraX, cameraZ);
                if (request != buildRequest) {
                    return;
                }
                if (paletteGeneration != VoxelFarColors.generation()) {
                    // 建到一半调色板换了一代：这盘颜色半旧半新，整盘作废，把这次请求交给主线程按新世代重排一次。
                    // 首块网格时 ready 还是 null，updateLod 会在 ready==null 处早退，不能指望它来重提；
                    // 重排只针对被拒的这一次，不会每帧重提。
                    pendingPaletteRetry = new PaletteRetry(map, mapStamp, lod, cameraX, cameraZ, decodeNanos);
                    return;
                }
                LOGGER.info("[worldbox] 远景网格建好：{}×{}，V={}，区域 {} 块，四边形 {}（平顶 {} / 侧壁 {} / 水面 {}），"
                                + "顶点 {}，解包 {} ms，建网格 {} ms",
                        map.size(), map.size(), built.lod(), built.regionCount(),
                        built.quadCount(), built.topQuads(), built.wallQuads(), built.waterQuads(),
                        built.vertexCount(), decodeNanos / 1_000_000L, built.buildNanos() / 1_000_000L);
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
                PENDING.set(built);
            } catch (RuntimeException e) {
                LOGGER.error("[worldbox] 远景网格重建失败（V={}）", lod, e);
            }
        });
    }

    private static long estimateBytes(FarTerrainMap built) {
        return built.estimatedBytes();
    }

    /** 每帧渲染前调：收新图、上传待上传的几何、按 LOD 决定要不要重建、按区块更新剔除。 */
    public static void frame(Minecraft minecraft) {
        // 远景基色 = 方块贴图平均色 × tint：先把活动调色板备好再去建网格（只在脏时真算）。
        BlockAverageColors.ensure();
        byte[] freshlyReceived = FarTerrainInbox.poll();
        if (freshlyReceived != null) {
            acceptCompressedHeightmap(freshlyReceived);
        }
        FarTerrainMap toUpload = PENDING.getAndSet(null);
        if (toUpload != null) {
            upload(toUpload);
        }
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            if (ready != null) {
                release();
                LOGGER.info("[worldbox] 不在沙盘里，远景网格已释放");
            }
            return;
        }
        // 被调色板换代作废的那次构建：主线程按当前世代补排一次（requestBuild 只从主线程调）。
        // 只补它还代表最新高度图的那次；期间已换新图的请求由新图自己的构建负责，补排旧图会把新请求顶掉。
        PaletteRetry retry = pendingPaletteRetry;
        if (retry != null) {
            pendingPaletteRetry = null;
            if (retry.mapStamp() == heightmapStamp && retry.map() == heightmap) {
                requestBuild(retry.map(), retry.lod(), retry.cameraX(), retry.cameraZ(), retry.decodeNanos());
            } else {
                LOGGER.info("[worldbox] 远景补排作废：高度图已换新（stamp {} → {}），以新图的构建为准",
                        retry.mapStamp(), heightmapStamp);
            }
        }
        updateLod(minecraft);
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
        lastCameraX = pos.x;
        lastCameraZ = pos.z;
        // 格宽不再自己算：近景 V=1 / 俯瞰 V=4，由视角状态机的同一个 progress 给
        ViewState view = ViewState.get();
        int target = view.terrainGridWidth();
        FarDebugStats.cameraY = (float) pos.y;
        FarDebugStats.targetLod = target;

        boolean lodChanged = LOD.update(target);
        int lod = LOD.current();
        // 注意：窗口漂移重建时**不能** reset 滞回计数器，否则目标格宽永远攒不满 10 帧。
        boolean drifted = windowDrifted(map.size(), lod, pos.x, pos.z);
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
        // Item 428：光影启用时只放行海面 LOD 环（地形 LOD 继续不画），先看 Iris 的
        // MixinShaderInstance 会不会把我们自己的 far_voxel 程序整层遮掉。
        // Item 440 第一步：光影启用时，除海面环外，再用光影包的 TERRAIN_SOLID 程序把一小块
        // 远景地形按 IrisVertexFormats.TERRAIN 提交、写进 Iris gbuffer，验证「真渲染」机制。
        Matrix4f wide = wideProjection(event.getProjectionMatrix());
        drawMeshesWith(modelView, wide, true, !IrisCompat.active());
        if (IrisCompat.active()) {
            IrisLodCompat.drawTerrainLod(map, modelView, wide);
            // Item 522：远景水改用光影包的 gbuffers_water 程序提交 —— 自绘 LOD 与原版水
            // 同一套水程序、同一水面高度，波浪按世界坐标算所以接缝连续，不会被切碎。
            IrisLodCompat.drawWaterLod(map, modelView, wide);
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
        drawMeshesWith(modelView, wideProjection(projection), true, true, waterPadX, waterPadY);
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
        drawMeshesWith(modelView, projection, false, true, 0.0F, 0.0F);
    }

    /** 只画海面「回」字环（世界锁死画布时它留在主画面里）。 */
    public static void drawOceanOnly(Matrix4f modelView, Matrix4f projection) {
        drawMeshesWith(modelView, wideProjection(projection), true, false, 0.0F, 0.0F);
    }

    /** 画世界域边缘的水幕瀑布（只在 ViewFx 开关打开时由 SandboxPixelRenderer 调）。 */
    public static void drawWaterfall(Matrix4f modelView, Matrix4f projection) {
        Matrix4f wide = wideProjection(projection);
        WaterfallRenderer.draw(modelView, wide);
        // Item 426：粒子层画在水幕后面（同套 draw 规矩：主帧缓冲、合成后叠加、深度写关）。
        WaterfallParticlesRenderer.draw(modelView, wide);
    }

    private static void drawMeshesWith(Matrix4f modelView, Matrix4f wide, boolean withOcean, boolean withTerrain) {
        drawMeshesWith(modelView, wide, withOcean, withTerrain, 0.0F, 0.0F);
    }

    private static void drawMeshesWith(Matrix4f modelView, Matrix4f wide, boolean withOcean, boolean withTerrain,
                                    float waterPadX, float waterPadY) {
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

        float oldFogStart = RenderSystem.getShaderFogStart();
        float oldFogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(FOG_OFF);
        RenderSystem.setShaderFogEnd(FOG_OFF + 1.0f);
        FarDebugStats.fogStartDuringDraw = RenderSystem.getShaderFogStart();
        FarDebugStats.fogEndDuringDraw = RenderSystem.getShaderFogEnd();

        long start = System.nanoTime();
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        // 全局投影也换成远景投影（与传给 drawWithShader 的一致）：有任何没显式传矩阵的绘制
        // （比如调试线框）也不会被 512 格的老远裁剪面切掉。画完恢复。
        Matrix4f previousProjection = RenderSystem.getProjectionMatrix();
        RenderSystem.setProjectionMatrix(wide, VertexSorting.DISTANCE_TO_ORIGIN);
        try {
            ShaderInstance shader = FarVoxelShaders.shader();
            if (shader == null) {
                shader = RenderSystem.getShader();
            } else {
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
            MeshUploader.MeshHandle oceanToDraw = IrisCompat.active() ? irisOceanHandle : oceanHandle;
            // Item 522：城市倒影 RT。把镜像地形渲进 RT（含城市），水面按屏幕 UV 采样。
            if (withOcean && ViewFx.lodWater()) {
                WaterReflection.render(modelView, wide, handles, solidHandle, shader, UPLOADER, (float) seaLevel());
            }
            if (withOcean && oceanToDraw != null) {
                if (ViewFx.lodWater()) {
                    // 水面块按屏幕 UV 采倒影 RT：ReflectionTex 是着色器第 0 号采样器，直接把纹理挂上去。
                    shader.setSampler("ReflectionTex", WaterReflection.textureId());
                }
                if (IrisCompat.active() && irisDrawLogAt == 0L) {
                    irisDrawLogAt = System.nanoTime();
                    LOGGER.info("[worldbox] 光影下画远景海面 LOD：面数={} 水面 y={} 原版水体顶面 y={} 高度差={}",
                            oceanToDraw.quadCount(), OceanPlane.height(SandboxParams.SEA_LEVEL, 0.0f),
                            (float) SandboxParams.SEA_LEVEL,
                            Math.abs(OceanPlane.height(SandboxParams.SEA_LEVEL, 0.0f) - SandboxParams.SEA_LEVEL));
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
                    UPLOADER.draw(solidHandle, modelView, wide, shader);
                }
            }
        } finally {
            renderType.clearRenderState();
            RenderSystem.setProjectionMatrix(previousProjection, VertexSorting.DISTANCE_TO_ORIGIN);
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
        // 接缝开关跟 progress 走：近景 0.6R / 下压 0.15 → 俯瞰推到极大负值 / 下压 0
        shader.safeGetUniform("CameraXZ").set((float) cameraPos.x, (float) cameraPos.z);
        shader.safeGetUniform("SeamStart").set(view.seamStart(radius));
        shader.safeGetUniform("SeamSpan").set(SeamMask.fadeEnd(radius) - SeamMask.fadeStart(radius));
        shader.safeGetUniform("SinkDepth").set(view.sinkDepth());
        float far = farPlane(ready == null ? 1024 : ready.size());
        // 盘外海环：环带本身现在无条件铺原版海水（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」），
        // 所以近景（3D、真方块可见）渲染距离之内要把 LOD 自绘海面挖掉，让原版水方块露出来；
        // 光影开启时同样挖（行为不变）。俯瞰/世界锁死沙盘档（shouldHideRealBlocks()=true）
        // 不挖，LOD 海画出来——远景/沙盘层才用自绘水面。
        boolean nearView = !view.shouldHideRealBlocks();
        if (IrisCompat.active() || nearView) {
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
        // Item 705：盘内湖的 LOD 水格在近景段（真方块可见）要让位给原版水方块——棋盘内
        // 一律有原版 minecraft:water，渲染距离之内整块挖掉、按屏幕抖动淡入，往外才露出
        // LOD 自绘水。俯瞰/世界锁死沙盘档（shouldHideRealBlocks()=true，真方块已藏尽）
        // 不挖，LOD 水照画——water-fx 门禁的中远段读数不受影响。
        shader.safeGetUniform("LakeCarveStart").set(nearView ? radius * 0.90f : 0.0f);
        shader.safeGetUniform("LakeCarveEnd").set(nearView ? radius * 1.25f : 0.0f);
        // Item 384 Phase A：视差 / 水体着色开关与参数（默认全关，旧场景零回归）。
        shader.safeGetUniform("ViewParallax").set(view.progress() > 0.5f ? (float) ViewFx.parallax() : 0.0f);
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
        // Item 522：LOD 水材质总开关 / 城市倒影强度 / 倒影 RT 尺寸（着色器按屏幕 UV 采样）。
        shader.safeGetUniform("LodWater").set(ViewFx.lodWater() ? 1.0f : 0.0f);
        shader.safeGetUniform("ReflectionStrength").set((float) ViewFx.reflectionStrength());
        RenderTarget mainRt = minecraft.getMainRenderTarget();
        if (mainRt != null) {
            shader.safeGetUniform("ScreenSize").set((float) mainRt.width, (float) mainRt.height);
        }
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
        release();
        heightmap = null;
        heightmapStamp = 0L;
        PENDING.set(null);
        buildRequest++;
        LOD.reset(VoxelLod.MIN_LOD);
        requestedLod = -1;
        requestedX0 = Integer.MIN_VALUE;
        requestedZ0 = Integer.MIN_VALUE;
        requestedPaletteGeneration = -1;
        pendingPaletteRetry = null;
        lastCameraChunkX = Integer.MIN_VALUE;
        lastCameraChunkZ = Integer.MIN_VALUE;
        FarDebugStats.lod = -1;
        WaterfallRenderer.release();
        WaterfallParticlesRenderer.release();
        FarDebugStats.hasMesh = false;
        FarDebugStats.rebuildCount = 0;
    }

    private static void upload(FarTerrainMap map) {
        release();
        long start = System.nanoTime();
        MeshUploader.MeshHandle[] handles = new MeshUploader.MeshHandle[map.regionCount()];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = UPLOADER.upload(map.region(i));
        }
        MeshUploader.MeshHandle solid = UPLOADER.upload(map.solid());
        MeshUploader.MeshHandle ocean = UPLOADER.upload(map.ocean());
        // 光影下海面 LOD 用「与 seaLevel 齐平」的那份几何（非光影仍用原来自绘海面，一点不变）。
        MeshUploader.MeshHandle irisOcean = UPLOADER.upload(
                OceanPlane.build(SandboxParams.SEA_LEVEL, map.size(), 0.0f));
        regionHandles = handles;
        solidHandle = solid;
        oceanHandle = ocean;
        irisOceanHandle = irisOcean;
        ready = map;
        refreshRenderedSurface(map);
        lastCameraChunkX = Integer.MIN_VALUE;
        lastCameraChunkZ = Integer.MIN_VALUE;
        FarDebugStats.hasMesh = true;
        LOGGER.info("[worldbox] 远景网格上显卡：{} 块区域 + 岩壁 + 海面，共 {} 四边形 / {} 顶点，上传 {} ms",
                handles.length, map.quadCount(), map.vertexCount(), (System.nanoTime() - start) / 1_000_000L);
        WaterfallRenderer.upload(seaLevel(), map.size());
        WaterfallParticlesRenderer.upload(seaLevel(), map.size());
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

    /**
     * 把「已上显卡网格」的采样面准备好，给贴地的东西用。
     *
     * <p>窗口 / LOD 与网格一模一样，不按当前相机重算。同一套参数重复上传时直接复用，
     * 免得每重建一次就重算 128×128 个粗格高度。</p>
     */
    private static void refreshRenderedSurface(FarTerrainMap map) {
        SandboxHeightmap source = heightmap;
        if (source == null) {
            renderedSurface = null;
            return;
        }
        VoxelSurface current = renderedSurface;
        if (current != null
                && current.size() == source.size()
                && current.lod() == map.lod()
                && current.fineX0() == map.fineX0()
                && current.fineZ0() == map.fineZ0()
                && current.fineSpan() == map.fineSpan()) {
            return;
        }
        renderedSurface = VoxelSurface.of(source, map.lod(), map.fineX0(), map.fineZ0(), map.fineSpan());
    }

    /** 最后一条剔除记录用了多少毫秒（远景层已不做剔除，恒为 -1；留着给老调用方）。 */
    public static long lastIndexRefreshMillis() {
        return lastIndexRefreshMillis;
    }

    /** 当前是否已经有网格画在屏幕上（调试用）。 */
    public static boolean hasMesh() {
        return ready != null;
    }
}
