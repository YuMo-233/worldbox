package com.yumo233.worldbox.client.ui;

/**
 * 名牌文字与飘带版面的数学（纯函数，不碰 Minecraft 类，单测直接喂数字）。
 *
 * <p>item 184 照原作重做后，一块牌上只有<b>一行</b>：{@code <城名> <人口>}（军队牌是
 * {@code 军队 <编号> <箭头> <目的地>}），文字取所属王国色。所以这一份只剩四个问题要算：
 * 飘带多宽、一行文字摆哪、字号取几、什么时候干脆不画。</p>
 *
 * <p>为什么字号仍要按设备像素取整：世界空间里「1 个字体像素 = 牌面像素 × 距离系数」算出来
 * 是 1.875 这种非整数倍，汉字笔画一会儿 1 像素一会儿 2 像素，糊成一坨（工单 §1）。
 * 在 GUI 层画之后，位置一律先按 <b>设备像素</b>取整，字号只允许 <b>整数个设备像素</b>
 * （G240 量的就是它）。</p>
 */
public final class NameplateTextLayout {

    /**
     * 文字字号（字体像素 → 牌面像素的倍率）。
     *
     * <p>取 1.6 是因为：参考距离处 {@code u = 1.25}（牌面像素 = 屏幕像素），
     * {@code round(1.6 × 1.25) = 2}，即 1 个字体像素正好 2 个设备像素，
     * 和「视角被强制…」提示行同款清晰。飘带高度 20 牌面像素 = 25 设备像素，
     * 9 字体像素 × 2 = 18 设备像素的字塞得下、上下各留 3～4 个设备像素。</p>
     */
    public static final float TEXT_FONT_PX = 1.6F;

    /** 牌面高度（牌面像素），与 {@link NameplateLayout#PLATE_HEIGHT_PIXELS} 同一份来源。 */
    public static final int PLATE_H = NameplateLayout.PLATE_HEIGHT_PIXELS;

    /** 文字左边沿：纹章圆盘（直径 {@link NameplateLayout#CREST_RADIUS_PIXELS}×2）之后留 2 像素。 */
    public static final float TEXT_START = NameplateLayout.CREST_RADIUS_PIXELS * 2 + 2F;

    /** 名字与人口之间的空档（原作「城名 人口」中间空一格）。 */
    public static final float GAP = 4F;

    /** 飘带右端尖角的长度。 */
    public static final float TIP = 8F;

    /** 文字到尖角根部之间要留的余量（再往右就是斜边了）。 */
    public static final float RIGHT_PAD = 4F;

    /** 军队牌「→」箭头的占位（字体像素）。 */
    public static final int ARROW_FONT_PX = 6;

    /** 牌面图标（纹章里的小图案）的边长。 */
    public static final float CREST_ICON = 12F;

    /** 原版点阵字一行占 9 个字体像素（8 像素字 + 1 像素基线间）。 */
    public static final int GLYPH_LINE_PX = 9;

    /**
     * 还能读出字的最小牌面宽（设备像素）。飘带宽度是按文字长度自适应出来的，
     * 再窄也至少 {@link NameplateLayout#BANNER_MIN_WIDTH_PIXELS} 牌面像素，
     * 在参考距离处远大于这条线，所以这条线只在低 GUI 缩放下兜底。
     */
    public static final int MIN_PLATE_W_DEVICE_PIXELS = 40;

    /** 版面还摆得下的最小牌面高（设备像素）；牌宽达标时恒不生效，留作防御。 */
    public static final int MIN_PLATE_H_DEVICE_PIXELS = 10;

    /** 牌面文字至少要有这么多设备像素高：只有 1 个设备像素的笔画糊成一团，等于没字。 */
    public static final int MIN_TEXT_DEVICE_PIXELS = 2;

    /** 字号最多放大到几倍（防御：牌面被放大 8 倍时别把字画到屏幕外）。 */
    public static final int MAX_TEXT_SCALE = 8;

    /**
     * 1 个字体像素在牌面里占多少牌面像素：参考距离处字号取整前的口径。
     *
     * <p>{@code round(TEXT_FONT_PX × SCREEN_SCALE) / SCREEN_SCALE} = {@code 2 / 1.25} = 1.6。
     * 用这个而不是 {@link #TEXT_FONT_PX}，是因为实际画出来的是取整后的字号，
     * 飘带必须按「画出来的宽度」来定，不然字会压到尖角上。</p>
     */
    public static final double FONT_PLATE_PX =
            Math.round(TEXT_FONT_PX * NameplateLayout.SCREEN_SCALE) / NameplateLayout.SCREEN_SCALE;

