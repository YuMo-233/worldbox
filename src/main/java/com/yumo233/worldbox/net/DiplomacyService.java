package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.Stance;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 外交面板的服务端一半：动作分派 + 状态推送。
 *
 * <p><b>权限口径（工单 §1）</b>：发信人 / 答复人永远是 {@code ServerPlayer} 自己绑定的王国
 * （{@code SandboxSim.playerPolityId}）。客户端包里的 {@code toPolityId} 只是「寄给谁」，
 * {@code mailId} 指向的信也必须寄给自己 —— {@code DiplomacyOffice.respond} 会拦「这封信不是寄给你的」。
 * 所以上帝也没法替别人回信；{@code HostCheck.isHostOrGod} 只用来决定界面上那句提示怎么显示。</p>
 */
public final class DiplomacyService {

    /** 20 tick = 1 秒推一次。信箱变化没人抢秒表，一秒足够跟手。 */
    public static final int PUSH_INTERVAL_TICKS = 20;

    private static final Map<MinecraftServer, Integer> COUNTDOWN = new IdentityHashMap<>();

    private DiplomacyService() {}

    /** 测试用：清掉推送倒计时。 */
    public static void resetForTesting() {
        COUNTDOWN.clear();
    }

    // ------------------------------------------------------------------ 动作

