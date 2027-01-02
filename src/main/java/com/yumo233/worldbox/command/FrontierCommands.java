package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SandboxSim.FrontierSite;
import com.yumo233.worldbox.sim.internal.SandboxSim.FrontierWait;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** 试赛开拓队遇阻后的私聊提示与处置。 */
public final class FrontierCommands {
    private static final String COMMAND = "/worldbox frontier";

    private FrontierCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("frontier")
                .executes(context -> show(context.getSource()))
                .then(Commands.literal("redirect")
                        .then(Commands.argument("round", IntegerArgumentType.integer(1))
                                .then(Commands.argument("armyId", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(context -> act(context, false)))))))
                .then(Commands.literal("recall")
                        .then(Commands.argument("round", IntegerArgumentType.integer(1))
                                .then(Commands.argument("armyId", IntegerArgumentType.integer(1))
                                        .executes(context -> act(context, true)))));
    }

    public static void prompt(ServerPlayer player, FrontierWait wait) {
        if (!GameService.trialCommander(player) || wait == null || wait.millis() <= 0) {
            return;
        }
        var server = player.getServer();
        SandboxSim sim = SimHost.peek(server);
        if (sim != null && wait.polityId() == polityOf(sim, player)) {
            player.sendSystemMessage(promptMessage(GameService.round(server), wait));
        }
    }

    static Component promptMessage(int round, FrontierWait wait) {
        long seconds = Math.ceilDiv(wait.millis(), 1000L);
        MutableComponent message = Component.literal("原定地点已被抢先占用。开拓队 #" + wait.armyId()
                + " 正在等候指令，剩余 " + seconds + " 秒，超时将返回母城。");
        String expedition = round + " " + wait.armyId();
        String redirect = COMMAND + " redirect " + expedition + " ";
        if (!wait.sites().isEmpty()) {
            message.append("\n改往备选地点 ");
            for (FrontierSite site : wait.sites()) {
                message.append(link("[" + site.x() + ", " + site.z() + "]", ClickEvent.Action.RUN_COMMAND,
                        redirect + site.x() + " " + site.z())).append(" ");
            }
        }
        return message.append("\n")
                .append(link("[自己输入 X Z 坐标]", ClickEvent.Action.SUGGEST_COMMAND, redirect))
                .append(" ")
                .append(link("[撤回开拓队]", ClickEvent.Action.RUN_COMMAND, COMMAND + " recall " + expedition));
    }

    private static Component link(String label, ClickEvent.Action action, String command) {
        return Component.literal(label).withStyle(style -> style.withUnderlined(true)
                .withClickEvent(new ClickEvent(action, command)));
    }

    private static int show(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (!GameService.trialCommander(player)) {
            return failure(source, "只有试赛本局的指挥官可以处理开拓队。");
        }
        SandboxSim sim = SimHost.peek(source.getServer());
        if (sim == null) {
            return failure(source, "沙盘还没准备好，稍后再试。");
        }
        FrontierWait wait = sim.frontierWait(polityOf(sim, player));
        if (wait == null) {
            return failure(source, "本国目前没有等候指令的开拓队。");
        }
        prompt(player, wait);
        return 1;
    }

    private static int act(CommandContext<CommandSourceStack> context, boolean recall) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (!GameService.trialCommander(player)) {
            return failure(source, "只有试赛本局的指挥官可以处理开拓队。");
        }
        SandboxSim sim = SimHost.peek(source.getServer());
        if (sim == null) {
            return failure(source, "沙盘还没准备好，稍后再试。");
        }
        if (!RealmCommandAccess.canIssue(player)) {
            return failure(source, "请在沙盘内退出旁观后再指挥开拓队。");
        }
        int round = IntegerArgumentType.getInteger(context, "round");
        int armyId = IntegerArgumentType.getInteger(context, "armyId");
        int polityId = polityOf(sim, player);
        if (!matchesExpedition(GameService.round(source.getServer()), round, polityId, sim.army(armyId))) {
            return failure(source, "这条开拓提示已失效。可用 " + COMMAND + " 查看当前提示。");
        }
        String error = recall ? sim.recallColony(polityId, armyId)
                : sim.redirectColony(polityId, armyId, IntegerArgumentType.getInteger(context, "x"),
                        IntegerArgumentType.getInteger(context, "z"));
        if (!error.isEmpty()) {
            return failure(source, error);
        }
        source.sendSuccess(() -> Component.literal(recall ? "已下令撤回开拓队。" : "已下令开拓队改道。"), false);
        return 1;
    }

    static boolean matchesExpedition(int currentRound, int round, int polityId, Army army) {
        return currentRound == round && army != null && army.settling && army.polityId == polityId;
    }

    private static int polityOf(SandboxSim sim, ServerPlayer player) {
        return sim.playerPolityId(player.getUUID().toString());
    }

    private static int failure(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }
}
