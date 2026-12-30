package com.yumo233.worldbox.client;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.OceanGenGate;

import net.irisshaders.iris.api.v0.IrisApi;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 通过可选的 Iris 公共 API 读取当前光影包和影子通道状态。
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class IrisCompat {

    /** 每 20 client tick（约 1 秒）刷新一次光影状态，足够进 / 出光影包。 */
    static final int REFRESH_INTERVAL_TICKS = 20;

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-iris");

    /** 单测注入探针：生产路径绝不走这里；测试不加载 Minecraft / NeoForge / Iris 类。 */
    interface Probe {
        boolean irisLoaded();
        boolean shaderPackInUse();
        boolean renderingShadowPass();
    }

    enum ProductionProbe implements Probe {
        INSTANCE;

        @Override
        public boolean irisLoaded() {
            return ModList.get().isLoaded("iris");
        }

        @Override
        public boolean shaderPackInUse() {
            return IrisApi.getInstance().isShaderPackInUse();
        }

        @Override
        public boolean renderingShadowPass() {
            return IrisApi.getInstance().isRenderingShadowPass();
        }
    }

    private static final AtomicLong terrainPassThroughCalls = new AtomicLong();
    private static volatile Probe probe;
    private static volatile boolean irisLoaded;
    private static volatile boolean shaderPackInUse;
    private static volatile boolean stateLogged;
    private static int tickCounter;

    private IrisCompat() {
    }

    /** 当前场景是否有成功加载的光影包。 */
    public static boolean active() {
        return shaderPackInUse;
    }

    public static boolean irisLoaded() {
        return irisLoaded;
    }

    /** 逐次查询，影子渲染会在同一帧内开始和结束。 */
    public static boolean shadowPass() {
        try {
            Probe current = currentProbe();
            return current.irisLoaded() && current.renderingShadowPass();
        } catch (LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        refreshForRender();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY
                || event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            refreshForRender();
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick();
    }

    static void tick() {
        if (tickCounter > 0) {
            tickCounter--;
            return;
        }
        tickCounter = REFRESH_INTERVAL_TICKS - 1;
        refreshForRender();
        // 保留盘外原版海洋环带生成的客户端 tick 采样周期。
        OceanGenGate.setShadersActive(active());
    }

    public static void refreshForRender() {
        boolean loaded = false;
        boolean inUse = false;
        try {
            Probe current = currentProbe();
            loaded = current.irisLoaded();
            // 只在 Iris 真的在时才调 API：没装 Iris 或 API 抛错（NoClassDefFoundError / 运行时异常）一律回落 false。
            if (loaded) {
                inUse = current.shaderPackInUse();
            }
        } catch (Throwable ignored) {
            loaded = false;
            inUse = false;
        }
        boolean prevLoaded = irisLoaded;
        boolean prevInUse = shaderPackInUse;
        irisLoaded = loaded;
        shaderPackInUse = inUse;
        if (!stateLogged || loaded != prevLoaded || inUse != prevInUse) {
            stateLogged = true;
            LOGGER.info("[iris-compat] irisLoaded={} shaderPackInUse={} active={}", loaded, inUse, inUse);
        }
        if (!inUse) {
            terrainPassThroughCalls.set(0);
        }
    }

    private static Probe currentProbe() {
        return probe != null ? probe : ProductionProbe.INSTANCE;
    }

    /** 光影启用时 {@link com.yumo233.worldbox.mixin.LevelRendererMixin} 放行原版地形层，这里累计并周期性留痕。 */
    public static void noteTerrainPassThrough() {
        long calls = terrainPassThroughCalls.incrementAndGet();
        if (calls == 1 || calls % 2000 == 0) {
            LOGGER.info("[iris-compat] terrain pass-through layers={}: renderSectionLayer 未 cancel，原版地形交给 Iris", calls);
        }
    }

    /** 测试用：注入假探针并复位缓存 / 计数器。传 null 表示回到生产探测。 */
    static void setProbeForTest(Probe testProbe) {
        probe = testProbe;
        irisLoaded = false;
        shaderPackInUse = false;
        stateLogged = false;
        terrainPassThroughCalls.set(0);
        tickCounter = 0;
    }
}
