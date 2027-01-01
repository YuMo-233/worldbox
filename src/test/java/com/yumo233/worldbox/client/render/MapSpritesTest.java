package com.yumo233.worldbox.client.render;

import java.util.HashSet;
import javax.imageio.ImageIO;

import com.yumo233.worldbox.sandbox.SurfaceOre;
import com.yumo233.worldbox.sim.CreatureSpecies;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MapSpritesTest {
    @Test void everySpeciesAndExposedOreHasUniqueOpaqueArtWithClearEdges() throws Exception {
        try (var data = getClass().getResourceAsStream("/assets/worldbox/" + MapSprites.ATLAS.getPath())) {
            assertNotNull(data);
            var image = ImageIO.read(data);
            assertEquals(128, image.getWidth());
            assertEquals(128, image.getHeight());
            var tiles = new HashSet<MapSprites.Tile>();
            for (var species : CreatureSpecies.ALL) assertTrue(tiles.add(MapSprites.tile(species)));
            for (var ore : SurfaceOre.values()) assertTrue(tiles.add(MapSprites.tile(ore)));
            var pixels = new HashSet<Integer>();
            for (var tile : tiles) {
                assertNotNull(tile);
                int left = tile.left(), top = tile.top();
                int w = tile.width(), h = tile.height();
                var colors = new HashSet<Integer>();
                boolean grounded = false;
                for (int y = -1; y <= h; y++) {
                    for (int x = -1; x <= w; x++) {
                        int argb = image.getRGB(left + x, top + y);
                        if (argb >>> 24 == 0) continue;
                        assertTrue(x >= 0 && x < w && y >= 0 && y < h, tile.toString());
                        assertEquals(255, argb >>> 24);
                        colors.add(argb);
                        if (y == h - 1) grounded = true;
                    }
                }
                assertTrue(grounded && colors.size() >= 5, tile.toString());
                assertTrue(pixels.add(java.util.Arrays.hashCode(image.getRGB(left, top, w, h, null, 0, w))));
            }
        }
    }

    @Test void oneScaleForAdultsAnimalsAndTheMinimumScreenSize() {
        assertEquals(21, MapSprites.tile(CreatureSpecies.BANDIT).height());
        assertTrue(MapSprites.tile(CreatureSpecies.RAT).height() < MapSprites.tile(CreatureSpecies.WOLF).height());
        for (float density : new float[]{0.5f, 2, 6, 24}) {
            float natural = ResidentRenderer.PERSON_HEIGHT * density;
            float floor = ResidentPresentation.minHeight(density);
            float unit = ResidentPresentation.pixelSize() * density * Math.max(1, floor / natural);
            assertEquals(1.5f * Math.max(natural, floor), 21 * unit, 0.0001f);
        }
    }
}
