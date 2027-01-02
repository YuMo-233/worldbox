package com.yumo233.worldbox.god;

import java.util.Set;

import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sandbox.SandboxDimension;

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
 * <p>自由模式沿用原有的 OP、房主和共享动作权限。正式试赛的世界工具只向开启规则卡的参战房主开放，
 * 本国命令由参战身份和实际目标归属决定。</p>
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
            return !GameService.isTrial(source.getServer()) && source.hasPermission(HostGate.OP_LEVEL);
        }
        return allowed(source.getServer(), player);
    }

    /** 玩家版本的完整判定；服务器 / 玩家丢了就当没权限。 */
    public static boolean allowed(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return false;
        }
        if (GameService.isTrial(server)) {
            return trialAllowed(server, player, null);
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
        if (GameService.isTrial(server)) {
            return trialDenial(player, null);
        }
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

    /** 房主开放给非房主的动作集合（规则 {@code godSharedActions}；默认空 = 不开放）。 */
    public static Set<GodActionKind> sharedActions(MinecraftServer server) {
        if (server == null) {
            return Set.of();
        }
        return GodActionKind.parseShare(GameService.state(server).rules().godSharedActions());
    }

    /**
     * 带动作的显式判定。正式试赛按本国命令和世界工具各自的权限判定。
     * 这是所有 god 服务 / 指令唯一的动作级闸门。
     */
    public static boolean allowed(CommandSourceStack source, GodActionKind kind) {
        if (source == null) {
            return false;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return !GameService.isTrial(source.getServer()) && source.hasPermission(HostGate.OP_LEVEL);
        }
        return allowed(source.getServer(), player, kind);
    }

    /** 带动作的玩家判定；自由模式沿用房主、OP 与共享动作规则。 */
    public static boolean allowed(MinecraftServer server, ServerPlayer player, GodActionKind kind) {
        if (server == null || player == null) {
            return false;
        }
        if (GameService.isTrial(server)) {
            return trialAllowed(server, player, kind);
        }
        boolean op = player.hasPermissions(HostGate.OP_LEVEL);
        boolean host = isHost(server, player);
        boolean shared = kind != null && sharedActions(server).contains(kind);
        return GodAccess.allowed(cardOn(server), host, op, shared);
    }

    /** 带动作的被拒文案：区分「房主没开放这个动作」与「只有房主 / 裁判能动」。 */
    public static String denyMessage(CommandSourceStack source, GodActionKind kind) {
        if (source == null) {
            return GodTools.DENY_MESSAGE;
        }
        ServerPlayer player = source.getPlayer();
        MinecraftServer server = source.getServer();
        if (GameService.isTrial(server)) {
            return trialDenial(player, kind);
        }
        if (player == null || server == null) {
            return GodTools.DENY_MESSAGE;
        }
        boolean host = isHost(server, player);
        // 被拒文案只看「清单开没开过东西」：清单非空却没开放这一项才说「房主没开放这个动作」，
        // 清单本来就空时沿用「只有房主能动这个世界」。
        boolean anyShared = !sharedActions(server).isEmpty();
        return GodAccess.denyMessage(cardOn(server), host, anyShared);
    }

    /**
     * 面板可见权限。试赛房主可在本局旁观期间退出该视角。
     * 自由沙盘按房主、OP、规则卡及共享动作配置决定面板是否可见。
     */
    public static boolean panelAllowed(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return false;
        }
        if (allowed(server, player)) {
            return true;
        }
        if (GameService.isTrial(server)) {
            return trialAllowed(server, player, GodActionKind.VIEW_GOD_OFF);
        }
        return cardOn(server) && !sharedActions(server).isEmpty();
    }

    private static boolean trialAllowed(MinecraftServer server, ServerPlayer player, GodActionKind kind) {
        if (!GameService.trialCommander(player)) return false;
        if (kind == GodActionKind.VIEW_GOD_OFF) {
            return GameService.trialHost(player) && player.isSpectator() && SandboxDimension.isSandbox(player.level());
        }
        return RealmCommandAccess.canIssue(player) && (isCountryAction(kind) || GameService.trialHost(player) && cardOn(server));
    }

    private static boolean isCountryAction(GodActionKind kind) {
        return kind == GodActionKind.SETTLE || kind == GodActionKind.ORDER_EXPAND || kind == GodActionKind.ORDER_ATTACK;
    }

    private static String trialDenial(ServerPlayer player, GodActionKind kind) {
        if (kind == GodActionKind.VIEW_GOD_OFF) {
            return "只有在沙盘内旁观的参战房主可以退出这个视角";
        }
        if (GameService.trialCommander(player) && !RealmCommandAccess.canIssue(player)) {
            return "请在沙盘内退出旁观后再使用这个工具";
        }
        return isCountryAction(kind) ? "只有本局参战者可以给自己的王国下令"
                : "试赛中只有参战的房主在开启上帝工具后才能动这个世界";
    }
}
