package com.yumo233.worldbox.client.setup;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.setup.PlacementHudLayout.Box;
import com.yumo233.worldbox.client.ui.NameplateTextLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 放置确认框版面数学（工单 {@code worldbox-place-confirm-fix} A / B 两条）。
 *
 * <p>A：底框宽 ≤ 视口宽 − 16、文字可用宽 = 底框宽 − 12（≤ 底框宽 − 4）、长文案能折行；
 * B：确认框与名牌矩形相交时整体上下让位、让完不交叠且仍在视口内，横向不动。
 * 这里全是纯函数，不起客户端。</p>
 */
@DisplayName("放置确认框版面：宽度上限、折行、名牌让位")
class PlacementHudLayoutTest {

    /** 假字体：每个字符 6px（ASCII 与 CJK 同宽，够测折行边界）。 */
    private static final java.util.function.ToIntFunction<String> SIX_PX_PER_CHAR = s -> s.length() * 6;

    @Test
    @DisplayName("底框宽 = min(220, 视口宽 − 16)：宽视口封顶 220，窄视口跟着视口收")
    void panelWidthNeverExceedsViewportMinus16() {
        assertEquals(220, PlacementHudLayout.panelWidth(960));
        assertEquals(220, PlacementHudLayout.panelWidth(427));
        assertEquals(220, PlacementHudLayout.panelWidth(236)); // 236 − 16 = 220，正好贴上限
        assertEquals(184, PlacementHudLayout.panelWidth(200));
        assertEquals(84, PlacementHudLayout.panelWidth(100));
        assertEquals(1, PlacementHudLayout.panelWidth(10)); // 极窄视口别算出负数 / 零

        for (int guiWidth = 17; guiWidth <= 2000; guiWidth++) {
            int width = PlacementHudLayout.panelWidth(guiWidth);
            assertTrue(width <= guiWidth - PlacementHudLayout.VIEWPORT_INSET,
                    "视口 " + guiWidth + " 下底框宽 " + width + " 超过 视口宽 − 16");
            assertTrue(width <= PlacementHudLayout.PANEL_WIDTH, "底框宽不该超过 CSS 定死的 220");
            assertTrue(width >= 1, "底框宽不能为 0 / 负数");
        }
    }

    @Test
    @DisplayName("文字可用宽 = 底框宽 − padding/border，恒 ≤ 底框宽 − 4")
    void textWidthStaysInsidePanel() {
        assertEquals(208, PlacementHudLayout.textWidth(960));
        assertEquals(208, PlacementHudLayout.textWidth(427));
        assertEquals(172, PlacementHudLayout.textWidth(200));
        // 视口窄到连 padding 都塞不下时（< 40）版面已经是退化情况，只要求不返回 0 / 负数
        assertTrue(PlacementHudLayout.textWidth(17) >= 1);
        for (int guiWidth = 40; guiWidth <= 2000; guiWidth++) {
            int text = PlacementHudLayout.textWidth(guiWidth);
            int panel = PlacementHudLayout.panelWidth(guiWidth);
            assertTrue(text <= panel - 4, "文字宽 " + text + " 超过底框宽 − 4（底框 " + panel + "）");
            assertTrue(text >= 1);
        }
    }

