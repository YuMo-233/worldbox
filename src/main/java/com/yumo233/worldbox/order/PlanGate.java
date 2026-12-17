package com.yumo233.worldbox.order;

import java.util.List;

/**
 * 大动作（宣战 / 背叛）让玩家点一次头的出口。
 *
 * <p>生产实现接模型侧的 submit_plan / PlanConfirm（在 advisor 侧包一层）；单测塞假实现只记下请求。
 * 编排层只交计划、不碰审批 UI —— 带条件待办走条件本身，不经过这里。</p>
 */
public interface PlanGate {

    /** 交一份计划卡：玩家确认后系统照暂存参数执行。 */
    void submit(PlanRequest request);

    /** 计划卡内容：一句话摘要 + 步骤 + 风险。 */
    record PlanRequest(String summary, List<String> steps, String risk) {
        public PlanRequest {
            summary = summary == null ? "" : summary;
            steps = steps == null ? List.of() : List.copyOf(steps);
            risk = risk == null ? "" : risk;
        }
    }

    /** 没有计划卡通道（例如纯规则环境）时的空实现。 */
    PlanGate NONE = request -> {};
}
