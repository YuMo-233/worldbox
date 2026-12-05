package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：选点模式的合法性栅格（M6）。
 *
 * <p>1024 盘 = 128×128 格，每格一个原因码（{@link com.yumo233.worldbox.sandbox.SetupSites.Reason} 的序号），
 * 压成一段 {@code byte[]}，<b>不发对象列表</b>。{@code selecting=false} 表示「不在选点模式」，
 * 客户端收到就把高亮全撤掉；这时候 {@code cells} 是空的。</p>
 */
public record SetupGridPayload(boolean selecting, int size, int step, int settleMinDistance, byte[] cells)
        implements CustomPacketPayload {

    /** 2048 盘 = 256×256 格。 */
    public static final int MAX_CELLS = 256 * 256;

    public static final CustomPacketPayload.Type<SetupGridPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "setup_grid"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetupGridPayload> STREAM_CODEC =
            StreamCodec.of(SetupGridPayload::write, SetupGridPayload::read);

    /** 不在选点模式（撤高亮）的最小包。 */
    public static SetupGridPayload off() {
        return new SetupGridPayload(false, 0, 8, 0, new byte[0]);
    }

    /** 栅格一行多少格（1024 盘 + 步长 8 = 128）。 */
    public int width() {
        return step <= 0 ? 0 : (size + step - 1) / step;
    }

    /** 世界坐标 → 原因码；越界给 OUT_OF_BOUNDS。 */
    public com.yumo233.worldbox.sandbox.SetupSites.Reason reasonAt(int x, int z) {
        int width = width();
        if (width <= 0 || x < 0 || z < 0 || x >= size || z >= size) {
            return com.yumo233.worldbox.sandbox.SetupSites.Reason.OUT_OF_BOUNDS;
        }
        int gx = x / step;
        int gz = z / step;
        int index = gz * width + gx;
        if (index < 0 || index >= cells.length || index >= width * width) {
            return com.yumo233.worldbox.sandbox.SetupSites.Reason.OUT_OF_BOUNDS;
        }
        int code = cells[index] & 0xFF;
        com.yumo233.worldbox.sandbox.SetupSites.Reason[] values = com.yumo233.worldbox.sandbox.SetupSites.Reason.values();
        return code < values.length ? values[code] : com.yumo233.worldbox.sandbox.SetupSites.Reason.OUT_OF_BOUNDS;
    }

    private static void write(RegistryFriendlyByteBuf buf, SetupGridPayload payload) {
        buf.writeBoolean(payload.selecting);
        buf.writeVarInt(payload.size);
        buf.writeVarInt(payload.step);
        buf.writeVarInt(payload.settleMinDistance);
        buf.writeByteArray(payload.cells);
    }

    private static SetupGridPayload read(RegistryFriendlyByteBuf buf) {
        boolean selecting = buf.readBoolean();
        int size = buf.readVarInt();
        int step = buf.readVarInt();
        int minDistance = buf.readVarInt();
        byte[] cells = buf.readByteArray(MAX_CELLS);
        if (selecting && (size <= 0 || step <= 0 || cells.length == 0)) {
            throw new io.netty.handler.codec.DecoderException(
                    "worldbox 选点栅格不合法: size=" + size + " step=" + step + " cells=" + cells.length);
        }
        return new SetupGridPayload(selecting, size, step, minDistance, cells);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
