package com.yumo233.worldbox.client;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * 「当前活着的垂直 fov」——世界投影矩阵真正在用的那个角，每帧从
 * {@link ViewportEvent.ComputeFov} 抓一份。
 *
 * <p>为什么不读 {@code options.fov()}：旁观者（沙盘里玩家就是旁观模式）飞行时原版把 fov
 * 乘 1.1（{@code AbstractClientPlayer#getFieldOfViewModifier}），配置写 70°、实际投影
 * 77°。平移 / 正交半高拿配置值算会差 1.14 倍：拖 200 px 只走 176 px（Item 64 实测）。
 * 所以凡是「按当前视野换算世界尺寸」的地方都问这里，不许再读配置值。</p>
 *
 * <p>只认 {@code usedConfiguredFov == true} 的事件：{@code GameRenderer#renderLevel} 用
 * {@code getFov(camera, partialTick, true)} 建世界投影矩阵，事件在同一帧里排在
 * {@code getProjectionMatrix} 之前；手部渲染那次 {@code getFov(camera, partialTick, false)}
 * 自带 {@code usedConfiguredFov = false}，不是世界投影，丢掉（否则每帧末尾会把活值冲掉）。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class LiveFov {

    /** 事件还没来过时的兜底：原版默认 fov。 */
    public static final double FALLBACK = 70.0;

    private static volatile double fovY = FALLBACK;
    private static volatile boolean captured;

    private LiveFov() {
    }

    @SubscribeEvent
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov()) {
            return;
        }
        double value = event.getFOV();
        if (!(value > 0.0) || !Double.isFinite(value)) {
            return;
        }
        fovY = value;
        captured = true;
    }

    /** 当前活 fov（度）；事件还没来过时按配置值。 */
    public static double fovY(Minecraft minecraft) {
        if (captured) {
            return fovY;
        }
        return minecraft == null ? FALLBACK : minecraft.options.fov().get();
    }

    /** 同上，自己取单例。 */
    public static double fovY() {
        return fovY(Minecraft.getInstance());
    }

    /** 这一帧是不是已经抓到过事件（调试打印用）。 */
    public static boolean captured() {
        return captured;
    }

    /** 换维度 / 重进世界时复位，别把上一个世界的值带过去。 */
    public static void reset() {
        fovY = FALLBACK;
        captured = false;
    }
}
