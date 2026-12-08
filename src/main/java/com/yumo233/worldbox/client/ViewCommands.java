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
                .then(Commands.literal("drag")
                        .then(Commands.literal("gesture")
                                .then(Commands.argument("side", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((context, builder) -> builder
                                                .suggest("left").suggest("right").buildFuture())
                                        .then(Commands.argument("dx", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("dy", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                        .executes(context -> dragGesture(context.getSource(),
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "side"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dx"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dy"))))))))
                .then(Commands.literal("force")
                        .then(Commands.literal("overview").executes(context -> force(context.getSource(), ViewState.Phase.OVERVIEW)))
                        .then(Commands.literal("near").executes(context -> force(context.getSource(), ViewState.Phase.NEAR)))
                        .then(Commands.literal("auto").executes(context -> force(context.getSource(), null))))
                // ADR 0021 放置二次确认取证口：单击只挪预览、确定才建城，读数 = 预览态 + 城数/部落数
                .then(Commands.literal("place")
                        .executes(context -> placeInfo(context.getSource()))
                        .then(Commands.literal("info").executes(context -> placeInfo(context.getSource())))
                        .then(Commands.literal("click")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("z", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .executes(context -> placeClick(context.getSource(),
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x"),
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "z"))))))
                        .then(Commands.literal("confirm").executes(context -> placeConfirm(context.getSource())))
                        .then(Commands.literal("cancel").executes(context -> placeCancel(context.getSource())))
                        // 强制兜底开关（默认 on）：off = AUI 活着也走纯文字兜底，云端场景脚本验兜底路径用
                        .then(Commands.literal("aui")
                                .executes(context -> placeAui(context.getSource(), null))
                                .then(Commands.literal("on").executes(context -> placeAui(context.getSource(), true)))
                                .then(Commands.literal("off").executes(context -> placeAui(context.getSource(), false)))))
                .then(Commands.literal("mixin")
                        .then(Commands.literal("on").executes(context -> mixin(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> mixin(context.getSource(), false))))
                .then(Commands.literal("ortho")
                        .then(Commands.literal("on").executes(context -> ortho(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> ortho(context.getSource(), false))))
                .then(Commands.literal("fade").executes(context -> fade(context.getSource())))
                // Item 121 拍照/标点取证口：AUI 鼠标读 GLFW 真光标，脚本点不中按钮，只能走命令。
                // 路径与真实左键完全一致（同一套采样/截图/发送/落点），只是光标位置由命令给。
                .then(Commands.literal("photo")
                        .executes(context -> photoInfo(context.getSource()))
                        .then(Commands.literal("info").executes(context -> photoInfo(context.getSource())))
                        .then(Commands.literal("enter").executes(context -> photoEnter(context.getSource())))
                        .then(Commands.literal("exit").executes(context -> photoExit(context.getSource())))
                        .then(Commands.literal("shoot")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> photoShoot(context.getSource(),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                        .then(Commands.literal("pin")
                                .then(Commands.literal("clear").executes(context -> photoPinClear(context.getSource())))
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> photoPin(context.getSource(),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                        // 把 yumoai 记下的助手原文打到日志：聊天框是 AUI 重画的，截图之外的机器读数只能这么取。
                        .then(Commands.literal("last").executes(context -> photoLast(context.getSource())))
                        .then(Commands.literal("say")
                                .then(Commands.argument("text", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                        .executes(context -> photoSay(context.getSource(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "text"))))))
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

    /**
     * 右键/左键拖拽取证口（ADR 0021 之前是 G114-6/-7，语义已反过来）：模拟一次
     * 「按下 → 拖动 → 松开」，走的是真实手势同一条路径。
     *
     * <p>为什么要这个口子：环境里的合成鼠标按键进不了 GLFW（G65 的结论），侧键更进不来，
     * 只能在这里复现同一套状态机。俯瞰段：右键该平移（200px ≈ 318.6 格，
     * {@code worldPerPixel=1.5931}）；左键不该被接管（{@code 被接管=false}，相机 XZ 不动）。</p>
     *
     * @param side {@code left} 或 {@code right}
     * @param dx   窗口像素位移（右为正）
     * @param dy   窗口像素位移（下为正）
     */
    private static int dragGesture(CommandSourceStack source, String side, double dx, double dy) {
        int button = "right".equalsIgnoreCase(side) ? org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT
                : org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT;
        Minecraft minecraft = Minecraft.getInstance();
        double beforeX = minecraft.player == null ? Double.NaN : minecraft.player.getX();
        double beforeZ = minecraft.player == null ? Double.NaN : minecraft.player.getZ();
        boolean taken = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugGesture(button, dx, dy);
        double afterX = minecraft.player == null ? Double.NaN : minecraft.player.getX();
        double afterZ = minecraft.player == null ? Double.NaN : minecraft.player.getZ();
        String line = String.format(java.util.Locale.ROOT,
                "拖拽手势 side=%s 位移=(%.1f,%.1f) 被接管=%s 相机XZ %s→%s 位移=(%.3f,%.3f) 视角段=%s",
                side, dx, dy, taken,
                String.format(java.util.Locale.ROOT, "(%.3f,%.3f)", beforeX, beforeZ),
                String.format(java.util.Locale.ROOT, "(%.3f,%.3f)", afterX, afterZ),
                afterX - beforeX, afterZ - beforeZ,
                ViewPhase.describe(minecraft));
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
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
                mainCamera.getPosition().y, SandboxParams.get().seaLevel(), LiveFov.fovY(minecraft));
        double yaw = minecraft.player == null ? 0.0D : minecraft.player.getYRot();
        String projectionLine = String.format(java.util.Locale.ROOT,
                "投影 %s weight=%.2f halfHeight=%.2f pitch=%.1f yaw=%.1f active=%s fov=%.2f（活）",
                projectionMode, weight, halfHeight, pitch, yaw, minecraft.isWindowActive(),
                LiveFov.fovY(minecraft));
        source.sendSuccess(() -> Component.literal(projectionLine), false);
        LOGGER.info("[worldbox] {}", projectionLine);
        // G114-5/-8/-9 操控读数：滚轮升降相机看的「相机高度 / 离海平面」，回原版看的 grab / 锁朝向
        int seaLevel = SandboxParams.get().seaLevel();
        double cameraY = mainCamera.getPosition().y;
        String controlLine = String.format(java.util.Locale.ROOT,
                "操控 视角段=%s 相机高度=%.2f 离海平面=%.2f 鼠标grab=%s 锁yaw=%s 手势=%s",
                ViewPhase.describe(minecraft), cameraY, cameraY - seaLevel,
                minecraft.mouseHandler.isMouseGrabbed(),
                com.yumo233.worldbox.client.ui.SandboxCameraController.lockedYaw() == null ? "null"
                        : String.format(java.util.Locale.ROOT, "%.1f",
                                com.yumo233.worldbox.client.ui.SandboxCameraController.lockedYaw()),
                com.yumo233.worldbox.client.ui.SandboxInputHandler.gestureActive() ? "按住" : "空闲");
        source.sendSuccess(() -> Component.literal(controlLine), false);
        LOGGER.info("[worldbox] {}", controlLine);
        // G65 点选取证：把当前本地选中项打进日志（正交下左键连点后应跟着变）
        int selectedKind = com.yumo233.worldbox.client.ui.SimClientState.selectedKind();
        int selectedId = com.yumo233.worldbox.client.ui.SimClientState.selectedId();
        String selectionLine = String.format(java.util.Locale.ROOT, "点选 selected=%s:%d",
                selectedKind == com.yumo233.worldbox.net.SimSnapshot.SELECT_CITY ? "city"
                        : (selectedKind == com.yumo233.worldbox.net.SimSnapshot.SELECT_ARMY ? "army" : "none"),
                selectedId);
        LOGGER.info("[worldbox] {}", selectionLine);
        // ADR 0021 放置取证：预览态 + 城数/部落数（单击后不变、点确定后 +1）+ 按钮包围盒
        String placeLine = com.yumo233.worldbox.client.setup.PlacementInput.debugLine();
        source.sendSuccess(() -> Component.literal(placeLine), false);
        LOGGER.info("[worldbox] {}", placeLine);
        LOGGER.info("[worldbox] {}", com.yumo233.worldbox.client.setup.PlacementConfirmHud.rectDebug());
        // G68 性能读数：同一机位对比正交开/关的帧时间和 FPS
        String perfLine = String.format(java.util.Locale.ROOT,
                "性能 fps=%d frameMs=%.2f", minecraft.getFps(), minecraft.getFrameTimeNs() / 1.0e6);
        source.sendSuccess(() -> Component.literal(perfLine), false);
        LOGGER.info("[worldbox] {}", perfLine);
        LOGGER.info("[worldbox] {}", FarDebugStats.lodReport());
        return 1;
    }

    // ------------------------------------------------------------------ ADR 0021 放置二次确认

    /** {@code /worldbox view place info}：预览态 + 城数/部落数 + 按钮包围盒（门禁靠这行读数）。 */
    private static int placeInfo(CommandSourceStack source) {
        String line = com.yumo233.worldbox.client.setup.PlacementInput.debugLine();
        String rects = com.yumo233.worldbox.client.setup.PlacementConfirmHud.rectDebug();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        LOGGER.info("[worldbox] {}", rects);
        return 1;
    }

    /** {@code /worldbox view place click x z}：与真实左键单击同一条路径，只挪预览不建城。 */
    private static int placeClick(CommandSourceStack source, int x, int z) {
        boolean taken = com.yumo233.worldbox.client.setup.PlacementInput.debugClick(x, z);
        String line = String.format(java.util.Locale.ROOT, "放置单击 x=%d z=%d 被接管=%s %s",
                x, z, taken, com.yumo233.worldbox.client.setup.PlacementInput.debugLine());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view place confirm}：与点「确定」按钮同一个出口，只有这一步才建城。 */
    private static int placeConfirm(CommandSourceStack source) {
        boolean sent = com.yumo233.worldbox.client.setup.PlacementInput.confirmPending();
        String line = "放置确定 已发包=" + sent + " " + com.yumo233.worldbox.client.setup.PlacementInput.debugLine();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view place cancel}：与取消按钮 / ESC / 右键短按同一个出口。 */
    private static int placeCancel(CommandSourceStack source) {
        boolean cancelled = com.yumo233.worldbox.client.setup.PlacementInput.cancelPreview();
        String line = "放置取消 撤了预览=" + cancelled + " " + com.yumo233.worldbox.client.setup.PlacementInput.debugLine();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view place aui [on|off]}：不带参数打当前状态；off = 强制走纯文字兜底。 */
    private static int placeAui(CommandSourceStack source, Boolean on) {
        if (on != null) {
            com.yumo233.worldbox.client.setup.PlacementConfirmHud.setAuiEnabled(on);
        }
        String line = "放置AUI 开关=" + (com.yumo233.worldbox.client.setup.PlacementConfirmHud.auiEnabled() ? "on" : "off")
                + " " + com.yumo233.worldbox.client.setup.PlacementConfirmHud.rectDebug();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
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

    // ------------------------------------------------------------------ item 121 拍照 / 标点

    /** 模式 / 标点 / 截图档口的当前状态（G264–G267 跑之前先敲一下确认在场）。 */
    private static int photoInfo(CommandSourceStack source) {
        com.yumo233.worldbox.client.photo.PinTarget pin = com.yumo233.worldbox.client.photo.PhotoPinClient.pin();
        String guard = com.yumo233.yumoai.core.YumoAiClient.photoGuardMessage();
        String line = String.format(java.util.Locale.ROOT,
                "拍照/标点：模式=%s 标点=%s 视觉模型=%s",
                com.yumo233.worldbox.client.photo.PhotoPinClient.mode(),
                pin == null ? "无" : pin.sentence(),
                guard == null ? "有" : "缺（" + guard + "）");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    private static int photoEnter(CommandSourceStack source) {
        com.yumo233.worldbox.client.photo.PhotoPinClient.commandEnter(
                com.yumo233.worldbox.client.photo.PhotoModeMachine.Mode.PHOTO);
        source.sendSuccess(() -> Component.literal("拍照模式：取景框已开，左键拍照 / 右键退出（命令口）"), false);
        return 1;
    }

    private static int photoExit(CommandSourceStack source) {
        com.yumo233.worldbox.client.photo.PhotoPinClient.commandExit();
        source.sendSuccess(() -> Component.literal("已退出模式并回聊天框（命令口）"), false);
        return 1;
    }

    /**
     * 左键的同一条路：GUI 坐标由命令给（沙盘 427x240 → 中心 213,120），采样 + 截图 + 发送。
     *
     * <p>{@code /api/call mc.runCommand} 打不进 AUI 按钮（AUI 鼠标读 GLFW 真光标，
     * 合成事件到不了），但左键本身只是「定一个光标位置 + 拍」——把位置从命令里给，
     * 后面走的还是 {@code beginShotAt} → {@code PhotoCapture} → {@code YumoAi.sendPhoto}。</p>
     */
    private static int photoShoot(CommandSourceStack source, double guiX, double guiY) {
        com.yumo233.worldbox.client.photo.PhotoPinClient.commandShoot(guiX, guiY);
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "拍照已排队：gui=(%.0f,%.0f)，等这一帧渲染完截图并发送", guiX, guiY)), false);
        return 1;
    }

    /** 左键的同一条路：在 (guiX, guiY) 所指地面落一个标点。 */
    private static int photoPin(CommandSourceStack source, double guiX, double guiY) {
        com.yumo233.worldbox.client.photo.PinTarget pin =
                com.yumo233.worldbox.client.photo.PhotoPinClient.commandPin(guiX, guiY);
        String line = pin == null
                ? String.format(java.util.Locale.ROOT, "标点没落到地面（gui=%.0f,%.0f）", guiX, guiY)
                : "标点已落：" + pin.sentence() + "（city=" + pin.cityId() + " owner=" + pin.polityId() + "）";
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    private static int photoPinClear(CommandSourceStack source) {
        com.yumo233.worldbox.client.photo.PhotoPinClient.commandClearPin();
        source.sendSuccess(() -> Component.literal("标点已清"), false);
        return 1;
    }

    /**
     * 标点的「下一轮发言自动带上」验证口：直接把这句话发给 AI（走 yumoai 的上下文提供者，
     * 坐标句是 {@code AdvisorClient.contextText()} 拼进去的），不等输入框点发送。
     *
     * <p>脚本点不了 AUI 的发送按钮（同上，读 GLFW 真光标），所以用这个口把「标点 + 一句话」
     * 这条链路跑通；聊天框里的回执照样是 yumoai 自己渲染的。</p>
     */
    private static int photoSay(CommandSourceStack source, String text) {
        com.yumo233.yumoai.YumoAi.chat(text, null);
        source.sendSuccess(() -> Component.literal("已发送：" + text), false);
        return 1;
    }

    /**
     * 把 yumoai 记下的最近一轮助手原文打到日志（OBSERVE 口：AUI 聊天框是重画的，
     * 不回读截图就拿不到「回答里有没有引用坐标/天数」的机器读数）。
     */
    private static int photoLast(CommandSourceStack source) {
        String answer = com.yumo233.yumoai.core.YumoAiSession.history().lastAssistant();
        String line = answer == null || answer.isEmpty() ? "（本轮还没有助手回复）" : answer;
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] 助手原文：{}", line);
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
