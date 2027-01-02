package com.yumo233.worldbox.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.render.Base;
import com.sighs.apricityui.spi.AuiServices;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 原版背包（E 键）界面上的上帝详细面板（Item 363）。
 *
 * <p>为什么不另起假面板：主人定的口径是「E 键开原版背包，在背包界面上挂一块与俯瞰段一模一样的
 * 详细面板，鼠标点选当前要用的能力」。近景段不再吞 E，原版 {@link InventoryScreen} 自己会开；
 * 而 AUI 的平面文档只在没开任何界面时自画，所以这里照 {@link GodPanelPauseOverlay} 的做法，
 * 在原版背包画完之后把同一份文档补画上去，并把面板上的左键送进 {@link GodPanel#tap}。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GodPanelInventoryOverlay {
    private static boolean drawn;
    private static boolean logged;

    private GodPanelInventoryOverlay() {}

    /** 原版背包界面画完之后补画上帝详细面板（Item 363）。 */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        drawn = false;
        if (!(event.getScreen() instanceof InventoryScreen)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud() || !GodPanel.inventoryPanelActive()) {
            return;
        }
        Document doc = GodPanel.document();
        if (doc == null) {
            return;
        }
        // 跟 AUI 合成同一步：先把界面已排队的几何提交、清一次深度，再画叠层文档
        Base.commitDraws();
        AuiServices.render().clearDepthBuffer();
        Base.drawOverlayDocument(event.getGuiGraphics().pose(), doc);
        drawn = true;
        if (!logged) {
            logged = true;
            WorldBoxMod.LOGGER.info("[worldbox] [godpanel] inventory=shown god={}", snapshot.godAllowed());
        }
    }

    /** 背包里的详细面板上按下左键：交给上帝面板同一套命中框，命中就吃掉这一下（背包别跟着响应）。 */
    @SubscribeEvent
    public static void onMouseButtonPressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!drawn || !(event.getScreen() instanceof InventoryScreen) || event.getButton() != 0) {
            return;
        }
        if (GodPanel.pressTool(event.getMouseX(), event.getMouseY()) || GodPanel.tap(event.getMouseX(), event.getMouseY())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRelease(ScreenEvent.MouseButtonReleased.Pre event) {
        if (event.getScreen() instanceof InventoryScreen && event.getButton() == 0
                && GodPanel.releaseTool(event.getMouseX(), event.getMouseY())) {
            event.setCanceled(true);
        }
    }
}
