package com.yumo233.worldbox.client.render;

import java.util.Locale;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.Level;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 进出沙盘 / 视角段切换的中心渐变过渡（ADR 0017，Item 115）。
 *
 * <p>做法：触发瞬间把<b>当前帧</b>用 GPU 侧的 {@code glBlitFramebuffer} 拷进一张离屏贴图（不读回 CPU），
 * 之后每帧照常画新画面，再在末尾用 {@code worldbox:view_fade} 把旧帧盖上去——中心一个圆洞随进度
 * 从 0 涨到半对角线，洞里露出新画面，洞外旧帧整体淡出。时长到位就释放贴图。</p>
 *
 * <p>两处触发共用这一个动画对象：</p>
 * <ul>
 *   <li><b>维度进出</b> 600 ms：{@link #onLevelChanging} 从 {@code Minecraft.setLevel} 的 HEAD 进来，
 *       那一刻 {@code this.level} 还是旧的、主 render target 里还是旧画面，抓帧最准。抓完不立刻开动画，
 *       等新维度真的画出来（{@code screen == null}）再计时——不然 0.6 秒全耗在「正在下载地形」上。</li>
 *   <li><b>视角段切换</b> 300 ms：{@link #beginView} 由 {@code ViewStateClient} 看到
 *       {@code ViewState.transitionGeneration()} 变了时调，本帧尾巴才抓帧（这一帧画的就是旧画面）。</li>
 * </ul>
 *
 * <p>过渡期间吃掉键鼠输入（{@link #active()} 为真时 {@code MouseHandlerMixin} 掐 {@code onMove}，
 * 按键/滚轮/交互事件取消，每 tick {@code KeyMapping.releaseAll()}），结束立刻放开。</p>
 *
 * <p>一切失败路径都<b>跳过过渡</b>而不是卡住：抓帧尺寸为 0 / 没有主 render target / GL 抛异常 /
 * 着色器没加载成功 / 等了 10 秒世界还没出来，全部直接收工。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ViewTransition {

    /** 维度进出：主人拍的 0.6 秒。 */
    public static final long DIMENSION_MILLIS = 600L;
    /** 俯瞰↔近景：主人拍的 0.3 秒，跟 ProjectionMorph 的插值同长、叠加。 */
    public static final long VIEW_MILLIS = 300L;
    /** 抓完帧后最多等这么久让新世界露出来，超时就放弃（别让贴图挂那儿耗显存）。 */
    private static final long WAIT_LIMIT_MILLIS = 10_000L;

    /** 过渡原因，只用于诊断行。 */
    public enum Reason {
        NONE, DIMENSION, VIEW
    }

    private static final org.slf4j.Logger LOGGER = WorldBoxMod.LOGGER;

    @Nullable
    private static TextureTarget snapshot;
    private static int snapshotWidth;
    private static int snapshotHeight;

    /** 正在播（遮罩在画中）。 */
    private static boolean running;
    /** 维度过渡已抓帧，等新世界画出来再开始计时。 */
    private static boolean pendingDimension;
    /** 视角过渡：等本帧结束（GameRenderer.render 尾巴）抓帧再开始。 */
    private static boolean pendingViewCapture;

    private static long startMillis;
    private static long durationMillis = DIMENSION_MILLIS;
    private static long pendingSinceMillis;
    private static Reason reason = Reason.NONE;

    /** 贴图建/废计数：门禁 G115-8 靠它判「反复进出不泄显存」。 */
    private static long createdCount;
    private static long releasedCount;

    private ViewTransition() {
    }

    // ------------------------------------------------------------------ 触发

    /**
     * 维度要换了（{@code Minecraft.setLevel} 的 HEAD）。
     *
     * <p>此刻 {@code this.level} 还是旧维度、本帧主缓冲还是旧画面，是抓「旧画面」的唯一好时机；
     * 千万不能等到发指令那一刻抓——那时旧维度还在画，抓到的会是更早的帧。</p>
     */
    public static void onLevelChanging(@Nullable Level oldLevel, @Nullable ClientLevel newLevel) {
        if (oldLevel != newLevel && (running || pendingDimension || pendingViewCapture)) {
            end("世界已更换");
            return; // 正在过渡时主帧可能还混有之前的世界，不再截取。
        }
        // Item 384：光影启用时不做视角过渡捕获，避免和 Iris 的全屏合成抢帧缓冲。
        if (IrisCompat.active()) {
            return;
        }
        if (oldLevel == null || newLevel == null || oldLevel.dimension().equals(newLevel.dimension())) {
            return;
        }
        boolean involvesSandbox = SandboxDimension.KEY.equals(oldLevel.dimension())
                || SandboxDimension.KEY.equals(newLevel.dimension());
        if (!involvesSandbox) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (!captureFrame(minecraft)) {
            return;
        }
        pendingViewCapture = false;
        pendingDimension = true;
        pendingSinceMillis = Util.getMillis();
        reason = Reason.DIMENSION;
        durationMillis = DIMENSION_MILLIS;
        LOGGER.info("[worldbox] fade armed dim {} -> {}，等新世界露出来再计时",
                oldLevel.dimension().location(), newLevel.dimension().location());
    }

    /**
     * 视角段切换（{@code ViewState} 开始 300 ms 渐变）。
     *
     * <p>不立刻抓帧：这一帧的画面上半部分还在按旧 progress 渲染，等本帧尾巴（{@code onFrameEnd}）
     * 抓到的才是完整的旧画面。</p>
     */
    public static void beginView() {
        if (IrisCompat.active()) {
            return;
        }
        if (running && reason == Reason.VIEW) {
            // 同一次投影插值中途反向：丢掉反转前的画面，不延长输入拦截。
            end("视角反转");
            return;
        }
        if (running || pendingDimension || pendingViewCapture) {
            return;
        }
        pendingViewCapture = true;
    }

    /** 过渡是否在播（输入拦截、鼠标 look 拦截都看这个）。 */
    public static boolean active() {
        return running;
    }

    // ------------------------------------------------------------------ 每帧

    /**
     * 一帧收尾（{@code GameRenderer.render} 的 TAIL，{@code blitToScreen} 之前）：
     * 抓帧 → 起表 → 画遮罩 → 到点收工。
     *
     * @param renderLevel 这一帧是否画了世界（菜单/黑屏时为 false）
     */
    public static void onFrameEnd(boolean renderLevel) {
        // 光影启用时过渡状态机保持关闭：已在跑的过渡直接收掉，下一遍不画任何全屏 shader。
        if (IrisCompat.active()) {
            if (running || pendingDimension || pendingViewCapture) {
                end("Iris 兼容模式");
            }
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        long now = Util.getMillis();

        if (minecraft.level == null) {
            if (running || pendingDimension || pendingViewCapture) {
                end("level 没了");
            }
            return;
        }

        if (pendingViewCapture) {
            pendingViewCapture = false;
            if (renderLevel && captureFrame(minecraft)) {
                start(now, VIEW_MILLIS, Reason.VIEW);
            }
        }

        if (pendingDimension) {
            if (renderLevel && minecraft.screen == null) {
                // 新维度这帧真的画出来了：现在才开始算 0.6 秒
                pendingDimension = false;
                start(now, durationMillis, Reason.DIMENSION);
            } else if (now - pendingSinceMillis > WAIT_LIMIT_MILLIS) {
                pendingDimension = false;
                end("等新世界超时");
                return;
            } else {
                // 还在「正在下载地形」之类的屏幕上：人看不到，别画、别计时
                return;
            }
        }

        if (!running) {
            return;
        }
        float progress = ViewFadeMath.progress(now, startMillis, durationMillis);
        if (progress >= 1.0f) {
            end("放完");
            return;
        }
        draw(minecraft, progress);
    }

    private static void start(long nowMillis, long duration, Reason why) {
        running = true;
        pendingViewCapture = false;
        startMillis = nowMillis;
        durationMillis = duration;
        reason = why;
        LOGGER.info("[worldbox] fade start reason={} duration={}ms texture={}x{}",
                why, duration, snapshotWidth, snapshotHeight);
    }

    private static void end(String why) {
        boolean wasRunning = running;
        long duration = durationMillis;
        Reason whyReason = reason;
        running = false;
        pendingDimension = false;
        pendingViewCapture = false;
        reason = Reason.NONE;
        releaseSnapshot();
        if (wasRunning) {
            LOGGER.info("[worldbox] fade end reason={} cause={} duration={}ms 贴图 建/废={}/{}",
                    whyReason, why, duration, createdCount, releasedCount);
        }
    }

    // ------------------------------------------------------------------ 抓帧

    /**
     * 把主 render target 当前的颜色拷进离屏贴图（GPU 侧 blit，不读回 CPU）。
     *
     * @return 失败返回 false——调用方直接跳过过渡，绝不卡住游戏
     */
    private static boolean captureFrame(Minecraft minecraft) {
        RenderTarget main = minecraft.getMainRenderTarget();
        int width = main.width;
        int height = main.height;
        if (width <= 0 || height <= 0 || main.frameBufferId <= 0) {
            LOGGER.info("[worldbox] fade 抓帧失败：主缓冲 {}x{} fb={}，跳过过渡", width, height,
                    main.frameBufferId);
            releaseSnapshot();
            return false;
        }
        try {
            if (snapshot == null) {
                snapshot = new TextureTarget(width, height, false, Minecraft.ON_OSX);
                createdCount++;
                LOGGER.info("[worldbox] fade 贴图创建 {}x{}（建/废={}/{}）", width, height, createdCount,
                        releasedCount);
            } else if (snapshot.width != width || snapshot.height != height) {
                snapshot.resize(width, height, Minecraft.ON_OSX);
                LOGGER.info("[worldbox] fade 贴图改尺寸 {}x{}", width, height);
            }
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, snapshot.frameBufferId);
            GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            snapshotWidth = width;
            snapshotHeight = height;
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] fade 抓帧抛异常，跳过过渡", e);
            releaseSnapshot();
            return false;
        } finally {
            // 无论成败都把主缓冲的绑定/viewport 还回去；否则后面的 GUI 和 blitToScreen 会画到贴图上
            main.bindWrite(true);
        }
    }

    private static void releaseSnapshot() {
        if (snapshot == null) {
            return;
        }
        TextureTarget target = snapshot;
        snapshot = null;
        // 反转发生在相机定向期间。销毁快照后须把绘制目标交还给本帧世界。
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            target.destroyBuffers();
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] fade 贴图释放失败", e);
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
        releasedCount++;
        snapshotWidth = 0;
        snapshotHeight = 0;
    }

    // ------------------------------------------------------------------ 画

    private static void draw(Minecraft minecraft, float progress) {
        if (IrisCompat.active()) {
            end("Iris 兼容模式");
            return;
        }
        ShaderInstance shader = ViewFadeShaders.shader();
        if (shader == null || snapshot == null) {
            end(shader == null ? "着色器没加载成功" : "贴图没了");
            return;
        }
        float aspect = ViewFadeMath.aspect(snapshotWidth, snapshotHeight);
        shader.setSampler("OldFrame", snapshot.getColorTextureId());
        shader.safeGetUniform("Progress").set(progress);
        shader.safeGetUniform("Aspect").set(aspect);

        // 这里是 GameRenderer 的尾巴，身上的 GL 状态是 GUI 留下的；用完必须原样还回去
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        RenderSystem.disableScissor();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        shader.apply();
        try {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,
                    DefaultVertexFormat.POSITION);
            builder.addVertex(-1.0f, -1.0f, 0.0f);
            builder.addVertex(1.0f, -1.0f, 0.0f);
            builder.addVertex(1.0f, 1.0f, 0.0f);
            builder.addVertex(-1.0f, 1.0f, 0.0f);
            BufferUploader.draw(builder.buildOrThrow());
        } finally {
            shader.clear();
            if (blend) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
            if (cull) {
                RenderSystem.enableCull();
            } else {
                RenderSystem.disableCull();
            }
            RenderSystem.depthMask(depthWrite);
            if (depthTest) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            // 只开关测试，scissor 框没动过，重新打开就是原样
            if (scissor) {
                GlStateManager._enableScissorTest();
            } else {
                GlStateManager._disableScissorTest();
            }
        }
    }

    // ------------------------------------------------------------------ 输入

    /** 过渡期间把按住不放的键全松开，别让 W 键拖到过渡结束才动。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!running) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            return;
        }
        KeyMapping.releaseAll();
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (running) {
            event.setCanceled(true);
        }
    }

    /*
     * 键盘不在这里拦：{@code InputEvent.Key} 在 NeoForge 里不可取消，而且按键映射
     * （{@code KeyMapping.set}）比它在 {@code KeyboardHandler.keyPress} 里更早执行，
     * 光取消事件也拦不住。键盘走两条：键盘层由 {@code KeyboardHandlerMixin} 直接掐
     * {@code keyPress} 的 HEAD；按住不放的旧键由下面 {@link #onClientTick} 每 tick 松开。
     */

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (running) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (running) {
            event.setCanceled(true);
        }
    }

    /*
     * 退世界/掉线的显存回收不挂 LevelEvent.Unload：维度切换时 setLevel 自己就会先 post 一次
     * Unload，挂了就会在刚抓完帧、还没开动画时把贴图收掉。改成 onFrameEnd 里
     * 「mc.level == null 就 end」——换维度那一下 level 立刻换新的，不会误伤；真退世界则会收干净。
     */

    // ------------------------------------------------------------------ 诊断

    /**
     * {@code /worldbox view fade} 的读数。
     *
     * <p>数值都在这里算好；界面文案走语言文件（{@code worldbox.view.fade.*}），日志行沿用本仓库
     * 「中文 + 固定格式」的老规矩，门禁按 {@link Report#logLine()} 的格式 grep。</p>
     */
    public record Report(String state, String progress, long durationMillis, String reason, String texture,
                         long created, long released) {

        public String logLine() {
            return String.format(Locale.ROOT,
                    "过渡状态=%s progress=%s 时长=%dms 原因=%s 贴图=%s ｜ 贴图 建/废=%d/%d",
                    state, progress, durationMillis, reasonText(), texture, created, released);
        }

        /** 原因的中文日志名；界面那边用 {@link #reason()} 拼语言键 {@code worldbox.view.fade.reason.<id>}。 */
        public String reasonText() {
            return switch (reason) {
                case "dimension" -> "维度";
                case "view" -> "视角";
                default -> "无";
            };
        }
    }

    public static Report report() {
        long now = Util.getMillis();
        float progress = running ? ViewFadeMath.progress(now, startMillis, durationMillis) : 0.0f;
        String state = running ? "RUNNING" : "IDLE";
        String reasonId = switch (reason) {
            case DIMENSION -> "dimension";
            case VIEW -> "view";
            case NONE -> "none";
        };
        String texture = snapshot == null ? "0x0" : snapshotWidth + "x" + snapshotHeight;
        return new Report(state, String.format(Locale.ROOT, "%.3f", progress),
                running ? durationMillis : 0L, reasonId, texture, createdCount, releasedCount);
    }
}
