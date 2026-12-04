package com.yumo233.worldbox.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.slf4j.Logger;

import com.yumo233.worldbox.far.FarTerrainInbox;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.FarRegionMesh;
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
 *   <li>每帧按<b>区块粒度</b>更新剔除标记（已加载区块盖住的地方不画），<b>不重建几何</b>。</li>
 * </ol>
 *
 * <p>坐标全是世界坐标（棋盘左下角在 x=0, z=0），渲染时整体平移 -相机位置。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class FarTerrainClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final MeshUploader UPLOADER = new VanillaMeshUploader();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-far-mesh");
        thread.setDaemon(true);
        return thread;
    });

    /** 后台线程建好的几何，等主线程上传。 */
    private static final AtomicReference<FarTerrainMap> PENDING = new AtomicReference<>();
    /** 已经在显卡上的几何（null = 没网格）。 */
    private static volatile FarTerrainMap ready;
    /** 最近一次收到的原始高度图（M4 贴地圆盘 / 名牌要按地表取高度）。 */
    private static volatile SandboxHeightmap heightmap;
    /** 高度图换过几次（M4 用它判断贴地圆盘要不要重建）。 */
    private static volatile long heightmapStamp;
    private static MeshUploader.MeshHandle[] regionHandles;
    private static MeshUploader.MeshHandle solidHandle;
    private static MeshUploader.MeshHandle voidHandle;

    /** 上一次剔除时的相机区块，没动就不用重算。 */
    private static int lastCameraChunkX = Integer.MIN_VALUE;
    private static int lastCameraChunkZ = Integer.MIN_VALUE;
    private static int lastRadius = -1;
    private static long lastIndexRefreshMillis = -1L;

    private FarTerrainClient() {}

    /** 服务端发来一整张（已拼好的）压缩高度图。 */
    public static void acceptCompressedHeightmap(byte[] compressed) {
        if (compressed == null || compressed.length == 0) {
            return;
        }
        long receivedAt = System.nanoTime();
        WORKER.execute(() -> {
            try {
                long decodeStart = System.nanoTime();
                SandboxHeightmap map = SandboxHeightmap.decode(compressed);
                long decodeNanos = System.nanoTime() - decodeStart;
                FarTerrainMap built = FarTerrainMap.build(map);
                heightmap = map;
                heightmapStamp++;
                LOGGER.info("[worldbox] 远景网格建好：{}×{}，区域 {} 块，四边形 {}，顶点 {}，解包 {} ms，建网格 {} ms",
                        map.size(), map.size(), built.regionCount(), built.quadCount(), built.vertexCount(),
                        decodeNanos / 1_000_000L, built.buildNanos() / 1_000_000L);
                PENDING.set(built);
            } catch (RuntimeException e) {
                LOGGER.error("[worldbox] 远景网格建失败", e);
            }
        });
    }

    /** 每帧渲染前调：收新图、上传待上传的几何、按区块更新剔除。 */
    public static void frame(Minecraft minecraft) {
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
        updateCulling(minecraft);
    }

    /** 画远景网格：调用前必须已经 setupRenderState（见 {@link #render}）。 */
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
        drawMeshes(modelView, event.getProjectionMatrix());
    }

    /**
     * 用给定的视图/投影矩阵把远景网格画进<b>当前绑定的帧缓冲</b>。
     *
     * <p>拆出来是为了让像素风那条路（{@code SandboxPixelRenderer}）能先把远景画进低分辨率的
     * 离屏缓冲再放大：它自己算好矩阵、自己换帧缓冲，其余（几何、剔除、绘制状态）完全不变。</p>
     */
    public static void drawMeshes(Matrix4f modelView, Matrix4f projection) {
        MeshUploader.MeshHandle[] handles = regionHandles;
        if (handles == null) {
            return;
        }

        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            ShaderInstance shader = RenderSystem.getShader();
            for (MeshUploader.MeshHandle handle : handles) {
                if (handle != null) {
                    UPLOADER.draw(handle, modelView, projection, shader);
                }
            }
            if (solidHandle != null) {
                UPLOADER.draw(solidHandle, modelView, projection, shader);
            }
            if (voidHandle != null) {
                UPLOADER.draw(voidHandle, modelView, projection, shader);
            }
        } finally {
            renderType.clearRenderState();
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
        lastCameraChunkX = Integer.MIN_VALUE;
        lastCameraChunkZ = Integer.MIN_VALUE;
        lastRadius = -1;
    }

    private static void upload(FarTerrainMap map) {
        release();
        long start = System.nanoTime();
        MeshUploader.MeshHandle[] handles = new MeshUploader.MeshHandle[map.regionCount()];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = UPLOADER.upload(map.region(i));
        }
        MeshUploader.MeshHandle solid = UPLOADER.upload(map.solid());
        MeshUploader.MeshHandle voidPlane = UPLOADER.upload(map.voidPlane());
        regionHandles = handles;
        solidHandle = solid;
        voidHandle = voidPlane;
        ready = map;
        lastCameraChunkX = Integer.MIN_VALUE;
        lastCameraChunkZ = Integer.MIN_VALUE;
        lastRadius = -1;
        LOGGER.info("[worldbox] 远景网格上显卡：{} 块区域 + 侧壁 + 虚空，共 {} 四边形 / {} 顶点，上传 {} ms",
                handles.length, map.quadCount(), map.vertexCount(), (System.nanoTime() - start) / 1_000_000L);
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
        if (voidHandle != null) {
            UPLOADER.close(voidHandle);
        }
        regionHandles = null;
        solidHandle = null;
        voidHandle = null;
        ready = null;
    }

    /**
     * 按区块更新剔除标记：网格一次性建好，这里只换索引，<b>不重建几何</b>（G16）。
     *
     * <p>相机区块和渲染距离都没变就整个跳过 —— 大多数帧什么也不做。</p>
     */
    private static void updateCulling(Minecraft minecraft) {
        FarTerrainMap map = ready;
        MeshUploader.MeshHandle[] handles = regionHandles;
        ClientLevel level = minecraft.level;
        if (map == null || handles == null || level == null) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 cameraPos = camera.getPosition();
        int cameraChunkX = Mth.floor(cameraPos.x) >> 4;
        int cameraChunkZ = Mth.floor(cameraPos.z) >> 4;
        int radius = Math.max(2, minecraft.options.getEffectiveRenderDistance());
        if (cameraChunkX == lastCameraChunkX && cameraChunkZ == lastCameraChunkZ && radius == lastRadius) {
            return;
        }
        lastCameraChunkX = cameraChunkX;
        lastCameraChunkZ = cameraChunkZ;
        lastRadius = radius;

        int chunksPerSide = (map.size() + 15) / 16;
        long start = System.nanoTime();
        int[] dirty = map.updateVisibility(chunkId -> {
            int chunkX = chunkId % chunksPerSide;
            int chunkZ = chunkId / chunksPerSide;
            // 渲染距离外的区块一定没加载，远景网格必须画；距离内已加载的区块由真方块负责，网格让位。
            // （这里以前写反了：距离外返回 false 导致远处没网格，距离内 hasChunk 返回 true 导致
            //   网格盖住脚下真方块。语义按 FarRegionMesh 类注释「真方块盖住的地方网格不再画」修正。）
            if (Math.abs(chunkX - cameraChunkX) > radius || Math.abs(chunkZ - cameraChunkZ) > radius) {
                return true;
            }
            return !level.getChunkSource().hasChunk(chunkX, chunkZ);
        });
        for (int regionIndex : dirty) {
            FarRegionMesh region = map.region(regionIndex);
            MeshUploader.MeshHandle handle = handles[regionIndex];
            if (handle != null) {
                UPLOADER.updateIndices(handle, region.buildIndices());
            }
        }
        long millis = (System.nanoTime() - start) / 1_000_000L;
        lastIndexRefreshMillis = millis;
        if (dirty.length > 0) {
            LOGGER.info("[worldbox] 远景网格剔除更新：{} 块区域换了索引，{} ms（网格构建次数 {}）",
                    dirty.length, millis, FarTerrainMap.buildCount());
        }
    }

    /** 上一次剔除刷新用了多少毫秒。 */
    public static long lastIndexRefreshMillis() {
        return lastIndexRefreshMillis;
    }

    /** 当前是否已经有网格画在屏幕上（调试用）。 */
    public static boolean hasMesh() {
        return ready != null;
    }
}
