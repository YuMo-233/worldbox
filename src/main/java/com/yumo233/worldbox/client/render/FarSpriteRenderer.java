package com.yumo233.worldbox.client.render;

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
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.sprite.SpriteAssets;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.sprite.SpriteMath.CityLod;
import com.yumo233.worldbox.client.sprite.SpriteMath.HousePlacement;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;

/**
 * 远景建筑与树的<b>像素精灵层</b>（ADR 0010 / 工单 §3–§5）。
 *
 * <p>地形归远景体素管，建筑和树不碰地形网格：每座城 / 每棵树是<b>一张躺在 XZ 平面上的贴地四边形</b>
 * （不是 billboard，不随俯仰角立起来），贴图是 Twemoji 的最近邻放大图。</p>
 *
 * <h2>为什么顶点里存「图内坐标」而不是世界坐标</h2>
 * 精灵的朝向跟着相机水平转向走：图片「上边」永远指向远处、「右边」永远指向屏幕右。
 * 如果每转一点相机就重算一遍世界坐标，1024 盘上几万棵树每帧重传顶点，CPU 直接爆。
 * 所以顶点里存的是「以锚点为原点的图内 (右, 远)」，世界坐标在顶点着色器里转出来
 * （{@code sprite.vsh}）：相机转圈时一个顶点都不用碰。
 *
 * <h2>转轴推导</h2>
 * 记相机水平朝向 {@code f = (fx, fz)}（已归一化），图内「右」在世界里是屏幕右
 * {@code (-fz, fx)}，图内「远」是 {@code (fx, fz)}。这两个方向加上世界上方 {@code +Y} 构成左手系，
 * 不能直接当成绕 Y 轴旋转的 X/Z 轴；换成「图内右 + 指向相机的 -远」就正好是绕 Y 轴的标准旋转：
 * {@code rot = (lx*cos + la*sin, lx*sin - la*cos)}，其中 {@code cos = -fz}、{@code sin = fx}、
 * {@code lx} = 图内右、{@code la} = 图内远。校验：朝北（f=(0,-1)）→ 图内右投到东、图内远投到北；
 * 朝东（f=(1,0)）→ 图内右投到南、图内远投到东。</p>
 *
 * <h2>每帧干什么</h2>
 * <ul>
 *   <li>树网格：<b>只在高度图换过时重建</b>（{@code heightmapStamp} 变一次重建一次），
 *       视野剔除、2px 剔除、近景剔除全在顶点着色器里按相机算，所以相机随便动都不用重建（G58）；</li>
 *   <li>城网格：每帧只算 20 来座城的屏幕投影直径 + 滞回判定，<b>只有某座城的画法翻转时才重建</b>；</li>
 *   <li>绘制：按贴图分三批（城堡 / 房子 / 树），一批一次 draw call，吃主帧缓冲的深度测试。</li>
 * </ul>
 *
 * <p>画在 {@code AFTER_PARTICLES}：这时主帧缓冲里已经有真方块、水和合成回来的远景体素，
 * 精灵层因此在所有地形之上、且<b>不吃</b>像素风后处理（emoji 的红/橙会被量化成沙/岩石色）。</p>
 *
 * <p><b>为什么不用 {@code AFTER_TRANSLUCENT_BLOCKS}</b>：这一局的渲染管线里区块各层是 Sodium 画的，
 * NeoForge 那几个「区块层画完」的阶段（solid / cutout / translucent）压根不派发，实机只剩
 * {@code after_sky / after_entities / after_block_entities / after_particles / after_weather / after_level}
 * 六个阶段（见 G56 的实测）。挂在 translucent 上会一帧都不触发，精灵层直接零像素。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class FarSpriteRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 应急总开关：{@code -Dworldbox.sprites.off=true}，或运行期 {@code /worldbox sprite off}（拍对照图用）。 */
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

    /** 每座城上一次的画法（滞回记忆，按城 id）。 */
    private static final Map<Integer, CityLod> LOD_BY_CITY = new HashMap<>();

    /** 每座城房子的屏幕兜底宽度（格，已吸附到 1.15 倍档位；等于「这城房子的世界宽度下限」）。 */
    private static final Map<Integer, Float> HOUSE_BLOCKS_BY_CITY = new HashMap<>();

    /** 树网格是按哪一版高度图建的。 */
    private static long treeStamp = Long.MIN_VALUE;
    /** 城网格是按「哪一版高度图 + 哪一套城 + 各自什么画法」建的。 */
    private static long cityStamp = Long.MIN_VALUE;

    private static int lastTreeQuads;
    private static int lastPileQuads;
    private static int lastPileCities;
    private static int lastHouseQuads;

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
    /** 排查用：本 JVM 已经见过哪些渲染阶段。 */
    private static final Set<RenderLevelStageEvent.Stage> SEEN_STAGES = new HashSet<>();

    // ---- 排查用的运行期旋钮（只在实机定位渲染问题时由 /worldbox sprite ... 打开，正常玩都是默认值）----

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

    /** 上一次建网格用的抬升：抬升一变就重建（{@code /worldbox sprite lift}）。 */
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
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        // 排查用：-Dworldbox.sprites.log=true 时把本 JVM 见过的渲染阶段各打一行，
        // 用来确认挂的那个阶段到底派不派发（Sodium 接管区块渲染时区块层阶段会消失）。
        if (Boolean.getBoolean(PROP_LOG) && SEEN_STAGES.add(event.getStage())) {
            LOGGER.info("[worldbox] 渲染阶段出现：{}", event.getStage());
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        render(event);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            reset();
        }
    }

    /** 世界卸载：把显存里的三批网格放掉，滞回记忆清空。 */
    public static void reset() {
        HOUSES.release();
        TREES.release();
        LOD_BY_CITY.clear();
        treeStamp = Long.MIN_VALUE;
        cityStamp = Long.MIN_VALUE;
        lastTreeQuads = 0;
        lastPileQuads = 0;
        lastPileCities = 0;
        lastHouseQuads = 0;
        loggedFirstFrame = false;
        lastStatsLogMillis = 0L;
        FarDebugStats.spriteHasMesh = false;
        FarDebugStats.spriteQuads = 0;
    }

    // ------------------------------------------------------------ 主流程

    private static void render(RenderLevelStageEvent event) {
        long startNanos = System.nanoTime();
        // 抬升一变（/worldbox sprite lift）：重建网格，顶点里的世界高度才会跟着变
        float liftNow = lift();
        if (liftNow != lastLift) {
            lastLift = liftNow;
            treeStamp = Long.MIN_VALUE;
            cityStamp = Long.MIN_VALUE;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ShaderInstance shader = SpriteShaders.shader();
        SandboxHeightmap map = FarTerrainClient.heightmap();
        boolean ready = minecraft.level != null
                && SandboxDimension.isSandbox(minecraft.level)
                && !disabled()
                && shader != null
                && map != null
                && FarTerrainClient.hasMesh();
        if (!ready) {
            FarDebugStats.spriteHasMesh = false;
            FarDebugStats.spriteDrawMicros = (System.nanoTime() - startNanos) / 1000L;
            logNotReady(minecraft, shader, map);
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        float screenHeight = Math.max(1, minecraft.getWindow().getHeight());
        float pixelsPerBlock = SpriteMath.pixelsPerBlock(screenHeight, FarTerrainClient.fovY(minecraft));

        // 相机水平朝向（朝正下方时 XZ 约等于 0，退回 yaw 算，免得归一化炸掉）
        Vector3f look = camera.getLookVector();
        float fx = look.x;
        float fz = look.z;
        float horizontal = (float) Math.sqrt(fx * fx + fz * fz);
        if (horizontal < 1.0E-4f) {
            float yaw = camera.getYRot() * Mth.DEG_TO_RAD;
            fx = -Mth.sin(yaw);
            fz = Mth.cos(yaw);
        } else {
            fx /= horizontal;
            fz /= horizontal;
        }

        // 俯瞰 / 近景不自己判，全听视角状态机（交付 B：一个 progress 派生所有档位）。
        // 俯瞰段全画；近景段只画视距线以外（近处的真方块和真建筑自己会画）。
        // progress 没满 1 之前真方块层还在画（mixin 判的就是 progress >= 1 && !transitioning），
        // 所以精灵也用同一条线让位，免得接缝处两层同时出现。
        float seamRadius = SeamMask.radiusInBlocks(minecraft.options.renderDistance().get());
        ViewState.Snapshot view = ViewState.get().snapshot(Util.getMillis(), seamRadius);
        boolean overview = view.progress() >= 1.0f;
        float nearCull = overview ? SeamMask.NEVER_CULL : SeamMask.fadeEnd(seamRadius);

        // 城列表一帧只取一次：树禁区（城禁区）和城网格都吃同一份，避免两处各取一次出现不一致
        SimSnapshot snapshot = SimClientState.snapshot();
        List<SimSnapshot.CityInfo> cities = snapshot == null ? List.of() : snapshot.cities();
        updateTrees(map, cities, cameraPos, pixelsPerBlock);
        updateCities(map, snapshot, cities, cameraPos, pixelsPerBlock);

        if (HOUSES.quads == 0 && TREES.quads == 0) {
            FarDebugStats.spriteHasMesh = false;
            FarDebugStats.spriteDrawMicros = (System.nanoTime() - startNanos) / 1000L;
            return;
        }

        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        Matrix4f projection = FarTerrainClient.wideProjection(event.getProjectionMatrix());

        draw(modelView, projection, shader, cameraPos, fx, fz, pixelsPerBlock, nearCull);

        long micros = (System.nanoTime() - startNanos) / 1000L;
        FarDebugStats.spriteDrawMicros = micros;
        FarDebugStats.spriteHasMesh = true;
        FarDebugStats.spriteQuads = HOUSES.quads + TREES.quads;
        FarDebugStats.spriteTreeQuads = TREES.quads;
        FarDebugStats.spritePileQuads = lastPileQuads;
        FarDebugStats.spriteHouseQuads = lastHouseQuads;
        FarDebugStats.spriteCityCount = LOD_BY_CITY.size();
        FarDebugStats.spriteOverview = overview;
        FarDebugStats.spritePixelsPerBlock = pixelsPerBlock;
        FarDebugStats.spriteNearCullRadius = nearCull;
        logStats();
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
     * 树：只在「高度图换版 / 城列表（id + 疆域半径 + 房子兜底档位）变过」时重建。
     *
     * <p>逐格扫高度图（1024² = 104 万格，扫一遍十几毫秒），只对 {@code FOREST} 色号且 hash < 1/6 的格出树；
     * 落在城禁区（见 {@link #cityZones}）里的格直接跳过 —— 城地坪是按地形调色板重算的，城心本来就可能
     * 是 FOREST 绿，不挡的话树会长进城、压住房子。禁区判定只在重建时跑一次，不进每帧。
     * 摄像机怎么动都不重建 —— 剔除条件（&lt; 2 像素、近景段）全是逐帧的相机状态，放在顶点着色器里算。</p>
     */
    private static void updateTrees(SandboxHeightmap map, List<SimSnapshot.CityInfo> cities,
                                    Vec3 cameraPos, float pixelsPerBlock) {
        List<CityZone> zones = cityZones(cities, cameraPos, pixelsPerBlock);
        long stamp = treeStampOf(zones);
        if (stamp == treeStamp) {
            return;
        }
        long start = System.nanoTime();
        treeStamp = stamp;

        Builder builder = new Builder();
        int size = map.size();
        float lift = lift();
        firstTreeAnchor = null;
        int zoneTrees = 0;
        // 抬地计数：有多少棵如果按高度图那一列贴地会被凸出来的地皮盖住（诊断用，不进 G 门禁口径）
        int buriedTrees = 0;
        int buriedMax = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int color = map.colorAt(x, z);
                // 城禁区先挡：城里一格树都不长（平方距离比较，不开平方）。
                // 计数只数「本来真会长出来的树」—— 先过 treeAt 再计，不然这儿数出来的是禁区格子数，
                // 日志里会写成「砍掉 39220 棵」（实际砍掉 2751 棵，差一个数量级）。
                if (insideAnyZone(zones, x, z)) {
                    if (SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, color)) {
                        zoneTrees++;
                    }
                    continue;
                }
                if (!SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, color)) {
                    continue;
                }
                float blocks = SpriteMath.treeBlocks(SpriteMath.TREE_SALT, x, z);
                float wx = x + 0.5f + SpriteMath.jitter(SpriteMath.TREE_SALT, x, z, 1);
                float wz = z + 0.5f + SpriteMath.jitter(SpriteMath.TREE_SALT, x, z, 2);
                // 贴的是「远景地形画出来的那张顶面」，不是高度图这一列 —— 粗格取 8×8 最高、
                // 细格取格原点那列，用 map.surfaceY 会让精灵埋在凸出来的地皮里（实机零像素的根因）。
                int renderedTop = FarTerrainClient.renderedTopYAt(x, z);
                float wy = renderedTop + lift;
                if (renderedTop > map.surfaceY(x, z)) {
                    buriedTrees++;
                    buriedMax = Math.max(buriedMax, renderedTop - map.surfaceY(x, z));
                }
                if (firstTreeAnchor == null) {
                    firstTreeAnchor = new float[]{wx, wy, wz, blocks};
                }
                builder.centered(wx, wy, wz, blocks, 0);
            }
        }
        int quads = builder.quads;
        TREES.upload(builder);
        lastTreeQuads = quads;
        FarDebugStats.spriteRebuilds++;
        FarDebugStats.spriteBuildMillis = (System.nanoTime() - start) / 1_000_000L;
        LOGGER.info("[worldbox] 像素精灵：树网格重建（高度图第 {} 版 / 城 {} 座）{} 棵 / {} ms；"
                        + "城禁区里砍掉 {} 棵（坑半径 {}~{} 格，约 {} 万格）；其中 {} 棵按高度图贴地会被地皮盖住（最多矮 {} 格），已按远景顶面抬平",
                stamp, cities.size(), quads, FarDebugStats.spriteBuildMillis,
                zoneTrees, String.format(Locale.ROOT, "%.1f", minZoneRadius(zones)),
                String.format(Locale.ROOT, "%.1f", maxZoneRadius(zones)),
                String.format(Locale.ROOT, "%.1f", zoneAreaBlocks(zones) / 10000.0),
                buriedTrees, buriedMax);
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
    private static List<CityZone> cityZones(List<SimSnapshot.CityInfo> cities,
                                            Vec3 cameraPos, float pixelsPerBlock) {
        List<CityZone> zones = new ArrayList<>(cities.size());
        float minScreenPx = minHouseScreenPx();
        for (SimSnapshot.CityInfo city : cities) {
            double dx = city.x() + 0.5 - cameraPos.x;
            double dz = city.z() + 0.5 - cameraPos.z;
            double dy = FarTerrainClient.renderedTopYAt(city.x(), city.z()) - cameraPos.y;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            // 跟 updateCities 里那次取档用同一口径（含同一份滞回记忆），不然禁区会和实际画的房子错档
            float houseBlocks = SpriteMath.minScreenBlocks(distance, pixelsPerBlock, minScreenPx,
                    SpriteMath.HOUSE_MIN_BLOCKS, HOUSE_BLOCKS_BY_CITY.getOrDefault(city.id(), 0.0f));
            double r = SpriteMath.treeExclusionRadius(city.territoryRadius(), houseBlocks);
            zones.add(new CityZone(city.x() + 0.5f, city.z() + 0.5f, r * r,
                    city.id(), city.territoryRadius(), houseBlocks));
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
     * 城：先按本帧相机算每座城的屏幕投影直径（带 ±10% 滞回），
     * 只有「某座城的画法翻面」或「城数据/高度图变了」才重建顶点。
     */
    private static void updateCities(SandboxHeightmap map, SimSnapshot snapshot, List<SimSnapshot.CityInfo> cities,
                                     Vec3 cameraPos, float pixelsPerBlock) {
        float lift = lift();
        float minScreenPx = minHouseScreenPx();

        // 1) 逐城算 LOD + 房子的屏幕兜底宽度（滞回记忆就地更新）
        // 距离要用真正的三维距离（含相机高度）：俯瞰时机位在几百格高空，只按水平距离算会把城算得比实际
        // 大好几倍，永远落在「散房」那侧。
        Set<Integer> seen = new HashSet<>();
        StringBuilder lodNote = Boolean.getBoolean(PROP_LOG) ? new StringBuilder() : null;
        for (SimSnapshot.CityInfo city : cities) {
            double dx = city.x() + 0.5 - cameraPos.x;
            double dz = city.z() + 0.5 - cameraPos.z;
            double dy = FarTerrainClient.renderedTopYAt(city.x(), city.z()) - cameraPos.y;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double diameterPx = SpriteMath.projectedDiameterPx(
                    Math.max(1, city.territoryRadius()) * 2.0, distance, pixelsPerBlock);
            CityLod lod = SpriteMath.cityLod(diameterPx, LOD_BY_CITY.get(city.id()));
            // 每栋房子的世界宽度按距离抬到「屏幕上至少 minScreenPx」：原版远景没有城图标，城拉远就是
            // 房子变小；不兜底的话 800 格外每栋房子只有 1~3 px，整座城什么都看不见。
            float floorBlocks = SpriteMath.minScreenBlocks(distance, pixelsPerBlock, minScreenPx,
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
                        lod == CityLod.PILE ? "小房子堆" : "散房", floorBlocks,
                        SpriteMath.projectedDiameterPx(floorBlocks, distance, pixelsPerBlock), extra));
            }
            LOD_BY_CITY.put(city.id(), lod);
            seen.add(city.id());
        }
        LOD_BY_CITY.keySet().retainAll(seen);
        HOUSE_BLOCKS_BY_CITY.keySet().retainAll(seen);

        // 2) 这一套城 + 各自画法 + 高度图版本 → 一个 long；没变就不重建
        long stamp = SpriteMath.mix64(FarTerrainClient.heightmapStamp() * 31L + cities.size());
        for (SimSnapshot.CityInfo city : cities) {
            CityLod lod = LOD_BY_CITY.get(city.id());
            stamp = SpriteMath.mix64(stamp
                    ^ (city.id() * 0x9E3779B97F4A7C15L)
                    ^ (city.x() * 131L + city.z())
                    ^ (city.tier() * 8191L + city.population())
                    ^ (city.territoryRadius() * 4099L + (lod == null ? 0 : lod.ordinal() + 1))
                    // 房子的屏幕兜底档位也进 stamp：只有跨档才重建，不吸附的话这里每帧都是新值，
                    // 顶点就得每帧重建（G58）。
                    + Float.floatToIntBits(HOUSE_BLOCKS_BY_CITY.getOrDefault(city.id(), 0.0f)));
        }
        if (stamp == cityStamp) {
            return;
        }
        cityStamp = stamp;

        // 3) 重建：远城画「一坨小房子」（3–5 栋挤在城心），近城照旧撒房子
        Builder houses = new Builder();
        int pileCities = 0;
        int pileHouses = 0;
        int pileQuads = 0;
        for (SimSnapshot.CityInfo city : cities) {
            CityLod lod = LOD_BY_CITY.get(city.id());
            if (lod == null) {
                continue;
            }
            float cx = city.x() + 0.5f;
            float cz = city.z() + 0.5f;
            int groundY = FarTerrainClient.renderedTopYAt(city.x(), city.z());
            if (groundY < 0) {
                continue;
            }
            float floorBlocks = HOUSE_BLOCKS_BY_CITY.getOrDefault(city.id(), (float) SpriteMath.HOUSE_MIN_BLOCKS);
            // 小房子堆的落点已经是世界坐标（半径和间距都按当前房子宽度算好了，见 SpriteMath#pileHouses），
            // 散房仍是「疆域内的相对落点」，两者都不再额外缩放。
            List<HousePlacement> placements = lod == CityLod.PILE
                    ? SpriteMath.pileHouses(city.id(), city.territoryRadius(), floorBlocks)
                    : SpriteMath.scatterHouses(city.id(), city.tier(), city.population(), city.territoryRadius());
            int before = houses.quads;
            for (HousePlacement house : placements) {
                float wx = cx + house.dx();
                float wz = cz + house.dz();
                int houseGroundY = FarTerrainClient.renderedTopYAt(Mth.floor(wx), Mth.floor(wz));
                if (houseGroundY < 0) {
                    houseGroundY = groundY;
                }
                // 屏幕兜底：自己那档（4–8 格）和整城房子的下限取大者，远看就是一排能认出来的房子。
                float blocks = Math.max(house.blocks(), floorBlocks);
                houses.centered(wx, houseGroundY + lift, wz, blocks, house.quarterTurns());
            }
            if (lod == CityLod.PILE) {
                pileCities++;
                pileHouses += placements.size();
                pileQuads += houses.quads - before;
            }
        }
        int houseQuads = houses.quads - pileQuads;
        HOUSES.upload(houses);
        lastPileQuads = pileQuads;
        lastPileCities = pileCities;
        lastHouseQuads = houseQuads;
        FarDebugStats.spriteRebuilds++;
        LOGGER.info("[worldbox] 像素精灵：城网格重建 {} 座城（小房子堆 {} 座 / {} 栋 / {} 个四边形；散房 {} 座 / {} 个四边形）{}",
                cities.size(), pileCities, pileHouses,
                pileQuads, LOD_BY_CITY.size() - pileCities, houseQuads,
                lodNote == null || lodNote.isEmpty() ? "" : "｜" + lodNote);
    }

    // ------------------------------------------------------------ 绘制

    private static void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
                             Vec3 cameraPos, float fx, float fz, float pixelsPerBlock, float nearCull) {
        float probe = probe();
        boolean noDepth = Boolean.getBoolean(PROP_NO_DEPTH);
        float minPixels = probe >= 1.5f ? 0.0f : minPixels();
        float radius = probe >= 1.5f ? -1.0f : nearCull;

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
            shader.safeGetUniform("CameraPos").set((float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);
            shader.safeGetUniform("YawCos").set(-fz);
            shader.safeGetUniform("YawSin").set(fx);
            shader.safeGetUniform("PixelsPerBlock").set(pixelsPerBlock);
            shader.safeGetUniform("MinPixels").set(minPixels);
            shader.safeGetUniform("NearCullRadius").set(radius);
            shader.safeGetUniform("DebugMode").set(probe);

            TREES.draw(modelView, projection, shader);
            HOUSES.draw(modelView, projection, shader);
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
            if (quadCount == 0) {
                quads = 0;
                return;
            }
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
            quads = quadCount;
        }

        String textureIdString() {
            return textureId + "（" + (texture == null ? "未取" : "id " + texture.getId()) + "）";
        }

        void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
            if (buffer == null || quads == 0) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (texture == null) {
                texture = minecraft.getTextureManager().getTexture(textureId);
            }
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
     * <p>两种摆法：</p>
     * <ul>
     *   <li>{@link #centered}：图心对准锚点（散房、树）；</li>
     *   <li>{@link #icon}：底边中点对准锚点、并向图内「远」的一侧铺开（城图标，工单 §4.2）。</li>
     * </ul>
     * <p>四边形的四个角顺序固定 TL / BL / BR / TR，{@code quarterTurns} 只轮换 UV，
     * 于是「随机转 90°」不需要重算任何坐标。</p>
     */
    private static final class Builder {
        private float[] data = new float[SpriteFormat.FLOATS * 4 * 64];
        private int[] indices = new int[6 * 64];
        private int vertices;
        private int quads;

        void centered(float x, float y, float z, float blocks, int quarterTurns) {
            float half = blocks * 0.5f;
            quad(x, y, z, blocks, half, -half, half, quarterTurns);
        }

        void icon(float x, float y, float z, float blocks, int quarterTurns) {
            quad(x, y, z, blocks, blocks * 0.5f, 0.0f, blocks, quarterTurns);
        }

        private void quad(float x, float y, float z, float blocks,
                          float rightHalf, float awayMin, float awayMax, int quarterTurns) {
            ensure(1);
            int base = vertices;
            int turn = quarterTurns & 3;
            // TL / BL / BR / TR
            vertex(base, rightHalf, awayMin, awayMax, x, y, z, blocks, turn, 0);
            vertex(base + 1, rightHalf, awayMin, awayMax, x, y, z, blocks, turn, 1);
            vertex(base + 2, rightHalf, awayMin, awayMax, x, y, z, blocks, turn, 2);
            vertex(base + 3, rightHalf, awayMin, awayMax, x, y, z, blocks, turn, 3);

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
                            float x, float y, float z, float blocks, int turn, int corner) {
            // corner 0=图左上 1=左下 2=右下 3=右上；图片「上」= 图内远
            float right = (corner == 0 || corner == 1) ? -rightHalf : rightHalf;
            float away = (corner == 0 || corner == 3) ? awayMax : awayMin;
            int uvIndex = (corner + turn) & 3;
            float u = (uvIndex == 0 || uvIndex == 1) ? 0.0f : 1.0f;
            float v = (uvIndex == 0 || uvIndex == 3) ? 0.0f : 1.0f;

            int offset = index * SpriteFormat.FLOATS;
            data[offset] = right;
            data[offset + 1] = away;
            data[offset + 2] = 0.0f;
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
}
