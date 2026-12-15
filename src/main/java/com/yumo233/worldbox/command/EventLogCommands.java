package com.yumo233.worldbox.command;

import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.LogClearPayload;
import com.yumo233.worldbox.sim.EventLog;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.sim.SimView;

/**
 * {@code /worldbox log ...}（item 97）：事件日志面板开关、在聊天栏看最近几条、清客户端列表。
 *
 * <ul>
 *   <li>{@code on|off} —— 面板显示开关（存在服务端 {@link SimSyncService.Settings}，改完立刻推快照）；</li>
 *   <li>{@code latest [n]} —— 打印服务端日志的最近 n 条（默认 10），服务端权威；</li>
 *   <li>{@code clear} —— 只清客户端那份列表，服务端的日志一条不动。</li>
 * </ul>
 */
public final class EventLogCommands {

    /** {@code latest} 不带参数时打几条。 */
    public static final int LATEST_DEFAULT = 10;

    private EventLogCommands() {}

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("log")
                .then(Commands.literal("on").executes(context -> toggle(context.getSource(), true)))
                .then(Commands.literal("off").executes(context -> toggle(context.getSource(), false)))
                .then(Commands.literal("latest")
                        .executes(context -> latest(context.getSource(), LATEST_DEFAULT))
                        .then(Commands.argument("n", IntegerArgumentType.integer(1, EventLog.MAX_EVENTS))
                                .executes(context -> latest(context.getSource(),
                                        IntegerArgumentType.getInteger(context, "n")))))
                .then(Commands.literal("clear").executes(context -> clear(context.getSource())));
    }

    private static int toggle(CommandSourceStack source, boolean on) {
        MinecraftServer server = source.getServer();
        SimSyncService.Settings settings = SimSyncService.settings(server, source.getPlayer());
        settings.setFlag("log", on);
        SimSyncService.pushNow(server);
        String text = "事件日志面板：" + (on ? "开" : "关");
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] log panel {}", on ? "on" : "off");
        return 1;
    }

    /** 服务端权威的最近 n 条，一条一行发到聊天栏。 */
    private static int latest(CommandSourceStack source, int n) {
        SimView view = SimHost.view(source.getServer());
        if (view == null) {
            source.sendFailure(Component.literal("还没有沙盘（先 /worldbox enter）"));
            return 0;
        }
        List<SimEvent> events = view.recentEvents(n);
        if (events.isEmpty()) {
            source.sendSuccess(() -> Component.literal("事件日志还是空的（第 " + view.day() + " 天）"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "最近 %d 条事件（共 %d 条）：", events.size(), view.eventCount())), false);
        for (SimEvent event : events) {
            source.sendSuccess(() -> line(event), false);
        }
        return events.size();
    }

    /** 一条事件的聊天栏样子：{@code [第 12 天] <本地化文案>}。 */
    private static Component line(SimEvent event) {
        return Component.literal("[" + event.day() + "天] ")
                .append(Component.translatable(event.messageKey(), event.params()));
    }

    /** 只清客户端列表：发个无数据的包，服务端日志一条不动。 */
    private static int clear(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("客户端的日志列表要玩家自己清（控制台没有客户端）"));
            return 0;
        }
        PacketDistributor.sendToPlayer(player, new LogClearPayload());
        source.sendSuccess(() -> Component.literal("已清空事件日志面板（服务端日志不动）"), false);
        return 1;
    }
}
