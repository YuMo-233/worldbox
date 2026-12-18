package com.yumo233.worldbox.sim.internal.behaviour;

/**
 * 四条门控（ADR 0023 决定第 4 节）。纯 Java，单测直接验负例。
 *
 * <p>门控是<b>候选集过滤</b>，不是事后取消：被挡住的行为根本不进候选集，所以不会出现「抽中了又反悔」。
 * 四条：</p>
 * <ol>
 *   <li><b>战斗中</b>（有攻击目标）→ 挡进食 / 回家 / 求职。</li>
 *   <li><b>有不可取消任务</b>（正在执行一条不可打断的行为）→ 挡所有会换目标的行为。</li>
 *   <li><b>睡觉</b> → 除逃命外全挡。</li>
 *   <li><b>震惊</b>（受击 / 爆炸后短暂僵直）→ 除逃命外全挡。</li>
 * </ol>
 *
 * <p><b>逃命为什么在「任务」门控里也放行</b>：逃命是生存反射，不是「换个目的地继续闲逛」。ADR 的睡觉 /
 * 震惊两条都明确「除逃命外全挡」，任务这条的意图是「防止走两步就被抽签打断导致原地抖」，逃命不属于
 * 这种抖动。若把逃命也挡掉，居民在长任务里遇到威胁就站着挨打，与行为 #5「人躲开」的目的直接冲突，
 * 所以这里把逃命当反射放行——这是实现取舍，报告里写明。</p>
 */
public final class ResidentGates {

    private ResidentGates() {
    }

    /**
     * 这条行为在当前状态下是否被门控挡住。
     *
     * @return true = 被挡住，不进候选集
     */
    static boolean blocked(ResidentBehaviour behaviour, ResidentBehaviourState state) {
        // 睡觉 / 震惊：除逃命外全挡。
        if (state.sleeping() || state.shocked()) {
            return behaviour != ResidentBehaviour.FLEE;
        }
        // 战斗中：挡进食 / 回家 / 求职。
        if (state.inCombat()) {
            if (behaviour == ResidentBehaviour.EAT
                    || behaviour == ResidentBehaviour.GO_HOME
                    || behaviour == ResidentBehaviour.SEEK_WORK) {
                return true;
            }
        }
        // 有不可取消任务：挡所有会换目标的行为（逃命作为生存反射放行，见类注释）。
        if (state.hasUncancellableTask()) {
            if (behaviour != ResidentBehaviour.FLEE) {
                return true;
            }
        }
        return false;
    }
}
