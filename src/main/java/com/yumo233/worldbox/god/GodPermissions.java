package com.yumo233.worldbox.god;

import com.yumo233.worldbox.command.HostCheck;
import com.yumo233.worldbox.command.HostGate;
import com.yumo233.worldbox.game.GameService;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * 把 {@link GodAccess} 那条纯规则套到指令来源 / 玩家上：规则卡读值、房主判定都在这里做完，
 * 最后只调纯方法。判定集中一处 = {@link GodAccess#allowed(boolean, boolean, boolean)}，
 * 本类只是它的 Minecraft 适配层。
 *
 * <p>房主以开局那一刻的存档快照为准（{@link com.yumo233.worldbox.game.GameState#hostUuid()}），
 * 存档里没有（自由模式 / 没开局 / 老存档）才按 {@link HostCheck#isFirstOp(ServerPlayer)} 现算。</p>
 *
 * <p>控制台 / 命令方块没有玩家实体，按「够 op 就当房主」处理 —— 和 {@link HostCheck} 的老口径一致。</p>
 */
public final class GodPermissions {

    private GodPermissions() {}

    /**
     * 指令 source 的显式判定；不抛异常。规则卡 {@code godToolsEnabled} 开着时只认本局房主，
     * 关着时维持 op≥2。
     */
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

    /** 玩家版本的完整判定；服务器 / 玩家丢了就当没权限。 */
    public static boolean allowed(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return false;
        }
        boolean op = player.hasPermissions(HostGate.OP_LEVEL);
        return GodAccess.allowed(cardOn(server), isHost(server, player), op);
    }

    /**
     * 被拒时该回哪句话，直接给指令 / 服务拿去 {@code sendFailure} / {@code Outcome.fail}。
     *
     * <p>文案按 {@link GodAccess#denyMessage(boolean, boolean)} 的纯规则出：卡开着却说
     * 「裁判」会把责任指错人，得改说「房主」。控制台 / 命令方块没有玩家实体，无法谈房主，
     * 一律回老文案。</p>
     */
    public static String denyMessage(CommandSourceStack source) {
        if (source == null) {
            return GodTools.DENY_MESSAGE;
        }
        ServerPlayer player = source.getPlayer();
        MinecraftServer server = source.getServer();
        if (player == null || server == null) {
            return GodTools.DENY_MESSAGE;
        }
        return GodAccess.denyMessage(cardOn(server), isHost(server, player));
    }

    /** 规则卡 {@code godToolsEnabled} 现在的值（读不到就当关）。 */
    public static boolean cardOn(MinecraftServer server) {
        return server != null && GameService.state(server).rules().godToolsEnabled();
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

    /**
     * 是不是「上帝」：玩家实体带 {@code god} 标签，或没有实体的控制台 / 命令方块有 op 权限。
     * 这是给对局指令用的身份判定，不改变 {@link #allowed(CommandSourceStack)} 原有的上帝工具门槛。
     */
    public static boolean isGod(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        Entity entity = source.getEntity();
        return GodTools.allowed(entity == null ? null : entity.getTags(),
                source.hasPermission(GodTools.REQUIRED_PERMISSION));
    }
}
