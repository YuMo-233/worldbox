package com.yumo233.worldbox.client.ui;

/**
 * 上帝面板落位口径（纯算术，普通 JUnit 能直接测）。
 *
 * <p><b>为什么归 Java 而不是写死在 hud.css 里</b>：面板要落在<b>原版快捷栏那条底带</b>
 * （2026-12-11 主人定），而底带旁边同时站着 yumoai 的 LLM 聊天 HUD 面板 —— 贴左下角（旧落点）
 * 会把它整块盖住。两条要求打架时，只有<b>运行时读到 LLM 面板的真矩形</b>才能同时满足：
 * 小视口下 yumoai 的覆盖层预算把聊天 HUD 压成 176×22 贴在底 26 处，于是快捷栏带左半边被它占着，
 * 面板（184 宽）想水平居中于快捷栏就会撞上它。所以先按「居中于快捷栏」算落点，
 * 撞上就<b>顺移</b>到 LLM 面板右侧（再不行才左移、再不行才整体上移）。
 * 这些数字只有客户端 tick 里读得到，CSS 里写死任何一组坐标都只对某一档视口成立。</p>
 *
 * <p>与 {@code OverlayBudget.partition} 共用一套口径：快捷栏就是
 * {@code VANILLA_HOTBAR_WIDTH × VANILLA_HOTBAR_HEIGHT} 那条底带，判相交的外扩缝用
 * {@code AUI_GAP} —— 这样「面板与快捷栏同带、与 LLM 面板不相交」两条断言有同一处算法。</p>
 */
public final class GodPanelLayout {

    /** 判相交时外扩的缝，与 {@link OverlayBudget#AUI_GAP} 同口径（4）。 */
    public static final int GAP = OverlayBudget.AUI_GAP;
    /** 左右留白（同 {@link OverlayBudget#AUI_MARGIN}）：顺移之后别贴死像素边。 */
    public static final int EDGE = OverlayBudget.AUI_MARGIN;
    /** 底边留白：快捷栏自己就是贴底的，面板跟它同带，所以只留 2 px 让描边不糊在像素边上。 */
    public static final int BOTTOM_INSET = 2;

    private GodPanelLayout() {}

    /** 一个 GUI 坐标矩形。 */
    public record Box(double x, double y, double w, double h) {

        public double right() {
            return x + w;
        }

        public double bottom() {
            return y + h;
        }

        /** 中心 x。 */
        public double centerX() {
            return x + w / 2.0;
        }

        /**
         * 严格几何相交（不含任何缝）：两者交集非空即 {@code true}。
         * 门禁读它判「面板与 LLM 面板没有一根像素是共用的」。
         */
        public boolean overlaps(Box other) {
            return x < other.right() && right() > other.x()
                    && y < other.bottom() && bottom() > other.y();
        }

        /** 判落位时用、带缝的「占住」：外扩 {@code gap} 后相交。 */
        public boolean claims(Box other, double gap) {
            return x - gap < other.right() && right() + gap > other.x()
                    && y - gap < other.bottom() && bottom() + gap > other.y();
        }

        /** 两块矩形的交集（严格几何，不含缝）；不相交返回 {@code null}。 */
        public static Box intersection(Box a, Box b) {
            double x = Math.max(a.x, b.x);
            double y = Math.max(a.y, b.y);
            double right = Math.min(a.right(), b.right());
            double bottom = Math.min(a.bottom(), b.bottom());
            if (right <= x || bottom <= y) {
                return null;
            }
            return new Box(x, y, right - x, bottom - y);
        }
    }

    /**
     * 原版快捷栏那条底带（GUI 坐标）：水平居中、贴底。
     *
     * @param viewportWidth  GUI 视口宽
     * @param viewportHeight GUI 视口高
     */
    public static Box hotbar(int viewportWidth, int viewportHeight) {
        return new Box((viewportWidth - OverlayBudget.VANILLA_HOTBAR_WIDTH) / 2.0,
                viewportHeight - OverlayBudget.VANILLA_HOTBAR_HEIGHT,
                OverlayBudget.VANILLA_HOTBAR_WIDTH, OverlayBudget.VANILLA_HOTBAR_HEIGHT);
    }

