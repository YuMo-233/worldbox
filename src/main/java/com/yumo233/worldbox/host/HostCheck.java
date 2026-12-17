package com.yumo233.worldbox.host;

import java.util.Collection;
import java.util.List;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yumo233.worldbox.god.GodTools;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * 把「这条指令的执行者算不算房主」这一步 MC 相关的查表包起来，
 * 判定规则本身在纯函数 {@link HostGate} 里（可单测）。
 *
 * <p>「第一个 op」= 玩家列表（按加入顺序）里第一个带 op 权限的人。
 * 单机单人就是他本人；联机时第一个进来的 op 说了算。
 * 控制台 / 命令方块没有玩家实体，直接按房主处理。</p>
 *
 * <p><b>为什么在 {@code host} 包而不是 {@code command}</b>：这段判定的使用方是
 * {@code game} / {@code god} / {@code net}（服务层发回执、面板按钮判权限）和命令树
 * 两侧。它原来住在 {@code command} 包里，于是业务层反过来 import 命令树，
 * 给 {@code game} 加单测就得把命令树一起加载（Item 235）。搬到中立包后
 * {@code game} / {@code god} / {@code net} 对 {@code command} 的 import 清零，
 * 依赖方向只剩 command → host。</p>
 *
 * <p>本类只依赖 {@link GodTools} 里的纯判定（标签集合进、布尔出），
 * 不碰 {@code GodPermissions}：那边要读规则卡与房主快照，而它反过来要调本类的
 * {@link #isFirstOp(ServerPlayer)}，互相 import 会成环。</p>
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
        return HostGate.isHost(level, isFirstOp(source), isGod(source));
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

    /**
     * 来源算不算上帝：带实体的按 {@code god} 标签判，没有实体的（控制台 / 命令方块）按 op 判。
     *
     * <p>口径与 {@code GodPermissions#isGod(CommandSourceStack)} 逐字一致，只是这边只调
     * {@link GodTools} 的纯判定，不去 import {@code GodPermissions}（那边要 import 本类，会成环）。</p>
     */
    private static boolean isGod(CommandSourceStack source) {
        Entity entity = source.getEntity();
        Collection<String> tags = entity == null ? null : entity.getTags();
        return GodTools.allowed(tags, source.hasPermission(GodTools.REQUIRED_PERMISSION));
    }

    private static boolean hasGodTag(ServerPlayer player) {
        return GodTools.hasGodTag(player.getTags());
    }
}
