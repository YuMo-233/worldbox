package com.yumo233.worldbox.client.sprite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/** G52 精灵资产：每张 PNG（城堡 / 房子 / 树与 Item 527 的四个道路条带）存在、尺寸正确、alpha 有非零像素；G57 采样参数 blur/mipmap = false。 */
class SpriteAssetTest {

    @Test
    void threePngsExistWithExpectedSizeAndAlpha() throws IOException {
        for (SpriteAssets asset : SpriteAssets.values()) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(asset.resourcePath())) {
                assertNotNull(in, "缺贴图：" + asset.resourcePath());
                BufferedImage image = ImageIO.read(in);
                assertNotNull(image, "读不出 PNG：" + asset.resourcePath());
                assertEquals(asset.pixelSize(), image.getWidth(), asset.file() + " 宽不对");
                assertEquals(asset.pixelSize(), image.getHeight(), asset.file() + " 高不对");
                int nonTransparent = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if ((image.getRGB(x, y) >>> 24) != 0) {
                            nonTransparent++;
                        }
                    }
                }
                assertTrue(nonTransparent > 0, asset.file() + " 全透明，没有像素");
            }
        }
    }

    @Test
    void textureMetadataDisablesBlurAndMipmap() throws IOException {
        assertFalse(SpriteAssets.BLUR, "代码常量要求 blur=false");
        assertFalse(SpriteAssets.MIPMAP, "代码常量要求 mipmap=false");
        for (SpriteAssets asset : SpriteAssets.values()) {
            String metaPath = asset.resourcePath() + ".mcmeta";
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(metaPath)) {
                assertNotNull(in, "缺 .mcmeta：" + metaPath);
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                        .replaceAll("\\s+", "");
                assertTrue(json.contains("\"blur\":false"), metaPath + " 没关 blur：" + json);
                assertTrue(json.contains("\"clamp\":true"), metaPath + " 没开 clamp：" + json);
            }
        }
    }

    @Test
    void iconWorldWidthsMatchAdr() {
        assertEquals(20.0f, SpriteAssets.CASTLE.iconBlocks(), 1e-6);
        assertEquals(10.0f, SpriteAssets.HOUSE.iconBlocks(), 1e-6);
    }
}