    private NameplateTextLayout() {
    }

    /**
     * 一块牌在屏幕上的位置与文字内容。
     *
     * @param kind              {@link NameplateRenderer} 的 KIND_CITY / KIND_ARMY
     * @param left              牌面左上角（GUI 像素，含避让位移）
     * @param top               牌面左上角（GUI 像素，含避让位移）
     * @param width             牌面宽（GUI 像素）——飘带宽度自适应后的结果
     * @param height            牌面高（GUI 像素）
     * @param plateWidthPixels  飘带宽度（牌面像素），{@link #layout} 拿它算 u
     * @param playerUuid        该城/该军队所属玩家的 UUID（空串 = 没有玩家，玩家头走默认皮肤）
     * @param allyUuids         同盟成员的玩家 UUID（已去重、已剔空），画拼图用；非同盟 / 无成员时为空
     * @param alpha             本帧整块牌的透明度（{@link NameplateLayout#viewAlpha} 的结果）
     */
    public record Entry(int kind, String name, int population, int troops, String target,
            boolean capital, int color, int plateWidthPixels,
            double left, double top, double width, double height,
            String playerUuid, java.util.List<String> allyUuids, float alpha) {

        /** 老口径（无头像 / 无同盟 / 全实）的兼容构造：单测与几何用例还在用它。 */
        public Entry(int kind, String name, int population, int troops, String target,
                boolean capital, int color, int plateWidthPixels,
                double left, double top, double width, double height) {
            this(kind, name, population, troops, target, capital, color, plateWidthPixels,
                    left, top, width, height, "", java.util.List.of(), 1.0F);
        }

        public Entry {
            playerUuid = playerUuid == null ? "" : playerUuid;
            allyUuids = allyUuids == null ? java.util.List.of() : java.util.List.copyOf(allyUuids);
            alpha = Math.max(0.0F, Math.min(1.0F, alpha));
        }
    }

    /** 文字宽度，量纲 = 字体像素（原版 {@code Font#width} 的返回值）。 */
    public record FontMetrics(int name, int population, int troops, int target) {
    }

    /** 设备像素方块（屏幕左上角原点，y 向下）。{@code size = 0} 表示没有这个装饰。 */
    public record Rect(int x, int y, int size) {
        public boolean present() {
            return size > 0;
        }
    }

    /**
     * 盟友头像块在设备像素里的落地结果（Item 188 v3）。
     *
     * <p>锚点是<b>块左上角</b>（{@code x,y}），格边长 {@code cellSize}，{@code slots} 是每一格的
     * 设备像素矩形（顺序 = 填格顺序：从底行往上、行内从左到右）。块竖直居中在飘带中轴上，
     * 所以它可能凸出牌身上下沿（{@code y < layout.top()}），这是设计口径，不是画错。</p>
     *
     * @param rows     行数
     * @param cols     列数（每行最多这么多格；最上面那行可能不满、且水平居中）
     * @param cells    真画出来的头像格数
     * @param overflow 没画出来的盟友数（> 0 时最后一格是「+N」角标）
     */
    public record AllyBlockRects(int x, int y, int cellSize, int rows, int cols,
            int cells, int overflow, java.util.List<Rect> slots) {

        public AllyBlockRects {
            slots = slots == null ? java.util.List.of() : java.util.List.copyOf(slots);
        }

        public boolean present() {
            return !slots.isEmpty();
        }

        /** 第 {@code index} 格（填格顺序）。 */
        public Rect slot(int index) {
            return slots.get(index);
        }

        /** 「+N」角标那一格；没有溢出时是 {@code size = 0} 的空矩形。 */
        public Rect badge() {
            return overflow > 0 && !slots.isEmpty() ? slots.get(slots.size() - 1) : new Rect(0, 0, 0);
        }

        public int blockWidth() {
            return cols * cellSize;
        }

        public int blockHeight() {
            return rows * cellSize;
        }
    }

