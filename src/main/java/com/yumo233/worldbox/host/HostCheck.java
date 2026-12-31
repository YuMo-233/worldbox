package com.yumo233.worldbox.host;

import java.util.Collection;
import java.util.List;

import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * 把「这条指令的执行者算不算房主」这一步 MC 相关的查表包起来，
 * 判定规则本身在纯函数 {@link HostGate} 里（可单测）。
 *
 * <p>开局后认本局保存的房主 UUID。没有快照时，房主是玩家列表里第一个带 op 权限的人。
 * 控制台及命令方块通过命令来源的权限等级判定。</p>
 *
 * <p><b>为什么在 {@code host} 包而不是 {@code command}</b>：这段判定的使用方是
 * {@code game} / {@code god} / {@code net}（服务层发回执、面板按钮判权限）和命令树
 * 两侧。它原来住在 {@code command} 包里，于是业务层反过来 import 命令树，
 * 给 {@code game} 加单测就得把命令树一起加载（Item 235）。搬到中立包后
 * {@code game} / {@code god} / {@code net} 对 {@code command} 的 import 清零，
 * 依赖方向只剩 command → host。</p>
 *
 * <p>明确授予的 god 标签继续走 {@link GodTools} 的判定。</p>
 */
public final class HostCheck {
    public static final String TRIAL_LOBBY_ONLY = "试赛中请使用试赛大厅与对局控制";


    private HostCheck() {}

    /** 当前来源是不是房主（{@code setup go} / {@code setup reset} / {@code sim speed} 用）。 */
    public static boolean isHost(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        if (GameService.isTrial(source.getServer())) {
            return isTrialHost(source.getPlayer());
        }
        // CommandSourceStack 只暴露「够不够某个等级」，没暴露原始等级；够 OP 就当 2，否则当 0
        int level = source.hasPermission(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, matchesRoundHost(source.getPlayer()));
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
        if (GameService.isTrial(source.getServer())) {
            return isTrialHost(source.getPlayer());
        }
        int level = source.hasPermission(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, matchesRoundHost(source.getPlayer()), isGod(source));
    }

    /** 不是房主/上帝就往来源回一句统一的拒绝文案。 */
    public static boolean requireHostOrGod(CommandSourceStack source) {
        if (isHostOrGod(source)) {
            return true;
        }
        source.sendFailure(net.minecraft.network.chat.Component.literal(HostGate.DENY_MESSAGE));
        return false;
    }

    private static boolean matchesRoundHost(ServerPlayer player) {
        if (player == null) {
            // 控制台等非玩家来源仍由 HostGate 检查 OP 等级。
            return true;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return false;
        }
        String host = GameService.state(server).hostUuid();
        return host.isBlank() ? isFirstOp(player) : host.equals(player.getUUID().toString());
    }

    /**
     * 玩家对象版本：网络包（UI 按钮）没有 {@link CommandSourceStack}，只能拿 {@link ServerPlayer} 判。
     *
     * <p>与 {@link #isHostOrGod(CommandSourceStack)} 使用同一个房主快照和 god 标签。</p>
     */
    public static boolean isHostOrGod(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        if (GameService.isTrial(player.getServer())) {
            return isTrialHost(player);
        }
        int level = player.hasPermissions(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, matchesRoundHost(player), hasGodTag(player));
    }

    /** 玩家对象版本，检查本局房主身份。 */
    public static boolean isHost(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        if (GameService.isTrial(player.getServer())) {
            return isTrialHost(player);
        }
        int level = player.hasPermissions(HostGate.OP_LEVEL) ? HostGate.OP_LEVEL : 0;
        return HostGate.isHost(level, matchesRoundHost(player));
    }

    private static boolean isTrialHost(ServerPlayer player) {
        return player != null && GameService.trialHost(player);
    }

    public static boolean requireLegacyControl(CommandSourceStack source) {
        if (!GameService.isTrial(source.getServer())) {
            return true;
        }
        source.sendFailure(net.minecraft.network.chat.Component.literal(TRIAL_LOBBY_ONLY));
        return false;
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
