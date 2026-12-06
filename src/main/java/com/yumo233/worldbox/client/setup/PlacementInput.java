package com.yumo233.worldbox.client.setup;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.net.PlaceTribePayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 选点模式的鼠标（M6）：左键把悬停格作为部落落点发给服务端。
 *
 * <p>服务端会按同一套规则再复核一次（客户端只是「建议格」，不是权威）。
 * 不在选点模式时完全不管，让 {@code SandboxInputHandler} 继续做城/军队点选。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PlacementInput {

    private PlacementInput() {}

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != InputConstants.PRESS || event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (ViewTransition.active()) {
            // 中心渐变过渡期间输入全部吃掉（ADR 0017）：这个处理口不看 isCanceled，得自己让路
            return;
        }
        if (!SetupClientState.selecting() || !SetupClientState.hasHover()) {
            return;
        }
        String name = minecraft.player == null ? "" : minecraft.player.getGameProfile().getName();
        PacketDistributor.sendToServer(new PlaceTribePayload(
                SetupClientState.hoverX(), SetupClientState.hoverZ(), name));
    }
}
