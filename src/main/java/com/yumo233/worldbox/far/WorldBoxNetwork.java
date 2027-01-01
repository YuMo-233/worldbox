package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.AreaSelectPayload;
import com.yumo233.worldbox.net.BuildGrowthInbox;
import com.yumo233.worldbox.net.BuildGrowthPayload;
import com.yumo233.worldbox.net.BuildGrowthViewPayload;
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
 * <p>模拟快照和建筑更新在网络线程解码。快照交给客户端主线程，建筑更新按观看编号合并。
 * 其余消息由接收端主线程处理。高度图拼片后交给 {@link FarTerrainInbox}。</p>
 */
public final class WorldBoxNetwork {
    /** 网络协议版本，改包结构时跟着改（M4：+模拟快照包、+选中包 → "2"；M6：+选点栅格、+投部落 → "3"；
     * 顾问：+AI 动作 / 回执 → "4"；建筑基准、增量和观看请求 → "9"；居民职业快照 → "10"；
     * 移除成就同步 → "11"；居民个体外观同步 → "12"；按区块同步树位图 → "13"；地表矿石 → "14"）。 */
    private static final String VERSION = "14";

    private static final SandboxHeightmapAssembly ASSEMBLY = new SandboxHeightmapAssembly();

    private WorldBoxNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(VERSION);
        // 快照单独使用网络线程，下面的注册链仍从主线程开始。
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
                // 建筑基准和增量在网络线程解码，观看请求及后续消息回到主线程。
                .executesOn(HandlerThread.NETWORK)
                .playToClient(
                        BuildGrowthPayload.TYPE,
                        BuildGrowthPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleBuildGrowth)
                .executesOn(HandlerThread.MAIN)
                .playToServer(
                        BuildGrowthViewPayload.TYPE,
                        BuildGrowthViewPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleBuildGrowthView)
                // M4：点选（客户端 → 服务端），切到服务端主线程改选中并立刻回推快照
                .playToServer(
                        SimSelectPayload.TYPE,
                        SimSelectPayload.STREAM_CODEC,
                        WorldBoxNetwork::handleSelect)
                // Item 403 Phase 5：玩家圈地（客户端 → 服务端），服务端记录史官事件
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

    /** 客户端主线程把树位置表交给 {@link TreeSitesInbox}，按收包顺序合并。 */
    private static void handleTreeSites(TreeSitesPayload payload, IPayloadContext context) {
        if (acceptBoard(payload.boardId(), context)) {
            TreeSitesInbox.offer(payload);
        }
    }

    private static void handleBuildGrowth(BuildGrowthPayload payload, IPayloadContext context) {
        var connection = context.connection();
        BuildGrowthInbox inbox = BuildGrowthInbox.CLIENT;
        if (!inbox.accepts(connection, payload.viewId())) {
            return;
        }
        BuildGrowth.Update update = BuildGrowth.decode(payload.data());
        if (update == null) {
            WorldBoxMod.LOGGER.warn("[worldbox] 建城生长包解不开（{} 字节）", payload.data().length);
            return;
        }
        inbox.offer(connection, payload.viewId(), update);
    }

    private static void handleBuildGrowthView(BuildGrowthViewPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.getServer() != null) {
            CityBuilder.watchGrowth(player.getServer(), player, payload.viewId());
        }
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

    /** 客户端主线程登记动作回执，顾问在客户端刻读取。 */
    private static void handleAiActionResult(AiActionResultPayload payload, IPayloadContext context) {
        com.yumo233.worldbox.net.AiActionResultInbox.offer(payload);
    }

    /** 客户端主线程登记选点栅格，供渲染时读取。 */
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

    /** 圈地：服务端主线程写进史官事件日志 / 年表。 */
    private static void handleAreaSelect(AreaSelectPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                if (GameService.isTrial(player.getServer()) && !GameService.trialCommander(player)) {
                    return;
                }
                SimControl sim = SimHost.peek(player.getServer());
                if (sim != null) {
                    sim.recordAreaSelection(payload.x0(), payload.z0(), payload.x1(), payload.z1());
                }
            }
        });
    }

    private static boolean acceptBoard(long board, IPayloadContext context) {
        if (!FarTerrainClient.acceptsBoardPackets(context.connection(), context.player())) return false;
        long previous = TreeSitesInbox.boardId();
        if (!TreeSitesInbox.acceptBoard(board)) return false;
        if (board != previous) {
            ASSEMBLY.reset();
            FarTerrainInbox.clear();
        }
        return true;
    }

    private static void handleHeightmap(SandboxHeightmapPayload payload, IPayloadContext context) {
        if (!acceptBoard(payload.boardId(), context)) return;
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
