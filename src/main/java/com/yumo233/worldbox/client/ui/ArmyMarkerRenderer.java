package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 军队旗帜（M4 的第三样画面）。
 *
 * <p>每支在外军队插一根 6 格旗杆，杆顶挂 3×2 格的王国色旗，脚下画一个半径 4 格的地面圆圈。
 * 旗面永远面向相机（billboard）：用相机的左右/上下基向量现搭四边形，不做朝向矩阵。</p>
 *
 * <p>位置不是直接读服务端坐标，而是 {@link SimClientState#armyX(int)} / {@link SimClientState#armyZ(int)}
 * 在两份快照之间按时间线性插值 —— 服务端 500ms 才推一次快照，不插值的话行军旗帜就是一跳一跳的。</p>
 *
 * <p>几何每帧重建（相机一转 billboard 就得重算），用 {@link VanillaMeshUploader} 走显式的
 * modelView / projection 矩阵绘制 —— 跟远景网格同一条路，不依赖 RenderSystem 里残留的矩阵状态。</p>
 *
 * <p>最多画最近的 {@link #MAX_ARMIES} 支；{@code /worldbox ui armies off} 关掉。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ArmyMarkerRenderer {

    /** 同屏最多画多少支军队。 */
    public static final int MAX_ARMIES = 64;
    private static final float POLE_HEIGHT = 6.0F;
    private static final float POLE_HALF_WIDTH = 0.06F;
    private static final float FLAG_WIDTH = 3.0F;
    private static final float FLAG_HEIGHT = 2.0F;
    private static final float RING_RADIUS = 4.0F;
    private static final float RING_WIDTH = 0.4F;
    private static final int RING_SEGMENTS = 24;

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    private ArmyMarkerRenderer() {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.armiesOn() || snapshot.armies().isEmpty()) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        List<SimSnapshot.ArmyInfo> armies = new ArrayList<>(snapshot.armies());
        armies.sort(Comparator.comparingDouble(army -> distanceSquared(army, cameraPos)));
        if (armies.size() > MAX_ARMIES) {
            armies = armies.subList(0, MAX_ARMIES);
        }

        Vector3f left = camera.getLeftVector();
        Vector3f up = camera.getUpVector();
        Vector3f right = new Vector3f(-left.x(), -left.y(), -left.z());

        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);

        GeometryBuilder builder = new GeometryBuilder();
        for (SimSnapshot.ArmyInfo army : armies) {
            appendMarker(builder, snapshot, army, right, up);
        }
        FarGeometry geometry = builder.build();
        if (geometry.quadCount() == 0) {
            return;
        }

        MeshUploader.MeshHandle handle = UPLOADER.upload(geometry, false);
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            UPLOADER.draw(handle, modelView, event.getProjectionMatrix(), RenderSystem.getShader());
        } finally {
            UPLOADER.close(handle);
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    private static void appendMarker(GeometryBuilder builder, SimSnapshot snapshot, SimSnapshot.ArmyInfo army,
            Vector3f right, Vector3f up) {
        double x = SimClientState.armyX(army.id());
        double z = SimClientState.armyZ(army.id());
        int groundY = FarTerrainClient.surfaceYAt((int) Math.floor(x), (int) Math.floor(z));
        if (groundY < 0) {
            groundY = TerritoryClaim.FALLBACK_Y;
        }
        float baseY = groundY + 0.05F;
        float topY = baseY + POLE_HEIGHT;

        int argb = snapshot.polityColor(army.polityId());
        int flagColor = TerritoryClaim.packColor(argb, 255);
        int ringColor = TerritoryClaim.packColor(argb, 140);
        int poleColor = TerritoryClaim.packColor(0xFF202020, 255);

        // ---- 旗杆：一根始终面向相机的竖直细长四边形 ----
        float dx = right.x() * POLE_HALF_WIDTH;
        float dy = right.y() * POLE_HALF_WIDTH;
        float dz = right.z() * POLE_HALF_WIDTH;
        int poleA = builder.vertex((float) x - dx, baseY, (float) z - dz, poleColor);
        int poleB = builder.vertex((float) x + dx, baseY, (float) z + dz, poleColor);
        int poleC = builder.vertex((float) x + dx, topY, (float) z + dz, poleColor);
        int poleD = builder.vertex((float) x - dx, topY, (float) z - dz, poleColor);
        builder.quad(poleA, poleB, poleC, poleD);

        // ---- 旗面：3 宽 × 2 高，贴在杆顶右侧，用相机的右/上基向量搭 billboard ----
        float flagBottom = topY - FLAG_HEIGHT;
        float rx = right.x() * FLAG_WIDTH;
        float ry = right.y() * FLAG_WIDTH;
        float rz = right.z() * FLAG_WIDTH;
        float ux = up.x() * FLAG_HEIGHT;
        float uy = up.y() * FLAG_HEIGHT;
        float uz = up.z() * FLAG_HEIGHT;
        int flagA = builder.vertex((float) x, flagBottom, (float) z, flagColor);
        int flagB = builder.vertex((float) x + rx, flagBottom + ry, (float) z + rz, flagColor);
        int flagC = builder.vertex((float) x + rx + ux, flagBottom + ry + uy, (float) z + rz + uz, flagColor);
        int flagD = builder.vertex((float) x + ux, flagBottom + uy, (float) z + uz, flagColor);
        builder.quad(flagA, flagB, flagC, flagD);

        // ---- 地面圆圈：内外两圈之间连成一圈窄带 ----
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double angle0 = 2.0 * Math.PI * i / RING_SEGMENTS;
            double angle1 = 2.0 * Math.PI * (i + 1) / RING_SEGMENTS;
            float inner0x = (float) (x + Math.cos(angle0) * (RING_RADIUS - RING_WIDTH));
            float inner0z = (float) (z + Math.sin(angle0) * (RING_RADIUS - RING_WIDTH));
            float outer0x = (float) (x + Math.cos(angle0) * RING_RADIUS);
            float outer0z = (float) (z + Math.sin(angle0) * RING_RADIUS);
            float inner1x = (float) (x + Math.cos(angle1) * (RING_RADIUS - RING_WIDTH));
            float inner1z = (float) (z + Math.sin(angle1) * (RING_RADIUS - RING_WIDTH));
            float outer1x = (float) (x + Math.cos(angle1) * RING_RADIUS);
            float outer1z = (float) (z + Math.sin(angle1) * RING_RADIUS);
            float y = baseY + 0.02F;
            int a = builder.vertex(inner0x, y, inner0z, ringColor);
            int b = builder.vertex(outer0x, y, outer0z, ringColor);
            int c = builder.vertex(outer1x, y, outer1z, ringColor);
            int d = builder.vertex(inner1x, y, inner1z, ringColor);
            builder.quad(a, b, c, d);
        }
    }

    private static double distanceSquared(SimSnapshot.ArmyInfo army, Vec3 cameraPos) {
        double dx = army.x() - cameraPos.x;
        double dz = army.z() - cameraPos.z;
        return dx * dx + dz * dz;
    }

    /** 极简可扩容几何缓冲：顶点位置 + 颜色 + 四边形下标。 */
    private static final class GeometryBuilder {
        private float[] positions = new float[3 * 256];
        private int[] colors = new int[256];
        private int[] quads = new int[4 * 128];
        private int vertexCount;
        private int quadCount;

        int vertex(float x, float y, float z, int color) {
            if (vertexCount >= colors.length) {
                float[] newPositions = new float[positions.length * 2];
                System.arraycopy(positions, 0, newPositions, 0, positions.length);
                positions = newPositions;
                int[] newColors = new int[colors.length * 2];
                System.arraycopy(colors, 0, newColors, 0, colors.length);
                colors = newColors;
            }
            int index = vertexCount++;
            positions[index * 3] = x;
            positions[index * 3 + 1] = y;
            positions[index * 3 + 2] = z;
            colors[index] = color;
            return index;
        }

        void quad(int a, int b, int c, int d) {
            if (quadCount >= quads.length / 4) {
                int[] newQuads = new int[quads.length * 2];
                System.arraycopy(quads, 0, newQuads, 0, quads.length);
                quads = newQuads;
            }
            int offset = quadCount++ * 4;
            quads[offset] = a;
            quads[offset + 1] = b;
            quads[offset + 2] = c;
            quads[offset + 3] = d;
        }

        FarGeometry build() {
            float[] outPositions = new float[vertexCount * 3];
            System.arraycopy(positions, 0, outPositions, 0, outPositions.length);
            int[] outColors = new int[vertexCount];
            System.arraycopy(colors, 0, outColors, 0, vertexCount);
            int[] outQuads = new int[quadCount * 4];
            System.arraycopy(quads, 0, outQuads, 0, outQuads.length);
            return new FarGeometry(outPositions, outColors, outQuads);
        }
    }
}