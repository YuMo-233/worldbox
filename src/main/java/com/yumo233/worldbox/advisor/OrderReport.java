package com.yumo233.worldbox.advisor;

import java.util.List;

/**
 * 回报句（Item 373 · 玩法深度 Phase 1 · 活 B · 管线第 ⑤ 段）。
 *
 * <p>给玩家看的是<b>一句人话</b>，下面固定跟一行「已做的动作」供复盘
 * （每个动作写清工具名与关键参数）；不做按钮列表、不加可点选项——
 * 玩家只看结果，需要澄清时另走 {@code OrderInterpreter} 的一句反问。</p>
 *
 * @param headline 一句人话（说结果，不堆术语）
 * @param actions  已经落地的动作（供复盘）
 */
public record OrderReport(String headline, List<DoneAction> actions) {

    /** 「已做的动作」行的固定前缀。 */
    public static final String ACTIONS_PREFIX = "已做的动作：";

    /**
     * 一条已做的动作。
     *
     * @param tool    工具名（如 {@code order_army} / {@code set_city_policy}）
     * @param summary 关键参数与结果（如 {@code 赤岸城 #12 挂 when_troops=120}）
     */
    public record DoneAction(String tool, String summary) {

        public DoneAction {
            tool = tool == null ? "" : tool.trim();
            summary = summary == null ? "" : summary.trim();
        }

        /** 「工具：参数（结果）」。 */
        public String text() {
            if (tool.isEmpty()) {
                return summary;
            }
            if (summary.isEmpty()) {
                return tool;
            }
            return tool + "：" + summary;
        }
    }

    public OrderReport {
        headline = headline == null ? "" : headline.trim();
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    /** 成功 / 办妥。 */
    public static OrderReport done(String headline, List<DoneAction> actions) {
        return new OrderReport(headline, actions);
    }

    /** 进行中 / 还没落地：动作列表如实写已经做了哪一步，没有就写「无」。 */
    public static OrderReport pending(String headline, List<DoneAction> actions) {
        return new OrderReport(headline, actions);
    }

    /** 失败 / 打不了：如实说原因，动作列表写没做的事以外已经做过的。 */
    public static OrderReport failed(String headline, List<DoneAction> actions) {
        return new OrderReport(headline, actions);
    }

    /** 构造一条动作的快捷方法。 */
    public static DoneAction action(String tool, String summary) {
        return new DoneAction(tool, summary);
    }

    /** 「已做的动作：……」一行；没有动作写「无」，不留空。 */
    public String actionsLine() {
        if (actions.isEmpty()) {
            return ACTIONS_PREFIX + "无";
        }
        StringBuilder out = new StringBuilder(ACTIONS_PREFIX);
        for (int i = 0; i < actions.size(); i++) {
            if (i > 0) {
                out.append('；');
            }
            out.append(actions.get(i).text());
        }
        return out.toString();
    }

    /** 两句回报：第一行人话，第二行「已做的动作」，行尾不带换行。 */
    public String text() {
        return headline + "\n" + actionsLine();
    }
}
