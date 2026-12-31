package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.game.GameRules;

/**
 * 「开局实验预设」（Item 322）的三条硬契约：
 *
 * <ol>
 *   <li>每组里的每条规则都是真字段、值也合法——套用后不能一半成功一半收到失败回执。</li>
 *   <li>每组都带地形（棋盘大小 + 种子）、部落数和规则，组与组之间不许重复。</li>
 *   <li>id 与页面、命中框清单三方对齐：页面里有点不动的按钮 = 白写。</li>
 * </ol>
 *
 * <p>这里不复制一份「合法区间」：值的合法性就直接问 {@link GameRules#set}，
 * 保证预设与高级档输入框是同一把尺子。</p>
 */
class SetupStartPresetsTest {

    private static String resource(String path) throws IOException {
        try (InputStream in = SetupStartPresetsTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "classpath 里没有 " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void every_rule_in_every_scene_is_a_real_field_with_a_legal_value() {
        for (SetupStartPresets.Scene scene : SetupStartPresets.SCENES) {
            assertTrue(scene.rules().size() >= 3,
                    scene.id() + " 至少要有地形、部落数、规则三样，实际 " + scene.rules().size() + " 条");
            GameRules rules = new GameRules();
            Set<String> seen = new HashSet<>();
            for (SetupStartPresets.Rule rule : scene.rules()) {
                assertTrue(seen.add(rule.fieldKey()),
                        scene.id() + " 里 " + rule.fieldKey() + " 写了两遍");
                GameRules.Field field = GameRules.Field.byKey(rule.fieldKey());
                assertNotNull(field, scene.id() + " 里的字段 " + rule.fieldKey() + " 不是真规则字段");
                GameRules.Result result = rules.set(field, rule.value());
                assertTrue(result.ok(), scene.id() + " 的 " + rule.fieldKey() + "=" + rule.value()
                        + " 不被 GameRules 接受：" + result.message());
            }
            assertTrue(rules.worldSeed() == 0L, scene.id() + " 应默认随机种子");
            Set<String> keys = seen;
            assertTrue(keys.contains("worldSize") && keys.contains("worldSeed"),
                    scene.id() + " 缺地形（worldSize + worldSeed）");
            assertTrue(keys.contains("wildAiPolities"), scene.id() + " 缺部落数 wildAiPolities");
        }
    }

    @Test
    void scenes_are_distinct_and_cover_different_tribe_counts() {
        Map<String, String> seen = new HashMap<>();
        Set<String> tribes = new LinkedHashSet<>();
        for (SetupStartPresets.Scene scene : SetupStartPresets.SCENES) {
            List<String> pairs = new ArrayList<>();
            for (SetupStartPresets.Rule rule : scene.rules()) {
                pairs.add(rule.fieldKey() + "=" + rule.value());
            }
            String fingerprint = String.join(",", pairs);
            assertNull(seen.put(fingerprint, scene.id()),
                    scene.id() + " 与 " + seen.get(fingerprint) + " 是同一套参数，预设重复了");
            for (SetupStartPresets.Rule rule : scene.rules()) {
                if ("wildAiPolities".equals(rule.fieldKey())) {
                    tribes.add(rule.value());
                }
            }
        }
        assertTrue(tribes.size() >= 3, "部落数要拉开档位（现在只有 " + tribes + "）");
    }

    @Test
    void scene_ids_are_unique_prefixed_and_clickable() {
        List<String> ids = SetupStartPresets.ids();
        assertEquals(ids.size(), new LinkedHashSet<>(ids).size(), "开局预设 id 有重复：" + ids);
        for (String id : ids) {
            assertTrue(id.startsWith(SetupStartPresets.ID_PREFIX),
                    "开局预设 id 必须挂 " + SetupStartPresets.ID_PREFIX + " 前缀：" + id);
            assertFalse(id.startsWith("preset-"),
                    "不许用 preset- 前缀：那条前缀被单字段档位的页面契约独占：" + id);
            assertNotNull(SetupStartPresets.byId(id), "byId 找不到自己：" + id);
            assertTrue(SetupButtons.clickableIds().contains(id),
                    "开局预设 " + id + " 不在命中框清单里，点了不会有反应");
            List<SetupHitTest.Box> boxes = new ArrayList<>();
            boxes.add(new SetupHitTest.Box(id, 10, 10, 20, 10));
            assertEquals(id, SetupHitTest.hit(boxes, 20, 15), id + " 的命中框打不中自己");
        }
        assertNull(SetupStartPresets.byId("preset-worldSize-512"), "单字段档位不该被当成开局预设");
        assertNull(SetupStartPresets.byId(null), "null 要安全返回 null");
    }

    @Test
    void page_styles_and_language_files_carry_the_presets() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        String css = resource("worldbox/pages/hud/hud.css");
        String zh = resource("assets/worldbox/lang/zh_cn.json");
        String en = resource("assets/worldbox/lang/en_us.json");
        assertTrue(html.contains("id=\"ui-start-presets\""), "setup.html 缺开局预设那一排的容器");
        assertTrue(css.contains(".wb-start-presets {"), "hud.css 缺 .wb-start-presets 样式");
        for (SetupStartPresets.Scene scene : SetupStartPresets.SCENES) {
            assertTrue(html.contains("id=\"" + scene.id() + "\""),
                    "setup.html 里没有开局预设按钮 id=" + scene.id());
            String key = SetupStartPresets.labelKey(scene);
            assertTrue(html.contains(key), "setup.html 里 " + scene.id() + " 没有引用名字键 " + key);
            assertTrue(zh.contains("\"" + key + "\": "), "zh_cn.json 缺 " + key);
            assertTrue(en.contains("\"" + key + "\": "), "en_us.json 缺 " + key);
        }
        assertTrue(zh.contains("\"worldbox.hud.setup.start_preset.title\": "),
                "zh_cn.json 缺这一排的标题");
        assertTrue(en.contains("\"worldbox.hud.setup.start_preset.title\": "),
                "en_us.json 缺这一排的标题");
    }

    @Test
    void matches_needs_every_single_rule_to_line_up() {
        SetupStartPresets.Scene scene = SetupStartPresets.SCENES.get(0);
        Map<String, String> values = new HashMap<>();
        for (SetupStartPresets.Rule rule : scene.rules()) {
            values.put(rule.fieldKey(), rule.value());
        }
        assertTrue(SetupStartPresets.matches(scene, values::get), "全部对上必须算选中");
        String first = scene.rules().get(0).fieldKey();
        values.put(first, "999999");
        assertFalse(SetupStartPresets.matches(scene, values::get), "差一条就不算选中");
        values.remove(first);
        assertFalse(SetupStartPresets.matches(scene, values::get), "读不到的值算没对上");
        assertFalse(SetupStartPresets.matches(null, values::get), "null 预设不算选中");
    }

    /**
     * 每组都带世界大小与种子，等于「开完局就点不动」，所以界面要提前置灰。
     * 这里只钉数据这一侧：{@link SetupStartPresets#hasMapLocked} 认得出这件事。
     */
    @Test
    void every_scene_is_map_locked_after_start() {
        List<String> mapLocked = List.of("worldSize", "worldSeed");
        for (SetupStartPresets.Scene scene : SetupStartPresets.SCENES) {
            assertTrue(SetupStartPresets.hasMapLocked(scene, mapLocked),
                    scene.id() + " 带地形项，开完局应被判为点不动");
        }
        assertFalse(SetupStartPresets.hasMapLocked(null, mapLocked), "null 预设不算锁");
    }
}
