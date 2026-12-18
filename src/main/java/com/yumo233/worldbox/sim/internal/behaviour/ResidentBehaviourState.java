package com.yumo233.worldbox.sim.internal.behaviour;

/**
 * 一次决策的输入快照（ADR 0023 决定第 1 节「候选行为由身份 / 状态 / 环境决定」）。纯数据，不碰 Minecraft。
 *
 * <p>实体层每个决策周期从居民实体 + 模拟层收集这些信号，喂给候选集组装与门控。字段都是「这一刻的事实」，
 * 不持久化——下一次决策重新收集。</p>
 *
 * <p><b>近似说明</b>（A3 拿不到精确信号的地方，见报告）：</p>
 * <ul>
 *   <li>{@link #inCombat}：用「有攻击目标」近似「战斗中」——实体层能拿到 {@code getTarget() != null}，
 *       但拿不到「正在交战」的精确判定，所以以「有目标」为准。</li>
 *   <li>{@link #hasUncancellableTask}：用「当前这条行为还在执行（没走完 / 没到点）」近似「不可取消任务」。</li>
 *   <li>{@link #sleeping}：用实体 {@code isSleeping()}（原版睡眠状态）。</li>
 *   <li>{@link #shocked}：用「受击后短暂僵直计时」近似「震惊」——A3 没有独立的震惊系统，
 *       用最近一次受伤后的 N tick 当僵直窗。</li>
 * </ul>
 *
 * @param hasHome          有家点（本城有家）
 * @param homeFar          离家够远（回家才值得触发）
 * @param hasJob           已有工作（有工作就不再求职）
 * @param jobAvailable     城里有空位（没工作也能求职）
 * @param hungry           饥饿值低于阈值（进食才触发）
 * @param threatNear       附近有威胁（逃命才触发）
 * @param inCombat         战斗中（近似：有攻击目标）
 * @param hasUncancellableTask 有不可取消任务（近似：当前行为还在执行）
 * @param sleeping         睡觉中
 * @param shocked          震惊 / 受击僵直中（近似：受伤后短窗）
 */
public record ResidentBehaviourState(
        boolean hasHome,
        boolean homeFar,
        boolean hasJob,
        boolean jobAvailable,
        boolean hungry,
        boolean threatNear,
        boolean inCombat,
        boolean hasUncancellableTask,
        boolean sleeping,
        boolean shocked) {

    /** 一个「什么都不能触发」的空状态（测试 / 兜底用）。 */
    static ResidentBehaviourState idle() {
        return new ResidentBehaviourState(false, false, false, false, false, false,
                false, false, false, false);
    }
}
