package com.yumo233.worldbox.god;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.yumo233.worldbox.game.GameService;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.HitResult;

import java.util.function.Function;
import java.util.Locale;

/**
 * 上帝工具（M5）的指令树：
 *
 * <pre>
 * /worldbox sculpt raise|lower|flatten &lt;radius&gt; &lt;amount&gt;
 * /worldbox sculpt at &lt;x&gt; &lt;z&gt; raise|lower|flatten &lt;radius&gt; &lt;amount&gt;
 * /worldbox sculpt undo
 * /worldbox settle &lt;name&gt;
 * /worldbox settle for &lt;polityId&gt; &lt;name&gt;
 * /worldbox order expand &lt;cityId&gt;
 * /worldbox order attack &lt;cityId&gt; &lt;targetCityId&gt;
 * /worldbox god status
 * /worldbox god brush &lt;radius&gt; &lt;amount&gt;
 * </pre>
 *
 * <p>指令层只做解析和回话，真正的判定/执行在 {@link SculptService}、{@link SettleService}、
 * {@link OrderService}；权限用 {@link GodPermissions#allowed(CommandSourceStack)} 显式再过一遍。</p>
 *
 * <p><b>挂载方式</b>：{@code WorldBoxCommands} 的链上只加一行
 * {@code .then(SandboxGodCommands.node())}（另外三个分类各占一个根子节点，同样是那一行里挂的），
 * 不改 pixel/sim/build/ui 四段。</p>
 */
public final class SandboxGodCommands {

    /*
     * 半径 / 升降量的上下界只有一份，正本在 {@link GodBrush}（面板档位与网络收口读同一份）：
     * 指令这里只把它当参数界用，别再各抄一遍数字。
     */
    /** 视线落点最远看多少格。 */
    private static final double REACH = 256.0d;

    private SandboxGodCommands() {}

