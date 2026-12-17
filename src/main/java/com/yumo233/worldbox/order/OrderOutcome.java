package com.yumo233.worldbox.order;

import java.util.List;

/**
 * 五段管线的最后产物：一条给玩家的人话 + 实际下了哪些令、发出了哪些命令（复盘用）。
 */
public record OrderOutcome(Status status, String message, Target target, List<Order> orders,
                           List<EmperorCommand> commands, List<Target> choices) {

    public enum Status {
        /** 立刻办了。 */
        DONE,
        /** 挂了条件 / 先征兵等兵攒够，日结时再办。 */
        PENDING,
        /** 大动作已记下，等玩家在计划卡上点头。 */
        NEED_CONFIRM,
        /** 定位有歧义，反问了玩家一句（不是审批）。 */
        NEED_CLARIFY,
        /** 现在办不了 / 不能办，如实说了为什么。 */
        REFUSED,
        /** 没听懂玩家要干什么。 */
        UNPARSED,
        /** 系统执行返回失败。 */
        FAILED
    }

    public OrderOutcome {
        orders = orders == null ? List.of() : List.copyOf(orders);
        commands = commands == null ? List.of() : List.copyOf(commands);
        choices = choices == null ? List.of() : List.copyOf(choices);
    }

    /** 有没有真的往后台发过东西。 */
    public boolean acted() {
        return !commands.isEmpty();
    }

    /** 复盘一行：实际发出的命令。 */
    public List<String> actionLines() {
        return commands.stream().map(EmperorCommand::line).toList();
    }
}
