package com.yumo233.worldbox.game;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 把对局状态推给客户端：设置界面、状态条都靠它。
 *
 * <p>推的时机：每 {@value #PUSH_INTERVAL_TICKS} tick 算一次「状态指纹」，变了就推；
 * 另外点按钮有回执时立刻单独推一份（带 {@code message}），让点的人马上看到成没成。</p>
 *
 * <p>包是按人打的：{@code canControl} 跟「这个人是不是房主/上帝」有关。</p>
 */
public final class GameUiSyncService {

    /** 5 tick ≈ 0.25 秒一查，够跟上天数 / 选点进度的变化。 */
    private static final int PUSH_INTERVAL_TICKS = 5;

    private static final Map<MinecraftServer, String> SIGNATURES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> COUNTDOWN = new IdentityHashMap<>();

    private GameUiSyncService() {}

    /** 测试用：清掉指纹与倒计时，免得跨用例「指纹没变所以不推」。 */
    public static void resetForTesting() {
        SIGNATURES.clear();
        COUNTDOWN.clear();
    }

    /** 立刻给所有人推一份（阶段流转、规则变更之后用）。 */
    public static void pushNow(MinecraftServer server) {
        if (server == null) {
            return;
        }
        SIGNATURES.put(server, signature(server));
        COUNTDOWN.put(server, PUSH_INTERVAL_TICKS);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player, payloadFor(server, player, ""));
        }
    }

    /**
     * 组装一份状态包（界面 / 状态条都读它）。
     *
     * <p>公开出来是为了让门禁能直接断言「推出去的内容」，不用去截网络包。</p>
     */
    public static GameUiStatePayload payloadFor(MinecraftServer server, ServerPlayer player, String message) {
        return buildPayload(server, player, message);
    }

    /** 给单个玩家推一份带回执的状态（点按钮之后用）。 */
    public static void pushTo(ServerPlayer player, String message) {
        if (player == null || player.getServer() == null) {
            return;
        }
        // 先给所有人刷新一遍（阶段 / 规则 / 人数都可能变了），最后再单独给点按钮的人补一份带
        // 回执的——inbox 只留最新一份，顺序反了回执会被覆盖掉，点的人就永远看不到成败。
        pushNow(player.getServer());
        send(player, payloadFor(player.getServer(), player, message));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Pre event) {
        MinecraftServer server = event.getServer();
        Integer left = COUNTDOWN.get(server);
        int next = left == null ? PUSH_INTERVAL_TICKS : left - 1;
        if (next > 0) {
            COUNTDOWN.put(server, next);
            return;
        }
        COUNTDOWN.put(server, PUSH_INTERVAL_TICKS);
        String signature = signature(server);
        if (signature.equals(SIGNATURES.get(server))) {
            return;
        }
        SIGNATURES.put(server, signature);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player, payloadFor(server, player, ""));
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SIGNATURES.remove(event.getServer());
        COUNTDOWN.remove(event.getServer());
    }

    private static String signature(MinecraftServer server) {
        GameState state = GameService.state(server);
        return state.phase() + "|" + state.round() + "|" + GameService.day(server) + "|"
                + GameService.speed(server) + "|" + GameService.participantCount(server) + "|"
                + GameService.placedCount(server) + "|" + GameService.survivors(server) + "|"
                + state.rules().summary() + "|" + SimHost.autoDisastersEnabled(server);
    }

    private static GameUiStatePayload buildPayload(MinecraftServer server, ServerPlayer player, String message) {
        GameState state = GameService.state(server);
        int phase = switch (state.phase()) {
            case IDLE -> GameUiStatePayload.PHASE_IDLE;
            case PLACING -> GameUiStatePayload.PHASE_PLACING;
            case RUNNING -> GameUiStatePayload.PHASE_RUNNING;
            case ENDED -> GameUiStatePayload.PHASE_ENDED;
        };
        int speed = GameService.speed(server);
        List<String> ruleLines = List.of(state.rules().describeLines().split("\n"));
        var fields = GameUiStatePayload.uiFields(state.rules(), SimHost.autoDisastersEnabled(server));
        // 选图页与准备厅显示实际建国人数，保留旧局的原始规则值。
        if (state.trial() || state.phase() == GamePhase.ENDED || state.phase() == GamePhase.IDLE && state.round() == 0) {
            int population = Math.max(state.rules().startPopulation(),
                    com.yumo233.worldbox.sandbox.SetupService.TRIAL_MIN_POPULATION);
            fields = fields.stream().map(entry -> entry.startsWith("startPopulation|")
                    ? "startPopulation|" + population : entry).toList();
        }
        return new GameUiStatePayload(
                phase,
                state.round(),
                GameService.day(server),
                speed,
                GameService.participantCount(server),
                GameService.placedCount(server),
                GameService.survivors(server),
                speed == 0,
                HostCheck.isHostOrGod(player),
                state.rules().aiCanDeclareWarOnPlayer(),
                fields,
                ruleLines,
                message, state.memoryId());
    }

    private static void send(ServerPlayer player, GameUiStatePayload payload) {
        // GameTest 的假连接没有通道，直接跳过（和 SetupSyncService 同一个坑）。
        if (player.connection == null || !player.connection.hasChannel(GameUiStatePayload.TYPE)) {
            return;
        }
        PacketDistributor.sendToPlayer(player, payload);
    }
}
