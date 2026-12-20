package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 「重看教程」（客户端 → 服务端）：上帝面板显示设置栏里点一下「重看教程」就发它。
 *
 * <p>不带任何字段：动作就是「把发包人自己的已广播标记清掉」，谁发的包就清谁，
 * 包里不需要也不应该带别人的身份。服务端处理见 {@link SimUiFlagNetwork}。</p>
 */
public record TutorialResetPayload() implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<TutorialResetPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "tutorial_reset"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TutorialResetPayload> STREAM_CODEC =
            StreamCodec.of(TutorialResetPayload::write, TutorialResetPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, TutorialResetPayload payload) {
        // 无字段
    }

    private static TutorialResetPayload read(RegistryFriendlyByteBuf buf) {
        return new TutorialResetPayload();
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
