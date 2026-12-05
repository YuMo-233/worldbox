package com.yumo233.worldbox.client;

import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * 纯俯瞰段把相机锁成 90° 正俯（工单 §5）。
 *
 * <p>每帧 {@link RenderFrameEvent.Pre}（在 {@code GameRenderer.render} 之前）把玩家
 * {@code xRot} 和上一帧插值用的 {@code xRotO} 一起写成 90°，鼠标上下推不动、横向 yaw
 * 照常转地图。投影本身走 {@code GameRendererMixin}，这里只碰玩家朝向，不改判定层
 * （{@link ViewState#overviewCameraLocked()} 是派生值）。</p>
 *
 * <p>往近景切时 {@code overviewCameraLocked()} 立刻变 false，停止强制；不把视角改回去，
 * 玩家可以自由抬头。{@code player == null}（还没进世界 / 界面切换中）直接跳过。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class OverviewCameraLock {

    private static final float LOCKED_X_ROT = 90.0F;

    private OverviewCameraLock() {
    }

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (!ViewState.get().overviewCameraLocked()) {
            return;
        }
        player.setXRot(LOCKED_X_ROT);
        // 防渲染插值在 90° 附近抖：上一帧角度也钉死
        player.xRotO = LOCKED_X_ROT;
    }
}
