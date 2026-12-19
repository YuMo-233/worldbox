package com.yumo233.worldbox.client.audio;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.audio.WaterfallAcoustics;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;

/**
 * {@code /worldbox debug audio waterfall ...} 客户端调试命令（Item 427）。
 *
 * <p>所有输出都是 {@link WaterfallAcoustics.Reading#logLine()} 那一行，同时写聊天栏和日志：</p>
 * <ul>
 *   <li>{@code /worldbox debug audio waterfall}：玩家当前位置的实时读数；</li>
 *   <li>{@code ... waterfall probe <x> <y> <z>}：任意坐标的读数（不移动玩家也能看衰减曲线）；</li>
 *   <li>{@code ... waterfall none}：无瀑布静音读数（门禁断言 active=false、vol=0）；</li>
 *   <li>{@code ... waterfall anchors}：四个边界锚点的坐标。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class WaterfallAudioCommands {
    private static final Logger LOGGER = LogUtils.getLogger();

    private WaterfallAudioCommands() {
    }

    /** 挂在 {@code /worldbox debug} 下面的 {@code audio} 子树。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("audio")
                .then(Commands.literal("waterfall")
                        .executes(context -> report(context.getSource(), WaterfallAmbience.lastReading()))
                        .then(Commands.literal("none")
                                .executes(context -> report(context.getSource(), WaterfallAcoustics.silent())))
                        .then(Commands.literal("anchors")
                                .executes(context -> anchors(context.getSource())))
                        .then(Commands.literal("probe")
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                        .executes(context -> probe(context.getSource(),
                                                                DoubleArgumentType.getDouble(context, "x"),
                                                                DoubleArgumentType.getDouble(context, "y"),
                                                                DoubleArgumentType.getDouble(context, "z"))))))));
    }

    private static int probe(CommandSourceStack source, double x, double y, double z) {
        List<WaterfallAcoustics.Anchor> anchors = WaterfallAcoustics.anchors(SandboxParams.get());
        return report(source, WaterfallAcoustics.evaluate(anchors, x, y, z));
    }

    private static int anchors(CommandSourceStack source) {
        List<WaterfallAcoustics.Anchor> anchors = WaterfallAcoustics.anchors(SandboxParams.get());
        StringBuilder text = new StringBuilder();
        text.append(String.format(Locale.ROOT, "[worldbox] audio waterfall anchors count=%d", anchors.size()));
        for (int i = 0; i < anchors.size(); i++) {
            WaterfallAcoustics.Anchor a = anchors.get(i);
            text.append(String.format(Locale.ROOT, " a%d=(%.2f,%.2f,%.2f)", i, a.x(), a.y(), a.z()));
        }
        String line = text.toString();
        LOGGER.info("{}", line);
        source.sendSuccess(() -> Component.literal(line), false);
        return anchors.size();
    }

    private static int report(CommandSourceStack source, WaterfallAcoustics.Reading reading) {
        String line = reading.logLine();
        LOGGER.info("{}", line);
        source.sendSuccess(() -> Component.literal(line), false);
        return reading.audible() ? 1 : 0;
    }
}
