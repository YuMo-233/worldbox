package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 上帝面板动作的<b>执行结果</b>（服务端 → 客户端）。
 *
 * <p>沙盘里原版聊天那一层是关掉的（{@code SandboxHud} 把 {@code VanillaGuiLayers.CHAT} 整个
 * 包成不画），所以 {@code source.sendSuccess} 那一行玩家根本看不见 —— 面板的 {@code #god-msg}
 * 是唯一回话通道。每个动作都回一句：成功要让人看到「放起来了」，失败要让人看到为什么
 * （{@code DisasterService.start} / {@code SettleService.settle} 本来就写了一行大白话）。</p>
 *
 * <p>{@code ok} 只决定这一行画成灰字还是红字（面板挂 {@code wb-bad}）；判定本身在服务端。</p>
 *
 * <p>不带 id / 序号：面板只有一行回话，谁最后回的就显示谁。网络线程只置一个待处理槽，
 * 渲染帧由 {@code GodPanel} 自己取走（跟 {@link LogClearPayload} 同一个套路）。</p>
 */
public record GodActionResultPayload(String message, boolean ok) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<GodActionResultPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "god_action_result"));

    /** 回话最多多少字节：服务端消息最长也就一百来字，512 足够且能挡炸弹。 */
    private static final int MAX_MESSAGE_BYTES = 512;

    public static final StreamCodec<RegistryFriendlyByteBuf, GodActionResultPayload> STREAM_CODEC =
            StreamCodec.of(GodActionResultPayload::write, GodActionResultPayload::read);

    /** 网络线程收到时调。 */
    public static void offer(GodActionResultPayload payload) {
        if (payload != null) {
            PENDING.set(payload);
        }
    }

    /** 客户端渲染帧取走「有没有回话」（只取一次，取完就清空）。 */
    public static GodActionResultPayload poll() {
        return PENDING.getAndSet(null);
    }

    private static void write(RegistryFriendlyByteBuf buf, GodActionResultPayload payload) {
        buf.writeUtf(payload.message == null ? "" : payload.message, MAX_MESSAGE_BYTES);
        buf.writeBoolean(payload.ok);
    }

    private static GodActionResultPayload read(RegistryFriendlyByteBuf buf) {
        return new GodActionResultPayload(buf.readUtf(MAX_MESSAGE_BYTES), buf.readBoolean());
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 只留最新一句：面板上一句没看完又被盖掉不算「漏」，只算「旧了」。 */
    private static final AtomicReference<GodActionResultPayload> PENDING = new AtomicReference<>();
}