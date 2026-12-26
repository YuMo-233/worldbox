package com.yumo233.worldbox.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;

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
 * 暂停菜单里的显示设置栏（Item 249 的 Esc 入口）。
 *
 * <p>为什么要单独一个类：AUI 的平面文档只在「没开任何界面」时由它自己的绘制钩子落屏
 * （AUI 对原生界面只合成 reloadPersistent 的文档，上帝面板不是 persistent），
 * 所以开了 Esc 之后上帝面板的文档活着、但没人画。这里在原版暂停界面画完之后
 * 直接把同一份文档画上去：绘制入口用 {@link Base#drawOverlayDocument}，它自己负责
 * 文档上下文、视口缩放与裁剪，跟 AUI 自己合成时走同一条路。</p>
 *
 * <p>落点会平移：普通状态面板在底部居中，正好压住居中的暂停菜单按钮，所以暂停时
 * {@link GodPanel#applyPlacement} 把面板挪到视口左上，设置栏与命中框一起走，
 * 既避开暂停按钮、又保留设置栏的可点性（门禁 G532 的 5 个命中框随行）。</p>
 *
 * <p>点一下跟游戏里是同一条路：命中框与 GodPanel#tap 完全同一套，命中就把这一下吃掉
 * （不取消的话原版暂停菜单会同时响应）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GodPanelPauseOverlay {
    private static boolean drawn;
    private static boolean logged;

   private GodPanelPauseOverlay() {}

    /** 当前是否在原版暂停界面（暂停时上帝面板要挪开，见 GodPanel#applyPlacement）。 */
    public static boolean isPauseScreen() {
        return Minecraft.getInstance().screen instanceof PauseScreen;
    }

    /** 原版暂停界面画完之后补画上帝面板文档（Esc 暂停菜单）。 */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof PauseScreen)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        Document doc = GodPanel.document();
        drawn = false;
        if (snapshot == null || !snapshot.hud() || doc == null) {
            return;
        }
        // 原生界面走的是 AUI 合成里的先提交已排队绘制、再清一次深度这一步：
        // 暂停界面画完的几何还在缓冲里，不提交就画会把面板夹在旧深度后面。
        Base.commitDraws();
        AuiServices.render().clearDepthBuffer();
        Base.drawOverlayDocument(event.getGuiGraphics().pose(), doc);
        drawn = true;
        if (!logged) {
            logged = true;
            WorldBoxMod.LOGGER.info("[worldbox] [godpanel] pause=shown god={}", snapshot.godAllowed());
        }
    }

    /** 暂停菜单里点在面板上的左键：交给上帝面板同一套命中框，命中就吃掉这一下。 */
    @SubscribeEvent
    public static void onMouseButtonPressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!drawn || !(event.getScreen() instanceof PauseScreen) || event.getButton() != 0) {
            return;
        }
        if (GodPanel.tap(event.getMouseX(), event.getMouseY())) {
            event.setCanceled(true);
        }
    }
}
