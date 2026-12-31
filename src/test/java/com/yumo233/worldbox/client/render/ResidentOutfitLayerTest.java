package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;

import static com.yumo233.worldbox.client.render.ResidentOutfitLayer.DressClass.*;
import static org.junit.jupiter.api.Assertions.*;

class ResidentOutfitLayerTest {
    private static final String OUTFIT_PATH = "/assets/worldbox/textures/entity/outfit/";
    private static final List<String> FABRICS = List.of("hide", "linen", "wool", "brocade");
    private static final List<String> JOBS = List.of("builder", "cook", "farmer", "hunter", "mage", "miner", "woodcutter");

    @Test
    void cityGrowthChangesCitizensClothingAccess() {
        assertEquals(COMMON, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.FARMER, 1, 1));
        assertEquals(POOR, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.FARMER, 2, 1));
        assertEquals(POOR, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.FARMER, 4, 1));
        assertEquals(COMMON, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.FARMER, 2, 3));
        assertEquals(PROSPEROUS, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.FARMER, 3, 3));
        assertEquals(PROSPEROUS, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.BUILDER, 2, 12));
        assertEquals(COMMON, ResidentOutfitLayer.dressClass(ResidentDuty.CITIZEN, ResidentJob.CHILD, 4, 12));
        assertEquals(1, ResidentOutfitLayer.fabricTier(POOR, ResidentJob.FARMER, 2));
        assertEquals(2, ResidentOutfitLayer.fabricTier(COMMON, ResidentJob.FARMER, 2));
        assertEquals(3, ResidentOutfitLayer.fabricTier(PROSPEROUS, ResidentJob.FARMER, 2));
        assertEquals(2, ResidentOutfitLayer.fabricTier(COMMON, ResidentJob.CHILD, 4));
        assertFalse(ResidentOutfitLayer.advancedWorkwear(2));
        assertTrue(ResidentOutfitLayer.advancedWorkwear(3));
    }

    @Test
    void leadersAndKingsHaveDifferentDressEvenInAnEarlyCity() {
        assertEquals(NOBLE, ResidentOutfitLayer.dressClass(ResidentDuty.LEADER, ResidentJob.NONE, 1, 1));
        assertEquals(ROYAL, ResidentOutfitLayer.dressClass(ResidentDuty.KING, ResidentJob.NONE, 1, 1));
        assertEquals(3, ResidentOutfitLayer.fabricTier(NOBLE, ResidentJob.NONE, 1));
        assertEquals(4, ResidentOutfitLayer.fabricTier(ROYAL, ResidentJob.NONE, 1));
        assertTrue(ResidentHeadwear.hasHeadwear(ResidentDuty.LEADER, ResidentJob.NONE));
        assertTrue(ResidentHeadwear.hasHeadwear(ResidentDuty.KING, ResidentJob.NONE));
        assertTrue(ResidentHeadwear.hasHeadwear(ResidentDuty.SOLDIER, ResidentJob.WARRIOR));
        assertTrue(ResidentHeadwear.hasHeadwear(ResidentDuty.CITIZEN, ResidentJob.MINER));
        assertFalse(ResidentHeadwear.hasHeadwear(ResidentDuty.CITIZEN, ResidentJob.CHILD));
        assertFalse(ResidentHeadwear.hasHeadwear(ResidentDuty.CITIZEN, ResidentJob.NONE));
    }

    @Test
    void fittedSleevesKeepTheVanillaArmAnchorsAndWidths() {
        var regular = ResidentOutfitLayer.layer(0.56F, false);
        var slim = ResidentOutfitLayer.layer(0.56F, true);
        var random = RandomSource.create(0L);
        var regularArm = regular.rightArm.getRandomCube(random);
        var slimRightArm = slim.rightArm.getRandomCube(random);
        var slimLeftArm = slim.leftArm.getRandomCube(random);

        assertEquals(4.0F, regularArm.maxX - regularArm.minX);
        assertEquals(3.0F, slimRightArm.maxX - slimRightArm.minX);
        assertEquals(3.0F, slimLeftArm.maxX - slimLeftArm.minX);
        assertEquals(1.0F, slimRightArm.maxX);
        assertEquals(-1.0F, slimLeftArm.minX);
        assertEquals(2.0F, regular.rightArm.getInitialPose().y);
        assertEquals(2.5F, slim.rightArm.getInitialPose().y);
        assertEquals(2.5F, slim.leftArm.getInitialPose().y);
    }

    @Test
    void kingdomInsigniaVaryInMotifAndKeepTheirDominantHue() {
        assertNotEquals(ResidentOutfitLayer.crestIndex(1), ResidentOutfitLayer.crestIndex(2));
        assertEquals(ResidentOutfitLayer.crestIndex(1), ResidentOutfitLayer.crestIndex(5));
        assertEquals(0xffff3c33, ResidentOutfitLayer.crestDye(0xffff0000));
        assertEquals(0xff3f3cf2, ResidentOutfitLayer.crestDye(0x000000ff));
    }

    @Test
    void garmentAtlasesFitBothArmsAndLeaveFaceAndHandsVisible() throws IOException {
        for (String fabric : FABRICS) {
            checkGarment(fabric, false);
            checkGarment("slim/" + fabric, true);
        }
        for (String job : JOBS) {
            checkGarment(job, false);
            checkGarment("slim/" + job, true);
            checkGarment("advanced/" + job, false);
            checkGarment("advanced/slim/" + job, true);
        }
        for (String trim : List.of("status/patches", "status/vest", "status/mantle", "status/surcoat",
                "crest/chevron", "crest/cross", "crest/lozenge", "crest/waves")) {
            BufferedImage image = outfit(trim);
            assertTrue(hasColor(image, 20, 20, 28, 32), trim + " 正面没有可见像素");
            assertFalse(hasColor(image, 40, 16, 56, 32), trim + " 超出上衣，可能遮盖衣袖");
        }
    }

    private static void checkGarment(String name, boolean slim) throws IOException {
        BufferedImage image = outfit(name);
        assertFalse(hasColor(image, 0, 0, 64, 16), name + " 遮盖头部皮肤");
        int sleeveEnd = slim ? 54 : 56;
        int palmStart = slim ? 47 : 48;
        int palmEnd = slim ? 50 : 52;
        assertFalse(hasColor(image, 40, 30, sleeveEnd, 32), name + " 遮盖手部皮肤");
        assertFalse(hasColor(image, palmStart, 16, palmEnd, 20), name + " 遮盖手掌底面");
        if (slim) assertFalse(hasColor(image, 54, 16, 56, 32), name + " 保留普通臂的侧面像素");
    }

    private static BufferedImage outfit(String name) throws IOException {
        try (var in = ResidentOutfitLayerTest.class.getResourceAsStream(OUTFIT_PATH + name + ".png")) {
            assertNotNull(in, name + " 缺少贴图");
            BufferedImage image = ImageIO.read(in);
            assertNotNull(image, name + " 无法读取");
            assertEquals(64, image.getWidth(), name);
            assertEquals(32, image.getHeight(), name);
            return image;
        }
    }

    private static boolean hasColor(BufferedImage image, int x0, int y0, int x1, int y1) {
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                if ((image.getRGB(x, y) >>> 24) != 0) return true;
            }
        }
        return false;
    }
}
