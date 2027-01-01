package com.yumo233.worldbox.client.chat;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.advisor.CivicTarget;
import com.yumo233.worldbox.advisor.TargetLocator;
import com.yumo233.worldbox.advisor.WhoAt;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.AreaSelectPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import org.slf4j.Logger;

/**
 * 把沙盘此刻的世界读数交给 yumoai（Item 191）。
 *
 * <p>这就是 Item 121「拍照附带的世界信息」的接续：信息集没变（天数 / 速度 / 视角 /
 * 光标世界点 / 光标命中 / 当前选中 / 我的政体），但出口从「拼一段字符串塞进照片」换成了
 * yumoai 1.1.9 的 {@link ContextSource} —— 每一轮请求（普通提问、拍照）都各自现读一次，
 * 不再只有拍照那一轮有上下文。顺带把「快门按下的取景坐标」也交给
 * {@link #aimForPhoto()}，由 yumoai 自己写进拍照轮的系统提示词。</p>
 *
 * <p>两条线程要分清楚：</p>
 * <ul>
 *   <li>{@link #textFor} 跑在<b>后台请求线程</b>：只读 {@link #captured} 这个 volatile
 *       快照，绝不碰 {@code Minecraft} / 场景图 / {@code setScreen}。</li>
 *   <li>{@link #aimForPhoto} 与 {@link #onClientTick} 跑在<b>客户端主线程</b>：快照与取景
 *       坐标都在这里抓。</li>
 * </ul>
 *
 * <p>为什么快照每 tick 刷一次而不是请求时现抓：请求线程碰不了客户端状态；而每 tick 一次的
 * 代价只是一次 1500 步的屏幕射线（每步读一次高度图）+ 一次城/军队投影，跟 HUD 自己每帧
 * 干的活同量级。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class WorldInfoSource implements ContextSource {

    /** 注册 id：{@code YumoAi.registerContextSource} 用的键，登出时按它注销（定义在 {@link WorldInfoText}）。 */
    public static final String ID = WorldInfoText.SOURCE_ID;

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 全局唯一实例：重复注册同一个 id 时 yumoai 会用后来者覆盖，单例省得出现两份状态。 */
    private static final WorldInfoSource INSTANCE = new WorldInfoSource();

    /** 最近一 tick 抓到的世界读数；不在沙盘 / 没快照时为 {@code null}（= 本轮不贡献）。 */
    private static volatile WorldInfo captured;

    /** 最近一次拍照的取景坐标；照片不进聊天历史，普通轮追问答「我在看哪」全靠它。 */
    private static volatile PhotoAim lastAim;

    /** 玩家最近圈的一片地 {x0,z0,x1,z1}，归一后的世界格；没圈是 null。 */
    private static volatile int[] lastArea;

    private WorldInfoSource() {}

    /** 客户端初始化时调一次（幂等，重复调只是再覆盖一遍同一个 id）。 */
    public static void install() {
        YumoAi.registerContextSource(INSTANCE);
        LOGGER.info("[worldbox] 世界信息上下文来源已注册（id={}）", ID);
    }

    /** 断开 / 登出时把来源摘掉，免得下一个世界还挂着上一个世界的读数。 */
    public static void uninstall() {
        YumoAi.unregisterContextSource(ID);
        CivicTarget.clearWorld();
        captured = null;
        lastAim = null;
        lastArea = null;
    }

    // ------------------------------------------------------------------ ContextSource

    @Override
    public String id() {
        return ID;
    }

    /**
     * 本轮的世界信息小节。普通轮与拍照轮各一套文案，见 {@link WorldInfo#text(ChatTurn)}。
     *
     * @return 拿不到快照（不在沙盘、还没收到第一帧 sim 数据）时返回 {@code null}，本轮不贡献
     */
    @Override
    public String textFor(ChatTurn turn) {
        String base = WorldInfoText.textFor(captured, turn);
        String line = areaContextLine();
        if (line.isEmpty()) {
            return base;
        }
        return base == null ? line : base + "\n" + line;
    }


    /**
     * 按下快门那一刻的取景坐标。
     *
     * @return 探测失败 / 不在沙盘返回 {@code null}（yumoai 当「这个来源没给坐标」处理）
     */
    @Override
    public PhotoAim aimForPhoto() {
        PhotoAim aim;
        try {
            aim = probeAim(Minecraft.getInstance());
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 取景坐标探测失败，这一张不带坐标：{}", e.toString());
            return null;
        }
        if (aim == null) {
            return null;
        }
        // 没打到地面也照实记下来：下一轮问「我在看哪」时如实说「没打到地面」，比编个坐标强。
        lastAim = aim;
        return aim;
    }

    /** 最近一次拍照记下的取景坐标（没拍过是 {@code null}）；一句话下令拿它当「玩家拍的那张」。 */
    public static PhotoAim lastAim() {
        return lastAim;
    }

    /** 玩家最近圈定的区域 {x0,z0,x1,z1}（归一）；没圈过返回 null。 */
    public static int[] area() {
        int[] a = lastArea;
        return a == null ? null : a.clone();
    }

    public static void setArea(int x0, int z0, int x1, int z1) {
        int[] area = com.yumo233.worldbox.client.setup.ScreenArea.normalize(x0, z0, x1, z1);
        lastArea = area;
        CivicTarget.recordBox(area[0], area[1], area[2], area[3]);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new AreaSelectPayload(area[0], area[1], area[2], area[3]));
        }
    }

    public static void clearArea() {
        CivicTarget.clearBox();
        lastArea = null;
    }

    /** 圈地上下文行（给提示词与 {@code /worldbox area info} 共用）；没圈过返回空串。 */
    public static String areaContextLine() {
        int[] area = lastArea;
        if (area == null) {
            return "";
        }
        return "玩家刚圈了一片地：(" + area[0] + "," + area[1] + ") 到 (" + area[2] + "," + area[3]
                + ")（共 " + (area[2] - area[0] + 1) + "×" + (area[3] - area[1] + 1)
                + " 格）。说「把这片地发展起来」就按这片地办，不用再问在哪。";
    }

    // ------------------------------------------------------------------ 客户端主线程

    /** 每 tick 刷新一次世界读数。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        captured = capture(Minecraft.getInstance());
    }

    /**
     * 换世界（退出存档 / 换服务器）后重新挂上来源。
     *
     * <p>为什么登出要摘、进来又要挂：来源是全局注册的，不摘的话单人存档 A 登出后进存档 B，
     * 第一次请求可能读到 A 的读数（快照虽然每 tick 会刷，但请求可能赶在 tick 之前）。</p>
     */
    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        CivicTarget.clearWorld();
        captured = null;
        lastAim = null;
        lastArea = null;
        install();
    }

    /** 断开连接：摘掉来源并清空读数。 */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        uninstall();
    }

    // ------------------------------------------------------------------ 抓读数

    /**
     * 抓一份世界读数。
     *
     * @return 不在沙盘或还没收到快照时返回 {@code null}
     */
    static WorldInfo capture(Minecraft minecraft) {
        if (minecraft == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return null;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return null;
        }
        WorldView view = currentView();
        ScreenProjector.Candidate candidate = cursorCandidate(minecraft, snapshot);
        PhotoAim point = probePoint(minecraft, snapshot, view, candidate, false);
        return new WorldInfo(snapshot.day(), snapshot.speed(), view,
                point.hasPoint(), point.x(), point.y(), point.z(), point.blockCoordinates(),
                describeCandidate(snapshot, candidate),
                describeSelection(snapshot),
                describeSelf(snapshot),
                lastAim,
                whoAtText(snapshot, point),
                whoAtText(snapshot, lastAim));
    }

    /**
     * 坐标是谁的（城 / 无主格 / 水面 / 山）。在主线程算好字符串塞进快照，
     * 请求线程只读 {@link #captured}，不碰客户端状态。
     */
    static String whoAtText(SimSnapshot snapshot, PhotoAim aim) {
        if (snapshot == null || aim == null || !aim.hasPoint()) {
            return "";
        }
        return WhoAt.whoAt(snapshot, aim.x(), aim.z(),
                FarTerrainClient::surfaceYAt, FarTerrainClient.seaLevel()).text();
    }

    /**
     * 「当前选中 / 光标」这一路的定位目标（Item 373 定位三路的第二路）。
     * 先在玩家点选里找，没有就退到光标指着的城 / 军（{@code ScreenProjector.pick}）。
     * 必须在客户端主线程调用；编排层需要选中目标时从这里取。
     */
    public static TargetLocator.Target currentTarget(Minecraft minecraft) {
        if (minecraft == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return TargetLocator.Target.none();
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return TargetLocator.Target.none();
        }
        return TargetLocator.current(snapshot, SimClientState.selectedKind(), SimClientState.selectedId(),
                cursorCandidate(minecraft, snapshot));
    }

    /**
     * 快门那一刻的取景坐标：跟光标世界点同一套取点规则（近景真方块 &gt; 沙盘平面 &gt;
     * 光标指着的城/军队 &gt; 没打到），只是候选现算一遍。
     */
    static PhotoAim probeAim(Minecraft minecraft) {
        if (minecraft == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return null;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return null;
        }
        return probePoint(minecraft, snapshot, currentView(), cursorCandidate(minecraft, snapshot), true);
    }

    /**
     * 世界点三态（真方块 / 沙盘平面格 / 光标指着的城或军队 / 没打到）。
     *
     * @param candidate 光标命中的城/军队，可以是 {@code null}
     */
    private static PhotoAim probePoint(Minecraft minecraft, SimSnapshot snapshot, WorldView view,
                                       ScreenProjector.Candidate candidate, boolean shutter) {
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        double[] mouse = guiMouse(minecraft);
        int[] flat = ScreenRay.pick(camera, mouse[0], mouse[1], FarTerrainClient::surfaceYAt);
        int[] entityXZ = flat == null ? entityXZ(snapshot, candidate) : null;
        PhotoAim block = blockUnderCursor(minecraft, view);
        PhotoAim aim = WorldInfo.pickAim(view, block, flat, entityXZ, FarTerrainClient::surfaceYAt);
        if (shutter && (block != null || flat != null)) CivicTarget.recordPhoto(aim);
        return aim;
    }

    /** 近景 3D 时准星打到的真方块；俯瞰段一律不给（正交画面底下没有「准星方块」这回事）。 */
    private static PhotoAim blockUnderCursor(Minecraft minecraft, WorldView view) {
        if (view != WorldView.NEAR) {
            return null;
        }
        if (minecraft.hitResult instanceof BlockHitResult blockHit
                && blockHit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = blockHit.getBlockPos();
            return PhotoAim.block(pos.getX(), pos.getY(), pos.getZ());
        }
        return null;
    }

    /** 光标 40 像素内指着的那座城 / 那支军队。 */
    private static ScreenProjector.Candidate cursorCandidate(Minecraft minecraft, SimSnapshot snapshot) {
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        double[] mouse = guiMouse(minecraft);
        return ScreenProjector.pick(SandboxInputHandler.pickCandidates(snapshot, camera),
                mouse[0], mouse[1], SandboxInputHandler.PICK_RADIUS_PIXELS);
    }

    private static WorldView currentView() {
        ViewState state = ViewState.get();
        boolean overview = state.phase() == ViewState.Phase.OVERVIEW;
        boolean orthoLocked = !ProjectionMorph.isOrthoDisabled() && state.orthoWeight() >= 1.0f;
        return WorldView.of(overview, state.transitioning(), orthoLocked);
    }

    /** 光标位置换算到 GUI 坐标（窗口像素 → GUI 缩放后的坐标）。 */
    private static double[] guiMouse(Minecraft minecraft) {
        double guiWidth = minecraft.getWindow().getGuiScaledWidth();
        double guiHeight = minecraft.getWindow().getGuiScaledHeight();
        return new double[]{
                minecraft.mouseHandler.xpos() * guiWidth / Math.max(1, minecraft.getWindow().getScreenWidth()),
                minecraft.mouseHandler.ypos() * guiHeight / Math.max(1, minecraft.getWindow().getScreenHeight())
        };
    }

    /** 城/军队在沙盘平面上的格子（军队取它当前所在位置，不是驻地）。 */
    private static int[] entityXZ(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
        if (candidate == null) {
            return null;
        }
        if (candidate.kind() == SimSnapshot.SELECT_CITY) {
            CityInfo city = snapshot.city(candidate.id());
            return city == null ? null : new int[]{city.x(), city.z()};
        }
        if (candidate.kind() == SimSnapshot.SELECT_ARMY) {
            ArmyInfo army = snapshot.army(candidate.id());
            if (army == null) {
                return null;
            }
            return new int[]{(int) Math.floor(SimClientState.armyX(army.id())),
                    (int) Math.floor(SimClientState.armyZ(army.id()))};
        }
        return null;
    }

    // ------------------------------------------------------------------ 人话描述

    static String describeCandidate(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
        return candidate == null
                ? WorldInfo.NONE
                : WorldInfoText.describe(snapshot, candidate.kind(), candidate.id());
    }

    static String describeSelection(SimSnapshot snapshot) {
        return WorldInfoText.describe(snapshot, SimClientState.selectedKind(), SimClientState.selectedId());
    }

    static String describeSelf(SimSnapshot snapshot) {
        return WorldInfoText.describeSelf(snapshot, AdvisorClient.selfPolityId());
    }
}
