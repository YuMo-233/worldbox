package com.yumo233.worldbox.client.ui;

/**
 * 名牌文字与图标的版面数学（纯函数，不碰 Minecraft 类，单测直接喂数字）。
 *
 * <p>为什么要有这个类：世界空间里「1 个字体像素 = 牌面像素 × 距离系数」算出来是 1.875 这种
 * 非整数倍，汉字笔画一会儿 1 像素一会儿 2 像素，糊成一坨（工单 §1）。改成在 GUI 层画之后，
 * 位置一律先按 <b>设备像素</b>取整，字号只允许 <b>整数个设备像素</b>，于是
 * 1 个字体像素恒等于整数个设备像素 —— 这就是 G240 量的东西。</p>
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
    /**
     * 城名字号：改之前是 1.5 倍牌面像素。常规机位取整后与正文同为 1 个 GUI 像素，
     * 「城名看着大一档」靠的是汉字字形本身更高（行盒 9 vs 7 个字体像素），不是字号倍数。
     */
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
    /**
     * 还能读出字的最小牌面宽（设备像素）。
     *
     * <p>160 = 城牌 148 牌面像素 × 1.081：少于 160 时 1 个字体像素摊不到 2 个设备像素，
     * 字就糊了（2026-12-08 监工按实拍定：600 格起肉眼已不可读）。按 u=320/d 折算，
     * 城牌 ≈296 格、军牌 ≈324 格；这是版面边界，不是为过验收设的门槛。</p>
     */
    public static final int MIN_PLATE_W_DEVICE_PIXELS = 160;
    /** 版面还摆得下的最小牌面高（设备像素）；牌宽达标时恒不生效，留作防御。 */
    public static final int MIN_PLATE_H_DEVICE_PIXELS = 10;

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
     * @param guiScale     本帧的 GUI 缩放（≥1）
     * @param nameFontDev  城名：1 个字体像素 = {@code nameFontDev} 个<b>设备</b>像素（整数，G240 量的就是它）
     * @param rowFontDev   人口 / 兵力 / 目标：同上
     */
    public record Layout(int left, int top, int width, int height, int guiScale,
            int nameFontDev, int rowFontDev,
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

        /** 城名 pose 的缩放倍数（单位是 GUI 像素，乘上 GUI 缩放就是 {@link #nameDevicePerFontPixel()}）。 */
        public float nameScaleFactor() {
            return nameFontDev / (float) Math.max(1, guiScale);
        }

        /** 小字 pose 的缩放倍数（同上）。 */
        public float rowScaleFactor() {
            return rowFontDev / (float) Math.max(1, guiScale);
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
     * 所有可读判据的唯一一条线：牌面投到屏幕上以后，还摆得下这套版面吗。
     *
     * <p>输入是 GUI 像素（屏幕框），内部先乘 GUI 缩放换成设备像素再比 {@link #MIN_PLATE_W_DEVICE_PIXELS}×
     * {@link #MIN_PLATE_H_DEVICE_PIXELS}。渲染器的距离剔除与 {@link #layout} 都走这一个判据——
     * 不许在别处再写屏幕缩放常量（2026-12-07 主人拍板，替掉 #9 的 {@code MIN_READABLE_SCREEN_SCALE}；
     * 2026-12-08 把宽度线由 24 提到 160，见常量注释）。</p>
     */
    /** 牌面文字至少要有这么多设备像素高：只有 1 个设备像素的笔画糊成一团，等于没字。 */
    public static final int MIN_TEXT_DEVICE_PIXELS = 2;

    /**
     * 城名那一行在给定屏幕宽度下会画成几个设备像素——与 {@link #layout} 同一套算法，
     * 给渲染器提前剔除用（低 GUI 缩放下牌面还在、字已经糊成 1 像素，就别画空板子）。
     */
    public static int nameFontDevicePixels(double widthGui, double plateWidth, int guiScale) {
        int scale = Math.max(1, guiScale);
        double devicePerPlatePixel = Math.round(widthGui * scale) / Math.max(1.0, plateWidth);
        return textDevicePixels(devicePerPlatePixel, scale, NAME_FONT_PX);
    }

    public static boolean isReadable(double widthGui, double heightGui, int guiScale) {
        int scale = Math.max(1, guiScale);
        return Math.round(widthGui * scale) >= MIN_PLATE_W_DEVICE_PIXELS
                && Math.round(heightGui * scale) >= MIN_PLATE_H_DEVICE_PIXELS;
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
        if (!isReadable(entry.width(), entry.height(), guiScale)) {
            return null;
        }
        // 设备像素 / 牌面像素：常规机位 = 1.25（牌面恒按物理像素打底，与 GUI 缩放无关），
        // 近处按距离缩小、远端按封顶放大。
        // 注意 width 上面已经乘过 guiScale（设备像素），所以 u 也是设备像素口径。
        double u = width / (double) plateW;

        int right = left + width;
        int bottom = top + height;
        int margin = px(EDGE_MARGIN, u);
        int gap = px(GAP, u);

        int nameX = left + px(NAME_X, u);
        int nameY = top + px(NAME_Y, u);
        int row2Y = top + px(ROW2_TEXT_Y, u);

        int nameFontDev = textDevicePixels(u, scale, NAME_FONT_PX);
        int rowFontDev = textDevicePixels(u, scale, BODY_FONT_PX);
        // 竖向兜底：牌面在屏幕上只有 40～44 牌面像素 × 1.25 = 50 设备像素高，GUI 缩放 ≥3 时
        // 两行「至少 1 个 GUI 像素」的字塞不下 —— 按剩下的高度收字号，仍是整数个设备像素，
        // 只是比提示行小一档；GUI 缩放 1/2（主人常用）时这条兜底不生效，字与提示行同档。
        // 用的起点是 snap 之后的 y：字实际从那儿开始画，按没 snap 的坐标算会少留 1～(guiScale-1) 像素。
        int nameYSnap = snap(nameY, scale);
        int row2YSnap = snap(row2Y, scale);
        nameFontDev = Math.min(nameFontDev, Math.max(1, (row2YSnap - nameYSnap) / GLYPH_LINE_PX));
        rowFontDev = Math.min(rowFontDev, Math.max(1, (bottom - row2YSnap) / (GLYPH_LINE_PX - 1)));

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

        return new Layout(left, top, width, height, scale, nameFontDev, rowFontDev,
                snap(nameX, scale), snap(nameY, scale), nameMaxFontPx,
                snap(popIconX, scale), snap(popIconY, scale), popIconSize, snap(popX, scale), snap(popY, scale),
                snap(row2IconX, scale), snap(row2IconY, scale), row2IconSize,
                snap(troopsX, scale), snap(row2Y, scale), snap(targetIconX, scale), snap(targetX, scale),
                targetMaxFontPx,
                snap(crownX, scale), snap(crownY, scale), crownSize, mosaicLeft, drawTarget);
    }

    /**
     * 1 个字体像素占几个<b>设备</b>像素（正整数，G240 判据量到的就是它）。
     *
     * <p>先按牌面大小定（{@code platePixelsPerFontPixel × devicePerPlatePixel} 四舍五入），
     * 再抬到至少 1 个 GUI 像素：GUI 缩放 2 时城名与正文都是 2 设备像素，和「视角被强制…」
     * 提示行一模一样，也不会出现半个字体像素的糊字。牌面被放大时字号跟着长，
     * 封顶 {@link #MAX_TEXT_SCALE} 个 GUI 像素。</p>
     */
    public static int textDevicePixels(double devicePerPlatePixel, int guiScale, double platePixelsPerFontPixel) {
        int scale = Math.max(1, guiScale);
        int dev = (int) Math.round(platePixelsPerFontPixel * devicePerPlatePixel);
        return Math.max(scale, Math.min(dev, MAX_TEXT_SCALE * scale));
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