    /**
     * 面板落点：首选<b>居中于快捷栏</b>并贴底（这就是「快捷栏的位置」）；与 LLM 面板相撞时
     * 顺移到它右边（放不下再左移，还不行才整体上移）。
     *
     * @param viewportWidth  GUI 视口宽
     * @param viewportHeight GUI 视口高
     * @param panelWidth     面板这一档铺出来的宽（CSS 决定，纯读，不改布局）
     * @param panelHeight    面板这一档铺出来的高
     * @param llmPanel       yumoai 聊天 HUD 面板的真矩形；不在场传 {@code null}
     */
    public static Box place(int viewportWidth, int viewportHeight,
                            double panelWidth, double panelHeight, Box llmPanel) {
        Box band = hotbar(viewportWidth, viewportHeight);
        Box centered = new Box(band.centerX() - panelWidth / 2.0,
                viewportHeight - BOTTOM_INSET - panelHeight, panelWidth, panelHeight);
        if (llmPanel == null || !centered.claims(llmPanel, GAP)) {
            return centered;
        }
        // 顺移到 LLM 面板右侧：仍在快捷栏那条底带上，只是不压在聊天面板上
        double right = llmPanel.right() + GAP;
        if (right + panelWidth <= viewportWidth - EDGE) {
            return new Box(right, centered.y(), panelWidth, panelHeight);
        }
        // 左侧有空位（聊天面板偏右时）
        double left = llmPanel.x() - GAP - panelWidth;
        if (left >= EDGE) {
            return new Box(left, centered.y(), panelWidth, panelHeight);
        }
        // 左右都塞不下：从 LLM 面板上方过
        return new Box(centered.x(), Math.max(EDGE, llmPanel.y() - GAP - panelHeight),
                panelWidth, panelHeight);
    }

    /** 原版背包界面（{@code InventoryScreen}）的 GUI 矩形：原版 176×166 居中画（Item 363）。 */
    public static final int INVENTORY_WIDTH = 176;
    public static final int INVENTORY_HEIGHT = 166;

    /** 原版背包界面在视口里的 GUI 矩形（居中，跟原版 {@code AbstractContainerScreen} 同一个摆法）。 */
    public static Box inventory(int viewportWidth, int viewportHeight) {
        return new Box((viewportWidth - INVENTORY_WIDTH) / 2,
                (viewportHeight - INVENTORY_HEIGHT) / 2,
                INVENTORY_WIDTH, INVENTORY_HEIGHT);
    }

    /**
     * 背包上的详细面板落点（Item 363）：贴在背包旁边，优先右侧，放不下依次左 / 下 / 上，
     * 四处都放不下才落在视口中间（四周留 {@link #EDGE}），绝不压住背包格子。
     */
    public static Box placeBeside(int viewportWidth, int viewportHeight,
                                  double panelWidth, double panelHeight, Box obstacle) {
        if (obstacle == null) {
            return new Box(Math.max(EDGE, (viewportWidth - panelWidth) / 2.0),
                    Math.max(EDGE, (viewportHeight - panelHeight) / 2.0), panelWidth, panelHeight);
        }
        double y = panelHeight > viewportHeight - 2 * EDGE ? EDGE
                : Math.max(EDGE, Math.min(obstacle.y(), viewportHeight - EDGE - panelHeight));
        double right = obstacle.right() + GAP;
        if (right + panelWidth <= viewportWidth - EDGE) {
            return new Box(right, y, panelWidth, panelHeight);
        }
        double left = obstacle.x() - GAP - panelWidth;
        if (left >= EDGE) {
            return new Box(left, y, panelWidth, panelHeight);
        }
        double x = panelWidth > viewportWidth - 2 * EDGE ? EDGE
                : Math.max(EDGE, Math.min(obstacle.x(), viewportWidth - EDGE - panelWidth));
        double below = obstacle.bottom() + GAP;
        if (below + panelHeight <= viewportHeight - EDGE) {
            return new Box(x, below, panelWidth, panelHeight);
        }
        double above = obstacle.y() - GAP - panelHeight;
        if (above >= EDGE) {
            return new Box(x, above, panelWidth, panelHeight);
        }
        // ⑤：背包态四周都塞不下时落到视口左上（四周留 EDGE），避开居中的背包网格 ——
        // 原回落到底带会正好压住背包底部三行格子（挑刺 ⑤）。面板仍开着、命中框随行，G524 挂靠不变。
        // 分类 tab 条是浮在根上方的绝对定位元素（24 高 + 4 间隙），根若贴顶（EDGE）它会整行滑出
        // 视口被裁、点击也落空（背包场景要点「灾害」tab 切能力组），所以根顶留出这 28px。
        return new Box(EDGE, EDGE + 28.0, panelWidth, panelHeight);
    }

    /**
     * 暂停菜单时的上帝面板落点：原版暂停菜单居中，底带上的面板会压住它的按钮，
     * 所以暂停时把面板挪到视口左上（四周留 {@link #EDGE}），设置栏与命中框一起平移，
     * 不再压暂停按钮，也不丢失设置栏的可点性。
     */
    public static Box pause(int viewportWidth, int viewportHeight,
                            double panelWidth, double panelHeight) {
        return new Box(EDGE, EDGE, panelWidth, panelHeight);
    }
}
