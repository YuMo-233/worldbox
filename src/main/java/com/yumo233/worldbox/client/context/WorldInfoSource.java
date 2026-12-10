package com.yumo233.worldbox.client.context;

import java.util.List;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.ContextSource;
import com.yumo233.yumoai.PhotoAim;
import com.yumo233.yumoai.YumoAi;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * 世界信息源：把沙盘「玩家现在看着什么」喂给 yumoai，并替它算照片拍到的是哪儿。
 *
 * <p>item 191 之前这套东西在 {@code client/photo/} 里自己做拍照与标点；现在拍照由 yumoai
 * 自带（{@code #ya-photo} → 取景框 → 左键），世界盒子只注册一个 {@link ContextSource}：
 * 普通对话轮报「光标世界点 / 视角 / 光标命中 / 当前选中 / 我的政体」，拍照轮把「光标世界点」
 * 换成快门那一刻的「取景坐标」，拍照那一刻再由 {@link #aimForPhoto()} 给出平面格或方块坐标。</p>
 *
 * <h2>和参谋局势文本的分工（别重复拼两遍）</h2>
 * <p>{@link com.yumo233.worldbox.advisor.AdvisorContext} 那份「第 N 天，速度 xN，阶段 …／世界：…／
 * 我是…」是参谋的局势底稿，天数、速度、各国态势都在那儿，且有金测锁死。本来源<b>不写天数和速度</b>，
 * 只补它没有的东西：光标世界点、取景坐标、镜头视角、光标命中、当前选中、我的政体。两份文本在同一轮里
 * 都进系统提示词，各管一段，没有一行是重复的（{@code WorldInfoTextTest} 有一条断言盯着这个）。</p>
 *
 * <h2>纯逻辑在哪</h2>
 * <p>「这一轮写哪几行」「快门坐标怎么挑」在 {@link WorldInfoText}——那里一条 {@code net.minecraft}
 * 都不引用，JUnit 直接钉；本类只剩客户端胶水（相机、鼠标、准星、tick 缓存、注册与撤销）。</p>
 *
 * <h2>线程</h2>
 * <p>{@link #textFor(ChatTurn)} 跑在请求线程，而 {@link ViewState} 的字段不是 volatile、屏幕射线还得摸
 * Minecraft 的相机与鼠标，所以在客户端 tick 里把「视角 / 光标世界点 / 光标命中」缓存在 volatile 字段，
 * 请求线程只读缓存 + {@link SimClientState} 那些 volatile 快照。缓存只在相机、鼠标或视角变了才重算
 * （射线要沿屏幕走最多 1500 步，每 tick 都算没必要）。{@link #aimForPhoto()} 反过来，是 yumoai 按快门时
 * 在客户端线程调的。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class WorldInfoSource implements ContextSource {

    /** 注册 id：带模组前缀，yumoai 建议的写法。 */
    public static final String ID = "worldbox.world";

    private static final Logger LOGGER = LogUtils.getLogger();

    static final WorldInfoSource INSTANCE = new WorldInfoSource();

    /** 当前在不在沙盘维度（tick 里刷，请求线程读）。 */
    private static volatile boolean inSandbox = false;

    /** 当前视角段（tick 里刷：{@link ViewState} 的字段不是 volatile，请求线程不能直接读）。 */
    private static volatile CameraView view = CameraView.SANDBOX;

    /** 光标当前指着哪儿（tick 里刷，请求线程读；普通对话轮用）。 */
    private static volatile PhotoAim cursorAim = PhotoAim.none();

    /** 光标当前落在哪座城/哪支军队上（tick 里刷，请求线程读）。 */
    private static volatile String cursorHit = "无";

    /** 拍这一张时光标落在什么上面（{@link #aimForPhoto()} 写，请求线程读）。 */
    private static volatile String photoHit = "无";

    /** 注册状态只在客户端线程改。 */
    private static boolean registered = false;

    /** 缓存失效判断：相机、鼠标或视角变了才重算光标（只在客户端线程读写）。 */
    private static ScreenProjector.Camera lastCamera;
    private static double lastMouseX = Double.NaN;
    private static double lastMouseY = Double.NaN;
    private static CameraView lastView;

    private WorldInfoSource() {
    }

    // ================================================================ 生命周期

    /** 客户端初始化时调一次：挂 tick 监听 + 注册本来源。 */
    public static void install() {
        NeoForge.EVENT_BUS.register(WorldInfoSource.class);
        registerSource();
    }

    private static void registerSource() {
        YumoAi.registerContextSource(INSTANCE);
        registered = true;
        LOGGER.info("[worldbox] 世界信息源已注册：id={}", ID);
    }

    private static void unregisterSource() {
        YumoAi.unregisterContextSource(ID);
        registered = false;
        LOGGER.info("[worldbox] 世界信息源已撤销：id={}", ID);
    }

    /**
     * 每 tick：刷缓存 / 进出世界时挂上或撤下来源。
     *
     * <p>退世界（{@code level == null}）就撤销：主菜单里没有沙盘可看，留着只会把上一局的数据
     * 带进新对话。重进世界再注册回去，不用重启客户端。</p>
     */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            if (registered) {
                unregisterSource();
            }
            inSandbox = false;
            view = CameraView.SANDBOX;
            photoHit = "无";
            cursorAim = PhotoAim.none();
            cursorHit = "无";
            lastCamera = null;
            lastMouseX = Double.NaN;
            lastMouseY = Double.NaN;
            return;
        }
        if (!registered) {
            registerSource();
        }
        inSandbox = SandboxDimension.isSandbox(minecraft.level);
        view = currentView();
        if (inSandbox) {
            refreshCursor(minecraft);
        }
    }

    /** 刷新「光标世界点 / 光标命中」缓存；相机、鼠标、视角都没动就沿用上一份。 */
    private static void refreshCursor(Minecraft minecraft) {
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        if (camera == null) {
            cursorAim = PhotoAim.none();
            cursorHit = "无";
            return;
        }
        double[] mouse = guiMouse(minecraft);
        if (camera.equals(lastCamera) && mouse[0] == lastMouseX && mouse[1] == lastMouseY
                && view == lastView) {
            return;
        }
        lastCamera = camera;
        lastMouseX = mouse[0];
        lastMouseY = mouse[1];
        lastView = view;
        cursorAim = pointUnderCursor(minecraft, camera, mouse, view);
        SimSnapshot snapshot = SimClientState.snapshot();
        cursorHit = WorldInfoText.describeCandidate(snapshot, candidateAt(snapshot, camera, mouse));
    }

    // ================================================================ ContextSource

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String textFor(ChatTurn turn) {
        if (!inSandbox) {
            return null;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return null;
        }
        ChatTurn t = turn == null ? ChatTurn.chat("") : turn;
        boolean photo = t.isPhoto();
        return WorldInfoText.text(photo, view, t.aim(), cursorAim, photo ? photoHit : cursorHit,
                WorldInfoText.describeSelection(snapshot, SimClientState.selectedKind(),
                        SimClientState.selectedId()),
                WorldInfoText.describeSelf(snapshot, AdvisorClient.selfPolityId()));
    }

    /**
     * 拍照那一刻的取景坐标：沙盘/正交走屏幕射线打到地面，近景段拿准星对着的方块。
     *
     * <p>返回 {@code null} 表示「本来源不参与」——不在沙盘、没有相机，让 yumoai 走它自己的
     * 准星兜底（那正是它拍像素时的行为）。打到天上/地图外返回 {@link PhotoAim#none()}，
     * 那是明确的「没打到地面」，别让 yumoai 再问一遍准星。</p>
     */
    @Override
    public PhotoAim aimForPhoto() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return null;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        if (camera == null) {
            return null;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        double[] mouse = guiMouse(minecraft);
        CameraView shotView = currentView();
        // 光标落在哪座城/哪支军队上：只用来写「光标命中」，不参与坐标兜底（坐标只认射线与方块）
        photoHit = WorldInfoText.describeCandidate(snapshot, candidateAt(snapshot, camera, mouse));
        PhotoAim aim = pointUnderCursor(minecraft, camera, mouse, shotView);
        LOGGER.info("[worldbox] 世界信息源取景：{}，命中：{}", aim.text(), photoHit);
        return aim;
    }

    // ================================================================ 取点

    /**
     * 鼠标（或近景段的准星）指着哪个世界点。
     *
     * <p>近景段先认准星方块；沙盘/正交段走屏幕射线打到远地形。挑坐标那条规则在
     * {@link WorldInfoText#aim}（纯逻辑，单测直接钉）。</p>
     */
    private static PhotoAim pointUnderCursor(Minecraft minecraft, ScreenProjector.Camera camera,
            double[] mouse, CameraView atView) {
        int[] block = atView == CameraView.NEAR ? blockUnderCrosshair(minecraft) : null;
        int[] flat = block == null
                ? ScreenRay.pick(camera, mouse[0], mouse[1], FarTerrainClient::surfaceYAt)
                : null;
        int surfaceY = flat == null ? 0 : Math.max(0, FarTerrainClient.surfaceYAt(flat[0], flat[1]));
        return WorldInfoText.aim(atView, block, flat, surfaceY);
    }

    /** 光标底下的城或军队，没有就是 {@code null}。 */
    private static ScreenProjector.Candidate candidateAt(SimSnapshot snapshot, ScreenProjector.Camera camera,
            double[] mouse) {
        if (snapshot == null) {
            return null;
        }
        List<ScreenProjector.Candidate> candidates = SandboxInputHandler.pickCandidates(snapshot, camera);
        return ScreenProjector.pick(candidates, mouse[0], mouse[1], SandboxInputHandler.PICK_RADIUS_PIXELS);
    }

    /** 当前视角段。只在客户端线程调（读 {@link ViewState} 的非 volatile 字段）。 */
    public static CameraView currentView() {
        ViewState state = ViewState.get();
        boolean overview = state.phase() == ViewState.Phase.OVERVIEW;
        boolean orthoLocked = !ProjectionMorph.isOrthoDisabled() && state.orthoWeight() >= 1.0F;
        return CameraView.of(overview, state.transitioning(), orthoLocked);
    }

    /** 近景段准星正对着的方块坐标，没有返回 {@code null}。 */
    private static int[] blockUnderCrosshair(Minecraft minecraft) {
        HitResult hit = minecraft.hitResult;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || !(hit instanceof BlockHitResult blockHit)) {
            return null;
        }
        BlockPos pos = blockHit.getBlockPos();
        return new int[] {pos.getX(), pos.getY(), pos.getZ()};
    }

    /** GUI 缩放坐标下的鼠标位置（屏幕射线按 GUI 坐标算）。 */
    private static double[] guiMouse(Minecraft minecraft) {
        double width = Math.max(1, minecraft.getWindow().getScreenWidth());
        double height = Math.max(1, minecraft.getWindow().getScreenHeight());
        double guiWidth = minecraft.getWindow().getGuiScaledWidth();
        double guiHeight = minecraft.getWindow().getGuiScaledHeight();
        return new double[] {
                minecraft.mouseHandler.xpos() * guiWidth / width,
                minecraft.mouseHandler.ypos() * guiHeight / height};
    }
}
