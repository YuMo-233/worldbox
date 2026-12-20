package com.yumo233.worldbox.order;

/**
 * 编排层与模型之间的唯一接口（反转依赖）：编排层不 import 模型库。
 *
 * <p>生产实现放 advisor 侧包一层 {@code YumoAi.chat}；单测塞假实现。模型接不上时
 * {@link #parseOrder} 可以抛异常或返回 {@link Intent#unknown()}，编排层不会崩。</p>
 */
public interface LlmPort {

    /**
     * 把玩家一句人话解析成 {@link Intent}。解析不出动作就返回 {@link Intent#unknown()}，别硬猜。
     *
     * @param text    玩家原话
     * @param context 当前局势文字（含玩家刚拍/圈的位置与选中的目标）
     */
    Intent parseOrder(String text, String context);

    /** 把回报润色成人话；返回 null / 空白 / 抛异常时调用方用原话兜底。 */
    default String polish(String text) {
        return text;
    }
    /**
     * 模型通道现在能不能用。默认就绪：单测的假实现与无界面路径都不用额外声明，
     * 生产实现读引擎就绪位（见 {@code AdvisorOrderLlm}）。
     */
    default LlmAvailability availability() {
        return LlmAvailability.READY;
    }

    /** 模型不可用时的空实现：不做自然语言解析，规则照算。 */
    LlmPort NONE = (text, context) -> Intent.unknown();
}
