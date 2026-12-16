package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

/**
 * {@code /worldbox debug ...} 这一支：<b>只给拍对照图和排查用的画法开关</b>，不碰沙盘任何数据。
 *
 * <pre>
 * /worldbox debug pixel on|off
 * /worldbox debug pixel debug &lt;0..4&gt;
 * /worldbox debug pixel shade &lt;min&gt; &lt;max&gt;
 * /worldbox debug sprite on|off|info
 * /worldbox debug sprite debug &lt;0..3&gt;
 * /worldbox debug sprite lift &lt;blocks&gt;
 * /worldbox debug sprite minpx &lt;pixels&gt;
 * /worldbox debug sprite nodepth on|off
 * </pre>
 *
 * <p><b>为什么要收进 debug</b>：这些原先跟玩法命令平级挂在 {@code /worldbox} 下，玩家敲
 * {@code /worldbox} 让 Brigadier 补全时第一屏候选里混着调试旋钮，看不出哪些是给人玩的。
 * 收进来之后根下只剩玩法命令；排查照旧敲得到，只多一层前缀。</p>
 *
 * <p>这个类<b>不引用任何 {@code net.minecraft} 类型</b>（跟 {@code SandboxGodCommands.Tree} 一个路子）：
 * 纯 Brigadier 建树，真正的执行器由 {@link WorldBoxCommands} 传进来，所以单测源集里没有 MC 也能断言
 * 「{@code debug pixel shade 0.5 1.0} 仍能解析」。</p>
 */
public final class DebugCommands {

    private DebugCommands() {}

    /** 每个叶子对应一个执行器分支；{@link WorldBoxCommands} 按它 switch 到真正的方法。 */
    public enum Leaf {
        PIXEL_ON, PIXEL_OFF, PIXEL_DEBUG, PIXEL_SHADE,
        SPRITE_ON, SPRITE_OFF, SPRITE_INFO, SPRITE_DEBUG, SPRITE_LIFT, SPRITE_MINPX,
        SPRITE_NODEPTH_ON, SPRITE_NODEPTH_OFF
    }

    /** 叶子执行器。参数由执行器自己按名从 {@code context} 里取。 */
    @FunctionalInterface
    public interface Action<S> {
        int run(S source, Leaf leaf, CommandContext<S> context);
    }

    /** 建出整支 {@code debug}（不含根上的 {@code worldbox}），不挂门槛。 */
    public static <S> LiteralArgumentBuilder<S> build(Action<S> action) {
        return build(action, source -> true);
    }

    /**
     * 建出整支 {@code debug}，门槛只挂在 {@code pixel} / {@code sprite} 两个子树上。
     *
     * <p><b>为什么门槛不挂在 {@code debug} 这一层</b>：客户端 {@code ViewCommands} 会往服务端已经注册好的
     * {@code debug} 节点里补挂 {@code skin}（居民皮肤来源，G211-7 读数）。{@code debug} 一旦带门槛，
     * 补挂进去的 {@code skin} 会跟着够不着门槛，{@code /worldbox debug skin} 就变成「未知命令」。
     * 门槛下沉一层：{@code skin} 照旧人人可用，{@code pixel} / {@code sprite} 仍跟改造前一样要 op。</p>
     */
    public static <S> LiteralArgumentBuilder<S> build(Action<S> action, java.util.function.Predicate<S> gate) {
        return LiteralArgumentBuilder.<S>literal("debug")
                .then(gated(pixel(action), gate))
                .then(gated(sprite(action), gate));
    }

    private static <S> LiteralArgumentBuilder<S> gated(LiteralArgumentBuilder<S> node,
                                                     java.util.function.Predicate<S> gate) {
        return node.requires(gate);
    }

    private static <S> LiteralArgumentBuilder<S> pixel(Action<S> action) {
        return LiteralArgumentBuilder.<S>literal("pixel")
                .then(leaf(action, Leaf.PIXEL_ON, "on"))
                .then(leaf(action, Leaf.PIXEL_OFF, "off"))
                .then(LiteralArgumentBuilder.<S>literal("debug")
                        .then(RequiredArgumentBuilder.<S, Integer>argument("mode",
                                        IntegerArgumentType.integer(0, 4))
                                .executes(context -> action.run(context.getSource(), Leaf.PIXEL_DEBUG, context))))
                .then(LiteralArgumentBuilder.<S>literal("shade")
                        .then(RequiredArgumentBuilder.<S, Float>argument("min",
                                        FloatArgumentType.floatArg(0.0F, 4.0F))
                                .then(RequiredArgumentBuilder.<S, Float>argument("max",
                                                FloatArgumentType.floatArg(0.0F, 4.0F))
                                        .executes(context -> action.run(context.getSource(), Leaf.PIXEL_SHADE,
                                                context))))));
    }

    private static <S> LiteralArgumentBuilder<S> sprite(Action<S> action) {
        return LiteralArgumentBuilder.<S>literal("sprite")
                .then(leaf(action, Leaf.SPRITE_ON, "on"))
                .then(leaf(action, Leaf.SPRITE_OFF, "off"))
                .then(leaf(action, Leaf.SPRITE_INFO, "info"))
                .then(LiteralArgumentBuilder.<S>literal("debug")
                        .then(RequiredArgumentBuilder.<S, Integer>argument("mode",
                                        IntegerArgumentType.integer(0, 3))
                                .executes(context -> action.run(context.getSource(), Leaf.SPRITE_DEBUG, context))))
                .then(LiteralArgumentBuilder.<S>literal("lift")
                        .then(RequiredArgumentBuilder.<S, Float>argument("blocks",
                                        FloatArgumentType.floatArg(-1.0F, 4.0F))
                                .executes(context -> action.run(context.getSource(), Leaf.SPRITE_LIFT, context))))
                .then(LiteralArgumentBuilder.<S>literal("minpx")
                        .then(RequiredArgumentBuilder.<S, Float>argument("pixels",
                                        FloatArgumentType.floatArg(0.0F, 64.0F))
                                .executes(context -> action.run(context.getSource(), Leaf.SPRITE_MINPX, context))))
                .then(LiteralArgumentBuilder.<S>literal("nodepth")
                        .then(LiteralArgumentBuilder.<S>literal("on")
                                .executes(context -> action.run(context.getSource(), Leaf.SPRITE_NODEPTH_ON, context)))
                        .then(LiteralArgumentBuilder.<S>literal("off")
                                .executes(context -> action.run(context.getSource(), Leaf.SPRITE_NODEPTH_OFF, context)))));
    }

    private static <S> LiteralArgumentBuilder<S> leaf(Action<S> action, Leaf leaf, String name) {
        return LiteralArgumentBuilder.<S>literal(name)
                .executes(context -> action.run(context.getSource(), leaf, context));
    }
}
