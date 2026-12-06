package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;

import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /worldbox game ...}：对局阶段、状态、规则。
 *
 * <p>跟 {@code setup}、{@code save} 平级挂在 {@code /worldbox} 根下。权限分工：</p>
 * <ul>
 *   <li>{@code start} / {@code end} / {@code next} / {@code rule}：房主或带 god 标签；</li>
 *   <li>裸 {@code game} / {@code status} / {@code rules}：人人可看。</li>
 * </ul>
 *
 * <p>权限判定放在 executor 里而不是节点 {@code requires} 里：Brigadier 的节点门槛会把命令
 * 在解析层直接挡掉，玩家只会看到「未知命令」，拿不到本模组统一的拒绝文案（G82 要的正是文案）。</p>
 */
public final class GameCommands {

    private GameCommands() {
    }

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("game")
                .executes(context -> brief(context.getSource()))
                .then(Commands.literal("start").executes(context -> start(context.getSource())))
                .then(Commands.literal("end").executes(context -> end(context.getSource())))
                .then(Commands.literal("next").executes(context -> next(context.getSource())))
                .then(Commands.literal("place")
                        // 不给坐标就用玩家脚下这一格；给坐标主要给 GameTest 和调试用。
                        .executes(context -> placeHere(context.getSource()))
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                        .executes(context -> place(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "x"),
                                                IntegerArgumentType.getInteger(context, "z"))))))
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("rules").executes(context -> rules(context.getSource())))
                .then(Commands.literal("rule")
                        .then(Commands.argument("field", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (GameRules.Field field : GameRules.Field.values()) {
                                        builder.suggest(field.key);
                                    }
                                    return builder.buildFuture();
                                })
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .executes(context -> rule(context.getSource(),
                                                StringArgumentType.getString(context, "field"),
                                                StringArgumentType.getString(context, "value"))))));
    }

    // ---------------------------------------------------------------- 阶段

    private static int start(CommandSourceStack source) {
        if (!HostCheck.requireHostOrGod(source)) {
            return 0;
        }
        return reply(source, GameService.start(source.getServer()));
    }

    private static int end(CommandSourceStack source) {
        if (!HostCheck.requireHostOrGod(source)) {
            return 0;
        }
        return reply(source, GameService.end(source.getServer()));
    }

    private static int next(CommandSourceStack source) {
        if (!HostCheck.requireHostOrGod(source)) {
            return 0;
        }
        return reply(source, GameService.next(source.getServer()));
    }

    // ---------------------------------------------------------------- 选点

    private static int placeHere(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return reply(source, GameService.Outcome.fail("这条指令要玩家来执行"));
        }
        return place(source, player.blockPosition().getX(), player.blockPosition().getZ());
    }

    private static int place(CommandSourceStack source, int x, int z) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return reply(source, GameService.Outcome.fail("这条指令要玩家来执行"));
        }
        return reply(source, GameService.placePlayer(player, x, z));
    }

    // ---------------------------------------------------------------- 只读

    private static int brief(CommandSourceStack source) {
        String text = GameService.brief(source.getServer());
        WorldBoxMod.LOGGER.info("[worldbox] game：{}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int status(CommandSourceStack source) {
        String text = GameService.status(source.getServer());
        WorldBoxMod.LOGGER.info("[worldbox] game status：{}", text.replace('\n', ' '));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int rules(CommandSourceStack source) {
        String text = GameService.rulesText(source.getServer());
        WorldBoxMod.LOGGER.info("[worldbox] game rules：{}", text.replace('\n', ' '));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- 规则

    private static int rule(CommandSourceStack source, String field, String value) {
        if (!HostCheck.requireHostOrGod(source)) {
            return 0;
        }
        return reply(source, GameService.setRule(source.getServer(), field, value));
    }

    private static int reply(CommandSourceStack source, GameService.Outcome outcome) {
        WorldBoxMod.LOGGER.info("[worldbox] game 回执（{}）：{}",
                outcome.ok() ? "成功" : "失败", outcome.message().replace('\n', ' '));
        if (outcome.ok()) {
            source.sendSuccess(() -> Component.literal(outcome.message()), false);
        } else {
            source.sendFailure(Component.literal(outcome.message()));
        }
        return outcome.ok() ? 1 : 0;
    }
}