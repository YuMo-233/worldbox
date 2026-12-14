package com.yumo233.worldbox.net;

import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 沙盘里「敲命令有没有回话」的回执（Item 255）。
 *
 * <p>沙盘维度把原版聊天层 {@code VanillaGuiLayers.CHAT} 整层藏掉了（见 {@code SandboxHud.VANILLA_LAYERS}），
 * 命令的 {@code sendSuccess} / {@code sendFailure} 因此全进了黑洞：敲错一条命令屏幕上一点动静都没有。
 * 修法<b>不是</b>把聊天层放出来（那样聊天框、历史滚动、输入法全套原版控件都会回来，沙盘用不上），
 * 而是只把<b>命令回执这一种消息</b>另开一条窄通道搬到 HUD 上。</p>
 *
 * <p>发送端在 {@code CommandSourceStackMixin}：只对「沙盘里的服务端玩家」转发，所以沙盘外零影响、
 * 也不会跟原版聊天重复显示。</p>
 */
public record CommandReceiptPayload(String message, boolean ok) implements CustomPacketPayload {

    /** 一条回执的文本上限（跟 {@link GodActionResultPayload} 同档）。 */
    private static final int MAX_MESSAGE_BYTES = 512;

    public static final CustomPacketPayload.Type<CommandReceiptPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "command_receipt"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CommandReceiptPayload> STREAM_CODEC =
            StreamCodec.of(CommandReceiptPayload::write, CommandReceiptPayload::read);

    /**
     * 网络线程写、渲染线程读的收件箱。
     *
     * <p>用一个有界队列而不是 {@link java.util.concurrent.atomic.AtomicReference} 单槽：
     * 进沙盘那条消息是多行（标题 + 操作提示），{@code CommandSourceStackMixin} 会把它拆成两条回执
     * <b>同一 tick</b>发出，单槽会互相覆盖。队列每帧被 {@code CommandReceipts.tick(Minecraft)} 抽干。</p>
     */
    private static final ConcurrentLinkedQueue<CommandReceiptPayload> INBOX = new ConcurrentLinkedQueue<>();

    @Override
    public CustomPacketPayload.Type<CommandReceiptPayload> type() {
        return TYPE;
    }

    public static void offer(CommandReceiptPayload payload) {
        INBOX.add(payload);
    }

    public static CommandReceiptPayload poll() {
        return INBOX.poll();
    }

    public static void clear() {
        INBOX.clear();
    }

    private static void write(RegistryFriendlyByteBuf buf, CommandReceiptPayload payload) {
        buf.writeUtf(payload.message == null ? "" : payload.message, MAX_MESSAGE_BYTES);
        buf.writeBoolean(payload.ok);
    }

    private static CommandReceiptPayload read(RegistryFriendlyByteBuf buf) {
        String message = buf.readUtf(MAX_MESSAGE_BYTES);
        boolean ok = buf.readBoolean();
        return new CommandReceiptPayload(message, ok);
    }
}
