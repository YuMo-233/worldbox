package com.yumo233.worldbox.client.render;

import static com.yumo233.worldbox.client.render.FarSpriteProfile.Metric.*;
import static com.yumo233.worldbox.client.sprite.SpriteMath.FULL_ART_MIN_PIXELS;
import static com.yumo233.worldbox.client.sprite.SpriteMath.TREE_ICON_MIN_PIXELS;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.sprite.SpriteAssets;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.sprite.SpriteMath.CityLod;
import com.yumo233.worldbox.client.sprite.SpriteMath.HousePlacement;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sim.CreatureSpecies;

/**
 * 远景建筑与树的<b>像素精灵层</b>（ADR 0010 / 工单 §3–§5）。
 *
 * <p>地形归远景体素管，建筑和树不碰地形网格：每座城 / 每棵树是<b>一张躺在 XZ 平面上的贴地四边形</b>
 * （不是 billboard，不随俯仰角立起来），贴图是 Twemoji 的最近邻放大图。</p>
 *
 * <h2>朝向：图内「上」永远对屏幕上方（ADR 0014，2026-12-06 修订）</h2>
 * 顶点里存的图内坐标 {@code (右, 远)} 不直接当世界偏移用：{@code sprite.vsh} 每帧按相机 yaw 算出
 * 屏幕的 up/right 方向，再乘上去。所以无论相机转到哪个 yaw，图内「上」都朝屏幕上方，
 * 主人在玩家视角看到的就是正的（yaw = 180° 时恰好退化成旧的世界轴映射）。
 *
 * <p>顺带的好处：顶点与相机无关，1024 盘上几万棵树相机怎么动都不用重传；
 * 也不再需要「正下方看时水平朝向退化为 0 要退回 yaw 算」那种兜底。</p>
 *
 * <h2>三档（ADR 0012 / 工单 §4）</h2>
 * <ul>
 *   <li><b>DOT</b>：屏幕投影 &lt; 12 艺术像素 —— 只画<b>一个艺术像素</b>的点（城米黄、树冠绿），
 *       顶点着色器里取整到艺术像素格再铺 1 格，所以永远「正好一格」且零重建；</li>
 *   <li><b>PILE</b>：12~48 艺术像素 —— 城画 3~5 栋最小房子的堆，树画整株图标；</li>
 *   <li><b>SCATTER</b>：≥ 48 艺术像素 —— 城照旧撒一疆域的房子。</li>
 * </ul>
 * <p>阈值和「最小屏幕像素」全按<b>艺术像素</b>算：按设备像素算的话，俯瞰 1024 盘上城的投影只有
 * 二三十设备像素，永远进不了 DOT，和「最小画面里城和树只是一个点」直接矛盾。</p>
 *
 * <h2>每帧干什么</h2>
 * <ul>
 *   <li>树网格：<b>只在高度图 / 城列表（禁区）换过时重建</b>，视野剔除、档位剔除、近景剔除全在顶点着色器里
 *       按相机算，所以相机随便动都不用重建（G58）；</li>
 *   <li>城网格：每帧只算 20 来座城的屏幕投影直径 + 滞回判定，<b>只有某座城的画法翻转时才重建</b>；</li>
 *   <li>点批：树点 / 城点各一批，也只在高度图或城列表变过时重建；</li>
 *   <li>绘制：树点 → 城点 → 树图标 → 房子图标，一批一次 draw call，吃像素缓冲里的深度测试。</li>
 * </ul>
 *
 * <h2>谁调、画在哪</h2>
 * <p>不再自己挂 {@code RenderLevelStageEvent}：入口是 {@link #frame}，由
 * {@code SandboxPixelRenderer} 在远景地形<b>之后</b>调 —— 像素管线开着时，地形先画进低分辨率的
 * 艺术缓冲，精灵层紧跟着画进<b>同尺寸</b>的第二张缓冲（同样的投影、同样的每格像素数），合成时
 * 地形走调色盘、精灵层 {@code Quantize = 0}（点与图标不入调色盘，G62）。{@code -Dworldbox.sandboxPixelLook.off=true}
 * 退回直画路径时，同一个入口按 pixelScale = 1 画在主画面上。</p>
 *
 * <p><b>为什么不能自己挂渲染阶段</b>：那样精灵画在主帧缓冲的原生分辨率上，和踩在 4 倍像素网格上的
 * 地形/方块混在一屏，最小像素单位不统一（主人原话「画面混素了」）；而且 emoji 的红/橙会被地形那套
 * 调色板量化成沙/岩石色。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class FarSpriteRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 应急总开关：{@code -Dworldbox.sprites.off=true}，或运行期 {@code /worldbox debug sprite off}（拍对照图用）。 */
    public static final String PROP_OFF = "worldbox.sprites.off";

    /** 精灵贴地的抬升（格）：压着远景体素顶面又低于真方块顶面，防止 z-fighting。 */
    public static final float LIFT = 0.03f;

    /** 精灵贴图采样器名，必须和 sprite.fsh 里的 uniform 对上（详见 {@link SpriteBatch#draw}）。 */
    public static final String SAMPLER = "SpriteMap";

    /** 三张贴图各一批：同一批里顶点共用一次 draw call。 */
    // 城堡那张图不再画：「城图标」这一档在原版里根本不存在（官方截图 + 视频里主画面零次出现），
    // 远景城现在统一是「一堆小房子」。贴图文件留着（工单里城堡精灵还在，将来城墙做细化时会用到）。
    private static final SpriteBatch HOUSES = new SpriteBatch("房子", SpriteAssets.HOUSE);
    private static final SpriteBatch TREES = new SpriteBatch("树", SpriteAssets.TREE);
    private static final ResourceLocation SCENE = ResourceLocation.fromNamespaceAndPath(
            WorldBoxMod.MODID, "textures/sprites/art-scene.png");
    private static final ResourceLocation MINI = ResourceLocation.fromNamespaceAndPath(
            WorldBoxMod.MODID, "textures/sprites/art-mini.png");
    private static boolean sceneReady;
    private static boolean miniReady;

    /**
     * DOT 档的点批：树点和城点各一批（两批的「多大就交给图标」判据不一样）。
     *
     * <p>树点<b>全量都建</b>（每 8×8 格最多一棵），够大时由顶点着色器丢掉，交给图标批；城点只装
     * 当前真的在 DOT 档的城（城有 3~5 栋房子的堆，跳档时房子要一起消失，不能让着色器各判各的，
     * 否则滞回带里会出现「城一栋房子都没有、点也不画」的空窗）。</p>
     */
    private static final DotBatch TREE_DOTS = new DotBatch("树点");
    private static final DotBatch CITY_DOTS = new DotBatch("城点");
    // 野兽点（item 296）：颜色是批次级的，羊 / 狼必须两批。远景这一档精灵画不出来，只能出点。
    private static final DotBatch SHEEP_DOTS = new DotBatch("羊点");
    private static final DotBatch WOLF_DOTS = new DotBatch("狼点");
    private static final NativeCreatureDots NATIVE_CREATURE_DOTS = new NativeCreatureDots();
    private static final SpriteGround GROUND = new SpriteGround();

    /** 树点颜色：树冠绿 (92,145,59)，按 ABGR 存（顶点色在内存里是小端 R,G,B,A）。 */
    private static final int TREE_DOT_COLOR = 0xFF3B915C;
    /** 城点颜色：房子米黄 (255,232,182)，工单 §4.2 指定。 */
    private static final int CITY_DOT_COLOR = 0xFFB6E8FF;

    /** 每座城上一次的画法（滞回记忆，按城 id）。 */
    private static final Map<Integer, CityLod> LOD_BY_CITY = new HashMap<>();

    /** 每座城房子的屏幕兜底宽度（格，已吸附到 1.15 倍档位；等于「这城房子的世界宽度下限」）。 */
    private static final Map<Integer, Float> HOUSE_BLOCKS_BY_CITY = new HashMap<>();

    /** 树网格是按哪一版高度图建的。 */
    private static long treeStamp = Long.MIN_VALUE;
    /** 城网格是按「哪一版高度图 + 哪一套城 + 各自什么画法」建的。 */
    private static long cityStamp = Long.MIN_VALUE;
    /** 城点批是按「哪几座城在 DOT 档」建的。 */
    private static long dotStamp = Long.MIN_VALUE;
    private static boolean irisGeometry;

    private static int lastTreeQuads;
    /** 最近一帧向绘制路径提交了树点或树图标。 */
    private static boolean lastFrameDrewTrees;
    /** 上一次树网格重建真正摆进去的树干站点（越界的已剔除）；门禁用它数「画出来的树」。 */
    private static long[] builtTreeSites = new long[0];
    private static int lastPileQuads;
    private static int lastPileCities;
    private static int lastHouseQuads;
    private static int lastTreeDots;
    private static int lastCityDots;
    private static float[] profileHouseAnchor;
    private static float[] profileCityDotAnchor;

    /** 日志节流：{@code -Dworldbox.sprites.log=true} 时每 5 秒打一行读数（G58 的计时器证据）。 */
    public static final String PROP_LOG = "worldbox.sprites.log";

    /**
     * 排查用：{@code -Dworldbox.sprites.allcities=true} 时「城网格重建」那行把每座城的
     * 「距离 / 房子世界宽 / 屏幕 px / 堆半径」都打出来（默认只打前三座，免得 20 座城刷一屏）。
     */
    public static final String PROP_ALL_CITIES = "worldbox.sprites.allcities";
    private static long lastStatsLogMillis;
    private static boolean loggedFirstFrame;
    /** 「这一帧没画」的日志节流。 */
    private static long lastNotReadyLogMillis;

    // ---- 排查用的运行期旋钮（只在实机定位渲染问题时由 /worldbox debug sprite ... 打开，正常玩都是默认值）----

    /** 渲染探针：0 正常，1 = 不剔除 + 洋红，2 = 不剔除但走贴图，3 = 无视顶点数据铺半屏洋红。 */
    public static final String PROP_DEBUG = "worldbox.sprites.debug";
    /** 抬升（格），默认 {@link #LIFT}；改完下一帧自动重建网格。 */
    public static final String PROP_LIFT = "worldbox.sprites.lift";
    /** 最小屏幕像素，默认 {@link SpriteMath#MIN_PIXELS}。 */
    public static final String PROP_MIN_PX = "worldbox.sprites.minpx";
    /** 房子精灵最小屏幕直径（像素），默认 {@link SpriteMath#MIN_HOUSE_SCREEN_PX}（24）。 */
    public static final String PROP_HOUSE_PX = "worldbox.sprites.housepx";
    /** 关掉深度测试：{@code -Dworldbox.sprites.nodepth=true}。 */
    public static final String PROP_NO_DEPTH = "worldbox.sprites.nodepth";

    /** 树点稀疏化模数（1 = 每格一棵都留）：{@code -Dworldbox.sprites.dotstride=4} 时 1/4 格。 */
    public static final String PROP_DOT_STRIDE = "worldbox.sprites.dotstride";

    /** 点格的边长（格，2 的幂）：一个艺术像素约 10 格，8×8 的格最多落一棵树，正好一像素一颗。 */
    private static final int DOT_CELL_SHIFT = 3;

    /** 上一次建树点用的稀疏化模数（改了就重建）。 */
    private static int lastDotStride = Integer.MIN_VALUE;

    /** 上一次建网格用的抬升：抬升一变就重建（{@code /worldbox debug sprite lift}）。 */
    private static float lastLift = Float.NaN;
    /** 诊断打过的签名（旋钮组合），同一组只打一行。 */
    private static String lastDiagnosticsSignature;
    /**
     * 第一棵树的锚点 {@code (wx, y, wz, 边长)}，诊断用：把 CPU 侧算出来的屏幕像素打出来，
     * 就知道几何到底在屏幕里还是屏幕外。没树时是 null。
     */
    private static float[] firstTreeAnchor;

    private FarSpriteRenderer() {
    }

    /** 精灵层关没关：配置项 {@code farSprites} 或系统属性任一为关就关。 */
    public static boolean disabled() {
        if (Boolean.getBoolean(PROP_OFF)) {
            return true;
        }
        try {
            return !Config.FAR_SPRITES.get();
        } catch (RuntimeException e) {
            // 配置还没加载（极端情况）：当开处理，别把画面弄没了
            return false;
        }
    }

    // ------------------------------------------------------------ 排查旋钮

    /** 精灵贴地抬升：默认 {@link #LIFT}，排查时可被 {@code -Dworldbox.sprites.lift} 改。 */
    static float lift() {
        String raw = System.getProperty(PROP_LIFT);
        if (raw == null) {
            return LIFT;
        }
        try {
            return Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            return LIFT;
        }
    }

    /** 渲染探针档位，见 {@link #PROP_DEBUG}。 */
    static float probe() {
        String raw = System.getProperty(PROP_DEBUG);
        if (raw == null) {
            return 0.0f;
        }
        try {
            return Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            return 0.0f;
        }
    }

    /** 最小屏幕像素：默认 {@link SpriteMath#MIN_PIXELS}，排查时可被 {@code -Dworldbox.sprites.minpx} 改。 */
    static float minPixels() {
        String raw = System.getProperty(PROP_MIN_PX);
        if (raw == null) {
            return SpriteMath.MIN_PIXELS;
        }
        try {
            return Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            return SpriteMath.MIN_PIXELS;
        }
    }

    /**
     * 房子精灵的最小屏幕直径（像素）：默认 {@link SpriteMath#MIN_HOUSE_SCREEN_PX}，
     * 排查时可被 {@code -Dworldbox.sprites.housepx} 改。
     *
     * <p>「远处的城看着像一堆建筑、而不是几个小点」这条要求落在这里：每栋房子的世界宽度按距离抬到
     * 屏幕上至少这么大（见 {@link SpriteMath#minScreenBlocks}）。</p>
     */
    static float minHouseScreenPx() {
        String raw = System.getProperty(PROP_HOUSE_PX);
        if (raw == null) {
            return SpriteMath.MIN_HOUSE_SCREEN_PX;
        }
        try {
            float parsed = Float.parseFloat(raw);
            return parsed > 0.0f ? parsed : SpriteMath.MIN_HOUSE_SCREEN_PX;
        } catch (NumberFormatException e) {
            return SpriteMath.MIN_HOUSE_SCREEN_PX;
        }
    }

    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        FarSpriteProfile.preFrame();
        NATIVE_CREATURE_DOTS.clear();
        if (irisGeometry) lastFrameDrewTrees = false;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderFrameEnd(RenderFrameEvent.Post event) {
        FarSpriteProfile.postFrame();
    }

    @SubscribeEvent
    public static void onRegisterProfile(RegisterClientCommandsEvent event) {
        FarSpriteProfile.register(event);
    }

    @SubscribeEvent
    public static void onRenderCreature(RenderLivingEvent.Post<?, ?> event) {
        if (!(event.getEntity() instanceof CreatureEntity creature)
                || !(event.getRenderer() instanceof CreatureMobRenderer)
                || creature.isInvisible() || !IrisCompat.active() || IrisCompat.shadowPass()
                || creature.level() != Minecraft.getInstance().level) {
            return;
        }
        CreatureSpecies species = creature.getSpecies();
        if (species != CreatureSpecies.SHEEP && species != CreatureSpecies.WOLF) {
            return;
        }
        boolean wolf = species == CreatureSpecies.WOLF;
        // 模型回调确认提交；实体冻结时点源与模型回调的插值时间可以不同。
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 feet = creature.getPosition(partial);
        NATIVE_CREATURE_DOTS.submit(new CreatureDotSource.Dot((float) feet.x, (float) feet.y + 0.5f, (float) feet.z,
                wolf ? CreatureDotSource.WOLF_COLOR : CreatureDotSource.SHEEP_COLOR, wolf));
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            TreeSiteStore.clear();
            TreeSitesInbox.clear();
            reset();
        }
    }

    /** 世界卸载：把显存里的几批网格放掉，滞回记忆清空。 */
    public static void reset() {
        HOUSES.release();
        TREES.release();
        TREE_DOTS.release();
        CITY_DOTS.release();
        SHEEP_DOTS.release();
        WOLF_DOTS.release();
        CreatureDotSource.reset();
        NATIVE_CREATURE_DOTS.clear();
        GROUND.update(null);
        LOD_BY_CITY.clear();
        invalidateAnchors();
        lastLift = Float.NaN;
        lastDotStride = Integer.MIN_VALUE;
        lastTreeQuads = 0;
        lastFrameDrewTrees = false;
        builtTreeSites = new long[0];
        lastPileQuads = 0;
        lastPileCities = 0;
        lastHouseQuads = 0;
        profileHouseAnchor = null;
        profileCityDotAnchor = null;
        lastTreeDots = 0;
        lastCityDots = 0;
        loggedFirstFrame = false;
        lastStatsLogMillis = 0L;
        FarDebugStats.spriteHasMesh = false;
        FarDebugStats.spriteQuads = 0;
        FarDebugStats.spriteTreeDots = 0;
        FarDebugStats.spriteCityDots = 0;
    }

    private static void invalidateAnchors() {
        treeStamp = Long.MIN_VALUE;
        cityStamp = Long.MIN_VALUE;
        dotStamp = Long.MIN_VALUE;
    }

    // ------------------------------------------------------------ 主流程

    /**
     * 画一帧精灵层，返回这一帧到底出没出图。
     *
     * <p>{@code SandboxPixelRenderer} 在远景地形画完之后调这里 —— 像素管线开着时
     * 传的是艺术缓冲的宽高（{@code pixelScale} = 1 个艺术像素几设备像素），退回直画路径时传窗口宽高 + 1。
     * 三档阈值、房子最小屏幕像素、每格像素数全按传进来的视口算，所以两条路径画出来的精灵在屏幕上一样大。</p>
     *
     * <p>{@code modelView} / {@code projection} 必须和地形那一遍<b>完全一致</b>（同一个
     * {@code wideProjection}、同一个 {@code translate(-cameraPos)}），精灵才踩在地形上。</p>
     */
    public static boolean frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                                int viewWidth, int viewHeight, float pixelScale) {
        return frame(camera, modelView, projection, viewWidth, viewHeight, pixelScale,
                camera.getYRot(), Float.NaN);
    }

    /**
     * 同上，但钉死精灵朝向与「每格多少艺术像素」。
     *
     * <p><b>世界锁死画布</b>（item167 中远 / 最远段）用这个重载：画布是一张正北朝上的固定地图，
     * 一格一个画布像素，所以</p>
     * <ul>
     *   <li>{@code yawDegrees} 必须传 <b>180</b>：精灵按世界轴摆（右 = +X、上 = -Z），画布内容才和地形
     *       对得上；相机 yaw 由合成着色器整体旋转采样，不再让精灵自己转（否则会转两次）；</li>
     *   <li>{@code pixelsPerBlockOverride} 传正交口径的「相机离地高度」（世界格）。默认那个
     *       {@link SpriteMath#pixelsPerBlock} 是<b>透视</b>公式，正交画布上算出来的数差一个量级；
     *       世界锁死画布一格一像素，填相机高度后 px 公式在棋盘中心正好还原成「一格一个画布像素」。</li>
     * </ul>
     * {@code pixelsPerBlockOverride} 传 {@link Float#NaN} 表示「按老公式自己算」。
     */
    public static boolean frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                                int viewWidth, int viewHeight, float pixelScale,
                                float yawDegrees, float pixelsPerBlockOverride) {
        return frame(camera, modelView, projection, viewWidth, viewHeight, pixelScale,
                yawDegrees, pixelsPerBlockOverride, null);
    }

    static void frameWithIris(RenderLevelStageEvent event, IrisSceneRenderer scene) {
        var window = Minecraft.getInstance().getWindow();
        frame(event.getCamera(), event.getModelViewMatrix(), event.getProjectionMatrix(),
                window.getWidth(), window.getHeight(), 1.0f, event.getCamera().getYRot(), Float.NaN, scene);
    }

    private static boolean frame(Camera camera, Matrix4f modelView, Matrix4f projection,
                                 int viewWidth, int viewHeight, float pixelScale, float yawDegrees,
                                 float pixelsPerBlockOverride, IrisSceneRenderer scene) {
        long passStart = FarSpriteProfile.passClock();
        FarSpriteProfile.beginPass(scene != null);
        if (irisGeometry != (scene != null)) {
            irisGeometry = scene != null;
            HOUSES.release();
            TREES.release();
            TREE_DOTS.release();
            CITY_DOTS.release();
            SHEEP_DOTS.release();
            WOLF_DOTS.release();
            invalidateAnchors();
        }
        VoxelSurface surface = scene == null ? null : FarTerrainClient.renderedSurface();
        if (GROUND.update(surface)) {
            // 同一份高度图可以提交不同的格宽或细化窗口。
            invalidateAnchors();
        }
        long startNanos = System.nanoTime();
        // Item 332：先把网络线程收到的真实树表并进客户端，再判断树网格要不要重建。
        long pollStart = FarSpriteProfile.clock();
        TreeSiteStore.poll();
        FarSpriteProfile.duration(POLL_NS, pollStart);
        // 抬升一变（/worldbox debug sprite lift）：重建网格，顶点里的世界高度才会跟着变
        float liftNow = lift();
        if (liftNow != lastLift) {
            lastLift = liftNow;
            invalidateAnchors();
        }
        int stride = dotStride();
        if (stride != lastDotStride) {
            lastDotStride = stride;
            // 树点是跟树网格同一趟扫盘建的，模数改了就把树网格也判成「要重建」
            treeStamp = Long.MIN_VALUE;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ShaderInstance shader = scene == null ? SpriteShaders.shader() : null;
        SandboxHeightmap map = FarTerrainClient.heightmap();
        boolean ready = minecraft.level != null
                && SandboxDimension.isSandbox(minecraft.level)
                && !disabled()
                && (scene == null ? shader != null : surface != null)
                && map != null
                && FarTerrainClient.hasMesh();
        if (!ready) {
            lastFrameDrewTrees = false;
            FarDebugStats.spriteHasMesh = false;
            long nanos = System.nanoTime() - startNanos;
            FarDebugStats.spriteDrawMicros = nanos / 1000L;
            logNotReady(minecraft, shader, map);
            FarSpriteProfile.endPass(passStart, nanos, false, 0, 0, 0, 0);
            return false;
        }

        Vec3 cameraPos = camera.getPosition();
        // 精灵的图内「上」永远对屏幕上方（ADR 0014 修订）：屏幕 up/right 只由相机 yaw 决定。
        // 不在着色器里做三角函数，也不从矩阵反解——正交相机那次反解事件矩阵就出过坑。
        float[] yawBasis = new float[4];
        SpriteMath.uprightBasis(yawDegrees, yawBasis);
        float yawCos = yawBasis[3];    // up.z  = cos(yaw)
        float yawSin = -yawBasis[2];   // -up.x = sin(yaw)
        // 每格在艺术缓冲上多少像素：三档阈值（12 / 48 艺术像素）与房子最小屏幕像素都换算到这个口径
        float pixelsPerBlock = Float.isNaN(pixelsPerBlockOverride)
                ? SpriteMath.pixelsPerBlock(Math.max(1, viewHeight), FarTerrainClient.fovY(minecraft))
                : pixelsPerBlockOverride;
        float minHouseArtPx = Math.max(1.0f, minHouseScreenPx() / Math.max(1.0f, pixelScale));

        float orthoDensity = !Float.isNaN(pixelsPerBlockOverride) ? 1.0f
                : FarTerrainClient.currentProjectionMode() == FarTerrainClient.ProjectionMode.ORTHO
                ? viewHeight / (2.0f * Math.max(1.0f, FarTerrainClient.viewHalfHeight(minecraft))) : 0.0f;
        long atlasStart = FarSpriteProfile.clock();
        boolean full = minecraft.getResourceManager().getResource(SCENE).isPresent();
        boolean mini = minecraft.getResourceManager().getResource(MINI).isPresent();
        FarSpriteProfile.duration(ATLAS_LOOKUP_NS, atlasStart);
        if ((scene != null && (full != sceneReady || mini != miniReady))
                || (full || mini) != (sceneReady || miniReady)) {
            treeStamp = Long.MIN_VALUE;
            cityStamp = Long.MIN_VALUE;
        }
        sceneReady = full;
        miniReady = mini;

        float progress = ViewState.get().progress();
        FarSpriteProfile.viewProgress(progress);
        boolean overview = progress >= 1.0f;
        float nearCull = scene != null || overview ? SeamMask.NEVER_CULL
                : SeamMask.fadeEnd(SeamMask.radiusInBlocks(minecraft.options.renderDistance().get()));

        // 城列表一帧只取一次：树禁区、城网格、城点批都吃同一份，免得三处各取一次出现不一致
        SimSnapshot snapshot = SimClientState.snapshot();
        List<SimSnapshot.CityInfo> cities = snapshot == null ? List.of() : snapshot.cities();
        long viewsStart = FarSpriteProfile.clock();
        List<CityView> views = refreshCityViews(cities, cameraPos, pixelsPerBlock, orthoDensity, minHouseArtPx);
        FarSpriteProfile.duration(CITY_VIEWS_NS, viewsStart);
        if (FarSpriteProfile.takeRebuildRequest()) invalidateAnchors();
        updateTrees(map, views);
        updateCities(views);
        updateCityDots(views);
        List<CreatureDotSource.Dot> creatureDots = collectCreatureDots();
        if (scene == null) {
            updateCreatureDots(creatureDots);
        }

        if (HOUSES.quads == 0 && TREES.quads == 0 && TREE_DOTS.count == 0 && CITY_DOTS.count == 0
                && creatureDots.isEmpty()) {
            lastFrameDrewTrees = false;
            FarDebugStats.spriteHasMesh = false;
            long nanos = System.nanoTime() - startNanos;
            FarDebugStats.spriteDrawMicros = nanos / 1000L;
            FarSpriteProfile.endPass(passStart, nanos, false, 0, 0, 0, 0);
            return false;
        }

        long emitStart = FarSpriteProfile.clock();
        if (scene != null) {
            lastFrameDrewTrees = drawWithIris(scene, pixelsPerBlock, yawCos, yawSin, orthoDensity,
                    minHouseArtPx, creatureDots);
        } else {
            draw(modelView, projection, shader, cameraPos, pixelsPerBlock, nearCull,
                    yawCos, yawSin, orthoDensity, minHouseArtPx, viewWidth, viewHeight);
            lastFrameDrewTrees = TREES.quads > 0 || TREE_DOTS.count > 0;
        }

        long nanos = System.nanoTime() - startNanos;
        FarSpriteProfile.duration(EMIT_NS, emitStart);
        FarDebugStats.spriteDrawMicros = nanos / 1000L;
        FarDebugStats.spriteHasMesh = true;
        FarDebugStats.spriteQuads = HOUSES.quads + TREES.quads;
        FarDebugStats.spriteTreeQuads = TREES.quads;
        FarDebugStats.spritePileQuads = lastPileQuads;
        FarDebugStats.spriteHouseQuads = lastHouseQuads;
        FarDebugStats.spriteTreeDots = TREE_DOTS.count;
        FarDebugStats.spriteCityDots = CITY_DOTS.count;
        FarDebugStats.spriteCityCount = LOD_BY_CITY.size();
        FarDebugStats.spriteOverview = overview;
        FarDebugStats.spritePixelsPerBlock = pixelsPerBlock;
        FarDebugStats.spriteNearCullRadius = nearCull;
        logStats();
        FarSpriteProfile.endPass(passStart, nanos, true, TREES.quads, HOUSES.quads, TREE_DOTS.count, CITY_DOTS.count);
        if (FarSpriteProfile.wantsPose()) {
            float[] cityAnchor = null;
            for (CityView view : views) {
                if (view.groundY() < 0) continue;
                cityAnchor = new float[]{view.cx(), view.groundY() + lift(), view.cz(),
                        view.lod().ordinal(), view.groundY()};
                break;
            }
            FarSpriteProfile.pose(camera, modelView, projection, viewWidth, viewHeight, pixelScale,
                    pixelsPerBlock, orthoDensity, scene != null, profileAnchor(firstTreeAnchor),
                    profileAnchor(profileHouseAnchor), cityAnchor, profileAnchor(profileCityDotAnchor),
                    FarTerrainClient.renderedSurface());
        }
        return true;
    }

    private static float[] profileAnchor(float[] anchor) {
        if (anchor == null) return null;
        float[] sample = Arrays.copyOf(anchor, 5);
        sample[4] = GROUND.topY(Mth.floor(anchor[0]), Mth.floor(anchor[2]));
        return sample;
    }

    private static int anchorTopY(int x, int z) {
        if (!FarSpriteProfile.detailing()) return GROUND.topY(x, z);
        FarSpriteProfile.count(ANCHORS);
        long start = FarSpriteProfile.anchorClock();
        int top = GROUND.topY(x, z);
        FarSpriteProfile.duration(ANCHOR_NS, start);
        return top;
    }

    /** 树点稀疏化模数，见 {@link #PROP_DOT_STRIDE}。 */
    static int dotStride() {
        String raw = System.getProperty(PROP_DOT_STRIDE);
        if (raw == null) {
            return 1;
        }
        try {
            int parsed = Integer.parseInt(raw);
            return Math.max(1, parsed);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /**
     * 精灵层这一帧不出图时，每 2 秒往日志写一行「到底哪个条件没满足」。
     *
     * <p>排查实机「屏幕上没有精灵」时最费时间的就是分不清「没画」和「画了但看不见」，
     * 这一行把 {@link #render} 的 ready 五项逐个列出来，一眼能看出卡在哪。</p>
     */
    private static void logNotReady(Minecraft minecraft, ShaderInstance shader, SandboxHeightmap map) {
        if (!Boolean.getBoolean(PROP_LOG)) {
            return;
        }
        long now = Util.getMillis();
        if (now - lastNotReadyLogMillis < 2_000L) {
            return;
        }
        lastNotReadyLogMillis = now;
        LOGGER.info("[worldbox] 像素精灵这一帧没画：有世界={} 在沙盘={} 精灵关着={} 着色器就绪={} 有高度图={} 有远景网格={}"
                        + "（客户端维度={} 玩家维度={} 维度键={}）",
                minecraft.level != null,
                minecraft.level != null && SandboxDimension.isSandbox(minecraft.level),
                disabled(),
                shader != null,
                map != null,
                FarTerrainClient.hasMesh(),
                minecraft.level == null ? "-" : minecraft.level.dimension().location(),
                minecraft.player == null ? "-" : minecraft.player.level().dimension().location(),
                SandboxDimension.KEY.location());
    }

    /**
     * 往日志打精灵层读数。
     *
     * <p>第一帧必打一行（确认这一局精灵层起来了）；之后只在 {@code -Dworldbox.sprites.log=true}
     * 时每 5 秒打一次，给 G58 留「每帧 CPU 耗时」的原文证据。平常玩不刷屏。</p>
     */
    private static void logStats() {
        long now = Util.getMillis();
        if (!loggedFirstFrame) {
            loggedFirstFrame = true;
            lastStatsLogMillis = now;
            LOGGER.info("[worldbox] 像素精灵层已出图（首帧）── {}", FarDebugStats.spriteReport());
            return;
        }
        if (!Boolean.getBoolean(PROP_LOG) || now - lastStatsLogMillis < 5_000L) {
            return;
        }
        lastStatsLogMillis = now;
        LOGGER.info("[worldbox] 像素精灵帧读数 ── {}", FarDebugStats.spriteReport());
    }

    // ------------------------------------------------------------ 树网格

    /**
     * 本帧每座城的画法：距离、档位（带滞回）、房子的世界宽度下限。
     *
     * <p>一次算好，给树禁区 / 城网格 / 城点批三处共用 —— 三处各算一次的话，禁区半径和实际画的房子
     * 很容易错档（上一轮实机就是这样：禁区按近景 4 格宽算，房子按俯瞰 75 格宽画，树全压在房子上）。</p>
     */
    private record CityView(SimSnapshot.CityInfo city, float cx, float cz, int groundY,
                            double distance, double diameterPx, CityLod lod, float floorBlocks) {
        /** 这城在当前档位下真实的建筑半径（DOT 档只画一个点，按最小房子算地盘）。 */
        double footprintBlocks() {
            return lod == CityLod.DOT ? SpriteMath.HOUSE_MIN_BLOCKS : floorBlocks;
        }
    }

    /**
     * 逐城算档位：投影直径（艺术像素）→ {@link SpriteMath#cityLod} 三档（±10% 滞回）→ 房子的屏幕兜底宽度。
     *
     * <p>距离用真正的三维距离（含相机高度）：俯瞰时机位在几百格高空，只按水平距离算会把城算得比实际
     * 大好几倍，永远落在「散房」那侧。</p>
     */
    private static List<CityView> refreshCityViews(List<SimSnapshot.CityInfo> cities, Vec3 cameraPos,
                                                   float pixelsPerBlock, float orthoDensity, float minHouseArtPx) {
        List<CityView> views = new ArrayList<>(cities.size());
        Set<Integer> seen = new HashSet<>();
        StringBuilder lodNote = Boolean.getBoolean(PROP_LOG) ? new StringBuilder() : null;
        for (SimSnapshot.CityInfo city : cities) {
            float cx = city.x() + 0.5f;
            float cz = city.z() + 0.5f;
            int groundY = anchorTopY(city.x(), city.z());
            double dx = cx - cameraPos.x;
            double dz = cz - cameraPos.z;
            double dy = groundY - cameraPos.y;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double lodDistance = orthoDensity > 0.0f ? 1.0 : distance;
            float lodDensity = orthoDensity > 0.0f ? orthoDensity : pixelsPerBlock;
            double diameterPx = SpriteMath.projectedDiameterPx(
                    Math.max(1, city.territoryRadius()) * 2.0, lodDistance, lodDensity);
            CityLod lod = SpriteMath.cityLod(diameterPx, LOD_BY_CITY.get(city.id()));
            // 每栋房子的世界宽度按距离抬到「屏幕上至少 minHouseArtPx 艺术像素」：原版远景没有城图标，
            // 城拉远就是房子变小；不兜底的话 800 格外每栋房子只有零点几个艺术像素，整座城什么都看不见。
            float floorBlocks = SpriteMath.minScreenBlocks(lodDistance, lodDensity, minHouseArtPx,
                    SpriteMath.HOUSE_MIN_BLOCKS, HOUSE_BLOCKS_BY_CITY.getOrDefault(city.id(), 0.0f));
            HOUSE_BLOCKS_BY_CITY.put(city.id(), floorBlocks);
            boolean logThisCity = lodNote != null
                    && (Boolean.getBoolean(PROP_ALL_CITIES) || seen.size() < 3);
            if (logThisCity) {
                String extra = "";
                if (lod == CityLod.PILE) {
                    extra = String.format(Locale.ROOT, " / 堆半径 %.1f 格 / %d 栋",
                            SpriteMath.pileRadius(city.territoryRadius(), floorBlocks),
                            SpriteMath.pileHouses(city.id(), city.territoryRadius(), floorBlocks).size());
                }
                lodNote.append(lodNote.isEmpty() ? "" : "；").append(String.format(Locale.ROOT,
                        "城#%d 疆域 %d 格 距 %.0f 格 → 投影 %.1f px → %s（房子 %.1f 格 → 屏幕 %.1f px%s）",
                        city.id(), city.territoryRadius(), distance, diameterPx,
                        lod == CityLod.DOT ? "点" : (lod == CityLod.PILE ? "小房子堆" : "散房"),
                        floorBlocks,
                        SpriteMath.projectedDiameterPx(floorBlocks, lodDistance, lodDensity), extra));
            }
            LOD_BY_CITY.put(city.id(), lod);
            seen.add(city.id());
            views.add(new CityView(city, cx, cz, groundY, distance, diameterPx, lod, floorBlocks));
        }
        LOD_BY_CITY.keySet().retainAll(seen);
        HOUSE_BLOCKS_BY_CITY.keySet().retainAll(seen);
        if (lodNote != null && !lodNote.isEmpty()) {
            lastLodNote = lodNote.toString();
        }
        return views;
    }

    /** 上一帧的逐城读数（有日志开关时才有），城网格重建那行把它带上。 */
    private static String lastLodNote = "";

    /**
     * 树：高度图、真实树表或光影路径的已上传采样面变化时重建。
     *
     * <p>树点来自服务端扫描真实方块得到的表（{@link TreeSiteStore}），一格一棵；不再扫高度图
     * 按调色板 + 哈希撒树，也不再用城圈砍树 —— 世界里有没有树，表里就有没有。</p>
     *
     * <p>同一趟顺便把 DOT 档的<b>树点</b>也建了：每 8×8 格最多留一棵（{@link SpriteMath#dotCellKeeps} +
     * 去重）。树图标与树点的屏幕尺寸在绘制时判断，镜头移动沿用同一批锚点。</p>
     */
    private static void updateTrees(SandboxHeightmap map, List<CityView> views) {
        long stamp = SpriteMath.mix64(FarTerrainClient.heightmapStamp() * 31L + TreeSiteStore.version());
        if (stamp == treeStamp) {
            return;
        }
        long start = System.nanoTime();
        long bakeStart = FarSpriteProfile.clock();
        FarSpriteProfile.count(TREE_REBUILDS);
        treeStamp = stamp;

        Builder builder = new Builder();
        DotBuilder dots = new DotBuilder(TREE_DOT_COLOR);
        int size = map.size();
        float lift = lift();
        firstTreeAnchor = null;
        // 抬地计数：有多少棵如果按高度图那一列贴地会被凸出来的地皮盖住（诊断用，不进 G 门禁口径）
        int buriedTrees = 0;
        int hoistedSkip = 0;
        int buriedMax = 0;
        int outOfBoard = 0;
        int cellMod = dotStride();
        Set<Long> dotCells = new HashSet<>();
        // Item 332：只画服务端登记的真实树干列，不再按调色板 + 哈希撒树。
        // 每个点格完整落在一个区块内。表的区块内顺序让通过地形剔除的第一棵树稳定落点。
        long[] sites = TreeSiteStore.snapshot();
        long[] kept = new long[sites.length];
        int keptN = 0;
        for (long site : sites) {
                int x = (int) (site >> 32);
                int z = (int) site;
                if (x < 0 || z < 0 || x >= size || z >= size) {
                    outOfBoard++;
                    continue;
                }
                float blocks = SpriteMath.treeBlocks(SpriteMath.TREE_SALT, x, z);
                float wx = x + 0.5f;
                float wz = z + 0.5f;
                // 贴的是「远景地形画出来的那张顶面」，不是高度图这一列 —— 粗格取 8×8 最高、
                // 细格取格原点那列，用 map.surfaceY 会让精灵埋在凸出来的地皮里（实机零像素的根因）。
                int renderedTop = anchorTopY(x, z);
                float wy = renderedTop + lift;
                if (renderedTop > map.surfaceY(x, z)) {
                    int gap = renderedTop - map.surfaceY(x, z);
                    buriedTrees++;
                    buriedMax = Math.max(buriedMax, gap);
                    // Item 422：远景顶面比这一列真实顶面高出一整个粗格以上，说明这列已被挖成水柱 / 深沟，
                    // 精灵贴的是相邻台面的顶面，会整棵悬在环带水面上空、在 near 档把 8 格水带盖住。
                    // 实机正常埋深只有 0~2 格，超过一个粗格就整棵不画，把水带让出来。
                    if (gap > VoxelSurface.COARSE) {
                        hoistedSkip++;
                        continue;
                    }
                }
                kept[keptN++] = site;
                if (firstTreeAnchor == null) {
                    firstTreeAnchor = new float[]{wx, wy, wz, blocks};
                }
                int tile = sceneReady || miniReady ? (int) SpriteMath.mix64(site ^ SpriteMath.TREE_SALT) & 7 : -1;
                builder.centered(wx, wy, wz, blocks, tile);
                int cellX = x >> DOT_CELL_SHIFT;
                int cellZ = z >> DOT_CELL_SHIFT;
                if (SpriteMath.dotCellKeeps(cellX, cellZ, cellMod) && dotCells.add(cellKey(cellX, cellZ))) {
                    dots.point(wx, wy, wz, blocks);
                }
        }
        int quads = builder.quads;
        FarSpriteProfile.duration(TREE_BAKE_NS, bakeStart);
        TREES.upload(builder);
        TREE_DOTS.upload(dots);
        builtTreeSites = java.util.Arrays.copyOf(kept, keptN);
        lastTreeQuads = quads;
        lastTreeDots = dots.count;
        FarDebugStats.spriteRebuilds++;
        FarDebugStats.spriteBuildMillis = (System.nanoTime() - start) / 1_000_000L;
        LOGGER.info("[worldbox] 像素精灵：树网格重建（高度图第 {} 版 / 真实树点 {} 棵 / 城 {} 座）{} 棵 / {} ms；"
                        + "按远景顶面抬平 {} 棵（最多 {} 格）；悬空跳过 {} 棵；树点 {} 颗（{}×{} 格最多一颗）；越界 {}",
                stamp, sites.length, views.size(), quads, FarDebugStats.spriteBuildMillis,
                buriedTrees, buriedMax, hoistedSkip, dots.count, 1 << DOT_CELL_SHIFT, 1 << DOT_CELL_SHIFT, outOfBoard);
    }

    /** 门禁用：真正摆进树网格的树干数（矩形内）；精灵层关掉时返回 0，挡住「表里有数但没画」的假绿。 */
    public static int builtTreeCountIn(int x0, int z0, int x1, int z1) {
        if (disabled()) {
            return 0;
        }
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minZ = Math.min(z0, z1);
        int maxZ = Math.max(z0, z1);
        int n = 0;
        for (long site : builtTreeSites) {
            int x = (int) (site >> 32);
            int z = (int) site;
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
                n++;
            }
        }
        return n;
    }

    /**
     * 调用方这一帧没走 {@link #frame}（比如最远段整层不画精灵）时调用：
     * 清掉「上一帧画过树」的标志，免得 mesh_ready 继续报树在屏幕上。
     */
    public static void markTreeFrameSkipped() {
        lastFrameDrewTrees = false;
    }

    /** 门禁用的树批提交读数，实际可见像素由深度测试决定。 */
    public static boolean treeMeshReady() {
        return !disabled()
                && lastFrameDrewTrees
                && (irisGeometry || (SpriteShaders.shader() != null && lastTreeQuads > 0));
    }

    /** 点格去重用的 key。 */
    static long cellKey(int cellX, int cellZ) {
        return ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
    }

    /**
     * 树禁区：一座城一块圆。{@code radiusSquared} 直接存平方，逐格比较时不开平方（104 万格 × 20 城）。
     *
     * <p>{@code cityId} / {@code territoryRadius} / {@code houseBlocks} 只给 stamp 用：禁区半径跟着
     * 房子兜底档位走（俯瞰时房子 75 格宽、近景 4 格宽），档位一变禁区就变，树网格得跟着重建。</p>
     */
    private record CityZone(float x, float z, double radiusSquared,
                            int cityId, int territoryRadius, float houseBlocks) {
    }

    /**
     * 城禁区表：城心 + 半径 {@link SpriteMath#treeExclusionRadius(int, float)}。
     *
     * <p>半径取「城的建筑脚印（堆半径 + 半栋房子）」再加半棵树 —— 房子撒到哪儿，树就退到哪儿，
     * 树冠不会搭在房子上。房子的世界宽度是屏幕兜底后的档位（每帧由相机距离决定），所以禁区半径
     * 也随相机距离变；不做多边形，圆形就够（工单允许正方形/圆两种）。</p>
     */
    private static List<CityZone> cityZones(List<CityView> views) {
        List<CityZone> zones = new ArrayList<>(views.size());
        for (CityView view : views) {
            float footprint = (float) view.footprintBlocks();
            double r = SpriteMath.treeExclusionRadius(view.city().territoryRadius(), footprint);
            zones.add(new CityZone(view.cx(), view.cz(), r * r,
                    view.city().id(), view.city().territoryRadius(), footprint));
        }
        return zones;
    }

    /** 这一格在不在任意一座城的禁区里（平方距离，不开平方）。 */
    private static boolean insideAnyZone(List<CityZone> zones, int x, int z) {
        for (CityZone zone : zones) {
            float dx = x + 0.5f - zone.x();
            float dz = z + 0.5f - zone.z();
            if (dx * dx + dz * dz <= zone.radiusSquared()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 树网格的 stamp：高度图版本 + 城列表的指纹（{@code id}、疆域半径、房子兜底档位排序后逐城混）。
     *
     * <p>禁区会砍树，所以建成一座城、疆域缩大、相机退到房子换档，树网格都得重建；但人口 / 等级 / 兵粮
     * 这些每帧都在动的字段<b>不能</b>进 stamp —— 否则人口一涨就重建，G58「静止 3 秒重建次数停原地」会破。
     * 房子宽度取的是吸附到 1.15 倍档位的值（{@link SpriteMath#minScreenBlocks}），静止时是常量，
     * 只有真的跨档才换 stamp。</p>
     */
    private static long treeStampOf(List<CityZone> zones) {
        long[] keys = new long[zones.size()];
        for (int i = 0; i < zones.size(); i++) {
            CityZone zone = zones.get(i);
            keys[i] = SpriteMath.mix64(zone.cityId() * 0x9E3779B97F4A7C15L
                    ^ (zone.territoryRadius() * 4099L)
                    ^ ((long) Float.floatToIntBits(zone.houseBlocks()) * 2654435761L));
        }
        Arrays.sort(keys);
        long h = SpriteMath.mix64(FarTerrainClient.heightmapStamp() * 31L + zones.size());
        for (long key : keys) {
            h = SpriteMath.mix64(h ^ key);
        }
        return h;
    }

    /** 禁区最小半径（日志用）。 */
    private static double minZoneRadius(List<CityZone> zones) {
        double min = Double.MAX_VALUE;
        for (CityZone zone : zones) {
            min = Math.min(min, Math.sqrt(zone.radiusSquared()));
        }
        return zones.isEmpty() ? 0.0 : min;
    }

    /** 禁区最大半径（日志用）。 */
    private static double maxZoneRadius(List<CityZone> zones) {
        double max = 0.0;
        for (CityZone zone : zones) {
            max = Math.max(max, Math.sqrt(zone.radiusSquared()));
        }
        return max;
    }

    /** 禁区总面积（各城圆面积直接相加，重叠没去重，日志里写「约」）。 */
    private static double zoneAreaBlocks(List<CityZone> zones) {
        double sum = 0.0;
        for (CityZone zone : zones) {
            sum += Math.PI * zone.radiusSquared();
        }
        return sum;
    }

    // ------------------------------------------------------------ 城网格

    /**
     * 城：只有「某座城的画法翻面」或「城数据 / 高度图变了」才重建顶点。
     *
     * <p>DOT 档（投影直径 &lt; 12 艺术像素）<b>不建房子</b> —— 那一段交给 {@link #updateCityDots}
     * 一城一个像素点；12 像素以下房子本来也认不出来，建了只是白烧顶点。</p>
     */
    private static void updateCities(List<CityView> views) {
        float lift = lift();

        // 1) 这一套城 + 各自画法 + 高度图版本 → 一个 long；没变就不重建
        long stamp = SpriteMath.mix64(FarTerrainClient.heightmapStamp() * 31L + views.size());
        for (CityView view : views) {
            SimSnapshot.CityInfo city = view.city();
            stamp = SpriteMath.mix64(stamp
                    ^ (city.id() * 0x9E3779B97F4A7C15L)
                    ^ (city.x() * 131L + city.z())
                    ^ (city.tier() * 8191L + city.population())
                    ^ (city.territoryRadius() * 4099L + view.lod().ordinal() + 1)
                    // 房子的屏幕兜底档位也进 stamp：只有跨档才重建，不吸附的话这里每帧都是新值，
                    // 顶点就得每帧重建（G58）。
                    ^ Float.floatToIntBits(view.floorBlocks()));
        }
        if (stamp == cityStamp) {
            return;
        }
        cityStamp = stamp;
        long bakeStart = FarSpriteProfile.clock();
        FarSpriteProfile.count(HOUSE_REBUILDS);
        profileHouseAnchor = null;

        // 2) 重建：PILE 画「一坨小房子」（3–5 栋摊在城心），SCATTER 照旧撒房子，DOT 一栋不建
        Builder houses = new Builder();
        int pileCities = 0;
        int pileHouses = 0;
        int pileQuads = 0;
        int scatterCities = 0;
        for (CityView view : views) {
            SimSnapshot.CityInfo city = view.city();
            if (view.lod() == CityLod.DOT || view.groundY() < 0) {
                continue;
            }
            float cx = view.cx();
            float cz = view.cz();
            int groundY = view.groundY();
            float floorBlocks = view.floorBlocks();
            // 小房子堆的落点已经是世界坐标（半径和间距都按当前房子宽度算好了，见 SpriteMath#pileHouses），
            // 散房仍是「疆域内的相对落点」，两者都不再额外缩放。
            List<HousePlacement> placements = view.lod() == CityLod.PILE
                    ? SpriteMath.pileHouses(city.id(), city.territoryRadius(), floorBlocks)
                    : SpriteMath.scatterHouses(city.id(), city.tier(), city.population(), city.territoryRadius());
            int before = houses.quads;
            for (int i = 0; i < placements.size(); i++) {
                HousePlacement house = placements.get(i);
                float wx = cx + house.dx();
                float wz = cz + house.dz();
                int houseGroundY = anchorTopY(Mth.floor(wx), Mth.floor(wz));
                if (houseGroundY < 0) {
                    houseGroundY = groundY;
                }
                // 屏幕兜底：自己那档（4–8 格）和整城房子的下限取大者，远看就是一排能认出来的房子。
                float blocks = Math.max(house.blocks(), floorBlocks);
                int variant = (int) SpriteMath.mix64(((long) city.id() << 32) ^ i) & 3;
                int tile = sceneReady || miniReady ? 8 + (Mth.clamp(city.tier(), 1, 4) - 1) * 4 + variant : -1;
                houses.centered(wx, houseGroundY + lift, wz, blocks, tile);
                if (FarSpriteProfile.evidenceEnabled() && profileHouseAnchor == null) {
                    profileHouseAnchor = new float[]{wx, houseGroundY + lift, wz, blocks};
                }
            }
            if (view.lod() == CityLod.PILE) {
                pileCities++;
                pileHouses += placements.size();
                pileQuads += houses.quads - before;
            } else {
                scatterCities++;
            }
        }
        int houseQuads = houses.quads - pileQuads;
        FarSpriteProfile.duration(HOUSE_BAKE_NS, bakeStart);
        HOUSES.upload(houses);
        lastPileQuads = pileQuads;
        lastPileCities = pileCities;
        lastHouseQuads = houseQuads;
        FarDebugStats.spriteRebuilds++;
        LOGGER.info("[worldbox] 像素精灵：城网格重建 {} 座城（点 {} 座 / 小房子堆 {} 座 / {} 栋 / {} 个四边形；散房 {} 座 / {} 个四边形）{}",
                views.size(), views.size() - pileCities - scatterCities, pileCities, pileHouses,
                pileQuads, scatterCities, houseQuads,
                lastLodNote.isEmpty() ? "" : "｜" + lastLodNote);
        lastLodNote = "";
    }

    private static List<CreatureDotSource.Dot> collectCreatureDots() {
        return com.yumo233.worldbox.client.pixel.TerritoryArtLayer.artPathActive()
                ? List.of() : CreatureDotSource.collect(Minecraft.getInstance());
    }

    /** 野兽点（item 296）：远景精灵画不出羊 / 狼，按 1 艺术像素出点。 */
    private static void updateCreatureDots(List<CreatureDotSource.Dot> dots) {
        DotBuilder sheep = new DotBuilder(CreatureDotSource.SHEEP_COLOR);
        DotBuilder wolf = new DotBuilder(CreatureDotSource.WOLF_COLOR);
        for (CreatureDotSource.Dot dot : dots) {
            if (dot.wolf()) {
                wolf.point(dot.x(), dot.y(), dot.z(), 1.0f);
            } else {
                sheep.point(dot.x(), dot.y(), dot.z(), 1.0f);
            }
        }
        SHEEP_DOTS.upload(sheep);
        WOLF_DOTS.upload(wolf);
    }

    /** 城点只取 DOT 档，由带滞回的 {@link SpriteMath#cityLod} 统一决定城点与房屋的交接。 */
    private static void updateCityDots(List<CityView> views) {
        long stamp = SpriteMath.mix64(FarTerrainClient.heightmapStamp() * 31L + 7L);
        int dotCities = 0;
        for (CityView view : views) {
            SimSnapshot.CityInfo city = view.city();
            if (view.lod() != CityLod.DOT) {
                continue;
            }
            stamp = SpriteMath.mix64(stamp
                    ^ (city.id() * 0x9E3779B97F4A7C15L)
                    ^ (city.x() * 131L + city.z())
                    ^ (city.territoryRadius() * 4099L));
            if (view.groundY() >= 0) {
                dotCities++;
            }
        }
        if (stamp == dotStamp && dotCities == lastCityDots) {
            return;
        }

        long bakeStart = FarSpriteProfile.clock();
        FarSpriteProfile.count(CITY_DOT_REBUILDS);
        DotBuilder dots = new DotBuilder(CITY_DOT_COLOR);
        float elevation = lift();
        profileCityDotAnchor = null;
        for (CityView view : views) {
            if (view.lod() != CityLod.DOT || view.groundY() < 0) {
                continue;
            }
            // 世界边长填城的投影直径：顶点着色器只拿它做「该不该剔除」的尺寸判断，点永远是 1 个艺术像素，
            // 填多大都不影响屏幕上的大小（城点批的剔除阈值还给到永不剔除，见方法注释）。
            float diameter = Math.max(1, view.city().territoryRadius()) * 2.0f;
            dots.point(view.cx(), view.groundY() + elevation, view.cz(), diameter);
            if (FarSpriteProfile.evidenceEnabled() && profileCityDotAnchor == null) {
                profileCityDotAnchor = new float[]{view.cx(), view.groundY() + elevation, view.cz(), diameter};
            }
        }
        dotStamp = stamp;
        FarSpriteProfile.duration(CITY_DOT_BAKE_NS, bakeStart);
        CITY_DOTS.upload(dots);
        lastCityDots = dots.count;
        if (dotCities > 0) {
            LOGGER.info("[worldbox] 像素精灵：城点批重建 {} 颗（DOT 档 {} 座城）", dots.count, dotCities);
        }
    }

    // ------------------------------------------------------------ 绘制

    private static boolean drawWithIris(IrisSceneRenderer scene, float pixelsPerBlock,
                                        float yawCos, float yawSin, float orthoDensity,
                                        float minHouseArtPx, List<CreatureDotSource.Dot> creatureDots) {
        // 方块和模型先提交，标准深度测试逐像素决定遮挡。
        boolean treeDots = TREE_DOTS.emit(scene, pixelsPerBlock, orthoDensity, TREE_ICON_MIN_PIXELS);
        CITY_DOTS.emit(scene, pixelsPerBlock, orthoDensity, Float.MAX_VALUE);
        drawCreatureDots(scene, creatureDots, pixelsPerBlock, orthoDensity);
        boolean treeIcons = TREES.emit(scene, pixelsPerBlock, orthoDensity, yawCos, yawSin, TREE_ICON_MIN_PIXELS, true);
        // 房宽已按城心定档。透视下各落点距离不同，保留通用的精灵可见阈值。
        float minimum = minPixels();
        boolean splitHouseAtlas = Math.max(minimum, minHouseArtPx) < FULL_ART_MIN_PIXELS;
        HOUSES.emit(scene, pixelsPerBlock, orthoDensity, yawCos, yawSin, minimum, splitHouseAtlas);
        return treeDots || treeIcons;
    }

    private static void drawCreatureDots(IrisSceneRenderer scene, List<CreatureDotSource.Dot> dots,
                                        float perspective, float ortho) {
        if (dots.isEmpty()) return;
        VertexConsumer out = scene.markers();
        for (CreatureDotSource.Dot dot : dots) {
            if (NATIVE_CREATURE_DOTS.consume(dot) || !scene.visible(dot.x(), dot.y(), dot.z())) continue;
            float scale = density(scene.camera, dot.x(), dot.y(), dot.z(), perspective, ortho);
            if (scale < SpriteMath.DOT_THRESHOLD_PX) {
                scene.marker(out, dot.x(), dot.y(), dot.z(), 0.5f / scale, dot.color());
            }
        }
    }

    private static float density(Vec3 camera, float x, float y, float z, float perspective, float ortho) {
        return ortho > 0 ? ortho : perspective / (float) Math.max(1.0, Math.sqrt(camera.distanceToSqr(x, y, z)));
    }

    static float atlasUv(float uv, int tile, boolean horizontal, boolean mini) {
        if (tile < 0) return uv;
        int cell = horizontal ? tile % 4 : tile / 4;
        float inset = mini ? 0.125f : 0.0f;
        return (cell + inset + uv * (1 - 2 * inset)) / (horizontal ? 4 : 6);
    }

    /**
     * 画这一帧：<b>点批（树点 → 城点）→ 树图标 → 房子</b>。
     *
     * <p>同一种精灵在同一时刻只走一条路：顶点着色器按 12 艺术像素分界（点批 {@code px >= 12} 丢，
     * 图标批 {@code px < 12} 丢），所以树上不会出现「点叠在图标上」；城点批的阈值给到永不剔除，
     * 因为城的档位是 CPU 侧带滞回定好的。</p>
     */
    private static void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
                             Vec3 cameraPos, float pixelsPerBlock, float nearCull,
                             float yawCos, float yawSin,
                             float orthoDensity, float minHouseArtPx, int viewWidth, int viewHeight) {
        float probe = probe();
        boolean noDepth = Boolean.getBoolean(PROP_NO_DEPTH);
        float iconMinPixels = probe >= 1.5f ? 0.0f : minPixels();
        float radius = probe >= 1.5f ? -1.0f : nearCull;
        ShaderInstance dotShader = SpriteShaders.dotShader();

        // 状态：深度测试开（和地形、真方块比深度）、不剔除（贴地四边形两面都看得到）、
        //      关混合（片元里 alpha < 0.5 直接丢，硬边；开了混合反而会让边缘糊）
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        if (noDepth) {
            RenderSystem.disableDepthTest();
        }
        RenderSystem.disableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        int glErrorBefore = GL11.glGetError();

        try {
            // 1) 点批：顶点着色器把世界中心换算到艺术像素格上，铺正好 1 个艺术像素。
            //    点批不测深度：一个艺术像素在俯瞰段盖住七八个世界格，点落在中心那一格，
            //    同一像素里只要有一格坡比中心高，深度比较就会把点整块啃掉（实测 20 座城只剩 13 块）。
            //    点代表的就是这一格地皮（森林 / 城池），盖在自己的地形上才是对的。
            if (dotShader != null) {
                RenderSystem.disableDepthTest();
                dotShader.safeGetUniform("CameraPos").set((float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);
                dotShader.safeGetUniform("YawCS").set(yawCos, yawSin);
                dotShader.safeGetUniform("PixelsPerBlock").set(pixelsPerBlock);
                dotShader.safeGetUniform("OrthoPixelsPerBlock").set(orthoDensity);
                dotShader.safeGetUniform("NearCullRadius").set(radius);
                dotShader.safeGetUniform("ArtSize").set((float) viewWidth, (float) viewHeight);
                dotShader.safeGetUniform("DebugMode").set(probe);
                dotShader.safeGetUniform("DotMaxPixels").set(TREE_ICON_MIN_PIXELS);
                TREE_DOTS.draw(modelView, projection, dotShader);
                // 城点：档位已由 CPU 侧带滞回定好，这里不再按尺寸判一次
                dotShader.safeGetUniform("DotMaxPixels").set(Float.MAX_VALUE);
                CITY_DOTS.draw(modelView, projection, dotShader);
                // 野兽点：ArtSize 已是画布像素（viewWidth,viewHeight），阈值退回树点同级 = 一点一像素
                dotShader.safeGetUniform("DotMaxPixels").set((float) SpriteMath.DOT_THRESHOLD_PX);
                SHEEP_DOTS.draw(modelView, projection, dotShader);
                WOLF_DOTS.draw(modelView, projection, dotShader);
            }

            // 2) 图标批：小于树图标下限的落点由上面的点批覆盖。图标参与深度测试。
            if (!noDepth) {
                RenderSystem.enableDepthTest();
            }
            shader.safeGetUniform("CameraPos").set((float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);
            shader.safeGetUniform("YawCS").set(yawCos, yawSin);
            shader.safeGetUniform("PixelsPerBlock").set(pixelsPerBlock);
            shader.safeGetUniform("NearCullRadius").set(radius);
            shader.safeGetUniform("DebugMode").set(probe);
            shader.safeGetUniform("MinSpritePixels").set(0.0f);
            shader.safeGetUniform("OrthoPixelsPerBlock").set(orthoDensity);
            drawArt(TREES, modelView, projection, shader, probe >= 1.5f ? 0.0f : TREE_ICON_MIN_PIXELS);
            drawArt(HOUSES, modelView, projection, shader,
                    probe >= 1.5f ? 0.0f : Math.max(iconMinPixels, minHouseArtPx));
        } finally {
            int glErrorAfter = GL11.glGetError();
            if (noDepth) {
                RenderSystem.enableDepthTest();
            }
            RenderSystem.enableBlend();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            logDiagnostics(modelView, projection, cameraPos, pixelsPerBlock, radius, probe,
                    glErrorBefore, glErrorAfter);
        }
    }

    /**
     * 渲染诊断：把「顶点格式、第一批锚点、第一棵树投到屏幕上的像素坐标、GL 错误」打一行。
     *
     * <p>只在这一组旋钮（探针档位/抬升/最小像素/近景线）变了以后打一次，不刷屏。
     * 排查“精灵层一个像素都不出”时靠它区分三种情况：顶点数据没绑上（锚点全 0）、
     * 几何被裁到屏幕外（像素坐标跑到 0..宽高 之外）、片元被全丢（GL 错误码）。</p>
     */
    private static void drawArt(SpriteBatch batch, Matrix4f modelView, Matrix4f projection,
                                ShaderInstance shader, float minimum) {
        shader.safeGetUniform("MinPixels").set(minimum);
        shader.safeGetUniform("MaxPixels").set(Float.MAX_VALUE);
        if (miniReady && sceneReady && minimum > 0.0f && minimum < FULL_ART_MIN_PIXELS) {
            shader.safeGetUniform("MaxPixels").set(FULL_ART_MIN_PIXELS);
            batch.draw(modelView, projection, shader, MINI);
            shader.safeGetUniform("MinPixels").set(FULL_ART_MIN_PIXELS);
            shader.safeGetUniform("MaxPixels").set(Float.MAX_VALUE);
        }
        batch.draw(modelView, projection, shader, sceneReady ? SCENE : miniReady ? MINI : batch.textureId);
    }

    private static void logDiagnostics(Matrix4f modelView, Matrix4f projection, Vec3 cameraPos,
                                       float pixelsPerBlock, float radius, float probe,
                                       int glErrorBefore, int glErrorAfter) {
        String signature = probe + "|" + lift() + "|" + minPixels() + "|" + Math.round(radius)
                + "|" + Boolean.getBoolean(PROP_NO_DEPTH);
        if (signature.equals(lastDiagnosticsSignature)) {
            return;
        }
        lastDiagnosticsSignature = signature;
        Minecraft minecraft = Minecraft.getInstance();
        int width = minecraft.getWindow().getWidth();
        int height = minecraft.getWindow().getHeight();
        String projected = "没有树";
        float[] anchor = firstTreeAnchor;
        if (anchor != null) {
            Matrix4f viewProj = new Matrix4f(projection).mul(modelView);
            var clip = viewProj.transform(new org.joml.Vector4f(anchor[0], anchor[1], anchor[2], 1.0f));
            float ndcX = clip.w == 0.0f ? Float.NaN : clip.x / clip.w;
            float ndcY = clip.w == 0.0f ? Float.NaN : clip.y / clip.w;
            projected = String.format(Locale.ROOT,
                    "锚点(%.2f, %.2f, %.2f) 边长 %.1f → 裁剪 w=%.1f → 屏幕(%.0f, %.0f) 尺寸 %dx%d",
                    anchor[0], anchor[1], anchor[2], anchor[3], clip.w,
                    (ndcX * 0.5f + 0.5f) * width, (0.5f - ndcY * 0.5f) * height, width, height);
        }
        LOGGER.info("[worldbox] 精灵诊断 ── 探针 {} / 抬升 {} / 最小像素 {} / 近景线 {} / 关深度 {}；"
                        + "格式 {}（{} 字节，锚点元素 {}/{}）；相机 ({}, {}, {}) 每格 {} px；第一棵树 {}；GL 错误 {}→{}；"
                        + "两批 {} / {} 个四边形，贴图 id {} / {}",
                probe, lift(), minPixels(), radius, Boolean.getBoolean(PROP_NO_DEPTH),
                SpriteFormat.FORMAT, SpriteFormat.STRIDE,
                SpriteFormat.ELEMENT_ANCHOR.index(), SpriteFormat.ELEMENT_ANCHOR.toString(),
                String.format(Locale.ROOT, "%.1f", cameraPos.x),
                String.format(Locale.ROOT, "%.1f", cameraPos.y),
                String.format(Locale.ROOT, "%.1f", cameraPos.z),
                String.format(Locale.ROOT, "%.1f", pixelsPerBlock), projected,
                glErrorBefore, glErrorAfter,
                TREES.quads, HOUSES.quads,
                TREES.textureIdString(), HOUSES.textureIdString());
    }

    // ------------------------------------------------------------ 一批网格
    /**
     * 一张贴图的一批精灵：一个 {@link VertexBuffer} + 顶点/索引一次性上传。
     *
     * <p>重建时机见 {@link #updateTrees} / {@link #updateCities}；重建是「新建一个缓冲再换引用」，
     * 旧缓冲在同一个渲染线程里立刻释放，不会漏显存。</p>
     */
    private static final class SpriteBatch {
        private final String label;
        private final SpriteAssets asset;
        private final ResourceLocation textureId;
        private AbstractTexture texture;
        private VertexBuffer buffer;
        private float[] irisVertices;
        private int quads;

        SpriteBatch(String label, SpriteAssets asset) {
            this.label = label;
            this.asset = asset;
            this.textureId = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID,
                    "textures/sprites/" + asset.file() + ".png");
        }

        void upload(Builder builder) {
            int quadCount = builder.quads;
            int vertexCount = builder.vertices;
            release();
            if (irisGeometry) {
                quads = quadCount;
                if (quadCount > 0) irisVertices = builder.data;
                return;
            }
            if (quadCount == 0) {
                quads = 0;
                return;
            }
            long uploadStart = FarSpriteProfile.clock();
            int stride = SpriteFormat.STRIDE;
            ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertexCount * stride));
            ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, quadCount * 24));
            ByteBufferBuilder.Result vertexResult;
            ByteBufferBuilder.Result indexResult;
            try {
                long vertexPointer = vertexBuilder.reserve(vertexCount * stride);
                for (int i = 0; i < vertexCount * SpriteFormat.FLOATS; i++) {
                    MemoryUtil.memPutFloat(vertexPointer + i * 4L, builder.data[i]);
                }
                vertexResult = vertexBuilder.build();

                long indexPointer = indexBuilder.reserve(quadCount * 24);
                for (int i = 0; i < quadCount * 6; i++) {
                    MemoryUtil.memPutInt(indexPointer + i * 4L, builder.indices[i]);
                }
                indexResult = indexBuilder.build();
            } catch (RuntimeException e) {
                vertexBuilder.close();
                indexBuilder.close();
                throw e;
            }

            MeshData.DrawState drawState = new MeshData.DrawState(SpriteFormat.FORMAT,
                    vertexCount, quadCount * 6, VertexFormat.Mode.QUADS, VertexFormat.IndexType.INT);
            MeshData mesh = new MeshData(vertexResult, drawState);
            long submitStart = FarSpriteProfile.clock();
            VertexBuffer created = new VertexBuffer(VertexBuffer.Usage.STATIC);
            created.bind();
            created.upload(mesh);
            created.uploadIndexBuffer(indexResult);
            VertexBuffer.unbind();
            FarSpriteProfile.duration(BUFFER_SUBMIT_NS, submitStart);
            mesh.close();
            indexResult.close();
            vertexBuilder.close();
            indexBuilder.close();

            buffer = created;
            quads = quadCount;
            FarSpriteProfile.duration(UPLOAD_NS, uploadStart);
        }

        String textureIdString() {
            return (sceneReady ? SCENE : miniReady ? MINI : textureId) + "（" + (texture == null ? "未取" : "id " + texture.getId()) + "）";
        }

        boolean emit(IrisSceneRenderer scene, float perspective, float ortho,
                     float yawCos, float yawSin, float minimum, boolean splitAtlas) {
            if (irisVertices == null) return false;
            boolean submittedMini = false;
            if (sceneReady && miniReady && splitAtlas) {
                submittedMini = emit(scene, perspective, ortho, yawCos, yawSin, minimum, FULL_ART_MIN_PIXELS, MINI);
                minimum = FULL_ART_MIN_PIXELS;
            }
            boolean submittedFull = emit(scene, perspective, ortho, yawCos, yawSin, minimum, Float.MAX_VALUE,
                    sceneReady ? SCENE : miniReady ? MINI : textureId);
            return submittedMini || submittedFull;
        }

        private boolean emit(IrisSceneRenderer scene, float perspective, float ortho,
                             float yawCos, float yawSin, float minimum, float maximum, ResourceLocation resource) {
            boolean mini = resource.equals(MINI);
            boolean submitted = false;
            long bufferStart = FarSpriteProfile.clock();
            VertexConsumer out = scene.cutout(resource);
            FarSpriteProfile.duration(IRIS_BUFFER_NS, bufferStart);
            for (int quad = 0; quad < quads; quad++) {
                int start = quad * 4 * SpriteFormat.FLOATS;
                float x = irisVertices[start + 5];
                float y = irisVertices[start + 6];
                float z = irisVertices[start + 7];
                float pixels = irisVertices[start + 8] * density(scene.camera, x, y, z, perspective, ortho);
                if (!SpriteMath.inPixelBand(pixels, minimum, maximum) || !scene.visible(x, y, z)) continue;
                for (int corner = 0; corner < 4; corner++) {
                    int offset = start + corner * SpriteFormat.FLOATS;
                    float right = irisVertices[offset];
                    float up = irisVertices[offset + 1];
                    int tile = (int) irisVertices[offset + 2];
                    scene.vertex(out, x - right * yawCos - up * yawSin, y, z - right * yawSin + up * yawCos,
                            0xffffffff, atlasUv(irisVertices[offset + 3], tile, true, mini),
                            atlasUv(irisVertices[offset + 4], tile, false, mini));
                }
                submitted = true;
            }
            return submitted;
        }

        void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader, ResourceLocation resource) {
            if (buffer == null || quads == 0) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            var textures = minecraft.getTextureManager();
            boolean missing = FarSpriteProfile.detailing() && textures.getTexture(resource, null) == null;
            long textureStart = FarSpriteProfile.clock();
            texture = textures.getTexture(resource);
            FarSpriteProfile.textureLookup(textureStart, missing);
            shader.safeGetUniform("AtlasInset").set(resource.equals(MINI) ? 0.125f : 0.0f);
            // 采样器名必须跟 sprite.fsh 里的 SpriteMap 对上，不能叫 Sampler0：
            // VertexBuffer.drawWithShader 内部先调 ShaderInstance.setDefaultUniforms()，
            // 那段会把 Sampler0..Sampler11 改写成 RenderSystem.getShaderTexture(i)（也就是当前
            // 绑着的方块图集 / 上一遍离屏贴图），我们的 setSampler 会被冲掉，精灵就去采别人的图。
            shader.setSampler(SAMPLER, texture);
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
            VertexBuffer.unbind();
        }

        void release() {
            irisVertices = null;
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            quads = 0;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    // ------------------------------------------------------------ 顶点搭建

    /**
     * 顶点/索引攒批器：先往两个 float/int 数组里塞，最后整块上传。
     *
     * <p>摆法只有一种：{@link #centered}，图心对准锚点（散房、小房子堆、树）。</p>
     * <p>四边形的四个角顺序固定 TL / BL / BR / TR；顶点里存图内坐标（右, 远），世界位置由
     * {@code sprite.vsh} 按相机 yaw 的屏幕 up/right 算出来（ADR 0014 修订），所以 CPU 侧不旋转、
     * 也不做 UV 轮换。</p>
     */
    private static final class Builder {
        private float[] data = new float[SpriteFormat.FLOATS * 4 * 64];
        private int[] indices = new int[6 * 64];
        private int vertices;
        private int quads;

        void centered(float x, float y, float z, float blocks, int tile) {
            float half = blocks * 0.5f;
            quad(x, y, z, blocks, half, -half, half, tile);
        }

        private void quad(float x, float y, float z, float blocks,
                          float rightHalf, float awayMin, float awayMax, int tile) {
            ensure(1);
            int base = vertices;
            // TL / BL / BR / TR
            vertex(base, rightHalf, awayMin, awayMax, x, y, z, blocks, 0, tile);
            vertex(base + 1, rightHalf, awayMin, awayMax, x, y, z, blocks, 1, tile);
            vertex(base + 2, rightHalf, awayMin, awayMax, x, y, z, blocks, 2, tile);
            vertex(base + 3, rightHalf, awayMin, awayMax, x, y, z, blocks, 3, tile);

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

        private void vertex(int index, float rightHalf, float awayMin, float awayMax,
                            float x, float y, float z, float blocks, int corner, int tile) {
            // corner 0=图左上 1=左下 2=右下 3=右上；图片「上」= 图内远，由着色器按相机 yaw 摆到屏幕上方
            float right = (corner == 0 || corner == 1) ? -rightHalf : rightHalf;
            float away = (corner == 0 || corner == 3) ? awayMax : awayMin;
            float u = (corner == 0 || corner == 1) ? 0.0f : 1.0f;
            float v = (corner == 0 || corner == 3) ? 0.0f : 1.0f;

            int offset = index * SpriteFormat.FLOATS;
            data[offset] = right;
            data[offset + 1] = away;
            data[offset + 2] = tile;
            data[offset + 3] = u;
            data[offset + 4] = v;
            data[offset + 5] = x;
            data[offset + 6] = y;
            data[offset + 7] = z;
            data[offset + 8] = blocks;
        }

        /** 数组不够长就翻倍（树一次几十万顶点，按需长比预开一个大数组省内存）。 */
        void ensure(int extraQuads) {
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
    // ------------------------------------------------------------ 一批点

    /**
     * 一批点精灵：每颗点 4 个顶点（角由顶点着色器按 {@code gl_VertexID & 3} 铺开），共用一个
     * {@link VertexBuffer}。数据量比图标批小一个数量级（一颗点 20 字节 × 4），树点全量也只有几百 KB。
     */
    private static final class DotBatch {
        private final String label;
        private VertexBuffer buffer;
        private DotBuilder irisDots;
        private int count;

        DotBatch(String label) {
            this.label = label;
        }

        void upload(DotBuilder builder) {
            release();
            count = builder.count;
            int vertexCount = builder.vertices;
            if (count == 0) {
                return;
            }
            if (irisGeometry) {
                irisDots = builder;
                return;
            }
            long uploadStart = FarSpriteProfile.clock();
            int stride = DotFormat.STRIDE;
            ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertexCount * stride));
            ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, count * 24));
            ByteBufferBuilder.Result vertexResult;
            ByteBufferBuilder.Result indexResult;
            try {
                long pointer = vertexBuilder.reserve(vertexCount * stride);
                for (int i = 0; i < vertexCount; i++) {
                    long base = pointer + (long) i * stride;
                    MemoryUtil.memPutFloat(base, builder.positions[i * 3]);
                    MemoryUtil.memPutFloat(base + 4L, builder.positions[i * 3 + 1]);
                    MemoryUtil.memPutFloat(base + 8L, builder.positions[i * 3 + 2]);
                    // COLOR 是 UBYTE4（normalized），内存里按 R,G,B,A 排；builder 里存的就是这个字节序
                    MemoryUtil.memPutInt(base + 12L, builder.abgr);
                    MemoryUtil.memPutFloat(base + 16L, builder.anchors[i]);
                }
                vertexResult = vertexBuilder.build();
                long indexPointer = indexBuilder.reserve(count * 24);
                for (int i = 0; i < count * 6; i++) {
                    MemoryUtil.memPutInt(indexPointer + (long) i * 4, builder.indices[i]);
                }
                indexResult = indexBuilder.build();
            } catch (RuntimeException e) {
                vertexBuilder.close();
                indexBuilder.close();
                throw e;
            }
            MeshData.DrawState drawState = new MeshData.DrawState(DotFormat.FORMAT,
                    vertexCount, count * 6, VertexFormat.Mode.QUADS, VertexFormat.IndexType.INT);
            MeshData mesh = new MeshData(vertexResult, drawState);
            long submitStart = FarSpriteProfile.clock();
            VertexBuffer created = new VertexBuffer(VertexBuffer.Usage.STATIC);
            boolean uploaded = false;
            try {
                created.bind();
                created.upload(mesh);
                created.uploadIndexBuffer(indexResult);
                uploaded = true;
            } finally {
                VertexBuffer.unbind();
                FarSpriteProfile.duration(BUFFER_SUBMIT_NS, submitStart);
                mesh.close();
                indexResult.close();
                // Result.close() 只把结果还回批次（计数递减），builder 自己那块原生内存得
                // builder.close() 才 free。这两个 builder 每帧新开一份（兽点逐帧重建），
                // 只关 result 就是每帧漏 4 KiB —— 原生内存，GC 管不着。
                vertexBuilder.close();
                indexBuilder.close();
                if (!uploaded) {
                    created.close();
                }
            }
            buffer = created;
            FarSpriteProfile.duration(UPLOAD_NS, uploadStart);
        }

        void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
            if (buffer == null || count == 0) {
                return;
            }
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
            VertexBuffer.unbind();
        }

        boolean emit(IrisSceneRenderer scene, float perspective, float ortho, float maximum) {
            if (irisDots == null) return false;
            boolean submitted = false;
            VertexConsumer out = scene.markers();
            int abgr = irisDots.abgr;
            int color = (abgr & 0xff00ff00) | ((abgr & 0xff0000) >>> 16) | ((abgr & 0xff) << 16);
            for (int vertex = 0; vertex < irisDots.vertices; vertex += 4) {
                int offset = vertex * 3;
                float x = irisDots.positions[offset];
                float y = irisDots.positions[offset + 1];
                float z = irisDots.positions[offset + 2];
                if (!scene.visible(x, y, z)) continue;
                float scale = density(scene.camera, x, y, z, perspective, ortho);
                if (SpriteMath.inPixelBand(irisDots.anchors[vertex] * scale, 0.0f, maximum)) {
                    scene.marker(out, x, y, z, 0.5f / scale, color);
                    submitted = true;
                }
            }
            return submitted;
        }

        void release() {
            irisDots = null;
            count = 0;
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
        }
    }

    /** 点批的顶点拼装（位置 + 顶点色 + 世界边长，见 {@link DotFormat}）。 */
    private static final class DotBuilder {
        private final int abgr;
        private float[] positions = new float[3 * 4 * 256];
        private float[] anchors = new float[4 * 256];
        private int[] indices = new int[6 * 256];
        private int count;
        private int vertices;

        DotBuilder(int abgr) {
            this.abgr = abgr;
        }

        /** 一颗点：世界中心 + 世界边长（只有顶点着色器的「该不该画成点」用得到）。 */
        void point(float x, float y, float z, float blocks) {
            ensure();
            int base = vertices;
            for (int i = 0; i < 4; i++) {
                int v = base + i;
                positions[v * 3] = x;
                positions[v * 3 + 1] = y;
                positions[v * 3 + 2] = z;
                anchors[v] = blocks;
            }
            int indexBase = count * 6;
            indices[indexBase] = base;
            indices[indexBase + 1] = base + 1;
            indices[indexBase + 2] = base + 2;
            indices[indexBase + 3] = base + 2;
            indices[indexBase + 4] = base + 3;
            indices[indexBase + 5] = base;
            vertices += 4;
            count++;
        }

        private void ensure() {
            int needVertices = vertices + 4;
            if (needVertices * 3 > positions.length) {
                int size = positions.length;
                while (needVertices * 3 > size) {
                    size *= 2;
                }
                positions = java.util.Arrays.copyOf(positions, size);
                anchors = java.util.Arrays.copyOf(anchors, size / 3);
            }
            if ((count + 1) * 6 > indices.length) {
                int size = indices.length;
                while ((count + 1) * 6 > size) {
                    size *= 2;
                }
                indices = java.util.Arrays.copyOf(indices, size);
            }
        }
    }
}
