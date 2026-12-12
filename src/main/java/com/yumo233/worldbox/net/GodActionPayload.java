package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 上帝面板按钮（客户端 → 服务端）：只带一个「按了哪个」的协议值（{@link com.yumo233.worldbox.god.GodActionKind#id()}）。
 *
 * <p><b>包里没有任何坐标 / 目标 / 数量</b>：落点由服务端按玩家视线取，城由服务端按「当前选中」
 * 取，半径 / 强度走各服务自己的默认值。这样面板点一下和敲一条 {@code /worldbox} 指令走的是
 * 同一条服务端路径，客户端就算乱发也改不了口径（跟外交面板「包里没有以谁的名义」同一个理由）。</p>
 *
 * <p><b>权限不在包里判</b>：{@link com.yumo233.worldbox.god.GodActionService} 拿到玩家后仍走
 * {@code GodPermissions}（{@code GodAccess} 那一条规则）。面板能不能显示是另一件事
 * （客户端读快照的 {@code godAllowed}），显示与否都不能当作许可。</p>
 */
public record GodActionPayload(String action) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<GodActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "god_action"));

    /** 协议值最长多少字节 UTF-8：现在的 id 最长 {@code disaster.plague} = 15，64 够用且能挡垃圾包。 */
    private static final int MAX_ACTION_BYTES = 64;

    public static final StreamCodec<RegistryFriendlyByteBuf, GodActionPayload> STREAM_CODEC =
            StreamCodec.of(GodActionPayload::write, GodActionPayload::read);

    public GodActionPayload {
        if (action == null) {
            throw new IllegalArgumentException("worldbox 上帝面板动作不能为空");
        }
    }

    private static void write(RegistryFriendlyByteBuf buf, GodActionPayload payload) {
        buf.writeUtf(payload.action, MAX_ACTION_BYTES);
    }

    private static GodActionPayload read(RegistryFriendlyByteBuf buf) {
        return new GodActionPayload(buf.readUtf(MAX_ACTION_BYTES));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}