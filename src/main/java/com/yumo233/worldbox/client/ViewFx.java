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
    private static volatile int hazeOverride = -1;
    private static volatile int cloudOverride = -1;
    private static volatile int timeTintOverride = -1;
    private static volatile int tonemapOverride = -1;
    private static volatile int dofOverride = -1;
    private static volatile int probeOverride = -1;
    /** 后期总开关：-1=默认（开），0=整帧不画后期链，1=强制画。场景对照组用。 */
    private static volatile int postFxOverride = -1;
    /** 交战冲击强制值：-1=跟随战场脉冲，0=强制 Shock=0，1=强制 Shock=1。场景对照组用。 */
    private static volatile int shockOverride = -1;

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

    public static void setHaze(boolean on) {
        hazeOverride = on ? 1 : 0;
    }

    public static void setCloud(boolean on) {
        cloudOverride = on ? 1 : 0;
    }

    public static void setTimeTint(boolean on) {
        timeTintOverride = on ? 1 : 0;
    }

    public static void setTonemap(boolean on) {
        tonemapOverride = on ? 1 : 0;
    }

    public static void setDof(boolean on) {
        dofOverride = on ? 1 : 0;
    }

    /** 诊断探针：后期链 fragColor 直接吐纯品红，用来判定后期输出是否上屏（默认关）。 */
    public static void setProbe(boolean on) {
        probeOverride = on ? 1 : 0;
    }

    /** 后期总开关：关=PostFxLayer 整帧不画后期链（同机位同帧拍「后期关」基线用）。 */
    public static void setPostFx(boolean on) {
        postFxOverride = on ? 1 : 0;
    }

    /** 交战冲击强制值：-1 跟随战场脉冲，0/1 强制（同帧对照 Shock 本身用）。 */
    public static void setShockOverride(int value) {
        shockOverride = value >= 1 ? 1 : (value == 0 ? 0 : -1);
    }

    public static void resetOverrides() {
        parallaxOverride = Double.NaN;
        rippleOverride = -1;
        depthOverride = -1;
        foamOverride = -1;
        qualityOverride = -1;
        hazeOverride = -1;
        cloudOverride = -1;
        timeTintOverride = -1;
        tonemapOverride = -1;
        dofOverride = -1;
        probeOverride = -1;
        postFxOverride = -1;
        shockOverride = -1;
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

    public static boolean atmosHaze() {
        return hazeOverride >= 0 ? hazeOverride == 1 : Config.SANDBOX_ATMOS_HAZE.get();
    }

    public static boolean atmosCloudShadow() {
        boolean on = cloudOverride >= 0 ? cloudOverride == 1 : Config.SANDBOX_ATMOS_CLOUD_SHADOW.get();
        return on && quality() >= QUALITY_MID;
    }

    public static boolean atmosTimeTint() {
        return timeTintOverride >= 0 ? timeTintOverride == 1 : Config.SANDBOX_ATMOS_TIME_TINT.get();
    }

    public static boolean postTonemap() {
        return tonemapOverride >= 0 ? tonemapOverride == 1 : Config.SANDBOX_POST_TONEMAP.get();
    }

    public static boolean postDof() {
        boolean on = dofOverride >= 0 ? dofOverride == 1 : Config.SANDBOX_POST_DOF.get();
        return on && quality() >= QUALITY_MID;
    }

    public static boolean probe() {
        return probeOverride == 1;
    }

    public static boolean postFxEnabled() {
        return postFxOverride != 0;
    }

    public static int shockOverride() {
        return shockOverride;
    }

    public static String statusLine() {
        int q = quality();
        String qName = q >= QUALITY_HIGH ? "high" : (q >= QUALITY_MID ? "mid" : "low");
        return String.format(java.util.Locale.ROOT,
                "fx status quality=%s(%d) parallax=%.5f ripple=%d depth=%d foam=%d haze=%d cloud=%d tint=%d tonemap=%d dof=%d post=%d shock=%d",
                qName, q, parallax(), waterRipple() ? 1 : 0, waterDepth() ? 1 : 0, waterFoam() ? 1 : 0,
                atmosHaze() ? 1 : 0, atmosCloudShadow() ? 1 : 0, atmosTimeTint() ? 1 : 0,
                postTonemap() ? 1 : 0, postDof() ? 1 : 0, probe() ? 1 : 0,
                postFxEnabled() ? 1 : 0, shockOverride());
    }

    private static double clamp(double value, double min, double max) {
        if (Double.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
