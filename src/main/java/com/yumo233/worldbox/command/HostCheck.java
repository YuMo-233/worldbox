package com.yumo233.worldbox.command;

import java.util.List;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.GodTools;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 把「这条指令的执行者算不算房主」这一步 MC 相关的查表包起来，
 * 判定规则本身在纯函数 {@link HostGate} 里（可单测）。
 *
 * <p>「第一个 op」= 玩家列表（按加入顺序）里第一个带 op 权限的人。
 * 单机单人就是他本人；联机时第一个进来的 op 说了算。
 * 控制台 / 命令方块没有玩家实体，直接按房主处理。</p>
 */
public final class HostCheck {

    private HostCheck() {}

    /** 当前来源是不是房主（{@code setup go} / {@code setup reset} / {@code sim speed} 用）。 */
    public static boolean isHost(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        // CommandSourceStack 只暴露「够不够某个等级」，没暴露原始等级；够 OP 就当 2，否则当 0
        int level = source.hasPermission(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, isFirstOp(source));
    }

    /** 不是房主就往来源回一句统一的拒绝文案。 */
    public static boolean requireHost(CommandSourceStack source) {
        if (isHost(source)) {
            return true;
        }
        source.sendFailure(net.minecraft.network.chat.Component.literal(HostGate.DENY_MESSAGE));
        return false;
    }

    /** 当前来源是不是房主或带 god 标签（对局 start/end/next/rule 用）。 */
    public static boolean isHostOrGod(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        int level = source.hasPermission(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, isFirstOp(source), GodPermissions.isGod(source));
    }

    /** 不是房主/上帝就往来源回一句统一的拒绝文案。 */
    public static boolean requireHostOrGod(CommandSourceStack source) {
        if (isHostOrGod(source)) {
            return true;
        }
        source.sendFailure(net.minecraft.network.chat.Component.literal(HostGate.DENY_MESSAGE));
        return false;
    }

    private static boolean isFirstOp(CommandSourceStack source) {
        ServerPlayer self;
        try {
            self = source.getPlayerOrException();
        } catch (CommandSyntaxException e) {
            return true;
        }
        return isFirstOp(self);
    }

    /**
     * 玩家对象版本：网络包（UI 按钮）没有 {@link CommandSourceStack}，只能拿 {@link ServerPlayer} 判。
     *
     * <p>语义和 {@link #isHostOrGod(CommandSourceStack)} 完全一致：第一个 op（房主）或带 god 标签的人。</p>
     */
    public static boolean isHostOrGod(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        int level = player.hasPermissions(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, isFirstOp(player), hasGodTag(player));
    }

    /** 玩家对象版本：只算房主（第一个 op），不含 god 标签。 */
    public static boolean isHost(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        int level = player.hasPermissions(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, isFirstOp(player));
    }

    /**
     * 第一个 op 就是房主（没有存档快照时的现算口径，{@code GodAccess} 的「没开局」分支也用它）。
     */
    public static boolean isFirstOp(ServerPlayer self) {
        MinecraftServer server = self.getServer();
        if (server == null) {
            return false;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        for (ServerPlayer player : players) {
            if (player.hasPermissions(HostGate.OP_LEVEL)) {
                return player.getUUID().equals(self.getUUID());
            }
        }
        return false;
    }

    private static boolean hasGodTag(ServerPlayer player) {
        return GodTools.hasGodTag(player.getTags());
    }
}
