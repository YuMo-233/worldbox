package com.yumo233.worldbox.client.render;

import static com.yumo233.worldbox.client.render.ResidentSpriteArt.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import com.yumo233.worldbox.client.render.ResidentMotion.Action;
import com.yumo233.worldbox.client.render.ResidentMotion.Face;
import com.yumo233.worldbox.sim.ResidentJob;
import org.junit.jupiter.api.Test;

class ResidentSpriteArtTest {
    private static final int RED = 0xffd34626, BLUE = 0xff436bc7;

    private static ResidentSpriteArt skin(int[] map, boolean slim) {
        return new ResidentSpriteArt(map, slim, false, false, false);
    }

    private static void patch(int[] pixels, int x, int y, int width, int height, int color) {
        for (int i = 0; i < height; i++) Arrays.fill(pixels, (i + y) * 64 + x, (i + y) * 64 + x + width, color);
    }

    private static int[] person(int hair, int shirt) {
        int[] pixels = new int[64 * 64];
        patch(pixels, 0, 0, 32, 16, hair);
        patch(pixels, 8, 11, 8, 5, 0xffdf906d);
        patch(pixels, 9, 12, 2, 2, 0xff233342);
        patch(pixels, 13, 12, 2, 2, 0xff233342);
        patch(pixels, 0, 16, 56, 16, shirt);
        patch(pixels, 16, 48, 32, 16, shirt);
        return pixels;
    }

    @Test void swappingPlayerPixelsChangesEveryDirectionWithAndWithoutArmor() {
        int[] warm = person(RED, BLUE), cool = person(BLUE, RED);
        for (boolean armor : new boolean[] {false, true}) {
            var a = new ResidentSpriteArt(warm, false, false, armor, false);
            var b = new ResidentSpriteArt(cool, false, false, armor, false);
            for (Face face : Face.values()) {
                for (Action action : Action.values()) {
                    int[] first = a.paint(face, action, 0);
                    assertFalse(Arrays.equals(first, b.paint(face, action, 0)));
                    assertArrayEquals(first, a.paint(face, action, 0));
                }
            }
        }
    }

    @Test void sameFaceStillRebakesSleevesHairAndJacketFromOuterLayer() {
        int[] map = person(RED, BLUE);
        int[] before = skin(map, false).paint(Face.FRONT, Action.IDLE, 0);
        for (int[] region : new int[][] {{40, 8, 8, 8}, {20, 36, 8, 12}, {44, 36, 4, 12}, {52, 52, 4, 12}}) {
            int[] changed = map.clone();
            patch(changed, region[0], region[1], region[2], region[3], RED);
            assertFalse(Arrays.equals(before, skin(changed, false).paint(Face.FRONT, Action.IDLE, 0)));
        }
        map[8 * 64 + 40] = 0x800000ff;
        assertEquals(0xff692393, skin(map, false).texel(HEAD, Face.FRONT, 0, 0, false));
    }

    @Test void sideAndBackUseDifferentFacesAndSlimArmsKeepTheirOwnSleeves() {
        int[] map = person(RED, BLUE);
        map[8 * 64] = 0xff231122;
        map[8 * 64 + 16] = 0xff2a6358;
        map[8 * 64 + 24] = 0xff9538c4;
        map[52 * 64 + 59] = RED; // 48 + 2×4 + 3，细臂左袖后面
        map[36 * 64 + 51] = 0xff001122;
        var skin = skin(map, true);
        assertEquals(0xff231122, skin.texel(HEAD, Face.RIGHT, 0, 0, false));
        assertEquals(0xff2a6358, skin.texel(HEAD, Face.LEFT, 0, 0, false));
        assertEquals(0xff9538c4, skin.texel(HEAD, Face.BACK, 0, 0, false));
        assertEquals(RED, skin.texel(LEFT_ARM, Face.BACK, 0, 0, false));
        assertEquals(0xff001122, skin.texel(RIGHT_ARM, Face.BACK, 0, 0, false));
        assertEquals(BLUE, skin(map, false).texel(LEFT_ARM, Face.BACK, 0, 0, false));
    }

