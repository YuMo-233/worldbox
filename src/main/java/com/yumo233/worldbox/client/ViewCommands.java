package com.yumo233.worldbox.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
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
                // ---- Item 64：鼠标 / 滚轮 / 拖拽的取证口子（合成事件进不了 GLFW，走同一套代码路径）
                .then(Commands.literal("mouse").executes(context -> mouse(context.getSource())))
                .then(Commands.literal("grab").executes(context -> grab(context.getSource())))
                .then(Commands.literal("pitch")
                        .then(Commands.argument("degrees",
                                        com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(-90.0D, 90.0D))
                                .executes(context -> pitch(context.getSource(),
                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "degrees")))))
                .then(Commands.literal("yaw")
                        .then(Commands.argument("degrees",
                                        com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(-180.0D, 180.0D))
                                .executes(context -> yaw(context.getSource(),
                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "degrees")))))
                .then(Commands.literal("wheel")
                        .then(Commands.literal("up")
                                .executes(context -> wheel(context.getSource(), 1.0D, 1))
                                .then(Commands.argument("steps",
                                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 64))
                                        .executes(context -> wheel(context.getSource(), 1.0D,
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "steps")))))
                        .then(Commands.literal("down")
                                .executes(context -> wheel(context.getSource(), -1.0D, 1))
                                .then(Commands.argument("steps",
                                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 64))
                                        .executes(context -> wheel(context.getSource(), -1.0D,
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "steps"))))))
                .then(Commands.literal("drag")
                        .then(Commands.literal("press")
                                .then(Commands.literal("left").executes(context -> dragPress(context.getSource(),
                                        org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT)))
                                .then(Commands.literal("right").executes(context -> dragPress(context.getSource(),
                                        org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT))))
                        .then(Commands.literal("move")
                                .then(Commands.argument("dx", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("dy", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> dragMove(context.getSource(),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dx"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dy"))))))
                        .then(Commands.literal("release").executes(context -> dragRelease(context.getSource())))
                        .then(Commands.literal("gesture")
                                .then(Commands.literal("left")
                                        .then(dragGestureArgs(org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT)))
                                .then(Commands.literal("right")
                                        .then(dragGestureArgs(org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT)))))
                .then(Commands.literal("click")
                        .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .executes(context -> click(context.getSource(),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                .then(Commands.literal("candidates").executes(context -> candidates(context.getSource())));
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

    // ------------------------------------------------------------------ Item 64 取证口子

    /** G71：鼠标抓没抓、在第几段、相机多高。 */
    private static int mouse(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean sandbox = minecraft.level != null
                && com.yumo233.worldbox.sandbox.SandboxDimension.isSandbox(minecraft.level);
        net.minecraft.client.Camera camera = minecraft.gameRenderer.getMainCamera();
        double pitch = Math.toDegrees(Math.asin(
                Math.max(-1.0D, Math.min(1.0D, -camera.getLookVector().y()))));
        double yaw = minecraft.player == null ? 0.0D : minecraft.player.getYRot();
        double cameraY = com.yumo233.worldbox.client.ui.SandboxCameraController.cameraHeight(minecraft);
        int seaLevel = SandboxParams.get().seaLevel();
        // G75 / G76 / G-lock 要证明「平移只动 XZ」「朝向一动不动」：
        // 位置与相机自带的角度一起打出来，脚本直接比数字
        double posX = camera.getPosition().x;
        double posZ = camera.getPosition().z;
        Float lockedYaw = com.yumo233.worldbox.client.ui.SandboxCameraController.lockedYaw();
        String line = String.format(java.util.Locale.ROOT,
                "鼠标 grabbed=%s sandbox=%s pitch=%.1f yaw=%.1f 相机高度=%.2f 离海平面=%.2f"
                        + " 相机XZ=(%.2f,%.2f) 相机角=(%.2f,%.2f) 锁定yaw=%s 拖动=%s 按着=%d 阈值=%.1f",
                minecraft.mouseHandler.isMouseGrabbed(), sandbox, pitch, yaw, cameraY, cameraY - seaLevel,
                posX, posZ, camera.getYRot(), camera.getXRot(),
                lockedYaw == null ? "none" : String.format(java.util.Locale.ROOT, "%.2f", lockedYaw),
                com.yumo233.worldbox.client.ui.SandboxInputHandler.dragging(),
                com.yumo233.worldbox.client.ui.SandboxInputHandler.pressedButton(),
                com.yumo233.worldbox.client.ui.CameraDragMath.CLICK_PIXEL_THRESHOLD);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

        /** G71：让原版去抓一次鼠标，验沙盘里被 mixin 拦住（{@code grabbed} 仍是 {@code false}）。 */
    private static int grab(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.mouseHandler.grabMouse();
        String line = String.format(java.util.Locale.ROOT,
                "抓取测试 调 grabMouse() 之后 grabbed=%s", minecraft.mouseHandler.isMouseGrabbed());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * G-lock：直接改一次玩家俯仰，等于「原版抬头低头 / 别的 mixin 写 pitch」想动朝向。
     * 沙盘里下一帧会被 {@code SandboxCameraController} 按回 90°（俯瞰、近景都一样）。
     */
    private static int pitch(CommandSourceStack source, double degrees) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            source.sendFailure(Component.literal("没有玩家"));
            return 0;
        }
        float before = minecraft.player.getXRot();
        minecraft.player.setXRot((float) degrees);
        minecraft.player.xRotO = (float) degrees;
        String line = String.format(java.util.Locale.ROOT,
                "俯仰写入 pitch %.1f → %.1f（沙盘里下一帧必须被按回 %.1f）",
                before, minecraft.player.getXRot(),
                com.yumo233.worldbox.client.ui.SandboxCameraController.LOCKED_PITCH);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** G-lock：直接改一次玩家 yaw，验「沙盘里任何路径都改不动朝向」。 */
    private static int yaw(CommandSourceStack source, double degrees) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            source.sendFailure(Component.literal("没有玩家"));
            return 0;
        }
        float before = minecraft.player.getYRot();
        minecraft.player.setYRot((float) degrees);
        minecraft.player.yRotO = (float) degrees;
        Float locked = com.yumo233.worldbox.client.ui.SandboxCameraController.lockedYaw();
        String line = String.format(java.util.Locale.ROOT,
                "朝向写入 yaw %.1f → %.1f（锁定值=%s，沙盘里下一帧必须变回锁定值）",
                before, minecraft.player.getYRot(),
                locked == null ? "none" : String.format(java.util.Locale.ROOT, "%.1f", locked));
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** G73 / G74：按同一套滚轮路径连滚 n 格（每一步 {@code scrollStep} 自己写「相机高度」日志）。 */
    private static int wheel(CommandSourceStack source, double direction, int steps) {
        double before = com.yumo233.worldbox.client.ui.SandboxCameraController.cameraHeight(Minecraft.getInstance());
        for (int i = 0; i < steps; i++) {
            com.yumo233.worldbox.client.ui.SandboxCameraController.scrollStep(direction);
        }
        double after = com.yumo233.worldbox.client.ui.SandboxCameraController.cameraHeight(Minecraft.getInstance());
        String line = String.format(java.util.Locale.ROOT,
                "滚轮 dir=%.0f steps=%d 相机高度 %.2f → %.2f fov=%.2f",
                Math.signum(direction), steps, before, after, (double) Minecraft.getInstance().options.fov().get());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    private static int dragPress(CommandSourceStack source, int button) {
        com.yumo233.worldbox.client.ui.SandboxInputHandler.debugPress(button);
        source.sendSuccess(() -> Component.literal("拖拽模拟：按下 " + button), false);
        return 1;
    }

    private static int dragMove(CommandSourceStack source, double dx, double dy) {
        com.yumo233.worldbox.client.ui.SandboxInputHandler.debugMove(dx, dy);
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "拖拽模拟：移动 dx=%.1f dy=%.1f", dx, dy)), false);
        return 1;
    }

    private static int dragRelease(CommandSourceStack source) {
        double moved = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugRelease();
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "拖拽模拟：松开，位移 %.1f px", moved)), false);
        return 1;
    }

    /** 一次完整的按下-拖动-松开（G75 / G76 用）。 */
    private static int dragGesture(CommandSourceStack source, int button, double dx, double dy) {
        com.yumo233.worldbox.client.ui.SandboxInputHandler.debugPress(button);
        com.yumo233.worldbox.client.ui.SandboxInputHandler.debugMove(dx, dy);
        double moved = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugRelease();
        String line = String.format(java.util.Locale.ROOT,
                "拖拽模拟：%s dx=%.1f dy=%.1f 位移=%.1f px",
                button == org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT ? "左键" : "右键", dx, dy, moved);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** G77：在指定屏幕坐标（GUI 像素）走一次左键单击的点城路径。 */
    private static int click(CommandSourceStack source, double x, double y) {
        com.yumo233.worldbox.client.ui.SandboxInputHandler.debugClickAt(x, y);
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "点击模拟：gui=(%.1f,%.1f)", x, y)), false);
        return 1;
    }

    /** G77：把每座城 / 每支军队的屏幕坐标打出来，脚本照这个坐标点。 */
    private static int candidates(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        com.yumo233.worldbox.net.SimSnapshot snapshot = com.yumo233.worldbox.client.ui.SimClientState.snapshot();
        if (snapshot == null) {
            source.sendSuccess(() -> Component.literal("候选：还没有快照"), false);
            return 0;
        }
        com.yumo233.worldbox.client.ui.ScreenProjector.Camera camera =
                com.yumo233.worldbox.client.ui.SandboxInputHandler.camera(minecraft);
        java.util.List<com.yumo233.worldbox.client.ui.ScreenProjector.Candidate> candidates =
                com.yumo233.worldbox.client.ui.SandboxInputHandler.pickCandidates(snapshot, camera);
        String line = String.format(java.util.Locale.ROOT,
                "候选 共 %d 个（城 %d / 军队 %d）halfHeight=%.2f",
                candidates.size(), snapshot.cities().size(), snapshot.armies().size(),
                camera.orthoHalfHeight());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        for (com.yumo233.worldbox.client.ui.ScreenProjector.Candidate candidate : candidates) {
            String row = String.format(java.util.Locale.ROOT, "候选 %s:%d screen=(%.2f,%.2f)",
                    candidate.kind() == com.yumo233.worldbox.net.SimSnapshot.SELECT_CITY ? "city" : "army",
                    candidate.id(), candidate.projected().screenX(), candidate.projected().screenY());
            LOGGER.info("[worldbox] {}", row);
        }
        return 1;
    }

    /** {@code view drag gesture <left|right> <dx> <dy>} 的参数链。 */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, Double> dragGestureArgs(
            int button) {
        return Commands.argument("dx", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                .then(Commands.argument("dy", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                        .executes(context -> dragGesture(context.getSource(), button,
                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dx"),
                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dy"))));
    }
}
