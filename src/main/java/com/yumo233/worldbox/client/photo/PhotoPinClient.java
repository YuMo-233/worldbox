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
 *   <li>标点只做可见预填（{@link PinTarget#prefill()} 塞进聊天输入框），不发图、不调模型、
 *       不往请求体里塞隐藏上下文。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PhotoPinClient {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 注入到聊天输入行的按钮 id（页面重建后靠这个判重）。 */
    public static final String PIN_BUTTON_ID = "wb-pin-button";
    public static final String PHOTO_BUTTON_ID = "wb-photo-button";

    /** yumoai 聊天页的输入框 / 发送按钮 id（判断「这是不是聊天屏」的锚点）。 */
    private static final String INPUT_ID = "ya-input";
    private static final String SEND_ID = "ya-send";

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

    /** 点「拍照」那一刻聊天输入框里玩家自己写的话；当作这张照片的说明。 */
    private static volatile String pendingCaption = "";

    /** 当前标点；右键退出时预填进输入框并清掉。 */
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
        double[] mouse = guiMouse(minecraft);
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
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        double[] mouse = guiMouse(minecraft);
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        int[] point = ScreenRay.pick(camera, mouse[0], mouse[1], FarTerrainClient::surfaceYAt);
        if (point == null) {
            LOGGER.info("[worldbox] 标点没落到地面上（mouse={},{}）", mouse[0], mouse[1]);
            return;
        }
        pin = PinLocator.resolve(snapshot, TerritoryArtLayerAccess.claim(snapshot),
                FarTerrainClient.seaLevel(), FarTerrainClient::surfaceYAt, point[0], point[1]);
        LOGGER.info("[worldbox] 标点 {}（owner={}, city={}）", pin.label(), pin.polityId(), pin.cityId());
    }

    /** 右键：退出模式并回聊天框；标点模式带点时把坐标句填进输入框，标记同时清掉。 */
    private static void exitToChat() {
        PinTarget target = pin;
        if (target != null) {
            pinPrefill = target.prefill();
            pin = null;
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
        // 聊天栏只放玩家自己写的话；天数/速度/视角/坐标这些是后台注入信息，走 extraContext，
        // 不进气泡（照片本身由 yumoai 落盘并在气泡里渲染成图）。
        String caption = pendingCaption == null ? "" : pendingCaption;
        pendingCaption = "";
        YumoAi.sendPhoto(caption, result.png(), shot.modelContext(), new ChatCallbacks() {});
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
        Element send = document.getElementById(SEND_ID);
        if (send == null) {
            // 不是 yumoai 的聊天屏（其它 AUI 界面），不碰
            return;
        }
        if (document.getElementById(PHOTO_BUTTON_ID) != null) {
            prefillPin(document);
            dumpButtonRects(document);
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
            // 玩家在输入框里写的话就是这张照片的说明；后台拼的世界信息另走 extraContext。
            Element input = document.getElementById(INPUT_ID);
            String typed = input == null ? null : input.getValue();
            pendingCaption = typed == null ? "" : typed;
            pendingMode = PhotoModeMachine.Mode.PHOTO;
        });
        prefillPin(document);
        LOGGER.info("[worldbox] 聊天面板已注入「标点」「拍照」按钮");
        dumpButtonRects(document);
    }

    /** 上一次打进日志的按钮位置指纹；缩放 / 窗口变了才重打。 */
    private static String buttonDump = "";

    /**
     * 把「标点」「拍照」两个按钮的屏幕矩形打进日志——云端 tap 只认 GUI 坐标，
     * 而 yumoai 的界面探针只认它自己那几个选择器，认不到这两个后插的按钮，只能这里自己报。
     */
    private static void dumpButtonRects(Document document) {
        StringBuilder text = new StringBuilder();
        for (String id : new String[] {PIN_BUTTON_ID, PHOTO_BUTTON_ID}) {
            Element element = document.getElementById(id);
            if (element == null) {
                continue;
            }
            Element.DOMRect rect = element.getBoundingClientRect();
            if (rect == null || rect.width <= 0 || rect.height <= 0) {
                continue;
            }
            text.append(String.format(java.util.Locale.ROOT,
                    "%s x=%.1f y=%.1f w=%.1f h=%.1f cx=%.1f cy=%.1f%n",
                    id, rect.x, rect.y, rect.width, rect.height,
                    rect.x + rect.width / 2, rect.y + rect.height / 2));
        }
        String dump = text.toString();
        if (dump.equals(buttonDump)) {
            return;
        }
        buttonDump = dump;
        for (String line : dump.split("\n")) {
            if (!line.isBlank()) {
                LOGGER.info("[worldbox] chat-button {}", line);
            }
        }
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
        Element input = document.getElementById(INPUT_ID);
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
        pendingCaption = "";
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
