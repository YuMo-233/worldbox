package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;

import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.VillagerModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 居民渲染（A2）：把快照里的活跃居民画出来，三档 LOD。
 *
 * <h2>三档怎么分</h2>
 * <ul>
 *   <li><b>近景</b>：相机到人 ≤ 96 格，<b>并且</b>人（1.8 格高）在艺术缓冲上有 ≥ 24 像素 ——
 *       画原版生物外形（玩家王国用玩家皮肤 + {@link PlayerModel}，AI 城用 {@link VillagerModel}，
 *       士兵外面套一层铁盔甲）。画在主画面原生分辨率上。</li>
 *   <li><b>中档</b>：不够近景，但屏幕高度 ≥ 2 像素 —— 画皮肤正面纸片（billboard，始终面向相机）。
 *       纸片走 {@code SandboxPixelRenderer} 的艺术分辨率缓冲，和精灵层同一遍，不许直接画主画面。</li>
 *   <li><b>远处 / 俯瞰</b>：屏幕高度 &lt; 2 像素的一律交给纸片档（着色器抬到 2 艺术像素），
 *       不再整批跳过 —— 近景里 231 格以外也有邻居在走；<b>正交俯瞰段整盘都画成皮肤纸片</b>
 *       （Item 110「俯瞰段同一批人显示成用皮肤渲染的纸片」）—— 人只有一两个艺术像素，所以
 *       {@code sprite.vsh} 按锚点把纸片放大到 {@link #OVERVIEW_MIN_PIXELS}，剔除也整段关掉。
 *       数据是「快照名册 ∪ 相机附近的居民实体」：快照里还没有的人（指令召的、刚实体化的）
 *       在俯瞰段同样不能凭空消失。</li>
 * </ul>
 *
 * <h2>两个入口</h2>
 * <ol>
 *   <li>{@link #frame}：由 {@code SandboxPixelRenderer} 在精灵层之后调，画中档纸片
 *       （此时艺术缓冲还绑着，纸片天然进像素管线）；顺带把这一帧的三档人数算成统计。</li>
 *   <li>{@link #onRenderLevelStage}：{@link RenderLevelStageEvent.Stage#AFTER_ENTITIES} 的
 *       {@link EventPriority#LOWEST}，排在远景合成的 composite 之后，画近景模型（主画面原生分辨率，
 *       深度来自 composite 写回的远景深度）。</li>
 * </ol>
 *
 * <h2>性能</h2>
 * 每帧只为活跃集（快照里最多 256 人）算距离与档位，一个对象都不分配；
 * 纸片顶点只在<b>快照 / 高度图 / 皮肤分配</b>变化时重建，相机转动不重建（纸片朝向由顶点着色器按相机
 * yaw 现算，见 {@code sprite.vsh}）。
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ResidentRenderer {

    /** 近景半径（格）：和 ADR 0018 的活跃半径同一个数。 */
    public static final float NEAR_RADIUS = 96.0f;
    /** 近景最低屏幕高度（艺术缓冲像素）。 */
    public static final float NEAR_MIN_PIXELS = 24.0f;
    /**
     * 中档最低屏幕高度（艺术缓冲像素）：纸片最小画到这么大。
     *
     * <p>Item 294 从 6 压到 2：6 像素时 1.8 格高的人在 771 像素/格（1080p 透视口径）下只能看到
     * 231 格，再远整批 {@code statSkipped}，近景远处就「有房无人」。压到 2 之后可见距离约三倍，
     * 剩下比 2 像素还小的由 {@code MinSpritePixels} 抬到这个数继续画，不再跳过。</p>
     */
    public static final float MID_MIN_PIXELS = 2.0f;
    /**
     * 俯瞰档纸片的最低投影尺寸（艺术缓冲像素，口径同 {@code sprite.vsh} 的 {@code px}）。
     *
     * <p>俯瞰相机离地 120+ 格时，一个人只有一两个艺术像素；直接按真实尺寸画就是脏点。
     * 俯瞰段把 {@code MinSpritePixels} 设成这个数，顶点着色器按锚点（脚底）等比放大，
     * 画面上读作「一张皮肤纸片」。正交段 {@code px} 由 {@code OrthoPixelsPerBlock} 算（不含
     * {@code / dist}），放大后的高度就恒等于这个数，<b>不再随距离变化</b>（Item 294）。
     * 854×480、像素档 4 的门禁机位下正好 16 屏幕像素，和旧口径的期望值一致。</p>
     */
    public static final float OVERVIEW_MIN_PIXELS = 4.0f;
    /**
     * 俯瞰档纸片的目标屏幕尺寸（设备像素）：正交段按 {@code pixelScale} 反算艺术像素，
     * 结果钉在 3–5 屏幕像素之间（{@link #OVERVIEW_MIN_PIXELS} 是下限，{@link #OVERVIEW_MAX_PIXELS} 是上限）。
     */
    public static final float OVERVIEW_TARGET_DEVICE_PX = 4.0f;
    /** 俯瞰档纸片的尺寸上限（艺术像素）：缩到最远也不许比这更大，纸片永远比同屏房子小一大圈。 */
    public static final float OVERVIEW_MAX_PIXELS = 8.0f;
    /** 俯瞰档扫实体居民的半径（格）：和快照活跃半径同一个数，更远的本来也不在快照里。 */
    private static final double ENTITY_SCAN_RADIUS = 96.0d;
    /** 实体居民位置的变化检测量化（格）：小于这个的抖动不重建纸片批。 */
    private static final double ENTITY_STAMP_STEP = 0.25d;
    /** 实体居民重扫的最小间隔（毫秒）：实体走路时别每帧都重扫 + 重传顶点。 */
    private static final long ENTITY_SCAN_MILLIS = 250L;
    /** 人物的世界高度（格）：判屏幕大小、给纸片当过尺寸用（和玩家碰撞箱一样高）。 */
    public static final float PERSON_HEIGHT = 1.8f;

    /**
     * 「远处纸片」的距离下限（格）。854×480、像素档 4 的机位下，旧 6 像素阈值约只画到 26 格，
     * 压到 2 像素后可见距离被活跃半径（96 格）封顶；≥30 格起算「近景远处」的人。
     */
    public static final float MID_FAR_MIN_DIST = 30.0f;

    private static final float LIFT = 0.03f;
    private static final int SKIN_SIZE = 64;

    private static final ResourceLocation VILLAGER_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/villager/villager.png");
    private static final ResourceLocation ZOMBIE_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");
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
    private static boolean lastFrameOverview = true;
    private static View[] lastViews;
    private static double lastCamX;
    private static double lastCamY;
    private static double lastCamZ;
    private static float lastYawDeg;
    private static float lastPixelsPerBlock;
    private static float lastNearRadius;
    private static int lastWindowW;
    private static int lastWindowH;
    /** 末帧画布是不是世界锁死（画布坐标 = 棋盘坐标，屏幕位置还要过合成里的相机平移 / yaw / 缩放）。 */
    private static boolean lastFrameLockedCanvas;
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
            NEAR.clear();
            releaseBatches();
        } else {
            // 重新打开：下一帧按当前快照重建纸片批（缓存里那些顶点是关掉时没建的）
            cachedSnapshot = null;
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
     * 中档纸片的距离读数：纸片总数、其中 ≥{@link #MID_FAR_MIN_DIST} 格的人数、这批纸片到相机的最近 / 最远距离。
     *
     * <p>近景（透视）段的纸片是贴地四边形，低俯角下几乎看成一条线，靠像素差分会把云 / 水面这类
     * 自己会动的背景当成「人」。这条读数直接来自渲染器逐人的档位判定 —— 报出来的人就是这一帧
     * 真地交给纸片档画的人，动画背景造不出这个数，故门禁用它证明「近景远处还有人」。</p>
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
        if (!lastFrameValid || !lastFrameOverview || lastViews == null || lastViews.length == 0) {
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
        if (!lastFrameValid || lastFrameOverview || lastViews == null || lastWindowW <= 0 || lastWindowH <= 0) {
            return "窗口=0x0 锚点=0:";
        }
        if (lastFrameLockedCanvas) {
            // 世界锁死画布投出来的是棋盘像素，屏幕上还要经 sandbox_post.fsh 的相机平移 / yaw / 缩放合成
            // （见 SandboxPixelRenderer.LockedUv）。这里不复刻那套映射，宁可报「没有锚点」也不报错的窗口坐标；
            // 取证机位都在近景段（画布 = 屏幕 / 像素档，直接映射成立），不受影响。
            return "窗口=0x0 锚点=0:";
        }
        float[] basis = new float[4];
        SpriteMath.uprightBasis(lastYawDeg, basis);
        // 纸片贴地沿屏幕「上」方向铺 1.85 格（sprite.vsh：world.y = Anchor.y），锚点取纸片中间。
        final float mid = 0.925f;
        StringBuilder coords = new StringBuilder();
        int total = 0;
        int listed = 0;
        for (View v : lastViews) {
            float dx = (float) (v.x - lastCamX);
            float dz = (float) (v.z - lastCamZ);
            float dy = (float) (v.feetY - lastCamY);
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float px = lastPixelsPerBlock * PERSON_HEIGHT / Math.max(1.0f, dist);
            if (dist <= lastNearRadius && px >= NEAR_MIN_PIXELS) {
                continue;
            }
            if (Math.sqrt(dx * dx + dz * dz) < lastNearRadius) {
                continue;
            }
            ANCHOR_PROBE.set(v.x + mid * basis[2], v.feetY, v.z + mid * basis[3], 1.0f);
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

    // ---------------------------------------------------------------- 模型（懒烘焙）

    private static EntityModelSet bakedFrom;
    private static PlayerModel<LivingEntity> wideModel;
    private static PlayerModel<LivingEntity> slimModel;
    private static VillagerModel<Entity> villagerModel;
    private static HumanoidModel<LivingEntity> innerArmorModel;
    private static HumanoidModel<LivingEntity> outerArmorModel;

    // ---------------------------------------------------------------- 每帧缓存

    private static SimSnapshot cachedSnapshot;
    private static long cachedHeightmapStamp = Long.MIN_VALUE;
    private static long cachedEntityStamp = Long.MIN_VALUE;
    private static boolean viewsBuilt;

    /** 活跃居民 + 这一档的外观；只在快照/高度图/实体集合变化时重建。 */
    private static View[] views = new View[0];

    /** 俯瞰段额外画出来的「只有实体、快照里还没有」的人数（只用于统计对账）。 */
    private static int entityViewCount;

    /** 上一次扫到的实体居民 + 扫描时间 + 指纹（{@link #ENTITY_SCAN_MILLIS} 一次）。 */
    private static List<AbstractResident> scannedResidents = List.of();
    private static long scannedAt = Long.MIN_VALUE;
    private static long scannedStamp = Long.MIN_VALUE;

    /** 纸片批：一张贴图一批（皮肤 / 村民 / 铁盔甲）。 */
    private static List<Batch> batches = List.of();

    /** 近景这一帧要画的清单（原地复用，不分配）。 */
    private static final List<Near> NEAR = new ArrayList<>();

    private ResidentRenderer() {}

    // ---------------------------------------------------------------- 入口一：中档纸片（艺术缓冲）

    /**
     * 画中档纸片 + 算三档统计。必须在艺术缓冲（或直画路径的主缓冲）绑着的时候调用。
     *
     * @param viewWidth  / {@code viewHeight} 这一遍渲染的画布尺寸（像素管线开着时是艺术分辨率）
     * @param pixelScale 一个艺术像素等于几个屏幕像素（直画路径传 1）
     * @param lockedCanvasDensity 世界锁死画布的密度（一格几个画布像素，棋盘投影恒为 1）；
     *        &gt;0 时正交纸片口径直接用它，不再从 {@code viewHeight / 2×视野半高} 反算 —— 锁死画布是
     *        1 画布像素 = 1 格，按相机半高反算会多出 {@code boardSize/(2×视野半高)} 倍。透视 / 非锁死传 0。
     */
    public static void frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                             int viewWidth, int viewHeight, float pixelScale, float lockedCanvasDensity) {
        NEAR.clear();
        resetStats();

        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        lastFrameValid = false;
        if (snapshot == null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            releaseBatches();
            return;
        }
        List<SimSnapshot.ResidentInfo> residents = snapshot.residents();
        statActive = residents.size();

        float seamRadius = SeamMask.radiusInBlocks(minecraft.options.renderDistance().get());
        ViewState.Snapshot view = ViewState.get().snapshot(Util.getMillis(), seamRadius);
        boolean overview = view.progress() >= 1.0f;

        ensureViews(snapshot, minecraft.level, overview, Util.getMillis(), camera.getPosition());
        statPlayerSkin = skinTotalPlayer;
        statDefaultSkin = skinTotalDefault;
        if (views.length == 0) {
            lastFrameValid = false;
            releaseBatches();
            return;
        }

        float pixelsPerBlock = SpriteMath.pixelsPerBlock(Math.max(1, viewHeight), FarTerrainClient.fovY(minecraft));
        // 正交段「一格投多少艺术像素」= 画布高 / (2 × 正交视野半高)。透视段传 0，让着色器走原公式。
        // 这两个数一起把俯瞰纸片钉成固定屏幕尺寸（3–5 设备像素），不再随距离放大。
        float orthoPixelsPerBlock = 0.0f;
        if (lockedCanvasDensity > 0.0f) {
            orthoPixelsPerBlock = lockedCanvasDensity;
        } else if (FarTerrainClient.currentProjectionMode() == FarTerrainClient.ProjectionMode.ORTHO) {
            double viewHalfHeight = FarTerrainClient.viewHalfHeight(minecraft);
            if (viewHalfHeight > 0.0) {
                orthoPixelsPerBlock = (float) (viewHeight / (2.0 * viewHalfHeight));
            }
        }
        float overviewMinPixels = Math.max(OVERVIEW_MIN_PIXELS,
                OVERVIEW_TARGET_DEVICE_PX / Math.max(pixelScale, 0.05f));
        overviewMinPixels = Math.min(overviewMinPixels, Math.max(OVERVIEW_MIN_PIXELS, OVERVIEW_MAX_PIXELS));
        float spriteMinPixels = overview ? overviewMinPixels : MID_MIN_PIXELS;
        // 近景半径：人缩到 NEAR_MIN_PIXELS 以下的距离。屏幕越高这个半径越大，所以和 96 格取小 ——
        // 「近景」两个条件（≤96 格 且 ≥24 px）等价于「距相机 ≤ 这个半径」。
        float nearRadius = Math.min(NEAR_RADIUS,
                pixelsPerBlock * PERSON_HEIGHT / Math.max(1.0f, NEAR_MIN_PIXELS));
        Vec3 cameraPos = camera.getPosition();

        if (!overview) {
            for (View resident : views) {
                float dx = (float) (resident.x - cameraPos.x);
                float dz = (float) (resident.z - cameraPos.z);
                float dy = (float) (resident.feetY - cameraPos.y);
                float distSq = dx * dx + dy * dy + dz * dz;
                float dist = (float) Math.sqrt(distSq);
                float px = pixelsPerBlock * PERSON_HEIGHT / Math.max(1.0f, dist);
                float dxz = (float) Math.sqrt(dx * dx + dz * dz);
                if (dist <= nearRadius && px >= NEAR_MIN_PIXELS) {
                    statNear++;
                    if (enabled) {
                        NEAR.add(resident.near());
                    }
                } else if (dxz < nearRadius) {
                    // 照着色器口径算：sprite.vsh 对水平距离 < NearCullRadius 的纸片直接丢顶点（不出像素）。
                    // 三维距离看着远（头顶上下方的）、水平却还在近景圈里的这种人，记跳过而不是纸片。
                    statSkipped++;
                } else {
                    // Item 294：比 2 像素还小的人不再整批丢掉，交给纸片档（MinSpritePixels 抬到 2 像素）继续画。
                    statMid++;
                    if (dist >= MID_FAR_MIN_DIST) {
                        statMidFar++;
                    }
                    if (dist < statMidNearest) {
                        statMidNearest = dist;
                    }
                    if (dist > statMidFarthest) {
                        statMidFarthest = dist;
                    }
                }
            }
        } else {
            // 俯瞰段：这一批人（快照名册 + 实体居民）全部画成皮肤纸片，由顶点着色器放大到看得见。
            // 「活跃」把只存在于实体层的人也算进来，A = 近景 + 纸片 + 跳过 这个对账关系保持不变。
            statActive += entityViewCount;
            statMid = views.length;
            statSkipped = 0;
        }

        // 记下本帧的相机 / 视口，给 midDistanceLine() 现算可见锚点（只读快照值，不参与绘制）。
        LAST_MODEL_VIEW.set(modelView);
        LAST_PROJECTION.set(projection);
        lastViews = views;
        lastCamX = cameraPos.x;
        lastCamY = cameraPos.y;
        lastCamZ = cameraPos.z;
        lastYawDeg = camera.getYRot();
        lastPixelsPerBlock = pixelsPerBlock;
        lastNearRadius = nearRadius;
        lastWindowW = minecraft.getWindow() == null ? 0 : minecraft.getWindow().getWidth();
        lastWindowH = minecraft.getWindow() == null ? 0 : minecraft.getWindow().getHeight();
        lastFrameOverview = overview;
        lastFrameLockedCanvas = lockedCanvasDensity > 0.0f;
        lastFrameValid = true;

        if (enabled) {
            // Item 384：光影启用时只挡中档纸片层（原版实体模型走 onRenderLevelStage，不受影响）。
            if (!IrisCompat.active()) {
                drawBillboards(camera, modelView, projection, pixelsPerBlock, nearRadius, overview,
                        orthoPixelsPerBlock, spriteMinPixels);
            }
        }
    }

    /** 纸片绘制：批已经按贴图分好，这里只设 uniform + 逐批画。 */
    private static void drawBillboards(Camera camera, Matrix4f modelView, Matrix4f projection,
                                       float pixelsPerBlock, float nearRadius, boolean overview,
                                       float orthoPixelsPerBlock, float spriteMinPixels) {
        if (statMid == 0 || batches.isEmpty()) {
            return;
        }
        ShaderInstance shader = SpriteShaders.shader();
        if (shader == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 cameraPos = camera.getPosition();
        float[] basis = new float[4];
        SpriteMath.uprightBasis(camera.getYRot(), basis);
        float yawCos = basis[3];
        float yawSin = -basis[2];

        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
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
            shader.safeGetUniform("MinPixels").set(0.0f);
            shader.safeGetUniform("MinSpritePixels").set(spriteMinPixels);
            // 正交段按「一格投多少艺术像素」算，透视段留 0（着色器退回 /dist 公式）。
            shader.safeGetUniform("OrthoPixelsPerBlock").set(orthoPixelsPerBlock);
            shader.safeGetUniform("DebugMode").set(0.0f);
            for (Batch batch : batches) {
                batch.draw(minecraft, modelView, projection, shader);
            }
        } finally {
            RenderSystem.enableBlend();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    // ---------------------------------------------------------------- 入口二：近景模型（主画面）

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        if (NEAR.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ensureModels(minecraft);
        if (wideModel == null && villagerModel == null) {
            return;
        }
        Vec3 cameraPos = event.getCamera().getPosition();
        Matrix4f modelView = event.getModelViewMatrix();
        MultiBufferSource.BufferSource bufferSource = minecraft.renderBuffers().bufferSource();

        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        try {
            for (Near near : NEAR) {
                drawNear(bufferSource, modelView, cameraPos, near);
            }
        } finally {
            bufferSource.endBatch();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static void drawNear(MultiBufferSource.BufferSource buffers, Matrix4f modelView,
                                 Vec3 cameraPos, Near near) {
        Look look = near.look;
        PoseStack pose = new PoseStack();
        pose.mulPose(modelView);
        pose.translate((float) (near.x - cameraPos.x), (float) (near.feetY - cameraPos.y),
                (float) (near.z - cameraPos.z));
        // 面向相机：yaw 由「人 → 相机」的方向反解，再套原版 LivingEntityRenderer 的
        // (180 - yRot) + (scale -1,-1,1) + translate(0,-1.501,0) 三件套。
        float yaw = (float) Math.toDegrees(Math.atan2(cameraPos.x - near.x, cameraPos.z - near.z));
        pose.mulPose(Axis.YP.rotationDegrees(180.0f - yaw));
        pose.scale(-1.0f, -1.0f, 1.0f);
        pose.translate(0.0f, -1.501f, 0.0f);

        if (look.humanoid) {
            PlayerModel<LivingEntity> model = look.slim && slimModel != null ? slimModel : wideModel;
            model.renderToBuffer(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(look.nearTexture)),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);
            if (look.armored) {
                renderArmor(pose, buffers);
            }
        } else if (villagerModel != null) {
            villagerModel.renderToBuffer(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(look.nearTexture)),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);
        }
    }

    /** 铁盔甲那身：内层（护腿）+ 外层（头盔/胸甲/靴子）各一遍，原版贴图自带透明区域。 */
    private static void renderArmor(PoseStack pose, MultiBufferSource.BufferSource buffers) {
        if (innerArmorModel != null) {
            innerArmorModel.renderToBuffer(pose, buffers.getBuffer(RenderType.armorCutoutNoCull(IRON_LAYER_2)),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);
        }
        if (outerArmorModel != null) {
            outerArmorModel.renderToBuffer(pose, buffers.getBuffer(RenderType.armorCutoutNoCull(IRON_LAYER_1)),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);
        }
    }

    // ---------------------------------------------------------------- 外观分配（快照变化时）

    /**
     * 重建「活跃居民 → 世界坐标 + 外观」表与纸片顶点。触发条件：快照换了、高度图换了、
     * 模型集刚重载、俯瞰段的实体居民集合/位置变了（量化后）。相机怎么转都不重建。
     *
     * <p>俯瞰段的数据是两路合并的：快照名册（服务端算好的活跃居民）+ 客户端相机附近的
     * {@link AbstractResident} 实体。后者是「已经实体化、但快照里还没有」的人（例如指令召出来的），
     * 少了这一路，镜头拉到俯瞰档时这些人会直接消失（实体被原版 64 格剔除规则掐掉，纸片又不认识他们）。</p>
     */
    private static void ensureViews(SimSnapshot snapshot, ClientLevel level,
                                    boolean overview, long nowMillis, Vec3 cameraPos) {
        long stamp = FarTerrainClient.heightmapStamp();
        long entityStamp = overview ? refreshEntityScan(level, cameraPos, nowMillis) : Long.MIN_VALUE;
        if (viewsBuilt && snapshot == cachedSnapshot && stamp == cachedHeightmapStamp
                && entityStamp == cachedEntityStamp) {
            return;
        }
        cachedSnapshot = snapshot;
        cachedHeightmapStamp = stamp;
        cachedEntityStamp = entityStamp;
        viewsBuilt = true;

        Map<Integer, Look> lookByCity = buildLooks(snapshot);
        List<View> out = new ArrayList<>(snapshot.residents().size() + (overview ? scannedResidents.size() : 0));
        Set<Integer> known = new HashSet<>();
        for (SimSnapshot.ResidentInfo resident : snapshot.residents()) {
            Look base = lookByCity.get(resident.cityId());
            if (base == null) {
                continue; // 城没了的人：不画
            }
            int groundY = FarTerrainClient.surfaceYAt((int) Math.floor(resident.x()), (int) Math.floor(resident.z()));
            if (groundY < 0) {
                continue; // 高度图还没到
            }
            float feetY = groundY + 1.0f + LIFT;
            // 兵民分工由服务端定（前 troops 个人是 SOLDIER），客户端只照着画：士兵换成人形 + 铁甲
            Look look = resident.duty() == 1 ? soldierLook(base) : base;
            out.add(new View(resident.id(), resident.cityId(), (float) resident.x(), (float) resident.z(),
                    feetY, look));
            known.add(resident.id());
        }
        int entityOnly = 0;
        if (overview) {
            for (AbstractResident resident : scannedResidents) {
                if (known.contains(resident.getResidentId())) {
                    continue; // 快照里已经有这个人：按名册的位置画，不重复
                }
                out.add(entityView(resident));
                entityOnly++;
            }
        }
        entityViewCount = entityOnly;
        skinTotalPlayer = 0;
        skinTotalDefault = 0;
        for (View view : out) {
            if (view.look.playerSkin) {
                skinTotalPlayer++;
            } else {
                skinTotalDefault++;
            }
        }
        views = out.toArray(new View[0]);
        if (enabled) {
            rebuildBatches();
        }
    }

    /**
     * 相机附近扫一遍居民实体，返回「实体集合 + 位置」的指纹（位置量化到 {@link #ENTITY_STAMP_STEP} 格）。
     * 250 ms 一次，扫描结果缓存在 {@link #scannedResidents} 里给 {@link #ensureViews} 用。
     */
    private static long refreshEntityScan(ClientLevel level, Vec3 cameraPos,
                                          long nowMillis) {
        if (scannedStamp != Long.MIN_VALUE && nowMillis - scannedAt < ENTITY_SCAN_MILLIS) {
            return scannedStamp;
        }
        scannedAt = nowMillis;
        if (level == null) {
            scannedResidents = List.of();
            scannedStamp = Long.MIN_VALUE;
            return scannedStamp;
        }
        AABB box = new AABB(cameraPos.x - ENTITY_SCAN_RADIUS, cameraPos.y - ENTITY_SCAN_RADIUS,
                cameraPos.z - ENTITY_SCAN_RADIUS, cameraPos.x + ENTITY_SCAN_RADIUS,
                cameraPos.y + ENTITY_SCAN_RADIUS, cameraPos.z + ENTITY_SCAN_RADIUS);
        List<AbstractResident> found = level.getEntitiesOfClass(AbstractResident.class, box);
        long stamp = 1123L;
        for (AbstractResident resident : found) {
            stamp = stamp * 31L + resident.getResidentId();
            stamp = stamp * 31L + Math.round(resident.getX() / ENTITY_STAMP_STEP);
            stamp = stamp * 31L + Math.round(resident.getY() / ENTITY_STAMP_STEP);
            stamp = stamp * 31L + Math.round(resident.getZ() / ENTITY_STAMP_STEP);
        }
        scannedResidents = found;
        scannedStamp = stamp;
        return stamp;
    }

    /** 一个实体居民的纸片：外观只认 {@link RaceProfile} 与 {@link ResidentSkin}，和真身渲染器同源。 */
    private static View entityView(AbstractResident resident) {
        RaceProfile profile = resident.getRaceProfile();
        Look base;
        if (profile.usesPlayerSkin()) {
            ResourceLocation skin = ResidentSkin.texture(resident.getOwnerUuid());
            base = new Look(skin, true, false, false, skin, skin, false, true);
        } else {
            base = new Look(profile.texture(), true, false, false, profile.texture(), profile.texture(), false, false);
        }
        Look look = resident.getDuty() == ResidentDuty.SOLDIER ? soldierLook(base) : base;
        return new View(resident.getResidentId(), resident.getCityId(), (float) resident.getX(),
                (float) resident.getZ(), (float) resident.getY() + LIFT, look);
    }

    /** 每座城的人长什么样：玩家王国用玩家皮肤，AI 城用村民（僵尸种族用僵尸贴图），士兵套铁甲。 */
    private static Map<Integer, Look> buildLooks(SimSnapshot snapshot) {
        Map<Integer, Look> out = new HashMap<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = snapshot.polity(city.polityId());
            String race = polity == null ? "human" : polity.race();
            String uuidText = polity == null ? "" : polity.playerUuid();
            Look look;
            if (uuidText != null && !uuidText.isBlank()) {
                // 和真身渲染器同一个来源（ResidentSkin）：空串 / 坏 UUID / 本地没缓存都落默认皮
                ResidentSkin.Skin skin = ResidentSkin.skin(uuidText);
                look = new Look(skin.texture(), true, skin.slim(), false, skin.texture(), skin.texture(),
                        false, skin.real());
            } else if ("zombie".equals(race)) {
                look = new Look(ZOMBIE_TEXTURE, true, false, false, ZOMBIE_TEXTURE, ZOMBIE_TEXTURE, false, false);
            } else {
                look = new Look(VILLAGER_TEXTURE, false, false, false, VILLAGER_TEXTURE, VILLAGER_TEXTURE,
                        true, false);
            }
            out.put(city.id(), look);
        }
        return out;
    }

    /**
     * 按人换成「士兵外观」：人形 + 铁甲。快照里 duty 已经由服务端同步好（前 troops 个人是 SOLDIER），
     * 客户端只照着画。
     */
    private static Look soldierLook(Look base) {
        ResourceLocation skin = base.playerSkin ? base.nearTexture : DefaultPlayerSkin.getDefaultTexture();
        return new Look(skin, true, base.slim, true, IRON_LAYER_1, IRON_LAYER_2, false, base.playerSkin);
    }

    // ---------------------------------------------------------------- 纸片顶点

    private static void rebuildBatches() {
        Map<ResourceLocation, Builder> builders = new LinkedHashMap<>();
        for (View view : views) {
            drawParts(view, builders);
        }
        List<Batch> next = new ArrayList<>(builders.size());
        for (Map.Entry<ResourceLocation, Builder> entry : builders.entrySet()) {
            Builder builder = entry.getValue();
            if (builder.quads == 0) {
                continue;
            }
            Batch batch = new Batch(entry.getKey());
            batch.upload(builder);
            next.add(batch);
        }
        releaseBatches();
        batches = List.copyOf(next);
    }

    /** 一个人的纸片：往对应贴图的批里塞若干正面四边形（原版皮肤 UV 布局）。 */
    private static void drawParts(View view, Map<ResourceLocation, Builder> builders) {
        Look look = view.look;
        float ax = view.x;
        float ay = view.feetY;
        float az = view.z;
        float blocks = PERSON_HEIGHT;
        Builder body = builders.computeIfAbsent(look.billboardBody, k -> new Builder());

        if (look.billboardVillager) {
            // 村民：头 / 身体 / 腿（村民贴图 64x64）
            body.quad(ax, ay, az, -0.25f, 0.25f, 1.30f, 1.85f, 8, 0, 16, 10, blocks);
            body.quad(ax, ay, az, -0.25f, 0.25f, 0.55f, 1.35f, 20, 20, 28, 38, blocks);
            body.quad(ax, ay, az, -0.22f, 0.22f, 0.0f, 0.55f, 4, 22, 8, 34, blocks);
            return;
        }

        // 人形：头 / 身体 / 两条手臂 / （腿可能另一张贴图，见下）
        body.quad(ax, ay, az, -0.25f, 0.25f, 1.30f, 1.80f, 8, 8, 16, 16, blocks);
        body.quad(ax, ay, az, -0.25f, 0.25f, 0.65f, 1.35f, 20, 20, 28, 32, blocks);
        body.quad(ax, ay, az, -0.44f, -0.25f, 0.65f, 1.35f, 44, 20, 48, 32, blocks);
        body.quad(ax, ay, az, 0.25f, 0.44f, 0.65f, 1.35f, 36, 52, 40, 64, blocks);

        Builder legs = builders.computeIfAbsent(look.billboardLegs, k -> new Builder());
        legs.quad(ax, ay, az, -0.24f, -0.02f, 0.0f, 0.70f, 4, 20, 8, 32, blocks);
        legs.quad(ax, ay, az, 0.02f, 0.24f, 0.0f, 0.70f, 20, 52, 24, 64, blocks);
    }

    // ---------------------------------------------------------------- 模型烘焙

    private static void ensureModels(Minecraft minecraft) {
        EntityModelSet set = minecraft.getEntityModels();
        if (set == bakedFrom) {
            return;
        }
        bakedFrom = set;
        try {
            wideModel = new PlayerModel<>(set.bakeLayer(ModelLayers.PLAYER), false);
            slimModel = new PlayerModel<>(set.bakeLayer(ModelLayers.PLAYER_SLIM), true);
            villagerModel = new VillagerModel<>(set.bakeLayer(ModelLayers.VILLAGER));
            innerArmorModel = new HumanoidModel<>(set.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR));
            outerArmorModel = new HumanoidModel<>(set.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
        } catch (RuntimeException e) {
            // 烘焙失败不影响别的层：这一帧只是不画近景
            wideModel = null;
            slimModel = null;
            villagerModel = null;
            innerArmorModel = null;
            outerArmorModel = null;
        }
    }

    // ---------------------------------------------------------------- 生命周期 / 统计

    /** Item 297：最远段不再画居民纸片（改画像素点层，见 PixelDotLayer），把统计清掉，
     * 别让上一帧的读数留在 /worldbox debug sprite info 里。
     *
     * <p>同时清掉 {@link #NEAR}：FAR 档这一帧不会再走 {@link #frame} 去重建它，
     * 上一帧 NEAR 档留下的清单会一直躺在那里，被 {@code onRenderLevelStage} 当成
     * 「这一帧要画的近景模型」画进 FAR 的画面上。</p> */
   public static void clearStats() {
       resetStats();
       NEAR.clear();
       lastFrameValid = false;
   }

    /**
     * FAR 档像素点层用：相机附近扫到的实体型居民（名册里还没有的那些人，例如指令召出来的）。
     *
     * <p>FAR 档不走 {@link #frame}，所以 {@link #ensureViews} 不会替我们刷新实体扫描缓存；
     * 这里按主相机自己刷一次，走的是同一个 {@link #refreshEntityScan}（同样 250 ms 限频）。
     * 返回的清单由调用方按名册 id 去重，并受同一个顶点上限约束。</p>
     */
    public static List<AbstractResident> farEntityResidents() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return List.of();
        }
        Vec3 cameraPos = minecraft.gameRenderer.getMainCamera().getPosition();
        refreshEntityScan(minecraft.level, cameraPos, Util.getMillis());
        return scannedResidents;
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
        views = new View[0];
        cachedSnapshot = null;
        cachedHeightmapStamp = Long.MIN_VALUE;
        cachedEntityStamp = Long.MIN_VALUE;
        viewsBuilt = false;
        entityViewCount = 0;
        scannedResidents = List.of();
        scannedAt = Long.MIN_VALUE;
        scannedStamp = Long.MIN_VALUE;
        NEAR.clear();
        resetStats();
    }

    private static void releaseBatches() {
        for (Batch batch : batches) {
            batch.release();
        }
        batches = List.of();
    }

    // ---------------------------------------------------------------- 数据结构

    /** 一个人的外观：近景用什么模型 / 贴图，纸片贴哪张图。 */
    private record Look(ResourceLocation nearTexture, boolean humanoid, boolean slim, boolean armored,
                        ResourceLocation billboardBody, ResourceLocation billboardLegs,
                        boolean billboardVillager, boolean playerSkin) {}

    /** 活跃居民 + 世界坐标 + 外观（快照变化时重建，之后只读）。 */
    private static final class View {
        final int id;
        final int cityId;
        final float x;
        final float z;
        final float feetY;
        final Look look;
        private Near near;

        View(int id, int cityId, float x, float z, float feetY, Look look) {
            this.id = id;
            this.cityId = cityId;
            this.x = x;
            this.z = z;
            this.feetY = feetY;
            this.look = look;
        }

        /** 近景清单条目（同一份数据原地复用，每帧不新建对象）。 */
        Near near() {
            if (near == null) {
                near = new Near(this);
            }
            return near;
        }
    }

    /** 近景一帧要画的东西。 */
    private static final class Near {
        final float x;
        final float feetY;
        final float z;
        final Look look;

        Near(View view) {
            this.x = view.x;
            this.feetY = view.feetY;
            this.z = view.z;
            this.look = view.look;
        }
    }

    /** 一张贴图的纸片批。 */
    private static final class Batch {
        private final ResourceLocation textureId;
        private VertexBuffer buffer;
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
            int stride = SpriteFormat.STRIDE;
            ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertexCount * stride));
            ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, quads * 24));
            ByteBufferBuilder.Result vertexResult;
            ByteBufferBuilder.Result indexResult;
            try {
                long pointer = vertexBuilder.reserve(vertexCount * stride);
                for (int i = 0; i < vertexCount * SpriteFormat.FLOATS; i++) {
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

            MeshData.DrawState drawState = new MeshData.DrawState(SpriteFormat.FORMAT,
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
            shader.setSampler(FarSpriteRenderer.SAMPLER, minecraft.getTextureManager().getTexture(textureId));
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
            VertexBuffer.unbind();
        }

        void release() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            quads = 0;
        }
    }

    /** 纸片顶点攒批器：UV 按像素给（0..64），Position 是图内「右 / 上」（世界方向由着色器按相机 yaw 算）。 */
    private static final class Builder {
        private float[] data = new float[SpriteFormat.FLOATS * 4 * 256];
        private int[] indices = new int[6 * 256];
        private int vertices;
        private int quads;

        void quad(float ax, float ay, float az, float x0, float x1, float y0, float y1,
                  float u0, float v0, float u1, float v1, float blocks) {
            ensure(1);
            int base = vertices;
            float nu0 = u0 / SKIN_SIZE;
            float nu1 = u1 / SKIN_SIZE;
            float nv0 = v0 / SKIN_SIZE;
            float nv1 = v1 / SKIN_SIZE;
            // TL / BL / BR / TR
            vertex(base, x0, y1, nu0, nv0, ax, ay, az, blocks);
            vertex(base + 1, x0, y0, nu0, nv1, ax, ay, az, blocks);
            vertex(base + 2, x1, y0, nu1, nv1, ax, ay, az, blocks);
            vertex(base + 3, x1, y1, nu1, nv0, ax, ay, az, blocks);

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

        private void vertex(int index, float right, float up, float u, float v,
                            float ax, float ay, float az, float blocks) {
            int offset = index * SpriteFormat.FLOATS;
            data[offset] = right;
            data[offset + 1] = up;
            data[offset + 2] = 0.0f;
            data[offset + 3] = u;
            data[offset + 4] = v;
            data[offset + 5] = ax;
            data[offset + 6] = ay;
            data[offset + 7] = az;
            data[offset + 8] = blocks;
        }

        private void ensure(int extraQuads) {
            int needVertices = (quads + extraQuads) * 4;
            if (needVertices * SpriteFormat.FLOATS > data.length) {
                int size = data.length;
                while (needVertices * SpriteFormat.FLOATS > size) {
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
