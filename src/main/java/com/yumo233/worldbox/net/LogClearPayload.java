package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicBoolean;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端的「把事件日志面板清空」通知（item 97，{@code /worldbox log clear}）。
 *
 * <p>不带任何数据：服务端日志一条都不动，只是让客户端把本地列表清掉、只显示这之后的新事件。
 * 收包后不立刻改客户端状态，只置一个待处理标记（{@link #offer()}），渲染帧里由
 * {@code EventLogPanel} 自己取走 —— 和快照那条链路同一个套路，网络线程不碰界面。</p>
 */
public record LogClearPayload() implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<LogClearPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "log_clear"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LogClearPayload> STREAM_CODEC =
            StreamCodec.of(LogClearPayload::write, LogClearPayload::read);

    /** 有待处理的清空请求（客户端每帧取一次）。 */
    private static final AtomicBoolean PENDING = new AtomicBoolean(false);

    private static void write(RegistryFriendlyByteBuf buf, LogClearPayload payload) {
        // 无字段
    }

    private static LogClearPayload read(RegistryFriendlyByteBuf buf) {
        return new LogClearPayload();
    }

    /** 网络线程收到包时调。 */
    public static void offer() {
        PENDING.set(true);
    }

    /** 客户端渲染帧取走「有没有清空请求」。 */
    public static boolean consume() {
        return PENDING.getAndSet(false);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}