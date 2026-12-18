package com.yumo233.worldbox.client;

import com.yumo233.worldbox.Config;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 沙盘俯瞰画面质感（Item 384 Phase A）的开关层：<b>配置默认值 + 客户端运行期覆盖</b>。
 *
 * <p>默认值全部关闭（旧场景零回归）；{@code /worldbox view fx ...} 可在同一次运行里
 * 切换开关并立刻重拍对照图，不需要重开客户端。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ViewFx {
    public static final int QUALITY_LOW = 0;
    public static final int QUALITY_MID = 1;
    public static final int QUALITY_HIGH = 2;
    public static final double PARALLAX_MIN = 0.0;
    public static final double PARALLAX_MAX = 0.0020;

    private static volatile double parallaxOverride = Double.NaN;
    private static volatile int rippleOverride = -1;
    private static volatile int depthOverride = -1;
    private static volatile int foamOverride = -1;
    private static volatile int qualityOverride = -1;

    private ViewFx() {
    }

    public static void setParallax(double value) {
        parallaxOverride = clamp(value, PARALLAX_MIN, PARALLAX_MAX);
    }

    public static void setRipple(boolean on) {
        rippleOverride = on ? 1 : 0;
    }

    public static void setDepth(boolean on) {
        depthOverride = on ? 1 : 0;
    }

    public static void setFoam(boolean on) {
        foamOverride = on ? 1 : 0;
    }

    public static void setQuality(int value) {
        qualityOverride = Math.max(QUALITY_LOW, Math.min(QUALITY_HIGH, value));
    }

    public static void resetOverrides() {
        parallaxOverride = Double.NaN;
        rippleOverride = -1;
        depthOverride = -1;
        foamOverride = -1;
        qualityOverride = -1;
    }

    public static double parallax() {
        double value = Double.isNaN(parallaxOverride)
                ? Config.SANDBOX_VIEW_PARALLAX.get() : parallaxOverride;
        return clamp(value, PARALLAX_MIN, PARALLAX_MAX);
    }

    public static int quality() {
        int value = qualityOverride >= 0 ? qualityOverride : Config.SANDBOX_QUALITY.get();
        return Math.max(QUALITY_LOW, Math.min(QUALITY_HIGH, value));
    }

    public static boolean waterRipple() {
        boolean on = rippleOverride >= 0 ? rippleOverride == 1 : Config.SANDBOX_WATER_RIPPLE.get();
        return on && quality() >= QUALITY_MID;
    }

    public static boolean waterDepth() {
        return depthOverride >= 0 ? depthOverride == 1 : Config.SANDBOX_WATER_DEPTH.get();
    }

    public static boolean waterFoam() {
        boolean on = foamOverride >= 0 ? foamOverride == 1 : Config.SANDBOX_WATER_FOAM.get();
        return on && quality() >= QUALITY_HIGH;
    }

    public static String statusLine() {
        int q = quality();
        String qName = q >= QUALITY_HIGH ? "high" : (q >= QUALITY_MID ? "mid" : "low");
        return String.format(java.util.Locale.ROOT,
                "fx status quality=%s(%d) parallax=%.5f ripple=%d depth=%d foam=%d",
                qName, q, parallax(), waterRipple() ? 1 : 0, waterDepth() ? 1 : 0, waterFoam() ? 1 : 0);
    }

    private static double clamp(double value, double min, double max) {
        if (Double.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