    /**
     * 一帧的版面读数，单位一律是设备像素。单测拿它断言「恰好一行、不压尖角、整数倍」。
     *
     * @param guiScale   本帧的 GUI 缩放（≥1）
     * @param fontDev    1 个字体像素 = {@code fontDev} 个<b>设备</b>像素（整数，G240 判据）
     * @param textColor  本牌文字用的 ARGB（王国色，alpha 已乘进淡出）
     * @param alpha      整块牌的透明度（淡出用它套住装饰与文字）
     * @param avatar     玩家皮肤头（设备像素方块，{@code size = 0} 表示这块牌不戴头）
     * @param crown      首都的皇冠角标（设备像素方块，{@code size = 0} 表示不是首都）
     * @param flag       军牌的军旗图标（设备像素方块，{@code size = 0} 表示不是军牌）
     * @param allies     盟友头像块（{@code cells = 0} 且 {@code overflow = 0} 表示不画）
     */
    public record Layout(int left, int top, int width, int height, int guiScale,
            int fontDev, int textColor,
            int nameX, int nameY, int nameMaxFontPx,
            int popX, int popY,
            int arrowX, int targetX, int targetY, boolean drawTarget, int targetMaxFontPx,
            int crestX, int crestY, int crestSize,
            float alpha,
            Rect avatar, Rect crown, Rect flag, AllyBlockRects allies) {

        /** 1 个字体像素 = 几个设备像素（G240 判据：整数）。 */
        public int nameDevicePerFontPixel() {
            return fontDev;
        }

        /** 小字（人口 / 箭头 / 目的地）与城名同字号，取同一个数。 */
        public int rowDevicePerFontPixel() {
            return fontDev;
        }

        /** 城名 pose 的缩放倍数（单位是 GUI 像素，乘上 GUI 缩放就是 {@link #nameDevicePerFontPixel()}）。 */
        public float nameScaleFactor() {
            return fontDev / (float) Math.max(1, guiScale);
        }

        /** 正文 pose 的缩放倍数（同上）。 */
        public float rowScaleFactor() {
            return fontDev / (float) Math.max(1, guiScale);
        }

        /** 城名文字右边界（设备像素，不含阴影）。 */
        public int nameRight(int nameFontWidth) {
            return nameX + nameFontWidth * fontDev;
        }

        /** 这一行文字的下边界（设备像素）。 */
        public int rowBottom() {
            return popY + GLYPH_LINE_PX * fontDev;
        }

        public int right() {
            return left + width;
        }

        public int bottom() {
            return top + height;
        }
    }

    /**
     * 飘带宽度：左边的小装饰 + 文字 + 空档 + 右端尖角，按文字长度自适应，牌面像素。
     *
     * <p>城牌 = {@code 头像/纹章 + 城名 + 人口}，军牌 = {@code 头像 + 军旗 + 军名 + (箭头 + 目的地)}。
     * 军牌因为左边多一个军旗，文字左边沿比城牌靠右
     * （{@link NameplateLayout#ARMY_TEXT_START_PIXELS}）。宽度下限
     * {@link NameplateLayout#BANNER_MIN_WIDTH_PIXELS}。渲染器拿它定世界层四边形的大小，
     * 同一套数字也喂给 {@link #layout}，所以字和飘带不会各说各话。</p>
     */
    public static int bannerWidth(FontMetrics metrics, int kind) {
        return bannerWidth(metrics, kind, 0);
    }

    /**
     * 带盟友块的牌面宽：块宽 + 块后空档都算进去，块就落在新增的那段里。
     *
     * @param allyCount 该政体有头像的盟友数（0 → 与两参版完全一致，不加宽）
     */
    public static int bannerWidth(FontMetrics metrics, int kind, int allyCount) {
        // 文字起点已经把「块宽 + 块后空档」算进去了（textStartAfterBlock），所以这里只加一次
        int width = (int) Math.ceil(textStartAfterBlock(kind, allyCount)) + textPlatePixels(metrics.name());
        if (kind == NameplateRenderer.KIND_CITY) {
            // 城牌：城名 + 一格空档 + 人口
            width += (int) Math.ceil(GAP) + textPlatePixels(metrics.population());
        } else if (metrics.target() > 0) {
            // 军牌：军名 + 空档 + 箭头 + 空档 + 目的地
            width += (int) Math.ceil(GAP) + textPlatePixels(ARROW_FONT_PX)
                    + (int) Math.ceil(GAP) + textPlatePixels(metrics.target());
        }
        width += (int) Math.ceil(TIP) + (int) Math.ceil(RIGHT_PAD);
        return Math.max(NameplateLayout.BANNER_MIN_WIDTH_PIXELS, width);
    }

