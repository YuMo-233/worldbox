package com.yumo233.worldbox.client.ui;

/**
 * 名牌文字与图标的版面数学（纯函数，不碰 Minecraft 类，单测直接喂数字）。
 *
 * <p>为什么要有这个类：世界空间里「1 个字体像素 = 牌面像素 × 距离系数」算出来是 1.875 这种
 * 非整数倍，汉字笔画一会儿 1 像素一会儿 2 像素，糊成一坨（工单 §1）。改成在 GUI 层画之后，
 * 位置一律先按 <b>设备像素</b>取整，字号只允许整数倍 {@code k}，于是
 * {@code 1 个字体像素 = k × guiScale 个设备像素}，永远是整数 —— 这就是 G240 量的东西。</p>
 *
 * <p>版面坐标沿用改之前世界层的牌面像素坐标（{@code NAME_X=26} 那一套），所以观感不变；
 * 只是出口单位换成设备像素。</p>
 */
public final class NameplateTextLayout {

    /** 牌面尺寸（牌面像素），与 {@link NameplateLayout} 同一份来源。 */
    public static final int CITY_PLATE_W = NameplateLayout.PLATE_WIDTH_PIXELS;
    public static final int CITY_PLATE_H = NameplateLayout.PLATE_HEIGHT_PIXELS;
    public static final int ARMY_PLATE_W = NameplateLayout.ARMY_PLATE_WIDTH_PIXELS;
    public static final int ARMY_PLATE_H = NameplateLayout.ARMY_PLATE_HEIGHT_PIXELS;

    /** 版面（牌面像素，原点 = 牌面左上角，y 朝下），沿用改之前世界层的版面坐标。 */
    public static final float NAME_X = 26F;
    public static final float NAME_Y = 3F;
    /** 城名字号：改之前是 1.5 倍牌面像素，继续保持「城名比正文大」的层级。 */
    public static final float NAME_FONT_PX = 1.5F;
    public static final float POP_ICON = 11F;
    public static final float POP_ICON_X = 106F;
    public static final float POP_ICON_Y = 6F;
    public static final float POP_TEXT_X = 118F;
    public static final float POP_TEXT_Y = 7F;
    public static final float ROW2_ICON = 11F;
    public static final float ROW2_ICON_X = 4F;
    public static final float ROW2_ICON_Y = 25F;
    public static final float ROW2_TEXT_X = 17F;
    public static final float ROW2_TEXT_Y = 26F;
    /** 正文（人口 / 兵力 / 目标城）：改之前是 1 倍牌面像素。 */
    public static final float BODY_FONT_PX = 1.0F;
    public static final float TARGET_ICON_X = 46F;
    public static final float TARGET_TEXT_X = 59F;
    public static final float CROWN_X = 2F;
    public static final float CROWN_Y = -2F;
    public static final float ALLY_CELL = 11F;
    public static final float EDGE_MARGIN = 4F;
    /** 文字与图标之间、图标与文字之间的最小缝（牌面像素）。 */
    public static final float GAP = 3F;
    /** 字号最多放大到几倍（防御：牌面被放大 8 倍时别把字画到屏幕外）。 */
    public static final int MAX_TEXT_SCALE = 8;
    /** 原版点阵字一行占 9 个字体像素（8 像素字 + 1 像素基线间）。 */
    public static final int GLYPH_LINE_PX = 9;

    private NameplateTextLayout() {
    }

    /**
     * 一块牌在屏幕上的位置与文字内容。
     *
     * @param kind   {@link NameplateRenderer} 的 KIND_CITY / KIND_ARMY
     * @param left   牌面左上角（GUI 像素，含避让位移）
     * @param top    牌面左上角（GUI 像素，含避让位移）
     * @param width  牌面宽（GUI 像素）
     * @param height 牌面高（GUI 像素）
     * @param allies 第二行右侧同盟拼图占的格数（拼图本身还画在世界层，这里只给它让位）
     */
    public record Entry(int kind, String name, int population, int troops, String target,
            boolean capital, int allies, double left, double top, double width, double height) {
    }

