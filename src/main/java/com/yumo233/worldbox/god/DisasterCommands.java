package com.yumo233.worldbox.god;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.yumo233.worldbox.WorldBoxMod;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.HitResult;

/**
 * 三灾的指令树（工单 B）：
 *
 * <pre>
 * /worldbox disaster fire   [radius]
 * /worldbox disaster plague [radius]
 * /worldbox disaster quake  [radius] [strength]
 * /worldbox disaster drought [radius]
 * /worldbox disaster flood  [radius]
 * /worldbox disaster swarm  [radius]
 * /worldbox disaster at &lt;x&gt; &lt;z&gt; fire|plague|quake|drought|flood|swarm [radius] [strength]
 * /worldbox disaster status
 * </pre>
 *
 * <p>不写 {@code at <x> <z>} 时落在玩家视线落点（跟捏地形同一个 {@code pick}），
 * 不是玩家（控制台 / 测试）就用命令源自己的坐标。不写半径 / 强度时按
 * {@link DisasterService#defaultRadius}、{@link DisasterService#defaultStrength} 补，
 * 三种灾各有一套自己的默认值 —— 火是「一小撮」、瘟疫是「一整片城」、地震是「一块地」。</p>
 *
 * <p><b>权限</b>：指令层只显式调 {@link DisasterService#start(CommandSourceStack, DisasterKind,
 * int, int, int, int)}，判定在里面的 {@link GodPermissions}（也就是 {@link GodAccess} 那一条口径）；
 * 面板 payload 走同一个 {@code start}，两条路不会各判一套。</p>
 *
 * <p><b>挂载</b>：{@code WorldBoxCommands} 里加一行 {@code .then(gated(DisasterCommands.node()))}。</p>
 */
public final class DisasterCommands {

    private DisasterCommands() {}

    /** {@code /worldbox disaster ...} 整支。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        ArgumentBuilder<CommandSourceStack, ?> zNode = Commands.argument("z", IntegerArgumentType.integer());
        kinds(zNode, true);
        return Commands.literal("disaster")
                .then(Commands.literal("status").executes(DisasterCommands::status))
                .then(Commands.literal("at")
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(zNode)))
                .then(kindsTail(Commands.literal("fire"), DisasterKind.FIRE, false))
                .then(kindsTail(Commands.literal("plague"), DisasterKind.PLAGUE, false))
                .then(kindsTail(Commands.literal("quake"), DisasterKind.QUAKE, false))
                .then(kindsTail(Commands.literal("drought"), DisasterKind.DROUGHT, false))
                .then(kindsTail(Commands.literal("flood"), DisasterKind.FLOOD, false))
                .then(kindsTail(Commands.literal("swarm"), DisasterKind.SWARM, false));
    }

    /** 根下（不带 {@code at}）的三个种类，名字跟 {@link DisasterKind#id()} 对齐。 */
    private static void kinds(ArgumentBuilder<CommandSourceStack, ?> parent, boolean at) {
        for (DisasterKind kind : DisasterKind.values()) {
            parent.then(kindsTail(Commands.literal(kind.id()), kind, at));
        }
    }

    /**
     * 一个种类：{@code <kind>} 直接跑（默认半径），{@code <kind> <radius>} 带半径，
     * 地震再多一层 {@code <kind> <radius> <strength>}。
     */
    private static LiteralArgumentBuilder<CommandSourceStack> kindsTail(
            LiteralArgumentBuilder<CommandSourceStack> literal, DisasterKind kind, boolean at) {
        literal.executes(context -> run(context, kind, at, null, null));
        literal.then(Commands.argument("radius", IntegerArgumentType.integer(1, DisasterService.RADIUS_MAX))
                .executes(context -> run(context, kind, at,
                        IntegerArgumentType.getInteger(context, "radius"), null))
                .then(Commands.argument("strength",
                                IntegerArgumentType.integer(DisasterService.STRENGTH_MIN, DisasterService.STRENGTH_MAX))
                        .executes(context -> run(context, kind, at,
                                IntegerArgumentType.getInteger(context, "radius"),
                                IntegerArgumentType.getInteger(context, "strength")))));
        return literal;
    }

    private static int run(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context,
                           DisasterKind kind, boolean at, Integer radius, Integer strength) {
        CommandSourceStack source = context.getSource();
        int centerX;
        int centerZ;
        if (at) {
            centerX = IntegerArgumentType.getInteger(context, "x");
            centerZ = IntegerArgumentType.getInteger(context, "z");
        } else {
            BlockPos pos = pick(source);
            centerX = pos.getX();
            centerZ = pos.getZ();
        }
        int r = radius == null ? DisasterService.defaultRadius(kind) : radius;
        int s = strength == null ? DisasterService.defaultStrength(kind) : strength;
        DisasterService.Result result = DisasterService.start(source, kind, centerX, centerZ, r, s);
        return reply(source, result.ok(), result.message());
    }

    private static int status(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String text = DisasterService.status(server);
        // 与 far status 同口径：把状态打一行服务端日志，场景脚本才能轮询「火是否烧完」。
        WorldBoxMod.LOGGER.info("[worldbox] disaster status: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** 玩家看视线的落点；不是玩家（控制台 / 测试）就用 source 自己的坐标。 */
    private static BlockPos pick(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            HitResult hit = player.pick(256.0d, 0.0f, false);
            return BlockPos.containing(hit.getLocation());
        }
        return BlockPos.containing(source.getPosition());
    }

    private static int reply(CommandSourceStack source, boolean ok, String message) {
        if (ok) {
            source.sendSuccess(() -> Component.literal(message), false);
            return 1;
        }
        source.sendFailure(Component.literal(message));
        return 0;
    }
}
