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

    /** 按钮包围盒缓存（GUI 坐标）；不在预览态 / 文档没建出来时为 null。 */
    private static Element.DOMRect confirmRect;
    private static Element.DOMRect cancelRect;

    private PlacementConfirmHud() {}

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
        if (!ensureDocument()) {
            return;
        }
        update();
    }

    /** AUI 面板活着没；false 时 {@link PlacementOverlay} 画纯文字兜底。 */
    public static boolean auiAvailable() {
        return doc != null && doc.isActive();
    }

    /** 鼠标（GUI 坐标）这一击是不是落在「确定」按钮上。 */
    public static boolean hitConfirm(double guiX, double guiY) {
        if (auiAvailable()) {
            return contains(confirmRect, guiX, guiY);
        }
        return fallbackConfirmRect(guiWidth(), guiHeight()).contains(guiX, guiY);
    }

    /** 鼠标（GUI 坐标）这一击是不是落在「取消」按钮上。 */
    public static boolean hitCancel(double guiX, double guiY) {
        if (auiAvailable()) {
            return contains(cancelRect, guiX, guiY);
        }
        return fallbackCancelRect(guiWidth(), guiHeight()).contains(guiX, guiY);
    }

    /**
     * 门禁读数：{@code 放置按钮 来源=AUI 确定rect=(x,y,w,h) 取消rect=(x,y,w,h)
     * gui=W x H 物理=W x H guiScale=K}。
     *
     * <p>rect 一律是 <b>GUI 缩放后坐标</b>（{@code mode=gui} 下 1 CSS px = 1 GUI px），
     * 末尾三个读数让脚本一眼判断坐标系：要换成物理像素就乘 guiScale
     * （{@code 物理 / gui = guiScale}，取整有 ±1 舍入差），不用猜。</p>
     */
    public static String rectDebug() {
        String windowSuffix = windowSuffix();
        if (auiAvailable()) {
            return String.format(java.util.Locale.ROOT, "放置按钮 来源=AUI 确定rect=%s 取消rect=%s%s",
                    rectText(confirmRect), rectText(cancelRect), windowSuffix);
        }
        return String.format(java.util.Locale.ROOT, "放置按钮 来源=兜底 确定rect=%s 取消rect=%s%s",
                fallbackConfirmRect(guiWidth(), guiHeight()), fallbackCancelRect(guiWidth(), guiHeight()),
                windowSuffix);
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
        confirmRect = null;
        cancelRect = null;
    }

    // ------------------------------------------------------------------ 纯文字兜底的按钮矩形（与 overlay 共用）

    /** 兜底「确定」按钮：底部提示文字上方，水平居中偏左。 */
    public static ButtonRect fallbackConfirmRect(int guiWidth, int guiHeight) {
        return new ButtonRect(guiWidth / 2.0 - 50.0, guiHeight - 58.0, 44.0, 14.0);
    }

    /** 兜底「取消」按钮：与「确定」同一行，右侧隔 12px。 */
    public static ButtonRect fallbackCancelRect(int guiWidth, int guiHeight) {
        return new ButtonRect(guiWidth / 2.0 + 6.0, guiHeight - 58.0, 44.0, 14.0);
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
        confirmRect = null;
        cancelRect = null;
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
            SetupSites.Reason reason = grid == null ? SetupSites.Reason.OUT_OF_BOUNDS : grid.reasonAt(x, z);
            legal = reason == SetupSites.Reason.OK;
            hint = "落点 (" + x + ", " + z + ")：" + (legal ? "点「确定」在这里建部落"
                    : SetupSites.hint(reason, grid == null ? 0 : grid.settleMinDistance(),
                            grid == null ? 0 : grid.settleMinDistance()));
        } else if (SetupClientState.hasHover()) {
            legal = SetupClientState.hoverReason() == SetupSites.Reason.OK;
            hint = SetupClientState.hoverHint();
        } else {
            legal = true;
            hint = "移动鼠标选个地方";
        }
        String tip = preview ? "左键别处 = 挪预览 · 右键 / ESC = 取消" : "左键单击 = 只挪预览，不建城";

        String key = preview + "|" + legal + "|" + hint + "|" + tip;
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
                if (preview) {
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
        // 按钮命中不靠 AUI 事件分发，每 tick 把包围盒（GUI 坐标）存下来给 PlacementInput 用
        if (preview) {
            Element confirm = doc.getElementById("place-confirm");
            Element cancel = doc.getElementById("place-cancel");
            confirmRect = confirm == null ? null : confirm.getBoundingClientRect();
            cancelRect = cancel == null ? null : cancel.getBoundingClientRect();
        } else {
            confirmRect = null;
            cancelRect = null;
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

    private static boolean contains(Element.DOMRect rect, double x, double y) {
        return rect != null && x >= rect.x && x < rect.x + rect.width
                && y >= rect.y && y < rect.y + rect.height;
    }

    private static String rectText(Element.DOMRect rect) {
        if (rect == null) {
            return "(无)";
        }
        return String.format(java.util.Locale.ROOT, "(%.1f,%.1f,%.1f,%.1f)", rect.x, rect.y, rect.width, rect.height);
    }

    private static int guiWidth() {
        return Minecraft.getInstance().getWindow().getGuiScaledWidth();
    }

    private static int guiHeight() {
        return Minecraft.getInstance().getWindow().getGuiScaledHeight();
    }
}