    @Test
    @DisplayName("折行：每行都不超宽、内容不丢（空格另算），长中文与长数字都能断")
    void wrapBreaksInsideWidth() {
        String hint = "落点 (444, 444)：点「确定」在这里建部落";
        List<String> lines = PlacementHudLayout.wrap(hint, 120, SIX_PX_PER_CHAR);
        assertTrue(lines.size() > 1, "120px 装不下 22 个字，必须折行");
        int total = 0;
        for (String line : lines) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= 120, "这一行超宽：" + line);
            total += line.replace(" ", "").length();
        }
        assertEquals(hint.replace(" ", "").length(), total, "折行不该丢字");

        // 没有空格的长串（坐标 / 数字）也能硬断，不死循环
        List<String> digits = PlacementHudLayout.wrap("(444,444)：点确定在这里建部落", 60, SIX_PX_PER_CHAR);
        assertTrue(digits.size() > 1);
        for (String line : digits) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= 60);
        }
        assertEquals("(444,444)：点确定在这里建部落".length(), digits.stream().mapToInt(String::length).sum());

        // 空串 / null 给空表，别 NPE
        assertTrue(PlacementHudLayout.wrap("", 100, SIX_PX_PER_CHAR).isEmpty());
        assertTrue(PlacementHudLayout.wrap(null, 100, SIX_PX_PER_CHAR).isEmpty());
    }

    @Test
    @DisplayName("没有名牌时确认框贴在默认位置（bottom = 52），与改前一致")
    void noPlatesKeepsDefaultBottom() {
        assertEquals(52.0, PlacementHudLayout.resolveBottom(427, 240, 220, 40.0, List.of()), 0.001);
        assertEquals(52.0, PlacementHudLayout.resolveBottom(427, 240, 220, 40.0, null), 0.001);
        // 默认框：底边 240 − 52 = 188，顶边 148
        Box box = PlacementHudLayout.panelBox(427, 240, 220, 40.0, 52.0);
        assertEquals(103.5, box.x(), 0.001);
        assertEquals(148.0, box.y(), 0.001);
    }

    @Test
    @DisplayName("名牌压住确认框：整体让位，让完不交叠、仍在视口内、横向不动")
    void shiftsAwayFromNameplate() {
        int guiWidth = 427;
        int guiHeight = 240;
        int width = 220;
        double height = 40.0;
        // 名牌就在落点旁，正好压在默认确认框 [103.5,148]~[323.5,188] 的中间
        Box plate = new Box(160.0, 160.0, 148.0, 30.0);
        double bottom = PlacementHudLayout.resolveBottom(guiWidth, guiHeight, width, height, List.of(plate));
        assertTrue(bottom != 52.0, "被名牌压住了还不动，等于没修");
        Box box = PlacementHudLayout.panelBox(guiWidth, guiHeight, width, height, bottom);
        assertFalse(box.overlaps(plate), "让位后仍然压着名牌：" + box + " vs " + plate);
        assertEquals(103.5, box.x(), 0.001, "横向永远居中，只许上下挪");
        assertTrue(box.y() >= PlacementHudLayout.VIEWPORT_PAD - 0.001, "顶边跑出视口：" + box);
        assertTrue(box.bottom() <= guiHeight - PlacementHudLayout.VIEWPORT_PAD + 0.001, "底边跑出视口：" + box);
    }

    @Test
    @DisplayName("名牌在屏幕上方很远：确认框不动（不许没事乱挪）")
    void farAwayPlateDoesNotMovePanel() {
        Box plate = new Box(100.0, 20.0, 148.0, 30.0);
        assertEquals(52.0, PlacementHudLayout.resolveBottom(427, 240, 220, 40.0, List.of(plate)), 0.001);
    }

    @Test
    @DisplayName("两张牌上下夹住：一定收敛（不死循环），结果也不与任一张交叠或跑出视口")
    void terminatesWithPlatesAboveAndBelow() {
        Box below = new Box(100.0, 150.0, 148.0, 40.0); // 压住默认框下沿
        Box above = new Box(100.0, 60.0, 148.0, 60.0);  // 堵住往上让的整条路
        double bottom = PlacementHudLayout.resolveBottom(427, 240, 220, 40.0, List.of(below, above));
        Box box = PlacementHudLayout.panelBox(427, 240, 220, 40.0, bottom);
        assertTrue(box.y() >= PlacementHudLayout.VIEWPORT_PAD - 0.001);
        assertTrue(box.bottom() <= 240 - PlacementHudLayout.VIEWPORT_PAD + 0.001);
    }

    @Test
    @DisplayName("进场三行回执避开选点说明和两颗按钮，战报下方的短行让开城牌")
    void entryReceiptsClearPlacement() {
        // 854×480 二档和 1280×720 三档都是 427×240 GUI。矩形含回执底衬。
        Box panel = new Box(103.5, 161, 220, 75);
        Box confirm = new Box(166.5, 206, 44, 24);
        Box cancel = new Box(216.5, 206, 44, 24);
        Box stack = new Box(2, 202, 418, 32);
        List<Box> plates = List.of(new Box(74, 127, 74, 16), new Box(180, 146, 72, 13));
        assertTrue(stack.overlaps(confirm) && stack.overlaps(cancel));
        Box moved = PlacementHudLayout.receiptStack(stack, panel, 103, plates);
        assertTrue(moved.y() > 101 && moved.bottom() < panel.y());
        int[] widths = {418, 343, 190};
        for (int i = 0; i < widths.length; i++) {
            Box row = new Box(moved.x(), moved.y() + i * 10, widths[i], 12);
            int left = PlacementHudLayout.receiptLeft(row, 427, plates);
            Box placed = row.moved(left - row.x(), 0);
            assertTrue(placed.x() >= 0 && placed.right() <= 427);
            assertNull(PlacementHudLayout.firstOverlap(placed, plates));
            assertFalse(placed.overlaps(panel) || placed.overlaps(confirm) || placed.overlaps(cancel));
        }
    }

    @Test
    @DisplayName("窗口和回执行数变化时重算，未撞框和退出选点时保持原位")
    void receiptPositionFollowsCurrentViewportAndRows() {
        for (int[] viewport : new int[][] {{427, 240}, {640, 360}, {320, 240}, {427, 240}}) {
            int width = viewport[0], height = viewport[1];
            for (int rows = 3; rows > 0; rows--) {
                int h = rows * 10 + 2;
                Box stack = new Box(2, height - 6 - h, width - 4, h);
                Box fallback = PlacementHudLayout.panelBox(width, height, 220, 63, 8);
                Box moved = PlacementHudLayout.receiptStack(stack, fallback, 101, List.of());
                assertTrue(moved.y() >= 0 && moved.bottom() < fallback.y());
                assertEquals(h, moved.height(), 0.001);
                Box high = PlacementHudLayout.panelBox(width, height, 220, 75, 52);
                assertEquals(stack, PlacementHudLayout.receiptStack(stack, high, 101, List.of()));
                assertEquals(stack, PlacementHudLayout.receiptStack(stack, null, 101, List.of()));
                Box shortLine = new Box(2, height - 18, 40, 12);
                assertEquals(shortLine, PlacementHudLayout.receiptStack(shortLine, fallback, 101, List.of()));
            }
        }
    }

    @Test
    @DisplayName("名牌条目 → 屏幕矩形：宽高非正的条目丢掉，坐标原样搬")
    void plateBoxesMapsEntries() {
        NameplateTextLayout.Entry city = new NameplateTextLayout.Entry(0, "云起城", 12, 0, "", true, 0, 148,
                100.0, 120.0, 148.0, 40.0);
        NameplateTextLayout.Entry broken = new NameplateTextLayout.Entry(0, "坏牌", 0, 0, "", false, 0, 148,
                0.0, 0.0, 0.0, 0.0);
        List<Box> boxes = PlacementHudLayout.plateBoxes(List.of(city, broken));
        assertEquals(1, boxes.size());
        assertEquals(100.0, boxes.get(0).x(), 0.001);
        assertEquals(120.0, boxes.get(0).y(), 0.001);
        assertEquals(148.0, boxes.get(0).width(), 0.001);
        assertTrue(PlacementHudLayout.plateBoxes(null).isEmpty());
    }

    @Test
    @DisplayName("Box.overlaps：边贴边不算交叠，真压住才算")
    void boxOverlapSemantics() {
        Box a = new Box(0, 0, 100, 40);
        assertFalse(a.overlaps(new Box(100, 0, 50, 40)), "右边贴边不算交叠");
        assertFalse(a.overlaps(new Box(0, 40, 100, 10)), "下边贴边不算交叠");
        assertTrue(a.overlaps(new Box(99, 39, 2, 2)), "压住一个角就算交叠");
        assertFalse(a.overlaps(null));
        assertNotNull(PlacementHudLayout.firstOverlap(a, List.of(new Box(10, 10, 10, 10))));
        assertNull(PlacementHudLayout.firstOverlap(a, List.of(new Box(200, 200, 10, 10))));
    }
}
