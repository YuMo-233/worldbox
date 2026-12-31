package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** 检查领土使用本帧世界深度的接线。遮挡数值和画面另外核验。 */
class IrisTerritoryWorldDepthTest {
    private static final Path SOURCE = Path.of(
            "src/main/java/com/yumo233/worldbox/client/ui/IrisTerritoryOverlay.java");

    @Test
    void rendersWorldGeometryWithTheEventViewAndMainDepth() throws IOException {
        String source = Files.readString(SOURCE);
        assertTrue(source.contains("Stage.AFTER_LEVEL"));
        assertTrue(source.contains("NeoForge.EVENT_BUS.register(IrisTerritoryOverlay.class)"));
        assertTrue(source.contains("RenderType.debugStructureQuads()"));
        int bindMain = source.indexOf("minecraft.getMainRenderTarget().bindWrite(true)");
        int setState = source.indexOf("TERRITORY.setupRenderState()", bindMain);
        int draw = source.indexOf("buffer.drawWithShader(modelView, event.getProjectionMatrix()", setState);
        int clear = source.indexOf("TERRITORY.clearRenderState()", draw);
        assertTrue(bindMain >= 0 && setState > bindMain && draw > setState && clear > draw);
        assertTrue(source.contains("new Matrix4f(event.getModelViewMatrix())"));
        assertTrue(source.contains("event.getCamera().getPosition()"));
        assertFalse(source.contains("glReadPixels"));
        assertFalse(source.contains("RegisterGuiLayersEvent"));
    }

    @Test
    void retainsTheFeatureSwitchAndItsViewModes() throws IOException {
        String source = Files.readString(SOURCE);
        assertTrue(source.contains("IrisCompat.active()"));
        assertTrue(source.contains("Config.IRIS_TERRITORY_SCREEN_SPACE.get()"));
        assertTrue(source.contains("snapshot.territory()"));
        assertTrue(source.contains("minecraft.screen != null"));
        assertTrue(source.contains("ViewState.get().progress() >= 0.5F"));
        assertTrue(source.contains("overview ? claim.artGeometry() : claim.outlineGeometry()"));
        assertTrue(source.contains("[iris-territory] screen=true"));
    }

    @Test
    void skipsTheClaimAndReleasesBuffersBeforeTheFirstCity() throws IOException {
        String source = Files.readString(SOURCE);
        int emptyBoard = source.indexOf("snapshot.cities().isEmpty()");
        int release = source.indexOf("release();", emptyBoard);
        int exit = source.indexOf("return;", release);
        int claim = source.indexOf("TerritoryOverlayRenderer.claimFor(");
        assertTrue(emptyBoard >= 0 && release > emptyBoard && exit > release && claim > exit);
    }

    @Test
    void geometryCannotOutliveItsWorldOrRenderedSurface() throws IOException {
        String claimSource = Files.readString(SOURCE.resolveSibling("TerritoryOverlayRenderer.java"));
        assertTrue(claimSource.contains("VoxelSurface surface = FarTerrainClient.renderedSurface()"));
        assertTrue(claimSource.contains("irisClaimLevel == level && irisClaimSurface == surface"));
        assertTrue(claimSource.contains("if (sameGround && signature == irisClaimSignature)"));
        assertTrue(claimSource.contains("if (sameGround && now - irisClaimAtMillis < rebuildIntervalMillis())"));
        assertTrue(Files.readString(SOURCE).contains("onLevelUnload(LevelEvent.Unload event)"));
    }
}
