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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 名牌盟友格「纯王国色、无图标」＋{@code ally.png} 用在联盟这一级的契约（工单 Item 188）。
 *
 * <p>这两件事起客户端也只能靠人眼盯，所以在这里用纯文本钉死，不起客户端：</p>
 *
 * <ul>
 *   <li><b>格心不许有图案</b>：盟友格 / 附庸格的底色就是该政体的王国色，由世界层
 *       （{@code NameplateRenderer#drawCrestCells}、{@code #drawVassalTier}）铺满整格。
 *       历史错法是 {@code NameplateOverlay} 里有个 {@code blitCrest}，按格类型往格心再叠一个
 *       小房子图标 —— 于是「这一格是哪个王国」从看颜色变成看图案，同一块牌上出现两套颜色语义。</li>
 *   <li><b>{@code ally.png} 要真的被引用</b>：它是「联盟」这一级的图标，得站在外交面板联盟行的
 *       行首，而不是躺在 jar 里没人用。</li>
 * </ul>
 */
class NameplateAllyPlainCellTest {

    /** 一整个联盟行：行容器 + 行首图标 + 文字元素都在同一行 HTML 里才算数。 */
    private static final Pattern ALLIANCE_ROW = Pattern.compile(
            "<div class=\"wb-diplo-row\" id=\"alliance-row-(\\d+)\">"
                    + "<img class=\"wb-ico\" src=\"/worldbox/icons/ally\\.png\" alt=\"\">"
                    + "<div class=\"wb-hint\" id=\"alliance-line-(\\d+)\">");

    private static final String ALLY_ICON_SRC = "/worldbox/icons/ally.png";

    /** 外交面板的联盟行数（{@code DiplomacyScreen.ALLIANCE_ROWS}）。 */
    private static final int ALLIANCE_ROWS = 8;

    private static String resource(String path) throws IOException {
        try (InputStream in = NameplateAllyPlainCellTest.class.getClassLoader().getResourceAsStream(path)) {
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

    private static int countOf(String text, String needle) {
        int n = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            n++;
        }
        return n;
    }

    @Test
    void allianceIconStandsAtEveryAllianceRow() throws IOException {
        String html = resource("worldbox/pages/hud/diplomacy.html");
        Matcher m = ALLIANCE_ROW.matcher(html);
        int rows = 0;
        while (m.find()) {
            assertEquals(Integer.parseInt(m.group(1)), rows, "联盟行的 id 必须从 0 起连续排");
            assertEquals(m.group(1), m.group(2),
                    "第 " + m.group(1) + " 行的行容器编号与文字元素编号对不上");
            rows++;
        }
        assertEquals(ALLIANCE_ROWS, rows,
                "带 ally.png 行首图标的联盟行只有 " + rows + " 行，应该是 " + ALLIANCE_ROWS + " 行"
                        + "（图标与文字必须并列在 .wb-diplo-row 里：文字元素的 setTextContent 会冲掉子节点）");
    }

    @Test
    void allianceIconSitsInThePanelAllianceRow() throws IOException {
        String html = resource("worldbox/pages/hud/panel.html");
        int row = html.indexOf("id=\"sel-row-alliance\"");
        assertTrue(row >= 0, "面板上没有 #sel-row-alliance 这一行");
        int end = html.indexOf("</div>", row);
        assertTrue(end > row, "#sel-row-alliance 这一行没有闭合");
        String rowHtml = html.substring(row, end);
        assertTrue(rowHtml.contains(ALLY_ICON_SRC),
                "面板「同盟」一行没挂 ally.png 行首图标：" + rowHtml.strip());
        assertTrue(rowHtml.contains("id=\"sel-alliance\""),
                "面板「同盟」一行少了数值元素 #sel-alliance：" + rowHtml.strip());
    }

    @Test
    void uiVersionCoversTheAllyIcon() {
        // 页面与图标按 UI_VERSION 缓存：改了页面、加了图标却不加版本号，装了新包的客户端
        // 还在读上一版缓存，界面上根本看不到这个行首图标。
        assertTrue(Integer.parseInt(HudResources.UI_VERSION) >= 20,
                "加了 ally.png 的行首图标之后 UI_VERSION 要 ≥ 20（当前 " + HudResources.UI_VERSION + "）");
    }

    @Test
    void allyCellsCarryNoIcon() throws IOException {
        String src = mainSource("java/com/yumo233/worldbox/client/ui/NameplateOverlay.java");
        // 注释里会提到 {@code blitCrest} 这个名字（讲清为什么去掉），所以只禁「调用 / 声明」。
        assertFalse(src.contains("blitCrest("),
                "NameplateOverlay 里不该再有 blitCrest(...)：盟友格 / 附庸格的格心只许有王国色");
        assertEquals(3, countOf(src, "blitIcon(graphics,"),
                "图标只许出现在三处：牌左端圆形纹章、城主格右上角王冠角标、军牌旗；数量变了先确认口径");

        int start = src.indexOf("盟友格 / 附庸格里**不叠任何图案**");
        assertTrue(start > 0, "找不到「盟友格 / 附庸格里不叠任何图案」那段注释，说明格内绘制被改写过，先确认口径");
        int end = src.indexOf("private static void drawAllyList(", start);
        assertTrue(end > start, "找不到 drawAllyList 的方法声明");
        String cells = src.substring(start, end);
        assertFalse(cells.contains("blitIcon("),
                "盟友格 / 附庸格的格内绘制里出现了 blitIcon(...)：格心只许有该政体的王国色");
        assertFalse(cells.contains("icon("),
                "盟友格 / 附庸格的格内绘制里又去取图标资源了：格心只许有该政体的王国色");

        int listStart = end;
        int listEnd = src.indexOf("private static void fillDev(", listStart);
        assertTrue(listEnd > listStart, "找不到 fillDev 的方法声明");
        String list = src.substring(listStart, listEnd);
        assertFalse(list.contains("blitIcon("),
                "「+N」展开的名单里每行只许填该政体的王国色，不许叠图标");
    }
}
