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
     * @param allyCells         盟友块里每格画什么（城主格 / 玩家盟友格 / AI 纹章格）；
     *                          非同盟 / 无成员时为空。{@link NameplateLayout.AllyCell#LEADER} 恒在第 0 位
     * @param vassalCells       附庸档里每格画什么（附庸纹章格，单行挂在盟友块下方）；没有附庸时为空
     * @param alpha             本帧整块牌的透明度（{@link NameplateLayout#viewAlpha} 的结果）
     * @param allyListRows      「+N」展开出来的名单行（Item 220；顺序 = 盟友列表，渲染层不做二次加工）。
     *                          空列表 = 本帧没展开。**只放 {@code polityId + 名字}**，所以版面与画字用的
     *                          是同一个列表，单测能直接断言「名单 == 盟友列表那一段」
     * @param allyListMore      「还有 M 个」里的 M（0 = 没有这一行）
     * @param allyListNameFontPx 名单里最长那行名字的字体像素宽（{@code Font#width}，定面板宽度用）
     * @param allyTotal         这块牌<b>盟友总数</b>（{@code polity.allyPolityIds()} 剔掉自己之后的个数）。
     *                          {@code N = allyTotal − MAX_ALLY_CELLS}；角标格的位置与大小由它推出来，
     *                          不必让 {@code allyCells} 带上角标格
     */
    public record Entry(int kind, String name, int population, int troops, String target,
            boolean capital, int color, int plateWidthPixels,
            double left, double top, double width, double height,
            String playerUuid, java.util.List<NameplateLayout.AllyCell> allyCells,
            java.util.List<NameplateLayout.AllyCell> vassalCells, float alpha,
            java.util.List<NameplateAllyList.AllyEntry> allyListRows, int allyListMore,
            int allyListNameFontPx, int allyTotal) {

        /** 老口径（无头像 / 无同盟 / 全实）的兼容构造：单测与几何用例还在用它。 */
        public Entry(int kind, String name, int population, int troops, String target,
                boolean capital, int color, int plateWidthPixels,
                double left, double top, double width, double height) {
            this(kind, name, population, troops, target, capital, color, plateWidthPixels,
                    left, top, width, height, "", java.util.List.of(), java.util.List.of(), 1.0F,
                    java.util.List.of(), 0, 0, 0);
        }

        /** v4 口径（有块、没有附庸档 / 没有名单）的兼容构造：既有单测与调用方用。 */
        public Entry(int kind, String name, int population, int troops, String target,
                boolean capital, int color, int plateWidthPixels,
                double left, double top, double width, double height,
                String playerUuid, java.util.List<NameplateLayout.AllyCell> allyCells, float alpha) {
            this(kind, name, population, troops, target, capital, color, plateWidthPixels,
                    left, top, width, height, playerUuid, allyCells, java.util.List.of(), alpha,
                    java.util.List.of(), 0, 0, allyCells == null ? 0 : allyCells.size());
        }

        /** v5 口径（有附庸档、还没有展开名单）的兼容构造：Item 188 那批调用方用。 */
        public Entry(int kind, String name, int population, int troops, String target,
                boolean capital, int color, int plateWidthPixels,
                double left, double top, double width, double height,
                String playerUuid, java.util.List<NameplateLayout.AllyCell> allyCells,
                java.util.List<NameplateLayout.AllyCell> vassalCells, float alpha) {
            this(kind, name, population, troops, target, capital, color, plateWidthPixels,
                    left, top, width, height, playerUuid, allyCells, vassalCells, alpha,
                    java.util.List.of(), 0, 0, allyCells == null ? 0 : allyCells.size());
        }

        public Entry {
            playerUuid = playerUuid == null ? "" : playerUuid;
            allyCells = allyCells == null ? java.util.List.of() : java.util.List.copyOf(allyCells);
            vassalCells = vassalCells == null ? java.util.List.of() : java.util.List.copyOf(vassalCells);
            alpha = Math.max(0.0F, Math.min(1.0F, alpha));
            allyListRows = allyListRows == null ? java.util.List.of() : java.util.List.copyOf(allyListRows);
            allyListMore = Math.max(0, allyListMore);
            allyListNameFontPx = Math.max(0, allyListNameFontPx);
            allyTotal = Math.max(0, allyTotal);
        }

        /** 盟友块里要画的格数（城主格 + 盟友格）。 */
        public int allyCount() {
            return allyCells.size();
        }

        /** 附庸档里要画的格数（附庸本身，不含折叠出来的「+N」角标格）。 */
        public int vassalCount() {
            return vassalCells.size();
        }

        /** 本帧展开名单的名字行数（不含「还有 M 个」那一行；0 = 没展开）。 */
        public int allyListLines() {
            return allyListRows.size();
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
     * 一格落地结果：设备像素矩形 + 画什么（格类型、皮肤 UUID、纹章色）。
     *
     * @param x,y  设备像素左上角
     * @param size 设备像素边长
     * @param cell 这一格的口径（类型 / UUID / 王国色）
     */
    public record SlotRect(int x, int y, int size, NameplateLayout.AllyCell cell) {}

    /**
     * 头像积木块在设备像素里的落地结果（Item 188 v4）。
     *
     * <p>锚点是<b>块左上角</b>（{@code x,y}），格边长 {@code cellSize}，{@code slots} 是每一格的
     * 设备像素矩形（顺序 = 填格顺序：从底行往上、行内从左到右）。块竖直居中在飘带中轴上，
     * 所以它可能凸出牌身上下沿（{@code y < layout.top()}），这是设计口径，不是画错。</p>
     *
     * @param rows     行数
     * @param cols     列数（每行最多这么多格；最上面那行可能不满、且水平居中）
     * @param cells    真画出来的盟友格数（不含城主格与「+N」）
     * @param leader   城主格数（0 = 普通城只有盟友格，1 = 首都/军牌的块带城主格）
     * @param overflow 没画出来的成员数（> 0 时最后一格是「+N」角标）
     */
    public record AllyBlockRects(int x, int y, int cellSize, int rows, int cols,
            int cells, int leader, int overflow, java.util.List<SlotRect> slots) {

        public AllyBlockRects {
            slots = slots == null ? java.util.List.of() : java.util.List.copyOf(slots);
        }

        public boolean present() {
            return !slots.isEmpty();
        }

        /** 第 {@code index} 格（填格顺序）。 */
        public SlotRect slot(int index) {
            return slots.get(index);
        }

        /** 「+N」角标那一格；没有溢出时是 {@code size = 0} 的空格。 */
        public SlotRect badge() {
            return overflow > 0 && !slots.isEmpty()
                    ? slots.get(slots.size() - 1)
                    : new SlotRect(0, 0, 0, null);
        }

        /** 这一格是不是「+N」角标格（末格 + 有溢出）。 */
        public boolean isBadge(int index) {
            return overflow > 0 && index == slots.size() - 1;
        }

        public int blockWidth() {
            return cols * cellSize;
        }

        public int blockHeight() {
            return rows * cellSize;
        }
    }

    /**
     * 「+N」展开名单的版面（Item 220），单位一律设备像素。
     *
     * <p>名单是<b>独立于飘带</b>的一块面板（自己铺深色底、自己描边），所以它不跟飘带的几何走：
     * 只由角标格 + 屏幕尺寸 + 名字的最长宽度算出来。{@code layout} 与渲染器的诊断行吃同一个函数，
     * 「画在哪」和「报在哪」不可能各说各话。</p>
     *
     * @param x,y       面板左上角
     * @param rowHeight 一行的高度（= 一行字的设备像素高 + 上下内边距）
     * @param firstRowY 第 0 行文字左上角的 y
     * @param lastRowY  最后一行文字左上角的 y（判据的「末行 y + 行高 ≤ 屏高」吃这两个数）
     * @param titleY    标题（「盟友 N 个，展开 M 个」）那一行文字左上角的 y
     * @param badgeX,badgeY,badgeSize 被点开的那格「+N」角标（证明面板挂在角标下方）
     */
    public record AllyListRects(int x, int y, int width, int height, int rowHeight,
            int firstRowY, int lastRowY, int titleY, int rows, int more,
            int badgeX, int badgeY, int badgeSize, int screenHeight) {

        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        /** 名单矩形（判据裁图量差分用的那一块）。 */
        public Box area() {
            return new Box(x, y, width, height);
        }
    }

    /**
     * 名单面板的内边距（设备像素）：左沿到文字、文字到右沿。
     *
     * <p>按「一行字的一半高」取，和飘带上下各留 3～4 个设备像素同一档，不抢眼。</p>
     */
    public static final int ALLY_LIST_PAD = 6;

    /** 面板左沿离角标格右沿的空档（设备像素）：面板挂在角标右下方，别压住角标本身。 */
    public static final int ALLY_LIST_GAP = 6;

    /** 一行字的字距（设备像素）：{@link #GLYPH_LINE_PX} 个字体像素 × {@link #fontDev} 的整数倍。 */
    public static final int ALLY_LIST_LINE_DEV = GLYPH_LINE_PX;

    /**
     * 名单面板的版面：挂在「+N」角标下方，列 {@code rows} 行 + 可选一行「还有 M 个」。
     *
     * <p>几何口径：</p>
     * <ul>
     *   <li>宽度 = 最长一行名字（字体像素）× 字号 + 左右内边距，再夹到 {@code [MIN_LIST_W, 屏宽 − 2×边距]}；</li>
     *   <li>高度 = 标题行 + {@code lines} 行 + 上下内边距；</li>
     *   <li>左上角优先对齐角标格左沿、挂在角标<b>下沿之下</b> {@link #ALLY_LIST_GAP}；右边 / 下边出屏时
     *       整块往回挪（不是裁掉），所以面板恒完整落在屏幕里。</li>
     * </ul>
     *
     * @param badge     角标的设备像素矩形（{@link AllyBlockRects#badge()}）
     * @param rows      名字行数（不含「还有 M 个」）
     * @param more      「还有 M 个」里的 M（0 = 没有这一行）
     * @param nameFontPx 最长名字的字体像素宽（{@code Font#width}）
     * @param fontDev   1 个字体像素 = 几个设备像素（与牌面文字同一档）
     * @param screenWidth, screenHeight 屏幕尺寸（设备像素）
     */
    public static AllyListRects allyListLayout(Rect badge, int rows, int more, int nameFontPx,
            int fontDev, int screenWidth, int screenHeight) {
        int lineDev = GLYPH_LINE_PX * Math.max(1, fontDev);
        int rowHeight = lineDev + 4;
        int lines = Math.max(0, rows) + (more > 0 ? 1 : 0);
        int textWidth = Math.max(0, nameFontPx) * Math.max(1, fontDev);
        int width = Math.max(MIN_ALLY_LIST_W, textWidth + ALLY_LIST_PAD * 2);
        width = Math.min(width, Math.max(MIN_ALLY_LIST_W, screenWidth - ALLY_LIST_PAD * 2));
        int titleHeight = lineDev + 2;
        int height = titleHeight + lines * rowHeight + ALLY_LIST_PAD * 2;

        int x = badge.present() ? badge.x() : ALLY_LIST_PAD;
        int y = badge.present() ? badge.y() + badge.size() + ALLY_LIST_GAP : ALLY_LIST_PAD;
        // 出屏就整块往回挪：名单必须整块看得见，不许把行裁到屏幕外面
        if (x + width > screenWidth - ALLY_LIST_PAD) {
            x = Math.max(ALLY_LIST_PAD, screenWidth - ALLY_LIST_PAD - width);
        }
        if (y + height > screenHeight - ALLY_LIST_PAD) {
            // 先试挂到角标上方；角标上方也放不下就贴屏幕底边（整块仍然完整落在屏内）
            int above = badge.present()
                    ? badge.y() - ALLY_LIST_GAP - height
                    : ALLY_LIST_PAD;
            y = above >= ALLY_LIST_PAD ? above : Math.max(ALLY_LIST_PAD, screenHeight - ALLY_LIST_PAD - height);
        }
        if (y < ALLY_LIST_PAD) {
            y = ALLY_LIST_PAD;
        }
        int titleY = y + ALLY_LIST_PAD;
        int firstRowY = titleY + titleHeight;
        int lastRowY = firstRowY + Math.max(0, lines - 1) * rowHeight;
        return new AllyListRects(x, y, width, height, rowHeight, firstRowY, lastRowY, titleY,
                Math.max(0, rows), Math.max(0, more),
                badge.present() ? badge.x() : 0, badge.present() ? badge.y() : 0,
                badge.present() ? badge.size() : 0, screenHeight);
    }

    /** 名单面板的最小宽度（设备像素）：再窄就装不下标题，读不出这是名单。 */
    public static final int MIN_ALLY_LIST_W = 96;

    /**
     * 「+N」折叠了几个盟友：{@code N = 盟友数 − MAX_ALLY_CELLS}（与 {@link NameplateLayout#allyCells}
     * 的角标读数同一口径）。
     */
    public static int allyListCollapsed(int allyTotal) {
        return Math.max(0, allyTotal - NameplateLayout.MAX_ALLY_CELLS);
    }

    /**
     * 被展开的那格「+N」角标（设备像素矩形）。
     *
     * <p>它<b>只由名单自己</b>算：{@code N = 盟友数 − MAX_ALLY_CELLS} 是角标里的那个数，角标格恒在
     * 块的最末格，格子边长（= 它自己的边长）与块几何里的那一个同值。这样展开时不必让
     * {@link Entry#allyCells()} 带上一个并不属于它格表的角标格 —— 名单与角标各算各的会差一格。</p>
     *
     * @param entry    这块牌（用它的 {@code width / plateWidthPixels / left / top / kind}）
     * @param allyTotal 盟友总数（剔掉自己之后的个数）
     * @param u         设备像素 / 牌面像素
     * @param guiScale 本帧 GUI 缩放（与 {@link #layout} 同一份）
     */
    public static Rect allyListBadge(Entry entry, int allyTotal, double u, int guiScale) {
        if (allyTotal <= NameplateLayout.MAX_ALLY_CELLS) {
            return new Rect(0, 0, 0);
        }
        java.util.List<NameplateLayout.AllyCell> cells = entry.allyCells();
        NameplateLayout.AllyBlock listed = NameplateLayout.allyBlock(cells);
        if (!listed.present()) {
            return new Rect(0, 0, 0);
        }
        // 展开时的块：盟友格多了一格角标格 ⇒ 与任何一处外层读数无关
        NameplateLayout.AllyBlock expanded = NameplateLayout.allyBlockGeometry(
                listed.cells() + listed.leader() + 1, listed.leader(), 1);
        int left = (int) Math.round(entry.left() * Math.max(1, guiScale));
        int top = (int) Math.round(entry.top() * Math.max(1, guiScale));
        int cell = Math.max(1, px(expanded.cellSize(), u));
        int slot = expanded.slots() - 1;
        int x = left + px(blockStart(entry.kind(), listed.leader() > 0) + expanded.slotX(slot), u);
        int y = top + px((PLATE_H - expanded.blockHeight()) / 2F + expanded.slotY(slot), u);
        return new Rect(x, y, cell);
    }

    /** 「没展开名单」的空版面：{@code rows = 0}、{@code height = 0}，{@link Layout#showsAllyList()} 为 false。 */
    public static final AllyListRects EMPTY_ALLY_LIST = new AllyListRects(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    /**
     * 设备像素矩形（左上角 + 宽高，屏幕左上角原点、y 向下）。给「不是方形」的东西用（连线细条）。
     */
    public record Box(int x, int y, int width, int height) {}

    /**
     * 附庸档在设备像素里的落地结果（Item 188 v5）。
     *
     * <p>单行、左对齐、从左往右排；格边长比盟友格小一档（{@link NameplateLayout#vassalCellSize}），
     * 上沿挂在盟友块下沿之下（{@link NameplateLayout#vassalTierTop}），左沿对齐城主格左沿。
     * 末格可能是「+N」角标格（与附庸格等大）。</p>
     *
     * @param x,y      档左上角（设备像素）
     * @param cellSize 附庸格边长（设备像素）
     * @param cells    真画出来的附庸格数
     * @param overflow 折成「+N」的成员数（0 = 没溢出）
     * @param link     连线「└」的矩形（两段竖 / 横，{@code size} 恒 1 个设备像素级别的细条）
     */
    public record VassalTierRects(int x, int y, int cellSize, int cells, int overflow,
            java.util.List<SlotRect> slots, java.util.List<Box> link) {

        public VassalTierRects {
            slots = slots == null ? java.util.List.of() : java.util.List.copyOf(slots);
            link = link == null ? java.util.List.of() : java.util.List.copyOf(link);
        }

        public boolean present() {
            return !slots.isEmpty();
        }

        /** 第 {@code index} 格（从左往右）。 */
        public SlotRect slot(int index) {
            return slots.get(index);
        }

        /** 档宽（设备像素）= 格数 × 格边长。 */
        public int width() {
            return slots.size() * cellSize;
        }

        /** 档高（设备像素）= 格边长（单行）。 */
        public int height() {
            return present() ? cellSize : 0;
        }

        /** 这一格是不是「+N」角标格（末格 + 有溢出）。 */
        public boolean isBadge(int index) {
            return overflow > 0 && index == slots.size() - 1;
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
     * @param vassals    附庸档（单独一档，挂在盟友块下方；不画时 {@code present()} 为 false）
     * @param allyList    「+N」展开出来的名单面板（Item 220；{@code lines() = 0} 表示没展开）
     */
    public record Layout(int left, int top, int width, int height, int plateWidth, int guiScale,
            int fontDev, int textColor,
            int nameX, int nameY, int nameMaxFontPx,
            int popX, int popY,
            int arrowX, int targetX, int targetY, boolean drawTarget, int targetMaxFontPx,
            int crestX, int crestY, int crestSize,
            float alpha,
            Rect avatar, Rect crown, Rect flag, AllyBlockRects allies,
            VassalTierRects vassals, AllyListRects allyList) {

        /**
         * Item 220 之前的构造（没有展开名单）：把名单当成「没展开」，其余几何逐字段一致。
         * 老调用方与老单测靠它继续编译，行为不变。
         */
        public Layout(int left, int top, int width, int height, int plateWidth, int guiScale,
                int fontDev, int textColor,
                int nameX, int nameY, int nameMaxFontPx,
                int popX, int popY,
                int arrowX, int targetX, int targetY, boolean drawTarget, int targetMaxFontPx,
                int crestX, int crestY, int crestSize,
                float alpha,
                Rect avatar, Rect crown, Rect flag, AllyBlockRects allies,
                VassalTierRects vassals) {
            this(left, top, width, height, plateWidth, guiScale, fontDev, textColor,
                    nameX, nameY, nameMaxFontPx, popX, popY, arrowX, targetX, targetY, drawTarget,
                    targetMaxFontPx, crestX, crestY, crestSize, alpha,
                    avatar, crown, flag, allies, vassals, EMPTY_ALLY_LIST);
        }

        /** 本帧有没有展开名单。 */
        public boolean showsAllyList() {
            return allyList != null && allyList.height() > 0;
        }

        /** 牌面像素宽（渲染器喂进来的那块牌的宽度口径），设备像素 ↔ 牌面像素换算用。 */
        public int plateWidthPixels() {
            return plateWidth;
        }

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
    /**
     * 牌面右端那段数字的<b>文字口径</b>（Item 256）：城牌画人口，军牌画兵力。
     *
     * <p>牌子上的数字只此一处，量宽与画字吃同一个函数，不会出现「按 4 位数留了位置、
     * 画字只画 3 位」的对不上。</p>
     */
    public static String countText(int kind, int population, int troops) {
        return kind == NameplateRenderer.KIND_CITY ? Integer.toString(population) : Integer.toString(troops);
    }


     * <p>城牌 = {@code 头像/纹章 + 城名 + 人口}，军牌 = {@code 头像 + 军旗 + 军名 + (箭头 + 目的地)}。
     * 军牌因为左边多一个军旗，文字左边沿比城牌靠右
     * （{@link NameplateLayout#ARMY_TEXT_START_PIXELS}）。宽度下限
     * {@link NameplateLayout#BANNER_MIN_WIDTH_PIXELS}。渲染器拿它定世界层四边形的大小，
     * 同一套数字也喂给 {@link #layout}，所以字和飘带不会各说各话。</p>
     */
    public static int bannerWidth(FontMetrics metrics, int kind) {
        return bannerWidth(metrics, kind, java.util.List.<NameplateLayout.AllyCell>of());
    }

    /**
     * 带头像积木块的牌面宽：块宽 + 块后空档都算进去，块就落在新增的那段里。
     *
     * @param cells 块里每格画什么（{@link NameplateLayout.AllyCell#LEADER} 在第 0 位就说明带城主格）
     */
    public static int bannerWidth(FontMetrics metrics, int kind, java.util.List<NameplateLayout.AllyCell> cells) {
        // 文字起点已经把「块起点 + 块宽 + 空档」算进去了（textStartAfterBlock），所以这里只加一次
        int width = (int) Math.ceil(textStartAfterBlock(kind, cells)) + textPlatePixels(metrics.name());
        if (kind == NameplateRenderer.KIND_CITY) {
            // 城牌：城名 + 一格空档 + 人口
            width += (int) Math.ceil(GAP) + textPlatePixels(metrics.population());
        } else {
            // 军牌：军名 + 一格空档 + 兵力，再按有没有目的地加箭头那段
            if (metrics.troops() > 0) {
                width += (int) Math.ceil(GAP) + textPlatePixels(metrics.troops());
            }
            if (metrics.target() > 0) {
                width += (int) Math.ceil(GAP) + textPlatePixels(ARROW_FONT_PX)
                        + (int) Math.ceil(GAP) + textPlatePixels(metrics.target());
            }
        }
        width += (int) Math.ceil(TIP) + (int) Math.ceil(RIGHT_PAD);
        return Math.max(NameplateLayout.BANNER_MIN_WIDTH_PIXELS, width);
    }

    /** 带头像积木块的牌面宽（带城主格的块，用于首都 / 军牌的便捷口径）。 */
    public static int bannerWidth(FontMetrics metrics, int kind, int allyCount, boolean leader) {
        return bannerWidth(metrics, kind, cellsOf(allyCount, leader));
    }

    /** 便利口径：{@code allyCount} 个玩家盟友 + 可选的城主格，拼成格表（单测与旧调用方用）。 */
    public static java.util.List<NameplateLayout.AllyCell> cellsOf(int allyCount, boolean leader) {
        int n = Math.max(0, allyCount);
        java.util.List<NameplateLayout.AllyCell> cells = new java.util.ArrayList<>(n + 1);
        if (leader) {
            cells.add(NameplateLayout.AllyCell.leader("00000000-0000-0000-0000-000000000000", 0));
        }
        for (int i = 0; i < n; i++) {
            cells.add(NameplateLayout.AllyCell.ally(
                    String.format("00000000-0000-0000-0000-%012d", i), 0));
        }
        return java.util.List.copyOf(cells);
    }

    /** 块里第 0 格是不是城主格。 */
    public static boolean ledByLeader(java.util.List<NameplateLayout.AllyCell> cells) {
        return cells != null && !cells.isEmpty() && cells.get(0).leader();
    }

    /**
     * 头像积木块占的牌面像素宽（0 = 不画块）。
     *
     * <p>块宽 = 列数 × 格边长，见 {@link NameplateLayout#allyBlock}。格与格之间紧贴无缝，
     * 所以块宽就是「列数 × 边长」的整数倍。</p>
     */
    public static int allyBlockPixels(java.util.List<NameplateLayout.AllyCell> cells) {
        return NameplateLayout.allyBlock(cells).blockWidth();
    }

    /** 头像积木块占的牌面像素宽（{@code allyCount} 个玩家盟友的便捷口径）。 */
    public static int allyBlockPixels(int allyCount, boolean leader) {
        return allyBlockPixels(cellsOf(allyCount, leader));
    }

    /**
     * 文字左边沿（牌面像素）：左边的装饰之后留 2 像素。
     *
     * <p>城牌 / 首都牌左边是纹章圆盘或头像（宽度同为 22），军牌左边多一个军旗图标，
     * 所以军牌用 {@link NameplateLayout#ARMY_TEXT_START_PIXELS}，城牌用
     * {@link #TEXT_START}。这是<b>没有块</b>时的文字起点；有块时见 {@link #textStartAfterBlock}。</p>
     */
    public static float textStart(int kind) {
        return kind == NameplateRenderer.KIND_ARMY
                ? NameplateLayout.ARMY_TEXT_START_PIXELS
                : TEXT_START;
    }

    /**
     * 块从哪起排（牌面像素）。
     *
     * <p><b>A2 口径</b>：整块<b>原地取代</b>这块牌原来那张头像 —— 首都/军牌的块从
     * {@link NameplateLayout#AVATAR_X_PIXELS}（4）起；盟友数为 0 时块就是 4..22 的一格 18，
     * 与 v3 之前的单个头像<b>逐像素一致</b>。</p>
     *
     * <p>普通城（没有城主格）沿用 v3：块排在纹章圆盘（4..22）之后，从 {@link #textStart}（24）起。</p>
     */
    public static float blockStart(int kind, boolean leader) {
        return leader ? NameplateLayout.AVATAR_X_PIXELS : textStart(kind);
    }

    /**
     * 块右沿到「下一个东西」的空档（牌面像素）。
     *
     * <p>有城主格时块顶替头像，所以这一段就是 v3 之前「头像右沿 22 → 文字 24」那 2 像素
     * （{@link #TEXT_START} 减去头像右沿正好是 2）—— 只有这样「0 盟友时逐像素一致」才成立。
     * 工单里写的「空档 4」是按 v3 那块（起点 24）算的；A2 把块挪到 4 之后必须换成 2，
     * 否则文字会整体右移 2 像素、和「0 盟友跟现在一模一样」直接打架。</p>
     *
     * <p>普通城的块仍排在 24，沿用 v3 的 4 像素空档。</p>
     */
    public static float gapAfterBlock(boolean leader) {
        return leader ? (TEXT_START - (NameplateLayout.AVATAR_X_PIXELS + NameplateLayout.AVATAR_SIZE_PIXELS))
                : NameplateLayout.ALLY_BLOCK_TEXT_GAP;
    }

    /**
     * 文字左边沿（牌面像素），已经让过整块；没有块时 == {@link #textStart}。
     *
     * <p>牌面宽（{@link #bannerWidth}）与文字位置（{@link #layout}）都只吃这一个函数，
     * 所以「块占多宽」只有一处来源，不会出现「牌按块宽加宽了、字没让位」。
     *
     * <p>军牌在块与文字之间还挂着军旗：{@code 块右沿 + 2 → 军旗 12 → +2 → 文字}，
     * 盟友数为 0 时整条链正好回到 {@link NameplateLayout#ARMY_TEXT_START_PIXELS}（38）。</p>
     */
    public static float textStartAfterBlock(int kind, java.util.List<NameplateLayout.AllyCell> cells) {
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        if (!block.present()) {
            return textStart(kind);
        }
        boolean leader = ledByLeader(cells);
        float afterBlock = blockStart(kind, leader) + block.blockWidth() + gapAfterBlock(leader);
        if (kind == NameplateRenderer.KIND_ARMY) {
            return afterBlock + NameplateLayout.ARMY_FLAG_PIXELS + gapAfterBlock(leader);
        }
        return afterBlock;
    }

    /** 文字左边沿（{@code allyCount} 个玩家盟友的便捷口径）。 */
    public static float textStartAfterBlock(int kind, int allyCount, boolean leader) {
        return textStartAfterBlock(kind, cellsOf(allyCount, leader));
    }

    /** 军旗左沿（牌面像素）：块右沿 + 空档；军牌专用。 */
    public static float armyFlagX(java.util.List<NameplateLayout.AllyCell> cells) {
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        if (!block.present()) {
            return NameplateLayout.ARMY_FLAG_X_PIXELS;
        }
        boolean leader = ledByLeader(cells);
        return blockStart(NameplateRenderer.KIND_ARMY, leader) + block.blockWidth() + gapAfterBlock(leader);
    }

    /** 军旗左沿（{@code allyCount} 个玩家盟友的便捷口径）。 */
    public static float armyFlagX(int allyCount, boolean leader) {
        return armyFlagX(cellsOf(allyCount, leader));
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
     *
     * @param screenWidth  屏幕宽（设备像素）：展开的名单面板靠它收边，不许画到屏幕外
     * @param screenHeight 屏幕高（设备像素）：同上
     */
    public static Layout layout(Entry entry, int guiScale, FontMetrics metrics,
            int screenWidth, int screenHeight) {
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

        // 左端装饰：首都 / 军牌的块里带城主格（原来那张头像的位置），普通城仍是纹章圆盘。
        boolean avatarOn = entry.capital() || entry.kind() == NameplateRenderer.KIND_ARMY;
        java.util.List<NameplateLayout.AllyCell> cells = entry.allyCells();
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        boolean blockLeader = ledByLeader(cells);

        // 文字左边沿：整块之后（军牌还要让过军旗）。牌面宽（bannerWidth）吃同一个函数。
        int nameX = left + px(textStartAfterBlock(entry.kind(), cells), u);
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
            // 兵力：与城牌人口同一套画法（同一行、最右、同一王国色）。军牌没挂目的地时
            // 兵力贴右端；挂了目的地就让它退到箭头左边，名字再往右让一格。
            int troopsFontPx = metrics.troops();
            if (troopsFontPx > 0) {
                popX = (drawTarget ? targetX - gap : textLimit) - troopsFontPx * fontDev;
            }
            int rightBound = Math.min(targetX, textLimit);
            if (drawTarget) {
                rightBound = Math.min(rightBound, arrowX - gap);
            }
            if (troopsFontPx > 0) {
                rightBound = Math.min(rightBound, popX - gap);
            }
            nameMaxFontPx = Math.max(1, (rightBound - nameX) / fontDev);
        }

        // 普通城的纹章圆盘里的图标（首都的圆盘被城主格顶掉，军牌左边挂的是军旗，都没有这个）
        int crestSize = 0;
        int crestX = 0;
        int crestY = 0;
        if (!avatarOn) {
            crestSize = iconPx(CREST_ICON, u);
            int crestRadius = px(NameplateLayout.CREST_RADIUS_PIXELS, u);
            crestX = left + crestRadius - crestSize / 2;
            crestY = top + height / 2 - crestSize / 2;
        }

        // 整块：起点照 blockStart（有城主格时 = 头像原位 4），块竖直居中于飘带中轴。
        // 每格等大，城主格是第 0 格（底行最左）。
        int blockCellSize = block.present() ? Math.max(1, px(block.cellSize(), u)) : 0;
        int blockX = block.present() ? left + px(blockStart(entry.kind(), blockLeader), u) : 0;
        int blockY = block.present() ? top + px((PLATE_H - block.blockHeight()) / 2F, u) : 0;
        java.util.List<SlotRect> blockSlots = new java.util.ArrayList<>(block.slots());
        for (int slot = 0; slot < block.slots(); slot++) {
            NameplateLayout.AllyCell cell = slot < cells.size() ? cells.get(slot) : null;
            blockSlots.add(new SlotRect(blockX + px(block.slotX(slot), u),
                    blockY + px(block.slotY(slot), u), blockCellSize, cell));
        }

        // 城主格 = 第 0 格（头像位置）。`avatar` 这个读数保留原语义：它是「城主那张脸」的矩形，
        // v4 起就是块里的第 0 格，所以皇冠跟着它走、也跟着格边长走。
        int leaderSlot = block.leaderSlot();
        int avatarSize = blockCellSize;
        int avatarX = leaderSlot >= 0 && blockSlots.size() > leaderSlot ? blockSlots.get(leaderSlot).x() : 0;
        int avatarY = leaderSlot >= 0 && blockSlots.size() > leaderSlot ? blockSlots.get(leaderSlot).y() : 0;

        // 首都的皇冠角标：贴在**城主格**右上角内侧，约为格边长的 1/3（不能飘到盟友格上）
        int crownSize = avatarOn && entry.capital() && blockCellSize > 0
                ? Math.max(1, Math.min(px(NameplateLayout.CROWN_BADGE_PIXELS, u), blockCellSize))
                : 0;
        int crownX = crownSize > 0 ? avatarX + avatarSize - crownSize : 0;
        int crownY = crownSize > 0 ? avatarY : 0;

        // 附庸档（v5）：单独一档，挂在盟友块**下沿之下**、左沿对齐城主格左沿、边长缩到盟友格的 2/3。
        // 格内只画王国色纹章（不画王冠）；溢出折成末格「+N」。连线「└」只在本档真的存在时画。
        NameplateLayout.VassalTier vassalTier = NameplateLayout.vassalTier(block.cellSize(),
                entry.vassalCells().size());
        int vassalCellSize = vassalTier.present() ? Math.max(1, px(vassalTier.cellSize(), u)) : 0;
        int vassalX = 0;
        int vassalY = 0;
        java.util.List<SlotRect> vassalSlots = new java.util.ArrayList<>();
        java.util.List<Box> vassalLink = new java.util.ArrayList<>();
        if (vassalTier.present()) {
            // 左沿对齐城主格左沿：城主格是盟友块的第 0 格（底行最左），通常就是块起点。
            // 盟友块为空（没有城主的普通城）时退回块起点，不做无依据的对齐。
            float leaderLeft = block.present() && block.leaderSlot() >= 0
                    ? blockStart(entry.kind(), blockLeader) + block.slotX(block.leaderSlot())
                    : blockStart(entry.kind(), blockLeader);
            vassalX = left + px(leaderLeft, u);
            vassalY = top + px(NameplateLayout.vassalTierTop(block.blockHeight()), u);
            for (int slot = 0; slot < vassalTier.slots(); slot++) {
                int vassalIndex = vassalTier.vassalIndexOf(slot);
                NameplateLayout.AllyCell cell = vassalIndex >= 0 && vassalIndex < entry.vassalCells().size()
                        ? entry.vassalCells().get(vassalIndex)
                        : null;
                vassalSlots.add(new SlotRect(vassalX + px(vassalTier.slotX(slot), u),
                        vassalY, vassalCellSize, cell));
            }
            // 连线「└」：竖笔从城主格下沿落到附庸档上沿，横笔在附庸档上沿前一行向右拐进档左沿。
            // 没有城主格的牌（普通城）没有「从城主格下来」这件事，就不画连线。
            if (block.present() && block.leaderSlot() >= 0) {
                int linkThick = Math.max(1, px(NameplateLayout.VASSAL_LINK_PIXELS, u));
                int linkHeight = Math.max(1, px(NameplateLayout.VASSAL_TIER_GAP_PIXELS, u));
                int linkRun = Math.max(linkThick, px(NameplateLayout.VASSAL_LINK_RUN_PIXELS, u));
                vassalLink.add(new Box(vassalX, vassalY - linkHeight, linkThick, linkHeight));
                vassalLink.add(new Box(vassalX, vassalY - linkThick, linkRun, linkThick));
            }
        }

        // 军牌的军旗：挂在整块右边（块右沿 + 空档），同一行高度
        int flagSize = entry.kind() == NameplateRenderer.KIND_ARMY ? iconPx(NameplateLayout.ARMY_FLAG_PIXELS, u) : 0;
        int flagX = flagSize > 0 ? left + px(armyFlagX(cells), u) : 0;
        int flagY = flagSize > 0 ? top + height / 2 - flagSize / 2 : 0;

        // Item 220 的名单面板：只由「+N 角标 + 屏幕尺寸 + 名字最长宽度」算，与飘带几何无关。
        // 角标格按名单自己的行数推（见 allyListBadge），吃的是同一套块几何函数。
        int allyTotal = entry.allyTotal() > 0 ? entry.allyTotal() : entry.allyCount();
        // 没展开就交一块空版面（height = 0，showsAllyList() = false）：绝不留下一块「零行却有尺寸」的
        // 面板，那样 GUI 层会画一块空底、判据也会把它当「名单画出来了」。
        AllyListRects allyListRects = entry.allyListLines() > 0
                ? allyListLayout(allyListBadge(entry, allyTotal, u, scale),
                        entry.allyListLines(), entry.allyListMore(), entry.allyListNameFontPx(),
                        fontDev, screenWidth, screenHeight)
                : EMPTY_ALLY_LIST;

        return new Layout(left, top, width, height, entry.plateWidthPixels(), scale, fontDev,
                textColor(entry.color(), entry.alpha()),
                snap(nameX, scale), snap(nameY, scale), nameMaxFontPx,
                snap(popX, scale), snap(nameY, scale),
                snap(arrowX, scale), snap(targetX, scale), snap(nameY, scale), drawTarget, targetMaxFontPx,
                snap(crestX, scale), snap(crestY, scale), crestSize,
                entry.alpha(),
                new Rect(avatarX, avatarY, avatarSize),
                new Rect(crownX, crownY, crownSize),
                new Rect(flagX, flagY, flagSize),
                new AllyBlockRects(blockX, blockY, blockCellSize, block.rows(), block.cols(),
                        block.cells(), block.leader(), block.overflow(), blockSlots),
                new VassalTierRects(vassalX, vassalY, vassalCellSize, vassalTier.cells(),
                        vassalTier.overflow(), vassalSlots, vassalLink),
                allyListRects);
    }

    /**
     * 牌面在设备像素里的屏幕尺寸（给名单面板摆位用）。
     *
     * <p>单测与不关心屏幕尺寸的老调用方用它：把牌面矩形本身当成屏幕，名单仍落在牌面范围内。</p>
     */
    public static Layout layout(Entry entry, int guiScale, FontMetrics metrics) {
        int scale = Math.max(1, guiScale);
        return layout(entry, guiScale, metrics,
                (int) Math.round(entry.width() * scale), (int) Math.round(entry.height() * scale));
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
