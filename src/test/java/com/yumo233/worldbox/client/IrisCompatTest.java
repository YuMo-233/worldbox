package com.yumo233.worldbox.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 384：Iris 兼容开关的「无 Iris 回落」与「缓存周期」单测。
 *
 * <p>测试classpath 看不到 Minecraft / NeoForge，Iris 也不在依赖里，所以这里一律注入 {@link IrisCompat.Probe}，
 * 生产探测（ModList / IrisApi）只由源码钉死测试保证接线正确。</p>
 */
class IrisCompatTest {

    @AfterEach
    void restoreProductionProbe() {
        IrisCompat.setProbeForTest(null);
    }

    @Test
    void noIrisFallsBackFalseWithoutCallingApi() {
        CountingProbe probe = new CountingProbe();
        probe.irisLoaded = false;
        IrisCompat.setProbeForTest(probe);

        IrisCompat.tick();

        assertFalse(IrisCompat.active());
        assertFalse(IrisCompat.irisLoaded());
        assertEquals(1, probe.loadCalls);
        assertEquals(0, probe.packCalls);
    }

    @Test
    void apiFailureFallsBackFalse() {
        CountingProbe probe = new CountingProbe();
        probe.irisLoaded = true;
        probe.packThrows = true;
        IrisCompat.setProbeForTest(probe);

        IrisCompat.tick();

        assertFalse(IrisCompat.active());
        assertFalse(IrisCompat.irisLoaded());
        assertEquals(1, probe.loadCalls);
        assertEquals(1, probe.packCalls);
    }

    @Test
    void missingIrisClassFallsBackFalse() {
        CountingProbe probe = new CountingProbe();
        probe.irisLoaded = true;
        probe.packThrowsError = true;
        IrisCompat.setProbeForTest(probe);

        IrisCompat.tick();

        assertFalse(IrisCompat.active());
        assertFalse(IrisCompat.irisLoaded());
    }

    @Test
    void shaderPackInUseTurnsFallbackOn() {
        CountingProbe probe = new CountingProbe();
        probe.irisLoaded = true;
        probe.shaderPackInUse = true;
        IrisCompat.setProbeForTest(probe);

        IrisCompat.tick();

        assertTrue(IrisCompat.active());
        assertTrue(IrisCompat.irisLoaded());
        assertEquals(1, probe.loadCalls);
        assertEquals(1, probe.packCalls);
    }

    @Test
    void stateRefreshesOnlyEveryTwentyTicks() {
        CountingProbe probe = new CountingProbe();
        probe.irisLoaded = true;
        probe.shaderPackInUse = true;
        IrisCompat.setProbeForTest(probe);

        IrisCompat.tick();
        assertTrue(IrisCompat.active());
        for (int i = 0; i < 19; i++) {
            IrisCompat.tick();
            assertTrue(IrisCompat.active(), "第 " + (i + 1) + " 次 tick 不应提前刷新");
        }
        assertEquals(1, probe.loadCalls);

        probe.shaderPackInUse = false;
        IrisCompat.tick();
        assertFalse(IrisCompat.active());
        assertEquals(2, probe.loadCalls);
    }

    @Test
    void productionSourceUsesModListGuardAndIrisApi() throws IOException {
        String source = Files.readString(Path.of("src/main/java/com/yumo233/worldbox/client/IrisCompat.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("ModList.get().isLoaded(\"iris\")"));
        assertTrue(source.contains("IrisApi.getInstance().isShaderPackInUse()"));
        assertTrue(source.contains("catch (Throwable"));
        assertTrue(source.contains("LOGGER.info(\"[iris-compat]"));
    }

    @Test
    void levelRendererMixinHandsTerrainToIrisWhenActive() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/com/yumo233/worldbox/mixin/LevelRendererMixin.java"), StandardCharsets.UTF_8);
        assertTrue(source.contains("if (IrisCompat.active())"));
        assertTrue(source.contains("IrisCompat.noteTerrainPassThrough()"));
    }

    static final class CountingProbe implements IrisCompat.Probe {
        boolean irisLoaded;
        boolean shaderPackInUse;
        boolean packThrows;
        boolean packThrowsError;
        int loadCalls;
        int packCalls;

        @Override
        public boolean irisLoaded() {
            loadCalls++;
            return irisLoaded;
        }

        @Override
        public boolean shaderPackInUse() {
            packCalls++;
            if (packThrows) {
                throw new RuntimeException("iris api boom");
            }
            if (packThrowsError) {
                throw new NoClassDefFoundError("net.irisshaders.iris.api.v0.IrisApi");
            }
            return shaderPackInUse;
        }
    }
}
