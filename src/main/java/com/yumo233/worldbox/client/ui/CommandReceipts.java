package com.yumo233.worldbox.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Util;

import com.yumo233.worldbox.net.CommandReceiptPayload;

/**
 * 沙盘里的命令回执（Item 255）：把 {@link CommandReceiptPayload} 从收件箱搬到左下角一叠淡出的小字。
 *
 * <p>为什么要有：沙盘维度把原版聊天层藏掉了，敲错一条命令屏幕上什么反应都没有，玩家只能干瞪眼。</p>
 *
 * <p>画在<b>左下角</b>：顶部状态条、右上选中面板、底部中间的上帝面板都占着位，左下是空的。</p>
 *
 * <p>这一层<b>不受</b> {@code hud} 总开关与 AUI 可用性影响 —— 它是错误反馈，不是装饰；
 * 面板关光了也不能连"命令打错了"都不告诉你。</p>
 */
public final class CommandReceipts {

    private static final int MARGIN = 6;
    private static final int LINE_HEIGHT = 10;
    /** 回执底衬（跟兜底 HUD 其他行同款半透明黑）。 */
    private static final int BACKDROP = 0xC0000000;
    /** 成功回执：白字带阴影。 */
    private static final int COLOR_OK = 0xFFFFFFFF;
    /** 失败回执：淡红，一眼看出是报错（不用图标、不用 emoji）。 */
    private static final int COLOR_FAIL = 0xFFFF9090;

    private static final CommandReceiptLines LINES = new CommandReceiptLines();

    private CommandReceipts() {}

    /** 每客户端 tick 调一次：把收件箱抽干。必须在渲染前，渲染那边只管画。 */
    public static void tick(Minecraft minecraft) {
        if (minecraft.level == null) {
            LINES.clear();
            return;
        }
        CommandReceiptPayload payload;
        long now = Util.getMillis();
        while ((payload = CommandReceiptPayload.poll()) != null) {
            LINES.push(payload.message(), payload.ok(), now);
        }
    }

    /**
     * 画这一叠。{@code render} 里在 AUI 兜底判断<b>之前</b>调（AUI 可用时也要看得见）。
     */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (minecraft.level == null || minecraft.font == null) {
            return;
        }
        long now = Util.getMillis();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();
        int maxWidth = width - MARGIN * 2;
        java.util.List<CommandReceiptLines.Line> lines = LINES.visible(now);
        if (lines.isEmpty()) {
            return;
        }
        // 出生顺序 = 从上到下（新的贴底），所以最老那条离底最远。
        int newestY = height - MARGIN - LINE_HEIGHT;
        for (int i = 0; i < lines.size(); i++) {
            CommandReceiptLines.Line line = lines.get(i);
            int alpha = CommandReceiptLines.alpha(now, line.bornMillis());
            if (alpha <= 0) {
                continue;
            }
            String text = minecraft.font.plainSubstrByWidth(line.text(), maxWidth);
            if (text.isEmpty()) {
                continue;
            }
            int textWidth = minecraft.font.width(text);
            int x = MARGIN;
            int y = newestY - (lines.size() - 1 - i) * LINE_HEIGHT;
            int backdrop = (BACKDROP & 0x00FFFFFF) | ((BACKDROP >>> 24) * alpha / 255) << 24;
            graphics.fill(x - 4, y - 2, x + textWidth + 4, y + LINE_HEIGHT, backdrop);
            int base = line.ok() ? COLOR_OK : COLOR_FAIL;
            int color = (base & 0x00FFFFFF) | (alpha << 24);
            graphics.drawString(minecraft.font, text, x, y, color, true);
        }
    }


    /** 调试 / 截图脚本用：当前挂着的条数。 */
    public static int visibleCount() {
        LINES.prune(Util.getMillis());
        return LINES.visible(Util.getMillis()).size();
    }
}
