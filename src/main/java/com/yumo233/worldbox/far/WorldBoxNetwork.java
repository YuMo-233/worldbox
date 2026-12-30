package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.AreaSelectPayload;
import com.yumo233.worldbox.net.BuildGrowthInbox;
import com.yumo233.worldbox.net.BuildGrowthPayload;
import com.yumo233.worldbox.net.PlaceTribePayload;
import com.yumo233.worldbox.net.SetupGridInbox;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.net.SimSelectPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotPayload;
import com.yumo233.worldbox.net.SimSnapshotStreamCodec;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SetupSyncService;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.net.SimSyncService;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;

/**
 * 世界盒子自己的网络包登记处。
 *
 * <p>目前只有一个包：服务端把整张沙盘高度图（zlib 压过一次）切片发给玩家。
 * 高度图收包后拼片并交给 {@link FarTerrainInbox}。模拟快照的客户端状态入口只在收包回调中调用。</p>
 */
public final class WorldBoxNetwork {
    /** 网络协议版本，改包结构时跟着改（M4：+模拟快照包、+选中包 → "2"；M6：+选点栅格、+投部落 → "3"；
     * 顾问：+AI 动作 / 回执 → "4"）。 */
    private static final String VERSION = "8";

    private static final SandboxHeightmapAssembly ASSEMBLY = new SandboxHeightmapAssembly();

    private WorldBoxNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(VERSION);
        // 仅这个包在网络线程解码。executesOn 返回一份新 registrar。
        registrar.executesOn(HandlerThread.NETWORK)
                .playToClient(SimSnapshotPayload.TYPE, SimSnapshotPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleSnapshot);
        registrar
                .playToClient(
                        SandboxHeightmapPayload.TYPE,
                        SandboxHeightmapPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleHeightmap)
                // Item 332：真实树位置表（服务端 → 客户端）；客户端只负责合并，重建在渲染帧里做
                .playToClient(
                        TreeSitesPayload.TYPE,
                        TreeSitesPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleTreeSites)
                // Item 372 P2：建城生长快照（服务端 → 客户端），客户端拿它做纯视觉插值
                .playToClient(
                        BuildGrowthPayload.TYPE,
                        BuildGrowthPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleBuildGrowth)
                // M4：点选（客户端 → 服务端），切到服务端主线程改选中并立刻回推快照
                .playToServer(
                        SimSelectPayload.TYPE,
                        SimSelectPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleSelect)
                // Item 403 Phase 5：玩家圈地（客户端 → 服务端），服务端记史官事件并解锁圈地成就
                .playToServer(
                        AreaSelectPayload.TYPE,
                        AreaSelectPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleAreaSelect)
                // M6：选点栅格（服务端 → 客户端），一次性下发，客户端只负责画绿/红
                .playToClient(
                        SetupGridPayload.TYPE,
                        SetupGridPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleSetupGrid)
                // M6：投部落（客户端 → 服务端），服务端复核合法性后建城
                .playToServer(
                        PlaceTribePayload.TYPE,
                        PlaceTribePayload.STREAM_CODEC,
                        WorldBoxNetwork::handlePlaceTribe)
                // 顾问：AI 参谋的动作（客户端 → 服务端），服务端校验归属后执行
                .playToServer(
                        AiActionPayload.TYPE,
                        AiActionPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleAiAction)
                // 顾问：动作回执（服务端 → 客户端），客户端拿去回话给模型
                .playToClient(
                        AiActionResultPayload.TYPE,
                        AiActionResultPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleAiActionResult);
    }

    /** 树位置表：网络线程解包后立刻丢给客户端主循环，合并逻辑在 {@link TreeSitesInbox} 下游。 */
    private static void handleTreeSites(TreeSitesPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> TreeSitesInbox.offer(payload));
    }

    private static void handleBuildGrowth(BuildGrowthPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> BuildGrowthInbox.offer(payload.data()));
    }

    /**
     * 参谋动作：切到服务端主线程 → 交给 {@link AiActionService}（阶段 / 归属 / 防刷都在那边）→
     * 结果原路发回给这个玩家。失败不踢人，只回一条带 actionId 的失败回执。
     */
    private static void handleAiAction(AiActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AiActionResultPayload result = AiActionService.handle(player.getServer(), player, payload);
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, result);
        });
    }

    /** 动作回执：网络线程只丢进 inbox，顾问在客户端 tick 里取（跟快照一个套路）。 */
    private static void handleAiActionResult(AiActionResultPayload payload, IPayloadContext context) {
        com.yumo233.worldbox.net.AiActionResultInbox.offer(payload);
    }

    /** 选点栅格：网络线程只丢进 inbox，渲染帧再取（跟快照一个套路）。 */
    private static void handleSetupGrid(SetupGridPayload payload, IPayloadContext context) {
        SetupGridInbox.offer(payload);
    }

    /**
     * 投部落：切到服务端主线程，复核合法性 → 建王国/建城 → 回一句结果。
     * 失败不踢人，只回一条系统消息。
     */
    private static void handlePlaceTribe(PlaceTribePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            // 对局选点阶段和 /worldbox game place 走同一个服务端入口（G128）。
            GameService.Outcome outcome = GameService.placeFromClient(player, payload.x(), payload.z(), payload.name());
            player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal(outcome.message()), false);
            if (outcome.ok()) {
                SetupSyncService.pushGrid(player.getServer());
            }
        });
    }

    /** 模拟快照：解包失败只记日志，不让一个坏包把连接踢了。 */
    private static void handleSnapshot(SimSnapshotPayload payload, IPayloadContext context) {
        SimSnapshot snapshot;
        try {
            snapshot = SimSnapshotStreamCodec.fromBytes(payload.data());
        } catch (RuntimeException e) {
            WorldBoxMod.LOGGER.error("[worldbox] 模拟快照解包失败（{} 字节）", payload.data().length, e);
            return;
        }
        context.enqueueWork(() -> SimClientState.receive(context.listener(), snapshot));
    }

    /** 点选：必须在服务端主线程改（会读模拟 / 发包）。 */
    private static void handleSelect(SimSelectPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                SimSyncService.select(player.getServer(), player, payload.kind(), payload.id());
            }
        });
    }

    /** 圈地：服务端主线程写进史官事件日志 / 年表，并解锁首次圈地成就。 */
    private static void handleAreaSelect(AreaSelectPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                SimControl sim = SimHost.peek(player.getServer());
                if (sim != null) {
                    sim.recordAreaSelection(payload.x0(), payload.z0(), payload.x1(), payload.z1());
                }
            }
        });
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
