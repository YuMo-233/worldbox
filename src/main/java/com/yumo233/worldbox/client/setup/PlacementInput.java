package com.yumo233.worldbox.client.setup;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;

import net.minecraft.client.Minecraft;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.PlaceTribePayload;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 选点模式的鼠标与键盘（M6 + ADR 0021 二次确认）。
 *
 * <p>准星模式再点同一合法方块确认，右键按下取消。自由鼠标先判按钮，
 * 右键短按由 SandboxInputHandler 在松手时取消，拖动仍然平移。</p>
 *
 * <p>AUI 1.3.2 的平面 HUD 文档不接收鼠标分发，按钮命中是这里拿
 * {@code InputEvent.MouseButton.Pre} + 元素包围盒自己算的（先判按钮、再判世界悬停格，
 * 免得点按钮的那一下顺手把预览挪到按钮底下的地面上）。</p>
 *
 * <p>服务端会按同一套规则再复核一次（客户端只是「建议格」，不是权威）。
 * 不在选点模式时完全不管，让 {@code SandboxInputHandler} 继续做城/军队点选。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PlacementInput {

    private static final Logger LOGGER = LogUtils.getLogger();

    private PlacementInput() {}

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!placementActive(minecraft)) {
            return;
        }
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT && !minecraft.mouseHandler.isMouseGrabbed()) return;
        if (handleClick(mouseGuiX(minecraft), mouseGuiY(minecraft), event.getButton())) {
            event.setCanceled(true);
        }
    }

    /** 原生按下和脚本点击共用。高空的右键短按由拖动处理器在松手时判定。 */
    public static boolean handleClick(double guiX, double guiY, int button) {
        Minecraft mc = Minecraft.getInstance();
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            cancelPreview();
            return true;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        boolean grabbed = mc.mouseHandler.isMouseGrabbed();
        if (grabbed) {
            guiX = mc.getWindow().getGuiScaledWidth() / 2.0;
            guiY = mc.getWindow().getGuiScaledHeight() / 2.0;
        } else if (PlacementConfirm.previewing()) {
            if (PlacementConfirmHud.hitConfirm(guiX, guiY)) {
                confirmPending();
                return true;
            }
            if (PlacementConfirmHud.hitCancel(guiX, guiY)) {
                cancelPreview();
                return true;
            }
        }
        PlacementOverlay.updateHover(mc, guiX, guiY);
        if (!SetupClientState.hasHover()) return grabbed;
        int x = SetupClientState.hoverX(), z = SetupClientState.hoverZ();
        if (PlacementConfirm.repeatConfirms(grabbed, x, z, SetupClientState.hoverReason() == SetupSites.Reason.OK)) {
            confirmPending();
        } else {
            movePreview(x, z);
        }
        return true;
    }

    static String tip(boolean preview, boolean fallback) {
        String key = preview ? "worldbox.hud.place.tip_preview" : "worldbox.hud.place.tip_idle";
        if (Minecraft.getInstance().mouseHandler.isMouseGrabbed()) key += "_aim";
        else if (fallback) key += "_fallback";
        return com.yumo233.worldbox.client.ui.HudText.tr(key);
    }

    /**
     * ESC：有预览时只取消预览，不弹暂停菜单。{@code InputEvent.Key} 不可取消，
     * 所以拦在「暂停界面要打开」这一步（{@code ScreenEvent.Opening} 可取消）：
     * 第一次 ESC 撤预览，再按一次才进暂停菜单。
     */
    @SubscribeEvent
    public static void onScreenOpening(net.neoforged.neoforge.client.event.ScreenEvent.Opening event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.PauseScreen)
                || !PlacementConfirm.previewing()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)
                || !SetupClientState.selecting()) {
            return;
        }
        cancelPreview();
        event.setCanceled(true);
    }

    // ------------------------------------------------------------------ 预览 / 确认

    /** 单击只挪预览：不进任何网络出口。 */
    private static void movePreview(int x, int z) {
        SetupGridPayload grid = SetupClientState.grid();
        boolean legal = grid != null && PlacementOverlay.reasonAt(x, z) == SetupSites.Reason.OK;
        PlacementConfirm.click(x, z, legal);
        LOGGER.info("[worldbox] 放置预览 落点=({},{}) 合法={}（只挪预览，未建城，等确定）",
                x, z, legal ? "是" : "否");
    }

    /**
     * 「确定」按钮 / {@code /worldbox view place confirm} 共用的唯一放置出口。
     *
     * @return 这次有没有真的把放置包发给服务端
     */
    public static boolean confirmPending() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!placementActive(minecraft) || !PlacementConfirm.previewing()) {
            return false;
        }
        int x = PlacementConfirm.x();
        int z = PlacementConfirm.z();
        SetupGridPayload grid = SetupClientState.grid();
        // 栅格可能在预览期间刷新过，确定前再核一次（服务端还会复核）
        boolean legal = grid != null && PlacementOverlay.reasonAt(x, z) == SetupSites.Reason.OK;
        if (!legal || !PlacementConfirm.confirm()) {
            LOGGER.info("[worldbox] 放置确认 落点=({},{}) 被拒（合法={}），什么都没建", x, z, legal ? "是" : "否");
            return false;
        }
        String name = minecraft.player == null ? "" : minecraft.player.getGameProfile().getName();
        PacketDistributor.sendToServer(new PlaceTribePayload(x, z, name));
        LOGGER.info("[worldbox] 放置确认 落点=({},{}) 已发包（单击时城数不变，这一步才建）", x, z);
        return true;
    }

    /** 取消按钮 / ESC / 右键短按：丢掉预览，什么都不建。 */
    public static boolean cancelPreview() {
        if (!PlacementConfirm.previewing()) {
            return false;
        }
        int x = PlacementConfirm.x();
        int z = PlacementConfirm.z();
        PlacementConfirm.cancel();
        LOGGER.info("[worldbox] 放置取消 落点=({},{}) 预览已撤，没建任何东西", x, z);
        return true;
    }

    /** 开局选点的真人和注入输入共用同一判定。 */
    public static boolean placementActive(Minecraft minecraft) {
        return minecraft.screen == null && minecraft.level != null
                && SandboxDimension.isSandbox(minecraft.level)
                && !ViewTransition.active()
                && SetupClientState.selecting();
    }

    private static double mouseGuiX(Minecraft minecraft) {
        return minecraft.mouseHandler.xpos() * minecraft.getWindow().getGuiScaledWidth()
                / (double) minecraft.getWindow().getScreenWidth();
    }

    private static double mouseGuiY(Minecraft minecraft) {
        return minecraft.mouseHandler.ypos() * minecraft.getWindow().getGuiScaledHeight()
                / (double) minecraft.getWindow().getScreenHeight();
    }

    // ------------------------------------------------------------------ 调试入口（门禁取证）

    /**
     * 模拟一次「左键单击落点」：与真实点击走同一条 {@link #movePreview}，只挪预览不建城。
     * 环境里的合成鼠标按键进不了 GLFW（G65 的结论），只能靠这个入口复现。
     */
    public static boolean debugClick(int x, int z) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!placementActive(minecraft)) {
            LOGGER.info("[worldbox] 放置预览 单击未接管（不在选点模式 / 开着界面 / 过渡中）");
            return false;
        }
        SetupClientState.setHover(x, z);
        movePreview(x, z);
        return true;
    }

    /**
     * 放置读数：{@code 放置 选点=是 预览=是 落点=(64,72) 合法=是 城数=0 部落数=0 建议落点=(512,512)}。
     * {@code 建议落点} 给场景脚本用：从当前栅格中心往外扫第一个 {@code reasonAt == OK} 的格，
     * 直接喂给 {@code /worldbox view place click x z} + {@code confirm} 就能落城；挑不到打 {@code (无)}。
     */
    public static String debugLine() {
        SimSnapshot snapshot = SimClientState.snapshot();
        int cities = snapshot == null ? -1 : snapshot.cities().size();
        int polities = snapshot == null ? -1 : snapshot.polities().size();
        return String.format(java.util.Locale.ROOT,
                "放置 选点=%s 预览=%s 落点=(%d,%d) 合法=%s 城数=%d 部落数=%d 建议落点=%s",
                SetupClientState.selecting() ? "是" : "否",
                PlacementConfirm.previewing() ? "是" : "否",
                PlacementConfirm.x(), PlacementConfirm.z(),
                PlacementConfirm.previewing() && PlacementConfirm.legal() ? "是" : "否",
                cities, polities, suggestText());
    }

    private static String suggestText() {
        int[] spot = suggestSpot();
        return spot == null ? "(无)" : "(" + spot[0] + "," + spot[1] + ")";
    }

    /**
     * 就近取一个确定合法的落点：从栅格中心格开始按切比雪夫圈一层层往外扫，
     * 第一格 {@code reasonAt == OK} 的采样格中心就是答案。没有栅格 / 全盘不合法返回 {@code null}。
     * 纯只读，不进任何状态（{@link PlacementConfirm} 一概不碰）。
     */
    public static int[] suggestSpot() {
        SetupGridPayload grid = SetupClientState.grid();
        if (grid == null || grid.step() <= 0) {
            return null;
        }
        int width = grid.width();
        if (width <= 0) {
            return null;
        }
        int center = width / 2;
        for (int radius = 0; radius < width; radius++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue; // 只扫这一圈的外圈，里圈上一轮已经看过
                    }
                    int gx = center + dx;
                    int gz = center + dz;
                    if (gx < 0 || gz < 0 || gx >= width || gz >= width) {
                        continue;
                    }
                    int x = gx * grid.step() + grid.step() / 2;
                    int z = gz * grid.step() + grid.step() / 2;
                    if (PlacementOverlay.reasonAt(x, z) == SetupSites.Reason.OK) {
                        return new int[] { x, z };
                    }
                }
            }
        }
        return null;
    }
}
