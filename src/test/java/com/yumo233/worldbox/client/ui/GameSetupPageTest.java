package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * 对局设置界面的「页面 ↔ 代码」契约。
 *
 * <p>{@link GameSetupScreen} 是靠 {@code getElementById} 找元素再写字的：id 拼错、页面没打进 jar、
 * 或者新页面忘了加进 {@link HudResources#UI_FILES}（客户端启动时就不会解压它），界面都会变成一片空白，
 * 而且只在真机上才看得出来。这里用纯文本把三件事钉死，不用起客户端。</p>
 */
class GameSetupPageTest {

    private static String resource(String path) throws IOException {
        try (InputStream in = GameSetupPageTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "classpath 里没有 " + path + "（没打进 jar 或者路径写错）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void setup_page_has_every_id_the_screen_writes() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        String[] ids = {
                // 顶部状态与唯一主按钮
                "ui-title", "ui-status", "ui-start", "ui-msg", "ui-continue",
                "ui-map", "ui-map-preview", "ui-map-size", "ui-map-seed", "ui-map-slots",
                "ui-ai-less", "ui-ai-count", "ui-ai-more",
                // 简单档卡片区 + 每张卡的标题与括号明细（明细由 Java 按当前值写；
                // 游戏速度卡的按钮本身就是 1x/2x/4x/8x，不挂明细）
                "ui-cards", "title-startPopulation",
                "detail-startPopulation", "title-maxGameDays", "detail-maxGameDays",
                "title-globalSpeed",
                "title-godToolsEnabled", "detail-godToolsEnabled",
                // 高级设置折叠
                "ui-advanced-toggle", "ui-advanced", "ui-rule-hint",
                // 对局控制收在高级区，下一局沿用选图。
                "ui-end", "ui-pause", "ui-resume",
        };
        for (String id : ids) {
            assertTrue(html.contains("id=\"" + id + "\""), "setup.html 缺元素 id=" + id);
        }
        for (String field : new String[] {
                "startPopulation", "maxGameDays", "godToolsEnabled"}) {
            assertTrue(html.contains("id=\"detail-" + field + "\""),
                    "setup.html 缺 " + field + " 的明细节点");
        }
        assertFalse(html.contains("id=\"detail-globalSpeed\""),
                "游戏速度卡不挂明细，setup.html 不该有 detail-globalSpeed");
        for (int i = 0; i < SetupButtons.RULE_FIELDS.size(); i++) {
            String field = SetupButtons.RULE_FIELDS.get(i);
            assertTrue(SetupButtons.isEditable(field) == html.contains("id=\"rule-line-" + i + "\""), field);
        }
        // 键位提示不许写死在页面里（要按玩家改过的键位显示，文案在语言文件）
        assertTrue(!html.contains("按 J"), "键位提示不能硬编码在这个页面里");
    }

    @Test
    void numeric_rules_apply_without_buttons_and_keep_the_boolean_toggle() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        for (String field : SetupButtons.RULE_FIELDS) {
            if (SetupButtons.GOD_TOOLS_FIELD.equals(field)) continue;
            assertTrue(SetupButtons.isEditable(field) == html.contains("<input class=\"wb-input\" id=\"input-" + field + "\""), field);
            assertFalse(html.contains("id=\"apply-" + field + "\""));
            assertFalse(SetupButtons.clickableIds().contains("apply-" + field));
        }
        assertTrue(html.contains("id=\"value-godToolsEnabled\""));
        assertTrue(html.contains("id=\"" + SetupButtons.GOD_TOOLS_TOGGLE + "\""));
        assertTrue(SetupButtons.clickableIds().contains(SetupButtons.GOD_TOOLS_TOGGLE));
    }

    @Test
    void natural_disasters_card_is_clickable_before_advanced_and_has_both_languages() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        String cards = html.substring(html.indexOf("id=\"ui-cards\""), html.indexOf("id=\"ui-advanced\""));
        assertTrue(cards.contains("id=\"card-autoDisasters\""));
        assertTrue(cards.contains("id=\"detail-autoDisasters\""));
        for (String id : SetupButtons.AUTO_DISASTER_IDS) {
            assertTrue(cards.contains("id=\"" + id + "\""));
            assertTrue(SetupButtons.clickableIds().contains(id));
        }
        for (String key : new String[]{"worldbox.hud.setup.card.auto_disasters", "worldbox.hud.setup.note.auto_disasters"}) {
            assertTrue(cards.contains("<translation>" + key + "</translation>"));
            for (String language : new String[]{"zh_cn", "en_us"}) {
                assertTrue(resource("assets/worldbox/lang/" + language + ".json").contains("\"" + key + "\":"));
            }
        }
    }

    /**
     * Item 298 / 303 的两张新卡：本局时长（读数）与 AI 宣战（开关）。
     *
     * <p>AI 宣战卡在 item 303 接线后有了服务端字段 {@code aiCanDeclareWarOnPlayer}，
     * 两个选项必须进可点清单，否则点不动、开关形同虚设。</p>
     */
    @Test
    void duration_and_ai_war_cards_exist_and_ai_war_toggle_is_clickable() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        for (String id : new String[]{"card-duration", "title-duration", "detail-duration", "duration-now",
                "card-aiWar", "title-aiWar", "detail-aiWar"}) {
            assertTrue(html.contains("id=\"" + id + "\""), "setup.html 缺元素 id=" + id);
        }
        assertTrue(html.contains("id=\"aiWar-on\"") && html.contains("id=\"aiWar-off\""), "AI 宣战的两个档位节点要在页面上");
        // id 仍不挂 preset- 前缀：这张卡是独立开关，不进 SetupPresets 的常规卡清单；
        // 可点性由 SetupButtons.AI_WAR_IDS 单独挂上。
        assertTrue(SetupButtons.clickableIds().contains("aiWar-on"), "AI 宣战开关必须可点");
        assertTrue(SetupButtons.clickableIds().contains("aiWar-off"), "AI 宣战开关必须可点");
    }

    /** 状态条的控制条（Item 298）：档位直选、快进一年、剩余时长三样都得有节点。 */
    @Test
    void status_bar_grows_a_control_row() throws IOException {
        String html = resource("worldbox/pages/hud/status.html");
        for (String id : new String[]{"ctl", "ctl-speed-0", "ctl-speed-1", "ctl-speed-2", "ctl-speed-4",
                "ctl-speed-8", "ctl-year", "ctl-dur", "ctl-hint"}) {
            assertTrue(html.contains("id=\"" + id + "\""), "status.html 缺元素 id=" + id);
        }
    }

    @Test
    void status_bar_grows_a_phase_chip() throws IOException {
        String html = resource("worldbox/pages/hud/status.html");
        assertTrue(html.contains("id=\"phase\""), "状态条缺阶段 chip：任务要求显示等待/选点/进行/结束");
        assertTrue(html.contains("id=\"day\""), "状态条原有天数 chip 不能被弄丢");
    }

    @Test
    void new_page_ships_with_the_hud_bundle() {
        assertTrue(HudResources.UI_FILES.contains("setup.html"),
                "新页面必须加进 UI_FILES，否则客户端启动时不会解压，ApricityScreen 会拿到空文档");
        assertTrue(HudResources.UI_FILES.contains("hud.css"), "样式表要一起解压");
        assertTrue(HudResources.UI_FILES.contains("setup-map.css"), "选图和大厅的样式表要一起解压");
        // 页面内容变了就得升版本，不然老客户端目录里留着旧 page + 新 css，样式对不上
        assertTrue(Integer.parseInt(HudResources.UI_VERSION) >= 6,
                "加了 setup.html 之后 UI_VERSION 要 >= 6（当前 " + HudResources.UI_VERSION + "）");
    }

    @Test
    void setup_styles_exist() throws IOException {
        String css = resource("worldbox/pages/hud/hud.css");
        for (String selector : new String[] {
                ".wb-setup {", ".wb-cards", ".wb-card", ".wb-preset", ".wb-adv-toggle", ".wb-input",
                ".wb-btn-mini", ".wb-card-detail"}) {
            assertTrue(css.contains(selector), "hud.css 缺样式：" + selector);
        }
    }

    @Test
    void card_head_drops_the_right_side_value_tag() throws IOException {
        String html = resource("worldbox/pages/hud/setup.html");
        String css = resource("worldbox/pages/hud/hud.css");
        // 明细已经写在标题后面了，右边那个黄标签不能再回来（同一件事写两遍）
        assertTrue(!html.contains("wb-card-val"), "setup.html 还留着旧的右侧数值标签 wb-card-val");
        assertTrue(!html.contains("id=\"val-"), "setup.html 还留着旧的 val-* 元素");
        assertTrue(!css.contains(".wb-card-val"), "hud.css 还留着 .wb-card-val 的死样式");
    }

    /** 取某条选择器的第一个规则块（基档那份）。 */
    private static String ruleBlock(String css, String selector) {
        int at = css.indexOf(selector + " {");
        assertTrue(at >= 0, "hud.css 里找不到 " + selector + " 的规则块");
        return css.substring(at, css.indexOf('}', at) + 1);
    }

    /** 大档媒体查询（视口高 ≥ 300px）里某选择器的规则块。 */
    private static String mediaRuleBlock(String css, String selector) {
        int media = css.indexOf("@media (min-height: 300px)");
        int second = css.indexOf("@media (min-height: 300px)", media + 1);
        assertTrue(second >= 0, "hud.css 里找不到大档的媒体查询");
        int regionEnd = css.indexOf("@media (max-width: 400px)", second);
        String region = css.substring(second, regionEnd < 0 ? css.length() : regionEnd);
        int at = region.indexOf(selector + " {");
        assertTrue(at >= 0, "大档媒体查询里找不到 " + selector + " 的规则块");
        return region.substring(at, region.indexOf('}', at) + 1);
    }

    private static int px(String ruleBlock, String property) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile(property + "\\s*:\\s*(\\d+)px").matcher(ruleBlock);
        assertTrue(m.find(), "规则块里没有 " + property + "，实际：" + ruleBlock);
        return Integer.parseInt(m.group(1));
    }

    private static int[] hexColor(String ruleBlock) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("color\\s*:\\s*#([0-9a-fA-F]{6})").matcher(ruleBlock);
        assertTrue(m.find(), "规则块里没有十六进制 color，实际：" + ruleBlock);
        int rgb = Integer.parseInt(m.group(1), 16);
        return new int[] {(rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF};
    }

    /**
     * 明细跟标题钉的是**底边**，且是灰色的注解、字号明显比标题小一档。
     *
     * <p>标题的文字住在自己的 {@code <translation>} 子元素里，ApricityUI 算这一项的基线会退化成
     * 整个盒子高，跟自身带文字的明细差一截，所以靠 {@code baseline} 对不齐；改成 {@code flex-end}
     * 把两个盒子的底边钉在一起——明细比标题矮一档（9→8 / 13→12），盒子更矮，但底边仍是同一条线，
     * 所以既不撑卡头行高、底边也对齐。字号必须严格小于标题（{@code <}，不是 {@code <=}）。</p>
     */
    @Test
    void card_detail_pins_the_bottom_edge_and_stays_a_grey_annotation() throws IOException {
        String css = resource("worldbox/pages/hud/hud.css");
        String head = ruleBlock(css, ".wb-card-head");
        assertTrue(head.contains("align-items: flex-end"),
                "卡头要对齐底边（align-items: flex-end），实际：" + head);

        // 两档都断：小档在基档，大档在 @media (min-height:300px) 里
        int smallDetail = px(ruleBlock(css, ".wb-card-detail"), "font-size");
        int smallTitle = px(ruleBlock(css, ".wb-card-name"), "font-size");
        assertTrue(smallDetail < smallTitle, "小档明细字号必须严格小于标题（明细 " + smallDetail
                + "px 标题 " + smallTitle + "px），否则看不出注解、也撑高卡头");
        int largeDetail = px(mediaRuleBlock(css, ".wb-card-detail"), "font-size");
        int largeTitle = px(mediaRuleBlock(css, ".wb-card-name"), "font-size");
        assertTrue(largeDetail < largeTitle, "大档明细字号必须严格小于标题（明细 " + largeDetail
                + "px 标题 " + largeTitle + "px），否则看不出注解、也撑高卡头");

        int[] rgb = hexColor(ruleBlock(css, ".wb-card-detail"));
        int saturation = Math.max(rgb[0], Math.max(rgb[1], rgb[2])) - Math.min(rgb[0], Math.min(rgb[1], rgb[2]));
        assertTrue(saturation <= 24, "明细要灰色注解（饱和度 " + saturation + " > 24），实际 #"
                + String.format("%02x%02x%02x", rgb[0], rgb[1], rgb[2]));
        assertTrue(!(rgb[0] > 200 && rgb[1] > 170 && rgb[2] < 120),
                "明细不许用黄色强调色，实际 #" + String.format("%02x%02x%02x", rgb[0], rgb[1], rgb[2]));
    }
}
