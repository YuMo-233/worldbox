package com.yumo233.worldbox.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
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
 * <p>工具箱可能已展开。与原版按钮重叠时，本帧优先保留暂停菜单的显示和命中。</p>
 *
 * <p>点一下跟游戏里是同一条路：命中框与 GodPanel#tap 完全同一套，命中就把这一下吃掉
 * （不取消的话原版暂停菜单会同时响应）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GodPanelPauseOverlay {
    private static boolean drawn;
    private static boolean logged;

    private GodPanelPauseOverlay() {}

    public static boolean drawn() { return drawn; }

    /** 原版暂停界面画完之后补画上帝面板文档（Esc 暂停菜单）。 */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        drawn = false;
        if (!(event.getScreen() instanceof PauseScreen pause)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        Document doc = GodPanel.document();
        if (snapshot == null || !snapshot.hud() || doc == null || !GodPanel.visible()) {
            return;
        }
        var bounds = EndingHud.toBox(doc.getElementById("god").getBoundingClientRect());
        if (bounds == null) return;
        for (var child : pause.children()) {
            if (child instanceof AbstractWidget button && button.visible
                    && bounds.overlaps(new GodPanelLayout.Box(AuiHud.toLayout(button.getX()),
                            AuiHud.toLayout(button.getY()), AuiHud.toLayout(button.getWidth()),
                            AuiHud.toLayout(button.getHeight())))) return;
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
