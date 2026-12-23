package com.yumo233.worldbox.order;

/**
 * 编排层落下来的一条令：动什么、冲谁去、什么条件才动（纯 record）。
 *
 * <p>动作类型只落在既有能力域（8 个工具对应的动作）；面板、世界回应句、战略图层只订阅它。
 * 条件两个都为 0 表示立刻办，否则由 Backend 交给 PendingOrders 按天结算。</p>
 */
public record Order(Action action, Target target, int whenDay, int whenTroops) {

    /** 动作类型 → 既有工具名。 */
    public enum Action {
        QUERY_WORLD("query_world"),
        QUERY_POLITY("query_polity"),
        SET_CITY_POLICY("set_city_policy"),
        ORDER_ARMY("order_army"),
        SEND_MAIL("send_mail"),
        READ_MAIL("read_mail"),
        DRAFT_MAIL("draft_mail"),
        LIST_ALLIANCES("list_alliances"),
        /** Item 538：给城改名。 */
        RENAME_CITY("rename_city"),
        /** Item 538：改国号。 */
        RENAME_POLITY("rename_polity"),
        /** Item 538：迁都。 */
        SET_CAPITAL("set_capital"),
        /** Item 538：弃城。 */
        ABANDON_CITY("abandon_city");

        private final String tool;

        Action(String tool) {
            this.tool = tool;
        }

        public String tool() {
            return tool;
        }
    }

    public Order {
        if (action == null) {
            throw new IllegalArgumentException("动作不能为空");
        }
        target = target == null ? new Target.None() : target;
        whenDay = Math.max(0, whenDay);
        whenTroops = Math.max(0, whenTroops);
    }

    /** 没带条件，立刻办。 */
    public boolean immediate() {
        return whenDay <= 0 && whenTroops <= 0;
    }
}
