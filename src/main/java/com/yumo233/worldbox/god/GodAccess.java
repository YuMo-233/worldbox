package com.yumo233.worldbox.god;

/**
 * 上帝工具的<b>唯一一条判定规则</b>：规则卡 {@code godToolsEnabled} 开着时只认本局房主，
 * 关着时维持老规矩 op≥2。指令、服务、面板动作最后都落到这一个方法上。
 *
 * <p>这个类故意<b>不引用任何 {@code net.minecraft} 类型</b>（跟 {@link GodTools} 一样）：
 * 纯布尔进、纯布尔出，单测源集里没有 MC 也能直接跑三种情形。
 * 「谁算房主」「规则卡现在开着没」这些要碰服务端的事，全在
 * {@link GodPermissions} 里算完了再传进来 —— 那边是这条规则的唯一调用方。</p>
 *
 * <p>判定为什么这么定（取舍，代码读不到）：</p>
 * <ul>
 *   <li>卡开着时<b>不</b>再认「别的 op」：工单要的是「这局的房主一个人说了算」，
 *       多认一个 op 就等于卡上写的「房主专属」没意义。</li>
 *   <li>卡关着时<b>不</b>降级成「谁都不行」：老存档、自由模式、没开卡的服，行为必须跟接线前一模一样。</li>
 *   <li>房主判定用开局快照的 UUID（见 {@code GameState.hostUuid()}），没快照才回退「第一个 op」现算 ——
 *       否则开局后 op 顺序一变，权限就跟着漂。</li>
 * </ul>
 */
public final class GodAccess {

    private GodAccess() {}

    /**
     * 纯判定（单测得起来）：卡开着只认房主，卡关着只看 op。
     *
     * @param godToolsEnabled 本局规则卡开没开
     * @param host            这个来源算不算本局房主
     * @param op              这个来源够不够 op 门槛
     */
    public static boolean allowed(boolean godToolsEnabled, boolean host, boolean op) {
        return godToolsEnabled ? host : op;
    }

    /**
     * 被拒时回哪句话（纯函数，单测直接断言文本）。
     *
     * <p>卡开着还不让动，原因只可能是「不是房主」—— 这时候必须说清楚是谁说了算，
     * 而不是丢一句含糊的「只有裁判能动」。卡关着就还是老的 op 口径，老文案不动。</p>
     */
    public static String denyMessage(boolean godToolsEnabled, boolean host) {
        return godToolsEnabled && !host ? GodTools.HOST_ONLY_MESSAGE : GodTools.DENY_MESSAGE;
    }

    /**
     * 带「动作是否开放」的纯判定：卡关着维持老规矩（只看 op），卡开着时房主恒可、
     * 非房主只对房主开放过的动作放行。开放清单由调用方按动作算好传进来。
     *
     * @param shared 房主有没有把这个具体动作开放给非房主
     */
    public static boolean allowed(boolean godToolsEnabled, boolean host, boolean op, boolean shared) {
        if (!godToolsEnabled) {
            return op;
        }
        return host || shared;
    }

    /**
     * 带「开放清单是否为空」的被拒文案：卡开着、不是房主、且清单非空却偏偏没开放这一项时，
     * 才说「房主没把这个动作开放给你」；清单本来就空（什么都没开放）时维持「只有房主能动这个世界」，
     * 跟老口径一致。其余情形沿用老文案。
     *
     * @param anyShared 房主的开放清单是不是非空
     */
    public static String denyMessage(boolean godToolsEnabled, boolean host, boolean anyShared) {
        return godToolsEnabled && !host && anyShared ? GodTools.NOT_SHARED_MESSAGE
                : denyMessage(godToolsEnabled, host);
    }
}
