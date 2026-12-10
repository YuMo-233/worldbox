package com.yumo233.worldbox.god;

import com.yumo233.worldbox.command.HostCheck;
import com.yumo233.worldbox.command.HostGate;
import com.yumo233.worldbox.game.GameService;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 上帝工具的<b>唯一权限闸</b>：规则卡 {@code godToolsEnabled} 与「谁算房主」只在这里合流，
 * 指令、服务、面板动作全走它。
 *
 * <p>规则：卡开着时只有本局房主能动手（其余 op 也不行）；卡关着时维持老规矩 op≥2。
 * 房主以开局那一刻的存档快照为准（{@link com.yumo233.worldbox.game.GameState#hostUuid()}），
 * 存档里没有（自由模式 / 没开局 / 老存档）才按 {@link HostCheck#isFirstOp(ServerPlayer)} 现算。</p>
 *
 * <p>控制台 / 命令方块没有玩家实体，按「够 op 就当房主」处理 —— 和 {@link HostCheck} 的老口径一致。</p>
 */
public final class GodAccess {

    private GodAccess() {}

    /**
     * 纯判定（单测得起来）：卡开着只认房主，卡关着只看 op。
     *
     * @param godToolsEnabled 本局规则卡开没开
     * @param host            这个来源算不算房主
     * @param op              这个来源够不够 op 门槛
     */
    public static boolean allowed(boolean godToolsEnabled, boolean host, boolean op) {
        return godToolsEnabled ? host : op;
    }

    /** 规则卡 {@code godToolsEnabled} 现在的值（读不到就当关）。 */
    public static boolean cardOn(MinecraftServer server) {
        return server != null && GameService.state(server).rules().godToolsEnabled();
    }

    /** 玩家版本的完整判定；服务器丢了就当没权限。 */
    public static boolean allowed(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return false;
        }
        boolean op = player.hasPermissions(HostGate.OP_LEVEL);
        return allowed(cardOn(server), isHost(server, player), op);
    }

    /** 指令来源版本：玩家走上面的判定，控制台 / 命令方块按 op 放行。 */
    public static boolean allowed(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return source.hasPermission(HostGate.OP_LEVEL);
        }
        return allowed(source.getServer(), player);
    }

    /**
     * 这个玩家是不是<b>本局房主</b>：优先认开局快照的 UUID，没有快照就按「第一个 op」现算。
     */
    public static boolean isHost(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return false;
        }
        String stored = GameService.state(server).hostUuid();
        if (stored != null && !stored.isBlank()) {
            return stored.equals(player.getUUID().toString());
        }
        return HostCheck.isFirstOp(player);
    }
}
