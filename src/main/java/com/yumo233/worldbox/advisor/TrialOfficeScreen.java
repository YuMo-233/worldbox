package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.HudResources;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.yumoai.ui.YumoAiUi;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;

/** 手动办事只使用真实按钮、冻结的出发城及选点。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TrialOfficeScreen extends ApricityScreen {
    interface Submit { void send(CityInfo city, CivicArea point, String action); }
    private final List<CityInfo> cities;
    private final CivicArea point;
    private final BooleanSupplier valid;
    private final Submit submit;
    private int index;
    private Document doc;
    private Element panel;
    private List<Element> buttons = List.of();
    private final KeyboardState<Element> keyboard = new KeyboardState<>();
    private boolean closed;

    TrialOfficeScreen(List<CityInfo> cities, BooleanSupplier valid, Submit submit) {
        super("worldbox/hud/trial-orders.html");
        setPauseGame(false);
        setShowDefaultBackground(false);
        this.cities = List.copyOf(cities);
        this.valid = valid;
        this.submit = submit;
        point = CivicTarget.selectedPoint();
        if (SimClientState.selectedKind() == SimSnapshot.SELECT_CITY) {
            for (int i = 0; i < cities.size(); i++) if (cities.get(i).id() == SimClientState.selectedId()) index = i;
        }
    }

    @Override public void init() {
        HudResources.ensureExtracted();
        super.init();
        refresh();
    }

    @Override public void tick() {
        super.tick();
        if (!valid.getAsBoolean()) { super.onClose(); return; }
        refresh();
    }

    private void refresh() {
        var linked = getLinkedDocument();
        if (linked == null || linked.body == null) return;
        if (doc != linked) {
            doc = linked;
            keyboard.reset();
            bindButtons(linked);
        }
        var city = cities.get(index);
        var current = SimClientState.snapshot().city(city.id());
        text("wb-office-status", TrialModel.status() + " · 此页由你手动办理");
        text("wb-office-city", city.name() + "  #" + city.id() + (current == null ? " 已失效" : "  ·  " + current.population() + " 人"));
        boolean pinned = point != null && Objects.equals(point, CivicTarget.selectedPoint());
        text("wb-office-point", pinned ? "标点（" + point.x0() + "，" + point.z0() + "）  ·  可查矿或勘察城址"
                : "先在地图点选地块，再回来查矿或指定城址。");
        for (String key : PINNED) doc.getElementById("wb-do-" + key).setDisabled(!pinned);
        for (String key : List.of("wb-previous", "wb-next")) doc.getElementById(key).setDisabled(cities.size() == 1);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeMouseDown(InputEvent.MouseButton.Pre event) {
        if (event.getAction() == GLFW.GLFW_PRESS && event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && Minecraft.getInstance().screen instanceof TrialOfficeScreen screen) {
            Document linked = screen.getLinkedDocument();
            // 首次布局可能留下只含 BODY 的命中缓存，交还给 AUI 重算并正常派发。
            if (linked != null && linked.isActive()) linked.markHitTestDirtyAll();
        }
    }

    private void bindButtons(Document linked) {
        panel = linked.getElementById("wb-trial-orders");
        buttons = panel == null ? List.of() : panel.querySelectorAll("button");
        for (Element button : buttons) {
            button.addEventListener("blur", event -> {
                if (doc == linked) keyboard.cancelActivation();
            });
            button.addEventListener("click", event -> {
                if (doc != linked) return;
                event.preventDefault();
                keyboard.cancelActivation();
                activate(button);
            });
        }
        linked.addEventListener("keydown", event -> {
            if (event instanceof KeyEvent key && isCurrent(linked)
                    && handleKeyDown(key.keyCode, key.shiftKey, key.altKey || key.controlKey || key.metaKey, key.repeat)) {
                event.preventDefault();
            }
        });
        linked.addEventListener("keyup", event -> {
            if (doc == linked && event instanceof KeyEvent key) handleKeyUp(key.keyCode);
        });
    }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // mcadb 的 screen 模式直接调这里。实体键通常已被上面的 AUI keydown 消费。
        int shortcuts = GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER;
        if (isCurrent(doc) && handleKeyDown(keyCode, (modifiers & GLFW.GLFW_MOD_SHIFT) != 0,
                (modifiers & shortcuts) != 0, false)) return true;
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (handleKeyUp(keyCode)) return true;
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    private boolean handleKeyDown(int keyCode, boolean backward, boolean shortcut, boolean repeat) {
        Element focused = doc.getFocusedElement();
        if (keyCode == GLFW.GLFW_KEY_TAB && !shortcut) {
            if (keyboard.pressTab()) {
                List<Element> enabled = buttons.stream().filter(button -> !button.isDisabled()).toList();
                int next = nextFocusIndex(enabled.size(), focused == null ? -1 : enabled.indexOf(focused), backward);
                if (next >= 0) focusAndReveal(panel, enabled.get(next));
            }
            return true;
        }
        if (!activationKey(keyCode)) return false;
        if (!repeat && focused != null && buttons.contains(focused) && !focused.isDisabled()) {
            keyboard.pressActivation(keyCode, focused);
        }
        return true;
    }

    private boolean handleKeyUp(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_TAB) return keyboard.releaseTab();
        if (!activationKey(keyCode)) return false;
        Element button = keyboard.releaseActivation(keyCode);
        if (button != null && isCurrent(doc) && doc.getFocusedElement() == button) button.click();
        return true;
    }

    // 两条输入路径共用状态，AUI 把部分长按事件也报告成普通按下。
    static final class KeyboardState<T> {
        private boolean tabDown;
        private int activationKey = GLFW.GLFW_KEY_UNKNOWN;
        private T target;

        boolean pressTab() {
            if (tabDown) return false;
            tabDown = true;
            cancelActivation();
            return true;
        }

        boolean releaseTab() {
            boolean handled = tabDown;
            tabDown = false;
            return handled;
        }

        void pressActivation(int keyCode, T focused) {
            if (activationKey != GLFW.GLFW_KEY_UNKNOWN) return;
            activationKey = keyCode;
            target = focused;
        }

        T releaseActivation(int keyCode) {
            if (keyCode != activationKey) return null;
            T activate = target;
            activationKey = GLFW.GLFW_KEY_UNKNOWN;
            target = null;
            return activate;
        }

        void cancelActivation() {
            target = null;
        }

        void reset() {
            tabDown = false;
            activationKey = GLFW.GLFW_KEY_UNKNOWN;
            target = null;
        }
    }

    static boolean activationKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER
                || keyCode == GLFW.GLFW_KEY_SPACE;
    }

    static int nextFocusIndex(int count, int focused, boolean backward) {
        if (count == 0) return -1;
        if (focused < 0) return backward ? count - 1 : 0;
        return Math.floorMod(focused + (backward ? -1 : 1), count);
    }

    private static void focusAndReveal(Element panel, Element button) {
        button.focus();
        var bounds = button.getBoundingClientRect();
        var viewport = panel.getBoundingClientRect();
        double scrollTop = panel.getScrollTop();
        double targetTop = panel.getTargetScrollTop();
        double visibleTop = viewport.y + targetTop - scrollTop;
        double delta = focusScrollDelta(visibleTop, panel.getClientHeight(), bounds.y, bounds.y + bounds.height);
        if (delta != 0) panel.setScrollTop(targetTop + delta);
    }

    static double focusScrollDelta(double visibleTop, double height, double top, double bottom) {
        if (top < visibleTop) return top - visibleTop;
        return Math.max(0, bottom - (visibleTop + height));
    }

    private boolean isCurrent(Document linked) {
        return !closed && linked != null && doc == linked && linked == getLinkedDocument() && linked.isActive()
                && Minecraft.getInstance().screen == this && valid.getAsBoolean();
    }

    private void text(String id, String value) {
        var node = doc.getElementById(id);
        if (!value.equals(node.getTextContent())) node.setTextContent(value);
    }

    @Override public void onClose() {
        if (closed) return;
        closed = true;
        if (valid.getAsBoolean()) YumoAiUi.openChat();
        else super.onClose();
    }

    private static final List<String> PINNED = List.of("mine", "ore", "build_mine", "settle_point");

    private void activate(Element target) {
        if (!isCurrent(doc) || target.isDisabled()) return;
        String id = target.getAttribute("id");
        if (id == null) return;
        if (id.equals("wb-return")) { onClose(); return; }
        if (id.equals("wb-previous") || id.equals("wb-next")) {
            index = Math.floorMod(index + (id.equals("wb-next") ? 1 : -1), cities.size());
            refresh();
            return;
        }
        if (!id.startsWith("wb-do-")) return;
        String action = id.substring("wb-do-".length());
        boolean pinned = PINNED.contains(action);
        if (pinned && (point == null || !point.equals(CivicTarget.selectedPoint()))) { refresh(); return; }
        onClose();
        submit.send(cities.get(index), pinned ? point : null, action.equals("settle_point") ? "auto" : action);
    }
}
