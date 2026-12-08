package com.yumo233.worldbox.client.photo;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.ChatCallbacks;
import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.ui.YumoAiUi;
import com.yumo233.yumoai.core.YumoAiClient;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * 拍照模式 / 标点模式的客户端接线（工单 item 121）。
 *
 * <p>聊天面板是 yumoai 自带的 AUI 页面（worldbox 没有自己的聊天页），所以两个按钮在聊天屏
 * 打开后<b>注入</b>到 {@code .ya-input-row} 里，和「发送」同排；页面每次重建都靠
 * {@code getElementById} 判重后重注入，元素引用不缓存。</p>
 *
 * <p>事件分工：</p>
 * <ul>
 *   <li>{@link ClientTickEvent.Post}：应用「按钮点击 → 下一 tick 关聊天框并进模式」，顺手注入按钮；</li>
 *   <li>{@link InputEvent.MouseButton.Pre}（{@code HIGHEST}）：模式里吃掉左右键，左键拍/落点，
 *       右键退出并回聊天框；</li>
 *   <li>{@link RenderFrameEvent.Post}：真正截图（此时这一帧已经画完，且取景框被
 *       {@link #hidingOverlay()} 藏掉），再 {@code YumoAi.sendPhoto}；</li>
 *   <li>{@link #consumeContext()}：把上一个标点塞进下一轮参谋上下文，然后清掉。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PhotoPinClient {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 注入到聊天输入行的按钮 id（页面重建后靠这个判重）。 */
    public static final String PIN_BUTTON_ID = "wb-pin-button";
    public static final String PHOTO_BUTTON_ID = "wb-photo-button";

    private static final PhotoModeMachine MODES = new PhotoModeMachine();

    /** 点按钮后要进的模式；下一个客户端 tick 应用（不在 AUI 事件分发里关屏）。 */
    private static volatile PhotoModeMachine.Mode pendingMode;

    /** 左键按下后等这一帧画完再截的图。 */
    private static PhotoShot pendingShot;

    /** 这一帧藏掉取景框/标点（截图要干净画面）。 */
    private static boolean hidingOverlay;

    /** 截图前 yumoai HUD 是不是开着，截完要还原。 */
    private static boolean hudWasVisible;

    /** 下一 tick 要不要把聊天屏重新打开（拍照回执 / 标点回聊天框）。 */
    private static volatile boolean reopenChat;

    /** 标点落好、退出标点模式后，把这句话填进聊天输入框。 */
    private static volatile String pinPrefill;

    /** 当前标点；下一轮发言消费后清掉。 */
    private static volatile PinTarget pin;

    private PhotoPinClient() {}

    // ------------------------------------------------------------------ 对外查询

    public static PhotoModeMachine.Mode mode() {
        return MODES.mode();
    }

    public static boolean hidingOverlay() {
        return hidingOverlay;
    }

    public static PinTarget pin() {
        return pin;
    }

    // ------------------------------------------------------------------ 命令取证口

    /**
     * 命令口进模式：和点「拍照」/「标点」按钮同一条路（置 pendingMode，下一 tick 生效）。
     *
     * <p>存在的理由：AUI 的鼠标分发读的是 GLFW 真光标（{@code glfwGetCursorPos}），合成事件
     * 到不了按钮上；无人值守的脚本只能走命令。</p>
     */
    public static void commandEnter(PhotoModeMachine.Mode target) {
        pendingMode = target;
    }

    /** 命令口拍照：GUI 坐标由命令给，后面与真实左键共用同一条采样/截图/发送路径。 */
    public static void commandShoot(double guiX, double guiY) {
        beginShotAt(Minecraft.getInstance(), new double[]{guiX, guiY});
    }

    /** 命令口标点：GUI 坐标由命令给。返回落点（没打中地面为 {@code null}）。 */
    public static PinTarget commandPin(double guiX, double guiY) {
        return placePinAt(Minecraft.getInstance(), new double[]{guiX, guiY});
    }

    /** 命令口退出：右键的同一条路（回聊天框，标点带点就预填坐标句）。 */
    public static void commandExit() {
        exitToChat();
    }

    /** 命令口清标点：验证「标记不会越积越多」用。 */
    public static void commandClearPin() {
        pin = null;
        pinPrefill = null;
    }

    /**
     * 下一轮参谋请求的上下文前缀：有标点就带上并清掉，没有就空串。
     *
     * <p>在 yumoai 的工作线程上调用，只读 volatile 字段，不碰渲染。</p>
     */
    public static String consumeContext() {
        PinTarget target = pin;
        if (target == null) {
            return "";
        }
        pin = null;
        return target.contextLine() + "\n";
    }

    // ------------------------------------------------------------------ tick

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            reset();
            return;
        }
        PhotoModeMachine.Mode target = pendingMode;
        if (target != null) {
            pendingMode = null;
            YumoAi.closeChatScreen();
            if (minecraft.screen != null) {
                minecraft.setScreen(null);
            }
            MODES.enter(target);
            SandboxInputHandler.reset();
            LOGGER.info("[worldbox] 进{}模式", target == PhotoModeMachine.Mode.PHOTO ? "拍照" : "标点");
        }
        // 玩家自己按 V 等键把别的界面叫出来时，退出模式，别让取景框和界面叠着
        if (MODES.active() && minecraft.screen != null) {
            MODES.exit();
        }
        if (reopenChat && minecraft.screen == null) {
            reopenChat = false;
            YumoAi.openChatScreen();
        }
        injectChatButtons(minecraft);
    }

    // ------------------------------------------------------------------ 输入

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!MODES.active() || minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (event.getAction() == InputConstants.PRESS) {
            PhotoModeMachine.Step step = MODES.button(event.getButton());
            if (step.capture()) {
                beginShot(minecraft);
            } else if (step.placePin()) {
                placePin(minecraft);
                return;
            } else if (step.exit()) {
                exitToChat();
                return;
            } else {
                return;
            }
        }
        // 按下与松开都吃掉，免得 SandboxInputHandler 或原版把左键当攻击、右键当使用
        event.setCanceled(true);
    }

    /** 左键：把光标所指世界点、选中、天数、速度、视角攒成一张待拍的照片。 */
    private static void beginShot(Minecraft minecraft) {
        beginShotAt(minecraft, guiMouse(minecraft));
    }

    /**
     * 同一个采样 + 待拍流程，但光标位置由调用方给（GUI 坐标）。
     *
     * <p>命令取证口用：合成鼠标事件进不了 GLFW，AUI 又只认真光标，脚本没法可靠点中；
     * 命令直接把「光标在哪」告诉这里，走的是和真实左键完全相同的后面那段路。</p>
     */
    private static void beginShotAt(Minecraft minecraft, double[] mouse) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        List<ScreenProjector.Candidate> candidates = SandboxInputHandler.pickCandidates(snapshot, camera);
        ScreenProjector.Candidate candidate = ScreenProjector.pick(candidates, mouse[0], mouse[1],
                SandboxInputHandler.PICK_RADIUS_PIXELS);
        pendingShot = buildShot(minecraft, snapshot, camera, mouse, candidate);
        hidingOverlay = true;
        hudWasVisible = YumoAi.isHudVisible();
        if (hudWasVisible) {
            YumoAi.setHudVisible(false);
        }
    }

    /** 左键：在世界里落一个临时标点（客户端状态 + 客户端渲染）。 */
    private static void placePin(Minecraft minecraft) {
        placePinAt(minecraft, guiMouse(minecraft));
    }

    /** 与 {@link #placePin} 同一条路，光标位置由调用方给（命令取证口用）。 */
    private static PinTarget placePinAt(Minecraft minecraft, double[] mouse) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return null;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        int[] point = ScreenRay.pick(camera, mouse[0], mouse[1], FarTerrainClient::surfaceYAt);
        if (point == null) {
            LOGGER.info("[worldbox] 标点没落到地面上（mouse={},{}）", mouse[0], mouse[1]);
            return null;
        }
        TerritoryClaim claim = TerritoryArtLayerAccess.claim(snapshot);
        pin = PinLocator.resolve(snapshot, claim, FarTerrainClient.seaLevel(),
                FarTerrainClient::surfaceYAt, point[0], point[1]);
        LOGGER.info("[worldbox] 标点 {}（owner={}, city={}）", pin.sentence(), pin.polityId(), pin.cityId());
        return pin;
    }

    /** 右键：退出模式并回聊天框；标点模式带点时把坐标句填进输入框。 */
    private static void exitToChat() {
        if (pin != null) {
            pinPrefill = pin.sentence();
        }
        reopenChat = true;
    }

    // ------------------------------------------------------------------ 截图与发送

    @SubscribeEvent
    public static void onRenderFramePost(RenderFrameEvent.Post event) {
        if (pendingShot == null) {
            return;
        }
        PhotoShot shot = pendingShot;
        pendingShot = null;
        PhotoCapture.Result result = new PhotoCapture(YumoAi::captureScreenshotPng)
                .shoot(YumoAiClient.photoGuardMessage() == null);
        hidingOverlay = false;
        if (hudWasVisible) {
            YumoAi.setHudVisible(true);
            hudWasVisible = false;
        }
        MODES.exit();
        reopenChat = true;
        if (!result.ok()) {
            LOGGER.info("[worldbox] 拍照失败：{}", result.problem());
            YumoAiUi.noteFailed(result.problem());
            return;
        }
        LOGGER.info("[worldbox] 拍照 {}，PNG {} 字节", shot.receipt(), result.png().length);
        YumoAi.sendPhoto(shot.receipt(), result.png(), shot.extraContext(), new ChatCallbacks() {});
    }

    private static PhotoShot buildShot(Minecraft minecraft, SimSnapshot snapshot,
                                       ScreenProjector.Camera camera, double[] mouse,
                                       ScreenProjector.Candidate candidate) {
        PhotoView view = currentView();
        boolean blockCoordinates = false;
        boolean hasPoint = false;
        int x = 0;
        int y = 0;
        int z = 0;

        if (view == PhotoView.NEAR && minecraft.hitResult != null
                && minecraft.hitResult.getType() == HitResult.Type.BLOCK
                && minecraft.hitResult instanceof BlockHitResult blockHit) {
            BlockPos pos = blockHit.getBlockPos();
            x = pos.getX();
            y = pos.getY();
            z = pos.getZ();
            blockCoordinates = true;
            hasPoint = true;
        } else {
            int[] point = ScreenRay.pick(camera, mouse[0], mouse[1], FarTerrainClient::surfaceYAt);
            if (point != null) {
                x = point[0];
                z = point[1];
                y = Math.max(0, FarTerrainClient.surfaceYAt(x, z));
                hasPoint = true;
            } else if (candidate != null) {
                int[] entity = entityXZ(snapshot, candidate);
                if (entity != null) {
                    x = entity[0];
                    z = entity[1];
                    int surface = FarTerrainClient.surfaceYAt(x, z);
                    y = Math.max(0, surface);
                    hasPoint = true;
                }
            }
        }

        String hit = describeCandidate(snapshot, candidate);
        String selected = describeSelection(snapshot);
        String polity = describeSelf(snapshot);
        return new PhotoShot(snapshot.day(), snapshot.speed(), view, x, y, z,
                hasPoint, blockCoordinates, selected, polity, hit);
    }

    private static PhotoView currentView() {
        ViewState state = ViewState.get();
        boolean overview = state.phase() == ViewState.Phase.OVERVIEW;
        boolean orthoLocked = !ProjectionMorph.isOrthoDisabled() && state.orthoWeight() >= 1.0f;
        return PhotoView.of(overview, state.transitioning(), orthoLocked);
    }

    private static int[] entityXZ(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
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

    private static String describeSelection(SimSnapshot snapshot) {
        return describe(snapshot, SimClientState.selectedKind(), SimClientState.selectedId());
    }

    private static String describeCandidate(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
        return candidate == null ? "无" : describe(snapshot, candidate.kind(), candidate.id());
    }

    private static String describe(SimSnapshot snapshot, int kind, int id) {
        if (kind == SimSnapshot.SELECT_CITY) {
            CityInfo city = snapshot.city(id);
            if (city == null) {
                return "无";
            }
            PolityInfo polity = snapshot.polity(city.polityId());
            return "城「" + city.name() + "」" + (polity == null ? "" : "（" + polity.name() + "）");
        }
        if (kind == SimSnapshot.SELECT_ARMY) {
            ArmyInfo army = snapshot.army(id);
            if (army == null) {
                return "无";
            }
            PolityInfo polity = snapshot.polity(army.polityId());
            return "军队#" + id + (polity == null ? "" : "（" + polity.name() + "）");
        }
        return "无";
    }

    private static String describeSelf(SimSnapshot snapshot) {
        int id = AdvisorClient.selfPolityId();
        if (id == 0) {
            return "无";
        }
        PolityInfo polity = snapshot.polity(id);
        return "#" + id + "「" + (polity == null ? "?" : polity.name()) + "」";
    }

    // ------------------------------------------------------------------ 聊天面板按钮

    private static void injectChatButtons(Minecraft minecraft) {
        if (!(minecraft.screen instanceof ApricityScreen screen)) {
            return;
        }
        Document document = screen.getLinkedDocument();
        if (document == null) {
            return;
        }
        Element send = document.getElementById("ya-send");
        if (send == null) {
            // 不是 yumoai 的聊天屏（其它 AUI 界面），不碰
            return;
        }
        if (document.getElementById(PHOTO_BUTTON_ID) != null) {
            prefillPin(document);
            return;
        }
        if (!(send.getParentNode() instanceof Element row)) {
            return;
        }
        addButton(document, row, PIN_BUTTON_ID, "标点", event -> {
            event.preventDefault();
            pendingMode = PhotoModeMachine.Mode.PIN;
        });
        addButton(document, row, PHOTO_BUTTON_ID, "拍照", event -> {
            event.preventDefault();
            pendingMode = PhotoModeMachine.Mode.PHOTO;
        });
        prefillPin(document);
        LOGGER.info("[worldbox] 聊天面板已注入「标点」「拍照」按钮");
    }

    /**
     * 造一个和「发送」同款的按钮，插到输入行末尾。
     *
     * <p>{@code appendChild} 会走 {@code Element.init} 把通用 Element 升级成注册的 Button 子类
     * 并返回新实例，监听必须挂在返回值上（挂在原实例只靠 init 拷监听，不保险）。</p>
     */
    private static void addButton(Document document, Element row, String id, String label,
                                  java.util.function.Consumer<com.sighs.apricityui.event.Event> click) {
        Element button = document.createElement("button");
        button.setAttribute("id", id);
        button.setAttribute("class", "button");
        button.setAttribute("type", "button");
        // 输入行是 flex：按钮不许被压扁，输入框自己让位。
        // width:auto 必须写：AUI 里不写宽度的 button 会被撑成整行宽，一个按钮就吃掉整条输入行。
        button.setAttribute("style", "width:auto;flex:0 0 auto;min-width:0;");
        button.setTextContent(label);
        Element inserted = row.appendChild(button);
        if (inserted != null) {
            inserted.addEventListener("click", click);
        }
    }

    /** 标点退出后第一次打开聊天屏：输入框空着就把坐标句填进去。 */
    private static void prefillPin(Document document) {
        String text = pinPrefill;
        if (text == null) {
            return;
        }
        Element input = document.getElementById("ya-input");
        if (input == null) {
            return;
        }
        String current = input.getValue();
        if (current == null || current.isBlank()) {
            input.setValue(text);
            input.focus();
        }
        pinPrefill = null;
    }

    // ------------------------------------------------------------------ 杂项

    private static double[] guiMouse(Minecraft minecraft) {
        double guiWidth = minecraft.getWindow().getGuiScaledWidth();
        double guiHeight = minecraft.getWindow().getGuiScaledHeight();
        return new double[]{
                minecraft.mouseHandler.xpos() * guiWidth / Math.max(1, minecraft.getWindow().getScreenWidth()),
                minecraft.mouseHandler.ypos() * guiHeight / Math.max(1, minecraft.getWindow().getScreenHeight())
        };
    }

    private static void reset() {
        if (MODES.active()) {
            MODES.exit();
        }
        pendingMode = null;
        pendingShot = null;
        reopenChat = false;
        pinPrefill = null;
        pin = null;
        if (hidingOverlay || hudWasVisible) {
            hidingOverlay = false;
            if (hudWasVisible) {
                YumoAi.setHudVisible(true);
                hudWasVisible = false;
            }
        }
    }

    /** 疆域图：优先复用领土层刚建好的那张，没有再自己建（标点一次几万格，别每帧建）。 */
    private static final class TerritoryArtLayerAccess {
        static TerritoryClaim claim(SimSnapshot snapshot) {
            TerritoryClaim cached = com.yumo233.worldbox.client.pixel.TerritoryArtLayer.lastClaim();
            if (cached != null && cached.gridWidth() == snapshot.size() / TerritoryClaim.CELL) {
                return cached;
            }
            return TerritoryClaim.build(snapshot, FarTerrainClient::surfaceYAt,
                    snapshot.size(), FarTerrainClient.seaLevel());
        }
    }
}
