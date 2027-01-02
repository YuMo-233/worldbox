package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.ui.AiscaffoldBridge;
import com.yumo233.worldbox.client.ui.GodAim;
import com.yumo233.worldbox.client.ui.GodPanel;
import com.yumo233.worldbox.client.ui.GodPanelPauseOverlay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

/** 放置和工具栏只接管自己命中的点击，其余输入交回聊天等已有处理器。 */
@OnlyIn(Dist.CLIENT)
public final class PlacementInjectHook {
    private PlacementInjectHook() {}

    public static void install() {
        AiscaffoldBridge.install("放置和工具栏", PlacementInjectHook::click);
        AiscaffoldBridge.installToolSwipe();
    }

    private static boolean click(double guiX, double guiY, int button) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            // Item 363：开界面时面板挂在原版界面之上（Esc 设置栏 / 背包上的详细面板），
            // 注入点击必须先问面板：鼠标落点正好压着同位置的原版按钮时，Screen.mouseClicked
            // 会被那个隐藏按钮直接吃掉，面板永远收不到这一下。
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    && (minecraft.screen instanceof PauseScreen && GodPanelPauseOverlay.drawn()
                        || minecraft.screen instanceof InventoryScreen)
                    && GodPanel.tap(guiX, guiY)) {
                return true;
            }
            return false;
        }
        if (ViewTransition.active()) {
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && PlacementInput.placementActive(minecraft)) {
            return PlacementInput.handleClick(guiX, guiY, button);
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            // 工具选中时右键放下，其他按钮交回已有处理器。
            return GodAim.tap(minecraft, guiX, guiY, button);
        }
        if (PlacementInput.placementActive(minecraft) && PlacementInput.handleClick(guiX, guiY, button)) {
            return true;
        }
        if (SandboxInputHandler.tapHud(guiX, guiY, false)) {
            return true;
        }
        // 界面先命中。地图短按沿真鼠标的按下和松开路径释放。
        return GodAim.tap(minecraft, guiX, guiY, button);
    }
}
