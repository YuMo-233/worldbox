package com.yumo233.worldbox.client.ui;

import com.mojang.brigadier.arguments.StringArgumentType;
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

/**
 * 终局结算 / 成就的客户端命令（Item 304）：{@code /worldbox ending ...}、{@code /worldbox achievements ...}。
 *
 * <p>为什么是客户端命令：这些命令只动 AUI 页面和客户端状态，不起服务端包。结算数据本身由
 * Item 302 从服务端推，本 Item 只提供「看空态」「看夹具」「打读数」三个调试口子。</p>
 *
 * <p>挂法照 {@code AuiHud#onRegisterClientCommands}：别整棵 register 把 {@code worldbox} 根顶掉，
 * 只往已有根上加 {@code ending} / {@code achievements} 两支。</p>
 */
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
                // 空态：清掉数据，回到「字段还没接进来」的形态（Item 304 的真实交付态）
                .then(Commands.literal("empty").executes(context -> clear(context.getSource())))
                // 截图夹具（临时代码：302 接入后删）
                .then(Commands.literal("preview")
                        .then(Commands.literal("last_polity")
                                .executes(context -> preview(context.getSource(), "last_polity")))
                        .then(Commands.literal("time_up")
                                .executes(context -> preview(context.getSource(), "time_up")))
                        // 空态夹具：面板上屏但没有任何数据（Item 304 的真实交付形态）
                        .then(Commands.literal("empty")
                                .executes(context -> previewEmpty(context.getSource())))
                        .then(Commands.literal("clear")
                                .executes(context -> clear(context.getSource()))));

        LiteralArgumentBuilder<CommandSourceStack> achievements = Commands.literal("achievements")
                .executes(context -> achStatus(context.getSource()))
                .then(Commands.literal("status").executes(context -> achStatus(context.getSource())))
                .then(Commands.literal("on").executes(context -> achMode(context.getSource(),
                        AchievementListPanel.Mode.ON)))
                .then(Commands.literal("off").executes(context -> achMode(context.getSource(),
                        AchievementListPanel.Mode.OFF)))
                .then(Commands.literal("toggle").executes(context -> achToggle(context.getSource())))
                .then(Commands.literal("auto").executes(context -> achMode(context.getSource(),
                        AchievementListPanel.Mode.AUTO)))
                // 夹具：塞 2 项已达成（连同结算界面一起上屏，一张图验三块）
                .then(Commands.literal("demo")
                        .executes(context -> achDemo(context.getSource()))
                        .then(Commands.literal("off").executes(context -> clear(context.getSource()))))
                // 强制弹一条提示（验寿命 / 淡出，不用等解锁）
                // 客户端命令不跑 Brigadier 的权限判定：名字写错不会报错，只会静默不出提示，
                // 所以名册外的 id 在这里当场拒掉（不然调试时会被「怎么没反应」骗很久）
                .then(Commands.literal("toast")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(context -> achToast(context.getSource(),
                                        StringArgumentType.getString(context, "id")))));

        CommandNode<CommandSourceStack> worldbox = event.getDispatcher().getRoot().getChild("worldbox");
        if (worldbox == null) {
            // 客户端命令先于服务端命令树合并：照 ViewCommands / AuiHud 的做法先注册一棵同名根，
            // 随后同名节点会合到一起。
            event.getDispatcher().register(Commands.literal("worldbox")
                    .then(ending).then(achievements));
            return;
        }
        if (worldbox.getChild("ending") == null) {
            worldbox.addChild(ending.build());
        }
        if (worldbox.getChild("achievements") == null) {
            worldbox.addChild(achievements.build());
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
        // reset() 而不是 forgetToasts()：只清「已弹过」的话，屏幕上的旧提示和队列还挂着，
        // 重新上屏时先看到上一份夹具的一行（等于两段夹具糊在一起）。这一个口子把队列、
        // 去重表、文档一起清。
        AchievementToast.reset();
        EndingClientState.accept(null, null);
        source.sendSuccess(() -> Component.literal("终局结算已清空，回到空态"), false);
        return 1;
    }

    /** 夹具：把假数据塞进同一条渲染路径。*/
    private static int preview(CommandSourceStack source, String kind) {
        EndingData data = "time_up".equals(kind) ? EndingFixture.timeUp() : EndingFixture.lastPolity();
        // reset() 而不是 forgetToasts()：只清「已弹过」的话，屏幕上的旧提示和队列还挂着，
        // 重新上屏时先看到上一份夹具的一行（等于两段夹具糊在一起）。这一个口子把队列、
        // 去重表、文档一起清。
        AchievementToast.reset();
        EndingClientState.applyPreview(data, EndingFixture.achievements());
        source.sendSuccess(() -> Component.literal("终局结算夹具 = " + kind + "（面板上有「预览」角标）"), false);
        return 1;
    }

    /** 空态夹具：preview=true 但数据为 null → 面板走「为什么是空的」那一支。 */
    private static int previewEmpty(CommandSourceStack source) {
        // reset() 而不是 forgetToasts()：只清「已弹过」的话，屏幕上的旧提示和队列还挂着，
        // 重新上屏时先看到上一份夹具的一行（等于两段夹具糊在一起）。这一个口子把队列、
        // 去重表、文档一起清。
        AchievementToast.reset();
        EndingClientState.applyPreview(null, null);
        source.sendSuccess(() -> Component.literal("终局结算空态夹具已上屏（面板上有「预览」角标）"), false);
        return 1;
    }

    private static int achStatus(CommandSourceStack source) {
        return status(source);
    }

    private static int achMode(CommandSourceStack source, AchievementListPanel.Mode mode) {
        AchievementListPanel.setMode(mode);
        source.sendSuccess(() -> Component.literal("成就列表模式 = " + mode.name()), false);
        return 1;
    }

    private static int achToggle(CommandSourceStack source) {
        AchievementListPanel.Mode next = AchievementListPanel.mode() == AchievementListPanel.Mode.ON
                ? AchievementListPanel.Mode.OFF : AchievementListPanel.Mode.ON;
        return achMode(source, next);
    }

    private static int achDemo(CommandSourceStack source) {
        EndingData current = EndingClientState.ending();
        if (current == null) {
            current = EndingFixture.timeUp();
        }
        // reset() 而不是 forgetToasts()：只清「已弹过」的话，屏幕上的旧提示和队列还挂着，
        // 重新上屏时先看到上一份夹具的一行（等于两段夹具糊在一起）。这一个口子把队列、
        // 去重表、文档一起清。
        AchievementToast.reset();
        EndingClientState.applyPreview(current, EndingFixture.achievements());
        source.sendSuccess(() -> Component.literal("成就夹具已上屏（2 项达成，其余置灰）"), false);
        return 1;
    }

    private static int achToast(CommandSourceStack source, String id) {
        String nameKey = AchievementCatalog.nameKey(id);
        if (nameKey == null) {
            source.sendFailure(Component.literal("名册里没有这条成就：" + id));
            return 0;
        }
        boolean pushed = AchievementToast.pushOnce(id,
                HudText.tr("worldbox.ach.toast", HudText.tr(nameKey)));
        if (!pushed) {
            source.sendFailure(Component.literal("这条成就本次会话已经弹过，去重挡下了：" + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("已弹一条成就提示：" + id), false);
        return 1;
    }
}
