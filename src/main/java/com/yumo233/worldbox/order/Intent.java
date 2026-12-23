package com.yumo233.worldbox.order;

/**
 * ① 意图解析的产物：玩家想干什么（模型只出这个，不出 id）。
 *
 * <p>{@code action} 只认既有能力域里的几类真动作；{@code targetRef} / {@code direction} 是文字指称
 * （「赤岸城」「东南那个城」「它」）—— <b>不是 id</b>，id 只能由定位段从快照里找。</p>
 */
public record Intent(Action action, String targetRef, String direction, String text, int whenDay, int whenTroops) {

    public enum Action {
        ATTACK,
        HOLD,
        MUSTER,
        EXPAND,
        DEFEND,
        DECLARE_WAR,
        BETRAY,
        MAKE_PEACE,
        ALLY,
        THREAT,
        SCOUT,
        WORLD_OVERVIEW,
        LIST_ALLIANCES,
        /** 把圈好的地整体发展起来（建城 + 设扩张，交给长线计划）。 */
        DEVELOP,
        /** Item 538：给一座城改名（新名字放在 {@code text}）。 */
        RENAME_CITY,
        /** Item 538：给国号改名（新名字放在 {@code text}）。 */
        RENAME_POLITY,
        /** Item 538：迁都到 {@code targetRef} 指的那座城。 */
        SET_CAPITAL,
        /** Item 538：放弃 {@code targetRef} 指的那座城。 */
        ABANDON_CITY,
        UNKNOWN
    }

    public Intent {
        action = action == null ? Action.UNKNOWN : action;
        targetRef = targetRef == null ? "" : targetRef.trim();
        direction = direction == null ? "" : direction.trim();
        text = text == null ? "" : text;
        whenDay = Math.max(0, whenDay);
        whenTroops = Math.max(0, whenTroops);
    }

    /** 模型没解析出动作。 */
    public boolean unclear() {
        return action == Action.UNKNOWN;
    }

    public static Intent attack(String targetRef, String direction) {
        return new Intent(Action.ATTACK, targetRef, direction, "", 0, 0);
    }

    public static Intent hold(String targetRef, String direction) {
        return new Intent(Action.HOLD, targetRef, direction, "", 0, 0);
    }

    public static Intent policy(Action action, String targetRef, String direction) {
        return new Intent(action, targetRef, direction, "", 0, 0);
    }

    public static Intent mail(Action action, String targetRef, String direction, String text) {
        return new Intent(action, targetRef, direction, text, 0, 0);
    }

    public static Intent scout(String targetRef) {
        return new Intent(Action.SCOUT, targetRef, "", "", 0, 0);
    }

    public static Intent world() {
        return new Intent(Action.WORLD_OVERVIEW, "", "", "", 0, 0);
    }

    public static Intent alliances() {
        return new Intent(Action.LIST_ALLIANCES, "", "", "", 0, 0);
    }

    public static Intent develop() {
        return new Intent(Action.DEVELOP, "", "", "", 0, 0);
    }

    /** 城改名：{@code targetRef} 是要改的那座城，{@code text} 是新名字。 */
    public static Intent renameCity(String targetRef, String newName) {
        return new Intent(Action.RENAME_CITY, targetRef, "", newName, 0, 0);
    }

    /** 国号改名：{@code text} 是新国号。 */
    public static Intent renamePolity(String newName) {
        return new Intent(Action.RENAME_POLITY, "", "", newName, 0, 0);
    }

    /** 迁都：{@code targetRef} 是新都城。 */
    public static Intent setCapital(String targetRef) {
        return new Intent(Action.SET_CAPITAL, targetRef, "", "", 0, 0);
    }

    /** 弃城：{@code targetRef} 是要放弃的城。 */
    public static Intent abandonCity(String targetRef) {
        return new Intent(Action.ABANDON_CITY, targetRef, "", "", 0, 0);
    }

    public static Intent unknown() {
        return new Intent(Action.UNKNOWN, "", "", "", 0, 0);
    }

    /** 带上条件（不早于第 day 天 / 城里兵至少 troops），0 = 不限。 */
    public Intent when(int day, int troops) {
        return new Intent(action, targetRef, direction, text, day, troops);
    }
}
