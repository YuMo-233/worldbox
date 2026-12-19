package com.yumo233.worldbox.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 瀑布环境音的资源判据（Item 427）：sounds.json 只引用原版现成 ogg（不外链、不自带音频文件），
 * 两个声音事件键与字幕键在语言文件里成对存在。
 */
class WaterfallSoundsTest {

    private static String readResource(String resource) throws IOException {
        try (InputStream in = WaterfallSoundsTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "classpath 里没有 " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void soundsJsonReusesVanillaOggOnly() throws IOException {
        String json = readResource("assets/worldbox/sounds.json");
        assertTrue(json.contains("\"waterfall_bright\""), "sounds.json 缺 waterfall_bright 事件");
        assertTrue(json.contains("\"waterfall_dark\""), "sounds.json 缺 waterfall_dark 事件");
        assertEquals(2, countMatches(json, Pattern.compile("\"subtitle\"\\s*:\\s*\"worldbox\\.subtitle\\.waterfall\"")),
                "两个瀑布事件都要挂字幕键 worldbox.subtitle.waterfall");
        assertFalse(json.contains("http://") || json.contains("https://"), "禁止外链资源");
        Matcher matcher = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        List<String> names = new ArrayList<>();
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        assertTrue(names.size() >= 5, "应至少列出 rain1..4 与 underwater_ambience，实际 " + names);
        for (String name : names) {
            assertTrue(name.startsWith("minecraft:"), "只能复用原版现成 ogg，实际引用了 " + name);
            assertTrue(name.startsWith("minecraft:ambient/weather/rain")
                    || name.equals("minecraft:ambient/underwater/underwater_ambience"),
                    "只允许原版雨声 / 水下环境音，实际引用了 " + name);
        }
        System.out.println("[item427] sounds.json 复用原版音频：" + names);
    }

    @Test
    void subtitleKeyExistsInBothLanguages() throws IOException {
        String zh = readResource("assets/worldbox/lang/zh_cn.json");
        String en = readResource("assets/worldbox/lang/en_us.json");
        assertTrue(zh.contains("\"worldbox.subtitle.waterfall\": \"瀑布\""),
                "zh_cn.json 缺字幕键 worldbox.subtitle.waterfall = 瀑布");
        assertTrue(en.contains("\"worldbox.subtitle.waterfall\": \"Waterfall\""),
                "en_us.json 缺字幕键 worldbox.subtitle.waterfall = Waterfall");
    }

    private static int countMatches(String text, Pattern pattern) {
        int count = 0;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
