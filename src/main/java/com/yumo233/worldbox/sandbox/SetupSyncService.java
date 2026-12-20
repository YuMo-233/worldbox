package com.yumo233.worldbox.sandbox;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * 把选点栅格推给客户端（M6）。
 *
 * <p>栅格是「算一次、推一次」的量：{@code setup start} / {@code setup three} / 玩家进沙盘时各推一次，
 * 平时不占带宽。退出选点模式就推 {@link SetupGridPayload#off()} 让客户端撤高亮。</p>
 */
public final class SetupSyncService {

    private static final Logger LOGGER = LogUtils.getLogger();

    private SetupSyncService() {}

    /** 把当前选点状态推给沙盘里的所有玩家。不在选点模式就推 off。 */
    public static void pushGrid(MinecraftServer server) {
        if (server == null) {
            return;
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null || sandbox.players().isEmpty()) {
            return;
        }
        SetupGridPayload payload = buildPayload(server);
        SetupSession session = SetupSession.get(server);
        for (ServerPlayer player : sandbox.players()) {
            send(player, payloadFor(session, player, payload));
        }
    }

    /** 只推给一个玩家（他刚进沙盘 / 刚登录）。 */
    public static void pushGridTo(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (!SandboxDimension.isSandbox(player.level())) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        send(player, payloadFor(SetupSession.get(server), player, buildPayload(server)));
    }

    /**
     * 通道没协商过就别发：GameTest 的假连接、原版客户端都没有 {@code worldbox:setup_grid} 通道，
     * NeoForge 的 {@code checkPacket} 会直接抛 {@code UnsupportedOperationException}，把指令链打断。
     */
    private static void send(ServerPlayer player, SetupGridPayload payload) {
        if (player.connection == null || !player.connection.hasChannel(SetupGridPayload.TYPE)) {
            return;
        }
        PacketDistributor.sendToPlayer(player, payload);
    }

    /**
     * 按玩家收口：投过部落的人收 {@code off()}，不再进/维持选点预览；没投过的收正常栅格。
     * 广播时栅格只算一次，这里只换包，不重算。
     */
    private static SetupGridPayload payloadFor(SetupSession session, ServerPlayer player, SetupGridPayload grid) {
        return SetupGridGate.shouldSelect(grid.selecting(), session.hasPlaced(player.getUUID()))
                ? grid
                : SetupGridPayload.off();
    }

    private static SetupGridPayload buildPayload(MinecraftServer server) {
        SetupSession session = SetupSession.get(server);
        if (!session.selecting()) {
            return SetupGridPayload.off();
        }
        SimView sim = SimHost.get(server);
        if (sim == null) {
            return SetupGridPayload.off();
        }
        SetupSites.Grid grid = SetupService.gridOf(server, sim);
        if (grid == null) {
            return SetupGridPayload.off();
        }
        LOGGER.info("[worldbox] 推送选点栅格：{}×{} 格（步长 {}），合法 {}/{}",
                grid.width(), grid.width(), grid.step(),
                (int) Math.round(grid.legalFraction() * grid.cells().length), grid.cells().length);
        return new SetupGridPayload(true, grid.size(), grid.step(), grid.settleMinDistance(), grid.cells());
    }

    /** 玩家进沙盘就补一份（他可能是在选点模式开始之后才进来的）。 */
    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && SandboxDimension.isSandbox(player.level())) {
            pushGridTo(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            pushGridTo(player);
            // 读档时读到坏档的那句提示（备份到哪、这次新建了世界）在启动阶段没人可发，
            // 攒到第一个人进来时说一遍；没有坏档时这里是空操作。
            SimSavedData.flushPendingNotice(player.getServer());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SetupSession.clear(event.getServer());
        // 进世界引导标记也按服务器清掉（跟 SetupSession 同寿命）。
        OnboardHintService.clear(event.getServer());
    }
}
