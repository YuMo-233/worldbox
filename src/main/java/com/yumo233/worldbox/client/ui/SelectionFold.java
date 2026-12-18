package com.yumo233.worldbox.client.ui;

/**
 * Item 411：选中面板（{@code #selpanel}）主次分层的纯逻辑 —— 常态默认只留核心 ≤5 行，
 * 其余折叠进可点的「+N」按钮；展开后全部行不再折叠。小视口档（GUI 高 ≤300）沿用更紧的
 * 保留数（城 4 / 军 3），保证 63 高的预算框不被撑破。
 *
 * <p>行分三组（跟 panel.html 的 class 一一对应）：{@code wb-selcity} 城 11 行、
 * {@code wb-selarmy} 军 5 行、{@code wb-selx} 折算 3 行（不分城 / 军）。城 / 军哪一组在显示由
 * SelectionPanel 挂的 {@code wb-hidden} 决定，本类只管「每组保留前几行、折掉几行、按钮写几」。</p>
 *
 * <p>这里不碰 DOM / 不依赖 Minecraft：所有判断都在纯 int / boolean 上算，单测直接喂数值。</p>
 */
public final class SelectionFold {

    /** 常态（非小视口）收起的保留行数：城 5（城市/政体/人口/驻军/粮食）、军 5。 */
    public static final int KEEP_CITY = 5;
    public static final int KEEP_ARMY = 5;
    /** 小视口档（GUI 高 ≤ OverlayBudget.SMALL_VIEWPORT_HEIGHT）保留数：城 4 / 军 3。 */
    public static final int KEEP_CITY_SMALL = 4;
    public static final int KEEP_ARMY_SMALL = 3;
    /** 折算三行默认一行都不留。 */
    public static final int KEEP_EXTRA = 0;

    private final int rowsCity;
    private final int rowsArmy;
    private final int rowsExtra;
    private final boolean small;
    private final boolean collapsed;

    private SelectionFold(int rowsCity, int rowsArmy, int rowsExtra, boolean small, boolean collapsed) {
        this.rowsCity = Math.max(0, rowsCity);
        this.rowsArmy = Math.max(0, rowsArmy);
        this.rowsExtra = Math.max(0, rowsExtra);
        this.small = small;
        this.collapsed = collapsed;
    }

    /** @param collapsed true = 收起态（默认）；false = 用户已点开、会话内记住的展开态。 */
    public static SelectionFold of(int rowsCity, int rowsArmy, int rowsExtra, boolean small, boolean collapsed) {
        return new SelectionFold(rowsCity, rowsArmy, rowsExtra, small, collapsed);
    }

    public boolean small() {
        return small;
    }

    public boolean collapsed() {
        return collapsed;
    }

    public int rowsCity() {
        return rowsCity;
    }

    public int rowsArmy() {
        return rowsArmy;
    }

    public int rowsExtra() {
        return rowsExtra;
    }

    /** 城组保留前几行：收起态 5（小视口 4）；展开态全留（小视口仍按 4 兜底，防撑破预算框）。 */
    public int keepCity() {
        if (small) {
            return KEEP_CITY_SMALL;
        }
        return collapsed ? Math.min(KEEP_CITY, rowsCity) : rowsCity;
    }

    /** 军组保留前几行：收起态 5（小视口 3）；展开态全留（小视口仍按 3 兜底）。 */
    public int keepArmy() {
        if (small) {
            return KEEP_ARMY_SMALL;
        }
        return collapsed ? Math.min(KEEP_ARMY, rowsArmy) : rowsArmy;
    }

    /** 折算了 3 行保留几行：收起态 0，展开态全留。 */
    public int keepExtra() {
        return collapsed ? KEEP_EXTRA : rowsExtra;
    }

    public int hiddenCity() {
        return Math.max(0, rowsCity - keepCity());
    }

    public int hiddenArmy() {
        return Math.max(0, rowsArmy - keepArmy());
    }

    public int hiddenExtra() {
        return Math.max(0, rowsExtra - keepExtra());
    }

    /** 城选中时「+N」按钮写的数：城折掉的 + 折算折掉的（城组在场时折算行也常显在末尾）。 */
    public int badgeCity() {
        return hiddenCity() + hiddenExtra();
    }

    /** 军选中时「+N」按钮写的数：军折掉的 + 折算折掉的。 */
    public int badgeArmy() {
        return hiddenArmy() + hiddenExtra();
    }

    /** 选城时默认 / 当前可见的行数（城组可见行 + 折算可见行）。 */
    public int visibleForCity() {
        return (rowsCity - hiddenCity()) + (rowsExtra - hiddenExtra());
    }

    /** 选军时默认 / 当前可见的行数（军组可见行 + 折算可见行）。 */
    public int visibleForArmy() {
        return (rowsArmy - hiddenArmy()) + (rowsExtra - hiddenExtra());
    }

    /** 第 index 行（0 起，组内顺序）是否该挂 wb-folded。 */
    public static boolean folded(int index, int keep) {
        return index >= keep;
    }
}
