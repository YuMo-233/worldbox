package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * {@code /worldbox help} 的常驻阅读面板（Item 651）。
 *
 * <p>原来的帮助走回执通道（{@link CommandReceipts} / {@code CommandReceiptPayload}）：
 * 回执队列 {@code MAX_VISIBLE = 3}、寿命 {@code LIFETIME + FADE = 6.8s}，
 * 39 行帮助被截成最后 3 行，再自己淡掉——这是 Item 255 的既有设计（判据），不改。
 * 需要的是「玩家能读完」，所以帮助整体换一条通道：服务端发 {@link com.yumo233.worldbox.net.HelpPayload}
 * （完整文本一次性到客户端），客户端开本面板常驻显示，滚轮滚动、Esc 关闭，不随回执消失。</p>
 *
 * <p>本类是 vanilla {@code Screen}（不是 AUI）：面板只需「读」，没有 HTML/CSS 的交互诉求；
 * 几何与滚动逻辑抽在 {@link HelpPanelLayout} 里，单测源集（看不到 {@code net.minecraft}）能直接测。</p>
 */
public final class HelpPanel extends Screen {

    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();

    /** 面板距屏幕边缘的边距（px）。 */
    private static final int MARGIN = 10;
    /** 标题区高度（px）。 */
    private static final int HEADER_HEIGHT = 26;
    /** 阅读区行高（px），跟 hud.css 的行高对齐。 */
    private static final int LINE_HEIGHT = 11;
    /** 阅读区距屏幕底边的边距（px）。 */
    private static final int FOOTER_MARGIN = MARGIN;

    /** 画在暗色 HUD 表面上的面板配色（设计语言 §2 token：bg-surface / text-raise / text-tertiary / accent）。 */
    private static final int PANEL_BACKDROP = 0xF8151519;
    private static final int PANEL_BORDER = 0x80FFFFFF;
    private static final int TITLE_COLOR = 0xFFEFE7D6;
    private static final int BODY_COLOR = 0xFFF7F1E3;
    private static final int HINT_COLOR = 0xFF8B7B63;
    private static final int ACCENT_COLOR = 0xFF8A3E14;

    /** 帮助原文按 {@code \n} 拆出来的原始行（换行前的宽度测量以它为输入）。 */
    private final List<String> rawLines;
    /** 展开后的阅读行（已按可用宽度换行）。 */
    private final List<String> lines = new ArrayList<>();
    /** 阅读区内容总高度（px）。 */
    private int contentHeight = 0;
    /** 当前滚动偏移（px，顶部对齐为 0）。 */
    private int scroll = 0;

    public HelpPanel(String text) {
        super(Component.literal("/worldbox help"));
        this.rawLines = HelpPanelLayout.linesOf(text);
    }