    /**
     * 盟友头像块占的牌面像素宽（0 = 没有盟友，牌面不加宽）。
     *
     * <p>块宽 = 列数 × 格边长，见 {@link NameplateLayout#allyBlockGeometry}。格与格之间紧贴无缝，
     * 所以块宽就是「格数 × 边长」的整数倍，不是旧口径的「每格 11、格内 10」。</p>
     */
    public static int allyBlockPixels(int allyCount) {
        return NameplateLayout.allyBlockGeometry(allyCount).blockWidth();
    }

    /**
     * 文字左边沿（牌面像素）：左边的装饰之后留 2 像素。
     *
     * <p>城牌 / 首都牌左边是纹章圆盘或头像（宽度同为 22），军牌左边多一个军旗图标，
     * 所以军牌用 {@link NameplateLayout#ARMY_TEXT_START_PIXELS}，城牌用
     * {@link #TEXT_START}。两个常数都由装饰本身的位置推出来，加装饰时只改这一处。
     * 这个值同时也是<b>盟友块的起点</b>（块紧跟在左端装饰之后）。</p>
     */
    public static float textStart(int kind) {
        return kind == NameplateRenderer.KIND_ARMY
                ? NameplateLayout.ARMY_TEXT_START_PIXELS
                : TEXT_START;
    }

    /**
     * 文字左边沿（牌面像素），已经让过盟友块：{@code 块起点 + 块宽 + 空档}；没有盟友时 == {@link #textStart}。
     *
     * <p>牌面宽（{@link #bannerWidth}）与文字位置（{@link #layout}）都只吃这一个函数，
     * 所以「块占多宽」只有一处来源，不会出现「牌按块宽加宽了、字没让位」。
     */
    public static float textStartAfterBlock(int kind, int allyCount) {
        int blockPixels = allyBlockPixels(allyCount);
        return textStart(kind) + (blockPixels > 0 ? blockPixels + NameplateLayout.ALLY_BLOCK_TEXT_GAP : 0F);
    }

    /** 字体像素 → 牌面像素，向上取整（宁可宽一点，也别把字压到尖角上）。 */
    public static int textPlatePixels(int fontPixels) {
        if (fontPixels <= 0) {
            return 0;
        }
        return (int) Math.ceil(fontPixels * FONT_PLATE_PX);
    }

    /**
     * 文字颜色：取王国的 ARGB 原色。
     *
     * <p>原作三个城分别是绿 / 黄 / 红，就是各自王国的颜色；这里只把 alpha 钉成 0xFF，
     * 免得快照里的半透明色把字洗淡。</p>
     */
    public static int textColor(int polityArgb) {
        return textColor(polityArgb, 1.0F);
    }

    /**
     * 文字颜色，按本帧透明度缩过 alpha。
     *
     * <p>字在 GUI 层用顶点 ARGB 画（{@code Font#adjustColor} 会保留 alpha），所以整块牌的
     * 淡出能跟着字一起走，不需要别的叠加手段。{@code alpha = 1} 时与
     * {@link #textColor(int)} 同值。</p>
     *
     * @param polityArgb 王国色
     * @param alpha      本帧整块牌的透明度，0..1
     */
    public static int textColor(int polityArgb, float alpha) {
        return NameplateLayout.scaleAlpha(0xFF000000 | (polityArgb & 0x00FFFFFF), alpha);
    }

    /**
     * 所有可读判据的唯一一条线：牌面投到屏幕上以后，还摆得下这一行字吗。
     *
     * <p>输入是 GUI 像素（屏幕框），内部先乘 GUI 缩放换成设备像素再比
     * {@link #MIN_PLATE_W_DEVICE_PIXELS}×{@link #MIN_PLATE_H_DEVICE_PIXELS}。渲染器的距离剔除
     * 与 {@link #layout} 都走这一个判据——不许在别处再写屏幕缩放常量
     * （2026-12-07 主人拍板）。</p>
     */
    public static boolean isReadable(double widthGui, double heightGui, int guiScale) {
        int scale = Math.max(1, guiScale);
        return Math.round(widthGui * scale) >= MIN_PLATE_W_DEVICE_PIXELS
                && Math.round(heightGui * scale) >= MIN_PLATE_H_DEVICE_PIXELS;
    }

