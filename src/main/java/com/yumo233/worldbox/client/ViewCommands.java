package com.yumo233.worldbox.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.SeamMask;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * 客户端侧的 {@code /worldbox view ...}（视角状态机的调试口子）。
 *
 * <p>状态机整个活在客户端（相机高度只有客户端知道），所以 force / info 必须走客户端命令树；
 * 服务端的 {@code /worldbox far ...} 照旧，两者不冲突。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ViewCommands {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private ViewCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> view = Commands.literal("view")
                .then(Commands.literal("info").executes(context -> info(context.getSource())))
                .then(Commands.literal("force")
                        .then(Commands.literal("overview").executes(context -> force(context.getSource(), ViewState.Phase.OVERVIEW)))
                        .then(Commands.literal("near").executes(context -> force(context.getSource(), ViewState.Phase.NEAR)))
                        .then(Commands.literal("auto").executes(context -> force(context.getSource(), null))))
                .then(Commands.literal("mixin")
                        .then(Commands.literal("on").executes(context -> mixin(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> mixin(context.getSource(), false))));
        var root = event.getDispatcher().getRoot();
        CommandNode<CommandSourceStack> server = root.getChild("worldbox");
        if (server != null) {
            // 客户端命令树里已经有服务端那棵 /worldbox：只往上挂 view 子节点，
            // 别整棵 register（同名根会把服务端的 enter/sim/build 全顶掉）。
            if (server.getChild("view") == null) {
                server.addChild(view.build());
            }
            return;
        }
        event.getDispatcher().register(Commands.literal("worldbox").then(view));
    }

    private static int info(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        float radius = SeamMask.radiusInBlocks(minecraft.options.getEffectiveRenderDistance());
        long now = System.nanoTime() / 1_000_000L;
        ViewState.Snapshot snap = ViewState.get().snapshot(now, radius);
        int scale = SandboxPixelRenderer.scale();
        float quantize = SandboxPixelRenderer.quantize();
        String line = String.format(java.util.Locale.ROOT,
                "视角状态：%s（progress=%.3f，%s）｜停留已挂 %d ms（需 %d ms）｜目标格宽 V=%d"
                        + "｜像素 scale=%d 量化=%.3f｜接缝 SeamStart=%.2f SinkDepth=%.3f（半径 %.1f）"
                        + "｜真方块层%s（本帧累计 cancel %d 次）｜渐变 %d ms｜force=%s",
                snap.phase(), snap.progress(), snap.transitioning() ? "渐变中" : "静止",
                snap.dwellHeldMillis(), FarDebugStats.viewDwellTargetMillis,
                snap.gridWidth(), scale, quantize,
                snap.seamStart(), snap.sinkDepth(), radius,
                snap.hideRealBlocks() ? "隐藏" : "在画",
                ViewState.hiddenLayerCalls.get(),
                FarDebugStats.viewFadeMillis,
                snap.forced() == null ? "auto" : snap.forced().name().toLowerCase(java.util.Locale.ROOT));
        source.sendSuccess(() -> Component.literal(line), false);
        // 聊天栏看得到不够：门禁要用脚本从 run/logs/latest.log 里查同一行
        LOGGER.info("[worldbox] {}", line);
        LOGGER.info("[worldbox] {}", FarDebugStats.lodReport());
        return 1;
    }

    /** 只给 G47「红圈 before/after」截图用：关掉就等于回到交付 A 的俯瞰画真方块。 */
    private static int mixin(CommandSourceStack source, boolean on) {
        ViewState.MIXIN_ENABLED = on;
        source.sendSuccess(() -> Component.literal("真方块层 mixin：" + (on ? "开（俯瞰段藏真方块）"
                : "关（回到交付 A 的行为，俯瞰段也画真方块）")), false);
        return 1;
    }

    private static int force(CommandSourceStack source, ViewState.Phase phase) {
        if (phase == null) {
            ViewState.get().clearForce();
            source.sendSuccess(() -> Component.literal("视角状态机：回到 auto（按相机高度自动切）"), false);
            return 1;
        }
        ViewState.get().force(phase);
        source.sendSuccess(() -> Component.literal("视角状态机：强制 " + phase.name().toLowerCase(java.util.Locale.ROOT)
                + "（下一次渲染帧开始 300 ms 渐变）"), false);
        return 1;
    }
}