    /** 客户端侧开面板的入口：由 {@link com.yumo233.worldbox.net.HelpNetwork} 在渲染线程调用。 */
    public static void open(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.setScreen(new HelpPanel(text));
        }
    }

    /**
     * 沙盘服务器仍在推进，面板不应该把整个客户端冻住（对齐 {@code GameSetupScreen} 的同款取舍）。
     * vanilla {@code Screen} 没有「显示默认背景」开关，这里直接不画背景：背景由面板自绘。
     */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void init() {
        super.init();
        relayout();
    }

    @Override
    public void resize(Minecraft mc, int width, int height) {
        super.resize(mc, width, height);
        relayout();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        // 鼠标滚轮增量换算成像素：一次滚轮约翻三行。
        scroll -= scrollY * LINE_HEIGHT * 3;
        scroll = HelpPanelLayout.clampScroll(scroll, maxScroll());
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** 屏幕宽度变化后重算换行与滚动范围。字体未就绪时退化为「原始行不折行」，首帧之后必然有字体。 */
    private void relayout() {
        lines.clear();
        int maxWidth = Math.max(1, Math.min(width - 2 * MARGIN, HelpPanelLayout.MAX_PANEL_WIDTH));
        for (String raw : rawLines) {
            if (font == null) {
                lines.add(raw);
                continue;
            }
            lines.addAll(wrap(raw, maxWidth));
        }
        contentHeight = HelpPanelLayout.contentHeight(lines.size(), LINE_HEIGHT);
        scroll = HelpPanelLayout.clampScroll(scroll, maxScroll());
    }

    /** 按像素宽度把一行折成多行（按字符累加宽度，不做单词级对齐：帮助行基本是命令名 + 中文说明）。 */
    private List<String> wrap(String line, int maxWidth) {
        List<String> wrapped = new ArrayList<>();
        if (line.isEmpty()) {
            wrapped.add("");
            return wrapped;
        }
        int start = 0;
        while (start < line.length()) {
            int end = line.length();
            // 从整串往回缩到放得下为止：至少留一个字符，保证前进。
            while (end > start + 1 && font.width(line.substring(start, end)) > maxWidth) {
                end--;
            }
            wrapped.add(line.substring(start, end));
            start = end;
        }
        return wrapped;
    }

    /** 阅读区可用像素高度。 */
    private int bodyHeight() {
        int body = height - MARGIN - HEADER_HEIGHT - FOOTER_MARGIN;
        return Math.max(0, body);
    }

    private int maxScroll() {
        return HelpPanelLayout.contentHeight(lines.size(), LINE_HEIGHT) - bodyHeight();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float tickDelta) {
        int x = MARGIN;
        int y = MARGIN;
        int panelWidth = Math.min(width - 2 * MARGIN, HelpPanelLayout.MAX_PANEL_WIDTH);
        int panelHeight = height - 2 * MARGIN;

        graphics.fill(x, y, x + panelWidth, y + panelHeight, PANEL_BACKDROP);
        graphics.fill(x, y, x + 1, y + panelHeight, PANEL_BORDER);
        graphics.fill(x + panelWidth - 1, y, x + panelWidth, y + panelHeight, PANEL_BORDER);
        graphics.fill(x, y + panelHeight - 1, x + panelWidth, y + panelHeight, PANEL_BORDER);
        graphics.fill(x, y + HEADER_HEIGHT, x + panelWidth, y + HEADER_HEIGHT + 1, TITLE_COLOR);

        int bodyTop = y + HEADER_HEIGHT;
        int bodyBottom = height - FOOTER_MARGIN;

        graphics.enableScissor(x + 2, bodyTop, x + panelWidth - 2, bodyBottom);
        if (font != null) {
            graphics.drawString(font, getTitle().getString(), x + 8, y + 9, TITLE_COLOR, false);
            String hintText = Component.translatable("worldbox.hud.help.scroll_hint").getString();
            graphics.drawString(font, hintText, x + panelWidth - 8 - font.width(hintText), y + 9, HINT_COLOR, false);

            int maxVisibleLines = Math.max(0, (bodyBottom - bodyTop) / LINE_HEIGHT);
            int startIndex = HelpPanelLayout.firstVisibleLine(scroll, LINE_HEIGHT);
            for (int i = startIndex; i < Math.min(lines.size(), startIndex + maxVisibleLines); i++) {
                int lineY = bodyTop + (i - startIndex) * LINE_HEIGHT;
                graphics.drawString(font, lines.get(i), x + 8, lineY, BODY_COLOR, false);
            }
        }
        graphics.disableScissor();

        if (font != null && contentHeight > bodyHeight()) {
            drawScrollbar(graphics, x + panelWidth - 4, bodyTop, panelHeight - HEADER_HEIGHT);
        }
    }

    /** 内容超出阅读区时画一根位置指示条。 */
    private void drawScrollbar(GuiGraphics graphics, int x, int y, int panelBodyHeight) {
        int thumbHeight = Math.max(8, (int) ((float) bodyHeight() / contentHeight * panelBodyHeight));
        int usable = Math.max(0, panelBodyHeight - thumbHeight);
        int range = Math.max(1, contentHeight - bodyHeight());
        int thumbY = y + HelpPanelLayout.clampScroll(scroll, maxScroll()) * usable / range;
        graphics.fill(x, y, x + 2, y + panelBodyHeight, 0x40000000);
        graphics.fill(x, thumbY, x + 2, thumbY + thumbHeight, ACCENT_COLOR);
    }
}
