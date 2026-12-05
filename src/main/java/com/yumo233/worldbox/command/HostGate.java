package com.yumo233.worldbox.command;

/**
 * 房主判定：纯逻辑，可以单独单测。
 *
 * <p>工单 §三：单机 = op；联机 = 房主是「第一个加入的 op」。判定材料只有两个：
 * 调用者的权限等级，以及「当前这个 op 是不是服务器记录里的第一个 op」（{@code ops.json}
 * 顺序，NeoForge 用 {@code ProfileCache} 的顺序记，取第一个就是房主）。
 *
 * <p>非 op 玩家永远不是房主（联机时普通玩家有上帝视角但不能改时间/不能开三国开局）。
 */
public final class HostGate {

    private HostGate() {
    }

    /** op 等级阈值：与 GodTools.REQUIRED_PERMISSION 一致，2 就是「可作弊/OP」。 */
    public static final int OP_LEVEL = 2;

    /**
     * @param permissionLevel 玩家在当前命令来源的权限等级（单机单人 = op 等级）
     * @param isFirstOp       true = 这个 op 是服务器记录里的第一个 op（联机房主）
     * @return 只有房主能做的操作（setup go / setup reset / sim speed 改时间）放行
     */
    public static boolean isHost(int permissionLevel, boolean isFirstOp) {
        return permissionLevel >= OP_LEVEL && isFirstOp;
    }

    /**
     * 房主 <b>或</b> 带 god 标签。带 god 标签的玩家不用是 op、也不用是第一个 op。
     *
     * @param permissionLevel 玩家在当前命令来源的权限等级
     * @param isFirstOp       true = 这个 op 是服务器记录里的第一个 op（联机房主）
     * @param hasGodTag       true = 玩家实体带 {@code god} 标签
     */
    public static boolean isHost(int permissionLevel, boolean isFirstOp, boolean hasGodTag) {
        return isHost(permissionLevel, isFirstOp) || hasGodTag;
    }

    /** 拒绝文案，统一从这里出，避免各指令各写一套。 */
    public static final String DENY_MESSAGE = "只有房主或上帝能用这个";

    /** 是否允许改时间（暂停/1x/2x/4x）。 */
    public static boolean canControlTime(int permissionLevel, boolean isFirstOp) {
        return isHost(permissionLevel, isFirstOp);
    }
}
