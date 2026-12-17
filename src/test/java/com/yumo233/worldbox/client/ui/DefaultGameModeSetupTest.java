package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 开局页「默认游戏模式」卡（item 364）的三方对齐：按钮 id 在 SetupButtons 可点清单里、
 * 页面里有点得动的 DOM、中英文语言表都有键。
 */
class DefaultGameModeSetupTest {

    private static String resource(String path) throws IOException {
        try (InputStream in = DefaultGameModeSetupTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "classpath 里没有 " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void two_mode_buttons_are_clickable_and_present_in_the_page() throws IOException {
        assertEquals(List.of("gameMode-spectator", "gameMode-creative"), SetupButtons.GAME_MODE_IDS);
        assertTrue(SetupButtons.clickableIds().containsAll(SetupButtons.GAME_MODE_IDS),
                "两个模式按钮必须进可点清单，否则点了没反应");
        String html = resource("worldbox/pages/hud/setup.html");
        for (String id : List.of("card-gameMode", "title-gameMode", "detail-gameMode",
                "gameMode-spectator", "gameMode-creative")) {
            assertTrue(html.contains("id=\"" + id + "\""), "setup.html 缺少 id=" + id);
        }
    }

    @Test
    void simple_section_does_not_join_the_preset_cards() {
        for (SetupPresets.Card card : SetupPresets.CARDS) {
            assertTrue(!"gameMode".equals(card.fieldKey()), "默认游戏模式是独立二选一，不进常规卡清单");
        }
    }

    @Test
    void both_languages_have_the_keys() throws IOException {
        List<String> keys = List.of("worldbox.hud.setup.card.game_mode",
                "worldbox.hud.setup.note.game_mode",
                "worldbox.hud.setup.game_mode.spectator",
                "worldbox.hud.setup.game_mode.creative");
        for (String lang : List.of("zh_cn", "en_us")) {
            String json = resource("assets/worldbox/lang/" + lang + ".json");
            for (String key : keys) {
                assertTrue(json.contains("\"" + key + "\""), lang + " 缺少键 " + key);
            }
        }
    }
}
