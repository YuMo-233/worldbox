package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * 选中城市面板的四行决策指标（item 258）：幸福 / 科技 / 等级 / 疆域，各带一张行首 PNG 图标。
 *
 * <p>这三件事起客户端也只能靠人眼盯，所以在这里用纯文本钉死：</p>
 * <ul>
 *   <li><b>四行都在面板里、顺序对</b>：面板只认 &lt;img&gt; 行首图标 + 文字并列的写法 ——
 *       {@code setTextContent} 会冲掉子节点，所以图标必须是行的子元素、排在文字前面。</li>
 *   <li><b>图标是现有 16 张里的 4 张</b>：不许 emoji、不许新画，src 只能指到
 *       {@code /worldbox/icons/<name>.png}。</li>
 *   <li><b>数值只从快照来</b>：SelectionPanel 里读的是 {@code CityInfo} 的
 *       happiness / tech / tier / territoryRadius，没有自己算的数。</li>
 * </ul>
 */
class DecisionRowPanelTest {

    /** 四行决策指标：行 id、图标名（resources 下同名 PNG）、翻译键。 */
    private static final String[][] ROWS = {
            {"sel-row-happiness", "happiness", "worldbox.panel.happiness"},
            {"sel-row-tech", "tech", "worldbox.panel.tech"},
            {"sel-row-tier", "tier", "worldbox.panel.tier"},
            {"sel-row-territory", "territory", "worldbox.panel.territory"},
    };

