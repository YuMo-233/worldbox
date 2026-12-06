package com.yumo233.worldbox.client.ui;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 城市 / 军队的世界空间立体名牌（工单 §3）。
 *
 * <p>牌子是挂在相机 right/up 基向量上的四边形：不管相机怎么转，牌面永远平行屏幕，
 * 所以「透视段真 billboard」和「正交段屏幕对齐」在几何上是同一件事，区别只在
 * {@link NameplateLayout#worldPerPixel} 封不封顶、以及剔除规则（工单 §3.3 / §3.2）。</p>
 *
 * <p>一次绘制分三层：① 底色与描边走纯色四边形（自建 {@code POSITION_COLOR} 渲染类型，只写颜色
 * 不写深度）；② 头像和图标走贴图四边形（自建 {@code POSITION_COLOR_TEX_LIGHTMAP} 渲染类型，纹理
 * 状态 blur=false、mipmap=false，即最近邻）；③ 文字走原版点阵字体，{@code Font#drawInBatch}，
 * 用的也是最近邻的 {@code RenderType.text}，放大后是硬边像素，不糊。</p>
 *
 * <p>选中的那块单独一趟：关深度测试画在最上层，穿透地形（工单 §3.6）。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class NameplateRenderer {

    private static final int KIND_CITY = 1;
    private static final int KIND_ARMY = 2;

    /** 牌面尺寸（像素）。所有城一个尺寸，不分大小城（工单 §3.4）。 */
    private static final float PLATE_W = NameplateLayout.PLATE_WIDTH_PIXELS;
    private static final float PLATE_H = NameplateLayout.PLATE_HEIGHT_PIXELS;

    /**
     * 军队牌的胶囊外轮廓（像素，item 113）。<b>只影响底色那一层的轮廓</b>：
     * 版面坐标（头像 / 图标 / 文字 / 选中框的内缩量）还是按 {@link #PLATE_W}×{@link #PLATE_H} 摆，
     * 所以字号、图标位置、重叠避让的判据全都不动，胶囊只是把牌的底色换成两端半圆。
     */
    private static final float ARMY_PLATE_W = NameplateLayout.ARMY_PLATE_WIDTH_PIXELS;
    private static final float ARMY_PLATE_H = NameplateLayout.ARMY_PLATE_HEIGHT_PIXELS;
    /** 胶囊沿 y 切成多薄的横条：0.5 牌面像素一条，弧边最多差 0.13 像素，放大也不出棱。 */
    private static final float CAPSULE_SLICE = 0.5F;
    /** 两端半圆各切几段。 */
    private static final int CAPSULE_ARC_STEPS = 16;

    /** 牌子离地表多高（格）。 */
    private static final double LIFT = 7.0;
    private static final int BG_ALPHA = 191;

    /** 版面（单位：牌面像素，原点在牌面中心，y 轴朝下）。 */
    private static final float AVATAR_SIZE = 18F;
    private static final float AVATAR_X = 4F;
    private static final float AVATAR_Y = 4F;
    private static final float NAME_X = 26F;
    private static final float NAME_Y = 3F;
    /** 城名区从 x=26 到人口图标左边（约 x=106），1.5 倍绘制，按原始字宽折算截断。 */
    private static final int NAME_MAX_WIDTH = 80;
    private static final float POP_ICON = 11F;
    private static final float POP_ICON_X = 106F;
    private static final float POP_ICON_Y = 6F;
    private static final float POP_TEXT_X = 118F;
    private static final float POP_TEXT_Y = 7F;
    private static final float ROW2_ICON = 11F;
    private static final float ROW2_ICON_X = 4F;
    private static final float ROW2_ICON_Y = 25F;
    private static final float ROW2_TEXT_X = 17F;
    private static final float ROW2_TEXT_Y = 26F;
    private static final float ROW2_SCALE = 0.8F;
    private static final float TARGET_ICON_X = 46F;
    private static final float TARGET_TEXT_X = 59F;
    private static final float ALLY_CELL = 11F;
    private static final float ALLY_Y = 25F;
    private static final int MAX_ALLY_CELLS = 5;

    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_TEXT_DIM = 0xFFD8DEE9;

    /** 满亮度：牌面不吃世界光照。 */
    private static final int FULL_BRIGHT = 0x00F000F0;

    private static final ResourceLocation ICON_POPULATION = icon("population");
    private static final ResourceLocation ICON_TROOPS = icon("troops");
    private static final ResourceLocation ICON_TARGET = icon("target");
    private static final ResourceLocation ICON_CROWN = icon("crown");

    private static final Map<TypeKey, RenderType> TYPE_CACHE = new HashMap<>();
    private static final Map<ResourceLocation, int[]> TEXTURE_SIZE = new HashMap<>();
    private static final Map<Integer, Occlusion> OCCLUSION = new HashMap<>();

    private static NameplateLayout.Mode mode = NameplateLayout.Mode.PERSPECTIVE;
    private static double frameWorldPerPixel = 1.0;
    /** 正交段 >0：本帧一个牌面像素该占多少世界格（常数，不随距离变）。 */
    private static double frameOrthoHalfHeight = -1.0;
    /** 与主投影同一份宽高比（帧缓冲宽/高）；非正交帧为 -1。 */
    private static double frameOrthoAspect = -1.0;
    private static int lastDrawn;
    private static int lastOccluded;
    private static int lastAvoidMoved;
    private static int lastAvoidDropped;
    private static int lastPlates;
    private static int lastCandidates;
    private static String lastReason = "还没到渲染阶段";
    private static String lastDetail = "";
    private static long lastFailureNanos;
    private static long lastAnnounceNanos;

    private NameplateRenderer() {}

    private record TypeKey(ResourceLocation texture, boolean seeThrough) {}

    private record Occlusion(long cameraCell, long plateCell, boolean occluded) {}

    /** 一块要画的牌子：世界位置 + 牌面内容。 */
    private record Plate(int kind, int id, int polityId, String name, String race, String playerUuid,
            List<String> allyUuids, int population, int troops, String targetName,
            boolean capital, boolean selected, double x, double y, double z) {}

    /** 头像贴图及其 UV 窗口（原版皮肤/实体贴图的脸都在 (8,8)-(16,16)）。 */
    private record Avatar(ResourceLocation texture, float u0, float v0, float u1, float v1,
            ResourceLocation overlay, float ou0, float ov0, float ou1, float ov1) {}

    private record Job(Plate plate, double distance, Matrix4f origin, double offsetY) {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        try {
            render(event);
        } catch (RuntimeException exception) {
            // 画名牌炸了不许把整局带下去：一秒最多抱怨一次，画面照常
            reportFailure(exception);
        }
    }

    private static void reportFailure(RuntimeException exception) {
        long now = System.nanoTime();
        if (now - lastFailureNanos < 1_000_000_000L) {
            return;
        }
        lastFailureNanos = now;
        WorldBoxMod.LOGGER.warn("worldbox 名牌渲染出错（本秒只报一次）", exception);
    }

    private static void render(RenderLevelStageEvent event) {
        try {
            draw(event);
        } finally {
            announce();
        }
    }

    /** 每 5 秒报一次诊断：为什么一块都没画、画了多少块、被遮挡剔掉多少块。 */
    private static void announce() {
        long now = System.nanoTime();
        if (now - lastAnnounceNanos < 5_000_000_000L) {
            return;
        }
        lastAnnounceNanos = now;
        WorldBoxMod.LOGGER.info(
                "worldbox 名牌诊断: 模式 {}，牌子 {} 块 → 候选 {} 块 → 本帧画 {} 块（遮挡剔除 {} 块）重叠避让：移动 {} 块，丢弃 {} 块{}",
                mode, lastPlates, lastCandidates, lastDrawn, lastOccluded, lastAvoidMoved, lastAvoidDropped,
                lastDrawn > 0 ? "" : "（" + lastReason + "）" + lastDetail);
    }

    private static void reason(String text) {
        lastReason = text;
    }

    private static void draw(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            reason("不在沙盘维度");
            reset();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            reason("还没收到模拟快照");
            reset();
            return;
        }
        if (!snapshot.labels()) {
            reason("名牌开关关着（/worldbox ui labels on）");
            reset();
            return;
        }
        ScreenProjector.Camera projectionCamera = SandboxInputHandler.camera(minecraft);
        if (projectionCamera == null) {
            reason("相机没就绪");
            reset();
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Vector3f look = camera.getLookVector();
        double pitchDegrees = Math.toDegrees(Math.asin(clamp(-look.y(), -1.0, 1.0)));
        mode = NameplateLayout.nextMode(mode, pitchDegrees);
        // 牌面大小按当前帧的投影/分辨率标定：1 个牌面像素 ≈ 1.25 个屏幕像素（距离 32 格处）
        double tanHalfFovY = 1.0 / Math.max(1.0E-4, event.getProjectionMatrix().m11());
        frameWorldPerPixel = NameplateLayout.baseWorldPerPixel(tanHalfFovY, minecraft.getWindow().getHeight());
        // 正交下世界格/像素是常数：不按 distance 放大，否则远处城牌会越远越大（G63）
        boolean ortho = !ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f;
        // 工单要求：不从事件投影矩阵反解（该阶段矩阵未必是正交主投影），
        // 直接用主投影同一份 halfHeight，保证牌面尺寸与画面比例一致。
        double orthoHalfHeight = ProjectionMorph.viewHalfHeight(cameraPos.y,
                SandboxParams.get().seaLevel(), LiveFov.fovY(minecraft));
        frameOrthoHalfHeight = ortho ? orthoHalfHeight : -1.0;
        // 正交投影的宽高比必须与 GameRendererMixin 塞给主投影的那一份同源（帧缓冲宽高）
        frameOrthoAspect = ortho
                ? (double) minecraft.getWindow().getWidth() / Math.max(1, minecraft.getWindow().getHeight())
                : -1.0;
        // 牌面基向量：相机 right / down，屏幕框与牌面顶点都用这一份
        Vector3f left = camera.getLeftVector();
        Vector3f up = camera.getUpVector();
        Vector3f right = new Vector3f(-left.x(), -left.y(), -left.z());
        Vector3f down = new Vector3f(-up.x(), -up.y(), -up.z());

        List<Plate> plates = collect(snapshot);
        lastPlates = plates.size();
        if (plates.isEmpty()) {
            reason("快照里没有城也没有军队");
            lastDrawn = 0;
            lastOccluded = 0;
            lastAvoidMoved = 0;
            lastAvoidDropped = 0;
            return;
        }

        List<NameplateLayout.Candidate> candidates = new ArrayList<>(plates.size());
        Map<Integer, Double> distances = new LinkedHashMap<>();
        // 屏幕框每块只算一次：候选判定（onScreen）与重叠避让吃同一份数据，不会各说各话。
        // 正交段尤其重要——用透视口径投出来的矩形根本不在正确位置（G127）
        Map<Integer, NameplateLayout.ScreenBox> boxByKey = new HashMap<>();
        int screenWidth = projectionCamera.screenWidth();
        int screenHeight = projectionCamera.screenHeight();
        StringBuilder detail = new StringBuilder();
        for (Plate plate : plates) {
            double distance = Math.sqrt(sq(plate.x() - cameraPos.x) + sq(plate.y() - cameraPos.y)
                    + sq(plate.z() - cameraPos.z));
            distances.put(key(plate), distance);
            int rank = plate.kind() == KIND_CITY ? plate.population() : plate.troops();
            NameplateLayout.ScreenBox box = screenBox(projectionCamera, right, down, plate, distance);
            if (box != null) {
                boxByKey.put(key(plate), box);
            }
            boolean onScreen = box != null
                    ? NameplateLayout.boxTouchesScreen(box, screenWidth, screenHeight)
                    : onScreen(projectionCamera, plate);
            if (detail.length() < 240) {
                detail.append(' ').append(plate.kind() == KIND_CITY ? "城" : "军").append(plate.id())
                        .append(",世界 ").append(Math.round(plate.x())).append('/')
                        .append(Math.round(plate.y())).append('/').append(Math.round(plate.z()))
                        .append(",距 ").append(Math.round(distance))
                        .append(",屏幕 ").append(box == null ? "背后"
                                : Math.round(box.centerX()) + "/" + Math.round(box.centerY()));
            }
            candidates.add(new NameplateLayout.Candidate(plate.kind(), plate.id(), distance, rank,
                    plate.selected(), onScreen));
        }
        lastDetail = detail.toString();
        List<NameplateLayout.Candidate> chosen = NameplateLayout.choose(candidates, mode);
        lastCandidates = chosen.size();
        if (chosen.isEmpty()) {
            reason("候选全被剔掉（屏幕外或超出视距）");
            lastDrawn = 0;
            lastAvoidMoved = 0;
            lastAvoidDropped = 0;
            return;
        }

        Map<Integer, Plate> byKey = new HashMap<>();
        for (Plate plate : plates) {
            byKey.put(key(plate), plate);
        }

        // 屏幕空间重叠避让（工单改动 B）：屏幕框上面已经按当前投影口径算过一次，
        // 这里只把选中的那些挑出来（不再重复投影，避免和 onScreen 判定对不上）
        List<NameplateLayout.ScreenBox> screenBoxes = new ArrayList<>(chosen.size());
        for (NameplateLayout.Candidate candidate : chosen) {
            NameplateLayout.ScreenBox box = boxByKey.get(key(candidate.kind(), candidate.id()));
            if (box != null) {
                screenBoxes.add(box);
            }
        }
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(screenBoxes,
                projectionCamera.screenWidth(), projectionCamera.screenHeight());
        Map<Integer, Double> offsetByKey = new HashMap<>();
        int moved = 0;
        for (NameplateLayout.Placement placement : placements) {
            NameplateLayout.ScreenBox box = placement.box();
            offsetByKey.put(key(box.kind(), box.id()), placement.offsetY());
            if (placement.offsetY() != 0.0) {
                moved++;
            }
        }
        lastAvoidMoved = moved;
        lastAvoidDropped = screenBoxes.size() - placements.size();

        List<Job> jobs = new ArrayList<>(chosen.size());
        int occluded = 0;
        for (NameplateLayout.Candidate candidate : chosen) {
            Plate plate = byKey.get(key(candidate.kind(), candidate.id()));
            if (plate == null) {
                continue;
            }
            int plateKey = key(plate);
            NameplateLayout.ScreenBox box = boxByKey.get(plateKey);
            if (box != null && !offsetByKey.containsKey(plateKey)) {
                // 所有候选位置都压着别的牌：这块不画，绝不留叠字
                continue;
            }
            if (!plate.selected() && isOccluded(minecraft, cameraPos, plate)) {
                occluded++;
                continue;
            }
            double distance = distances.getOrDefault(plateKey, candidate.distance());
            double localOffsetY = 0.0;
            if (box != null && box.height() > 1.0E-6) {
                // 屏幕像素 → 牌面局部像素：这块牌在屏幕上高 = 牌高 个牌面像素
                localOffsetY = offsetByKey.getOrDefault(plateKey, 0.0) * plateHeight(plate) / box.height();
            }
            jobs.add(new Job(plate, distance, new Matrix4f(event.getModelViewMatrix())
                    .translate((float) (plate.x() - cameraPos.x), (float) (plate.y() - cameraPos.y),
                            (float) (plate.z() - cameraPos.z)), localOffsetY));
        }
        lastDrawn = jobs.size();
        lastOccluded = occluded;
        if (jobs.isEmpty()) {
            return;
        }
        lastReason = "";
        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();
        Font font = minecraft.font;

        // 正交俯瞰时地面/建筑挡在城市牌子前面，牌子必须穿透地形画在最上层
        RenderType solid = solidType(frameOrthoHalfHeight > 0.0);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        // 牌面内部不写深度：底色 / 头像 / 文字三层靠绘制顺序叠，写深度会自己咬自己
        RenderSystem.depthMask(false);
        // 雾：position_color 会把顶点色往雾色上混，俯瞰时牌子离相机好几百格，
        // 不关雾整块牌会被雾吃掉（远景网格那边同样处理）。画完恢复。
        float fogStartBefore = RenderSystem.getShaderFogStart();
        float fogEndBefore = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1.0E7F);
        RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
        // 正交俯瞰时整屏深度被像素风合成写成 0.5，牌在视空间里离相机很远，
        // 光靠 RenderType 的 NO_DEPTH_TEST 实测不生效（G127），这里显式关深度测试。
        boolean depthOff = frameOrthoHalfHeight > 0.0;
        if (depthOff) {
            RenderSystem.disableDepthTest();
        }

        try {
            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawBackdrop(buffer, job, right, down, snapshot, solid);
                }
            }
            buffer.endBatch(solid);

            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawAvatar(buffer, job, minecraft, right, down);
                    drawIcons(buffer, job, right, down);
                }
            }
            buffer.endBatch();

            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawText(font, buffer, job, right, down,
                            frameOrthoHalfHeight > 0.0 ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL);
                }
            }
            buffer.endBatch();

            drawSelected(minecraft, buffer, font, jobs, right, down, snapshot);
        } finally {
            buffer.endBatch();
            RenderSystem.setShaderFogStart(fogStartBefore);
            RenderSystem.setShaderFogEnd(fogEndBefore);
            if (depthOff) {
                RenderSystem.enableDepthTest();
            }
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** 选中的那块：关深度测试，穿透地形画在最上层（工单 §3.6）。 */
    private static void drawSelected(Minecraft minecraft, MultiBufferSource.BufferSource buffer, Font font,
            List<Job> jobs, Vector3f right, Vector3f down, SimSnapshot snapshot) {
        Job selected = null;
        for (Job job : jobs) {
            if (job.plate().selected()) {
                selected = job;
            }
        }
        if (selected == null) {
            return;
        }
        RenderType solid = solidType(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        try {
            drawBackdrop(buffer, selected, right, down, snapshot, solid);
            buffer.endBatch(solid);
            drawAvatar(buffer, selected, minecraft, right, down);
            drawIcons(buffer, selected, right, down);
            buffer.endBatch();
            drawText(font, buffer, selected, right, down, Font.DisplayMode.SEE_THROUGH);
            buffer.endBatch();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }

    // ---------------------------------------------------------------- 三层绘制

    private static void drawBackdrop(MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down, SimSnapshot snapshot, RenderType type) {
        Matrix4f matrix = transform(job, right, down, 0F);
        int argb = snapshot.polityColor(job.plate().polityId());
        int body = darken(argb, BG_ALPHA);
        int accent = 0xFF000000 | (argb & 0x00FFFFFF);
        VertexConsumer quads = buffer.getBuffer(type);
        // 牌身：城牌是矩形，军队牌是胶囊（左右两端半圆，item 113）。两套都从同一个中心、同一套颜色
        // 叠出来，只是轮廓不同，所以切换只发生在这一行。
        if (shape(job.plate()) == NameplateLayout.PlateShape.CAPSULE) {
            capsuleBackdrop(quads, matrix, job.plate().selected(), body, accent);
        } else {
            rectangleBackdrop(quads, matrix, job.plate().selected(), body, accent);
        }
        // 头像框：两套形状共用，位置照旧按版面坐标
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        quad(quads, matrix, -hw + AVATAR_X - 1F, -hh + AVATAR_Y - 1F,
                -hw + AVATAR_X + AVATAR_SIZE + 1F, -hh + AVATAR_Y + AVATAR_SIZE + 1F, 0xCC000000);
    }

    /** 牌面形状：城市牌一直是矩形，只有军队牌换胶囊（工单要求城市牌保持矩形）。 */
    private static NameplateLayout.PlateShape shape(Plate plate) {
        return plate.kind() == KIND_ARMY
                ? NameplateLayout.PlateShape.CAPSULE
                : NameplateLayout.PlateShape.RECTANGLE;
    }

    private static float plateWidth(Plate plate) {
        return plate.kind() == KIND_ARMY ? ARMY_PLATE_W : PLATE_W;
    }

    private static float plateHeight(Plate plate) {
        return plate.kind() == KIND_ARMY ? ARMY_PLATE_H : PLATE_H;
    }

    /** 矩形牌身（城牌，工单 §3.5）。 */
    private static void rectangleBackdrop(VertexConsumer quads, Matrix4f matrix, boolean selected,
            int body, int accent) {
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        quad(quads, matrix, -hw, -hh, hw, hh, body);
        // 黑色渐变：越往下越暗，两档叠出来（工单 §3.5）
        quad(quads, matrix, -hw, hh / 3F, hw, hh * 2F / 3F, 0x3A000000);
        quad(quads, matrix, -hw, hh * 2F / 3F, hw, hh, 0x66000000);
        // 顶边王国色亮条
        quad(quads, matrix, -hw, -hh, hw, -hh + 2F, accent);
        if (selected) {
            border(quads, matrix, -hw, -hh, hw, hh, 2.2F, 0xFFFFD24A);
            border(quads, matrix, -hw + 2.8F, -hh + 2.8F, hw - 2.8F, hh - 2.8F, 0.8F, 0xCCFFFFFF);
        } else {
            border(quads, matrix, -hw, -hh, hw, hh, 1.0F, 0xE6FFFFFF);
        }
    }

    /**
     * 胶囊牌身（军队牌，item 113）：上下两条直边、左右两个半圆。
     *
     * <p>画的顺序和矩形那套一模一样——底色 → 两档黑色渐变 → 顶边亮条 → 描边，所以颜色、
     * 渐变位置、选中高亮都和原来一个观感，变的只有轮廓：所有横条都按
     * {@link NameplateLayout.PlateShape#halfWidthAt(double)} 收口，四角自然空出来（像素判据 G167）。
     * 描边用「两条同心的胶囊之间一圈」，等宽且贴着弧边走，不会像矩形四条边那样在角上戳出去。</p>
     */
    private static void capsuleBackdrop(VertexConsumer quads, Matrix4f matrix, boolean selected,
            int body, int accent) {
        float hw = ARMY_PLATE_W / 2F;
        float radius = ARMY_PLATE_H / 2F;
        capsuleFill(quads, matrix, hw, radius, body);
        // 黑色渐变：按胶囊自己的高度三等分，最下面那档一直压到下弧线
        capsuleBand(quads, matrix, hw, radius, radius / 3F, radius * 2F / 3F, 0x3A000000);
        capsuleBand(quads, matrix, hw, radius, radius * 2F / 3F, radius, 0x66000000);
        // 顶边王国色亮条：贴着上弧线走，宽度仍是 2 像素
        capsuleBand(quads, matrix, hw, radius, -radius, -radius + 2F, accent);
        if (selected) {
            capsuleRing(quads, matrix, hw, radius, 0F, 2.2F, 0xFFFFD24A);
            capsuleRing(quads, matrix, hw, radius, 2.8F, 0.8F, 0xCCFFFFFF);
        } else {
            capsuleRing(quads, matrix, hw, radius, 0F, 1.0F, 0xE6FFFFFF);
        }
    }

    /** 胶囊实心填充：沿 y 切薄条，每条的左右边界取该行的半宽（矩形就是一次 quad）。 */
    private static void capsuleFill(VertexConsumer consumer, Matrix4f matrix, float halfWidth, float radius,
            int argb) {
        capsuleBand(consumer, matrix, halfWidth, radius, -radius, radius, argb);
    }

    /**
     * 胶囊的横条填充：把 {@code [y0, y1]} 夹到牌高以内，按 {@link #CAPSULE_SLICE} 一条条梯形的横条画，
     * 左右边界 = 该行半宽。弧线上相邻两条之间存在微小台阶（≤0.13 像素），肉眼看不出来。
     */
    private static void capsuleBand(VertexConsumer consumer, Matrix4f matrix, float halfWidth, float radius,
            float y0, float y1, int argb) {
        float top = Math.max(y0, -radius);
        float bottom = Math.min(y1, radius);
        if (bottom - top <= 0F) {
            return;
        }
        int slices = Math.max(1, (int) Math.ceil((bottom - top) / CAPSULE_SLICE));
        float step = (bottom - top) / slices;
        for (int i = 0; i < slices; i++) {
            float ya = top + i * step;
            float yb = i == slices - 1 ? bottom : ya + step;
            float wa = capsuleHalfWidth(halfWidth, radius, ya);
            float wb = capsuleHalfWidth(halfWidth, radius, yb);
            trapezoid(consumer, matrix, -wa, ya, wa, -wb, yb, wb, argb);
        }
    }

    /**
     * 胶囊的描边：外轮廓 {@code halfWidth/radius} 与内轮廓（各缩 {@code inset + width}）之间那一圈。
     * 直边部分是矩形，弧边部分按 {@link #CAPSULE_ARC_STEPS} 段多边形铺，宽度沿法线方向等于 {@code width}。
     */
    private static void capsuleRing(VertexConsumer consumer, Matrix4f matrix, float halfWidth, float radius,
            float inset, float width, int argb) {
        float outerHalf = halfWidth - inset;
        float outerRadius = radius - inset;
        float innerHalf = outerHalf - width;
        float innerRadius = outerRadius - width;
        if (innerRadius <= 0F || innerHalf <= 0F) {
            return;
        }
        // 直边：两端的圆心一直待在 ±(halfWidth - radius)，所以直边长度不随内缩变化，
        // 收缩只发生在半径上——这一圈才等宽。
        float straight = halfWidth - radius;
        quad(consumer, matrix, -straight, -outerRadius, straight, -innerRadius, argb);
        quad(consumer, matrix, -straight, innerRadius, straight, outerRadius, argb);
        for (int i = 0; i < CAPSULE_ARC_STEPS; i++) {
            double a0 = -Math.PI / 2.0 + Math.PI * i / CAPSULE_ARC_STEPS;
            double a1 = -Math.PI / 2.0 + Math.PI * (i + 1) / CAPSULE_ARC_STEPS;
            arcRingQuad(consumer, matrix, straight, outerRadius, innerRadius, a0, a1, 1F, argb);
            arcRingQuad(consumer, matrix, straight, outerRadius, innerRadius, a0, a1, -1F, argb);
        }
    }

    private static void arcRingQuad(VertexConsumer consumer, Matrix4f matrix, float straight, float outerRadius,
            float innerRadius, double a0, double a1, float side, int argb) {
        float ox0 = straight * side + (float) (outerRadius * Math.cos(a0)) * side;
        float oy0 = (float) (outerRadius * Math.sin(a0));
        float ox1 = straight * side + (float) (outerRadius * Math.cos(a1)) * side;
        float oy1 = (float) (outerRadius * Math.sin(a1));
        float ix0 = straight * side + (float) (innerRadius * Math.cos(a0)) * side;
        float iy0 = (float) (innerRadius * Math.sin(a0));
        float ix1 = straight * side + (float) (innerRadius * Math.cos(a1)) * side;
        float iy1 = (float) (innerRadius * Math.sin(a1));
        quad4(consumer, matrix, ox0, oy0, ox1, oy1, ix1, iy1, ix0, iy0, argb);
    }

    private static void drawAvatar(MultiBufferSource.BufferSource buffer, Job job, Minecraft minecraft,
            Vector3f right, Vector3f down) {
        Avatar avatar = avatar(minecraft, job.plate());
        if (avatar == null) {
            return;
        }
        boolean through = job.plate().selected() || frameOrthoHalfHeight > 0.0;
        Matrix4f matrix = transform(job, right, down, 0.06F);
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        float x0 = -hw + AVATAR_X;
        float y0 = -hh + AVATAR_Y;
        float x1 = x0 + AVATAR_SIZE;
        float y1 = y0 + AVATAR_SIZE;
        textured(buffer, avatar.texture(), through, matrix, x0, y0, x1, y1,
                avatar.u0(), avatar.v0(), avatar.u1(), avatar.v1(), 0xFFFFFFFF);
        if (avatar.overlay() != null) {
            textured(buffer, avatar.overlay(), through, matrix, x0, y0, x1, y1,
                    avatar.ou0(), avatar.ov0(), avatar.ou1(), avatar.ov1(), 0xFFFFFFFF);
        }
        if (job.plate().capital()) {
            // 首都：头像左上角挂皇冠（工单 §3.5）
            icon(buffer, ICON_CROWN, through, matrix, x0 - 2F, y0 - 6F, 11F, 0xFFFFFFFF);
        }
    }

    private static void drawIcons(MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down) {
        Matrix4f matrix = transform(job, right, down, 0.06F);
        Plate plate = job.plate();
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        boolean through = plate.selected() || frameOrthoHalfHeight > 0.0;
        icon(buffer, ICON_POPULATION, through, matrix,
                -hw + POP_ICON_X, -hh + POP_ICON_Y, POP_ICON, 0xFF9FD4FF);
        icon(buffer, ICON_TROOPS, through, matrix,
                -hw + ROW2_ICON_X, -hh + ROW2_ICON_Y, ROW2_ICON, 0xFFEDEDED);
        if (hasTarget(plate)) {
            icon(buffer, ICON_TARGET, through, matrix,
                    -hw + TARGET_ICON_X, -hh + ROW2_ICON_Y, ROW2_ICON, 0xFFFFFFFF);
        }
        drawAllyMosaic(buffer, job, minecraft(), right, down, matrix);
    }

    private static void drawText(Font font, MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down, Font.DisplayMode displayMode) {
        Matrix4f matrix = transform(job, right, down, 0.10F);
        Plate plate = job.plate();
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        // 城名 1.5 倍 + 阴影：默认点阵字只有 9 个牌面像素高，汉字笔画会糊
        float nameScale = NameplateLayout.NAME_TEXT_SCALE;
        float nameInverse = 1F / nameScale;
        String name = font.plainSubstrByWidth(plate.name(), (int) (NAME_MAX_WIDTH / nameScale));
        Matrix4f nameMatrix = new Matrix4f(matrix).scale(nameScale);
        font.drawInBatch(name, (-hw + NAME_X) * nameInverse, (-hh + NAME_Y) * nameInverse, COLOR_TEXT, true,
                nameMatrix, buffer, displayMode, 0, FULL_BRIGHT);
        font.drawInBatch(Integer.toString(plate.population()), -hw + POP_TEXT_X, -hh + POP_TEXT_Y,
                COLOR_TEXT, true, matrix, buffer, displayMode, 0, FULL_BRIGHT);
        // 第二行小字（0.8 倍）：兵力 + 目标城，全部带阴影
        Matrix4f small = new Matrix4f(matrix).scale(ROW2_SCALE);
        float s = 1F / ROW2_SCALE;
        font.drawInBatch(Integer.toString(plate.troops()), (-hw + ROW2_TEXT_X) * s,
                (-hh + ROW2_TEXT_Y) * s, COLOR_TEXT_DIM, true, small, buffer, displayMode, 0, FULL_BRIGHT);
        if (hasTarget(plate)) {
            String target = font.plainSubstrByWidth(plate.targetName(), 38);
            font.drawInBatch(target, (-hw + TARGET_TEXT_X) * s, (-hh + ROW2_TEXT_Y) * s,
                    COLOR_TEXT_DIM, true, small, buffer, displayMode, 0, FULL_BRIGHT);
        }
    }

    /** 同盟成员头像拼图：平分牌面第二行右侧（工单 §3.5）。 */
    private static void drawAllyMosaic(MultiBufferSource.BufferSource buffer, Job job, Minecraft minecraft,
            Vector3f right, Vector3f down, Matrix4f matrix) {
        List<String> uuids = job.plate().allyUuids();
        if (uuids.isEmpty()) {
            return;
        }
        int count = Math.min(uuids.size(), MAX_ALLY_CELLS);
        float hw = PLATE_W / 2F;
        float hh = PLATE_H / 2F;
        float startX = hw - 4F - count * ALLY_CELL;
        boolean through = job.plate().selected() || frameOrthoHalfHeight > 0.0;
        for (int i = 0; i < count; i++) {
            Avatar avatar = playerAvatar(minecraft, uuids.get(i));
            float x0 = startX + i * ALLY_CELL;
            float y0 = -hh + ALLY_Y;
            textured(buffer, avatar.texture(), through, matrix, x0, y0,
                    x0 + ALLY_CELL - 1F, y0 + ALLY_CELL - 1F,
                    avatar.u0(), avatar.v0(), avatar.u1(), avatar.v1(), 0xFFFFFFFF);
        }
    }

    // ---------------------------------------------------------------- 数据

    private static List<Plate> collect(SimSnapshot snapshot) {
        Map<Integer, SimSnapshot.PolityInfo> polities = new HashMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            polities.put(polity.id(), polity);
        }
        Map<Integer, String> cityNames = new HashMap<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            cityNames.put(city.id(), city.name());
        }
        int selectedKind = SimClientState.selectedKind();
        int selectedId = SimClientState.selectedId();

        List<Plate> plates = new ArrayList<>(snapshot.cities().size() + snapshot.armies().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = polities.get(city.polityId());
            double y = surfaceY(city.x(), city.z()) + LIFT;
            boolean selected = selectedKind == SimSnapshot.SELECT_CITY && selectedId == city.id();
            boolean capital = polity != null && polity.capitalCityId() == city.id();
            plates.add(new Plate(KIND_CITY, city.id(), city.polityId(), city.name(), race(polity),
                    ownerUuid(polity), allyUuids(polities, polity), city.population(), city.troops(), null,
                    capital, selected, city.x() + 0.5, y, city.z() + 0.5));
        }
        if (snapshot.armiesOn()) {
            for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
                SimSnapshot.PolityInfo polity = polities.get(army.polityId());
                double x = SimClientState.armyX(army.id());
                double z = SimClientState.armyZ(army.id());
                double y = surfaceY((int) Math.floor(x), (int) Math.floor(z)) + LIFT;
                boolean selected = selectedKind == SimSnapshot.SELECT_ARMY && selectedId == army.id();
                String target = army.targetCityId() == 0 ? null : cityNames.get(army.targetCityId());
                plates.add(new Plate(KIND_ARMY, army.id(), army.polityId(), "军队 " + army.id(), race(polity),
                        ownerUuid(polity), allyUuids(polities, polity), army.strength(), army.strength(),
                        target, false, selected, x, y, z));
            }
        }
        return plates;
    }

    private static String race(SimSnapshot.PolityInfo polity) {
        return polity == null ? SimSnapshot.PolityInfo.DEFAULT_RACE : polity.race();
    }

    private static String ownerUuid(SimSnapshot.PolityInfo polity) {
        return polity == null ? "" : polity.playerUuid();
    }

    private static List<String> allyUuids(Map<Integer, SimSnapshot.PolityInfo> polities,
            SimSnapshot.PolityInfo self) {
        if (self == null) {
            return List.of();
        }
        List<String> uuids = new ArrayList<>();
        if (!self.playerUuid().isBlank()) {
            uuids.add(self.playerUuid());
        }
        for (int allyId : self.allyPolityIds()) {
            SimSnapshot.PolityInfo ally = polities.get(allyId);
            if (ally != null && !ally.playerUuid().isBlank() && !uuids.contains(ally.playerUuid())) {
                uuids.add(ally.playerUuid());
            }
        }
        // 只有自己（= 没盟）就不占牌面位置
        return uuids.size() > 1 ? uuids : List.of();
    }

    private static boolean hasTarget(Plate plate) {
        return plate.targetName() != null && !plate.targetName().isBlank();
    }

    private static double surfaceY(int x, int z) {
        int groundY = FarTerrainClient.surfaceYAt(x, z);
        return groundY < 0 ? TerritoryClaim.FALLBACK_Y : groundY;
    }

    // ---------------------------------------------------------------- 遮挡

    private static boolean isOccluded(Minecraft minecraft, Vec3 cameraPos, Plate plate) {
        long camera = cameraCell(cameraPos.x, cameraPos.y, cameraPos.z);
        long position = cameraCell(plate.x(), plate.y(), plate.z());
        int plateKey = key(plate);
        Occlusion cached = OCCLUSION.get(plateKey);
        if (cached != null && cached.cameraCell() == camera && cached.plateCell() == position) {
            return cached.occluded();
        }
        boolean occluded = mode == NameplateLayout.Mode.ORTHO
                ? occludedByHeightmap(cameraPos, plate)
                : occludedByBlocks(minecraft, cameraPos, plate);
        OCCLUSION.put(plateKey, new Occlusion(camera, position, occluded));
        return occluded;
    }

    /** 正俯视时用高度图射线（工单 §3.6）：几百格开外的 level.clip 又慢又打不到远地形。 */
    private static boolean occludedByHeightmap(Vec3 cameraPos, Plate plate) {
        Vec3 target = new Vec3(plate.x(), plate.y(), plate.z());
        Vec3 delta = target.subtract(cameraPos);
        double length = delta.length();
        if (length < 1.0E-4) {
            return false;
        }
        int steps = (int) Math.ceil(length / 2.0);
        for (int i = 2; i < steps - 1; i++) {
            double t = i / (double) steps;
            double x = cameraPos.x + delta.x * t;
            double y = cameraPos.y + delta.y * t;
            double z = cameraPos.z + delta.z * t;
            int ground = FarTerrainClient.surfaceYAt((int) Math.floor(x), (int) Math.floor(z));
            if (ground > 0 && ground + 1.5 > y) {
                return true;
            }
        }
        return false;
    }

    private static boolean occludedByBlocks(Minecraft minecraft, Vec3 cameraPos, Plate plate) {
        if (minecraft.level == null) {
            return false;
        }
        LocalPlayer player = minecraft.player;
        Vec3 target = new Vec3(plate.x(), plate.y(), plate.z());
        BlockHitResult hit = minecraft.level.clip(
                new ClipContext(cameraPos, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        // 留 2 格的余量：牌子自己贴着地面，别把脚下的方块算成遮挡
        return hit.getLocation().distanceToSqr(cameraPos) < target.distanceToSqr(cameraPos) - 4.0;
    }

    private static long cameraCell(double x, double y, double z) {
        long cx = (long) Math.floor(x / 8.0);
        long cy = (long) Math.floor(y / 8.0);
        long cz = (long) Math.floor(z / 8.0);
        return (cx * 73856093L) ^ (cy * 19349663L) ^ (cz * 83492791L);
    }

    // ---------------------------------------------------------------- 几何

    /**
     * 一块牌在当前帧屏幕上的外接矩形：四个角 = 城/军队位置 ± 相机 right/down × 半宽半高
     * （世界单位），投到屏幕后取 bbox。和 {@link #transform} 用的是同一套基向量与 wpp，
     * 所以 bbox 就是这块牌实际画出来的范围。
     *
     * <p>投影口径必须和当前帧真正用的投影一致：正交段自己按正交口径投（和
     * {@code ProjectionMorph.ortho} 同一份 halfHeight / aspect），不能借
     * {@code ScreenProjector} 的透视公式——正交下它会把看得见的牌算到屏幕外（G127）。
     * 透视段照旧。任意一个角投不出来（在相机背后）就返回 null，这块牌不参与避让、照旧按原位画。</p>
     */
    private static NameplateLayout.ScreenBox screenBox(ScreenProjector.Camera camera, Vector3f right,
            Vector3f down, Plate plate, double distance) {
        double wpp = plateWorldPerPixel(distance);
        double halfWidth = plateWidth(plate) / 2.0 * wpp;
        double halfHeight = plateHeight(plate) / 2.0 * wpp;
        boolean ortho = frameOrthoHalfHeight > 0.0;
        double aspect = frameOrthoAspect > 0.0 ? frameOrthoAspect : camera.aspect();
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (int ix = -1; ix <= 1; ix += 2) {
            for (int iy = -1; iy <= 1; iy += 2) {
                double x = plate.x() + right.x() * halfWidth * ix + down.x() * halfHeight * iy;
                double y = plate.y() + right.y() * halfWidth * ix + down.y() * halfHeight * iy;
                double z = plate.z() + right.z() * halfWidth * ix + down.z() * halfHeight * iy;
                NameplateLayout.ScreenPoint screenPoint;
                if (ortho) {
                    double dx = x - camera.x();
                    double dy = y - camera.y();
                    double dz = z - camera.z();
                    double offsetRight = dx * right.x() + dy * right.y() + dz * right.z();
                    double offsetUp = -(dx * down.x() + dy * down.y() + dz * down.z());
                    screenPoint = NameplateLayout.orthoProject(offsetRight, offsetUp,
                            frameOrthoHalfHeight, aspect, camera.screenWidth(), camera.screenHeight());
                } else {
                    ScreenProjector.Projected projected = ScreenProjector.project(camera, x, y, z);
                    if (projected == null) {
                        return null;
                    }
                    screenPoint = new NameplateLayout.ScreenPoint(projected.screenX(), projected.screenY());
                }
                minX = Math.min(minX, screenPoint.screenX());
                minY = Math.min(minY, screenPoint.screenY());
                maxX = Math.max(maxX, screenPoint.screenX());
                maxY = Math.max(maxY, screenPoint.screenY());
            }
        }
        int rank = plate.kind() == KIND_CITY ? plate.population() : plate.troops();
        return new NameplateLayout.ScreenBox(plate.kind(), plate.id(),
                (minX + maxX) / 2.0, (minY + maxY) / 2.0,
                maxX - minX, maxY - minY, rank, plate.selected());
    }

    /** 一个牌面像素占多少世界格：正交段是常数，透视段按距离走（与 {@link #transform} 同一份公式）。 */
    private static double plateWorldPerPixel(double distance) {
        if (frameOrthoHalfHeight > 0.0) {
            return 2.0 * frameOrthoHalfHeight
                    / Math.max(1, minecraft().getWindow().getHeight()) * NameplateLayout.SCREEN_SCALE;
        }
        return NameplateLayout.worldPerPixel(distance, mode, frameWorldPerPixel);
    }

    private static Matrix4f transform(Job job, Vector3f right, Vector3f down, float localZ) {
        float wpp = (float) plateWorldPerPixel(job.distance());
        float offsetY = (float) job.offsetY();
        Vector3f normal = new Vector3f(down).cross(right);
        normal.normalize();
        // 基向量摆进矩阵的坑（按列还是按行）与单测都在 NameplateLayout.basisMatrix 那边。
        // 正交段也走这一份：job.origin() 已经是本帧 modelview 下的视图空间位置，
        // 正交投影矩阵自己会把视图空间映射到裁剪空间，不能再自己拼一套屏幕轴变换（G127 修）。
        Matrix4f basis = NameplateLayout.basisMatrix(right, down, normal, wpp);
        return new Matrix4f(job.origin()).mul(basis).translate(0F, offsetY, localZ);
    }

    private static void quad(VertexConsumer consumer, Matrix4f matrix, float x0, float y0, float x1, float y1,
            int argb) {
        consumer.addVertex(matrix, x0, y0, 0F).setColor(argb);
        consumer.addVertex(matrix, x0, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, x1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, x1, y0, 0F).setColor(argb);
    }

    /** 上下边各一个 x 区间的梯形（胶囊切片）：上边 {@code [-x0, x0]}、下边 {@code [-x1, x1]}。 */
    private static void trapezoid(VertexConsumer consumer, Matrix4f matrix, float xl0, float y0, float xr0,
            float xl1, float y1, float xr1, int argb) {
        consumer.addVertex(matrix, xl0, y0, 0F).setColor(argb);
        consumer.addVertex(matrix, xl1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr0, y0, 0F).setColor(argb);
    }

    /** 任意四点组成的四边形（胶囊弧边的描边用）。 */
    private static void quad4(VertexConsumer consumer, Matrix4f matrix, float ax, float ay, float bx, float by,
            float cx, float cy, float dx, float dy, int argb) {
        consumer.addVertex(matrix, ax, ay, 0F).setColor(argb);
        consumer.addVertex(matrix, bx, by, 0F).setColor(argb);
        consumer.addVertex(matrix, cx, cy, 0F).setColor(argb);
        consumer.addVertex(matrix, dx, dy, 0F).setColor(argb);
    }

    private static float capsuleHalfWidth(float halfWidth, float radius, float y) {
        return (float) NameplateLayout.capsuleHalfWidth(halfWidth, radius, y);
    }

    private static void border(VertexConsumer consumer, Matrix4f matrix, float x0, float y0, float x1, float y1,
            float width, int argb) {
        quad(consumer, matrix, x0, y0, x1, y0 + width, argb);
        quad(consumer, matrix, x0, y1 - width, x1, y1, argb);
        quad(consumer, matrix, x0, y0, x0 + width, y1, argb);
        quad(consumer, matrix, x1 - width, y0, x1, y1, argb);
    }

    private static void icon(MultiBufferSource.BufferSource buffer, ResourceLocation icon, boolean seeThrough,
            Matrix4f matrix, float x, float y, float size, int tint) {
        textured(buffer, icon, seeThrough, matrix, x, y, x + size, y + size, 0F, 0F, 1F, 1F, tint);
    }

    private static void textured(MultiBufferSource.BufferSource buffer, ResourceLocation texture,
            boolean seeThrough, Matrix4f matrix, float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1, int tint) {
        VertexConsumer consumer = buffer.getBuffer(texturedType(texture, seeThrough));
        consumer.addVertex(matrix, x0, y0, 0F).setColor(tint).setUv(u0, v0).setLight(FULL_BRIGHT);
        consumer.addVertex(matrix, x0, y1, 0F).setColor(tint).setUv(u0, v1).setLight(FULL_BRIGHT);
        consumer.addVertex(matrix, x1, y1, 0F).setColor(tint).setUv(u1, v1).setLight(FULL_BRIGHT);
        consumer.addVertex(matrix, x1, y0, 0F).setColor(tint).setUv(u1, v0).setLight(FULL_BRIGHT);
    }

    /**
     * 贴图四边形用的渲染类型：原版 {@code RenderType.text} 那套贴图状态（blur=false、mipmap=false，
     * 即最近邻采样）+ 不剔除背面 + 不写深度（牌面内部靠 z 顺序叠，写深度会互相打架）。
     */
    private static RenderType texturedType(ResourceLocation texture, boolean seeThrough) {
        return TYPE_CACHE.computeIfAbsent(new TypeKey(texture, seeThrough), key -> RenderType.create(
                "worldbox_plate",
                DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                VertexFormat.Mode.QUADS,
                8192,
                false,
                false,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.RENDERTYPE_TEXT_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(key.texture(), false, false))
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setDepthTestState(key.seeThrough() ? RenderStateShard.NO_DEPTH_TEST
                                : RenderStateShard.LEQUAL_DEPTH_TEST)
                        .setLightmapState(RenderStateShard.LIGHTMAP)
                        .createCompositeState(false)));
    }

    /**
     * 纯色四边形用的渲染类型：顶点格式同 {@link RenderType#debugQuads()}，但
     * <b>只写颜色不写深度</b>——牌面里的三层靠绘制顺序叠，写深度会把后面的层挡住。
     */
    private static RenderType solidType(boolean seeThrough) {
        return TYPE_CACHE.computeIfAbsent(new TypeKey(null, seeThrough), key -> RenderType.create(
                "worldbox_plate_solid",
                DefaultVertexFormat.POSITION_COLOR,
                VertexFormat.Mode.QUADS,
                8192,
                false,
                false,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setDepthTestState(key.seeThrough() ? RenderStateShard.NO_DEPTH_TEST
                                : RenderStateShard.LEQUAL_DEPTH_TEST)
                        .createCompositeState(false)));
    }

    // ---------------------------------------------------------------- 头像

    private static Avatar avatar(Minecraft minecraft, Plate plate) {
        String race = plate.race() == null ? SimSnapshot.PolityInfo.DEFAULT_RACE : plate.race();
        if (!SimSnapshot.PolityInfo.DEFAULT_RACE.equals(race)) {
            ResourceLocation texture = RaceProfiles.entityTexture(race);
            if (texture != null) {
                int[] size = textureSize(minecraft, texture);
                int[] face = RaceProfiles.faceWindow(race);
                return new Avatar(texture,
                        face[0] / (float) size[0], face[1] / (float) size[1],
                        (face[0] + face[2]) / (float) size[0], (face[1] + face[3]) / (float) size[1],
                        null, 0F, 0F, 0F, 0F);
            }
        }
        return playerAvatar(minecraft, plate.playerUuid());
    }

    private static Avatar playerAvatar(Minecraft minecraft, String uuid) {
        ResourceLocation texture = null;
        if (uuid != null && !uuid.isBlank()) {
            try {
                UUID id = UUID.fromString(uuid);
                if (minecraft.getConnection() != null) {
                    PlayerInfo info = minecraft.getConnection().getPlayerInfo(id);
                    if (info != null) {
                        PlayerSkin skin = info.getSkin();
                        if (skin != null) {
                            texture = skin.texture();
                        }
                    }
                }
                if (texture == null) {
                    texture = DefaultPlayerSkin.get(id).texture();
                }
            } catch (IllegalArgumentException ignored) {
                texture = null;
            }
        }
        if (texture == null) {
            texture = DefaultPlayerSkin.getDefaultTexture();
        }
        int[] size = textureSize(minecraft, texture);
        // 64 高的皮肤才有第二层（帽子/头发，贴图 40,8 起 8×8）
        boolean overlay = size[1] >= 64;
        return new Avatar(texture, 8F / size[0], 8F / size[1], 16F / size[0], 16F / size[1],
                overlay ? texture : null,
                overlay ? 40F / size[0] : 0F, overlay ? 8F / size[1] : 0F,
                overlay ? 48F / size[0] : 0F, overlay ? 16F / size[1] : 0F);
    }

    private static int[] textureSize(Minecraft minecraft, ResourceLocation texture) {
        int[] cached = TEXTURE_SIZE.get(texture);
        if (cached != null) {
            return cached;
        }
        int[] size = {64, 64};
        Optional<Resource> optional = minecraft.getResourceManager().getResource(texture);
        if (optional.isPresent()) {
            try (InputStream stream = optional.get().open();
                    NativeImage image = NativeImage.read(stream)) {
                size = new int[] {image.getWidth(), image.getHeight()};
            } catch (Exception ignored) {
                // 读不到就当 64×64
            }
        }
        TEXTURE_SIZE.put(texture, size);
        return size;
    }

    // ---------------------------------------------------------------- 杂项

    private static int key(Plate plate) {
        return key(plate.kind(), plate.id());
    }

    private static int key(int kind, int id) {
        return (kind << 24) | (id & 0xFFFFFF);
    }

    private static boolean onScreen(ScreenProjector.Camera camera, Plate plate) {
        ScreenProjector.Projected projected = ScreenProjector.project(camera, plate.x(), plate.y(), plate.z());
        if (projected == null) {
            return false;
        }
        double marginX = plateWidth(plate) * 0.5;
        double marginY = plateHeight(plate) * 0.5;
        return projected.screenX() >= -marginX && projected.screenX() <= camera.screenWidth() + marginX
                && projected.screenY() >= -marginY && projected.screenY() <= camera.screenHeight() + marginY;
    }

    private static Minecraft minecraft() {
        return Minecraft.getInstance();
    }

    /** 王国色压到 25% 亮度当牌底（工单 §3.5）。 */
    private static int darken(int argb, int alpha) {
        int r = (int) (((argb >> 16) & 0xFF) * 0.25F);
        int g = (int) (((argb >> 8) & 0xFF) * 0.25F);
        int b = (int) ((argb & 0xFF) * 0.25F);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    private static double sq(double value) {
        return value * value;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    private static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "textures/gui/icons/" + name + ".png");
    }

    private static void reset() {
        lastDrawn = 0;
        lastOccluded = 0;
        lastAvoidMoved = 0;
        lastAvoidDropped = 0;
        lastPlates = 0;
        lastCandidates = 0;
        OCCLUSION.clear();
        mode = NameplateLayout.Mode.PERSPECTIVE;
    }

    public static int lastDrawn() {
        return lastDrawn;
    }

    public static int lastOccluded() {
        return lastOccluded;
    }

    public static NameplateLayout.Mode mode() {
        return mode;
    }
}