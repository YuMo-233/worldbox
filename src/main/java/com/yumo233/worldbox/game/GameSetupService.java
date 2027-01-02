package com.yumo233.worldbox.game;

import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.game.GameRules.Field;
import com.yumo233.worldbox.net.GameSetupActionPayload;
import com.yumo233.worldbox.net.TrialServer;
import com.yumo233.worldbox.sandbox.SetupService;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 对局设置界面的<b>服务端唯一入口</b>。
 *
 * <p>AUI 上的按钮（改规则 / 开始 / 下一局 / 结束 / 暂停 / 恢复）不直接调 {@link GameService}，
 * 一律走这里：先通过 {@link HostCheck#isHostOrGod(ServerPlayer)} 校验本局房主或 god 标签，和
 * {@code /worldbox game} 同一套权限，再把 {@link GameService} 的 {@link GameService.Outcome}
 * 原样回给点按钮的人。</p>
 *
 * <p>规则改动是<b>热生效</b>的：{@code GameService.setRule} 自己会调 {@code applyHotRule}，
 * 改完下一 tick 服务端就变了，不用等到下一局。</p>
 */
public final class GameSetupService {

    /** 界面能发起的动作。 */
    public static final String ACTION_RULE = "rule";
    public static final String ACTION_START = "start";
    public static final String ACTION_NEXT = "next";
    public static final String ACTION_END = "end";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";
    public static final String ACTION_RESET = "reset";

    private GameSetupService() {}

    /**
     * 改一条规则。
     *
     * @param fieldKey 规则字段键（见 {@link Field#keys()}）
     * @param value    原始值（不预解析，交给 {@link GameRules#set(Field, String)} 校验并给文案）
     */
    public static GameService.Outcome rule(ServerPlayer player, String fieldKey, String value) {
        MinecraftServer server = player.getServer();
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        if (fieldKey == null || fieldKey.isBlank()) {
            return GameService.Outcome.fail("要改哪条规则？传一个字段名（可用字段：" + Field.keys() + "）");
        }
        if (value == null || value.isBlank()) {
            return GameService.Outcome.fail("规则值不能是空的");
        }
        return GameService.setRule(server, fieldKey.trim(), value.trim());
    }

    /** 房主确认预制地图后开准备大厅。存档恢复和开发开局各自保留原路径。 */
    public static GameService.Outcome startPreset(ServerPlayer player, String presetId, String aiCount) {
        if (!HostCheck.isHost(player)) return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        RealmMapPreset preset = RealmMapPreset.find(presetId).orElse(null);
        if (preset == null) return GameService.Outcome.fail("请选择可用的预制地图");
        int count;
        try {
            count = Integer.parseInt(aiCount);
        } catch (NumberFormatException invalid) {
            return GameService.Outcome.fail("AI 邻国数量须为 0 到 8");
        }
        return TrialServer.openPreset(player, preset, count);
    }

    /** 开放给显式开发模式的旧开局路径。 */
    public static GameService.Outcome start(ServerPlayer player) {
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        if (GameService.isTrial(player.getServer())) {
            return GameService.Outcome.fail(HostCheck.TRIAL_LOBBY_ONLY);
        }
        return GameService.start(player.getServer());
    }

    /** 点「下一局」：按规则种子重建沙盘，回到选点。 */
    public static GameService.Outcome next(ServerPlayer player) {
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        if (GameService.isTrial(player.getServer())) {
            return GameService.Outcome.fail(HostCheck.TRIAL_LOBBY_ONLY);
        }
        return GameService.next(player.getServer());
    }

    /** 点「结束」：当前局结束（时间暂停，人留在沙盘看结果）。 */
    public static GameService.Outcome end(ServerPlayer player) {
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        return GameService.end(player.getServer());
    }

    /** 试玩发 field="round" 和当前局号。普通对局的设置按钮仍发两个空字段。 */
    public static GameService.Outcome timeControl(ServerPlayer player, boolean pause, String field, String value) {
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        MinecraftServer server = player.getServer();
        GameState state = GameService.state(server);
        boolean matchesRound = state.trial()
                ? state.round() > 0 && "round".equals(field) && Integer.toString(state.round()).equals(value)
                : "".equals(field) && "".equals(value);
        if (!matchesRound) {
            return GameService.Outcome.fail("对局已变化或未指定当前局，时间设置未生效。");
        }
        return pause ? GameService.pause(server) : GameService.resume(server);
    }

    /**
     * 点「清空重来」：把已投名单、沙盘和存档一起清掉（Item 328）。
     *
     * <p>这是设置界面唯一会<b>真的丢东西</b>的按钮，所以服务端自己再判一次确认串：
     * 界面上「点两下」只是防手滑，拦不住手搓的包。{@code token} 不等于
     * {@link GameSetupActionPayload#RESET_TOKEN} 时直接拒，任何状态都不动。</p>
     */
    public static GameService.Outcome reset(ServerPlayer player, String token) {
        if (!HostCheck.isHostOrGod(player)) {
            return GameService.Outcome.fail(HostGate.DENY_MESSAGE);
        }
        if (GameService.isTrial(player.getServer())) {
            return GameService.Outcome.fail(HostCheck.TRIAL_LOBBY_ONLY);
        }
        if (!GameService.developmentOpening(player.getServer())) {
            return GameService.Outcome.fail(GameService.SELECT_PRESET);
        }
        if (!GameSetupActionPayload.RESET_TOKEN.equals(token)) {
            return GameService.Outcome.fail("清空需要二次确认，已取消");
        }
        SetupService.Outcome outcome = SetupService.reset(player.getServer());
        return outcome.ok()
                ? GameService.Outcome.ok(outcome.message())
                : GameService.Outcome.fail(outcome.message());
    }
}
