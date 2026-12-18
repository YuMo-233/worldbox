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

    public static Intent unknown() {
        return new Intent(Action.UNKNOWN, "", "", "", 0, 0);
    }

    /** 带上条件（不早于第 day 天 / 城里兵至少 troops），0 = 不限。 */
    public Intent when(int day, int troops) {
        return new Intent(action, targetRef, direction, text, day, troops);
    }
}
