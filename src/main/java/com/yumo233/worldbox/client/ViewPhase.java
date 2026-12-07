package com.yumo233.worldbox.client;

import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 「当前视角段是什么」的唯一出口（ADR 0016）。
 *
 * <p>操控分层只有一个判据：状态机的 {@link ViewState#phase()}。抓不抓鼠标
 * （{@code MouseHandlerMixin}）、画不画准星（{@code GuiMixin}）、左右键归谁
 * （{@code SandboxInputHandler}）、朝向钉不钉 90°（{@code SandboxCameraController}）
 * 全部问这里，谁也不许再自己写一套高度阈值——三处各写一套是 Item 64 对不上的根子。</p>
 *
 * <p>两段之外（别的维度 / 还没进世界）一律按近景段处理：原版行为。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ViewPhase {

    private ViewPhase() {
    }

    /** 在沙盘维度里（视角段可能有意义）。 */
    public static boolean inSandbox(Minecraft minecraft) {
        return minecraft != null && minecraft.level != null && SandboxDimension.isSandbox(minecraft.level);
    }

    /** 俯瞰段：鼠标自由、不画准星、左键拖画面、相机钉 90°、锁 yaw。 */
    public static boolean overview(Minecraft minecraft) {
        return inSandbox(minecraft) && ViewState.get().phase() == ViewState.Phase.OVERVIEW;
    }

    /** 近景段：抓鼠标、画准星、左右键与抬头低头全交还原版。 */
    public static boolean near(Minecraft minecraft) {
        return inSandbox(minecraft) && ViewState.get().phase() == ViewState.Phase.NEAR;
    }

    /** 日志用的一句话：{@code OVERVIEW} / {@code NEAR} / {@code OVERVIEW(渐变中)} / {@code OUTSIDE}。 */
    public static String describe(Minecraft minecraft) {
        if (!inSandbox(minecraft)) {
            return "OUTSIDE";
        }
        ViewState state = ViewState.get();
        String name = state.phase().name();
        return state.transitioning() ? name + "(渐变中)" : name;
    }
}
