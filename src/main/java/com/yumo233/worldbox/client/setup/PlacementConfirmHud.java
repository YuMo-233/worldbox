package com.yumo233.worldbox.client.setup;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.AuiHud;
import com.yumo233.worldbox.client.ui.HudText;
import com.yumo233.worldbox.client.ui.NameplateOverlay;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 放置确认的 AUI 面板（ADR 0021）：底部居中一条「放置营地」小面板，预览时出现
 * 「确定 / 取消」两个按钮；提示文案与 {@link PlacementOverlay} 的纯文字兜底同源。
 *
 * <p><b>AUI 1.3.2 的坑</b>：平面 HUD 文档（{@link Document#create}）只在
 * {@code screen == null} 时绘制，<b>元素输入只挂界面事件层</b>，游戏内鼠标不会分发到
 * 元素上。所以这里不靠 {@code onclick}，而是每 tick 缓存按钮的
 * {@link Element#getBoundingClientRect()}（GUI 坐标，zoom 已补偿），由
 * {@link PlacementInput} 在 {@code InputEvent.MouseButton.Pre} 里自己做命中。</p>
 *
 * <p>页面没建出来（AUI 缺失 / 资源没释放）时 {@link #auiAvailable()} 为 false，
 * {@link PlacementOverlay} 改画纯文字 + 原版风格按钮兜底，命中走 {@link #fallbackConfirmRect}
 * 那套同一坐标的矩形，两种形态点的是同一个地方。</p>
 *
 * <p><b>强制兜底开关</b>（{@code /worldbox view place aui on|off}，默认 on）：off 时
 * {@link #auiAvailable()} 直接 false，<b>不卸载 AUI 文档</b>，只把面板根元素藏起、
 * 清掉缓存的包围盒，判定 / 命中 / 绘制全走纯文字兜底 —— 云端场景脚本靠它在 AUI
 * 活着的环境里也能验兜底路径。不打这条命令时行为与之前完全一致。</p>
 *
 * <p>开关 + 命中 + 读数的全部判定都收在纯静态嵌套类 {@link AuiSwitch}（不引用
 * Minecraft / AUI 类型，可独立单测）；外壳只负责 AUI 文档生命周期与窗口读数。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PlacementConfirmHud {

    public static final String PATH = "worldbox/hud/place.html";

    private static Document doc;
    private static long generation = -1L;
    private static String lastKey = "";
    private static int retryCooldown;
    private static boolean warned;

    private PlacementConfirmHud() {}

    /** {@code /worldbox view place aui on|off}。切换即清包围盒，绝不拿旧 rect 命中。 */
    public static void setAuiEnabled(boolean enabled) {
        AuiSwitch.setEnabled(enabled);
        lastKey = "";
        // off 只藏面板（不是卸载文档）；on 时下一 tick 的 ensureDocument 会把面板恢复
        setRootHidden(!enabled);
    }

    public static boolean auiEnabled() {
        return AuiSwitch.enabled();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick();
    }

    private static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud() || !SetupClientState.selecting()) {
            detach();
            return;
        }
        AuiHud.bootstrap();
        if (!AuiSwitch.enabled()) {
            // 强制兜底：文档不卸载，只藏面板 + 清包围盒，本 tick 不再碰 AUI 排版
            setRootHidden(true);
            AuiSwitch.clearRects();
            clearWrapLines();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        setRootHidden(false);
        update();
    }

    /** AUI 面板活着没（强制兜底 off 时恒 false）；false 时 {@link PlacementOverlay} 画纯文字兜底。 */
    public static boolean auiAvailable() {
        return AuiSwitch.available(doc != null && doc.isActive());
    }

    /** 鼠标（GUI 坐标）这一击是不是落在「确定」按钮上。 */
    public static boolean hitConfirm(double guiX, double guiY) {
        return AuiSwitch.hitConfirm(guiX, guiY, guiWidth(), guiHeight(), doc != null && doc.isActive());
    }

    /** 鼠标（GUI 坐标）这一击是不是落在「取消」按钮上。 */
    public static boolean hitCancel(double guiX, double guiY) {
        return AuiSwitch.hitCancel(guiX, guiY, guiWidth(), guiHeight(), doc != null && doc.isActive());
    }

    /**
     * 门禁读数：{@code 放置按钮 来源=AUI 确定rect=(x,y,w,h) 取消rect=(x,y,w,h)
     * gui=W x H 物理=W x H guiScale=K}。
     *
     * <p>rect 一律是 <b>GUI 缩放后坐标</b>（{@code mode=gui} 下 1 CSS px = 1 GUI px），
     * 末尾三个读数让脚本一眼判断坐标系：要换成物理像素就乘 guiScale
     * （{@code 物理 / gui = guiScale}，取整有 ±1 舍入差），不用猜。</p>
     *
     * <p>非选点状态（{@code SetupClientState.selecting() == false}）两种来源都打
     * {@code 确定rect=(无) 取消rect=(无)} —— 兜底矩形是纯几何算的、不看选点状态，
     * 不拦这一下会误导成「按钮还在」。只影响这条读数，命中判定不走这里。</p>
     */
    public static String rectDebug() {
        return AuiSwitch.rectDebug(guiWidth(), guiHeight(), doc != null && doc.isActive(),
                SetupClientState.selecting()) + windowSuffix();
    }

    /** {@code  gui=427x240 物理=854x480 guiScale=2.00}（没有窗口时给 unknown，别让读数把命令炸掉）。 */
    private static String windowSuffix() {
        Minecraft minecraft = Minecraft.getInstance();
        com.mojang.blaze3d.platform.Window window = minecraft == null ? null : minecraft.getWindow();
        if (window == null) {
            return " gui=未知 物理=未知 guiScale=未知";
        }
        return String.format(java.util.Locale.ROOT, " gui=%dx%d 物理=%dx%d guiScale=%.2f",
                window.getGuiScaledWidth(), window.getGuiScaledHeight(),
                window.getWidth(), window.getHeight(), window.getGuiScale());
    }

    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        generation = -1L;
        lastKey = "";
        AuiSwitch.clearRects();
        clearWrapLines();
    }

    // ------------------------------------------------------------------ 门禁读数：AUI 算出来的换行结果

    /**
     * 门禁读数（item 138 断词）：{@code #place-hint} / {@code #place-tip} <b>这一帧排出来的每一行</b>。
     *
     * <p>为什么要从 Java 取：换不换行、在哪断，全由 AUI 的 {@code Text.wrapHardLine} 决定
     * （word-break / 连字符断点那些规则只活在那里），而 AUI 没有可读的 DOM 文本端点，
     * 云端断言只能读日志 —— 拿到行数组才算拿到唯一事实，光看文字够不够宽是猜。</p>
     *
     * <p>只在 {@link #tick()} 里刷（客户端线程、紧跟 {@link #applyLayout()}），
     * 与绘制吃同一份 {@code wrap} 缓存；别的线程读到的永远是上一帧的完整数组
     * （volatile 换引用，不就地改）。本帧量不出宽度（还没布局）时保留上一次读数，不倒空。</p>
     */
    private static volatile String[] hintWrapLines = new String[0];
    private static volatile String[] tipWrapLines = new String[0];

    /** {@code #place-hint} 上一帧的换行结果（面板不在时是空数组）。 */
    public static String[] hintWrapLines() {
        return hintWrapLines;
    }

    /** {@code #place-tip} 上一帧的换行结果（面板不在时是空数组）。 */
    public static String[] tipWrapLines() {
        return tipWrapLines;
    }

    private static void clearWrapLines() {
        hintWrapLines = new String[0];
        tipWrapLines = new String[0];
    }

    private static void refreshWrapLines() {
        String[] hint = wrapLines("place-hint");
        String[] tip = wrapLines("place-tip");
        if (hint != null) {
            hintWrapLines = hint;
        }
        if (tip != null) {
            tipWrapLines = tip;
        }
    }

    /** 元素这一帧的行；元素不在或还没量出宽度（{@code width <= 0}）返回 null = 这次不作数。 */
    private static String[] wrapLines(String id) {
        Element element = doc == null || !doc.isActive() ? null : doc.getElementById(id);
        if (element == null) {
            return null;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0.0) {
            return null;
        }
        return com.sighs.apricityui.style.Text.wrap(element).lines().toArray(new String[0]);
    }

    // ------------------------------------------------------------------ 纯文字兜底的按钮矩形（与 overlay 共用）

    /** 兜底「确定」按钮：底部提示文字上方，水平居中偏左。 */
    public static ButtonRect fallbackConfirmRect(int guiWidth, int guiHeight) {
        return AuiSwitch.fallbackConfirmRect(guiWidth, guiHeight);
    }

    /** 兜底「取消」按钮：与「确定」同一行，右侧隔 12px。 */
    public static ButtonRect fallbackCancelRect(int guiWidth, int guiHeight) {
        return AuiSwitch.fallbackCancelRect(guiWidth, guiHeight);
    }

    /**
     * 兜底整块的纵向让位量（工单 B）：{@link PlacementOverlay} 每帧按名牌摆位算好写进来，
     * 绘制与命中都读 {@link #fallbackConfirmRect} / {@link #fallbackCancelRect}，
     * 所以两边永远同一套坐标。AUI 在场时用不上（面板自己会挪），这个值留着也无害。
     */
    public static void setFallbackShift(double shiftY) {
        AuiSwitch.setFallbackShift(shiftY);
    }

    /** 简单的 GUI 坐标矩形（AUI 的 DOMRect 之外，兜底绘制与命中共用）。 */
    public record ButtonRect(double x, double y, double width, double height) {
        public boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "(%.1f,%.1f,%.1f,%.1f)", x, y, width, height);
        }
    }

    // ------------------------------------------------------------------ 内部

    private static boolean ensureDocument() {
        if (doc != null && doc.isActive()) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) {
            doc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 放置确认页面没建出来（{}），退回纯文字按钮", PATH);
            }
            return false;
        }
        generation = -1L;
        lastKey = "";
        AuiSwitch.clearRects();
        return true;
    }

    private static void update() {
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            lastKey = "";
        }
        boolean preview = PlacementConfirm.previewing();
        SetupGridPayload grid = SetupClientState.grid();
        boolean legal = false;
        String hint;
        if (preview) {
            int x = PlacementConfirm.x();
            int z = PlacementConfirm.z();
            SetupSites.Reason reason = grid == null ? SetupSites.Reason.OUT_OF_BOUNDS : PlacementOverlay.reasonAt(x, z);
            legal = reason == SetupSites.Reason.OK;
            hint = SetupHint.drop(x, z, reason, grid == null ? 0 : grid.settleMinDistance(),
                    grid == null ? 0 : grid.settleMinDistance());
        } else if (SetupClientState.hasHover()) {
            legal = SetupClientState.hoverReason() == SetupSites.Reason.OK;
            hint = SetupClientState.hoverHint();
        } else {
            legal = true;
            hint = HudText.tr("worldbox.hud.place.hint_free");
        }
        boolean buttons = preview && !Minecraft.getInstance().mouseHandler.isMouseGrabbed();
        String tip = PlacementInput.tip(preview, false);

        String key = HudText.language() + "|" + preview + "|" + legal + "|" + hint + "|" + tip;
        if (!key.equals(lastKey)) {
            lastKey = key;
            setText("place-hint", hint);
            setText("place-tip", tip);
            Element hintElement = doc.getElementById("place-hint");
            if (hintElement != null) {
                if (legal) {
                    hintElement.getClassList().remove("wb-bad");
                } else {
                    hintElement.getClassList().add("wb-bad");
                }
            }
            Element actions = doc.getElementById("place-actions");
            if (actions != null) {
                if (buttons) {
                    actions.getClassList().remove("wb-hidden");
                } else {
                    actions.getClassList().add("wb-hidden");
                }
            }
            Element confirm = doc.getElementById("place-confirm");
            if (confirm != null) {
                if (legal) {
                    confirm.getClassList().remove("wb-btn-off");
                } else {
                    confirm.getClassList().add("wb-btn-off");
                }
            }
        }
        // 工单 place-confirm-fix A/B：先按视口收宽度、再按名牌让位，最后才读按钮包围盒
        // （读到的永远是上一次布局的坐标，挪完晚一 tick 生效，肉眼看不出来）
        applyLayout();
        // 断词门禁读数（item 138）：换行结果紧跟布局取，写的是这一帧真正排出来的行
        refreshWrapLines();
        // 按钮命中不靠 AUI 事件分发，每 tick 把包围盒（GUI 坐标）存下来给 PlacementInput 用
        if (buttons) {
            Element confirm = doc.getElementById("place-confirm");
            Element cancel = doc.getElementById("place-cancel");
            AuiSwitch.setRects(rectOf(confirm), rectOf(cancel));
        } else {
            AuiSwitch.clearRects();
        }
    }

    private static double[] rectOf(Element element) {
        if (element == null) {
            return null;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        double scale = guiScale();
        return rect == null ? null : new double[] {rect.x * scale, rect.y * scale, rect.width * scale, rect.height * scale};
    }

    /**
     * 工单 A + B：每 tick 把底框的宽度与纵向位置写成 inline 样式。
     *
     * <p><b>为什么宽度必须写 inline</b>：AUI 1.3.2 的 {@code max-width} 只认「裸长度」，
     * {@code min()} / {@code calc()} 会被 {@code numberValue() == null} 静默跳过
     * （hud.css 文件头记着这条实测坑），所以「底框宽 ≤ 视口宽 − 16」只能由 Java 算好写死。</p>
     *
     * <p>纵向位置同理：让位量取决于这一帧名牌摆在哪，CSS 写不了，只能每 tick 写 {@code bottom}。
     * 两个值都只在变了的时候写一次（{@link #setInline} 比一下旧值），
     * 免得每 tick 都把样式表标脏、触发一次无谓的重排。</p>
     */
    private static void applyLayout() {
        int width = (int) Math.round(doc.getViewportSize().width());
        int height = (int) Math.round(doc.getViewportSize().height());
        double scale = guiScale();
        int panelWidth = PlacementHudLayout.panelWidth(width);
        int textWidth = PlacementHudLayout.textWidth(width);
        Element root = doc.getElementById("place");
        setInline("place", "width", panelWidth + "px");
        setInline("place", "margin-left", (-panelWidth / 2) + "px");
        setInline("place-hint", "width", textWidth + "px");
        setInline("place-tip", "width", textWidth + "px");
        // 高用上一帧实测值：折行后的高度只有布局过一遍才知道，晚一 tick 收敛
        double panelHeight = measuredHeight(root, PlacementConfirm.previewing() ? 34.0 : 22.0);
        double bottom = PlacementHudLayout.resolveBottom(width, height, panelWidth, panelHeight,
                PlacementHudLayout.plateBoxes(NameplateOverlay.published()).stream()
                        .map(b -> new PlacementHudLayout.Box(b.x() / scale, b.y() / scale,
                                b.width() / scale, b.height() / scale)).toList());
        setInline("place", "bottom", Math.round(bottom) + "px");
    }

    /** 上一帧实测的元素高；没量到（首帧 / 元素还没布局）就用 {@code fallback}。 */
    private static double measuredHeight(Element element, double fallback) {
        if (element == null) {
            return fallback;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        return rect == null || rect.height <= 0.0 ? fallback : rect.height;
    }

    /** 写一条 inline 样式，值没变就不写（每 tick 调，省掉无谓重排）。 */
    private static void setInline(String id, String property, String value) {
        Element element = doc == null || !doc.isActive() ? null : doc.getElementById(id);
        if (element == null) {
            return;
        }
        if (!value.equals(element.getInlineStylePropertyValue(property))) {
            element.setInlineStyleProperty(property, value);
        }
    }

    private static void setText(String id, String value) {
        Element element = doc.getElementById(id);
        if (element == null) {
            return;
        }
        if (!value.equals(element.getTextContent())) {
            element.setTextContent(value);
        }
    }

    static double guiScale() {
        return doc == null || doc.isDisposed() ? 1.0 : doc.getViewport().renderScale();
    }

    private static int guiWidth() {
        return Minecraft.getInstance().getWindow().getGuiScaledWidth();
    }

    private static int guiHeight() {
        return Minecraft.getInstance().getWindow().getGuiScaledHeight();
    }

    /**
     * 探针 / 让位用：放置确认框根矩形（不在场、或被兜底藏起来时返回 {@code null}）。
     *
     * <p>成就列表 / 成就提示都在右栏那一竖列上，这块框贴右下摆着，小视口会压住它们 ——
     * 让位算式要靠这个矩形知道框到底占了哪儿（见 {@code EndingHudSlot}）。</p>
     */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("place");
        if (root == null || root.getClassList().contains("wb-hidden")) {
            return null;
        }
        Element.DOMRect box = root.getBoundingClientRect();
        // 文档建出来了但还没布过局、或被 CSS 藏着时根矩形是 (0,0,0,0) —— 当作「不在屏上」；
        // 否则让位算式会把零尺寸的「弹窗」当真占位，白白把旁边的块挤走。
        return box == null || box.width <= 0.5 || box.height <= 0.5 ? null : box;
    }

    /** 强制兜底时把面板根元素藏起（{@code wb-hidden}），不是卸载文档；没有文档就什么都不做。 */
    private static void setRootHidden(boolean hidden) {
        if (doc == null || !doc.isActive()) {
            return;
        }
        Element root = doc.getElementById("place");
        if (root == null) {
            return;
        }
        if (hidden) {
            root.getClassList().add("wb-hidden");
        } else {
            root.getClassList().remove("wb-hidden");
        }
    }

    // ------------------------------------------------------------------ 开关与命中的纯判定（无 Minecraft / AUI 引用，独立单测）

    /**
     * 强制兜底开关 + 按钮命中 + 门禁读数的全部判定。只碰基本类型与 {@link ButtonRect}，
     * 不起客户端、不加载 AUI 运行时也能测；「文档活着」由外壳以 {@code docActive} 参数传入。
     */
    static final class AuiSwitch {

        /** 默认 on：不打命令时行为与原来完全一致。 */
        private static boolean enabled = true;

        /** AUI 按钮包围盒缓存 {x,y,w,h}（GUI 坐标）；非预览 / 文档没建出来 / 切换开关后为 null。 */
        private static double[] confirmRect;
        private static double[] cancelRect;

        private AuiSwitch() {}

        static boolean enabled() {
            return enabled;
        }

        /** 切换开关：立刻清包围盒，绝不拿旧 rect 命中。 */
        static void setEnabled(boolean on) {
            enabled = on;
            clearRects();
        }

        static void clearRects() {
            confirmRect = null;
            cancelRect = null;
        }

        /** 模拟一次 tick 填进来的按钮包围盒（{x,y,w,h}，null = 这个按钮当前不存在）。 */
        static void setRects(double[] confirm, double[] cancel) {
            confirmRect = confirm;
            cancelRect = cancel;
        }

        /** off 时不管文档活没活都 false。 */
        static boolean available(boolean docActive) {
            return enabled && docActive;
        }

        static boolean hitConfirm(double guiX, double guiY, int guiWidth, int guiHeight, boolean docActive) {
            if (available(docActive)) {
                return contains(confirmRect, guiX, guiY);
            }
            return fallbackConfirmRect(guiWidth, guiHeight).contains(guiX, guiY);
        }

        static boolean hitCancel(double guiX, double guiY, int guiWidth, int guiHeight, boolean docActive) {
            if (available(docActive)) {
                return contains(cancelRect, guiX, guiY);
            }
            return fallbackCancelRect(guiWidth, guiHeight).contains(guiX, guiY);
        }

        static String rectDebug(int guiWidth, int guiHeight, boolean docActive, boolean selecting) {
            // 非选点状态按钮根本不存在：两种来源都打 (无)，别把兜底的几何矩形当成「按钮还在」。
            // 这只是读数口径；命中走 hitConfirm/hitCancel，不看 selecting，不受这里影响。
            if (!selecting) {
                return String.format(java.util.Locale.ROOT, "放置按钮 来源=%s 确定rect=(无) 取消rect=(无)",
                        available(docActive) ? "AUI" : "兜底");
            }
            if (available(docActive)) {
                return String.format(java.util.Locale.ROOT, "放置按钮 来源=AUI 确定rect=%s 取消rect=%s",
                        rectText(confirmRect), rectText(cancelRect));
            }
            return String.format(java.util.Locale.ROOT, "放置按钮 来源=兜底 确定rect=%s 取消rect=%s",
                    fallbackConfirmRect(guiWidth, guiHeight), fallbackCancelRect(guiWidth, guiHeight));
        }

        static ButtonRect fallbackConfirmRect(int guiWidth, int guiHeight) {
            return new ButtonRect(guiWidth / 2.0 - 50.0, guiHeight - 58.0 + fallbackShiftY, 44.0, 14.0);
        }

        static ButtonRect fallbackCancelRect(int guiWidth, int guiHeight) {
            return new ButtonRect(guiWidth / 2.0 + 6.0, guiHeight - 58.0 + fallbackShiftY, 44.0, 14.0);
        }

        /** 兜底整块的纵向让位量（工单 B：名牌挡住确认框时，文字与按钮一起挪）；0 = 不挪。 */
        private static double fallbackShiftY;

        static void setFallbackShift(double shiftY) {
            if (Double.isFinite(shiftY) && Math.abs(shiftY - fallbackShiftY) >= 0.5) {
                fallbackShiftY = shiftY;
            }
        }

        static double fallbackShiftY() {
            return fallbackShiftY;
        }

        private static boolean contains(double[] rect, double x, double y) {
            return rect != null && x >= rect[0] && x < rect[0] + rect[2]
                    && y >= rect[1] && y < rect[1] + rect[3];
        }

        private static String rectText(double[] rect) {
            if (rect == null) {
                return "(无)";
            }
            return String.format(java.util.Locale.ROOT, "(%.1f,%.1f,%.1f,%.1f)",
                    rect[0], rect[1], rect[2], rect[3]);
        }
    }
}
