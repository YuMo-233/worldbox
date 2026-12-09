package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 城市 / 军队的世界空间名牌底版（item 184 照《世界盒子》原作重做）。
 *
 * <p>牌子是挂在相机 right/down 基向量上的<b>一条深色细飘带</b>：不管相机怎么转，牌面永远平行屏幕，
 * 所以「透视段真 billboard」和「正交段屏幕对齐」在几何上是同一件事，区别只在
 * {@link NameplateLayout#worldPerPixel} 封不封顶（工单 §3.3 / §3.2）。</p>
 *
 * <p>形状（{@link NameplateLayout#bannerLeftEdge} / {@link NameplateLayout#bannerRightEdge}）：
 * 左端是半径 = 半高的圆（圆形纹章就扣在这个圆上，王国色圆盘 + 深色环），右端收成一个尖角；
 * <b>宽度随文字长度自适应</b>（{@link NameplateTextLayout#bannerWidth}），高度固定
 * {@link NameplateLayout#PLATE_HEIGHT_PIXELS} 牌面像素。牌上只有一行字，不再有头像、同盟拼图、
 * 人口图标和兵力行——原作就是「城名 + 人口」一行。</p>
 *
 * <p><b>文字与纹章里的图案不在这里画</b>：世界空间里 1 个字体像素会落成 1.6×1.25 这种非整数屏幕像素，
 * 汉字笔画必然糊（G240）。它们由 {@link NameplateOverlay} 在 GUI 层按整数设备像素重新排版，
 * 世界层每帧只把这一帧的牌面屏幕矩形交给它（{@link NameplateOverlay#publish}）。</p>
 *
 * <p>深度策略：透视和正交一样，全部关深度测试、永远画在方块上面（2026-12-07 主人拍板）；
 * 「该不该画」只看到底读不读得清——牌面投到屏幕后太窄、或者城名会摊成不到
 * {@link NameplateTextLayout#MIN_TEXT_DEVICE_PIXELS} 个设备像素，就剔除，判据与
 * {@link NameplateTextLayout#isReadable} 同一条线，不再跟地形比深度、也不做遮挡判定。
 * 选中的那块永远不剔，最后一趟单独画。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class NameplateRenderer {

    static final int KIND_CITY = 1;
    static final int KIND_ARMY = 2;

    /** 诊断行里最多列几块牌面矩形（门禁靠它们给差分开洞，列少了会把没列出的牌当噪声）。 */
    private static final int MAX_RECT_SUMMARY = NameplateLayout.MAX_PLATES;

    /** 牌面高度（牌面像素）：单行飘带，所有牌一样高。 */
    private static final float PLATE_H = NameplateLayout.PLATE_HEIGHT_PIXELS;

    /** 左端圆形纹章半径（牌面像素）：圆心在左边缘往里这么远，直径比牌高多 2 像素。 */
    private static final float CREST_RADIUS = NameplateLayout.CREST_RADIUS_PIXELS;

    /** 右端尖角长度（牌面像素）。 */
    private static final float TIP = NameplateTextLayout.TIP;

    /** 飘带沿 y 切多少条：16 条时左端半圆的台阶 ≤ 0.1 像素，放大也看不出棱。 */
    private static final int BANNER_SLICES = 16;

    /** 圆形纹章切多少条（横条填充一个圆）。 */
    private static final int CREST_SLICES = 10;

    /** 牌子离地表多高（格）。 */
    private static final double LIFT = 7.0;
    private static final int BG_ALPHA = 191;

    /** 牌底近黑（描边、纹章环）；选中时换成金色。 */
    private static final int RIM_DARK = 0xFF11151C;
    private static final int RIM_SELECTED = 0xFFFFD24A;

    private static final Map<Boolean, RenderType> SOLID_TYPES = new HashMap<>();

    private static NameplateLayout.Mode mode = NameplateLayout.Mode.PERSPECTIVE;
    private static double frameWorldPerPixel = 1.0;
    /** 正交段 >0：本帧一个牌面像素该占多少世界格（常数，不随距离变）。 */
    private static double frameOrthoHalfHeight = -1.0;
    /** 与主投影同一份宽高比（帧缓冲宽/高）；非正交帧为 -1。 */
    private static double frameOrthoAspect = -1.0;
    private static int lastDrawn;
    /** 本帧因「牌面投影太小、读不清」被距离剔除的块数（2026-12-07 起遮挡剔除改距离剔除）。 */
    private static int lastTooSmall;
    private static int lastAvoidMoved;
    private static int lastAvoidDropped;
    private static int lastPlates;
    private static int lastCandidates;
    private static String lastReason = "还没到渲染阶段";
    private static String lastDetail = "";
    /**
     * 诊断用：本帧真正画出来的前几块牌的 GUI 矩形（{@code 城/军#序号 左/上 宽×高}，GUI 像素）。
     * 门禁要「让一块牌恰好落在某个 AUI 面板矩形里」（item 175 层级顺序），机位得照着这个数调，
     * 所以画出来的时候也要报一份（不画的时候 {@link #lastDetail} 里已经有每块的屏幕中心）。
     */
    private static String lastRects = "";
    /** 诊断用：本帧相机的俯仰角、偏航角、位置、GUI 缩放、正交权重（出问题时一眼看出机位/模式对不对）。 */
    private static double lastPitchDegrees;
    /** 诊断用：本帧相机的偏航角（度，原版口径 0=正南、90=正西）。调机位脚本用它核对相机真的转过去了。 */
    private static double lastYawDegrees;
    private static double lastCameraX;
    private static double lastCameraY;
    private static double lastCameraZ;
    private static double lastGuiScale = 1.0;
    private static float lastOrthoWeight;
    private static long lastFailureNanos;
    private static long lastAnnounceNanos;

    private NameplateRenderer() {}

    /**
     * 一块要画的牌子：世界位置 + 牌面内容。
     *
     * @param plateWidth 飘带宽度（牌面像素），按本块牌的文字长度算出来
     *                  （{@link NameplateTextLayout#bannerWidth}，{@code collect} 里算）
     */
    private record Plate(int kind, int id, int polityId, String name, int plateWidth,
            int population, int troops, String targetName, boolean capital, boolean selected,
            double x, double y, double z) {}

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

    /** 每 5 秒报一次诊断：为什么一块都没画、画了多少块、被距离剔掉多少块。 */
    private static void announce() {
        long now = System.nanoTime();
        if (now - lastAnnounceNanos < 5_000_000_000L) {
            return;
        }
        lastAnnounceNanos = now;
        WorldBoxMod.LOGGER.info(
                "worldbox 名牌诊断: 模式 {}，相机 {}/{}/{} 俯仰{}° 偏航{}° 正交权重{} GUI×{} 可读门槛{}×{}设备像素，"
                        + "牌子 {} 块 → 候选 {} 块 → 本帧画 {} 块（距离剔除 {} 块）重叠避让：移动 {} 块，丢弃 {} 块{}",
                mode, Math.round(lastCameraX), Math.round(lastCameraY), Math.round(lastCameraZ),
                Math.round(lastPitchDegrees), Math.round(lastYawDegrees), String.format("%.2f", lastOrthoWeight),
                Math.round(lastGuiScale),
                NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS, NameplateTextLayout.MIN_PLATE_H_DEVICE_PIXELS,
                lastPlates, lastCandidates, lastDrawn, lastTooSmall, lastAvoidMoved, lastAvoidDropped,
                lastDrawn > 0 ? "；牌面" + lastRects : "（" + lastReason + "）" + lastDetail);
    }

    private static void reason(String text) {
        lastReason = text;
    }

    /**
     * 诊断用：牌的 GUI 矩形，一行写完（{@code #序号 城|军 左/上 宽x高}，GUI 像素）。
     *
     * <p>门禁靠这些矩形给差分「开洞」：面板矩形里常常不止一块牌，只列前几块会让没列出的牌
     * 在「面板内差分必须落在牌上」那条判据里被当成噪声（item 175 二次取证踩过）。上限
     * {@link #MAX_RECT_SUMMARY} 块，超出部分用结尾的 {@code …+} 标出来，别让读的人以为列全了。
     */
    private static String rectSummary(List<NameplateTextLayout.Entry> overlay) {
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            sb.append(" #").append(i).append(entry.kind() == KIND_CITY ? " 城" : " 军").append(' ')
                    .append(Math.round(entry.left())).append('/').append(Math.round(entry.top())).append(' ')
                    .append(Math.round(entry.width())).append('x').append(Math.round(entry.height()));
        }
        if (overlay.size() > shown) {
            sb.append(" …+").append(overlay.size() - shown);
        }
        return sb.toString();
    }

    /** 本帧的 GUI 缩放（整数、≥1），取整口径与 {@link NameplateOverlay} 相同。 */
    private static int guiScale() {
        return Math.max(1, (int) Math.round(lastGuiScale));
    }

    /**
     * 每帧一进来先抓相机姿态，早于任何提前返回。
     *
     * <p>诊断行（{@link #announce}）里的相机坐标/俯仰/偏航必须是**当前帧**的：名牌开关关着、
     * 界面打开、还没收到快照时 {@link #draw} 会直接 return，姿态若只在能画的帧里更新，
     * 就会冻结在最后一次真正绘制的那帧上。调机位脚本靠「命令的 yaw/pitch 与诊断对得上」
     * 判断相机真的转过去了；冻结过一次，它就会把几分钟前的旧牌面矩形当本帧结果，
     * 调机位越调越偏、最后拍出一堆没有名牌的天空图（item 175 近景取证踩过这个坑）。
     */
    private static void capturePose(RenderLevelStageEvent event, Minecraft minecraft) {
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Vector3f look = camera.getLookVector();
        // 俯仰：正 = 低头（与原版 xRot 同号）。偏航：0 = 正南(+Z)，90 = 正西(-X)，与 /tp 的 yaw 同一套口径。
        double pitchDegrees = Math.toDegrees(Math.asin(clamp(-look.y(), -1.0, 1.0)));
        lastYawDegrees = Math.toDegrees(Math.atan2(-look.x(), look.z()));
        mode = NameplateLayout.nextMode(mode, pitchDegrees);
        lastPitchDegrees = pitchDegrees;
        lastCameraX = cameraPos.x;
        lastCameraY = cameraPos.y;
        lastCameraZ = cameraPos.z;
        lastGuiScale = Math.max(1.0, minecraft.getWindow().getGuiScale());
        lastOrthoWeight = ViewState.get().orthoWeight();
    }

    private static void draw(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        // 先清空上一帧的屏幕层排版：任何一条提前返回都不会留下过期的文字
        NameplateOverlay.clear();
        capturePose(event, minecraft);
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            reason("不在沙盘维度");
            reset();
            return;
        }
        // 文字层（NameplateOverlay）在任何界面打开时整层跳过，世界层要是照画底板，
        // 屏幕上就只剩「只有深色飘带没有字」的空牌（2026-12-08 主人看图拍的板）。
        // 一条判据收口：文字不画 → 牌面整块也不画，绝不留空板子。
        if (minecraft.screen != null) {
            reason("界面打开着，文字层不画，牌面整块也不画");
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
            lastTooSmall = 0;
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
        int tooSmall = 0;
        for (Plate plate : plates) {
            double distance = Math.sqrt(sq(plate.x() - cameraPos.x) + sq(plate.y() - cameraPos.y)
                    + sq(plate.z() - cameraPos.z));
            distances.put(key(plate), distance);
            int rank = plate.kind() == KIND_CITY ? plate.population() : plate.troops();
            NameplateLayout.ScreenBox box = screenBox(projectionCamera, right, down, plate, distance);
            if (box != null) {
                boxByKey.put(key(plate), box);
            }
            // 距离剔除（2026-12-07 主人拍板）：牌画不画只看「投到屏幕上还摆不摆得下版面」，
            // 不再拿地形遮挡当依据——牌本来就画在最上层（见下方深度策略）。
            // 判据只有一条：NameplateTextLayout.isReadable（牌太窄就停画），
            // 和文字层 layout() 返回 null 是同一根线，不存在「牌不画了字还画」的可能。
            // 单位要当心：box 是 GUI 像素（ScreenProjector 的相机拿的是 getGuiScaledWidth/Height），
            // isReadable 内部乘 GUI 缩放，别在外面自己乘。
            // 选中的那块不剔：它是玩家点出来的，再远也得看得见自己在选谁。
            // 两条剔除线：牌面摆不下（isReadable），或者城名的字会画成 1 个设备像素的糊点
            // （MIN_TEXT_DEVICE_PIXELS，低 GUI 缩放下的空板子就是这条线没兜住，2026-12-08 主人拍板）。
            boolean unreadable = box != null && !plate.selected()
                    && (!NameplateTextLayout.isReadable(box.width(), box.height(), guiScale())
                        || NameplateTextLayout.nameFontDevicePixels(box.width(), plate.plateWidth(), guiScale())
                                < NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS);
            if (unreadable) {
                tooSmall++;
            }
            boolean onScreen = !unreadable && (box != null
                    ? NameplateLayout.boxTouchesScreen(box, screenWidth, screenHeight)
                    : onScreen(projectionCamera, plate));
            if (detail.length() < 420) {
                detail.append(' ').append(plate.kind() == KIND_CITY ? "城" : "军").append(plate.id())
                        .append(",世界 ").append(Math.round(plate.x())).append('/')
                        .append(Math.round(plate.y())).append('/').append(Math.round(plate.z()))
                        .append(",距 ").append(Math.round(distance))
                        .append(",屏幕 ").append(box == null ? "背后"
                                : Math.round(box.centerX()) + "/" + Math.round(box.centerY())
                                        + ",高" + Math.round(box.height() * lastGuiScale));
            }
            candidates.add(new NameplateLayout.Candidate(plate.kind(), plate.id(), distance, rank,
                    plate.selected(), onScreen));
        }
        lastTooSmall = tooSmall;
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
        List<NameplateTextLayout.Entry> overlay = new ArrayList<>(chosen.size());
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
            double distance = distances.getOrDefault(plateKey, candidate.distance());
            double localOffsetY = 0.0;
            if (box != null && box.height() > 1.0E-6) {
                // 屏幕像素 → 牌面局部像素：这块牌在屏幕上高 = 牌高 个牌面像素
                localOffsetY = offsetByKey.getOrDefault(plateKey, 0.0) * PLATE_H / box.height();
            }
            jobs.add(new Job(plate, distance, new Matrix4f(event.getModelViewMatrix())
                    .translate((float) (plate.x() - cameraPos.x), (float) (plate.y() - cameraPos.y),
                            (float) (plate.z() - cameraPos.z)), localOffsetY));
            if (box != null) {
                // 文字与纹章图案交给 GUI 层按整数设备像素画（G240）：这里只把这一帧的屏幕矩形搬过去。
                // 文字颜色取王国色，同一个 wolfram 值也只有这一处来源（快照 → 牌版 → 文字）。
                double screenOffsetY = offsetByKey.getOrDefault(plateKey, 0.0);
                overlay.add(new NameplateTextLayout.Entry(plate.kind(), plate.name(), plate.population(),
                        plate.troops(), hasTarget(plate) ? plate.targetName() : "", plate.capital(),
                        snapshot.polityColor(plate.polityId()), plate.plateWidth(),
                        box.centerX() - box.width() / 2.0,
                        box.centerY() + screenOffsetY - box.height() / 2.0,
                        box.width(), box.height()));
            }
        }
        lastDrawn = jobs.size();
        lastRects = rectSummary(overlay);
        NameplateOverlay.publish(overlay);
        if (jobs.isEmpty()) {
            return;
        }
        lastReason = "";
        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();

        // 深度策略统一（2026-12-07 主人拍板）：名牌永远画在方块上面，透视和正交都走
        // NO_DEPTH_TEST + 显式关深度测试。远近观感靠距离剔除（见候选循环），不靠和地形比深度。
        RenderType solid = solidType(true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        // 牌面内部不写深度：底色 / 描边 / 纹章靠绘制顺序叠，写深度会自己咬自己
        RenderSystem.depthMask(false);
        // 雾：position_color 会把顶点色往雾色上混，俯瞰时牌子离相机好几百格，
        // 不关雾整块牌会被雾吃掉（远景网格那边同样处理）。画完恢复。
        float fogStartBefore = RenderSystem.getShaderFogStart();
        float fogEndBefore = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1.0E7F);
        RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
        // 正交往常整屏深度被像素风合成写成 0.5，牌在视空间里离相机很远，
        // 光靠 RenderType 的 NO_DEPTH_TEST 实测不生效（G127），这里显式关深度测试。
        // 透视段同理：llvmpipe（云端 Xvfb 软件渲染）下带 LEQUAL 深度测试的牌一个像素都不出，
        // 统一关掉后两条路径行为一致（视觉槽扩容 spike 的结论）。
        RenderSystem.disableDepthTest();

        try {
            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawBackdrop(buffer, job, right, down, snapshot, solid);
                }
            }
            buffer.endBatch(solid);

            drawSelected(buffer, jobs, right, down, snapshot);
        } finally {
            buffer.endBatch();
            RenderSystem.setShaderFogStart(fogStartBefore);
            RenderSystem.setShaderFogEnd(fogEndBefore);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** 选中的那块：关深度测试，穿透地形画在最上层（工单 §3.6）。文字/纹章图案由 {@link NameplateOverlay} 叠在上面。 */
    private static void drawSelected(MultiBufferSource.BufferSource buffer, List<Job> jobs,
            Vector3f right, Vector3f down, SimSnapshot snapshot) {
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
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }

    // ---------------------------------------------------------------- 牌面

    /**
     * 一条飘带底版：外扩一圈深色描边（选中时金色）→ 王国色压暗的牌身 → 下沿递进压暗 →
     * 顶边王国色细条 → 左端纹章圆盘（深色环 + 王国色盘）。
     *
     * <p>所有横条都按 {@link NameplateLayout#bannerLeftEdge} / {@link NameplateLayout#bannerRightEdge}
     * 收口，所以描边等宽地贴着轮廓走，不会像矩形边框那样在圆角和尖角上戳出去（G167 的像素判据）。</p>
     */
    private static void drawBackdrop(MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down, SimSnapshot snapshot, RenderType type) {
        Plate plate = job.plate();
        Matrix4f matrix = transform(job, right, down, 0F);
        int argb = snapshot.polityColor(plate.polityId());
        int body = darken(argb, BG_ALPHA);
        int accent = 0xFF000000 | (argb & 0x00FFFFFF);
        int rim = plate.selected() ? RIM_SELECTED : RIM_DARK;
        float rimWidth = plate.selected() ? 2.2F : 1.2F;
        VertexConsumer quads = buffer.getBuffer(type);
        float hw = plate.plateWidth() / 2F;
        float hh = PLATE_H / 2F;

        // 描边：同一形状按边缘外扩一圈先画，牌身随后盖上去，露出来的就是一圈等宽轮廓
        bannerBand(quads, matrix, hw + rimWidth, hh + rimWidth, TIP + rimWidth,
                -(hh + rimWidth), hh + rimWidth, rim, BANNER_SLICES);
        bannerBand(quads, matrix, hw, hh, TIP, -hh, hh, body, BANNER_SLICES);
        // 下沿递进压暗：两档黑叠出来，飘带才不像一块平贴的纸（工单 §3.5 的原观感）
        bannerBand(quads, matrix, hw, hh, TIP, hh / 3F, hh * 2F / 3F, 0x3A000000, BANNER_SLICES / 2);
        bannerBand(quads, matrix, hw, hh, TIP, hh * 2F / 3F, hh, 0x66000000, BANNER_SLICES / 2);
        // 顶边王国色细条：牌上除了字还有一处王国色，三块牌一眼分得清是谁的
        bannerBand(quads, matrix, hw, hh, TIP, -hh, -hh + 2F, accent, 1);
        // 左端圆形纹章：深色环 + 王国色圆盘，图案由文字层叠上去（高清图标，G242）
        float crestX = -hw + CREST_RADIUS;
        discFill(quads, matrix, crestX, 0F, CREST_RADIUS + 1.2F, rim, CREST_SLICES);
        discFill(quads, matrix, crestX, 0F, CREST_RADIUS, accent, CREST_SLICES);
    }

    /** 飘带在某一段 y 区间内的填充：逐条横切，每条的左右边界取该行的轮廓。 */
    private static void bannerBand(VertexConsumer quads, Matrix4f matrix, float halfWidth, float halfHeight,
            float tip, float y0, float y1, int argb, int slices) {
        float top = Math.max(y0, -halfHeight);
        float bottom = Math.min(y1, halfHeight);
        if (bottom - top <= 0F) {
            return;
        }
        int steps = Math.max(1, slices);
        float step = (bottom - top) / steps;
        for (int i = 0; i < steps; i++) {
            float ya = top + i * step;
            float yb = i == steps - 1 ? bottom : ya + step;
            float xl0 = (float) NameplateLayout.bannerLeftEdge(halfWidth, halfHeight, ya);
            float xl1 = (float) NameplateLayout.bannerLeftEdge(halfWidth, halfHeight, yb);
            float xr0 = (float) NameplateLayout.bannerRightEdge(halfWidth, halfHeight, tip, ya);
            float xr1 = (float) NameplateLayout.bannerRightEdge(halfWidth, halfHeight, tip, yb);
            trapezoid(quads, matrix, xl0, ya, xr0, xl1, yb, xr1, argb);
        }
    }

    /** 实心圆（纹章盘）：横条填充，每条的半宽取该行的弦长。 */
    private static void discFill(VertexConsumer quads, Matrix4f matrix, float centerX, float centerY,
            float radius, int argb, int slices) {
        int steps = Math.max(1, slices);
        float step = 2F * radius / steps;
        for (int i = 0; i < steps; i++) {
            float ya = -radius + i * step;
            float yb = i == steps - 1 ? radius : ya + step;
            float wa = (float) Math.sqrt(Math.max(0F, radius * radius - ya * ya));
            float wb = (float) Math.sqrt(Math.max(0F, radius * radius - yb * yb));
            trapezoid(quads, matrix, centerX - wa, centerY + ya, centerX + wa,
                    centerX - wb, centerY + yb, centerX + wb, argb);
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
        Font font = minecraft().font;

        List<Plate> plates = new ArrayList<>(snapshot.cities().size() + snapshot.armies().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = polities.get(city.polityId());
            double y = surfaceY(city.x(), city.z()) + LIFT;
            boolean selected = selectedKind == SimSnapshot.SELECT_CITY && selectedId == city.id();
            boolean capital = polity != null && polity.capitalCityId() == city.id();
            NameplateTextLayout.FontMetrics metrics = new NameplateTextLayout.FontMetrics(
                    font.width(city.name()), font.width(Integer.toString(city.population())), 0, 0);
            plates.add(new Plate(KIND_CITY, city.id(), city.polityId(), city.name(),
                    NameplateTextLayout.bannerWidth(metrics, KIND_CITY),
                    city.population(), city.troops(), null,
                    capital, selected, city.x() + 0.5, y, city.z() + 0.5));
        }
        if (snapshot.armiesOn()) {
            for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
                double x = SimClientState.armyX(army.id());
                double z = SimClientState.armyZ(army.id());
                double y = surfaceY((int) Math.floor(x), (int) Math.floor(z)) + LIFT;
                boolean selected = selectedKind == SimSnapshot.SELECT_ARMY && selectedId == army.id();
                String target = army.targetCityId() == 0 ? null : cityNames.get(army.targetCityId());
                String name = "军队 " + army.id();
                NameplateTextLayout.FontMetrics metrics = new NameplateTextLayout.FontMetrics(
                        font.width(name), 0, 0,
                        target == null || target.isBlank() ? 0 : font.width(target));
                plates.add(new Plate(KIND_ARMY, army.id(), army.polityId(), name,
                        NameplateTextLayout.bannerWidth(metrics, KIND_ARMY),
                        army.strength(), army.strength(), target, false, selected, x, y, z));
            }
        }
        return plates;
    }

    private static boolean hasTarget(Plate plate) {
        return plate.targetName() != null && !plate.targetName().isBlank();
    }

    private static double surfaceY(int x, int z) {
        int groundY = FarTerrainClient.surfaceYAt(x, z);
        return groundY < 0 ? TerritoryClaim.FALLBACK_Y : groundY;
    }

    // ---------------------------------------------------------------- 距离剔除
    // 牌面要不要画，只看「投影到屏幕后还剩多高」（候选循环里的 unreadable 判据），
    // 不再做地形遮挡判定——深度策略已统一为「永远画在最上层」，遮挡判断既多余，
    // 又在软件渲染（llvmpipe）下被深度测试坑掉一整批牌（视觉槽扩容 spike，见报告）。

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
        double halfWidth = plate.plateWidth() / 2.0 * wpp;
        double halfHeight = PLATE_H / 2.0 * wpp;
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

    /** 上下边各一个 x 区间的梯形（飘带的横切条）：上边 {@code [xl0, xr0]}、下边 {@code [xl1, xr1]}。 */
    private static void trapezoid(VertexConsumer consumer, Matrix4f matrix, float xl0, float y0, float xr0,
            float xl1, float y1, float xr1, int argb) {
        consumer.addVertex(matrix, xl0, y0, 0F).setColor(argb);
        consumer.addVertex(matrix, xl1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr0, y0, 0F).setColor(argb);
    }

    /**
     * 纯色四边形用的渲染类型：顶点格式同 {@link RenderType#debugQuads()}，但
     * <b>只写颜色不写深度</b>——牌面内部靠绘制顺序叠，写深度会把后面的层挡住。
     */
    private static RenderType solidType(boolean seeThrough) {
        return SOLID_TYPES.computeIfAbsent(seeThrough, key -> RenderType.create(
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
                        .setDepthTestState(key ? RenderStateShard.NO_DEPTH_TEST
                                : RenderStateShard.LEQUAL_DEPTH_TEST)
                        .createCompositeState(false)));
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
        double marginX = plate.plateWidth() * 0.5;
        double marginY = PLATE_H * 0.5;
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

    private static void reset() {
        lastDrawn = 0;
        lastTooSmall = 0;
        lastAvoidMoved = 0;
        lastAvoidDropped = 0;
        lastPlates = 0;
        lastCandidates = 0;
        lastRects = "";
        mode = NameplateLayout.Mode.PERSPECTIVE;
        NameplateOverlay.clear();
    }

    public static int lastDrawn() {
        return lastDrawn;
    }

    public static int lastTooSmall() {
        return lastTooSmall;
    }

    public static NameplateLayout.Mode mode() {
        return mode;
    }
}
