package com.yumo233.worldbox.command;

/**
 * 「以哪个王国的身份说话」判定（纯函数，不碰 {@code net.minecraft}，方便单测）。
 *
 * <p>{@code /worldbox diplo} 里带 {@code <polityId>} 的入口都走这一条：不传就以调用者自己的国名义；
 * 传了也只有 op / 上帝生效，普通玩家带了也只能按自己的国算 —— 和 {@code diplo inbox}、
 * {@code alliance list} 这些老入口的权限分工保持一致。这样 op / 剧本脚本能代某个 AI 王国应答外交信，
 * 普通玩家拿不到这个能力。</p>
 */
public final class DiplomacyActor {

    private DiplomacyActor() {
    }

    /**
     * @param askedPolityId 调用者指名要用的王国，{@code null} 表示没传这个参数
     * @param canActAsOther op / 上帝才能代别人说话
     * @param ownPolityId   调用者自己的王国，0 表示还没有国
     * @param askedExists   指名的那个王国是否真的存在
     * @return 生效的王国 id；0 = 调用者自己没国；-1 = 指名的王国不存在
     */
    public static int resolve(Integer askedPolityId, boolean canActAsOther, int ownPolityId, boolean askedExists) {
        if (askedPolityId == null || !canActAsOther) {
            return ownPolityId;
        }
        return askedExists ? askedPolityId.intValue() : -1;
    }
}
