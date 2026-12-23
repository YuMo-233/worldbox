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
    private static volatile int waterParticlesOverride = -1;
    private static volatile int dustParticlesOverride = -1;
    private static volatile int sparkParticlesOverride = -1;
    private static volatile int godRaysOverride = -1;
    private static volatile int shockTestOverride = -1;
    /** 后期总开关：-1=默认（开），0=整帧不画后期链，1=强制画。场景对照组用。 */
    private static volatile int postFxOverride = -1;
    /** 诊断探针：-1=关，1=整帧染洋红（判定后期输出有没有真的上屏）。 */
    private static volatile int probeOverride = -1;
    private static volatile int waterfallOverride = -1;
    private static volatile int waterfallParticlesOverride = -1;
    private static volatile int lodWaterOverride = -1;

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

    public static void setWaterParticles(boolean on) {
        waterParticlesOverride = on ? 1 : 0;
    }

    public static void setDustParticles(boolean on) {
        dustParticlesOverride = on ? 1 : 0;
    }

    public static void setSparkParticles(boolean on) {
        sparkParticlesOverride = on ? 1 : 0;
    }

    public static void setGodRays(boolean on) {
        godRaysOverride = on ? 1 : 0;
    }

    /** 验证口：强制交战冲击白色暗角（只给场景拍对照帧用，不影响事件驱动）。 */
    public static void setShockTest(boolean on) {
        shockTestOverride = on ? 1 : 0;
    }
    /** 验证口：auto = 跟随交战事件（与 -1 同义，场景拍完对照帧后恢复用）。 */
    public static void setShockTestAuto() {
        shockTestOverride = -1;
    }
    /** 后期总开关：关=PostFxLayer 整帧不画后期链（同机位同帧拍「后期关」基线用）。 */
    public static void setPostFx(boolean on) {
        postFxOverride = on ? 1 : 0;
    }
    /** 诊断探针：1=整帧染洋红，判定后期输出有没有真的上屏。 */
    public static void setProbe(boolean on) {
        probeOverride = on ? 1 : 0;
    }

    public static void setWaterfall(boolean on) {
        waterfallOverride = on ? 1 : 0;
    }

    /** 验证口：强制瀑布粒子层开关（只给场景拍对照帧用，不影响事件驱动）。 */
    public static void setWaterfallParticles(boolean on) {
        waterfallParticlesOverride = on ? 1 : 0;
    }

    /** Item 522：LOD 水面材质总开关（场景对照组用，默认看配置）。 */
    public static void setLodWater(boolean on) {
        lodWaterOverride = on ? 1 : 0;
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
        waterParticlesOverride = -1;
        dustParticlesOverride = -1;
        sparkParticlesOverride = -1;
        godRaysOverride = -1;
        shockTestOverride = -1;
        postFxOverride = -1;
        probeOverride = -1;
        waterfallOverride = -1;
        waterfallParticlesOverride = -1;
        lodWaterOverride = -1;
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

    /** Item 522：LOD 水面材质总开关（默认看配置，开）。 */
    public static boolean lodWater() {
        return lodWaterOverride >= 0 ? lodWaterOverride == 1 : Config.SANDBOX_LOD_WATER.get();
    }

    /** Item 522：城市倒影强度（0~1）。 */
    public static double reflectionStrength() {
        double v = Config.SANDBOX_REFLECTION_STRENGTH.get();
        return clamp(v, 0.0, 1.0);
    }

    public static boolean waterFoam() {
        boolean on = foamOverride >= 0 ? foamOverride == 1 : Config.SANDBOX_WATER_FOAM.get();
        return on && quality() >= QUALITY_HIGH;
    }

    /** 世界域边缘水幕瀑布开关（默认看配置 {@link Config#SANDBOX_WATERFALL}）。 */
    public static boolean waterfall() {
        return waterfallOverride >= 0 ? waterfallOverride == 1 : Config.SANDBOX_WATERFALL.get();
    }

    /** 世界域边缘瀑布粒子层开关（默认看配置 {@link Config#SANDBOX_WATERFALL_PARTICLES}，还要求水幕开）。 */
    public static boolean waterfallParticles() {
        return waterfallParticlesOverride >= 0 ? waterfallParticlesOverride == 1 : Config.SANDBOX_WATERFALL_PARTICLES.get();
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

    /** Item 384 Phase C：水体浪缘水花（默认关）。 */
    public static boolean waterParticles() {
        return waterParticlesOverride >= 0 ? waterParticlesOverride == 1 : Config.SANDBOX_FX_WATER_PARTICLES.get();
    }

    /** Item 384 Phase C：浮尘微粒（默认关）。 */
    public static boolean dustParticles() {
        return dustParticlesOverride >= 0 ? dustParticlesOverride == 1 : Config.SANDBOX_FX_DUST_PARTICLES.get();
    }

    /** Item 384 Phase C：交战命中火花（默认关）。 */
    public static boolean sparkParticles() {
        return sparkParticlesOverride >= 0 ? sparkParticlesOverride == 1 : Config.SANDBOX_FX_SPARK_PARTICLES.get();
    }

    /** Item 384 Phase C：体积光（默认关）。 */
    public static boolean godRays() {
        return godRaysOverride >= 0 ? godRaysOverride == 1 : Config.SANDBOX_FX_GOD_RAYS.get();
    }

    /** 验证口：-1 = 跟交战事件走，0 / 1 = 强制关 / 开（场景拍对照帧用）。 */
    public static int shockTest() {
        return shockTestOverride;
    }
    /** 后期总开关：false = 整帧不画后期链。 */
    public static boolean postFxEnabled() {
        return postFxOverride != 0;
    }
    /** 诊断探针：true = 整帧染洋红。 */
    public static boolean probe() {
        return probeOverride == 1;
    }

    public static String statusLine() {
        int q = quality();
        String qName = q >= QUALITY_HIGH ? "high" : (q >= QUALITY_MID ? "mid" : "low");
        return String.format(java.util.Locale.ROOT,
                "fx status quality=%s(%d) parallax=%.5f ripple=%d depth=%d foam=%d haze=%d cloud=%d tint=%d tonemap=%d dof=%d pwater=%d pdust=%d pspark=%d rays=%d waterfall=%d wpart=%d",
                qName, q, parallax(), waterRipple() ? 1 : 0, waterDepth() ? 1 : 0, waterFoam() ? 1 : 0,
                atmosHaze() ? 1 : 0, atmosCloudShadow() ? 1 : 0, atmosTimeTint() ? 1 : 0,
                postTonemap() ? 1 : 0, postDof() ? 1 : 0,
                waterParticles() ? 1 : 0, dustParticles() ? 1 : 0, sparkParticles() ? 1 : 0, godRays() ? 1 : 0, waterfall() ? 1 : 0,
                waterfallParticles() ? 1 : 0);
    }

    private static double clamp(double value, double min, double max) {
        if (Double.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
