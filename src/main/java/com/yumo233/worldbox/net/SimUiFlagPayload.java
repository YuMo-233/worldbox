package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 玩家个人界面开关（客户端 → 服务端）：上帝面板的「显示设置栏」里的名牌 / HUD 开关点一下就发它。
 *
 * <p>开关的真值在服务端 {@link SimSyncService.Settings}，客户端改完要等服务端下一份快照
 * 才能看到效果；包里只带「哪个开关 + 开还是关」，不带快照，跟 {@code /worldbox ui}
 * 指令走的是同一套服务端入口（{@code Settings.setFlag}）。</p>
 *
 * @param flag 开关名：{@code labels}（名牌）/ {@code hud}（常驻 HUD 总开关）
 * @param on   目标状态
 */
public record SimUiFlagPayload(String flag, boolean on) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SimUiFlagPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sim_ui_flag"));

    /** 开关名最长多少字节：现在的最长是 {@code labels}（6），32 够用且能挡垃圾包。 */
    private static final int MAX_FLAG_BYTES = 32;

    public static final StreamCodec<RegistryFriendlyByteBuf, SimUiFlagPayload> STREAM_CODEC =
            StreamCodec.of(SimUiFlagPayload::write, SimUiFlagPayload::read);

    public SimUiFlagPayload {
        if (flag == null || flag.isEmpty()) {
            throw new IllegalArgumentException("worldbox 界面开关名不能为空");
        }
    }

    private static void write(RegistryFriendlyByteBuf buf, SimUiFlagPayload payload) {
        buf.writeUtf(payload.flag, MAX_FLAG_BYTES);
        buf.writeBoolean(payload.on);
    }

    private static SimUiFlagPayload read(RegistryFriendlyByteBuf buf) {
        return new SimUiFlagPayload(buf.readUtf(MAX_FLAG_BYTES), buf.readBoolean());
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
