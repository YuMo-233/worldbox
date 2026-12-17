package com.yumo233.worldbox.client.postfx;

import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimEventKind;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 交战冲击的时间轴（Item 372 P4）。
 *
 * <p>只读 sim 客户端快照里的 {@link SimEventKind#BATTLE} 事件（跟 P1 BattleAtmosphere 同一个事件源），
 * 每来一条新事件把冲击强度打到 1，之后按墙钟在 300ms 内线性衰减到 0。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PostFxState {
    /** 冲击从 1 衰减到 0 的时长（毫秒，写死 300ms）。 */
    public static final long SHOCK_MILLIS = 300L;

    /** 最后一条 BATTLE 事件之后多久仍算「交战帧」（与战斗痕迹生存期一致，10 秒）。 */
    public static final long BATTLE_HOLD_NANOS = 10_000_000_000L;

    private static long lastSeq = Long.MIN_VALUE;
    private static boolean seqInitialized;
    private static long shockStartNanos;
    private static long lastBattleNanos;
    private static long shockCount;

    private PostFxState() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !SandboxDimension.isSandbox(level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot != null) {
            harvest(snapshot.events(), System.nanoTime());
        }
    }

    private static void harvest(List<SimSnapshot.EventInfo> events, long nowNanos) {
        long maxSeq = Long.MIN_VALUE;
        for (SimSnapshot.EventInfo e : events) {
            if (e.seq() > maxSeq) {
                maxSeq = e.seq();
            }
        }
        if (!seqInitialized) {
            seqInitialized = true;
            lastSeq = maxSeq;
            return;
        }
        if (maxSeq == Long.MIN_VALUE) {
            return;
        }
        if (maxSeq < lastSeq) {
            lastSeq = Long.MIN_VALUE;
        }
        for (SimSnapshot.EventInfo e : events) {
            if (e.seq() <= lastSeq || e.eventKind() != SimEventKind.BATTLE) {
                continue;
            }
            lastSeq = e.seq();
            shockStartNanos = nowNanos;
            lastBattleNanos = nowNanos;
            shockCount++;
        }
    }

    /**
     * 当前冲击强度：每记冲击 1 → 0，300ms 线性衰减完。
     *
     * <p>交战帧（最后一条 BATTLE 事件后 10 秒内，同痕迹生存期）里 300ms 到期会再打一记，
     * 于是整段交战期里是「1→0 / 300ms」的脉冲串；过了交战期就只剩最后一记衰减到 0。</p>
     */
    public static float shock() {
        long now = System.nanoTime();
        long span = SHOCK_MILLIS * 1_000_000L;
        if (battleHeld(now)) {
            long elapsed = now - shockStartNanos;
            long phase = elapsed % span;
            if (elapsed >= span) {
                shockStartNanos = now - phase;
            }
            return 1.0F - (float) phase / (float) span;
        }
        long elapsed = now - shockStartNanos;
        if (elapsed >= span) {
            return 0.0F;
        }
        return 1.0F - (float) elapsed / (float) span;
    }

    /** 现在是不是交战帧（最后一条 BATTLE 事件后 10 秒内）。 */
    public static boolean battleFrame() {
        return battleHeld(System.nanoTime());
    }

    private static boolean battleHeld(long now) {
        return lastBattleNanos != 0L && now - lastBattleNanos < BATTLE_HOLD_NANOS;
    }

    /** 自上次载入以来触发的交战冲击次数（诊断用）。 */
    public static long shockCount() {
        return shockCount;
    }
}