    /**
     * 城名那一行在给定屏幕宽度下会画成几个设备像素——与 {@link #layout} 同一套算法，
     * 给渲染器提前剔除用（低 GUI 缩放下牌面还在、字已经糊成 1 个设备像素，就别画空板子）。
     */
    public static int nameFontDevicePixels(double widthGui, double plateWidth, int guiScale) {
        int scale = Math.max(1, guiScale);
        double devicePerPlatePixel = Math.round(widthGui * scale) / Math.max(1.0, plateWidth);
        return textDevicePixels(devicePerPlatePixel, scale, TEXT_FONT_PX);
    }

    /**
     * 版面计算：输入世界层给的 GUI 像素矩形与飘带宽度（牌面像素），输出设备像素。
     * 返回 null 表示这块牌照现在的位置画字只会出格，不如不画。
     */
    public static Layout layout(Entry entry, int guiScale, FontMetrics metrics) {
        int scale = Math.max(1, guiScale);
        int left = (int) Math.round(entry.left() * scale);
        int top = (int) Math.round(entry.top() * scale);
        int width = (int) Math.round(entry.width() * scale);
        int height = (int) Math.round(entry.height() * scale);
        if (!isReadable(entry.width(), entry.height(), guiScale)) {
            return null;
        }
        // 设备像素 / 牌面像素：常规机位 = 1.25（牌面恒按物理像素打底，与 GUI 缩放无关），
        // 近处按距离缩小、远端按封顶放大。注意 width 上面已经乘过 guiScale，所以 u 也是设备像素口径。
        double u = width / (double) entry.plateWidthPixels();

        int fontDev = textDevicePixels(u, scale, TEXT_FONT_PX);
        // 竖向兜底：一行字必须塞得进牌面高，否则收字号（仍是整数个设备像素，只是更小一档）。
        // GUI 缩放 1/2（主人常用）时 18 ≤ 25，这条不生效；缩放 ≥3 时按剩下的高度收。
        fontDev = Math.min(fontDev, Math.max(1, (height - 2) / GLYPH_LINE_PX));

        // 文字左边沿：左端装饰之后是盟友块，块后面留 ALLY_BLOCK_TEXT_GAP 才起字。
        // 牌面宽（bannerWidth）吃同一个函数，所以「块占多宽」只有一处来源。
        int nameX = left + px(textStartAfterBlock(entry.kind(), entry.allyUuids().size()), u);
        // 这一行在牌面里垂直居中
        int nameY = top + (height - GLYPH_LINE_PX * fontDev) / 2;

        // 文字右边界：尖角根部再留 RIGHT_PAD（块在左端，不再从右边扣一段）
        int textLimit = left + width - px(TIP + RIGHT_PAD, u);
        int gap = px(GAP, u);

        int popX = textLimit;
        int nameMaxFontPx;
        int arrowX = 0;
        int targetX = 0;
        int targetMaxFontPx = 0;
        boolean drawTarget = false;
        if (entry.kind() == NameplateRenderer.KIND_CITY) {
            popX = textLimit - metrics.population() * fontDev;
            nameMaxFontPx = Math.max(1, (popX - gap - nameX) / fontDev);
        } else {
            int targetFontPx = metrics.target();
            if (targetFontPx > 0 && !entry.target().isEmpty()) {
                drawTarget = true;
                int arrowDev = px(ARROW_FONT_PX, u);
                targetX = textLimit - targetFontPx * fontDev;
                arrowX = targetX - gap - arrowDev;
                targetMaxFontPx = targetFontPx;
            } else {
                targetX = textLimit;
            }
            nameMaxFontPx = Math.max(1, (Math.min(targetX, textLimit) - gap - nameX) / fontDev);
        }

        // 左端的装饰：首都与军牌戴玩家皮肤头，普通城仍用纹章圆盘。
        // 头像（18×18，垂直居中，左沿离飘带左边缘 4 牌面像素）——位置照
        // NameplateLayout.AVATAR_X_PIXELS / AVATAR_SIZE_PIXELS 算，渲染器世界层用同一套常数。
        boolean avatarOn = entry.capital() || entry.kind() == NameplateRenderer.KIND_ARMY;
        int avatarSize = avatarOn ? iconPx(NameplateLayout.AVATAR_SIZE_PIXELS, u) : 0;
        int avatarX = avatarSize > 0 ? left + px(NameplateLayout.AVATAR_X_PIXELS, u) : 0;
        int avatarY = avatarSize > 0 ? top + height / 2 - avatarSize / 2 : 0;

        // 普通城的纹章圆盘里的图标（首都的圆盘换成了头像，军牌左边挂的是军旗，都没有这个）
        int crestSize = 0;
        int crestX = 0;
        int crestY = 0;
        if (!avatarOn) {
            crestSize = iconPx(CREST_ICON, u);
            int crestRadius = px(NameplateLayout.CREST_RADIUS_PIXELS, u);
            crestX = left + crestRadius - crestSize / 2;
            crestY = top + height / 2 - crestSize / 2;
        }

        // 首都的皇冠角标：贴在头像右上角内侧，约为头像直径的 1/3
        int crownSize = avatarOn && entry.capital() ? iconPx(NameplateLayout.CROWN_BADGE_PIXELS, u) : 0;
        int crownX = crownSize > 0 ? avatarX + avatarSize - crownSize : 0;
        int crownY = crownSize > 0 ? avatarY : 0;

        // 军牌的军旗：在头像右边，同一行高度
        int flagSize = entry.kind() == NameplateRenderer.KIND_ARMY ? iconPx(NameplateLayout.ARMY_FLAG_PIXELS, u) : 0;
        int flagX = flagSize > 0 ? left + px(NameplateLayout.ARMY_FLAG_X_PIXELS, u) : 0;
        int flagY = flagSize > 0 ? top + height / 2 - flagSize / 2 : 0;

        // 盟友头像块（Item 188 v3）：紧跟左端装饰、块竖直居中在飘带中轴上（上下对称凸出），
        // 块内按「从底行往上、行内从左到右」填格，最上面那行不满时水平居中。GUI 层只画「+N」，
        // 头像在世界层 drawAvatars 里贴（最近邻）。
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlockGeometry(entry.allyUuids().size());
        int blockCellSize = block.present() ? Math.max(1, px(block.cellSize(), u)) : 0;
        int blockX = block.present() ? left + px(textStart(entry.kind()), u) : 0;
        // 块顶 = 牌中心 − 块高/2（牌面像素，自牌面上沿），块可能凸出牌身上下沿，故可能为负
        int blockY = block.present()
                ? top + px((PLATE_H - block.blockHeight()) / 2F, u)
                : 0;
        java.util.List<Rect> blockSlots = new java.util.ArrayList<>(block.slots());
        for (int slot = 0; slot < block.slots(); slot++) {
            blockSlots.add(new Rect(blockX + px(block.slotX(slot), u),
                    blockY + px(block.slotY(slot), u), blockCellSize));
        }

        return new Layout(left, top, width, height, scale, fontDev, textColor(entry.color(), entry.alpha()),
                snap(nameX, scale), snap(nameY, scale), nameMaxFontPx,
                snap(popX, scale), snap(nameY, scale),
                snap(arrowX, scale), snap(targetX, scale), snap(nameY, scale), drawTarget, targetMaxFontPx,
                snap(crestX, scale), snap(crestY, scale), crestSize,
                entry.alpha(),
                new Rect(avatarX, avatarY, avatarSize),
                new Rect(crownX, crownY, crownSize),
                new Rect(flagX, flagY, flagSize),
                new AllyBlockRects(blockX, blockY, blockCellSize, block.rows(), block.cols(),
                        block.cells(), block.overflow(), blockSlots));
    }

    /**
     * 1 个字体像素占几个<b>设备</b>像素（正整数，G240 判据量到的就是它）。
     *
     * <p>先按牌面大小定（{@code 牌面字号 × devicePerPlatePixel} 四舍五入），
     * 再抬到至少 1 个 GUI 像素，牌面被放大时字号跟着长，封顶 {@link #MAX_TEXT_SCALE} 个 GUI 像素。</p>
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
