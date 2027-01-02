package com.yumo233.worldbox.client.ui;

import java.util.Objects;

import org.lwjgl.glfw.GLFW;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.setup.PlacementInput;
import com.yumo233.worldbox.net.RealmQuestionClient;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.yumoai.client.photo.PhotoModeClient;

import net.minecraft.client.Minecraft;
import com.sighs.apricityui.registry.Keybindings;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/** 游戏继续运行时展示一条请示，完整待决列表在 V 奏报。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class RealmQuestionHud {
    public static final String PATH = "worldbox/hud/realm-question.html";
    private static final String ROOT = "realm-question-card";
    private static final String[] BUTTON_IDS = {"rq-accept", "rq-reject", "rq-locate"};
    private static final RealmQuestionPress<Intent> PRESS = new RealmQuestionPress<>();
    private static final int RECEIPT_TICKS = 100;

    private static Document doc;
    private static RealmQuestion shown;
    private static RealmQuestion.Receipt receipt;
    private static int receiptTicks;
    private static int retryTicks;

    private RealmQuestionHud() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        var minecraft = Minecraft.getInstance();
        var nextReceipt = ViewPhase.inSandbox(minecraft) ? RealmQuestionClient.recentReceipt() : null;
        if (!Objects.equals(receipt, nextReceipt)) {
            receipt = nextReceipt;
            receiptTicks = receipt == null ? 0 : RECEIPT_TICKS;
        } else if (receiptTicks > 0) {
            receiptTicks--;
        }
        if (!canShow(minecraft)) {
            detach();
            return;
        }
        var pending = RealmQuestionClient.questions();
        if (pending.isEmpty() && receiptTicks == 0) {
            detach();
            return;
        }
        if (!ensureDocument()) return;

        var question = pending.isEmpty() ? null : pending.getFirst();
        if (!Objects.equals(shown, question) || !canAct(minecraft)) cancelAction();
        shown = question;
        var root = element(ROOT);
        if (root == null) return;
        flag(root, "rq-armed", canAct(minecraft));
        flag(root, "rq-receipt-only", question == null);
        String status = receiptTicks > 0 ? RealmQuestionView.receipt(receipt) : "";
        text("rq-status", status);
        flag(root, "rq-no-status", status.isEmpty());
        if (question == null) return;
        boolean responding = RealmQuestionClient.responding(question);
        text("rq-heading", "国事请示 · " + pending.size() + " 待决");
        text("rq-title", RealmQuestionView.title(question));
        var key = Keybindings.RELEASE_MOUSE;
        text("rq-guide", key.isUnbound() ? "V 查看奏报或在控制设置中绑定释放鼠标键"
                : "按住 " + key.getTranslatedKeyMessage().getString() + " 操作 · V 查看奏报");
        text("rq-reason", question.reason());
        text("rq-expiry", RealmQuestionView.expiry(question) + (responding ? " · 正在提交" : ""));
        text("rq-accept", RealmQuestionView.Action.ACCEPT.labelFor(question));
        text("rq-reject", RealmQuestionView.Action.REJECT.label);
        text("rq-locate", RealmQuestionView.Action.LOCATE.label);
        flag(element("rq-accept"), "rq-unavailable", responding);
        flag(element("rq-reject"), "rq-unavailable", responding);
        flag(element("rq-locate"), "rq-unavailable",
                RealmQuestionView.targetCity(SimClientState.snapshot(), question) == null);
    }

    @SubscribeEvent
    public static void beforeGui(RenderGuiEvent.Pre event) {
        var minecraft = Minecraft.getInstance();
        if (doc == null || !doc.isActive() || !canShow(minecraft)) return;
        boolean active = shown != null && canAct(minecraft);
        flag(element(ROOT), "rq-armed", active);
        double guiX = GodAim.mouseGuiX(minecraft);
        double guiY = GodAim.mouseGuiY(minecraft);
        PRESS.retainOnly(active ? intent(minecraft, guiX, guiY) : null);
        double x = AuiHud.toLayout(guiX);
        double y = AuiHud.toLayout(guiY);
        for (String id : BUTTON_IDS) {
            var button = element(id);
            flag(button, "rq-hover", active && button != null
                    && !button.getClassList().contains("rq-unavailable") && AuiHud.insideRectFor(button, x, y));
        }
    }

    /** 在沙盘鼠标 PRE 的入口调用，返回 true 时须吃掉这次事件。 */
    public static boolean handleMouseButton(Minecraft minecraft, int button, int glfwAction) {
        if (button < GLFW.GLFW_MOUSE_BUTTON_1 || button > GLFW.GLFW_MOUSE_BUTTON_LAST) return false;
        double x = GodAim.mouseGuiX(minecraft);
        double y = GodAim.mouseGuiY(minecraft);
        if (glfwAction == GLFW.GLFW_PRESS) {
            boolean covered = covers(minecraft, x, y);
            PRESS.press(button, covered, covered && button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    ? intent(minecraft, x, y) : null);
            return covered;
        }
        if (glfwAction != GLFW.GLFW_RELEASE) return false;
        var release = PRESS.release(button, button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                ? intent(minecraft, x, y) : null);
        if (release.intent() != null) {
            RealmQuestionView.act(minecraft, release.intent().question(), release.intent().action());
        }
        return release.consumed();
    }

    /** 给场景的地图遮挡与滚轮分发使用，入参是原版 GUI 坐标。 */
    public static boolean covers(Minecraft minecraft, double guiX, double guiY) {
        return doc != null && doc.isActive() && canShow(minecraft) && !minecraft.mouseHandler.isMouseGrabbed()
                && hit(ROOT, AuiHud.toLayout(guiX), AuiHud.toLayout(guiY));
    }

    /** 松开 Alt、发生转场或打开界面时解除动作，同时保留对原鼠标松手的占用。 */
    public static void cancelAction() {
        PRESS.cancelAction();
    }

    private static Intent intent(Minecraft minecraft, double x, double y) {
        var question = shown;
        if (question == null || !canAct(minecraft) || !covers(minecraft, x, y)
                || !RealmQuestionClient.questions().contains(question)) return null;
        x = AuiHud.toLayout(x);
        y = AuiHud.toLayout(y);
        if (!RealmQuestionClient.responding(question)) {
            if (hit("rq-accept", x, y)) return new Intent(doc, question, RealmQuestionView.Action.ACCEPT);
            if (hit("rq-reject", x, y)) return new Intent(doc, question, RealmQuestionView.Action.REJECT);
        }
        if (hit("rq-locate", x, y) && RealmQuestionView.targetCity(SimClientState.snapshot(), question) != null) {
            return new Intent(doc, question, RealmQuestionView.Action.LOCATE);
        }
        return null;
    }

    private static boolean canShow(Minecraft minecraft) {
        var snapshot = SimClientState.snapshot();
        return ViewPhase.inSandbox(minecraft) && minecraft.screen == null && snapshot != null && snapshot.hud()
                && !minecraft.options.hideGui && !PhotoModeClient.active() && !PlacementInput.placementActive(minecraft);
    }

    private static boolean canAct(Minecraft minecraft) {
        return minecraft.isWindowActive() && GodPanel.cursorHeld() && minecraft.getOverlay() == null && !minecraft.mouseHandler.isMouseGrabbed()
                && !ViewTransition.active();
    }

    private static boolean ensureDocument() {
        if (doc != null && !doc.isDisposed()) return true;
        if (retryTicks > 0) {
            retryTicks--;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) retryTicks = 100;
        return doc != null;
    }

    private static void detach() {
        cancelAction();
        shown = null;
        if (doc == null) return;
        ApricityUI.removeDocument(PATH);
        doc = null;
    }

    private static Element element(String id) {
        return doc.getElementById(id);
    }

    private static boolean hit(String id, double x, double y) {
        return AuiHud.insideRectFor(element(id), x, y);
    }

    private static void text(String id, String text) {
        var element = element(id);
        if (element != null && !text.equals(element.getTextContent())) element.setTextContent(text);
    }

    private static void flag(Element element, String name, boolean enabled) {
        if (element == null || element.getClassList().contains(name) == enabled) return;
        if (enabled) element.getClassList().add(name);
        else element.getClassList().remove(name);
    }

    private record Intent(Document doc, RealmQuestion question, RealmQuestionView.Action action) {}
}
