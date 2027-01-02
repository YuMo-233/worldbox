package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSession;
import com.yumo233.worldbox.sandbox.SetupSyncService;
import com.yumo233.worldbox.sim.SimHost;

/**
 * {@code /worldbox setup ...} 与 {@code /worldbox save ...}（M6）。
 *
 * <p>工单 §四.2：{@link WorldBoxCommands} 只在主链上加一行
 * {@code .then(SandboxSetupCommands.node())}，{@code sim}/{@code pixel}/{@code build}/{@code ui}
 * 这些段一个字不动。{@code save} 和 {@code setup} 在 {@code /worldbox} 下是平级的两条，
 * 所以那一行写成了 {@code .then(node()).then(saveNode())} —— 仍然只占一行。</p>
 *
 * <p>本类只做三件事：权限（房主判定走 {@link HostGate} 的纯函数）、把参数交给
 * {@link SetupService}、把回执说给玩家听。真正动世界的逻辑全在 {@code SetupService} 里，
 * 这样 GameTest 能绕开指令直接调用服务层。</p>
 */
public final class SandboxSetupCommands {

    private SandboxSetupCommands() {}

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("setup")
                .then(Commands.literal("start").executes(context -> start(context.getSource())))
                .then(Commands.literal("three")
                        .executes(context -> three(context.getSource(), null))
                        .then(Commands.argument("seed", LongArgumentType.longArg())
                                .executes(context -> three(context.getSource(),
                                        LongArgumentType.getLong(context, "seed")))))
                // item 216：外交面板判据用的固定局面（宗主 / 附庸 / 交战 / 4 个联盟），
                // 只给场景脚本与调试用，玩家正常开局走 start / three。
                .then(Commands.literal("diplo")
                        .executes(context -> diplo(context.getSource(), null))
                        .then(Commands.argument("seed", LongArgumentType.longArg())
                                .executes(context -> diplo(context.getSource(),
                                        LongArgumentType.getLong(context, "seed")))))
                .then(Commands.literal("go").executes(context -> go(context.getSource())))
                .then(Commands.literal("reset").executes(context -> reset(context.getSource())))
                .then(Commands.literal("status").executes(context -> status(context.getSource())));
    }

    /**
     * {@code /worldbox save info|now}。
     *
     * <p>单独一个方法是因为它和 {@code setup} 平级，但语义上是「存档」而不是「开局」；
     * 工单 §四.2 要求两条都在本类里，主链仍然只加一行。</p>
     */
    public static LiteralArgumentBuilder<CommandSourceStack> saveNode() {
        return Commands.literal("save")
                .then(Commands.literal("info").executes(context -> saveInfo(context.getSource())))
                .then(Commands.literal("now").executes(context -> saveNow(context.getSource())));
    }

    // ---------------------------------------------------------------- setup

    private static int start(CommandSourceStack source) {
        if (!requireDevelopmentOpening(source)) {
            return 0;
        }
        SetupService.Outcome outcome = SetupService.start(source.getServer());
        reply(source, outcome);
        if (outcome.ok()) {
            SetupSyncService.pushGrid(source.getServer());
        }
        return outcome.ok() ? 1 : 0;
    }

    private static int three(CommandSourceStack source, Long seed) {
        if (!requireDevelopmentOpening(source)) {
            return 0;
        }
        SetupService.Outcome outcome = SetupService.three(source.getServer(), seed);
        reply(source, outcome);
        // 三国开局是「已摆好、等 go」，不产生选点网格：推一份 off 把可能残留的高亮撤掉
        SetupSyncService.pushGrid(source.getServer());
        return outcome.ok() ? 1 : 0;
    }

    /** item 216：外交场景开局，玩家会被绑定到宗主「甲」。 */
    private static int diplo(CommandSourceStack source, Long seed) {
        if (!requireDevelopmentOpening(source)) {
            return 0;
        }
        SetupService.Outcome outcome = SetupService.diplo(source.getServer(), source.getPlayer(), seed);
        reply(source, outcome);
        if (outcome.ok()) {
            SetupSyncService.pushGrid(source.getServer());
        }
        return outcome.ok() ? 1 : 0;
    }

    private static int go(CommandSourceStack source) {
        if (!hostAllows(source) || !requireDevelopmentOpening(source)) {
            return 0;
        }
        SetupService.Outcome outcome = SetupService.go(source.getServer());
        reply(source, outcome);
        if (outcome.ok()) {
            SetupSyncService.pushGrid(source.getServer());
        }
        return outcome.ok() ? 1 : 0;
    }

    private static int reset(CommandSourceStack source) {
        if (!hostAllows(source) || !requireDevelopmentOpening(source)) {
            return 0;
        }
        SetupService.Outcome outcome = SetupService.reset(source.getServer());
        reply(source, outcome);
        if (outcome.ok()) {
            SetupSyncService.pushGrid(source.getServer());
        }
        return outcome.ok() ? 1 : 0;
    }

    private static int status(CommandSourceStack source) {
        String line = SetupService.status(source.getServer());
        // 回执同时也打在服务端日志里：真存档那条门禁（M6-8）要拿两次输出的原文比对，
        // 而聊天框里的字只能截图看，日志能直接 grep。
        WorldBoxMod.LOGGER.info("[worldbox] setup status：{}", line);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    // ---------------------------------------------------------------- save

    private static int saveInfo(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        com.yumo233.worldbox.sim.SimStateRecord state = SimHost.savedState(server);
        if (state == null) {
            String text = "还没有模拟存档（跑过一天或 /worldbox save now 就有了）";
            WorldBoxMod.LOGGER.info("[worldbox] save info：{}", text);
            source.sendSuccess(() -> Component.literal(text), false);
            return 0;
        }
        WorldBoxMod.LOGGER.info("[worldbox] save info：{}", state.summary());
        source.sendSuccess(() -> Component.literal(state.summary()), false);
        return 1;
    }

    private static int saveNow(CommandSourceStack source) {
        int cities = SimHost.saveNow(source.getServer());
        if (cities < 0) {
            source.sendSuccess(() -> Component.literal("模拟核心没起来，存档没写成（服务端还没准备好，稍后重试）"), false);
            return 0;
        }
        WorldBoxMod.LOGGER.info("[worldbox] save now：{} 座城", cities);
        source.sendSuccess(() -> Component.literal("模拟状态已落盘（" + cities + " 座城）"), false);
        return 1;
    }

    // ---------------------------------------------------------------- 权限

    private static boolean requireDevelopmentOpening(CommandSourceStack source) {
        if (!HostCheck.requireLegacyControl(source)) return false;
        if (GameService.developmentOpening(source.getServer())) return true;
        source.sendFailure(Component.literal(GameService.SELECT_PRESET));
        return false;
    }

    /** 房主才能做的操作（{@code setup go} / {@code setup reset}），规则见 {@link HostGate}/{@link HostCheck}。 */
    private static boolean hostAllows(CommandSourceStack source) {
        return HostCheck.requireHost(source);
    }

    private static void reply(CommandSourceStack source, SetupService.Outcome outcome) {
        WorldBoxMod.LOGGER.info("[worldbox] setup 回执（{}）：{}", outcome.ok() ? "成功" : "失败", outcome.message());
        if (outcome.ok()) {
            source.sendSuccess(() -> Component.literal(outcome.message()), false);
        } else {
            source.sendFailure(Component.literal(outcome.message()));
        }
    }
}
