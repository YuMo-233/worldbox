package com.yumo233.worldbox.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSyncService;

/**
 * {@code /worldbox ui ...}：M4 界面开关、选中、状态（工单里唯一允许往
 * {@link WorldBoxCommands} 主链上加的一行 {@code .then(SandboxUiCommands.node())}）。
 *
 * <p>开关和选中都存在服务端（{@link SimSyncService.Settings}），改完立刻给沙盘里的玩家推一份
 * 快照，客户端下一帧就会跟着变 —— 所以这里不需要碰任何客户端类，专职服务器加载也没问题。</p>
 */
public final class SandboxUiCommands {

    private static final String[] FLAGS = {"hud", "labels", "territory", "armies", "panel"};

    private static final SuggestionProvider<CommandSourceStack> SELECT_SUGGESTIONS =
            (context, builder) -> {
                SimSnapshot snapshot = SimSyncService.buildSnapshot(context.getSource().getServer());
                List<String> options = new ArrayList<>();
                options.add("none");
                if (snapshot != null) {
                    for (SimSnapshot.CityInfo city : snapshot.cities()) {
                        options.add("city:" + city.id());
                    }
                    for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
                        options.add("army:" + army.id());
                    }
                }
                return SharedSuggestionProvider.suggest(options, builder);
            };

    private SandboxUiCommands() {}

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        LiteralArgumentBuilder<CommandSourceStack> ui = Commands.literal("ui");
        for (String flag : FLAGS) {
            LiteralArgumentBuilder<CommandSourceStack> flagNode = Commands.literal(flag)
                    .then(Commands.literal("on").executes(context -> toggle(context, flag, true)))
                    .then(Commands.literal("off").executes(context -> toggle(context, flag, false)));
            if (flag.equals("territory")) {
                // /worldbox ui territory mode fill|outline|off（最远视图自动转 outline）
                flagNode.then(Commands.literal("mode")
                        .then(Commands.literal("fill").executes(context -> territoryMode(context, "fill")))
                        .then(Commands.literal("outline").executes(context -> territoryMode(context, "outline")))
                        .then(Commands.literal("off").executes(context -> territoryMode(context, "off"))));
                // /worldbox ui territory beam on|off（城市竖直光束，远景用；正俯视自动不画）
                flagNode.then(Commands.literal("beam")
                        .then(Commands.literal("on").executes(context -> beam(context, true)))
                        .then(Commands.literal("off").executes(context -> beam(context, false))));
            }
            ui.then(flagNode);
        }
        ui.then(Commands.literal("select")
                .then(Commands.literal("none").executes(context -> select(context.getSource(), SimSnapshot.SELECT_NONE, 0)))
                .then(Commands.argument("target", StringArgumentType.string())
                        .suggests(SELECT_SUGGESTIONS)
                        .executes(context -> selectTarget(context, StringArgumentType.getString(context, "target")))));
        ui.then(Commands.literal("status").executes(context -> status(context.getSource())));
        return ui;
    }

    /** {@code /worldbox ui territory mode fill|outline|off}。 */
    private static int territoryMode(CommandContext<CommandSourceStack> context, String mode) {
        CommandSourceStack source = context.getSource();
        SimSyncService.Settings settings = SimSyncService.settings(source.getServer(), source.getPlayer());
        settings.setTerritoryMode(mode);
        SimSyncService.pushNow(source.getServer());
        String text = "疆域画法：" + settings.territoryModeText();
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] ui territory mode {}", settings.territoryModeText());
        return 1;
    }

    /** {@code /worldbox ui territory beam on|off}。 */
    private static int beam(CommandContext<CommandSourceStack> context, boolean on) {
        CommandSourceStack source = context.getSource();
        SimSyncService.Settings settings = SimSyncService.settings(source.getServer(), source.getPlayer());
        settings.setTerritoryBeam(on);
        SimSyncService.pushNow(source.getServer());
        String text = "城市光束：" + settings.beamText();
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] ui territory beam {}", settings.beamText());
        return 1;
    }

    private static int toggle(CommandContext<CommandSourceStack> context, String flag, boolean on) {
        CommandSourceStack source = context.getSource();
        SimSyncService.Settings settings = SimSyncService.settings(source.getServer(), source.getPlayer());
        settings.setFlag(flag, on);
        SimSyncService.pushNow(source.getServer());
        String text = String.format(Locale.ROOT, "界面 %s：%s", flag, on ? "开" : "关");
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] ui {} {}", flag, on ? "on" : "off");
        return 1;
    }

    /** {@code ui select <city:N|army:N|none|裸数字=城 id>}。 */
    private static int selectTarget(CommandContext<CommandSourceStack> context, String raw) {
        int kind;
        int id;
        String text = raw.trim().toLowerCase(Locale.ROOT);
        if (text.equals("none") || text.equals("0")) {
            kind = SimSnapshot.SELECT_NONE;
            id = 0;
        } else if (text.startsWith("city:")) {
            kind = SimSnapshot.SELECT_CITY;
            id = parseInt(text.substring(5));
        } else if (text.startsWith("army:")) {
            kind = SimSnapshot.SELECT_ARMY;
            id = parseInt(text.substring(5));
        } else if (text.startsWith("#")) {
            kind = SimSnapshot.SELECT_CITY;
            id = parseInt(text.substring(1));
        } else {
            kind = SimSnapshot.SELECT_CITY;
            id = parseInt(text);
        }
        if (id < 0) {
            context.getSource().sendFailure(Component.literal("看不懂的选中目标：" + raw + "（要 city:N / army:N / none）"));
            return 0;
        }
        return select(context.getSource(), kind, id);
    }

    private static int parseInt(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int select(CommandSourceStack source, int kind, int id) {
        MinecraftServer server = source.getServer();
        SimSnapshot snapshot = SimSyncService.buildSnapshot(server);
        if (snapshot == null) {
            source.sendFailure(Component.literal("还没有沙盘（先 /worldbox enter）"));
            return 0;
        }
        if (kind == SimSnapshot.SELECT_CITY && snapshot.city(id) == null) {
            source.sendFailure(Component.literal("没有这座城：#" + id));
            return 0;
        }
        if (kind == SimSnapshot.SELECT_ARMY && snapshot.army(id) == null) {
            source.sendFailure(Component.literal("没有这支军队：#" + id));
            return 0;
        }
        SimSyncService.select(server, source.getPlayer(), kind, id);
        String text = "选中：" + SimSyncService.settings(server, source.getPlayer()).selectedText();
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] ui select {}", SimSyncService.settings(server, source.getPlayer()).selectedText());
        return 1;
    }

    private static int status(CommandSourceStack source) {
        SimSnapshot snapshot = SimSyncService.buildSnapshot(source.getServer(), source.getPlayer());
        if (snapshot == null) {
            source.sendFailure(Component.literal("还没有沙盘（先 /worldbox enter）"));
            return 0;
        }
        SimSyncService.Settings settings = SimSyncService.settings(source.getServer(), source.getPlayer());
        String text = String.format(Locale.ROOT,
                "day=%d speed=%d cities=%d armies=%d selected=%s hud=%s labels=%s territory=%s beam=%s armiesOn=%s panel=%s log=%s events=%d",
                snapshot.day(), snapshot.speed(), snapshot.cities().size(), snapshot.armies().size(),
                settings.selectedText(),
                onOff(settings.hud), onOff(settings.labels), settings.territoryModeText(),
                settings.beamText(), onOff(settings.armiesOn), onOff(settings.panel), onOff(settings.log),
                snapshot.events().size());
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] ui status {}", text);
        return 1;
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }
}
