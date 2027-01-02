package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 简单档的两条硬契约（主人拍板，云端拍图前先用单测钉死）：
 *
 * <ol>
 *   <li>默认露出的规则卡里不许出现括号数字范围、不许出现数字输入框——玩家不是科学家，
 *       只点预设按钮。高级区可以有输入框，但它默认 {@code wb-hidden}，折叠着不算「看见」。</li>
 *   <li>每个预设按钮 id 都必须在 {@link SetupButtons#clickableIds()} 里有一模一样的名字——
 *       少一个就是「看得见点不动」，{@link SetupHitTest} 是真人鼠标与脚本点击共用的唯一判定。</li>
 * </ol>
 */
class SetupSimpleModeTest {

    private static final Pattern PRESET_ID = Pattern.compile("id=\"(preset-[A-Za-z0-9-]+)\"");

    private static String setupHtml() throws IOException {
        try (InputStream in = SetupSimpleModeTest.class.getClassLoader()
                .getResourceAsStream("worldbox/pages/hud/setup.html")) {
            assertNotNull(in, "classpath 里没有 worldbox/pages/hud/setup.html");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void simple_view_has_no_range_parentheses_and_no_numeric_inputs() throws IOException {
        // 注释里可以写「427×240（854×480）」这类给维护者看的说明，玩家看不见，先剥掉再查。
        String html = setupHtml().replaceAll("(?s)<!--.*?-->", "");
        int advancedAt = html.indexOf("id=\"ui-advanced\"");
        assertTrue(advancedAt > 0, "setup.html 里找不到高级设置容器 id=\"ui-advanced\"");
        String simple = html.substring(0, advancedAt);

        assertFalse(simple.contains("（"), "简单档不许出现全角括号数字范围：" + simple);
        assertFalse(simple.contains("("), "简单档不许出现半角括号（英文提示/范围都算）：" + simple);
        assertFalse(simple.toLowerCase().contains("<input"), "简单档不许出现任何输入框");
        assertFalse(simple.contains("type=\"number\""), "简单档不许出现数字输入框");

        // 高级区必须默认折叠：wb-advanced + wb-hidden 两个类都在
        String advancedTag = html.substring(advancedAt, Math.min(html.length(), advancedAt + 120));
        assertTrue(advancedTag.contains("wb-advanced"), "高级区要挂 wb-advanced 类：" + advancedTag);
        assertTrue(advancedTag.contains("wb-hidden"), "高级区默认必须 wb-hidden 折叠：" + advancedTag);
        assertTrue(advancedTag.contains("<input") || html.substring(advancedAt).contains("<input"),
                "高级区里应该有原来的输入框（只是默认藏着）");
    }

    @Test
    void every_preset_button_id_has_a_same_named_hitbox() throws IOException {
        String html = setupHtml();
        Set<String> pageIds = new LinkedHashSet<>();
        Matcher matcher = PRESET_ID.matcher(html);
        while (matcher.find()) {
            pageIds.add(matcher.group(1));
        }
        List<String> codeIds = SetupPresets.PRESETS.stream()
                .filter(preset -> SetupButtons.isEditable(preset.fieldKey()))
                .map(SetupPresets.Preset::id).toList();
        assertEquals(new LinkedHashSet<>(codeIds), pageIds,
                "页面里的预设按钮 id 必须和 SetupPresets 完全一致（顺序无关，但一个不能多一个不能少）");

        List<String> clickable = SetupButtons.clickableIds();
        assertEquals(clickable.size(), new LinkedHashSet<>(clickable).size(),
                "可点 id 清单有重复：" + clickable);

        for (String id : codeIds) {
            assertTrue(clickable.contains(id), "预设按钮 " + id + " 不在 SetupButtons 命中框清单里");
            List<SetupHitTest.Box> boxes = new ArrayList<>();
            boxes.add(new SetupHitTest.Box(id, 10, 10, 20, 10));
            assertEquals(id, SetupHitTest.hit(boxes, 20, 15),
                    "预设按钮 " + id + " 的命中框按中心点应该打中自己");
        }

        // 反向也对齐：清单里每个可点 id（折叠按钮 / 5 个对局操作 / 10 个「改」）都得在页面里真有元素，
        // 否则 hitBoxes() 找不到元素、按钮就是「清单里有、屏幕上点不动」。
        for (String id : clickable) {
            assertTrue(html.contains("id=\"" + id + "\""),
                    "可点 id " + id + " 在 setup.html 里没有对应元素");
        }
    }

    @Test
    void simple_cards_cover_non_map_fields() {
        List<String> fields = new ArrayList<>();
        for (SetupPresets.Card card : SetupPresets.CARDS) {
            if (!SetupButtons.isEditable(card.fieldKey())) continue;
            fields.add(card.fieldKey());
            assertFalse(card.title().isBlank(), "卡片标题不能空：" + card);
            assertFalse(card.note().isBlank(), "卡片说明不能空：" + card);
            assertTrue(card.presets().size() >= 2 && card.presets().size() <= 4,
                    "每张卡给 2~4 档预设，" + card.title() + " 实际 " + card.presets().size());
            for (SetupPresets.Preset preset : card.presets()) {
                assertTrue(preset.label().chars().noneMatch(Character::isDigit)
                                || preset.label().endsWith("x"),
                        "预设按钮文字不许带数字范围（速度的 1x 除外）：" + preset.label());
            }
        }
        assertEquals(List.of("startPopulation", "maxGameDays", "globalSpeed", "godToolsEnabled"), fields);
    }
}
