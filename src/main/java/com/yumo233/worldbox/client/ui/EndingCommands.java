package com.yumo233.worldbox.client.ui;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import com.yumo233.worldbox.WorldBoxMod;

/** 客户端终局结算预览、读数及动效开关。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class EndingCommands {

    private EndingCommands() {}

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) throws CommandSyntaxException {
        LiteralArgumentBuilder<CommandSourceStack> ending = Commands.literal("ending")
                .executes(context -> status(context.getSource()))
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("probe").executes(context -> probe(context.getSource())))
                // 减少动效开关（Item 369）：{@code motion} 不带参数就是切换
                .then(Commands.literal("motion")
                        .executes(context -> motion(context.getSource()))
                        .then(Commands.literal("on")
                                .executes(context -> motion(context.getSource(), true)))
                        .then(Commands.literal("off")
                                .executes(context -> motion(context.getSource(), false))))
                // 退出预览，恢复显示本局结果。
                .then(Commands.literal("empty").executes(context -> clear(context.getSource())))
                .then(Commands.literal("preview")
                        .then(Commands.literal("last_polity")
                                .executes(context -> preview(context.getSource(), "last_polity")))
                        .then(Commands.literal("time_up")
                                .executes(context -> preview(context.getSource(), "time_up")))
                        // 预览手动结束或没有胜者时的空态。
                        .then(Commands.literal("empty")
                                .executes(context -> previewEmpty(context.getSource())))
                        .then(Commands.literal("clear")
                                .executes(context -> clear(context.getSource()))));

        CommandNode<CommandSourceStack> worldbox = event.getDispatcher().getRoot().getChild("worldbox");
        if (worldbox == null) {
            // 客户端命令先于服务端命令树合并：照 ViewCommands / AuiHud 的做法先注册一棵同名根，
            // 随后同名节点会合到一起。
            event.getDispatcher().register(Commands.literal("worldbox")
                    .then(ending));
            return;
        }
        if (worldbox.getChild("ending") == null) {
            worldbox.addChild(ending.build());
        }
    }

    // ---------------------------------------------------------------- 动作

    private static int status(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> WorldBoxMod.LOGGER.info("[worldbox] 终局结算探针\n{}", EndingHud.describeAll()));
        source.sendSuccess(() -> Component.literal("终局结算读数已写进日志（搜「终局结算探针」）"), false);
        return 1;
    }

    private static int probe(CommandSourceStack source) {
        return status(source);
    }

    /** 减少动效：不带参数就切换（面板会不会逐 tick 展开）。 */
    private static int motion(CommandSourceStack source) {
        return motion(source, !EndingPanel.motion());
    }

    private static int motion(CommandSourceStack source, boolean enabled) {
        EndingPanel.setMotion(enabled);
        source.sendSuccess(() -> Component.literal("终局胜者块动效 " + (enabled ? "开" : "关")
                + "（关掉后直接到终态，不再逐 tick 展开）"), false);
        return 1;
    }

    private static int clear(CommandSourceStack source) {
        EndingClientState.clearPreview();
        source.sendSuccess(() -> Component.literal("已退出预览，显示本局战果"), false);
        return 1;
    }

    /** 夹具：把假数据塞进同一条渲染路径。*/
    private static int preview(CommandSourceStack source, String kind) {
        EndingData data = "time_up".equals(kind) ? EndingFixture.timeUp() : EndingFixture.lastPolity();
        EndingClientState.applyPreview(data);
        source.sendSuccess(() -> Component.literal("终局结算夹具 = " + kind + "（面板上有「预览」角标）"), false);
        return 1;
    }

    /** 空态夹具：preview=true 但数据为 null → 面板走「为什么是空的」那一支。 */
    private static int previewEmpty(CommandSourceStack source) {
        EndingClientState.applyPreview(null);
        source.sendSuccess(() -> Component.literal("终局结算空态夹具已上屏（面板上有「预览」角标）"), false);
        return 1;
    }
}
