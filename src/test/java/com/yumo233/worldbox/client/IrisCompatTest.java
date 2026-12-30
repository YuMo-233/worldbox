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
 * Iris 可选加载、tick 采样和渲染期间的状态切换。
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
    void renderingRefreshFollowsEachSuccessfulPipelineAndItsReload() {
        CountingProbe probe = new CountingProbe();
        IrisCompat.setProbeForTest(probe);
        IrisCompat.refreshForRender();
        assertFalse(IrisCompat.active());
        assertEquals(0, probe.packCalls);

        probe.irisLoaded = true;
        IrisCompat.refreshForRender();
        assertTrue(IrisCompat.irisLoaded());
        assertFalse(IrisCompat.active());

        probe.shaderPackInUse = true;
        IrisCompat.refreshForRender();
        assertTrue(IrisCompat.active());

        // 活跃包换成另一份成功编译的包时，公开 API 仍只报告当前在使用。
        IrisCompat.refreshForRender();
        assertTrue(IrisCompat.active());
        probe.shaderPackInUse = false;
        IrisCompat.refreshForRender();
        assertFalse(IrisCompat.active());
        probe.shaderPackInUse = true;
        IrisCompat.refreshForRender();
        assertTrue(IrisCompat.active());

        probe.shaderPackInUse = false;
        IrisCompat.refreshForRender();
        assertFalse(IrisCompat.active());
        probe.irisLoaded = false;
        IrisCompat.refreshForRender();
        assertFalse(IrisCompat.irisLoaded());
        assertEquals(6, probe.packCalls);
    }

    @Test
    void shadowPassChecksTheCurrentInvocationAndSkipsAbsentApi() {
        CountingProbe probe = new CountingProbe();
        IrisCompat.setProbeForTest(probe);
        assertFalse(IrisCompat.shadowPass());
        assertEquals(0, probe.shadowCalls);

        probe.irisLoaded = true;
        probe.shadowPass = true;
        assertTrue(IrisCompat.shadowPass());
        probe.shadowPass = false;
        assertFalse(IrisCompat.shadowPass());
        probe.packThrowsError = true;
        assertFalse(IrisCompat.shadowPass());
        assertEquals(3, probe.shadowCalls);
    }

    @Test
    void productionSourceUsesModListGuardAndIrisApi() throws IOException {
        String source = Files.readString(Path.of("src/main/java/com/yumo233/worldbox/client/IrisCompat.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("ModList.get().isLoaded(\"iris\")"));
        assertTrue(source.contains("IrisApi.getInstance().isShaderPackInUse()"));
        assertTrue(source.contains("IrisApi.getInstance().isRenderingShadowPass()"));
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

    @Test
    void standardWorldLayersSubmitBeforeThePackFinalizes() throws IOException {
        Path client = Path.of("src/main/java/com/yumo233/worldbox/client");
        String stages = Files.readString(client.resolve("FarTerrainRenderer.java"));
        int shadow = stages.indexOf("if (IrisCompat.shadowPass()) return;");
        int terrain = stages.indexOf("if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS)");
        int water = stages.indexOf("if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS)");
        int entities = stages.indexOf("IrisSceneRenderer.draw(event)");
        assertTrue(shadow >= 0 && shadow < terrain && terrain < water && water < entities);
        assertTrue(stages.substring(terrain, water).contains("FarTerrainClient.drawWithIris(event, false)"));
        assertTrue(stages.substring(water, entities).contains("FarTerrainClient.drawWithIris(event, true)"));
        assertTrue(stages.indexOf("SandboxPixelRenderer.render(event)") > entities);

        String scene = Files.readString(client.resolve("render/IrisSceneRenderer.java"));
        assertTrue(scene.contains("FarSpriteRenderer.frameWithIris(event, scene)"));
        assertTrue(scene.contains("ResidentRenderer.frameWithIris(event, scene)"));
        assertTrue(scene.contains("RenderType.entityCutoutNoCull(texture, false)"));
        assertTrue(scene.contains("RenderType.entityTranslucentEmissive(WHITE, false)"));
        assertTrue(scene.contains("scene.buffers.endBatch()"));
        assertFalse(scene.contains("bindWrite("));

        String buildings = Files.readString(client.resolve("render/BuildGrowthLayer.java"));
        assertTrue(buildings.contains("iris ? RenderLevelStageEvent.Stage.AFTER_PARTICLES"));
        assertTrue(buildings.contains("IrisSceneRenderer.drawGrowth(event, geo.toGeometry()"));
    }

    static final class CountingProbe implements IrisCompat.Probe {
        boolean irisLoaded;
        boolean shaderPackInUse;
        boolean packThrows;
        boolean packThrowsError;
        boolean shadowPass;
        int loadCalls;
        int packCalls;
        int shadowCalls;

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

        @Override
        public boolean renderingShadowPass() {
            shadowCalls++;
            if (packThrowsError) throw new NoClassDefFoundError("net.irisshaders.iris.api.v0.IrisApi");
            return shadowPass;
        }
    }
}