    /** 文字宽度，量纲 = 字体像素（原版 {@code Font#width} 的返回值）。 */
    public record FontMetrics(int name, int population, int troops, int target) {
    }

    /**
     * 一帧的版面读数，单位一律是设备像素。单测拿它断言「不截断、不重叠、整数倍」。
     *
     * @param nameScale 城名：1 个字体像素 = {@code nameScale × guiScale} 个设备像素（整数）
     * @param rowScale  人口 / 兵力 / 目标：同上
     */
    public record Layout(int left, int top, int width, int height, int guiScale,
            int nameScale, int rowScale, int nameFontDev, int rowFontDev,
            int nameX, int nameY, int nameMaxFontPx,
            int popIconX, int popIconY, int popIconSize, int popX, int popY,
            int row2IconX, int row2IconY, int row2IconSize,
            int troopsX, int row2Y, int targetIconX, int targetX, int targetMaxFontPx,
            int crownX, int crownY, int crownSize, int mosaicLeft, boolean drawTarget) {

        /** 城名的设备像素/字体像素（G240 判据：整数）。 */
        public int nameDevicePerFontPixel() {
            return nameFontDev;
        }

        /** 小字（人口 / 兵力 / 目标）的设备像素/字体像素（G240 判据：整数）。 */
        public int rowDevicePerFontPixel() {
            return rowFontDev;
        }

        /** 城名文字右边界（设备像素，不含阴影）。 */
        public int nameRight(int nameFontWidth) {
            return nameX + nameFontWidth * nameFontDev;
        }

        /** 第一行文字下边界（设备像素）。 */
        public int nameBottom() {
            return nameY + GLYPH_LINE_PX * nameFontDev;
        }

        /** 第二行文字下边界（设备像素）。 */
        public int rowBottom() {
            return row2Y + GLYPH_LINE_PX * rowFontDev;
        }

        public int right() {
            return left + width;
        }

        public int bottom() {
            return top + height;
        }
    }

