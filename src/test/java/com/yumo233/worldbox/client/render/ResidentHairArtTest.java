package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Arrays;

import com.yumo233.worldbox.client.render.ResidentMotion.Action;
import com.yumo233.worldbox.client.render.ResidentMotion.Face;
import com.yumo233.worldbox.client.render.ResidentSpriteArt.Era;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentAppearance.HairColor;
import com.yumo233.worldbox.sim.ResidentAppearance.HairStyle;
import com.yumo233.worldbox.sim.ResidentJob;
import org.junit.jupiter.api.Test;

class ResidentHairArtTest {
    @Test
    void allHairMasksLeaveThePlayerFaceBelowTheHairlineTransparent() {
        for (HairStyle style : HairStyle.values()) {
            int[] mask = ResidentHairArt.texture(style);
            for (int y = 10; y < 16; y++) {
                for (int x = 8; x < 16; x++) assertEquals(0, mask[y * 64 + x]);
            }
            assertNotEquals(0, mask[2 * 64 + 12]);
            for (int i = 16 * 64; i < mask.length; i++) assertEquals(0, mask[i]);
        }
    }

    @Test
    void hairChangesThePaperDollWhileFaceEyesAndArmoredOrUndeadBodiesStayIntact() {
        int[] skin = new int[64 * 64];
        for (int y = 0; y < 16; y++) Arrays.fill(skin, y * 64, y * 64 + 32, 0xffe29675);
        skin[11 * 64 + 10] = 0xff224377;
        skin[11 * 64 + 13] = 0xff224377;
        var darkCrop = ResidentAppearance.of(HairStyle.CROPPED, HairColor.DARK);
        var flaxCrop = ResidentAppearance.of(HairStyle.CROPPED, HairColor.FLAX);
        var darkLong = ResidentAppearance.of(HairStyle.LONG, HairColor.DARK);
        int[] plainFace = frame(skin, ResidentJob.NONE, false, Face.FRONT, null);
        int[] darkFace = frame(skin, ResidentJob.NONE, false, Face.FRONT, darkCrop);
        int[] flaxFace = frame(skin, ResidentJob.NONE, false, Face.FRONT, flaxCrop);
        assertEquals(0xff224377, darkFace[10 * ResidentSpriteArt.WIDTH + 8]);
        assertFalse(Arrays.equals(darkFace, flaxFace));
        assertFalse(Arrays.equals(frame(skin, ResidentJob.NONE, false, Face.BACK, darkCrop),
                frame(skin, ResidentJob.NONE, false, Face.BACK, darkLong)));
        for (int y = 9; y <= 13; y++) {
            for (int x = 8; x <= 11; x++) {
                int pixel = y * ResidentSpriteArt.WIDTH + x;
                assertEquals(plainFace[pixel], darkFace[pixel]);
            }
        }
        assertArrayEquals(frame(skin, ResidentJob.WARRIOR, false, Face.FRONT, darkCrop),
                frame(skin, ResidentJob.WARRIOR, false, Face.FRONT, flaxCrop));
        assertArrayEquals(frame(skin, ResidentJob.NONE, true, Face.BACK, darkCrop),
                frame(skin, ResidentJob.NONE, true, Face.BACK, darkLong));
    }

    private static int[] frame(int[] skin, ResidentJob job, boolean undead, Face face, ResidentAppearance appearance) {
        var art = new ResidentSpriteArt(skin, false, false, undead, job, Era.LINEN, appearance);
        return art.paint(face, Action.IDLE, 0);
    }
}
