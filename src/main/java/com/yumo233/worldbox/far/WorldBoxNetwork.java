package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 世界盒子自己的网络包登记处。
 *
 * <p>目前只有一个包：服务端把整张沙盘高度图（zlib 压过一次）切片发给玩家。
 * 收包这头只做「拼片 + 丢进 {@link FarTerrainInbox}」，解包和建几何都在客户端后台线程干，
 * 所以这个类里<b>没有一行客户端专属代码</b>，专用服务器上加载也没问题。</p>
 */
public final class WorldBoxNetwork {
    /** 网络协议版本，改包结构时跟着改。 */
    private static final String VERSION = "1";

    private static final SandboxHeightmapAssembly ASSEMBLY = new SandboxHeightmapAssembly();

    private WorldBoxNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION).playToClient(
                SandboxHeightmapPayload.TYPE,
                SandboxHeightmapPayload.STREAM_CODEC,
                WorldBoxNetwork::handleHeightmap);
    }

    private static void handleHeightmap(SandboxHeightmapPayload payload, IPayloadContext context) {
        byte[] whole;
        try {
            whole = ASSEMBLY.accept(payload.transferId(), payload.partIndex(), payload.partCount(),
                    payload.totalBytes(), payload.data());
        } catch (RuntimeException e) {
            WorldBoxMod.LOGGER.error("[worldbox] 高度图分片拼装失败（第 {}/{} 片）",
                    payload.partIndex() + 1, payload.partCount(), e);
            return;
        }
        if (whole == null) {
            return;
        }
        WorldBoxMod.LOGGER.info("[worldbox] 收到完整高度图：{} 字节（{} 片）", whole.length, payload.partCount());
        FarTerrainInbox.offer(whole);
    }
}
