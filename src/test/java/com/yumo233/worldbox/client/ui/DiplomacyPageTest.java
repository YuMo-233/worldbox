package com.yumo233.worldbox.client.ui;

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
 * 外交面板的「页面 ↔ 代码 ↔ 语言文件」契约（工单 Item 123 §2，G321）。
 *
 * <p>{@link DiplomacyScreen} 靠 {@code getElementById} 找元素、靠 {@code <translation>} 出中文：
 * id 拼错、页面没进 {@link HudResources#UI_FILES}、语言键只加了一边，界面在真机上就是一片空白或一串
 * {@code worldbox.diplomacy.*}。这里用纯文本把三件事钉死，不起客户端。</p>
 */
class DiplomacyPageTest {

    private static final Pattern TRANSLATION = Pattern.compile("<translation>([^<]+)</translation>");

    private static String resource(String path) throws IOException {
        try (InputStream in = DiplomacyPageTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "classpath 里没有 " + path + "（没打进 jar 或者路径写错）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void keyHintCannotJoinTheParagraphWrapper() throws IOException {
        String html = resource("worldbox/pages/hud/diplomacy.html");
        assertTrue(html.contains("wb-letter-keys"));
        assertTrue(html.contains("label-title"));
        assertTrue(html.contains("class=\"wb-letter-keys\" id=\"ui-keyhint\""));
        String css = resource("worldbox/pages/hud/hud.css");
        assertTrue(css.contains(".wb-diplo .wb-letter-head { flex: 0 0 auto;"));
        assertTrue(css.lines().anyMatch(line -> line.contains(".wb-diplo .wb-letter-keys {")
                && line.contains("white-space: nowrap") && line.contains("font-size: 13px")));
    }

    @Test
    void titleAndActualLocalizedKeyHintFitOneLine() throws IOException {
        for (String language : List.of("zh_cn", "en_us")) {
            var strings = com.google.gson.JsonParser.parseString(resource("assets/worldbox/lang/" + language + ".json"))
                    .getAsJsonObject();
            String title = strings.get("worldbox.diplomacy.title").getAsString();
            for (String key : List.of("B", "Right Control")) {
                String hint = strings.get("worldbox.key.diplomacy.hint").getAsString().formatted(key);
                assertTrue(hint.contains(key) && hint.contains("Esc") && hint.lines().count() == 1);
                for (int w : new int[] {427, 1280, 640, (1280 + 2) / 3}) {
                    int inner = w <= 655 ? Math.min(w - 12, 400) - 14 : Math.min(w * 66 / 100, 484) - 20;
                    var header = DiplomacyPanelBudget.header(inner, title);
                    assertTrue(header.title() >= SetupPresets.boldWidth(title, 17));
                    assertTrue(header.keys() >= SetupPresets.textWidth(hint, 13), hint);
                    assertTrue(header.title() + 5 + header.keys() <= inner);
                }
            }
        }
    }

    @Test
    void onlyVisiblePortionOfSendButtonReceivesInput() {
        var send = new SetupHitTest.Box("ui-send", 292, 194, 122, 24);
        var panel = send.clippedTo(21, 8, 400, 218);
        org.junit.jupiter.api.Assertions.assertEquals(send, panel);
        var partial = send.clippedTo(21, 8, 400, 202);
        assertTrue(partial.contains(353, 209) && !partial.contains(353, 210));
        org.junit.jupiter.api.Assertions.assertNull(send.clippedTo(21, 8, 400, 186));
    }

    @Test
    void pageHasEveryIdTheScreenWrites() throws IOException {
        String html = resource("worldbox/pages/hud/diplomacy.html");
        String[] ids = {
                // 壳与状态
                "diplomacy", "ui-day", "ui-pending", "ui-role", "ui-msg", "ui-keyhint",
                "letter-tab-compose", "letter-recipients", "letter-draft", "letter-change", "letter-name",
                // 空栏占位（item 216 打回：空栏必须写「暂无」）
                "inbox-empty", "outbox-empty", "alliance-empty", "truce-empty", "targets-empty",
                // 写信 / 答复
                // 八种事项各占一格（item 259：点一下就选中，不再循环切换）
                "ui-type", "type-row-0", "ui-send", "input-target", "input-note",
                // 附庸区块（item 208；item 216 原来那份顶部两栏已让位，ui-suzerain 没了）
                "vassal-self", "vassal-request", "vassal-row-0", "vassal-line-0", "vassal-free-0",
        };
        for (String id : ids) {
            assertTrue(html.contains("id=\"" + id + "\""), "diplomacy.html 缺元素 id=" + id);
        }
        // 固定行池：每边 8 行、联盟/停战各 8 行 —— 数量必须跟 DiplomacyScreen 的常量对齐
        for (int i = 0; i < 8; i++) {
            for (String prefix : new String[] {"inbox-row-", "inbox-line-", "inbox-accept-",
                    "inbox-reject-", "inbox-counter-", "outbox-row-", "outbox-line-", "target-line-",
                    "type-row-"}) {
                assertTrue(html.contains("id=\"" + prefix + i + "\""), "缺行池元素 id=" + prefix + i);
            }
        }
        // 附庸区块是 item 208（#98）的 3 行池；item 216 原来那份 8 行已让位（PR #96）
        for (int i = 0; i < 3; i++) {
            assertTrue(html.contains("id=\"vassal-line-" + i + "\""), "缺附庸行 vassal-line-" + i);
        }
        assertTrue(!html.contains("id=\"vassal-line-3\""), "附庸行池只有 3 行（跟 DiplomacyScreen.VASSAL_ROWS 对齐）");
        // item 216：联盟与停战不再是 3 行硬上限
        for (int i = 0; i < 8; i++) {
            assertTrue(html.contains("id=\"alliance-line-" + i + "\""), "缺联盟行 alliance-line-" + i);
            assertTrue(html.contains("id=\"truce-line-" + i + "\""), "缺停战行 truce-line-" + i);
        }
        assertTrue(!html.contains("id=\"inbox-row-8\""), "行池多出来的行没有代码去填，别扩到 8 行以上");
        assertTrue(!html.contains("id=\"alliance-line-8\""), "联盟行池别超过 DiplomacyScreen 的 ALLIANCE_ROWS");
    }

    @Test
    void everyPageTranslationKeyExistsInBothLanguages() throws IOException {
        String html = resource("worldbox/pages/hud/diplomacy.html");
        String zh = resource("assets/worldbox/lang/zh_cn.json");
        String en = resource("assets/worldbox/lang/en_us.json");

        Matcher matcher = TRANSLATION.matcher(html);
        List<String> keys = new ArrayList<>();
        while (matcher.find()) {
            if (!keys.contains(matcher.group(1))) {
                keys.add(matcher.group(1));
            }
        }
        assertTrue(keys.size() >= 8, "页面里的语言键太少，八成忘了用 <translation>：" + keys);
        for (String key : keys) {
            assertTrue(key.startsWith("worldbox.diplomacy."), "外交面板的键必须挂在 worldbox.diplomacy.* 下：" + key);
            assertTrue(zh.contains("\"" + key + "\""), "zh_cn.json 缺键 " + key);
            assertTrue(en.contains("\"" + key + "\""), "en_us.json 缺键 " + key);
        }
    }

    @Test
    void pageLeaksNoEnglishFieldNames() throws IOException {
        String html = resource("worldbox/pages/hud/diplomacy.html");
        // 红线（工单）：玩家看到的是中文句子，页面里不许出现存档字段名，也不许 key = value 那种写法
        for (String forbidden : new String[] {"polityId", "mailType", "warPrepDays", "typeOrdinal",
                "fromPolityId", "toPolityId", "mailId"}) {
            assertTrue(!html.contains(forbidden), "页面里漏出了英文字段名 " + forbidden);
        }
        assertTrue(!html.contains(" = "), "页面里不许出现 key = value 这种写法");
    }

    @Test
    void pageShipsWithTheHudBundle() {
        assertTrue(HudResources.UI_FILES.contains("diplomacy.html"),
                "新页面必须加进 UI_FILES，否则客户端启动时不会解压，ApricityScreen 会拿到空文档");
        assertTrue(HudResources.UI_FILES.contains("hud.css"), "样式表要一起解压");
        assertTrue(Integer.parseInt(HudResources.UI_VERSION) >= 7,
                "加了 diplomacy.html 与配套 css 之后 UI_VERSION 要 >= 7（当前 " + HudResources.UI_VERSION + "）");
    }

    @Test
    void diplomacyStylesExist() throws IOException {
        String css = resource("worldbox/pages/hud/hud.css");
        for (String selector : new String[] {".wb-diplo {", ".wb-diplo-cols", ".wb-diplo-col",
                ".wb-diplo-row", ".wb-diplo-text", ".wb-btn-bad"}) {
            assertTrue(css.contains(selector), "hud.css 缺样式：" + selector);
        }
    }
}
