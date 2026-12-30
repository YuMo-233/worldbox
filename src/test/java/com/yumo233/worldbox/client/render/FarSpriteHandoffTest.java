package com.yumo233.worldbox.client.render;

import static com.yumo233.worldbox.client.sprite.SpriteMath.CityLod.DOT;
import static com.yumo233.worldbox.client.sprite.SpriteMath.CityLod.PILE;
import static com.yumo233.worldbox.client.sprite.SpriteMath.CityLod.SCATTER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.sprite.SpriteMath.CityLod;

class FarSpriteHandoffTest {
    @Test
    void radiusSixteenTracksZoomInBothProjections() {
        float[] densities = {0.35f, 0.41f, 0.42f, 0.41f, 0.35f, 0.33f, 0.42f, 1.7f, 1.5f, 1.34f, 0.33f};
        List<CityLod> expected = List.of(DOT, DOT, PILE, PILE, PILE, DOT, PILE, SCATTER, SCATTER, PILE, DOT);
        float focalPixels = 600.0f;
        for (boolean ortho : new boolean[] {true, false}) {
            CityLod lod = null;
            for (int i = 0; i < densities.length; i++) {
                float density = ortho ? densities[i] : focalPixels;
                double distance = ortho ? 1.0 : (double) focalPixels / densities[i];
                lod = SpriteMath.cityLod(SpriteMath.projectedDiameterPx(32, distance, density), lod);
                assertEquals(expected.get(i), lod, "ortho=" + ortho + " density=" + densities[i]);
            }
        }
    }

    @Test
    void perspectiveHouseMayBeVisibleBelowTheCityCenterSizingTarget() {
        float focalPixels = 600.0f;
        double centerDistance = (double) focalPixels / 0.3668f;
        float floor = SpriteMath.minScreenBlocks(centerDistance, focalPixels,
                SpriteMath.MIN_HOUSE_SCREEN_PX, SpriteMath.HOUSE_MIN_BLOCKS);
        var houses = SpriteMath.pileHouses(1, 16, floor);
        assertEquals(1, houses.size());
        var house = houses.getFirst();
        double houseDistance = Math.hypot(centerDistance + 2.97, Math.hypot(house.dx(), house.dz()));
        double centerPixels = SpriteMath.projectedDiameterPx(floor, centerDistance, focalPixels);
        double housePixels = SpriteMath.projectedDiameterPx(Math.max(house.blocks(), floor), houseDistance, focalPixels);
        assertTrue(centerPixels >= SpriteMath.MIN_HOUSE_SCREEN_PX);
        assertTrue(housePixels < SpriteMath.MIN_HOUSE_SCREEN_PX);
        assertTrue(SpriteMath.inPixelBand((float) housePixels, SpriteMath.MIN_PIXELS, Float.MAX_VALUE));
    }

    @Test
    void treeBandsMeetAtFourAndTwelveInBothDirections() {
        float icon = SpriteMath.TREE_ICON_MIN_PIXELS;
        float full = SpriteMath.FULL_ART_MIN_PIXELS;
        float[] sizes = {3.99f, 4.0f, 11.99f, 12.0f, 11.99f, 4.0f, 3.99f};
        List<String> expected = List.of("dot", "mini", "mini", "full", "mini", "mini", "dot");
        for (int i = 0; i < sizes.length; i++) {
            var selected = new ArrayList<String>();
            if (SpriteMath.inPixelBand(sizes[i], 0.0f, icon)) selected.add("dot");
            if (SpriteMath.inPixelBand(sizes[i], icon, full)) selected.add("mini");
            if (SpriteMath.inPixelBand(sizes[i], full, Float.MAX_VALUE)) selected.add("full");
            assertEquals(List.of(expected.get(i)), selected, "size=" + sizes[i]);
        }
    }

    @Test
    void nativeModelsReplaceOnlyTheirSpeciesAndOccurrenceForTheCurrentFrame() {
        var sheep = new CreatureDotSource.Dot(127.5f, 72.5f, 0.5f, CreatureDotSource.SHEEP_COLOR, false);
        var wolf = new CreatureDotSource.Dot(127.5f, 72.5f, 0.5f, CreatureDotSource.WOLF_COLOR, true);
        var nextColumn = new CreatureDotSource.Dot(128.5f, 72.5f, 0.5f, CreatureDotSource.SHEEP_COLOR, false);
        var nativeDots = new NativeCreatureDots();

        assertFalse(nativeDots.consume(sheep));
        assertFalse(nativeDots.consume(nextColumn));
        nativeDots.submit(sheep);
        nativeDots.submit(sheep);
        assertFalse(nativeDots.consume(wolf));
        assertFalse(nativeDots.consume(nextColumn));
        assertTrue(nativeDots.consume(sheep));
        assertTrue(nativeDots.consume(sheep));
        assertFalse(nativeDots.consume(sheep));

        nativeDots.submit(wolf);
        nativeDots.clear();
        assertFalse(nativeDots.consume(wolf));
    }
}
