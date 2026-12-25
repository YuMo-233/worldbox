package com.yumo233.worldbox.client;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.OceanGenGate;

import net.irisshaders.iris.api.v0.IrisApi;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Iris 光影兼容开关（Item 384 P1，Plan A）。
 *
 * <p>本模组远景 / 像素 / 过渡隐藏都建立在自定义全屏 shader 上，和 Iris 的帧缓冲合成不是同一套，
 * 同帧画会撕裂。这里只提供一个<strong>只读状态</strong>：光影包在用时，各自绘层统一退回原版渲染
 * （原版地形由 Iris 接管受光）；关掉光影包即恢复本模全自绘，不需要重启客户端。</p>
 *
 * <p>安全边界：Iris 是可选模组。{@code ModList.isLoaded("iris")} 守卫 + {@code catch Throwable}
 * 兜底，任何一步失败都回落 {@code false}；类静态初始化不依赖 Iris/Minecraft。</p>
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
    }

    private static final AtomicLong terrainPassThroughCalls = new AtomicLong();
    private static volatile Probe probe;
    private static volatile boolean irisLoaded;
    private static volatile boolean shaderPackInUse;
    private static volatile boolean stateLogged;
    private static int tickCounter;

    private IrisCompat() {
    }

    /** 光影包是否正在使用：开 → 自绘层退回原版地形渲染；关 → 恢复本模全自绘。 */
    public static boolean active() {
        return shaderPackInUse;
    }

    public static boolean irisLoaded() {
        return irisLoaded;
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
        refresh();
    }

    static void refresh() {
        boolean loaded = false;
        boolean inUse = false;
        try {
            Probe current = probe != null ? probe : ProductionProbe.INSTANCE;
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
        // Item 428/705：环带海水已改为无条件生成（见 SandboxChunkGenerator）。这个开关留着
        // 只服务光影近景的 LOD 挖除路径（FarTerrainClient），不再管生成。
        OceanGenGate.setShadersActive(inUse);
        if (!stateLogged || loaded != prevLoaded || inUse != prevInUse) {
            stateLogged = true;
            LOGGER.info("[iris-compat] irisLoaded={} shaderPackInUse={} active={}", loaded, inUse, inUse);
        }
        if (!inUse) {
            terrainPassThroughCalls.set(0);
        }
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
