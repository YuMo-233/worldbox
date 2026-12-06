package com.yumo233.worldbox.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.sandbox.SandboxParams;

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
                .then(Commands.literal("residents")
                        .executes(context -> residents(context.getSource()))
                        .then(Commands.literal("on").executes(context -> residentsToggle(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> residentsToggle(context.getSource(), false))))
                .then(Commands.literal("picktest")
                        .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                .then(Commands.argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .executes(context -> pickTest(context.getSource(),
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x"),
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "y"))))))
                .then(Commands.literal("force")
                        .then(Commands.literal("overview").executes(context -> force(context.getSource(), ViewState.Phase.OVERVIEW)))
                        .then(Commands.literal("near").executes(context -> force(context.getSource(), ViewState.Phase.NEAR)))
                        .then(Commands.literal("auto").executes(context -> force(context.getSource(), null))))
                .then(Commands.literal("mixin")
                        .then(Commands.literal("on").executes(context -> mixin(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> mixin(context.getSource(), false))))
                .then(Commands.literal("ortho")
                        .then(Commands.literal("on").executes(context -> ortho(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> ortho(context.getSource(), false))))
                .then(Commands.literal("fade").executes(context -> fade(context.getSource())))
                // Item 104 战争可视化只读诊断（G168–G172 取证用）
                .then(Commands.literal("war").executes(context -> war(context.getSource())));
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

    /**
     * 临时取证口（G65）：按屏幕像素跑与左键同一条点选/地标求解路径，结果写日志。
     * 环境里的合成鼠标按键进不了 GLFW，只能用这个入口复现同一套坐标换算。
     */
    private static int pickTest(CommandSourceStack source, int x, int y) {
        Minecraft minecraft = Minecraft.getInstance();
        com.yumo233.worldbox.net.SimSnapshot snapshot = com.yumo233.worldbox.client.ui.SimClientState.snapshot();
        com.yumo233.worldbox.client.ui.ScreenProjector.Camera camera = com.yumo233.worldbox.client.ui.SandboxInputHandler.camera(minecraft);
        com.yumo233.worldbox.client.ui.ScreenProjector.Candidate hit = snapshot == null ? null
                : com.yumo233.worldbox.client.ui.ScreenProjector.pick(
                        com.yumo233.worldbox.client.ui.SandboxInputHandler.pickCandidates(snapshot, camera),
                        x, y, com.yumo233.worldbox.client.ui.SandboxInputHandler.PICK_RADIUS_PIXELS);
        int[] ground = com.yumo233.worldbox.client.setup.ScreenRay.pick(camera, x, y,
                com.yumo233.worldbox.client.FarTerrainClient::surfaceYAt);
        String line = String.format(java.util.Locale.ROOT,
                "点选测试 screen=(%d,%d) hit=%s ground=%s halfHeight=%.2f",
                x, y,
                hit == null ? "null" : (hit.kind() == com.yumo233.worldbox.net.SimSnapshot.SELECT_CITY ? "city:" : "army:") + hit.id(),
                ground == null ? "null" : "(" + ground[0] + "," + ground[1] + ")",
                camera.orthoHalfHeight());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * 中心渐变过渡的读数（Item 115 / ADR 0017）。
     *
     * <p>一行：{@code 过渡状态=RUNNING progress=0.420 时长=600ms 原因=维度 贴图=854x480}。
     * 这是已有 {@code view info} 家族里的诊断行，格式被门禁脚本 grep，跟 info 一样中文字面量直接写。</p>
     */
    private static int fade(CommandSourceStack source) {
        ViewTransition.Report report = ViewTransition.report();
        source.sendSuccess(() -> Component.translatable("worldbox.view.fade.line",
                report.state(), report.progress(), report.durationMillis(),
                Component.translatable("worldbox.view.fade.reason." + report.reason()),
                report.texture(), report.created(), report.released()), false);
        LOGGER.info("[worldbox] {}", report.logLine());
        return 1;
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
        // 投影模式独立一行，G62/G63/G64 直接 grep「投影 PERSPECTIVE|ORTHO」和 halfHeight/pitch
        float weight = ProjectionMorph.isOrthoDisabled() ? 0.0f : ViewState.get().orthoWeight();
        String projectionMode = weight <= 0.0f ? "PERSPECTIVE"
                : (weight >= 1.0f ? "ORTHO" : "BLEND");
        net.minecraft.client.Camera mainCamera = minecraft.gameRenderer.getMainCamera();
        double pitch = Math.toDegrees(Math.asin(
                Math.max(-1.0D, Math.min(1.0D, -mainCamera.getLookVector().y()))));
        float halfHeight = ProjectionMorph.viewHalfHeight(
                mainCamera.getPosition().y, SandboxParams.get().seaLevel(), minecraft.options.fov().get());
        double yaw = minecraft.player == null ? 0.0D : minecraft.player.getYRot();
        String projectionLine = String.format(java.util.Locale.ROOT,
                "投影 %s weight=%.2f halfHeight=%.2f pitch=%.1f yaw=%.1f active=%s",
                projectionMode, weight, halfHeight, pitch, yaw, minecraft.isWindowActive());
        source.sendSuccess(() -> Component.literal(projectionLine), false);
        LOGGER.info("[worldbox] {}", projectionLine);
        // G65 点选取证：把当前本地选中项打进日志（正交下左键连点后应跟着变）
        int selectedKind = com.yumo233.worldbox.client.ui.SimClientState.selectedKind();
        int selectedId = com.yumo233.worldbox.client.ui.SimClientState.selectedId();
        String selectionLine = String.format(java.util.Locale.ROOT, "点选 selected=%s:%d",
                selectedKind == com.yumo233.worldbox.net.SimSnapshot.SELECT_CITY ? "city"
                        : (selectedKind == com.yumo233.worldbox.net.SimSnapshot.SELECT_ARMY ? "army" : "none"),
                selectedId);
        LOGGER.info("[worldbox] {}", selectionLine);
        // G68 性能读数：同一机位对比正交开/关的帧时间和 FPS
        String perfLine = String.format(java.util.Locale.ROOT,
                "性能 fps=%d frameMs=%.2f", minecraft.getFps(), minecraft.getFrameTimeNs() / 1.0e6);
        source.sendSuccess(() -> Component.literal(perfLine), false);
        LOGGER.info("[worldbox] {}", perfLine);
        LOGGER.info("[worldbox] {}", FarDebugStats.lodReport());
        return 1;
    }

    /** Item 104 战争可视化只读诊断：交战对 / 存活痕迹 / 血点数 / 行军虚线数 / 当前阶段。 */
    private static int war(CommandSourceStack source) {
        String line = com.yumo233.worldbox.client.pixel.WarArtLayer.diagnosticsLine();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] war {}", line);
        return 1;
    }

    /**
     * 居民三档对账：活跃（快照里下发的活跃集）/ 近景模型 / 中档纸片 / 跳过 / 皮肤来源。
     * 数字来自上一帧 {@code ResidentRenderer.frame}，所以要在沙盘里、看过一帧再敲。
     */
    private static int residentsToggle(CommandSourceStack source, boolean on) {
        com.yumo233.worldbox.client.render.ResidentRenderer.setEnabled(on);
        String line = "居民渲染：" + (on ? "开" : "关（统计照算，一个像素都不画）");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    private static int residents(CommandSourceStack source) {
        String line = com.yumo233.worldbox.client.render.ResidentRenderer.statsLine();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** 只给 G47「红圈 before/after」截图用：关掉就等于回到交付 A 的俯瞰画真方块。 */
    private static int mixin(CommandSourceStack source, boolean on) {
        ViewState.MIXIN_ENABLED = on;
        source.sendSuccess(() -> Component.literal("真方块层 mixin：" + (on ? "开（俯瞰段藏真方块）"
                : "关（回到交付 A 的行为，俯瞰段也画真方块）")), false);
        return 1;
    }

    /** G68 对照 / 排障：运行时开关正交投影，不必重启客户端。 */
    private static int ortho(CommandSourceStack source, boolean on) {
        ProjectionMorph.setOrthoDisabled(on ? Boolean.FALSE : Boolean.TRUE);
        source.sendSuccess(() -> Component.literal("正交投影：" + (on ? "开" : "关（回到纯透视）")), false);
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