    /**
     * 版面计算：输入世界层给的 GUI 像素矩形，输出设备像素；返回 null 表示这块牌照现在的位置
     * 画字只会出格，不如不画。
     */
    public static Layout layout(Entry entry, int plateW, int plateH, int guiScale, FontMetrics metrics) {
        int scale = Math.max(1, guiScale);
        int left = (int) Math.round(entry.left() * scale);
        int top = (int) Math.round(entry.top() * scale);
        int width = (int) Math.round(entry.width() * scale);
        int height = (int) Math.round(entry.height() * scale);
        if (width < 24 || height < 10) {
            return null;
        }
        // 设备像素 / 牌面像素：常规机位 = 1.25 × guiScale，近处按距离缩小、远端按封顶放大。
        // 注意 width 上面已经乘过 guiScale（设备像素），所以 u 也是设备像素口径。
        double u = width / (double) plateW;
        int nameScale = textScale(u, scale, NAME_FONT_PX);
        int rowScale = textScale(u, scale, BODY_FONT_PX);
        int nameFontDev = nameScale * scale;
        int rowFontDev = rowScale * scale;

        int right = left + width;
        int margin = px(EDGE_MARGIN, u);
        int gap = px(GAP, u);

        int nameX = left + px(NAME_X, u);
        int nameY = top + px(NAME_Y, u);

        int popW = metrics.population() * rowFontDev;
        int popX = right - margin - popW;
        int popIconSize = iconPx(POP_ICON, u);
        int popIconX = popX - gap - popIconSize;
        int popIconY = top + px(POP_ICON_Y, u);
        int popY = top + px(POP_TEXT_Y, u);
        // 城名不许越过人口图标：右边距是硬边界
        int nameMaxFontPx = Math.max(1, (popIconX - gap - nameX) / nameFontDev);

        int row2IconSize = iconPx(ROW2_ICON, u);
        int row2IconX = left + px(ROW2_ICON_X, u);
        int row2IconY = top + px(ROW2_ICON_Y, u);
        int row2Y = top + px(ROW2_TEXT_Y, u);
        int troopsX = left + px(ROW2_TEXT_X, u);
        int troopsRight = troopsX + metrics.troops() * rowFontDev;

        // 同盟拼图还画在世界层，约占第二行右端 allies × 11 牌面像素
        int mosaicLeft = right - margin - entry.allies() * px(ALLY_CELL, u);
        int targetIconX = Math.max(left + px(TARGET_ICON_X, u), troopsRight + gap);
        int targetX = Math.max(targetIconX + row2IconSize + gap, left + px(TARGET_TEXT_X, u));
        int targetAvail = mosaicLeft - gap - targetX;
        boolean drawTarget = !entry.target().isEmpty() && targetAvail >= rowFontDev;
        int targetMaxFontPx = drawTarget ? Math.max(1, targetAvail / rowFontDev) : 0;

        int crownSize = iconPx(POP_ICON, u);
        int crownX = left + px(CROWN_X, u);
        int crownY = top + px(CROWN_Y, u);

        return new Layout(left, top, width, height, scale, nameScale, rowScale, nameFontDev, rowFontDev,
                snap(nameX, scale), snap(nameY, scale), nameMaxFontPx,
                snap(popIconX, scale), snap(popIconY, scale), popIconSize, snap(popX, scale), snap(popY, scale),
                snap(row2IconX, scale), snap(row2IconY, scale), row2IconSize,
                snap(troopsX, scale), snap(row2Y, scale), snap(targetIconX, scale), snap(targetX, scale),
                targetMaxFontPx,
                snap(crownX, scale), snap(crownY, scale), crownSize, mosaicLeft, drawTarget);
    }

    /**
     * 1 个字体像素放大成几个 GUI 像素（正整数 k）。
     *
     * <p>按「牌面这一帧一个牌面像素等于多少设备像素」反推，让字号跟着牌面一起长：
     * 常规机位（{@code u = 1.25 × guiScale}）配 {@code plateFontPx = 1.5} 得
     * {@code k = round(1.875) = 2}，配 {@code 1.0} 得 {@code k = round(1.25) = 1}。
     * 乘上整数 GUI 缩放后一定是整数个设备像素。</p>
     */
    public static int textScale(double devicePerPlatePixel, int guiScale, double platePixelsPerFontPixel) {
        double fontDev = platePixelsPerFontPixel * devicePerPlatePixel;
        int scale = (int) Math.round(fontDev / Math.max(1, guiScale));
        return scale < 1 ? 1 : Math.min(scale, MAX_TEXT_SCALE);
    }

    /** 牌面像素 → 设备像素，四舍五入（不想让字形、图标边界落在半像素上）。 */
    public static int px(float platePixels, double devicePerPlatePixel) {
        return (int) Math.round(platePixels * devicePerPlatePixel);
    }

    /**
     * 把设备像素坐标对齐到 GUI 像素整数倍。
     *
     * <p>pose 的单位是 GUI 像素，只有落在这个网格上，字形的每条边才落在整数设备像素上；
     * 差半个设备像素时最近邻过滤会把同一笔的竖线画成 2/3 像素混着，正是 G240 要消灭的东西。</p>
     */
    public static int snap(int devicePixel, int guiScale) {
        int scale = Math.max(1, guiScale);
        return Math.round(devicePixel / (float) scale) * scale;
    }

    /** 图标边长：牌面像素 → 设备像素，至少 6 个设备像素。 */
    public static int iconPx(float platePixels, double devicePerPlatePixel) {
        return Math.max(6, px(platePixels, devicePerPlatePixel));
    }
}