    /** 客户端包的正式入口：从服务端当前沙盘里找自己的王国。 */
    public static GameService.Outcome handle(ServerPlayer player, DiplomacyActionPayload payload) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return GameService.Outcome.fail("服务端还没准备好");
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return GameService.Outcome.fail("还没开局：沙盘还没建起来");
        }
        if (GameService.state(server).phase() != GamePhase.RUNNING) {
            return GameService.Outcome.fail("对局不在进行中，先开局再发外交信");
        }
        if (GameService.isTrial(server) && !GameService.trialCommander(player)) {
            return GameService.Outcome.fail("只有本局参战者可以处理外交");
        }
        if (GameService.isTrial(server) && (DiplomacyActionPayload.ACTION_SEND.equals(payload.action())
                || DiplomacyActionPayload.ACTION_RESPOND.equals(payload.action())) && !RealmCommandAccess.canIssue(player)) {
            return GameService.Outcome.fail("请在沙盘内退出旁观后再处理外交。");
        }
        int self = sim.playerPolityId(player.getUUID().toString());
        if (self == 0) {
            return GameService.Outcome.fail("你还没有王国：先在对局里选块地建城");
        }
        return apply(sim, self, payload);
    }

    /**
     * 纯逻辑那一半：不碰 {@code ServerPlayer} / 维度，只在一台 {@link SimControl} 上执行。
     *
     * <p>GameTest 直接走这里（跟 {@code AiActionService.apply} 一个套路），
     * 网络入口 {@link #handle} 校验完阶段和身份后也落到这里。</p>
     */
    public static GameService.Outcome apply(SimControl sim, int selfPolityId, DiplomacyActionPayload payload) {
        if (sim == null || selfPolityId <= 0) {
            return GameService.Outcome.fail("你还没有王国");
        }
        return switch (payload.action()) {
            case DiplomacyActionPayload.ACTION_LIST, DiplomacyActionPayload.ACTION_ALLIANCES ->
                    // 列表就是重推一份最新视图，动作本身没有副作用。
                    GameService.Outcome.ok("");
            case DiplomacyActionPayload.ACTION_SEND -> {
                MailType type = payload.mailType();
                if (type == null) {
                    yield GameService.Outcome.fail("不认识的信件类型");
                }
                yield translate(sim.sendMail(selfPolityId, payload.toPolityId(), type, payload.note()));
            }
            case DiplomacyActionPayload.ACTION_RESPOND -> {
                MailStatus decision = switch (payload.option()) {
                    case DiplomacyActionPayload.OPTION_ACCEPT -> MailStatus.ACCEPTED;
                    case DiplomacyActionPayload.OPTION_REJECT -> MailStatus.REJECTED;
                    case DiplomacyActionPayload.OPTION_COUNTER -> MailStatus.COUNTERED;
                    default -> null;
                };
                if (decision == null) {
                    yield GameService.Outcome.fail("不认识的答复方式：" + payload.option());
                }
                if (decision == MailStatus.COUNTERED && payload.counterType() == null) {
                    yield GameService.Outcome.fail("反提要说明用什么类型的信");
                }
                yield translate(sim.respondMail(payload.mailId(), selfPolityId, decision,
                        payload.counterType(), payload.note()));
            }
            default -> GameService.Outcome.fail("不认识的外交动作：" + payload.action());
        };
    }

    private static GameService.Outcome translate(SimControl.MailResult result) {
        return result.ok() ? GameService.Outcome.ok(result.message())
                : GameService.Outcome.fail(result.message());
    }

    // ------------------------------------------------------------------ 视图

    /** 按收包人身份拼一份视图（服务端现算剩余秒数）。 */
    public static DiplomacyViewPayload payloadFor(MinecraftServer server, ServerPlayer player, String message) {
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return DiplomacyViewPayload.empty(message);
        }
        boolean trial = GameService.isTrial(server);
        int self = trial && !GameService.trialCommander(player) ? 0 : sim.playerPolityId(player.getUUID().toString());
        return view(sim, self, !trial && HostCheck.isHostOrGod(player), message);
    }

    /** 视图唯一的产地：面板和 AI 参谋读的都是它。 */
    public static DiplomacyViewPayload view(SimControl sim, int polityId, boolean canControl, String message) {
        if (sim == null || polityId <= 0) {
            return new DiplomacyViewPayload(Math.max(0, polityId), sim == null ? 0L : sim.day(),
                    canControl, message, List.of(), List.of(), List.of(), List.of(), List.of(), 0,
                    DiplomacyViewPayload.VassalView.NONE, List.of());
        }
        long day = sim.day();
        long tick = sim.diplomacy().tickCount;
        List<DiplomacyViewPayload.MailView> inbox = mails(sim, sim.inbox(polityId), tick);
        List<DiplomacyViewPayload.MailView> outbox = mails(sim, sim.outbox(polityId), tick);
        int pending = 0;
        for (DiplomacyViewPayload.MailView mail : inbox) {
            if (mail.statusOrdinal() == MailStatus.PENDING.ordinal()) {
                pending++;
            }
        }
        return new DiplomacyViewPayload(polityId, day, canControl, message, inbox, outbox,
                alliances(sim), targets(sim, polityId), truces(sim, polityId, day),
                pending, overlordView(sim, sim.overlordOf(polityId)),
                vassals(sim, polityId));
    }

    /** 我的宗主（没有返回 {@link DiplomacyViewPayload.VassalView#NONE}）。 */
    private static DiplomacyViewPayload.VassalView overlordView(SimControl sim, Polity polity) {
        if (polity == null) {
            return DiplomacyViewPayload.VassalView.NONE;
        }
        return new DiplomacyViewPayload.VassalView(polity.id, shortName(sim, polity.id),
                polity.totalTroops(), polity.cityIds.size(),
                (int) sim.daysUntilTribute(polity.id),
                sim.tributeDeltaOf(polity.id));
    }

    /** 我名下的附庸（item 208 面板要看得见的那一份）。 */
    private static List<DiplomacyViewPayload.VassalView> vassals(SimControl sim, int polityId) {
        List<DiplomacyViewPayload.VassalView> out = new ArrayList<>();
        for (Polity vassal : sim.vassalsOf(polityId)) {
            if (out.size() >= DiplomacyViewPayload.VASSAL_LIMIT) {
                break;
            }
            out.add(new DiplomacyViewPayload.VassalView(vassal.id, shortName(sim, vassal.id),
                    vassal.totalTroops(), vassal.cityIds.size(),
                    (int) sim.daysUntilTribute(vassal.id),
                    sim.tributeDeltaOf(vassal.id)));
        }
        return out;
    }

    /** 写信区那几行：所有别的王国（不超过 {@link DiplomacyViewPayload#TARGET_LIMIT}）。 */
    private static List<DiplomacyViewPayload.TargetView> targets(SimControl sim, int polityId) {
        List<DiplomacyViewPayload.TargetView> out = new ArrayList<>();
        Polity self = sim.polity(polityId);
        for (Polity polity : sim.polities()) {
            if (polity.id == polityId || out.size() >= DiplomacyViewPayload.TARGET_LIMIT) {
                continue;
            }
            // 「已经是别人的附庸」：我自己那份附庸关系由 stance 说（my_vassal），
            // 这里只带第三方宗主（戊→己 这种），否则界面上分不清「我的附庸」和「别人的附庸」。
            int suzerainId = polity.vassalOf == polityId ? 0 : Math.max(0, polity.vassalOf);
            out.add(new DiplomacyViewPayload.TargetView(polity.id, shortName(sim, polity.id),
                    stanceOf(sim, self, polity),
                    polity.totalTroops(), polity.cityIds.size(), suzerainId,
                    suzerainId > 0 ? shortName(sim, suzerainId) : ""));
        }
        return out;
    }

    /**
     * 目标这一行的立场，按<b>我这一侧的一句话</b>归一，取第一个成立的：
     * 我的附庸 → 我的宗主 → 交战 → 停战 → 盟友 → 中立。
     *
     * <p><b>停战为什么排在联盟前面</b>：{@code startTruce} 只记停战到期日、不动 {@code Stance}
     * （见 {@code DiplomacyOffice.startTruce}），所以「同盟 + 停战期」同时成立的两国
     * 在最外层读到的是 {@code ALLIANCE}；而玩家关心的是「现在打着没」。先把停战期说清楚，
     * 免得界面上写着盟友、城下还在冷却。
     *
     * <p>{@code TENSION} 并到「宣战」：它是开战前的紧张态，界面上没有单独一个词，
     * 也不许落到「中立」去（那是假话）。</p>
     */
    private static DiplomacyViewPayload.StanceView stanceOf(SimControl sim, Polity self, Polity other) {
        if (self == null) {
            return DiplomacyViewPayload.StanceView.NEUTRAL;
        }
        if (other.vassalOf == self.id) {
            return DiplomacyViewPayload.StanceView.MY_VASSAL;
        }
        if (self.vassalOf == other.id) {
            return DiplomacyViewPayload.StanceView.MY_SUZERAIN;
        }
        Stance stance = sim.stance(self.id, other.id);
        if (stance == Stance.WAR || stance == Stance.TENSION) {
            return DiplomacyViewPayload.StanceView.WAR;
        }
        if (sim.isInTruce(self.id, other.id)) {
            return DiplomacyViewPayload.StanceView.TRUCE;
        }
        if (stance == Stance.ALLIANCE) {
            return DiplomacyViewPayload.StanceView.ALLIANCE;
        }
        return DiplomacyViewPayload.StanceView.NEUTRAL;
    }

    private static List<DiplomacyViewPayload.MailView> mails(SimView sim, List<DiplomacyMail> source,
                                                            long tick) {
        List<DiplomacyViewPayload.MailView> out = new ArrayList<>();
        for (DiplomacyMail mail : source) {
            if (out.size() >= DiplomacyViewPayload.MAIL_LIMIT) {
                break;
            }
            // 回复窗口按真实 tick 计（Item 312）：剩多少 tick 折成秒，20 tick = 1 秒。
            int secondsLeft = mail.pending()
                    ? (int) Math.max(0L, (SimRules.REPLY_WINDOW_TICKS - (tick - mail.createdTick)) / 20L)
                    : 0;
            out.add(new DiplomacyViewPayload.MailView(mail.id, mail.fromPolityId, polityName(sim, mail.fromPolityId),
                    mail.toPolityId, polityName(sim, mail.toPolityId), mail.createdDay, mail.type.ordinal(),
                    mail.status.ordinal(), secondsLeft, mail.note));
        }
        return out;
    }

    /**
     * 「联盟」一栏列**全服**的联盟，不只列自己参与的（item 216）。
     *
     * <p>为什么不是「我参与的」：这一栏是给玩家看世界格局的，自己没入盟时整栏空着，
     * 玩家就看不到谁跟谁结盟了；而且旧实现还按 3 行硬截断，第 4 个联盟起直接消失。
     * 现在按 {@link DiplomacyViewPayload#ALLIANCE_LIMIT}（8 行）给，行池也按 8 行铺。</p>
     */
    private static List<DiplomacyViewPayload.AllianceView> alliances(SimControl sim) {
        List<DiplomacyViewPayload.AllianceView> out = new ArrayList<>();
        for (Alliance alliance : sim.diplomacyAlliances()) {
            if (out.size() >= DiplomacyViewPayload.ALLIANCE_LIMIT) {
                break;
            }
            List<String> members = new ArrayList<>();
            for (int memberId : alliance.memberPolityIds) {
                if (members.size() >= DiplomacyViewPayload.MEMBER_LIMIT) {
                    break;
                }
                members.add(shortName(sim, memberId));
            }
            out.add(new DiplomacyViewPayload.AllianceView(alliance.id, alliance.name, alliance.level,
                    alliance.foundedDay, members, alliance.colorArgb));
        }
        return out;
    }

    private static List<String> truces(SimControl sim, int polityId, long day) {
        List<String> out = new ArrayList<>();
        for (Polity other : sim.polities()) {
            if (other.id == polityId || out.size() >= DiplomacyViewPayload.TRUCE_LIMIT) {
                continue;
            }
            long until = sim.truceUntilDay(polityId, other.id);
            if (until > day) {
                out.add("与「" + shortName(sim, other.id) + "」停战到第 " + until + " 天");
            }
        }
        return out;
    }

    private static String polityName(SimView sim, int polityId) {
        return shortName(sim, polityId) + "（" + polityId + " 号）";
    }

    private static String shortName(SimView sim, int polityId) {
        Polity polity = sim.polity(polityId);
        String name = polity == null ? "" : polity.name;
        return name == null || name.isBlank() ? polityId + " 号国" : name;
    }

    // ------------------------------------------------------------------ 推送

    /** 立刻给全服每个玩家推一份（没有沙盘就什么都不做）。 */
    public static void pushNow(MinecraftServer server) {
        if (SimHost.peek(server) == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player, payloadFor(server, player, ""));
        }
    }

    /** 动作回执：给发起人单发一份带 {@code message} 的视图。 */
    public static void pushTo(ServerPlayer player, String message) {
        if (player == null || player.getServer() == null) {
            return;
        }
        send(player, payloadFor(player.getServer(), player, message));
    }

    private static void send(ServerPlayer player, DiplomacyViewPayload payload) {
        // GameTest 的假连接没有通道，直接发会抛「unregistered payload」。
        if (player == null || player.connection == null
                || !player.connection.hasChannel(DiplomacyViewPayload.TYPE)) {
            return;
        }
        PacketDistributor.sendToPlayer(player, payload);
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int left = COUNTDOWN.getOrDefault(server, 0);
        if (left > 0) {
            COUNTDOWN.put(server, left - 1);
            return;
        }
        COUNTDOWN.put(server, PUSH_INTERVAL_TICKS);
        pushNow(server);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        COUNTDOWN.remove(event.getServer());
    }
}
