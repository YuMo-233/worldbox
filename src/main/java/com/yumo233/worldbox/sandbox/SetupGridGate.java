package com.yumo233.worldbox.sandbox;

/**
 * 「这个玩家还要不要收选点栅格」的判定。
 *
 * <p>单独抽出来是为了不引用任何 Minecraft 类型，单测能直接跑；{@link SetupSyncService}
 * 只负责把判定结果换成 {@code SetupGridPayload}。</p>
 *
 * <p>投过部落的玩家不再收栅格：客户端拿不到 grid 就不会继续预览/点确定，
 * 避免点了被服务端静默拒掉。{@code /worldbox setup reset} 会清空已投名单，
 * 于是同一玩家又回到「收栅格」——重开流程不受影响。</p>
 */
public final class SetupGridGate {

    private SetupGridGate() {}

    /**
     * @param sessionSelecting 会话是否处于手动选点阶段
     * @param hasPlaced        该玩家本轮是否已经投过部落
     * @return 为 true 时推正常栅格，false 时推 {@code off()} 撤掉预览
     */
    public static boolean shouldSelect(boolean sessionSelecting, boolean hasPlaced) {
        return sessionSelecting && !hasPlaced;
    }
}