    @Test void legacySkinsMirrorLimbsAndRespectTheOpaqueHatConvention() {
        int[] old = new int[64 * 32];
        Arrays.fill(old, RED);
        old[8 * 64 + 40] = BLUE;
        old[20 * 64 + 47] = BLUE;
        old[20 * 64 + 7] = BLUE;
        var skin = skin(old, true);
        assertEquals(RED, skin.texel(HEAD, Face.FRONT, 0, 0, false));
        assertEquals(BLUE, skin.texel(LEFT_ARM, Face.FRONT, 0, 0, false));
        assertEquals(BLUE, skin.texel(LEFT_LEG, Face.FRONT, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> skin(new int[17], false));
    }

    @Test void allAdultJobsHaveDistinctSpritesInEveryDirection() {
        int[] skin = person(RED, BLUE);
        for (Face face : Face.values()) {
            Set<Integer> appearances = new HashSet<>();
            for (ResidentJob job : ResidentJob.values()) {
                if (job == ResidentJob.CHILD) continue;
                var art = new ResidentSpriteArt(skin, false, false, false, job, Era.LINEN);
                assertTrue(appearances.add(Arrays.hashCode(art.paint(face, Action.IDLE, 0))), face + " " + job);
            }
        }
    }

    @Test void eraChangesTheClothesAndChildUsesASeparateBillboardScale() {
        int[] skin = person(RED, BLUE);
        Set<Integer> torso = new HashSet<>();
        for (int tier = 1; tier <= 4; tier++) {
            var art = new ResidentSpriteArt(skin, false, false, false, ResidentJob.NONE, Era.forTier(tier));
            int[] frame = art.paint(Face.FRONT, Action.IDLE, 0);
            assertTrue(torso.add(frame[16 * WIDTH + 9]), "city tier " + tier);
            if (tier == 4) {
                int hem = frame[20 * WIDTH + 9];
                assertTrue((hem >>> 16 & 0xFF) > (hem >>> 8 & 0xFF) && (hem >>> 8 & 0xFF) > (hem & 0xFF));
            }
        }
        assertEquals(0.62f, scale(ResidentJob.CHILD));
        assertEquals(1.0f, scale(ResidentJob.NONE));
    }

    @Test void sheetsAreAddressableWithAOnePixelGutterAndAnchoredFeet() {
        int[] modern = person(RED, BLUE), old = Arrays.copyOf(modern, 2048);
        for (var art : new ResidentSpriteArt[] {skin(modern, false), skin(modern, true), skin(old, false),
                new ResidentSpriteArt(old, false, true, false, false),
                new ResidentSpriteArt(modern, false, false, true, false),
                new ResidentSpriteArt(modern, false, false, false, true),
                new ResidentSpriteArt(modern, false, false, false, ResidentJob.COOK, Era.LINEN),
                new ResidentSpriteArt(modern, false, false, false, ResidentJob.MAGE, Era.GILDED)}) {
            int[] sheet = art.bake();
            Set<Integer> indexes = new HashSet<>();
            for (Action action : Action.values()) {
                for (Face face : Face.values()) {
                    Set<Integer> frames = new HashSet<>();
                    for (int i = 0; i < action.count; i++) {
                        int index = index(face, action, i);
                        assertTrue(indexes.add(index));
                        int ox = index % COLUMNS * WIDTH, oy = index / COLUMNS * HEIGHT;
                        int[] frame = art.paint(face, action, i);
                        frames.add(Arrays.hashCode(frame));
                        int bottom = -1;
                        for (int y = 0; y < HEIGHT; y++) {
                            for (int x = 0; x < WIDTH; x++) {
                                int pixel = frame[y * WIDTH + x];
                                assertEquals(pixel, sheet[(oy + y) * SHEET_WIDTH + ox + x]);
                                if (x == 0 || y == 0 || x == WIDTH - 1 || y == HEIGHT - 1) assertEquals(0, pixel);
                                if (pixel != 0) bottom = y;
                            }
                        }
                        assertEquals(HEIGHT - 2, bottom);
                    }
                    assertTrue(frames.size() >= 2, face + " " + action);
                }
            }
            assertEquals(FRAMES, indexes.size());
        }
    }
}
