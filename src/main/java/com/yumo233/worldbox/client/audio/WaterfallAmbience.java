package com.yumo233.worldbox.client.audio;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.audio.WaterfallAcoustics;
import com.yumo233.worldbox.audio.WorldBoxSounds;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

import org.slf4j.Logger;

/**
 * 瀑布环境音的客户端每 tick 驱动（Item 427）。
 *
 * <p>每 tick 按玩家位置到世界域边界锚点的 3D 距离取一份 {@link WaterfallAcoustics.Reading}，
 * 开两层循环音：亮层（原版雨声）音量 = brightVolume，暗层（原版水下环境音）音量 = darkVolume；
 * 两层都钉在最近的边界锚点上，靠每 tick 改字段让 SoundEngine 自动应用新音量与位置。
 * 读数变成静音（不在沙盘 / 超出 128 格 / 没有瀑布）时立刻停掉两层，保证没有瀑布时不出声。</p>
 *
 * <p>调试：{@code /worldbox debug audio waterfall} 打当前读数，{@code probe <x> <y> <z>} 可对任意
 * 坐标求读数，{@code none} 打无瀑布静音读数，{@code anchors} 打 4 个锚点。日志同样打
 * {@code [worldbox] audio waterfall ...} 这一行，门禁直接 grep 日志断言。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class WaterfallAmbience {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 距离连续变化时，读数日志最多每 20 tick（约 1 秒）记一次。 */
    private static final int LOG_INTERVAL_TICKS = 20;

    private static WaterfallAcoustics.Reading lastReading = WaterfallAcoustics.silent("not-sandbox");
    private static String lastLoggedLine = "";
    private static boolean lastAudible;
    private static String lastReason = "";
    private static int lastAnchor = Integer.MIN_VALUE;
    private static int tickCounter;
    private static int lastLogTick = -1000;

    private static LoopSound brightLoop;
    private static LoopSound darkLoop;

    private WaterfallAmbience() {
    }

    /** 当前读数（调试命令 / 外部断言用）。 */
    public static WaterfallAcoustics.Reading lastReading() {
        return lastReading;
    }

    /** 当前读数的一行文本。 */
    public static String describeLine() {
        return lastReading.logLine();
    }

    /** 当前是否还挂着出声的循环音（沉默判定：两层实例都必须为 null）。 */
    public static boolean anyLoopAlive() {
        return brightLoop != null || darkLoop != null;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            stopLoops(mc);
            observe(WaterfallAcoustics.silent("not-loaded"));
            return;
        }
        if (!SandboxDimension.isSandbox(mc.level)) {
            stopLoops(mc);
            observe(WaterfallAcoustics.silent("not-sandbox"));
            return;
        }
        List<WaterfallAcoustics.Anchor> anchors = WaterfallAcoustics.anchors(SandboxParams.get());
        WaterfallAcoustics.Reading reading = WaterfallAcoustics.evaluate(anchors,
                mc.player.getX(), mc.player.getY(), mc.player.getZ());
        observe(reading);
        apply(mc, reading, anchors);
    }

    private static void apply(Minecraft mc, WaterfallAcoustics.Reading reading,
                              List<WaterfallAcoustics.Anchor> anchors) {
        SoundManager manager = mc.getSoundManager();
        if (!reading.audible() || reading.anchorIndex() < 0 || reading.anchorIndex() >= anchors.size()) {
            stopLoops(manager);
            return;
        }
        WaterfallAcoustics.Anchor anchor = anchors.get(reading.anchorIndex());
        brightLoop = ensurePlaying(manager, brightLoop, WorldBoxSounds.WATERFALL_BRIGHT.get());
        darkLoop = ensurePlaying(manager, darkLoop, WorldBoxSounds.WATERFALL_DARK.get());
        if (brightLoop != null) {
            brightLoop.place(anchor.x(), anchor.y(), anchor.z(), (float) reading.brightVolume());
        }
        if (darkLoop != null) {
            darkLoop.place(anchor.x(), anchor.y(), anchor.z(), (float) reading.darkVolume());
        }
    }

    private static LoopSound ensurePlaying(SoundManager manager, LoopSound loop, SoundEvent event) {
        if (loop == null || loop.isStopped() || !manager.isActive(loop)) {
            LoopSound fresh = new LoopSound(event);
            manager.play(fresh);
            return fresh;
        }
        return loop;
    }

    private static void stopLoops(Minecraft mc) {
        stopLoops(mc.getSoundManager());
    }

    private static void stopLoops(SoundManager manager) {
        if (brightLoop != null) {
            brightLoop.halt();
            manager.stop(brightLoop);
            brightLoop = null;
        }
        if (darkLoop != null) {
            darkLoop.halt();
            manager.stop(darkLoop);
            darkLoop = null;
        }
    }

    private static void observe(WaterfallAcoustics.Reading reading) {
        lastReading = reading;
        tickCounter++;
        String line = reading.logLine();
        boolean stateChanged = reading.audible() != lastAudible
                || !reading.reason().equals(lastReason)
                || reading.anchorIndex() != lastAnchor;
        boolean interval = tickCounter - lastLogTick >= LOG_INTERVAL_TICKS;
        if (!line.equals(lastLoggedLine) && (stateChanged || interval)) {
            lastLoggedLine = line;
            lastLogTick = tickCounter;
            LOGGER.info("{}", line);
        }
        lastAudible = reading.audible();
        lastReason = reading.reason();
        lastAnchor = reading.anchorIndex();
    }

    /** 一层循环音：位置 / 音量字段由 {@link WaterfallAmbience} 每 tick 写好，引擎 tick 时读走。 */
    private static final class LoopSound extends AbstractSoundInstance implements TickableSoundInstance {
        private volatile boolean stopped;

        private LoopSound(SoundEvent event) {
            super(event, SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
            this.looping = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.relative = false;
        }

        private void place(double x, double y, double z, float newVolume) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.volume = Math.max(0.0F, Math.min(1.0F, newVolume));
        }

        private void halt() {
            this.stopped = true;
        }

        @Override
        public boolean isStopped() {
            return this.stopped;
        }

        @Override
        public void tick() {
            // 音量 / 位置由 WaterfallAmbience 每 tick 写进字段；
            // SoundEngine.tickNonPaused 在 tick() 之后立即读 getVolume() 与 getX/Y/Z 并下发到 channel。
        }

        @Override
        public boolean canStartSilent() {
            // 暗层在 d<=16 时音量为 0，允许以 0 音量起播，避免贴着锚点时反复建/拆实例
            return true;
        }
    }
}
