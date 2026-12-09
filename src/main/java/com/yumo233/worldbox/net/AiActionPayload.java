package com.yumo233.worldbox.net;

import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端：AI 参谋想让模拟做一件事（工单 §4）。
 *
 * <p>客户端只带意图，<b>所有校验都在服务端</b>（{@code AiActionService}）：阶段是不是进行中、
 * 发件人有没有王国、城 / 军是不是自己的。参数一律走字符串，服务端按 {@link #kind()} 自己解析 ——
 * 这样以后加动作不用再动网络层。</p>
 *
 * <p>{@link #actionId()} 是客户端自己编的序号：服务端原样塞进
 * {@link AiActionResultPayload}，客户端拿它把等待中的工具调用对上号。</p>
 */
public record AiActionPayload(int actionId, String kind, List<String> args) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AiActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "ai_action"));

    /**
     * 一个动作最多几个参数。
     *
     * <p>按最长的一类算：批量改城策 = 1 个 policy + 最多 64 座城 + 1 个条件尾巴
     * （{@code when:<天>:<兵>}），所以是 66。旧值 8 会让 7 座城以上的批量命令在服务端
     * 解码时被判非法，跟工具本身 64 座的上限对不上。</p>
     */
    public static final int MAX_ARGS = 66;
    /** 单个参数最长多少字符。 */
    public static final int MAX_ARG_CHARS = 256;
    /** 动作名最长多少字符。 */
    public static final int MAX_KIND_CHARS = 32;

    public static final StreamCodec<RegistryFriendlyByteBuf, AiActionPayload> STREAM_CODEC =
            StreamCodec.of(AiActionPayload::write, AiActionPayload::read);

    public AiActionPayload {
        actionId = Math.max(0, actionId);
        kind = kind == null ? "" : kind.trim();
        args = args == null ? List.of() : List.copyOf(args);
    }

    private static void write(RegistryFriendlyByteBuf buf, AiActionPayload payload) {
        buf.writeVarInt(payload.actionId);
        buf.writeUtf(payload.kind, MAX_KIND_CHARS);
        buf.writeVarInt(payload.args.size());
        for (String arg : payload.args) {
            buf.writeUtf(arg == null ? "" : arg, MAX_ARG_CHARS);
        }
    }

    private static AiActionPayload read(RegistryFriendlyByteBuf buf) {
        int actionId = buf.readVarInt();
        String kind = buf.readUtf(MAX_KIND_CHARS);
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ARGS) {
            throw new io.netty.handler.codec.DecoderException("worldbox AI 动作参数个数不合法: " + count);
        }
        String[] args = new String[count];
        for (int i = 0; i < count; i++) {
            args[i] = buf.readUtf(MAX_ARG_CHARS);
        }
        return new AiActionPayload(actionId, kind, List.of(args));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
