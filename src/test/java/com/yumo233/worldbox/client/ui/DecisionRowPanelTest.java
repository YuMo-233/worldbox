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
    void smallViewportFoldsTheFourRowsIntoBadge() throws IOException {
        String css = resource("worldbox/pages/hud/hud.css");
        // 折叠段在文件里不止一处（日志框也有一档 400 高），所以把每个 @media (max-height: 400px)
        // 整块抠出来（按花括号配平），四行 id 只要出现在其中一块里就算折到了。
        StringBuilder folded = new StringBuilder();
        int media = css.indexOf("@media (max-height: 400px)");
        assertTrue(media >= 0, "hud.css 里找不到小视口折叠段");
        while (media >= 0) {
            int open = css.indexOf('{', media);
            int depth = 0;
            int at = open;
            for (; at < css.length(); at++) {
                char ch = css.charAt(at);
                if (ch == '{') {
                    depth++;
                } else if (ch == '}') {
                    depth--;
                    if (depth == 0) {
                        break;
                    }
                }
            }
            folded.append(css, media, Math.min(at + 1, css.length())).append('\n');
            media = css.indexOf("@media (max-height: 400px)", at + 1);
        }
        String block = folded.toString();
        for (String[] row : ROWS) {
            assertTrue(block.contains("#" + row[0]),
                    "小视口折叠段没把 #" + row[0] + " 折掉：预算只装得下 4 行，多出来的会顶到框外");
        }
        String html = resource("worldbox/pages/hud/panel.html");
        assertTrue(html.contains("id=\"sel-more-city\">+7</div>"),
                "小视口城行的折叠角标要写 +7（城墙/粮食/联盟 + 四行决策指标）");
    }

    @Test
    void uiVersionCoversTheDecisionRows() {
        assertTrue(Integer.parseInt(HudResources.UI_VERSION) >= 22,
                "改了 panel.html / hud.css 之后 UI_VERSION 要 ≥ 22（当前 " + HudResources.UI_VERSION + "）");
    }
}
