package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 上帝能力（客户端 → 服务端）：带「按了哪个」的协议值（{@link com.yumo233.worldbox.god.GodActionKind#id()}），
 * 以及可选的光标落点（Item 299 瞄准态）。
 *
 * <p><b>落点只是输入，不是决定</b>：瞄准态里左键点的位置由客户端按光标射线算出来带上来，
 * 服务端在 {@link com.yumo233.worldbox.god.GodActionService} 里仍按同样的口径复核、夹住
 * （越界 / 太远 / 没权限都不生效），客户端乱发坐标改不了任何口径。不需要落点的能力
 * （撤销 / 扩张 / 进攻 / 旁观开关）带 {@code hasPoint=false}，服务端忽略坐标。</p>
 *
 * <p><b>权限不在包里判</b>：{@link com.yumo233.worldbox.god.GodActionService} 拿到玩家后仍走
 * {@code GodPermissions}（{@code GodAccess} 那一条规则）。面板能不能显示是另一件事
 * （客户端读快照的 {@code godAllowed}），显示与否都不能当作许可。</p>
 */
public record GodActionPayload(String action, boolean hasPoint, int x, int z) implements CustomPacketPayload {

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

    /** 不带落点的动作包（点-less 能力 / 旧口径）。 */
    public GodActionPayload(String action) {
        this(action, false, 0, 0);
    }

    private static void write(RegistryFriendlyByteBuf buf, GodActionPayload payload) {
        buf.writeUtf(payload.action, MAX_ACTION_BYTES);
        buf.writeBoolean(payload.hasPoint);
        if (payload.hasPoint) {
            buf.writeVarInt(payload.x);
            buf.writeVarInt(payload.z);
        }
    }

    private static GodActionPayload read(RegistryFriendlyByteBuf buf) {
        String action = buf.readUtf(MAX_ACTION_BYTES);
        boolean hasPoint = buf.readBoolean();
        if (!hasPoint) {
            return new GodActionPayload(action);
        }
        return new GodActionPayload(action, true, buf.readVarInt(), buf.readVarInt());
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
