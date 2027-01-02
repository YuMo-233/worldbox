package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;

class RealmMapPreviewTest {
    @Test
    void preview_water_and_land_match_the_selected_board_projection() {
        var preset = RealmMapPreset.RIVER_LAKES;
        var board = new SandboxBoardTerrain(preset.seed(), preset.size());
        var preview = RealmMapPreview.render(preset.seed(), preset.size());
        assertEquals(preview.getWidth(), preview.getHeight());
        int waterPixels = 0;
        int landPixels = 0;
        for (int row = 0; row < preview.getHeight(); row++) {
            int z = (2 * row + 1) * preset.size() / (2 * preview.getHeight());
            for (int col = 0; col < preview.getWidth(); col++) {
                int x = (2 * col + 1) * preset.size() / (2 * preview.getWidth());
                boolean water = board.colorAt(x, z, board.topSolidAt(x, z)) == TerrainPalette.SEABED;
                int rgb = preview.getRGB(col, row);
                int blue = rgb & 0xFF;
                int red = (rgb >> 16) & 0xFF;
                assertEquals(water, blue - red > 100, "sample " + x + ", " + z);
                if (water) waterPixels++;
                else landPixels++;
            }
        }
        assertTrue(waterPixels > 0 && landPixels > 0);
    }
}
