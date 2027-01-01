package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.pixel.PixelDotLayer;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SurfaceOre;

/**
 * 近景只让世界中已加载的居民走原版实体渲染。俯瞰精灵和远景点才使用名册坐标。
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ResidentRenderer {

    private static ResidentPresentation presentation = ResidentPresentation.ENTITIES;
    private static boolean chosen;

    /** 人物的世界高度（格）：判屏幕大小、给纸片当过尺寸用（和玩家碰撞箱一样高）。 */
    public static final float PERSON_HEIGHT = 1.8f;

    /**
     * 「远处纸片」的距离下限（格）。854×480、像素档 4 的机位下，旧 6 像素阈值约只画到 26 格，
     * 压到 2 像素后可见距离被活跃半径（96 格）封顶；≥30 格起算「近景远处」的人。
     */
    public static final float MID_FAR_MIN_DIST = 30.0f;

    private static final int SKIN_SIZE = 64;

    private static final ResourceLocation IRON_LAYER_1 =
            ResourceLocation.withDefaultNamespace("textures/models/armor/iron_layer_1.png");
    private static final ResourceLocation IRON_LAYER_2 =
            ResourceLocation.withDefaultNamespace("textures/models/armor/iron_layer_2.png");

    // ---------------------------------------------------------------- 统计（/worldbox view residents）

    private static int statActive;
    private static int statNear;
    private static int statMid;
    private static int statSkipped;
    private static int statPlayerSkin;
    private static int statDefaultSkin;
    /** 中档纸片里距离 ≥ {@link #MID_FAR_MIN_DIST} 的人数，以及这批纸片到相机的最近 / 最远距离。 */
    private static int statMidFar;
    private static float statMidNearest = Float.MAX_VALUE;
    private static float statMidFarthest;

    // 最近一帧的相机 / 视口数据：只给 {@link #midDistanceLine()} 的可见锚点现算用，不改绘制。
    private static final Matrix4f LAST_MODEL_VIEW = new Matrix4f();
    private static final Matrix4f LAST_PROJECTION = new Matrix4f();
    private static final Vector4f ANCHOR_PROBE = new Vector4f();
    private static boolean lastFrameValid;
    private static View[] lastViews;
    private static ResidentSpritePositions.Frame lastPositions;
    private static ResidentSpritePositions.Frame lastDotPositions;
    private static int lastDotLimit;
    private static net.minecraft.client.multiplayer.ClientLevel inspectionLevel;
    private static double lastCamX;
    private static double lastCamY;
    private static double lastCamZ;
    private static float lastYawDeg;
    private static float lastPixelsPerBlock;
    private static float lastOrthoPixelsPerBlock;
    private static float lastSpriteMinPixels;
    private static int lastWindowW;
    private static int lastWindowH;
    /** 锚点读数里最多列几个坐标（够门禁抽检用，别把日志撑爆）。 */
    private static final int MAX_ANCHORS = 24;

    /** 画不画人（{@code /worldbox view residents off}）。关掉时三档统计照算，只是不落笔 —— 取证时
     * 同一机位拍「有人的」和「没人的」两张，差出来的就是居民像素，也顺手当性能对照。 */
    private static boolean enabled = true;

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            releaseBatches();
            FAR_DOTS.release();
            dotRoster = null;
        } else {
            // 重新打开：下一帧按当前快照重建纸片批（缓存里那些顶点是关掉时没建的）
            cachedRoster = null;
        }
    }

    /** 活跃集里玩家皮肤 / 默认皮肤的总数（快照变化时算一次，每帧抄进 stat 里）。 */
    private static int skinTotalPlayer;
    private static int skinTotalDefault;

    public static int active() {
        return statActive;
    }

    public static int nearCount() {
        return statNear;
    }

    public static int midCount() {
        return statMid;
    }

    public static int skipped() {
        return statSkipped;
    }

    public static int playerSkinCount() {
        return statPlayerSkin;
    }

    public static int defaultSkinCount() {
        return statDefaultSkin;
    }

    /** 一行对账用的话，字段和工单 §4 的顺序一致。 */
    public static String statsLine() {
        return String.format(java.util.Locale.ROOT,
                "居民 活跃=%d 近景=%d 纸片=%d 跳过=%d 皮肤=玩家x%d/默认x%d",
                statActive, statNear, statMid, statSkipped, statPlayerSkin, statDefaultSkin);
    }

    /**
     * 俯瞰纸片的距离及屏幕锚点。近景始终为零。
     */
    public static String midDistanceLine() {
        String head;
        if (statMid <= 0) {
            head = "居民距离 纸片=0 远段=0 最近=- 最远=-";
        } else {
            // 俯瞰段 statMid 有值但没有逐人距离（未走近景分支），距离位输出 "-"，别打出 Float.MAX_VALUE。
            String nearest = statMidNearest == Float.MAX_VALUE ? "-" : String.format(java.util.Locale.ROOT, "%.0f", statMidNearest);
            String farthest = statMidFarthest > 0.0f ? String.format(java.util.Locale.ROOT, "%.0f", statMidFarthest) : "-";
            head = String.format(java.util.Locale.ROOT,
                    "居民距离 纸片=%d 远段=%d 最近=%s 最远=%s",
                    statMid, statMidFar, nearest, farthest);
        }
        return head + " " + anchorLine();
    }

    /**
     * 俯瞰段「居民点分布」读数：这批纸片分属几座城、每座城各多少人、一共多少点。
     *
     * <p>门禁用它证明俯瞰画面里的居民点<b>成批且跨城</b>。档位计数（{@code 纸片=N}）只能说明有多少人被
     * 分了档，说不出「是不是只有中央那一两个」—— 上一轮云端就是这么假过的：{@code 纸片=2} 也算过。
     * 每城人数是本帧真实画出来的 {@link View} 分组结果，不是估算。</p>
     */
    public static String overviewDistributionLine() {
        if (!lastFrameValid || lastViews == null || lastViews.length == 0) {
            return "居民分布 城=0 各城=- 点=0";
        }
        java.util.TreeMap<Integer, Integer> byCity = new java.util.TreeMap<>();
        for (View view : lastViews) {
            byCity.merge(view.cityId, 1, Integer::sum);
        }
        StringBuilder per = new StringBuilder();
        for (Integer count : byCity.values()) {
            if (per.length() > 0) {
                per.append('/');
            }
            per.append(count);
        }
        if (per.length() == 0) {
            per.append('-');
        }
        return "居民分布 城=" + byCity.size() + " 各城=" + per + " 点=" + lastViews.length;
    }

    /**
     * 上一帧「真会被着色器画出来、且落在视锥内」的纸片锚点（它们在世界里的投影点，设备像素）。
     *
     * <p>档位计数只说明有多少人被分了档，不说明他们在相机前面 / 屏幕上有没有像素；
     * 这条读数把每个纸片人的锚点投到屏幕坐标，门禁再拿「居民 off / on」两张图在这些锚点小窗里
     * 做差分 —— 有变化才叫画出来了。判定照抄 {@code sprite.vsh}：近景模型不算纸片，
     * 水平距离 {@code dxz < NearCullRadius} 的人着色器直接丢，不算。</p>
     */
    private static String anchorLine() {
        if (!lastFrameValid || lastViews == null || lastWindowW <= 0 || lastWindowH <= 0) {
            return "窗口=0x0 锚点=0:";
        }
        float[] basis = new float[4];
        SpriteMath.uprightBasis(lastYawDeg, basis);
        // 纸片贴地沿屏幕「上」方向铺 1.85 格（sprite.vsh：world.y = Anchor.y），锚点取纸片中间。
        final float mid = 0.925f * ResidentPresentation.SPRITE_SCALE;
        StringBuilder coords = new StringBuilder();
        int total = 0;
        int listed = 0;
        for (View v : lastViews) {
            SpriteMotion.Point feet = v.at(lastPositions);
            float dx = (float) (feet.x() - lastCamX);
            float dz = (float) (feet.z() - lastCamZ);
            float dy = (float) (feet.y() - lastCamY);
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float px = PERSON_HEIGHT * (lastOrthoPixelsPerBlock > 0 ? lastOrthoPixelsPerBlock
                    : lastPixelsPerBlock / Math.max(1.0f, dist));
            float scaledMid = mid * ResidentSpriteArt.scale(v.look.job) * Math.max(1, lastSpriteMinPixels / px);
            ANCHOR_PROBE.set(feet.x() + scaledMid * basis[2], feet.y(), feet.z() + scaledMid * basis[3], 1.0f);
            ANCHOR_PROBE.mul(LAST_MODEL_VIEW).mul(LAST_PROJECTION);
            float w = ANCHOR_PROBE.w;
            if (w <= 1.0e-4f) {
                continue;
            }
            float nx = ANCHOR_PROBE.x / w;
            float ny = ANCHOR_PROBE.y / w;
            float nz = ANCHOR_PROBE.z / w;
            if (nx < -1.0f || nx > 1.0f || ny < -1.0f || ny > 1.0f || nz < -1.0f || nz > 1.0f) {
                continue;
            }
            total++;
            if (listed < MAX_ANCHORS) {
                coords.append(' ').append(Math.round((nx * 0.5f + 0.5f) * lastWindowW))
                        .append(',').append(Math.round((1.0f - (ny * 0.5f + 0.5f)) * lastWindowH));
                listed++;
            }
        }
        return "窗口=" + lastWindowW + "x" + lastWindowH + " 锚点=" + total + ":" + coords;
    }

    // ---------------------------------------------------------------- 每帧缓存

    private static final ResidentSpritePositions POSITIONS = new ResidentSpritePositions();
    private static final Map<Integer, Integer> NATIVE_DRAWN = new HashMap<>();
    private static Set<Integer> cachedNative = Set.of();
    private static Set<Integer> cachedRepresented = Set.of();
    private static boolean cachedScene;
    private static long renderMillis;
    private static float renderPartial;
    private static final SpriteMotion.TickClock ANIMATION_CLOCK = new SpriteMotion.TickClock();
    private static Map<Integer, ResidentSpritePositions.Entry> cachedRoster;
    private static Map<Integer, ResidentSpritePositions.Live> cachedLive;
    private static List<SimSnapshot.CityInfo> cachedCities;
    private static List<SimSnapshot.PolityInfo> cachedPolities;
    private static boolean cachedOverview;
    private static long nextLookTick;
    private static View[] batchedViews;
    private static ResidentSprites.Tile[] batchedTiles;
    private static boolean batchedForIris;
    private static View[] views = new View[0];
    private static int entityViewCount;
    private static List<Batch> batches = List.of();
    private static final Batch FAR_DOTS = new Batch(null);
    private static Map<Integer, ResidentSpritePositions.Entry> dotRoster;
    private static Map<Integer, ResidentSpritePositions.Live> dotLive;
    private static int dotCap;
    private static Set<Integer> cachedDotNative = Set.of();

    private ResidentRenderer() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        NATIVE_DRAWN.clear();
        chosen = false;
        renderMillis = Util.getMillis();
        renderPartial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var level = Minecraft.getInstance().level;
        if (enabled && IrisCompat.active() && SandboxDimension.isSandbox(level)) {
            POSITIONS.acceptSceneSnapshot(level, SimClientState.snapshot());
        }
    }

    // 第一次实体绘制时相机才完成本帧的高度更新。此后锁定直到下一帧。
    private static ResidentPresentation presentation() {
        if (!chosen) {
            presentation = ResidentPresentation.choose(true, ViewPhase.overview(Minecraft.getInstance()),
                    SimClientState.snapshot() != null && (IrisCompat.active() || SpriteShaders.residentShader() != null));
            chosen = true;
        }
        return presentation;
    }

    public static boolean mapSprites() {
        return presentation() == ResidentPresentation.SPRITES;
    }

    @SubscribeEvent
    public static void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        var entity = event.getEntity();
        if (entity.level() != Minecraft.getInstance().level || !SandboxDimension.isSandbox(entity.level())) return;
        if (entity instanceof CreatureEntity && mapSprites()) {
            event.setCanceled(true);
        } else if (entity instanceof AbstractResident resident) {
            boolean tracked = resident.level().getEntity(resident.getId()) == resident;
            if (enabled && presentation().drawsEntity(tracked, IrisCompat.active() && POSITIONS.sceneRetired(resident))) return;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderLiving(RenderLivingEvent.Post<?, ?> event) {
        if (event.getEntity() instanceof AbstractResident resident && !IrisCompat.shadowPass()) {
            NATIVE_DRAWN.put(resident.getId(), resident.getResidentId());
        }
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ClientLevel && event.getEntity() instanceof AbstractResident) {
            POSITIONS.invalidateSceneLive();
        }
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ClientLevel && event.getEntity() instanceof AbstractResident) {
            POSITIONS.invalidateSceneLive();
        }
    }

    /** 地形合成完成后使用窗口像素绘制。锁定地图时传入每格的屏幕像素数。 */
    public static void frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                             int viewWidth, int viewHeight, float pixelScale, float lockedCanvasDensity) {
        frame(camera, modelView, projection, viewWidth, viewHeight, pixelScale, lockedCanvasDensity, null);
    }

    static void frameWithIris(RenderLevelStageEvent event, IrisSceneRenderer scene) {
        var window = Minecraft.getInstance().getWindow();
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -scene.camera.x, (float) -scene.camera.y, (float) -scene.camera.z);
        frame(event.getCamera(), modelView, event.getProjectionMatrix(),
                window.getWidth(), window.getHeight(), 1.0f, 0.0f, scene);
    }

    private static void frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                              int viewWidth, int viewHeight, float pixelScale, float lockedCanvasDensity,
                              IrisSceneRenderer scene) {
        resetStats();

        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        lastFrameValid = false;
        lastDotPositions = null;
        inspectionLevel = minecraft.level;
        if (snapshot == null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            releaseBatches();
            return;
        }
        statActive = snapshot.residents().size();

        if (presentation() != ResidentPresentation.SPRITES) {
            statNear = NATIVE_DRAWN.size();
            statActive = statNear;
            releaseBatches();
            return;
        }
        ResidentSpritePositions.Frame positions = sample(minecraft, snapshot, Util.getMillis(), scene != null);
        ensureViews(snapshot, positions, true, scene != null);
        statPlayerSkin = skinTotalPlayer;
        statDefaultSkin = skinTotalDefault;

        float pixelsPerBlock = SpriteMath.pixelsPerBlock(Math.max(1, viewHeight), FarTerrainClient.fovY(minecraft));
        float orthoPixelsPerBlock = 0.0f;
        if (lockedCanvasDensity > 0.0f) {
            orthoPixelsPerBlock = lockedCanvasDensity;
        } else if (FarTerrainClient.currentProjectionMode() == FarTerrainClient.ProjectionMode.ORTHO) {
            double viewHalfHeight = FarTerrainClient.viewHalfHeight(minecraft);
            if (viewHalfHeight > 0.0) {
                orthoPixelsPerBlock = (float) (viewHeight / (2.0 * viewHalfHeight));
            }
        }
        float spriteMinPixels = ResidentPresentation.minHeight(orthoPixelsPerBlock);
        float nearRadius = -1.0f;
        Vec3 cameraPos = camera.getPosition();
        statActive += entityViewCount;
        statMid = views.length;
        // 记下本帧的相机 / 视口，给 midDistanceLine() 现算可见锚点（只读快照值，不参与绘制）。
        LAST_MODEL_VIEW.set(modelView);
        LAST_PROJECTION.set(projection);
        lastViews = enabled ? views : new View[0];
        lastPositions = positions;
        lastCamX = cameraPos.x;
        lastCamY = cameraPos.y;
        lastCamZ = cameraPos.z;
        lastYawDeg = camera.getYRot();
        lastPixelsPerBlock = pixelsPerBlock;
        lastOrthoPixelsPerBlock = orthoPixelsPerBlock;
        lastSpriteMinPixels = spriteMinPixels;
        lastWindowW = minecraft.getWindow() == null ? 0 : minecraft.getWindow().getWidth();
        lastWindowH = minecraft.getWindow() == null ? 0 : minecraft.getWindow().getHeight();
        lastFrameValid = true;

        if (enabled) prepareBillboards(minecraft, camera, modelView, projection, positions, nearRadius, scene != null);
        var visible = new ArrayList<Batch>();
        MapSprites.collect(visible, minecraft.level, snapshot, positions, modelView, projection, scene != null);
        if (enabled) visible.addAll(batches);
        if (scene != null) {
            float[] basis = new float[4];
            SpriteMath.uprightBasis(camera.getYRot(), basis);
            for (Batch batch : visible) {
                batch.emit(scene, positions, basis, pixelsPerBlock, orthoPixelsPerBlock, spriteMinPixels);
            }
        } else {
            drawBillboards(camera, modelView, projection, pixelsPerBlock, nearRadius, true,
                    orthoPixelsPerBlock, spriteMinPixels, false, positions, visible);
        }
    }

    /** 纸片绘制：批已经按贴图分好，这里只设 uniform + 逐批画。 */
    private static void drawBillboards(Camera camera, Matrix4f modelView, Matrix4f projection,
                                       float pixelsPerBlock, float nearRadius, boolean overview,
                                       float orthoPixelsPerBlock, float spriteMinPixels, boolean boardCanvas,
                                        ResidentSpritePositions.Frame positions, List<Batch> visible) {
        if (visible.isEmpty()) {
            return;
        }
        ShaderInstance shader = SpriteShaders.residentShader();
        if (shader == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 cameraPos = camera.getPosition();
        float[] basis = new float[4];
        SpriteMath.uprightBasis(boardCanvas ? 180.0f : camera.getYRot(), basis);
        float yawCos = basis[3];
        float yawSin = -basis[2];

        // 仅俯瞰纸片走这里。高度决定屏幕位置，不再参与图标的前后顺序。
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        try {
            shader.safeGetUniform("CameraPos").set((float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);
            shader.safeGetUniform("YawCS").set(yawCos, yawSin);
            shader.safeGetUniform("PixelsPerBlock").set(pixelsPerBlock);
            // 着色器剔除只看近景半径（近于 nearRadius 的交给真模型）；像素阈值不再是丢弃条件，
            // 一律由 MinSpritePixels 抬到可读尺寸继续画（Item 294）。
            shader.safeGetUniform("NearCullRadius").set(overview ? -1.0f : nearRadius);
            shader.safeGetUniform("MinSpritePixels").set(spriteMinPixels);
            // 正交段按「一格投多少艺术像素」算，透视段留 0（着色器退回 /dist 公式）。
            shader.safeGetUniform("OrthoPixelsPerBlock").set(orthoPixelsPerBlock);
            setMotionUniforms(shader, positions, 0.0f);
            for (Batch batch : visible) {
                batch.draw(minecraft, modelView, projection, shader);
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static ResidentSpritePositions.Frame sample(Minecraft minecraft, SimSnapshot snapshot, long now,
                                                        boolean scene) {
        return POSITIONS.frame(minecraft.level, snapshot, renderMillis == 0 ? now : renderMillis,
                renderPartial, minecraft.isPaused(), scene);
    }

    private static void setMotionUniforms(ShaderInstance shader, ResidentSpritePositions.Frame frame,
                                          float dotSize) {
        shader.safeGetUniform("MotionClock").set(frame.seconds(), frame.partialTick());
        shader.safeGetUniform("DotSize").set(dotSize);
    }

    /** FAR 的居民点和纸片取同一份身份及轨迹。缩放改变点尺寸只改 uniform。 */
    public static int drawFarDots(SimSnapshot snapshot, Matrix4f modelView, Matrix4f projection,
                                  int footprint, int maxDots) {
        Minecraft minecraft = Minecraft.getInstance();
        ShaderInstance shader = SpriteShaders.residentShader();
        lastDotPositions = null;
        inspectionLevel = minecraft.level;
        if (!enabled || !mapSprites() || minecraft.level == null || shader == null) return 0;
        ResidentSpritePositions.Frame frame = sample(minecraft, snapshot, Util.getMillis(), false);
        lastDotPositions = frame;
        lastDotLimit = maxDots;
        if (dotRoster != frame.roster() || dotLive != frame.live() || dotCap != maxDots
                || !cachedDotNative.equals(NATIVE_DRAWN.keySet())) {
            Builder builder = new Builder(null);
            for (ResidentSpritePositions.Entry entry : frame.roster().values()) {
                if (builder.quads >= maxDots) break;
                ResidentSpritePositions.Live live = frame.live().get(entry.resident().id());
                if (live != null && live.entity().getCityId() == entry.resident().cityId()) {
                    if (!NATIVE_DRAWN.containsKey(live.entity().getId())) builder.dot(live.path(), true);
                } else if (entry.path() != null) {
                    builder.dot(entry.path(), false);
                }
            }
            for (var entry : frame.live().entrySet()) {
                if (builder.quads >= maxDots) break;
                if (!frame.roster().containsKey(entry.getKey()) && !NATIVE_DRAWN.containsKey(entry.getValue().entity().getId())) {
                    builder.dot(entry.getValue().path(), true);
                }
            }
            FAR_DOTS.upload(builder);
            dotRoster = frame.roster();
            dotLive = frame.live();
            cachedDotNative = Set.copyOf(NATIVE_DRAWN.keySet());
            dotCap = maxDots;
        }
        setMotionUniforms(shader, frame, footprint * 0.5f);
        FAR_DOTS.draw(minecraft, modelView, projection, shader);
        return FAR_DOTS.quads;
    }

    public static boolean showingSprites() {
        return chosen && presentation == ResidentPresentation.SPRITES;
    }

    /** 读取本帧可供点选的纸片和远景点。 */
    public static List<InspectionSprite> inspectionSprites(Minecraft minecraft) {
        if (!hasInspectionLevel(minecraft)) return List.of();
        if (lastDotPositions != null) {
            var frame = lastDotPositions;
            List<InspectionSprite> result = new ArrayList<>();
            findInspectionDot(frame, (id, path, entity) -> {
                result.add(inspectionDot(frame, id, path, entity));
                return null;
            });
            return result;
        }
        if (!lastFrameValid || lastPositions == null) return List.of();
        List<InspectionSprite> result = new ArrayList<>(lastViews.length + MapSprites.animals().size());
        for (var animal : MapSprites.animals()) result.add(inspectionAnimal(animal));
        // 仅点击时取本帧批序。不同贴图按批次、同一批按居民编号，和绘制完全同序。
        if (enabled && batchedViews == lastViews) {
            var ordered = new TreeMap<ResourceLocation, List<View>>();
            for (int i = 0; i < lastViews.length; i++) {
                var tile = batchedTiles[i];
                var view = lastViews[i];
                var texture = tile == null ? view.look.texture : tile.texture();
                ordered.computeIfAbsent(texture, key -> new ArrayList<>()).add(view);
            }
            for (var group : ordered.values()) for (View view : group) result.add(inspectionBillboard(view));
        }
        return result;
    }

    /** 读取本帧指定居民的纸片或远景点位置。 */
    public static InspectionSprite inspectionSprite(Minecraft minecraft, int residentId) {
        if (!enabled || !hasInspectionLevel(minecraft)) return null;
        if (lastDotPositions != null) {
            var frame = lastDotPositions;
            return findInspectionDot(frame, (id, path, entity) ->
                    id == residentId ? inspectionDot(frame, id, path, entity) : null);
        }
        if (!lastFrameValid || lastPositions == null) return null;
        for (View view : lastViews) {
            if (view.id() == residentId) return inspectionBillboard(view);
        }
        return null;
    }

    public static InspectionSprite inspectionCreature(Minecraft minecraft, int id, LivingEntity live) {
        if (!hasInspectionLevel(minecraft) || !lastFrameValid || lastPositions == null || lastDotPositions != null) return null;
        for (var animal : MapSprites.animals()) {
            if (live != null && animal.entity() == live || id > 0 && animal.id() == id) return inspectionAnimal(animal);
        }
        return null;
    }

    private static boolean hasInspectionLevel(Minecraft minecraft) {
        return minecraft.level != null && minecraft.level == inspectionLevel;
    }

    /** 只在点击时逆序检查已画出的分区，从最上层的矿石开始。 */
    public static SurfaceOre.Site pickOre(Minecraft minecraft, Predicate<InspectionSprite> hit) {
        if (!hasInspectionLevel(minecraft) || !lastFrameValid || lastDotPositions != null) return null;
        for (var region : MapSprites.visibleOres().reversed()) {
            for (var site : region.reversed()) {
                var feet = MapSprites.oreFeet(site);
                var tile = MapSprites.tile(site.ore());
                double unit = inspectionUnit(feet);
                if (hit.test(new InspectionSprite(0, null, null, feet.x(), feet.y(), feet.z(), false,
                        lastYawDeg, tile.width() * 0.5 * unit, 0, tile.height() * unit))) return site;
            }
        }
        return null;
    }

    private static InspectionSprite inspectionAnimal(CreatureDotSource.Animal animal) {
        var feet = lastPositions.feet(animal.path(), animal.live());
        var tile = MapSprites.tile(animal.species());
        double unit = inspectionUnit(feet);
        return new InspectionSprite(0, animal.entity(), animal.info(), feet.x(), feet.y(), feet.z(), false,
                lastYawDeg, tile.width() * 0.5 * unit, 0, tile.height() * unit);
    }

    private static InspectionSprite inspectionBillboard(View view) {
        SpriteMotion.Point feet = view.at(lastPositions);
        double unit = inspectionUnit(feet) * ResidentSpriteArt.scale(view.look().job());
        return new InspectionSprite(view.id(), view.entity(), null, feet.x(), feet.y(), feet.z(), false,
                lastYawDeg, 10 * unit, -unit, (ResidentSpriteArt.HEIGHT - 1) * unit);
    }

    private static double inspectionUnit(SpriteMotion.Point feet) {
        double dx = feet.x() - lastCamX, dy = feet.y() - lastCamY, dz = feet.z() - lastCamZ;
        double distance = Math.max(1, Math.sqrt(dx * dx + dy * dy + dz * dz));
        double pixels = PERSON_HEIGHT * (lastOrthoPixelsPerBlock > 0
                ? lastOrthoPixelsPerBlock : lastPixelsPerBlock / distance);
        return ResidentPresentation.pixelSize() * Math.max(1, lastSpriteMinPixels / Math.max(pixels, 0.0001));
    }

    private static InspectionSprite findInspectionDot(ResidentSpritePositions.Frame frame, InspectionDotVisitor visitor) {
        int remaining = lastDotLimit;
        for (ResidentSpritePositions.Entry entry : frame.roster().values()) {
            if (remaining <= 0) return null;
            int id = entry.resident().id();
            ResidentSpritePositions.Live live = frame.live().get(id);
            SpriteMotion.Path path = entry.path();
            AbstractResident entity = null;
            if (live != null && live.entity().getCityId() == entry.resident().cityId()) {
                entity = live.entity();
                if (cachedDotNative.contains(entity.getId())) continue;
                path = live.path();
            } else if (path == null) {
                continue;
            }
            remaining--;
            InspectionSprite match = visitor.visit(id, path, entity);
            if (match != null) return match;
        }
        for (var entry : frame.live().entrySet()) {
            if (remaining <= 0) return null;
            var live = entry.getValue();
            if (!frame.roster().containsKey(entry.getKey()) && !cachedDotNative.contains(live.entity().getId())) {
                remaining--;
                InspectionSprite match = visitor.visit(entry.getKey(), live.path(), live.entity());
                if (match != null) return match;
            }
        }
        return null;
    }

    private interface InspectionDotVisitor {
        InspectionSprite visit(int id, SpriteMotion.Path path, AbstractResident entity);
    }

    private static InspectionSprite inspectionDot(ResidentSpritePositions.Frame frame, int id,
                                                  SpriteMotion.Path path, AbstractResident entity) {
        SpriteMotion.Point feet = frame.feet(path, entity != null);
        return new InspectionSprite(id, entity, null, feet.x(), feet.y(), feet.z(), true, 0, 0, 0, 0);
    }

    public record InspectionSprite(int id, LivingEntity entity, SimSnapshot.CreatureInfo creature,
                                   double x, double y, double z, boolean dot,
                                   float yaw, double halfWidth, double bottom, double top) {}

    private static void ensureViews(SimSnapshot snapshot, ResidentSpritePositions.Frame frame, boolean overview,
                                    boolean scene) {
        long tick = Minecraft.getInstance().level.getGameTime();
        var identities = POSITIONS.sceneIdentities();
        Set<Integer> represented = scene ? identities.represented(NATIVE_DRAWN) : Set.of();
        if (cachedRoster == frame.roster() && cachedLive == frame.live() && cachedOverview == overview
                && cachedScene == scene && cachedRepresented.equals(represented) && cachedNative.equals(NATIVE_DRAWN.keySet())
                && snapshot.cities().equals(cachedCities) && snapshot.polities().equals(cachedPolities)
                && tick < nextLookTick) return;
        nextLookTick = tick + 20;
        cachedRoster = frame.roster();
        cachedLive = frame.live();
        cachedCities = snapshot.cities();
        cachedPolities = snapshot.polities();
        cachedOverview = overview;
        cachedScene = scene;
        cachedRepresented = represented;
        cachedNative = Set.copyOf(NATIVE_DRAWN.keySet());

        Map<Integer, CityLook> lookByCity = buildLooks(snapshot);
        List<View> out = new ArrayList<>(frame.roster().size() + (overview ? frame.live().size() : 0));
        for (ResidentSpritePositions.Entry entry : frame.roster().values()) {
            SimSnapshot.ResidentInfo resident = entry.resident();
            if (represented.contains(resident.id())) continue;
            CityLook city = lookByCity.get(resident.cityId());
            var live = frame.live().get(resident.id());
            if (live != null && live.entity().getCityId() == resident.cityId()) {
                if (!NATIVE_DRAWN.containsKey(live.entity().getId())) {
                    int tier = city == null ? live.entity().getCivilizationTier() : city.tier;
                    out.add(entityView(resident.id(), live, resident.job(), tier));
                }
                continue;
            }
            if (city != null && entry.path() != null) {
                out.add(new View(resident.id(), resident.cityId(), entry.path(),
                        city.forResident(resident.id(), resident.job(), resident.appearance()), null));
            }
        }
        entityViewCount = 0;
        for (var entry : frame.live().entrySet()) {
            int entityId = entry.getValue().entity().getId();
            if (frame.roster().containsKey(entry.getKey()) || represented.contains(entry.getKey())
                    || NATIVE_DRAWN.containsKey(entityId)) continue;
            var live = entry.getValue();
            AbstractResident resident = live.entity();
            ResidentJob job = SimSnapshot.ResidentInfo.appearanceJob(resident.getDuty(), resident.getJob());
            out.add(entityView(entry.getKey(), live, job, resident.getCivilizationTier()));
            entityViewCount++;
        }
        // 只有真身和名册合并时才需要排序。实体移入或移出追踪范围不改变同批前后顺序。
        if (entityViewCount != 0) out.sort(java.util.Comparator.comparingInt(View::id));
        skinTotalPlayer = 0;
        for (View view : out) if (view.look.playerSkin) skinTotalPlayer++;
        skinTotalDefault = out.size() - skinTotalPlayer;
        View[] next = out.toArray(View[]::new);
        if (!java.util.Arrays.equals(views, next)) views = next;
    }

    private static View entityView(int id, ResidentSpritePositions.Live live, ResidentJob job, int tier) {
        AbstractResident resident = live.entity();
        Look look = new CityLook(resident.getRaceProfile(), resident.getOwnerUuid(), tier).forResident(id, job, resident.getAppearance());
        return new View(id, resident.getCityId(), live.path(), look, resident);
    }

    private static Map<Integer, CityLook> buildLooks(SimSnapshot snapshot) {
        Map<Integer, CityLook> out = new HashMap<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = snapshot.polity(city.polityId());
            RaceProfile race = polity == null ? RaceProfile.HUMAN : RaceProfile.byKey(polity.race());
            out.put(city.id(), new CityLook(race, polity == null ? "" : polity.playerUuid(), city.tier()));
        }
        return out;
    }

    /** 同城的属主皮肤只查一次，离线居民用和近景相同的名册编号。 */
    private record CityLook(RaceProfile race, ResidentSkin.Skin owner, int tier) {
        CityLook(RaceProfile race, String uuid, int tier) {
            this(race, race.usesPlayerSkin() && !ResidentSkin.usesFallback(uuid) ? ResidentSprites.boundSkin(uuid) : null,
                    tier);
        }

        Look forResident(int id, ResidentJob job, ResidentAppearance appearance) {
            var era = ResidentSpriteArt.Era.forTier(tier);
            if (!race.usesPlayerSkin()) {
                return new Look(race.texture(), false, race == RaceProfile.SKELETON, false, job, era, appearance);
            }
            ResidentSkin.Skin skin = owner != null ? owner : ResidentSkin.forResident("", id);
            return new Look(skin.texture(), skin.slim(), false, skin.real(), job, era, appearance);
        }
    }

    // ---------------------------------------------------------------- 纸片顶点

    private static void prepareBillboards(Minecraft minecraft, Camera camera, Matrix4f modelView, Matrix4f projection,
                                          ResidentSpritePositions.Frame positions, float nearRadius, boolean forIris) {
        SimSnapshot snapshot = SimClientState.snapshot();
        boolean running = !minecraft.isPaused() && snapshot != null
                && snapshot.phase() == SimSnapshot.PHASE_RUNNING && snapshot.speed() > 0;
        double tick = minecraft.level.getGameTime() + (double) positions.partialTick();
        ResidentSprites.beginFrame(minecraft.level, ANIMATION_CLOCK.advance(tick, running), camera.getYRot());
        Vec3 eye = camera.getPosition();
        ResidentSprites.Tile[] tiles = new ResidentSprites.Tile[views.length];
        Vector4f clip = new Vector4f();
        for (int i = 0; i < views.length; i++) {
            View view = views[i];
            SpriteMotion.Point feet = view.at(positions);
            double dx = feet.x() - eye.x, dz = feet.z() - eye.z;
            float distance = (float) Math.sqrt(eye.distanceToSqr(feet.x(), feet.y(), feet.z()));
            if (distance >= MID_FAR_MIN_DIST) {
                statMidFar++;
                statMidNearest = Math.min(statMidNearest, distance);
                statMidFarthest = Math.max(statMidFarthest, distance);
            }
            if (nearRadius > 0.0f && dx * dx + dz * dz < nearRadius * nearRadius) continue;
            clip.set(feet.x(), feet.y(), feet.z(), 1.0f).mul(modelView).mul(projection);
            if (clip.w <= 0.0f || Math.abs(clip.x) > clip.w * 1.15f || Math.abs(clip.y) > clip.w * 1.15f) continue;
            Look look = view.look;
            tiles[i] = ResidentSprites.frame(view.id, feet.x(), feet.z(), look.texture, look.slim,
                    look.skeleton, look.job, look.era, view.entity, positions.partialTick(), look.appearance);
        }
        if (batchedForIris == forIris && batchedViews == views && java.util.Arrays.equals(batchedTiles, tiles)) return;
        rebuildBatches(tiles, forIris);
        batchedViews = views;
        batchedTiles = tiles;
        batchedForIris = forIris;
    }

    private static void rebuildBatches(ResidentSprites.Tile[] tiles, boolean forIris) {
        // 批次按纹理固定排序，避免某个首先出现的居民走出画面时整批交换顺序。
        Map<ResourceLocation, Builder> builders = new TreeMap<>();
        for (int i = 0; i < views.length; i++) {
            View view = views[i];
            ResidentSprites.Tile tile = tiles[i];
            if (tile == null) {
                drawParts(view, builders, forIris);
            } else {
                float p = ResidentPresentation.pixelSize() * ResidentSpriteArt.scale(view.look.job);
                // 投影下限按成人计算，幼儿在俯瞰放大时仍保留身高差。
                builders.computeIfAbsent(tile.texture(), texture -> new Builder(texture, forIris)).quad(view.path, view.entity != null,
                        -10 * p, 10 * p, -p, (ResidentSpriteArt.HEIGHT - 1) * p,
                        tile.u0(), tile.v0(), tile.u1(), tile.v1(), PERSON_HEIGHT);
            }
        }
        List<Batch> next = new ArrayList<>(builders.size());
        for (Map.Entry<ResourceLocation, Builder> entry : builders.entrySet()) {
            Builder builder = entry.getValue();
            if (builder.quads == 0) {
                continue;
            }
            next.add(builder.bake(entry.getKey()));
        }
        releaseBatches();
        batches = List.copyOf(next);
    }

    /** 一个人的纸片：往对应贴图的批里塞若干正面四边形（原版皮肤 UV 布局）。 */
    private static void drawParts(View view, Map<ResourceLocation, Builder> builders, boolean forIris) {
        Look look = view.look;
        float s = ResidentPresentation.SPRITE_SCALE * ResidentSpriteArt.scale(look.job);
        boolean live = view.entity != null;
        boolean armored = look.job == ResidentJob.WARRIOR && look.era != ResidentSpriteArt.Era.HIDE;
        Builder skin = builders.computeIfAbsent(look.texture, texture -> new Builder(texture, forIris));
        skin.quad(view.path, live, -0.25f * s, 0.25f * s, 1.30f * s, 1.80f * s, 8, 8, 16, 16, PERSON_HEIGHT);
        Builder body = armored ? builders.computeIfAbsent(IRON_LAYER_1, texture -> new Builder(texture, forIris)) : skin;
        Builder legs = armored ? builders.computeIfAbsent(IRON_LAYER_2, texture -> new Builder(texture, forIris)) : skin;
        body.quad(view.path, live, -0.25f * s, 0.25f * s, 0.65f * s, 1.35f * s, 20, 20, 28, 32, PERSON_HEIGHT);
        boolean bone = look.skeleton && !armored;
        int arm = bone ? 2 : look.slim && !armored ? 3 : 4;
        int leg = bone ? 2 : 4;
        int armU = bone ? 42 : 44;
        int limbV = bone ? 18 : 20;
        float cuff = 0.25f + arm * 0.05f;
        float boot = 0.02f + leg * 0.055f;
        body.quad(view.path, live, -cuff * s, -0.25f * s, 0.65f * s, 1.35f * s, armU, limbV, armU + arm, limbV + 12, PERSON_HEIGHT);
        legs.quad(view.path, live, -boot * s, -0.02f * s, 0, 0.70f * s, leg, limbV, leg * 2, limbV + 12, PERSON_HEIGHT);
        if (look.skeleton || armored) {
            // 32 像素高的经典贴图左右肢共用同一个区域。
            body.quad(view.path, live, 0.25f * s, cuff * s, 0.65f * s, 1.35f * s, armU + arm, limbV, armU, limbV + 12, PERSON_HEIGHT);
            legs.quad(view.path, live, 0.02f * s, boot * s, 0, 0.70f * s, leg * 2, limbV, leg, limbV + 12, PERSON_HEIGHT);
        } else {
            body.quad(view.path, live, 0.25f * s, cuff * s, 0.65f * s, 1.35f * s, 36, 52, 36 + arm, 64, PERSON_HEIGHT);
            legs.quad(view.path, live, 0.02f * s, boot * s, 0, 0.70f * s, 20, 52, 24, 64, PERSON_HEIGHT);
        }
    }

    // ---------------------------------------------------------------- 生命周期 / 统计

    public static void clearStats() {
        resetStats();
        lastFrameValid = false;
    }


    private static void resetStats() {
        statActive = 0;
        statNear = 0;
        statMid = 0;
        statSkipped = 0;
        statPlayerSkin = 0;
        statDefaultSkin = 0;
        statMidFar = 0;
        statMidNearest = Float.MAX_VALUE;
        statMidFarthest = 0.0f;
    }

    /** 换世界 / 重进时把批和缓存扔掉（下一次 frame 重建）。 */
    public static void reset() {
        releaseBatches();
        MapSprites.reset();
        ResidentSprites.reset();
        nextLookTick = 0;
        views = new View[0];
        chosen = false;
        POSITIONS.reset();
        NATIVE_DRAWN.clear();
        cachedNative = Set.of();
        cachedRepresented = Set.of();
        cachedDotNative = Set.of();
        ANIMATION_CLOCK.reset();
        PixelDotLayer.reset();
        cachedRoster = null;
        cachedLive = null;
        cachedCities = null;
        cachedPolities = null;
        lastPositions = null;
        lastDotPositions = null;
        inspectionLevel = null;
        dotRoster = null;
        dotLive = null;
        FAR_DOTS.release();
        entityViewCount = 0;
        resetStats();
    }

    private static void releaseBatches() {
        for (Batch batch : batches) {
            batch.release();
        }
        batches = List.of();
        batchedViews = null;
        batchedTiles = null;
    }

    // ---------------------------------------------------------------- 数据结构

    private record Look(ResourceLocation texture, boolean slim, boolean skeleton, boolean playerSkin,
                        ResidentJob job, ResidentSpriteArt.Era era, ResidentAppearance appearance) {}
    private record View(int id, int cityId, SpriteMotion.Path path, Look look, AbstractResident entity) {
        SpriteMotion.Point at(ResidentSpritePositions.Frame frame) {
            return frame.feet(path, entity != null);
        }
    }

    /** 一张贴图的纸片批。 */
    static final class Batch {
        private final ResourceLocation textureId;
        private VertexBuffer buffer;
        private Builder irisVertices;
        private int quads;

        Batch(ResourceLocation textureId) {
            this.textureId = textureId;
        }

        void upload(Builder builder) {
            release();
            quads = builder.quads;
            if (quads == 0) {
                return;
            }
            int vertexCount = builder.vertices;
            int stride = SpriteFormat.RESIDENT_FORMAT.getVertexSize();
            ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertexCount * stride));
            ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, quads * 24));
            ByteBufferBuilder.Result vertexResult;
            ByteBufferBuilder.Result indexResult;
            try {
                long pointer = vertexBuilder.reserve(vertexCount * stride);
                for (int i = 0; i < vertexCount * SpriteFormat.RESIDENT_FLOATS; i++) {
                    MemoryUtil.memPutFloat(pointer + i * 4L, builder.data[i]);
                }
                vertexResult = vertexBuilder.build();

                long indexPointer = indexBuilder.reserve(quads * 24);
                for (int i = 0; i < quads * 6; i++) {
                    MemoryUtil.memPutInt(indexPointer + i * 4L, builder.indices[i]);
                }
                indexResult = indexBuilder.build();
            } catch (RuntimeException e) {
                vertexBuilder.close();
                indexBuilder.close();
                throw e;
            }

            MeshData.DrawState drawState = new MeshData.DrawState(SpriteFormat.RESIDENT_FORMAT,
                    vertexCount, quads * 6, VertexFormat.Mode.QUADS, VertexFormat.IndexType.INT);
            MeshData mesh = new MeshData(vertexResult, drawState);
            VertexBuffer created = new VertexBuffer(VertexBuffer.Usage.STATIC);
            created.bind();
            created.upload(mesh);
            created.uploadIndexBuffer(indexResult);
            VertexBuffer.unbind();
            mesh.close();
            indexResult.close();
            vertexBuilder.close();
            indexBuilder.close();
            buffer = created;
        }

        void draw(Minecraft minecraft, Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
            if (buffer == null || quads == 0) {
                return;
            }
            // 采样器名必须叫 SpriteMap（和 sprite.fsh 对上），理由见 FarSpriteRenderer
            if (textureId != null) {
                shader.setSampler(FarSpriteRenderer.SAMPLER, minecraft.getTextureManager().getTexture(textureId));
            }
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
            VertexBuffer.unbind();
        }

        void emit(IrisSceneRenderer scene, ResidentSpritePositions.Frame frame, float[] basis,
                  float perspective, float ortho, float minPixels) {
            if (irisVertices == null) return;
            VertexConsumer out = scene.cutout(textureId);
            float[] data = irisVertices.data;
            for (int quad = 0; quad < irisVertices.quads; quad++) {
                int start = quad * 4 * SpriteFormat.RESIDENT_FLOATS;
                SpriteMotion.Path path = irisVertices.irisMotion.get(quad);
                SpriteMotion.Point feet = frame.feet(path, data[start + 2] < 0);
                if (!scene.visible(feet.x(), feet.y(), feet.z())) continue;
                float distance = (float) Math.max(1, Math.sqrt(scene.camera.distanceToSqr(feet.x(), feet.y(), feet.z())));
                float pixels = data[start + 8] * (ortho > 0 ? ortho : perspective / distance);
                float scale = Math.max(1, minPixels / Math.max(pixels, 0.0001f));
                for (int corner = 0; corner < 4; corner++) {
                    int at = start + corner * SpriteFormat.RESIDENT_FLOATS;
                    float right = data[at] * scale;
                    float up = data[at + 1] * scale;
                    scene.vertex(out, feet.x() + right * basis[0] + up * basis[2], feet.y(),
                            feet.z() + right * basis[1] + up * basis[3], 0xffffffff, data[at + 3], data[at + 4]);
                }
            }
        }

        void release() {
            irisVertices = null;
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            quads = 0;
        }
    }

    /** 纸片顶点攒批器：UV 按像素给（0..64），Position 是图内「右 / 上」（世界方向由着色器按相机 yaw 算）。 */
    static final class Builder {
        private float[] data = new float[SpriteFormat.RESIDENT_FLOATS * 4 * 256];
        private int[] indices = new int[6 * 256];
        private int vertices;
        private int quads;
        private final int textureHeight;
        private final List<SpriteMotion.Path> irisMotion;

        Batch bake(ResourceLocation texture) {
            Batch batch = new Batch(texture);
            if (irisMotion != null) batch.irisVertices = this;
            else batch.upload(this);
            return batch;
        }

        Builder(ResourceLocation texture) {
            this(texture, false);
        }

        Builder(ResourceLocation texture, boolean forIris) {
            irisMotion = forIris ? new ArrayList<>() : null;
            textureHeight = IRON_LAYER_1.equals(texture) || IRON_LAYER_2.equals(texture)
                    || RaceProfile.SKELETON.texture().equals(texture) ? 32 : SKIN_SIZE;
        }

        void quad(SpriteMotion.Path path, boolean live, float x0, float x1, float y0, float y1,
                  float u0, float v0, float u1, float v1, float blocks) {
            if (irisMotion != null) irisMotion.add(path);
            ensure(1);
            int base = vertices;
            float nu0 = u0 / SKIN_SIZE;
            float nu1 = u1 / SKIN_SIZE;
            float nv0 = v0 / textureHeight;
            float nv1 = v1 / textureHeight;
            // TL / BL / BR / TR
            vertex(base, x0, y1, nu0, nv0, path, live, blocks);
            vertex(base + 1, x0, y0, nu0, nv1, path, live, blocks);
            vertex(base + 2, x1, y0, nu1, nv1, path, live, blocks);
            vertex(base + 3, x1, y1, nu1, nv0, path, live, blocks);

            int indexBase = quads * 6;
            indices[indexBase] = base;
            indices[indexBase + 1] = base + 1;
            indices[indexBase + 2] = base + 2;
            indices[indexBase + 3] = base + 2;
            indices[indexBase + 4] = base + 3;
            indices[indexBase + 5] = base;
            vertices += 4;
            quads++;
        }

        void dot(SpriteMotion.Path path, boolean live) {
            quad(path, live, -1, 1, -1, 1, 0, 0, 0, 0, 1);
        }

        private void vertex(int index, float right, float up, float u, float v,
                            SpriteMotion.Path path, boolean live, float blocks) {
            int offset = index * SpriteFormat.RESIDENT_FLOATS;
            data[offset] = right;
            data[offset + 1] = up;
            data[offset + 2] = live ? -1.0f : path.endAt();
            data[offset + 3] = u;
            data[offset + 4] = v;
            point(offset + 5, path.start(), blocks);
            point(offset + 9, path.turn(), path.startAt());
            point(offset + 13, path.end(), path.turnAt());
        }

        private void point(int at, SpriteMotion.Point point, float w) {
            data[at] = point.x();
            data[at + 1] = point.y();
            data[at + 2] = point.z();
            data[at + 3] = w;
        }

        private void ensure(int extraQuads) {
            int needVertices = (quads + extraQuads) * 4;
            if (needVertices * SpriteFormat.RESIDENT_FLOATS > data.length) {
                int size = data.length;
                while (needVertices * SpriteFormat.RESIDENT_FLOATS > size) {
                    size *= 2;
                }
                data = java.util.Arrays.copyOf(data, size);
            }
            if ((quads + extraQuads) * 6 > indices.length) {
                int size = indices.length;
                while ((quads + extraQuads) * 6 > size) {
                    size *= 2;
                }
                indices = java.util.Arrays.copyOf(indices, size);
            }
        }
    }
}