    /** 捏地形那一支（{@code /worldbox sculpt ...}）。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Tree.build(
                SandboxGodCommands::undo,
                mode -> context -> sculpt(context, false, mode),
                mode -> context -> sculpt(context, true, mode));
    }

    /** 放移民建城（{@code /worldbox settle ...}）。 */
    public static LiteralArgumentBuilder<CommandSourceStack> settleNode() {
        return Commands.literal("settle")
                // 「for」先挂：Brigadier 按子节点插入顺序尝试，否则会被后面的 greedy name 抢走。
                .then(Commands.literal("for")
                        .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> settle(context,
                                                IntegerArgumentType.getInteger(context, "polityId"),
                                                StringArgumentType.getString(context, "name"))))))
                .then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(context -> settle(context, null,
                                StringArgumentType.getString(context, "name"))));
    }

    /** 对城下令（{@code /worldbox order ...}）。 */
    public static LiteralArgumentBuilder<CommandSourceStack> orderNode() {
        return Commands.literal("order")
                .then(Commands.literal("expand")
                        .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                .executes(SandboxGodCommands::expand)))
                .then(Commands.literal("attack")
                        .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                .then(Commands.argument("targetCityId", IntegerArgumentType.integer(1))
                                        .executes(context -> attack(context)))));
    }

    /** 一行状态（{@code /worldbox god status}，和已有的 god on/off 合并）。 */
    public static LiteralArgumentBuilder<CommandSourceStack> statusNode() {
        return Commands.literal("god")
                .then(Commands.literal("status").executes(SandboxGodCommands::status))
                // Item 313：自定义笔刷档。面板给的是几档常用值，想要别的数就敲这一条 ——
                // 它改的是服务端那份自定义档，面板的「自定义」按钮下一次点下去就用上。
                .then(Commands.literal("brush")
                        .then(Commands.argument("radius", IntegerArgumentType.integer())
                                .then(Commands.argument("amount", IntegerArgumentType.integer())
                                        .executes(SandboxGodCommands::brush))));
    }

    // ---------------------------------------------------------------- 实现

    /**
     * 纯 Brigadier 的捏地形命令树：整段不引用任何 {@code net.minecraft} 类型，单测可以直接构建并解析。
     *
     * <p>{@link #node()} 只负责把三个真正的执行器传进来；单测用假执行器就能验证
     * 「raise / lower / flatten 在 {@code sculpt} 与 {@code sculpt at <x> <z>} 两级都并列」这一结构。</p>
     */
    static final class Tree {

        private Tree() {}

        /**
         * @param undo  {@code sculpt undo} 的执行器
         * @param plain {@code sculpt <mode> <radius> <amount>} 的执行器
         * @param at    {@code sculpt at <x> <z> <mode> <radius> <amount>} 的执行器
         */
        static <S> LiteralArgumentBuilder<S> build(Command<S> undo,
                                                   Function<SculptPlan.Mode, Command<S>> plain,
                                                   Function<SculptPlan.Mode, Command<S>> at) {
            // 「at <x> <z>」下的三个模式挂在 z 参数节点上，与根下的三个模式是并列关系。
            ArgumentBuilder<S, ?> zNode =
                    RequiredArgumentBuilder.<S, Integer>argument("z", IntegerArgumentType.integer());
            modeBranches(zNode, at);

            LiteralArgumentBuilder<S> sculpt = LiteralArgumentBuilder.<S>literal("sculpt")
                    .then(LiteralArgumentBuilder.<S>literal("undo").executes(undo))
                    .then(LiteralArgumentBuilder.<S>literal("at")
                            .then(RequiredArgumentBuilder.<S, Integer>argument("x", IntegerArgumentType.integer())
                                    .then(zNode)));
            modeBranches(sculpt, plain);
            return sculpt;
        }

        /**
         * 把三个模式作为<b>并列兄弟</b>挂到 {@code parent} 下。
         *
         * <p>别再把返回值当 root 往上挂：Brigadier 的 {@code then} 是加到 receiver 的子节点，
         * 旧写法会把 lower / flatten 挂成 raise 的子命令，导致 {@code sculpt lower ...} 解析不到。</p>
         */
        private static <S> void modeBranches(ArgumentBuilder<S, ?> parent,
                                             Function<SculptPlan.Mode, Command<S>> exec) {
            for (SculptPlan.Mode mode : SculptPlan.Mode.values()) {
                parent.then(modeBranch(mode, exec.apply(mode)));
            }
        }

        private static <S> LiteralArgumentBuilder<S> modeBranch(SculptPlan.Mode mode, Command<S> exec) {
            return LiteralArgumentBuilder.<S>literal(mode.id())
                    .then(RequiredArgumentBuilder.<S, Integer>argument("radius",
                                    IntegerArgumentType.integer(GodBrush.RADIUS_MIN, GodBrush.RADIUS_MAX))
                            .then(RequiredArgumentBuilder.<S, Integer>argument("amount",
                                            IntegerArgumentType.integer(GodBrush.AMOUNT_MIN, GodBrush.AMOUNT_MAX))
                                    .executes(exec)));
        }
    }

    private static int sculpt(CommandContext<CommandSourceStack> context, boolean at, SculptPlan.Mode mode) {
        CommandSourceStack source = context.getSource();
        int radius = IntegerArgumentType.getInteger(context, "radius");
        int amount = IntegerArgumentType.getInteger(context, "amount");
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
        SculptService.Submission submission = SculptService.submit(source, centerX, centerZ, radius, mode, amount);
        return reply(source, submission.ok(), submission.message());
    }

    private static int undo(CommandContext<CommandSourceStack> context) {
        SculptService.Submission submission = SculptService.undo(context.getSource());
        return reply(context.getSource(), submission.ok(), submission.message());
    }

    private static int settle(CommandContext<CommandSourceStack> context, Integer polityId, String name) {
        CommandSourceStack source = context.getSource();
        BlockPos pos = pick(source);
        SettleService.Outcome outcome = SettleService.settle(source, pos.getX(), pos.getZ(), name, polityId);
        return reply(source, outcome.ok(), outcome.message());
    }

    private static int expand(CommandContext<CommandSourceStack> context) {
        int cityId = IntegerArgumentType.getInteger(context, "cityId");
        OrderService.Outcome outcome = OrderService.expand(context.getSource(), cityId);
        return reply(context.getSource(), outcome.ok(), outcome.message());
    }

    private static int attack(CommandContext<CommandSourceStack> context) {        int cityId = IntegerArgumentType.getInteger(context, "cityId");
        int targetCityId = IntegerArgumentType.getInteger(context, "targetCityId");
        OrderService.Outcome outcome = OrderService.attack(context.getSource(), cityId, targetCityId);
        return reply(context.getSource(), outcome.ok(), outcome.message());
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        boolean godAllowed = GodPermissions.allowed(source);
        if (!godAllowed && source.getPlayer() != null) {
            godAllowed = GodPermissions.panelAllowed(server, source.getPlayer());
        }
        String text = GodTools.status(godAllowed, SculptService.undoDepth(server),
                SculptService.lastPlan(server), SculptService.resendSeq(server));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * 改面板「自定义」那一档笔刷：{@code /worldbox god brush <radius> <amount>}。
     *
     * <p>参数故意<b>不加范围限制</b>：范围限制只挡得住会打指令的人，挡不住改网络包的；
     * 真正收口在 {@link GodBrush#setCustom(int, int)}（构造即夹）。回话里报的是<b>夹完之后</b>
     * 的那一对，所以敲 {@code 99999 99999} 会看到 {@code 256 / 32}，而不是「参数无效」。</p>
     */
    private static int brush(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        boolean canBrush = GodPermissions.allowed(source)
                || (!GameService.isTrial(source.getServer()) && source.getPlayer() != null
                        && GodPermissions.panelAllowed(source.getServer(), source.getPlayer()));
        if (!canBrush) {
            return reply(source, false, GodPermissions.denyMessage(source));
        }
        GodBrush brush = GodBrush.setCustom(IntegerArgumentType.getInteger(context, "radius"),
                IntegerArgumentType.getInteger(context, "amount"));
        return reply(source, true, String.format(Locale.ROOT,
                "自定义笔刷：半径 %d（1..%d）· 强度 %d（1..%d），面板「自定义」档已跟上",
                brush.radius(), GodBrush.RADIUS_MAX, brush.amount(), GodBrush.AMOUNT_MAX));
    }

    /** 玩家看视线的落点；不是玩家（控制台 / 测试）就用 source 自己的坐标。 */
    private static BlockPos pick(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            HitResult hit = player.pick(REACH, 0.0f, false);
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
