package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.host.HostCheck;

import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /worldbox game ...}：对局阶段、状态、规则。
 *
 * <p>跟 {@code setup}、{@code save} 平级挂在 {@code /worldbox} 根下。权限分工：</p>
 * <ul>
 *   <li>{@code start} / {@code next}：提示正式玩家进入地图选择，开发环境保留旧开局；</li>
 *   <li>{@code end} / {@code rule}：试赛由房主管理，自由模式沿用房主或 god 标签权限；</li>
 *   <li>{@code place} / {@code withdraw}：每位玩家动自己的落点，不要房主权限；</li>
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
                .then(Commands.literal("withdraw").executes(context -> withdraw(context.getSource())))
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
        if (!HostCheck.requireHostOrGod(source) || !HostCheck.requireLegacyControl(source)) {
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

    /**
     * {@code /worldbox game next}：要重开一局，先把当前这局结束掉。
     *
     * <p>阶段门槛本来在 {@link GameService#next} 里，但它给的是「只有已结束的对局才能开下一局」
     * 这种只说不行、不说怎么办的话，玩家想重开只能绕去设置界面点「清空重来」——那会把存档
     * 一起清掉。所以 RUNNING 这一档在这里单独拦：回一句能照做的提示（语言键
     * {@code worldbox.game.next.running}，中英各一份），说明先 {@code game end} 再 {@code game next}。</p>
     *
     * <p>只给提示，不替玩家重开：阶段、沙盘、天数一律不动，重开那一步仍要玩家自己敲。
     * 别的阶段（IDLE / PLACING / ENDED）照旧交给 {@link GameService#next}，文案不变。</p>
     */
    private static int next(CommandSourceStack source) {
        if (!HostCheck.requireHostOrGod(source) || !HostCheck.requireLegacyControl(source)) {
            return 0;
        }
        if (!GameService.developmentOpening(source.getServer())) {
            return reply(source, GameService.Outcome.fail(GameService.SELECT_PRESET));
        }
        if (GameService.phase(source.getServer()) == GamePhase.RUNNING) {
            WorldBoxMod.LOGGER.info("[worldbox] game next 在 RUNNING 被挡：已回「先 game end 再重开」提示");
            source.sendFailure(Component.translatable("worldbox.game.next.running"));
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

    /** {@code /worldbox game withdraw}：撤回自己的落点（Item 325），只动自己的。 */
    private static int withdraw(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return reply(source, GameService.Outcome.fail("这条指令要玩家来执行"));
        }
        return reply(source, GameService.withdrawPlayer(player));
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
