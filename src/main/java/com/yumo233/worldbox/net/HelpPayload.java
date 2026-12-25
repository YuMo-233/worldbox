package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * {@code /worldbox help} 的完整帮助正文（Item 651）：服务端 → 客户端，开帮助面板用。
 *
 * <p>为什么要单独开一条包，而不是照 Item 255 的回执通道一条条发：帮助正文有 39 行，
 * 回执队列最多同时挂 3 条、一条 6 秒加淡出共 6.8 秒就消失——39 行全挤进去，
 * 玩家最终只能看到「对局与存档」那一段的最后 3 行，读不完也没法回翻。
 * help 是「找答案」的入口，必须给一条能逐行读全、自己决定何时关的常驻面板。</p>
 *
 * <p>正文就是 {@link com.yumo233.worldbox.command.CommandHelp#text()} 的整段文本：
 * 行序、分段都在服务端定，客户端只管画与滚动。包上限按 16 KB 钉死，
 * 超过直接写侧拒发——帮助正文永远远小于它，留出余量防改坏正文撑爆包。</p>
 */
public record HelpPayload(String text) implements CustomPacketPayload {

    /** 整段帮助正文的字节上限（现有正文约 2 KB，16 KB 是余量不是余量就是漏判）。 */
    private static final int MAX_TEXT_BYTES = 16384;

    public static final CustomPacketPayload.Type<HelpPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "help"));

    public static final StreamCodec<RegistryFriendlyByteBuf, HelpPayload> STREAM_CODEC =
            StreamCodec.of(HelpPayload::write, HelpPayload::read);

    public HelpPayload {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("worldbox 帮助正文不能为空");
        }
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void write(RegistryFriendlyByteBuf buf, HelpPayload payload) {
        buf.writeUtf(payload.text(), MAX_TEXT_BYTES);
    }

    private static HelpPayload read(RegistryFriendlyByteBuf buf) {
        return new HelpPayload(buf.readUtf(MAX_TEXT_BYTES));
    }
}
