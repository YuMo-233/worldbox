package com.yumo233.worldbox.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.client.audio.WaterfallAudioCommands;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.postfx.PostFxState;
import com.yumo233.worldbox.client.render.FarSpriteRenderer;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.render.TreeSiteStore;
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
                // item167：像素档位只读读数（档位名 / vhh / 画布宽高 / 一格投影像素数），G-D 直接 grep 这一行
                .then(Commands.literal("pixel").executes(context -> pixel(context.getSource())))
                // Item 225：设置要标注的灾害区域，渲染器每帧把它投影成屏幕矩形打 [disaster-region]
                // （判据读 screen_rect 当采样区，不再写死坐标）。clear 清掉。
                .then(Commands.literal("disaster-region")
                        .then(Commands.literal("clear")
                                .executes(context -> disasterRegionClear(context.getSource())))
                        .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("radius", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("kind", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .executes(context -> disasterRegion(context.getSource(),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "z"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "radius"),
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "kind"))))))))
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
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "dy")))))))
                .then(Commands.literal("area")
                        .then(Commands.literal("start")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> areaDrag(context.getSource(), "start",
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                        .then(Commands.literal("move")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> areaDrag(context.getSource(), "move",
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                        .then(Commands.literal("end")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .executes(context -> areaDrag(context.getSource(), "end",
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "x"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(context, "y"))))))
                        .then(Commands.literal("cancel")
                                .executes(context -> areaDrag(context.getSource(), "cancel", 0.0D, 0.0D)))))
                .then(Commands.literal("logdrag")
                        .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                .then(Commands.argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("dx", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .then(Commands.argument("dy", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .executes(context -> logDrag(context.getSource(),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "y"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "dx"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "dy"))))))))
                .then(Commands.literal("seldrag")
                        .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                .then(Commands.argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("dx", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .then(Commands.argument("dy", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .executes(context -> selDrag(context.getSource(),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "y"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "dx"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "dy"))))))))
                .then(Commands.literal("logresize")
                        .then(Commands.argument("rows", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                                .executes(context -> logResize(context.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "rows"))))
                        .then(Commands.literal("drag")
                                .then(Commands.argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .then(Commands.argument("dy", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .executes(context -> logResizeDrag(context.getSource(),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "y"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "dy"))))))))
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
                // Item 384 Phase A：俯瞰画面质感的开关（同一次运行里切换、同机位重拍对照图）。
                .then(Commands.literal("fx")
                        .then(Commands.literal("parallax")
                                .then(Commands.literal("off").executes(context -> fxParallax(context.getSource(), 0.0)))
                                .then(Commands.argument("value",
                                                com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0.0, 0.002))
                                        .executes(context -> fxParallax(context.getSource(),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(
                                                        context, "value")))))
                        .then(Commands.literal("water")
                                .then(Commands.literal("ripple")
                                        .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "ripple", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "ripple", false))))
                                .then(Commands.literal("depth")
                                        .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "depth", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "depth", false))))
                                .then(Commands.literal("waterfall")
                                        .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "waterfall", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "waterfall", false))))
                                .then(Commands.literal("waterfall-particles")
                                        .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "waterfall-particles", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "waterfall-particles", false))))
                                .then(Commands.literal("foam")
                                        .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "foam", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "foam", false)))))
                        // Item 522：LOD 水面材质总开关（对照组拍「关水材质」用，默认开）。
                        .then(Commands.literal("lodwater")
                                .then(Commands.literal("on").executes(context -> fxToggle(context.getSource(), "lodwater", true)))
                                .then(Commands.literal("off").executes(context -> fxToggle(context.getSource(), "lodwater", false))))
                        .then(Commands.literal("quality")
                                .then(Commands.literal("low").executes(context -> fxQuality(context.getSource(), ViewFx.QUALITY_LOW)))
                                .then(Commands.literal("mid").executes(context -> fxQuality(context.getSource(), ViewFx.QUALITY_MID)))
                                .then(Commands.literal("high").executes(context -> fxQuality(context.getSource(), ViewFx.QUALITY_HIGH))))
                        .then(Commands.literal("status").executes(context -> fxStatus(context.getSource())))
                        // 后期总开关（场景对照组用，默认开）：关=整帧不画后期链。
                        .then(Commands.literal("postfx")
                                .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "post", true)))
                                .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "post", false))))
                        // 诊断探针：整帧染洋红，判定后期输出有没有真的上屏。拍完立刻关。
                        .then(Commands.literal("probe")
                                .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "probe", true)))
                                .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "probe", false))))
                        .then(Commands.literal("atmos")
                                .then(Commands.literal("haze")
                                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "haze", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "haze", false))))
                                .then(Commands.literal("cloud")
                                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "cloud", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "cloud", false))))
                                .then(Commands.literal("tint")
                                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "tint", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "tint", false)))))
                        .then(Commands.literal("post")
                                .then(Commands.literal("tonemap")
                                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "tonemap", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "tonemap", false))))
                                .then(Commands.literal("dof")
                                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "dof", true)))
                                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "dof", false)))))
                        .then(fxParticlesNode())
                        .then(Commands.literal("rays")
                                .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "rays", true)))
                                .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "rays", false))))
                        .then(Commands.literal("shock")
                                .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "shock", true)))
                                .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "shock", false)))
                                .then(Commands.literal("auto").executes(context -> { ViewFx.setShockTestAuto(); return 1; }))))
                .then(Commands.literal("fade").executes(context -> fade(context.getSource())))
                // Item 220：把「鼠标怼在 +N 角标上」这件事直接投给吃鼠标的同一个判定。
                // 云端 Xvfb 里没有真鼠标（坐标恒在窗口外），悬停必须有一个真投递的入口，
                // 否则「+N 能展开名单」这条在云端永远验不到。点 = 设备像素坐标。
                .then(Commands.literal("probe")
                        .then(Commands.literal("x")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .executes(context -> probe(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "x"),
                                                        IntegerArgumentType.getInteger(context, "y"))))))
                        .then(Commands.literal("off").executes(context -> probeOff(context.getSource())))
                        // 把鼠标挪开（不落回冻住的真鼠标位置）：折叠帧 / 关闭帧靠它
                        .then(Commands.literal("park").executes(context -> probePark(context.getSource()))))
                // Item 245：上帝面板的悬停名也需要一个真投递的入口（云端鼠标是冻的）。
                // 坐标是 GUI 逻辑像素 —— 跟面板命中框、版式同一套单位，不是设备像素。
                .then(Commands.literal("godhover")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .executes(context -> godHover(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "x"),
                                                IntegerArgumentType.getInteger(context, "y")))))
                        .then(Commands.literal("off")
                                .executes(context -> godHoverOff(context.getSource()))))
                // Item 412：HUD 控制条 / 倍速芯片的悬停说明也要一个真投递口 —— 云端 Xvfb 真鼠标是冻的，
                // 没有它「压在控制条上才出说明」这条永远验不到。坐标是 GUI 逻辑像素。
                .then(Commands.literal("ctlhover")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .executes(context -> ctlHover(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "x"),
                                                IntegerArgumentType.getInteger(context, "y")))))
                        .then(Commands.literal("off")
                                .executes(context -> ctlHoverOff(context.getSource()))))
                // Item 299：上帝能力瞄准态的取数 / 投递口。落点必须是光标射线算出来的，
                // 云端 Xvfb 没有真鼠标，需要一个真投递的入口（点 = GUI 逻辑像素）。
                .then(Commands.literal("aim")
                        .then(Commands.literal("status")
                                .executes(context -> aimStatus(context.getSource())))
                        .then(Commands.literal("cursor")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .executes(context -> aimCursor(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "x"),
                                                        IntegerArgumentType.getInteger(context, "y")))))
                                .then(Commands.literal("off")
                                        .executes(context -> aimCursorOff(context.getSource()))))
                        // 按 GLFW 键号投一次短按（走真手势状态机）：云端只有左键入口，右键取消用它
                        .then(Commands.literal("tap")
                                .then(Commands.argument("button", IntegerArgumentType.integer())
                                        .executes(context -> aimTap(context.getSource(),
                                            IntegerArgumentType.getInteger(context, "button"), -1, -1))
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .executes(context -> aimTap(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "button"),
                                                                IntegerArgumentType.getInteger(context, "x"),
                                                                IntegerArgumentType.getInteger(context, "y")))))))
                        // Item 708：长按取证口。云端只有左键入口，「按住不放」只能走真产品逻辑
                        // 的两个入口（GodAim.press / release），中间等一会儿再 release 就是长按。
                        .then(Commands.literal("hold")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("ms", IntegerArgumentType.integer(0))
                                                        .executes(context -> aimHold(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "x"),
                                                                IntegerArgumentType.getInteger(context, "y"),
                                                                IntegerArgumentType.getInteger(context, "ms")))))))
                        .then(Commands.literal("release")
                                .executes(context -> aimRelease(context.getSource()))))
                // Item 295：把一次左键（GUI 坐标）投给上帝面板 —— 云端注入的坐标到不了 AUI 的监听器，
                // 而门禁要验「近景点失败出不出回话」，只能走真人左键调的那个函数（GodPanel.tap）。
                .then(Commands.literal("godtap")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .executes(context -> godTap(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "x"),
                                                IntegerArgumentType.getInteger(context, "y"))))))
                // Item 409：底部收纳条调试口 —— 固定钮开关（旧场景兼容 / 门禁）、减少动效开关、停靠读数。
                .then(Commands.literal("godpin")
                        .then(Commands.literal("on")
                                .executes(context -> godPin(context.getSource(), true)))
                        .then(Commands.literal("off")
                                .executes(context -> godPin(context.getSource(), false))))
                .then(Commands.literal("godmotion")
                        .then(Commands.literal("on")
                                .executes(context -> godMotion(context.getSource(), true)))
                        .then(Commands.literal("off")
                                .executes(context -> godMotion(context.getSource(), false))))
                .then(Commands.literal("goddock")
                        .executes(context -> godDockStatus(context.getSource())))
                // Item 409：键盘焦点链路的可注入入口（键 P / Enter / 空格调的是同两个方法）。
                .then(Commands.literal("godfocus")
                        .executes(context -> godFocus(context.getSource())))
                .then(Commands.literal("godfocusact")
                        .executes(context -> godFocusActivate(context.getSource())))
                // Item 104 战争可视化只读诊断（G168–G172 取证用）
                .then(Commands.literal("war")
                        .executes(context -> war(context.getSource()))
                        // 取证开关：钉住血迹/火焰的衰减时钟，同机位连拍两帧 alpha 才一致（z-fight 判据用）
                        .then(Commands.literal("freeze")
                                .executes(context -> warFreeze(context.getSource(), null))
                                .then(Commands.literal("on").executes(context -> warFreeze(context.getSource(), true)))
                                .then(Commands.literal("off").executes(context -> warFreeze(context.getSource(), false)))))
                // Item 332：远景树精灵层的读数口 —— 数的是客户端手里那张真实树位置表
                .then(Commands.literal("trees")
                        .executes(context -> treesAll(context.getSource()))
                        .then(Commands.literal("count")
                                .then(Commands.argument("tag",
                                                com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .then(Commands.argument("x0", IntegerArgumentType.integer())
                                                .then(Commands.argument("z0", IntegerArgumentType.integer())
                                                        .then(Commands.argument("x1", IntegerArgumentType.integer())
                                                                .then(Commands.argument("z1", IntegerArgumentType.integer())
                                                                        .executes(context -> trees(context.getSource(),
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(
                                                                                        context, "tag"),
                                                                                IntegerArgumentType.getInteger(context, "x0"),
                                                                                IntegerArgumentType.getInteger(context, "z0"),
                                                                                IntegerArgumentType.getInteger(context, "x1"),
                                                                                IntegerArgumentType.getInteger(context, "z1"))))))))))
                // Item 218 地图图层：王国色（默认）/ 联盟 / 战争。客户端状态，切完下一帧重建疆域几何。
                .then(Commands.literal("maplayer")
                        .executes(context -> mapLayer(context.getSource(), null))
                        .then(Commands.literal("kingdom")
                                .executes(context -> mapLayer(context.getSource(),
                                        com.yumo233.worldbox.client.ui.MapLayerMode.KINGDOM)))
                        .then(Commands.literal("alliance")
                                .executes(context -> mapLayer(context.getSource(),
                                        com.yumo233.worldbox.client.ui.MapLayerMode.ALLIANCE)))
                        .then(Commands.literal("war")
                                .executes(context -> mapLayer(context.getSource(),
                                        com.yumo233.worldbox.client.ui.MapLayerMode.WAR)))
                        .then(Commands.literal("strategic")
                                .executes(context -> mapLayer(context.getSource(),
                                        com.yumo233.worldbox.client.ui.MapLayerMode.STRATEGIC)))
                        .then(Commands.literal("cycle").executes(context -> mapLayerCycle(context.getSource()))))
                // Item 308 色盲辅助：不靠色相、只靠线型分辨疆域。不带参数只报当前状态。
                .then(Commands.literal("colorblind")
                        .executes(context -> colorBlindAid(context.getSource(), null))
                        .then(Commands.literal("on")
                                .executes(context -> colorBlindAid(context.getSource(), true)))
                        .then(Commands.literal("off")
                                .executes(context -> colorBlindAid(context.getSource(), false))));
        // G211-7：居民实体皮肤来源（只有在渲染线程那侧才拿得到 SkinManager，所以是客户端命令）
        var root = event.getDispatcher().getRoot();
        CommandNode<CommandSourceStack> server = root.getChild("worldbox");
        if (server != null) {
            // 客户端命令树里已经有服务端那棵 /worldbox：只往上挂 view / debug 子节点，
            // 别整棵 register（同名根会把服务端的 enter/sim/build 全顶掉）。
            if (server.getChild("view") == null) {
                server.addChild(view.build());
            }
            CommandNode<CommandSourceStack> debugNode = server.getChild("debug");
            if (debugNode == null) {
                server.addChild(Commands.literal("debug").then(skinNode())
                        .then(WaterfallAudioCommands.node()).build());
            } else {
                // 服务端已经注册了 /worldbox debug（item 324 把 pixel / sprite 收进去之后），
                // 这时只能往上补挂 skin / audio（各自独立判断，缺哪个补哪个），
                // 否则同名 addChild 会把服务端那棵 debug 顶掉。
                if (debugNode.getChild("skin") == null) {
                    debugNode.addChild(skinNode().build());
                }
                if (debugNode.getChild("audio") == null) {
                    debugNode.addChild(WaterfallAudioCommands.node().build());
                }
            }
            return;
        }
        event.getDispatcher().register(Commands.literal("worldbox").then(view)
                .then(Commands.literal("debug").then(skinNode())
                        .then(WaterfallAudioCommands.node()))
                .then(com.yumo233.worldbox.client.ui.Probe296.build()));
        return;
    }

    /**
     * {@code /worldbox debug skin <residentId>} 的字面量子树。
     *
     * <p>单独抽成 builder，是为了上面那处「服务端已有 debug 节点、客户端补挂 skin」能复用同一份定义，
     * 不写两份。</p>
     */
    private static LiteralArgumentBuilder<CommandSourceStack> skinNode() {
        return Commands.literal("skin")
                .then(Commands.argument("residentId",
                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(0))
                        .executes(context -> skin(context.getSource(),
                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(
                                        context, "residentId"))));
    }

    /**
     * {@code /worldbox debug skin <residentId>}：这个居民现在穿谁的皮肤（G211-7 门禁读数）。
     *
     * <p>打印 {@code skin=<贴图路径> real=<有没有拿到正版皮肤> slim=<手臂模型> 属主=<uuid>}。
     * {@code real=false} 不一定是错的：皮肤缓存是异步加载的，进世界第一秒查不到属正常；
     * 离线 UUID 会一直是 false（查不到正版皮，落原版默认皮）。</p>
     *
     * <p>只认客户端视野里已经在的实体——没在视野里时没有任何皮肤可查，报一行提示而不是编一个读数。</p>
     */
    private static int skin(CommandSourceStack source, int residentId) {
        Minecraft minecraft = Minecraft.getInstance();
        String ownerUuid = null;
        if (minecraft.level != null) {
            for (net.minecraft.world.entity.Entity entity : minecraft.level.entitiesForRendering()) {
                if (entity instanceof com.yumo233.worldbox.entity.AbstractResident resident
                        && resident.getResidentId() == residentId) {
                    ownerUuid = resident.getOwnerUuid();
                    break;
                }
            }
        }
        String line;
        if (ownerUuid == null) {
            line = "居民 #" + residentId + " 不在客户端视野里（走到看得见他的地方再敲一次）";
        } else {
            line = com.yumo233.worldbox.client.render.ResidentSkin.describeLine(
                    "#" + residentId, com.yumo233.worldbox.client.render.ResidentSkin.skin(ownerUuid));
        }
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] skin {}", line);
        return ownerUuid == null ? 0 : 1;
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
     * {@code /worldbox view probe x <x> <y>}：把「鼠标现在在屏幕 (x,y)」这一件事投给名牌的悬停判定。
     *
     * <p>坐标是<b>设备像素</b>（= GUI 像素 × GUI 缩放），与名牌诊断行里的牌面矩形、{@code +N} 角标
     * 矩形同一套单位，所以场景脚本拿到读数就能直接怼上去，不用换算。它喂的是
     * {@link com.yumo233.worldbox.client.ui.NameplateRenderer#pickAllyBadge} —— 和真鼠标同一条判定，
     * 不是另一套坐标系；真鼠标活着时仍然优先（只在没有真鼠标的人机里才走它）。</p>
     */
    private static int probe(CommandSourceStack source, int x, int y) {
        com.yumo233.worldbox.client.ui.NameplateHover.probe("x", x, y);
        String line = "名牌悬停靶子 点=" + x + "," + y + " 来源="
                + com.yumo233.worldbox.client.ui.NameplateHover.source();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view probe park}：把鼠标挪到不压任何 +N 角标的地方（折叠帧 / 关闭帧用）。 */
    private static int probePark(CommandSourceStack source) {
        com.yumo233.worldbox.client.ui.NameplateHover.parkPointer();
        String line = "名牌悬停靶子 已挪开 来源="
                + com.yumo233.worldbox.client.ui.NameplateHover.source();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view probe off}：收掉靶子（回到真鼠标 / 不展开）。 */
    private static int probeOff(CommandSourceStack source) {
        com.yumo233.worldbox.client.ui.NameplateHover.clearProbe();
        String line = "名牌悬停靶子 已收掉 来源="
                + com.yumo233.worldbox.client.ui.NameplateHover.source();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * {@code /worldbox view godhover <x> <y>}：把「指针在 GUI (x,y)」投给上帝面板的悬停判定。
     *
     * <p>坐标是 <b>GUI 逻辑像素</b>（面板缓存的命中框、版式同一套单位），喂的是
     * {@link com.yumo233.worldbox.client.ui.GodPanel#probeHover}，走的仍然是
     * {@code SetupHitTest.hit} 那条真路径，不是另建一套判定。</p>
     */
    private static int godHover(CommandSourceStack source, int x, int y) {
        boolean attached = com.yumo233.worldbox.client.ui.GodPanel.probeHover(x, y);
        String line = "上帝悬停靶子 点=" + x + "," + y + " 面板=" + (attached ? "在" : "不在");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * {@code /worldbox view ctlhover <x> <y>}：把「指针在 GUI (x,y)」投给 HUD 控制条 / 倍速芯片的悬停判定（Item 412）。
     *
     * <p>坐标是 GUI 逻辑像素，喂的是 {@link com.yumo233.worldbox.client.ui.AuiHud#probeHover}，
     * 走的仍是 {@code SetupHitTest.hit} 那条真路径（和 updateControlHint 用同一份命中框）。</p>
     */
    private static int ctlHover(CommandSourceStack source, int x, int y) {
        boolean attached = com.yumo233.worldbox.client.ui.AuiHud.probeHover(x, y);
        String line = "控制条悬停靶子 点=" + x + "," + y + " 文档=" + (attached ? "在" : "不在");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view ctlhover off}：收掉控制条悬停靶子（回到真鼠标）。 */
    private static int ctlHoverOff(CommandSourceStack source) {
        com.yumo233.worldbox.client.ui.AuiHud.clearHoverProbe();
        String line = "控制条悬停靶子 已收掉";
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godhover off}：收掉靶子（回到真鼠标）。 */
    private static int godHoverOff(CommandSourceStack source) {
        com.yumo233.worldbox.client.ui.GodPanel.clearHoverProbe();
        String line = "上帝悬停靶子 已收掉";
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view aim status}：瞄准态读数（判据读这一条，别去读画面）。 */
    private static int aimStatus(CommandSourceStack source) {
        String line = "瞄准态 " + com.yumo233.worldbox.client.ui.GodAim.status();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godtap <x> <y>}：GUI 坐标的一次左键，走的就是真人左键那条命中与分派。 */
    private static int godTap(CommandSourceStack source, int x, int y) {
        boolean hit = com.yumo233.worldbox.client.ui.GodPanel.tap(x, y);
        String line = "上帝点按 点=" + x + "," + y + " 命中=" + (hit ? 1 : 0);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godpin on|off}：钉住 / 解除固定（旧视觉门禁兼容用）。 */
    private static int godPin(CommandSourceStack source, boolean pinned) {
        com.yumo233.worldbox.client.ui.GodPanel.setDockPinned(pinned);
        String line = "上帝停靠 固定=" + (pinned ? 1 : 0);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godmotion on|off}：减少动效开关（off = 状态瞬切）。 */
    private static int godMotion(CommandSourceStack source, boolean enabled) {
        com.yumo233.worldbox.client.ui.GodPanel.setDockMotion(enabled);
        String line = "上帝停靠 动效=" + (enabled ? "开" : "关");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view goddock}：停靠状态读数（州门禁读这一行）。 */
    private static int godDockStatus(CommandSourceStack source) {
        String line = com.yumo233.worldbox.client.ui.GodPanel.dockDebug();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godfocus}：等价按一次 P（打开/关闭固定钮键盘焦点）。 */
    private static int godFocus(CommandSourceStack source) {
        boolean changed = com.yumo233.worldbox.client.ui.GodPanel.toggleDockFocus();
        String line = "上帝停靠 焦点切换=" + (changed ? 1 : 0);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view godfocusact}：等价在固定钮焦点上按 Enter / 空格。 */
    private static int godFocusActivate(CommandSourceStack source) {
        boolean changed = com.yumo233.worldbox.client.ui.GodPanel.dockFocusActivate();
        String line = "上帝停靠 焦点激活=" + (changed ? 1 : 0);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view aim cursor <x> <y>}：把瞄准态的光标钉在 GUI (x,y)（云端没有真鼠标）。 */
    private static int aimCursor(CommandSourceStack source, int x, int y) {
        com.yumo233.worldbox.client.ui.GodAim.setPointer(x, y);
        String line = "瞄准态 光标 钉在=" + x + "," + y;
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view aim cursor off}：收掉注入的光标（回到真鼠标）。 */
    private static int aimCursorOff(CommandSourceStack source) {
        com.yumo233.worldbox.client.ui.GodAim.clearPointer();
        String line = "瞄准态 光标 已收掉（回到真鼠标）";
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * {@code /worldbox view aim tap <button> [<x> <y>]}：只给 button 时点取屏幕中心（云端脚本常用），
     * 落点仍由光标射线算，服务端照常复核。
     *
     * <p>{@code button} 是 GLFW 键号（左 0 / 右 1）。云端脚手架的 {@code /api/input/tap} 只有左键，
     * 瞄准态的「右键取消」在脚本那头按不出来，所以用这个口子——它进的是和真人右键<b>同一个</b>
     * {@code finishGesture} → {@code GodAim#tap} 分支。</p>
     */
    private static int aimTap(CommandSourceStack source, int button, int x, int y) {
        Minecraft minecraft = Minecraft.getInstance();
        if (x < 0 || y < 0) {
            x = minecraft.getWindow().getGuiScaledWidth() / 2;
            y = minecraft.getWindow().getGuiScaledHeight() / 2;
        }
        boolean taken = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugTapButton(button, x, y);
        String line = "瞄准态 短按 button=" + button + " 点=" + x + "," + y + " 被接管=" + taken;
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * Item 708：{@code /worldbox view aim hold <x> <y> <ms>} —— 模拟一次<b>按住</b>：
     * 落第一下，{@code ms} 毫秒后松手。云端没有真鼠标，长按只能这样测；它进的就是真人
     * 鼠标按下的<b>同一个</b> {@link com.yumo233.worldbox.client.ui.GodAim#press} 分支，
     * 松开走 {@link com.yumo233.worldbox.client.ui.GodAim#release}，中间那 {@code ms} 毫秒
     * 渲染帧会各自问一次「要不要再落」，正好把判定里的阈值 / 节流都跑出来。
     */
    private static int aimHold(CommandSourceStack source, int x, int y, int ms) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean taken = com.yumo233.worldbox.client.ui.GodAim.press(minecraft, x, y, 0);
        // 不在这里睡：命令跑在主线程上，睡满这一对命令间隔的工夫渲染帧会停，判定就测不到了。
        // 调用方（门禁脚本）要按住多久，自己 sleep 之后调 {@code aim release} 收尾。
        String line = "瞄准态 按下 点=" + x + "," + y + " 按住=" + ms + "ms 被接管=" + taken
                + " 按住中=" + com.yumo233.worldbox.client.ui.GodAim.holding();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** Item 708：{@code /worldbox view aim release} —— 松手（长按取证收尾用）。 */
    private static int aimRelease(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean held = com.yumo233.worldbox.client.ui.GodAim.release(minecraft, -1, -1, 0);
        String line = "瞄准态 松开 被接管=" + held + " 次数=" + com.yumo233.worldbox.client.ui.GodAim.fires();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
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

    /** {@code /worldbox view drag area start|move|end|cancel}：驱动真实圈地拖框状态机（GUI 逻辑像素）。 */
    private static int areaDrag(CommandSourceStack source, String step, double x, double y) {
        boolean handled;
        String line;
        if ("start".equalsIgnoreCase(step)) {
            handled = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugAreaDragStart(x, y);
            line = String.format(java.util.Locale.ROOT,
                    "圈选调试 步骤=start 屏幕=(%.1f,%.1f) 被接管=%s", x, y, handled);
        } else if ("move".equalsIgnoreCase(step)) {
            handled = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugAreaDragMove(x, y);
            line = String.format(java.util.Locale.ROOT,
                    "圈选调试 步骤=move 屏幕=(%.1f,%.1f) 拖动中=%s", x, y, handled);
        } else if ("end".equalsIgnoreCase(step)) {
            int[] before = com.yumo233.worldbox.client.chat.WorldInfoSource.area();
            handled = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugAreaDragEnd(x, y);
            int[] after = com.yumo233.worldbox.client.chat.WorldInfoSource.area();
            String areaText = after == null ? "-"
                    : String.format(java.util.Locale.ROOT, "(%d,%d)-(%d,%d)", after[0], after[1], after[2], after[3]);
            line = String.format(java.util.Locale.ROOT,
                    "圈选调试 步骤=end 屏幕=(%.1f,%.1f) 拖动中=%s 区域=%s 前后变化=%s",
                    x, y, handled, areaText, java.util.Arrays.equals(before, after) ? "否" : "是");
        } else if ("cancel".equalsIgnoreCase(step)) {
            handled = com.yumo233.worldbox.client.ui.SandboxInputHandler.debugAreaDragCancel();
            line = String.format(java.util.Locale.ROOT, "圈选调试 步骤=cancel 被接管=%s", handled);
        } else {
            line = "圈选调试 未知步骤=" + step;
        }
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /**
     * 事件日志拖动调试口（item372）：走产品同一条拖动状态机 —— 按下 (x,y) → 移到 (x+dx,y+dy) → 松手。
     *
     * <p>云端没有真鼠标，这条等价于一次真实的按住拖动；坐标是真实 GUI 像素。</p>
     */
    private static int logDrag(CommandSourceStack source, int x, int y, int dx, int dy) {
        String line = com.yumo233.worldbox.client.ui.EventLogPanel.debugDrag(x, y, dx, dy);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * 选中信息面板拖动调试口（Item 372 评论 e4958）：走产品同一条拖动状态机 ——
     * 按下 (x,y) → 移到 (x+dx,y+dy) → 松手落盘。坐标是真实 GUI 像素。
     */
    private static int selDrag(CommandSourceStack source, int x, int y, int dx, int dy) {
        String line = com.yumo233.worldbox.client.ui.SelectionPanel.debugDrag(x, y, dx, dy);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * 事件日志高度调试口（Item 372 评论 e5002）：直接设行数，仍走产品同一条夹边与落盘。
     * 行数为整数；实际落在 [3, 视口-60] 内。
     */
    private static int logResize(CommandSourceStack source, int rows) {
        String line = com.yumo233.worldbox.client.ui.EventLogPanel.debugResize(rows);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * 事件日志高度拖动调试口（Item 372 评论 e5002）：走产品同一条高度状态机 ——
     * 按下底部热区 (x,y) → 移到 (x,y+dy) → 松手落盘。坐标是真实 GUI 像素。
     */
    private static int logResizeDrag(CommandSourceStack source, int x, int y, int dy) {
        String line = com.yumo233.worldbox.client.ui.EventLogPanel.debugResizeDrag(x, y, dy);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * 像素档位只读读数（item167 门禁 D）：档位名 / vhh / 画布宽高 / 一格投影像素数 / 平滑采样与精灵开关。
     *
     * <p>渲染线程每帧把读数塞进 {@link SandboxPixelRenderer#readout()}，这里只负责打出来。
     * 客户端命令在渲染线程（GLFW 主循环）上收到，所以云端场景脚本也能用
     * {@code /worldbox view pixel} 读档位，不用看图。</p>
     */
    private static int pixel(CommandSourceStack source) {
        SandboxPixelRenderer.Readout readout = SandboxPixelRenderer.readout();
        if (readout == null) {
            String line = "像素档位 未渲染（像素管线还没跑过，或已用 -Dworldbox.sandboxPixelLook.off 关掉）";
            source.sendSuccess(() -> Component.literal(line), false);
            LOGGER.info("[worldbox] {}", line);
            return 0;
        }
        String line = readout.describe();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 0;
    }

    /** {@code /worldbox view disaster-region clear}：清掉灾害区域标注。 */
    private static int disasterRegionClear(CommandSourceStack source) {
        SandboxPixelRenderer.clearDisasterRegion();
        source.sendSuccess(() -> Component.literal("灾害区域标注已清"), false);
        return 0;
    }

    /** {@code /worldbox view disaster-region <x> <z> <r> <kind>}：设置要投影成屏幕矩形的灾害区域。 */
    private static int disasterRegion(CommandSourceStack source, double x, double z, double radius, String kind) {
        SandboxPixelRenderer.setDisasterRegion(kind, x, z, radius);
        String line = String.format(java.util.Locale.ROOT,
                "灾害区域标注 kind=%s center=%.1f,%.1f radius=%.1f", kind, x, z, radius);
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 0;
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
        // 断词门禁（item 138）：面板文字在 AUI 里真正排出来的每一行，一行一条读数
        logWrapLines("place-hint", com.yumo233.worldbox.client.setup.PlacementConfirmHud.hintWrapLines());
        logWrapLines("place-tip", com.yumo233.worldbox.client.setup.PlacementConfirmHud.tipWrapLines());
        return 1;
    }

    /**
     * 换行读数：每个排出来的行单独一条日志，格式
     * {@code WRAP-<id> i=<行号>/<总行数> text=<这一行的文字>}。
     *
     * <p>行数与行内容都要给：断言既要判「有几行」（没读数 = 门禁断档），
     * 也要逐行判「词有没有从中间断开」（{@code Right-click} 被切成 {@code Right-c} / {@code lick}）。</p>
     */
    private static void logWrapLines(String id, String[] lines) {
        int total = lines == null ? 0 : lines.length;
        LOGGER.info("[worldbox] WRAP-{} n={}", id, total);
        for (int i = 0; i < total; i++) {
            LOGGER.info("[worldbox] WRAP-{} i={}/{} text={}", id, i, total, lines[i]);
        }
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
     * {@code /worldbox view maplayer [kingdom|alliance|war|strategic]}（Item 218 / 373）：切图层。
     *
     * <p>不带参数只报当前档；切档是<b>客户端</b>状态，改完立刻打一行读数（回执 + 日志），
     * 战略档列出「此刻值得看的城」（都城 / 前线 / 粮仓，急报命中的排最前）。
     * <p>战略档的图例不是外交表而是据点名册（{@code MapLayerOverlay}），
     * 所以这一档不换疆域色、只换图例。</p>
     * 下一帧重建疆域几何、换上新颜色。默认 {@code kingdom}，画面与加图层之前逐像素一致。</p>
     */
    private static int mapLayer(CommandSourceStack source, com.yumo233.worldbox.client.ui.MapLayerMode mode) {
        com.yumo233.worldbox.client.ui.MapLayerMode current = com.yumo233.worldbox.client.ui.MapLayerMode.current();
        if (mode == null) {
            String line = String.format(java.util.Locale.ROOT, "图层 %s（%s）", current.id(), current.label());
            source.sendSuccess(() -> Component.literal(line), false);
            LOGGER.info("[worldbox] {}", line);
            return 1;
        }
        com.yumo233.worldbox.client.ui.MapLayerMode.setCurrent(mode);
        String line = String.format(java.util.Locale.ROOT, "图层 %s（%s）", mode.id(), mode.label());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] {}", line);
        return 1;
    }

    /** {@code /worldbox view maplayer cycle}：王国色 → 联盟 → 战争 → 战略 → 王国色。 */
    private static int mapLayerCycle(CommandSourceStack source) {
        return mapLayer(source, com.yumo233.worldbox.client.ui.MapLayerMode.cycle());
    }

    /**
     * {@code /worldbox view colorblind [on|off]}（Item 308）：色盲辅助开关（不带参数只报当前状态）。
     *
     * <p>开 = 疆域边界上再叠一层不依赖色相的线型（同联盟共用一种线型、独立王国一种），
     * 灰度或色盲模拟下也能分清邻接疆域；关 = 只剩纯色块。开关是<b>客户端</b>状态，
     * 拨完立刻打一行读数（回执 + 日志），下一帧重建疆域几何换上线型。</p>
     */
    private static int colorBlindAid(CommandSourceStack source, Boolean on) {
        if (on != null) {
            com.yumo233.worldbox.client.ui.ColorBlindAid.setEnabled(on);
        }
        boolean now = com.yumo233.worldbox.client.ui.ColorBlindAid.enabled();
        String line = String.format(java.util.Locale.ROOT, "色盲辅助线型 %s", now ? "on" : "off");
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] colorBlindAid={}", now ? "on" : "off");
        return 1;
    }

    /**
     * {@code /worldbox view war freeze [on|off]}：血迹衰减时钟的取证开关（不带参数只报当前状态）。
     *
     * <p>开 = 把 {@link com.yumo233.worldbox.client.pixel.WarArtGeometry#bloodArt} 的 alpha 时钟
     * 钉在开的那一刻，同机位连拍两帧 alpha 一致，测的是空间抖动而不是两次截图之间的墙钟衰减；
     * 关 = 立刻恢复跟随真实时间。痕迹生灭不受影响（仍按真实时钟走）。</p>
     */
    private static int warFreeze(CommandSourceStack source, Boolean on) {
        if (on != null) {
            if (on) {
                com.yumo233.worldbox.client.pixel.WarArtGeometry.setFrozenClock(System.nanoTime());
            } else {
                com.yumo233.worldbox.client.pixel.WarArtGeometry.clearFrozenClock();
            }
        }
        boolean frozen = com.yumo233.worldbox.client.pixel.WarArtGeometry.clockFrozen();
        String line = "血迹衰减时钟 冻结=" + (frozen ? "on" : "off")
                + " 存活痕迹=" + com.yumo233.worldbox.client.pixel.WarArtLayer.liveTraces();
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info("[worldbox] war-freeze {}", line);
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
        // 远段纸片读数只进日志（不塞聊天）：近景「远处还有人」的门禁读这一行。
        LOGGER.info("[worldbox] {}",
                com.yumo233.worldbox.client.render.ResidentRenderer.midDistanceLine());
        // 俯瞰段「分属几座城 / 每城多少人」：门禁靠它证明居民点是成批跨城的（不只是中央一两个人）。
        LOGGER.info("[worldbox] {}",
                com.yumo233.worldbox.client.render.ResidentRenderer.overviewDistributionLine());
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

    private static int fxParallax(CommandSourceStack source, double value) {
        ViewFx.setParallax(value);
        replyFx(source);
        return 1;
    }

    private static int fxToggle(CommandSourceStack source, String key, boolean on) {
        switch (key) {
            case "ripple" -> ViewFx.setRipple(on);
            case "depth" -> ViewFx.setDepth(on);
            case "foam" -> ViewFx.setFoam(on);
            case "lodwater" -> ViewFx.setLodWater(on);
            case "waterfall" -> ViewFx.setWaterfall(on);
            case "waterfall-particles" -> ViewFx.setWaterfallParticles(on);
            default -> {
                source.sendFailure(Component.literal("未知的水体效果：" + key));
                return 0;
            }
        }
        replyFx(source);
        return 1;
    }

    /**
     * Item 384 Phase C：/worldbox view fx particles water|dust|spark|rays on|off 子树，
     * 外加 spark burst 验证口（在指定地图点定格一簇火花，拍对照帧用）。
     */
    private static LiteralArgumentBuilder<CommandSourceStack> fxParticlesNode() {
        return Commands.literal("particles")
                .then(Commands.literal("water")
                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "water", true)))
                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "water", false))))
                .then(Commands.literal("dust")
                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "dust", true)))
                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "dust", false))))
                .then(Commands.literal("spark")
                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "spark", true)))
                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "spark", false)))
                        .then(Commands.literal("burst")
                                .executes(context -> fxSparkBurst(context.getSource(), null, null))
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(context -> fxSparkBurst(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "x"),
                                                        IntegerArgumentType.getInteger(context, "z")))))))
                .then(Commands.literal("rays")
                        .then(Commands.literal("on").executes(context -> fxToggle2(context.getSource(), "rays", true)))
                        .then(Commands.literal("off").executes(context -> fxToggle2(context.getSource(), "rays", false))));
    }

    /**
     * 验证口：在地图点 (x, z) 定格一簇交战命中火花（8 秒），不给坐标就用玩家脚下。
     * 只动客户端后期状态，不写存档、不影响模拟。
     */
    private static int fxSparkBurst(CommandSourceStack source, Integer x, Integer z) {
        int ax;
        int az;
        if (x != null && z != null) {
            ax = x;
            az = z;
        } else {
            var player = Minecraft.getInstance().player;
            if (player == null) {
                source.sendFailure(Component.literal("火花定格需要在客户端世界里执行"));
                return 0;
            }
            ax = (int) Math.round(player.getX());
            az = (int) Math.round(player.getZ());
        }
        PostFxState.burstSpark(ax, az, PostFxState.SPARK_HOLD_MILLIS);
        replyFx(source);
        return 1;
    }

    private static int fxToggle2(CommandSourceStack source, String key, boolean on) {
        switch (key) {
            case "haze" -> ViewFx.setHaze(on);
            case "cloud" -> ViewFx.setCloud(on);
            case "tint" -> ViewFx.setTimeTint(on);
            case "tonemap" -> ViewFx.setTonemap(on);
            case "dof" -> ViewFx.setDof(on);
            case "water" -> ViewFx.setWaterParticles(on);
            case "dust" -> ViewFx.setDustParticles(on);
            case "spark" -> ViewFx.setSparkParticles(on);
            case "rays" -> ViewFx.setGodRays(on);
            case "shock" -> ViewFx.setShockTest(on);
            case "post" -> ViewFx.setPostFx(on);
            case "probe" -> ViewFx.setProbe(on);
            default -> {
                source.sendFailure(Component.literal("未知的大气 / 后处理效果：" + key));
                return 0;
            }
        }
        replyFx(source);
        return 1;
    }

    private static int fxQuality(CommandSourceStack source, int quality) {
        ViewFx.setQuality(quality);
        replyFx(source);
        return 1;
    }

    private static int fxStatus(CommandSourceStack source) {
        replyFx(source);
        return 1;
    }

    private static void replyFx(CommandSourceStack source) {
        String line = ViewFx.statusLine();
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[worldbox] view {}", line);
        source.sendSuccess(() -> Component.literal(line), false);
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

    /** 整盘读数：边界取<b>收到的</b>棋盘尺寸（高度图到了就是高度图的 size），别拿客户端默认 1024 猜。 */
    private static int treesAll(CommandSourceStack source) {
        int size = FarTerrainClient.boardSize();
        if (size <= 0) {
            size = SandboxParams.get().size();
        }
        return trees(source, "all", 0, 0, size - 1, size - 1);
    }

    /**
     * Item 332：矩形内<b>真正摆进树网格</b>的树干数 + 表总条数 + 网格就绪 + 版本，日志一行供门禁 grep。
     *
     * <p>sprites 不用 TreeSiteStore.countIn —— 那只是收到的表；精灵层关掉或网格没建时
     * 表里有条数也没画出来。这里取渲染器实际摆进网格的那份（矩形内），
     * 另打 mesh_ready 让门禁能识破「没画树但表里有数」的假绿。</p>
     */
    private static int trees(CommandSourceStack source, String tag, int x0, int z0, int x1, int z1) {
        TreeSiteStore.poll();
        int sprites = FarSpriteRenderer.builtTreeCountIn(x0, z0, x1, z1);
        boolean meshReady = FarSpriteRenderer.treeMeshReady();
        String line = String.format(java.util.Locale.ROOT,
                "[worldbox] [trees-sprite] tag=%s x0=%d z0=%d x1=%d z1=%d sprites=%d sites=%d mesh_ready=%d version=%d",
                tag, Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1),
                sprites, TreeSiteStore.count(), meshReady ? 1 : 0, TreeSiteStore.version());
        source.sendSuccess(() -> Component.literal(line), false);
        LOGGER.info(line);
        return 1;
    }
}