    private static String resource(String path) throws IOException {
        try (InputStream in = DecisionRowPanelTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "classpath 里没有 " + path + "（没打进 jar 或者路径写错）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String mainSource(String relative) throws IOException {
        Path path = Path.of("src/main", relative);
        assertTrue(Files.isRegularFile(path),
                "找不到被测源码 " + path.toAbsolutePath() + "（测试的工作目录必须是工程根）");
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** 取 HTML 里某个带 id 的 div 整行（从开标签到下一个 </div>）。 */
    private static String rowHtml(String html, String id) {
        int start = html.indexOf("id=\"" + id + "\"");
        assertTrue(start >= 0, "panel.html 里没有 #" + id + " 这一行");
        start = html.lastIndexOf("<div", start);
        assertTrue(start >= 0, "#" + id + " 前面找不到开标签");
        int end = html.indexOf("</div>", start);
        assertTrue(end > start, "#" + id + " 这一行没有闭合");
        return html.substring(start, end);
    }

    @Test
    void fourDecisionRowsCarryLeadingIcon() throws IOException {
        String html = resource("worldbox/pages/hud/panel.html");
        int previous = -1;
        for (String[] row : ROWS) {
            String id = row[0];
            String icon = row[1];
            String key = row[2];
            int at = html.indexOf("id=\"" + id + "\"");
            assertTrue(at > previous, "#" + id + " 没在面板城行区里、或顺序不对（幸福/科技/等级/疆域）");
            previous = at;
            String htmlRow = rowHtml(html, id);
            String suffix = id.substring("sel-row-".length());
            assertTrue(htmlRow.contains("wb-row wb-selcity"), "#" + id + " 要是城行组（.wb-row.wb-selcity）");
            assertTrue(htmlRow.contains("<img class=\"wb-ico\" src=\"/worldbox/icons/" + icon + ".png\" alt=\"\">"),
                    "#" + id + " 行首没挂 " + icon + ".png 图标：" + htmlRow.strip());
            int imgAt = htmlRow.indexOf("<img ");
            int keyAt = htmlRow.indexOf("id=\"lb-" + suffix + "\"");
            assertTrue(imgAt >= 0 && keyAt > imgAt,
                    "#" + id + " 的图标要排在标签前面（图标在行首）：" + htmlRow.strip());
            assertTrue(htmlRow.contains("<translation>" + key + "</translation>"),
                    "#" + id + " 的标签要用翻译键 " + key);
            assertTrue(htmlRow.contains("id=\"sel-" + suffix + "\">-</span>"),
                    "#" + id + " 少了数值元素 #sel-" + suffix + "（占位必须是 -）");
        }
    }

    @Test
    void iconsAreExistingPngs() throws IOException {
        for (String[] row : ROWS) {
            String icon = row[1];
            try (InputStream in = DecisionRowPanelTest.class.getClassLoader()
                    .getResourceAsStream("assets/worldbox/textures/gui/icons/" + icon + ".png")) {
                assertNotNull(in, "图标 " + icon + ".png 不在 assets/worldbox/textures/gui/icons/ 里（不许新画）");
                byte[] head = in.readNBytes(8);
                assertEquals(0x89, head[0] & 0xFF, icon + ".png 不是 PNG（不许 emoji / 别的格式）");
                assertEquals('P', head[1]);
            }
        }
    }

    @Test
    void valuesComeFromSnapshotOnly() throws IOException {
        String src = mainSource("java/com/yumo233/worldbox/client/ui/SelectionPanel.java");
        String[][] fields = {
                {"sel-happiness", "happiness"},
                {"sel-tech", "tech"},
                {"sel-tier", "tier"},
                {"sel-territory", "territoryRadius"},
        };
        for (String[] field : fields) {
            String element = field[0];
            String accessor = field[1];
            assertTrue(src.contains("setText(doc, \"" + element + "\", Integer.toString(city." + accessor + "()))"),
                    element + " 必须直接取快照里的 city." + accessor + "()，不许自己编数");
            assertFalse(src.contains("\"" + element + "\", \"\""), "没有 " + element + " 的写死文案");
        }
        assertTrue(src.contains(".append('|').append(city == null ? -1 : city.happiness())"),
                "刷新键要带 happiness，不然幸福变了面板不重画");
        assertTrue(src.contains(".append('|').append(city == null ? -1 : city.tech())"),
                "刷新键要带 tech，不然科技变了面板不重画");
        assertTrue(src.contains(".append('|').append(city == null ? -1 : city.territoryRadius())"),
                "刷新键要带 territoryRadius，不然疆域变了面板不重画");
    }

    @Test
    void labelsExistInBothLanguages() throws IOException {
        String zh = resource("assets/worldbox/lang/zh_cn.json");
        String en = resource("assets/worldbox/lang/en_us.json");
        String[] zhLabels = {"幸福", "科技", "等级", "疆域"};
        String[] enLabels = {"Happiness", "Tech", "Tier", "Territory"};
        for (int i = 0; i < ROWS.length; i++) {
            String key = ROWS[i][2];
            assertTrue(zh.contains("\"" + key + "\": \"" + zhLabels[i] + "\""), "zh_cn.json 缺 " + key);
            assertTrue(en.contains("\"" + key + "\": \"" + enLabels[i] + "\""), "en_us.json 缺 " + key);
        }
    }

    @Test
    void smallViewportFoldsRowsBeyondTheKeepBudget() throws IOException {
        String css = resource("worldbox/pages/hud/hud.css");
        String html = resource("worldbox/pages/hud/panel.html");
        String hud = mainSource("java/com/yumo233/worldbox/client/ui/AuiHud.java");

        // 折哪几行不再由 CSS 写死：只剩「挂了 wb-folded 就藏」这一条，挂谁来由 Java 按真实行数算。
        int rule = css.indexOf("body.wb-small-view .wb-folded");
        assertTrue(rule >= 0,
                "hud.css 要有 body.wb-small-view .wb-folded —— 折哪几行改成 AuiHud 按真实行数挂类了");
        int open = css.indexOf('{', rule);
        int close = css.indexOf('}', open);
        assertTrue(open > 0 && close > open, "body.wb-small-view .wb-folded 规则没有正常闭合");
        assertTrue(css.substring(open + 1, close).contains("display: none"),
                "body.wb-small-view .wb-folded 里要 display: none");

        // 保留数是常量、阈值来自 OverlayBudget：想改口径只改一处，不许再写 400。
        assertTrue(hud.contains("FOLD_KEEP_CITY = 4"), "城行保留数要是常量 4（AuiHud.FOLD_KEEP_CITY）");
        assertTrue(hud.contains("FOLD_KEEP_ARMY = 3"), "军行保留数要是常量 3（AuiHud.FOLD_KEEP_ARMY）");
        assertTrue(hud.contains("OverlayBudget.SMALL_VIEWPORT_HEIGHT"),
                "小视口档阈值只能取 OverlayBudget，不许再写死 400");
        assertTrue(hud.contains("markFolded(document, \"wb-selcity\", fold.keepCity())")
                        && hud.contains("markFolded(document, \"wb-selarmy\", fold.keepArmy())")
                        && hud.contains("SelectionFold.of("),
                "多出来的城/军行要由 AuiHud.markFolded 按 SelectionFold 算的保留数挂 wb-folded，不能靠 CSS 写死行 id");
        assertTrue(hud.contains("setBadgeText(document, \"sel-more-city\"")
                        && hud.contains("setBadgeText(document, \"sel-more-army\""),
                "角标数字要由 AuiHud 按真实被折行数写，不能留 HTML 里的静态数");

        // 四行决策指标仍在面板里，且都带 wb-selcity —— 计数和折行都按这个类走。
        for (String[] row : ROWS) {
            assertTrue(rowHtml(html, row[0]).contains("wb-selcity"),
                    "#" + row[0] + " 要带 wb-selcity，不带类 AuiHud 数不到，也就折不到");
        }
        for (String id : new String[] {"sel-more-city", "sel-more-army"}) {
            assertTrue(rowHtml(html, id).contains("wb-sel-more"),
                    "#" + id + " 要带 wb-sel-more（计数时跳过角标自己）");
        }
    }

    @Test
    void uiVersionCoversTheDecisionRows() {
        assertTrue(Integer.parseInt(HudResources.UI_VERSION) >= 22,
                "改了 panel.html / hud.css 之后 UI_VERSION 要 ≥ 22（当前 " + HudResources.UI_VERSION + "）");
    }
}
