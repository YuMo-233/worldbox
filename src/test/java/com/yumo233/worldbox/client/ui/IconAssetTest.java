package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/**
 * G242 的资产侧：{@code textures/gui/icons/*.png} 必须是高清大图（72×72 Twemoji），
 * 且带 {@code .mcmeta} 打开线性过滤 —— 名牌和 AUI HUD 共用这一份，不能再是 16×16 放大的马赛克。
 */
class IconAssetTest {

    private static Path iconsDirectory() throws URISyntaxException {
        URL url = IconAssetTest.class.getClassLoader().getResource("assets/worldbox/textures/gui/icons");
        assertNotNull(url, "找不到图标目录");
        return Path.of(url.toURI());
    }

    private static List<String> iconNames() throws IOException, URISyntaxException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> files = Files.list(iconsDirectory())) {
            files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".png"))
                    .forEach(nameNames -> names.add(nameNames.substring(0, nameNames.length() - 4)));
        }
        names.sort(String::compareTo);
        return names;
    }

    @Test
    void everyIconIsHighResolution() throws IOException, URISyntaxException {
        List<String> names = iconNames();
        assertTrue(names.size() >= 16, "图标数量不对：" + names);
        for (String name : names) {
            try (InputStream in = getClass().getClassLoader()
                    .getResourceAsStream("assets/worldbox/textures/gui/icons/" + name + ".png")) {
                assertNotNull(in, "缺图标：" + name);
                BufferedImage image = ImageIO.read(in);
                assertNotNull(image, "读不出 PNG：" + name);
                assertEquals(NameplateOverlay.ICON_TEXTURE_SIZE, image.getWidth(), name + " 宽不是 72");
                assertEquals(NameplateOverlay.ICON_TEXTURE_SIZE, image.getHeight(), name + " 高不是 72");
            }
        }
    }

    @Test
    void everyIconUsesLinearFiltering() throws IOException, URISyntaxException {
        for (String name : iconNames()) {
            Path mcmeta = iconsDirectory().resolve(name + ".png.mcmeta");
            assertTrue(Files.isRegularFile(mcmeta), "缺 " + name + ".png.mcmeta（缩图会变块状）");
            String json = Files.readString(mcmeta, StandardCharsets.UTF_8);
            assertTrue(json.contains("\"blur\"") && json.contains("true"),
                    name + ".png.mcmeta 没打开 blur：" + json);
        }
    }
}
