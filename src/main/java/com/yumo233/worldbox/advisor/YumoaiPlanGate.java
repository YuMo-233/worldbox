package com.yumo233.worldbox.advisor;

import java.util.ArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.yumo233.worldbox.order.PlanGate;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiTools;

/**
 * 生产用的计划卡通道：把一句话下令的大动作真的交成一张会弹的计划卡。
 *
 * <p>{@link PlanGate#NONE} 只把参数记进 {@link PlanConfirm}，不弹卡，玩家被提示去点一张永远不会出现的卡（阻断级）。
 * 这里把同一份计划交给 yumoai 的 {@code submit_plan} 通道（{@link YumoAiTools#submitPlan}），由 yumoai 客户端负责弹卡；
 * 玩家点「就这么干」后 {@link AdvisorClient#onPlanConfirmed} 取出暂存的命令原样执行，和参谋聊天路径完全一致。</p>
 *
 * <p>{@link YumoAiTools#submitPlan} 自带客户端线程切换，在客户端工作线程里调也安全；弹不出来时记日志、不谎报成功。</p>
 */
public final class YumoaiPlanGate implements PlanGate {

    private static final Logger LOGGER = LoggerFactory.getLogger(YumoaiPlanGate.class);

    @Override
    public void submit(PlanRequest request) {
        ApiPlan plan = new ApiPlan();
        plan.summary = request.summary();
        plan.risk = request.risk();
        plan.steps = new ArrayList<>();
        for (String step : request.steps()) {
            plan.steps.add(new ApiPlan.Step(step, step));
        }
        YumoAiTools.Outcome outcome = YumoAiTools.submitPlan(plan.toJson());
        if (!outcome.ok) {
            LOGGER.warn("[worldbox] 大动作的计划卡没弹起来：{}", outcome.text);
        }
    }
}
