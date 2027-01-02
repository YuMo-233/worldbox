package com.yumo233.worldbox.command;

import java.util.List;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * {@code /worldbox diplo ...}：信箱、宣战、求和、联盟、附庸。
 *
 * <p>权限分工（工单 §1.6）：</p>
 * <ul>
 *   <li>任何玩家都能看<b>自己</b>的收件箱 / 发件箱、自己所在联盟、自己的附庸；</li>
 *   <li>{@code op / god} 可以带 {@code <polityId>} 看别人家的，也可以看全服联盟表。</li>
 * </ul>
 *
 * <p>权限判定放在 executor 里而不是节点 {@code requires} 里（和 {@link GameCommands} 一个道理）：
 * Brigadier 的节点门槛会把命令在解析层直接挡掉，玩家只看到「未知命令」，拿不到本模组统一的拒绝文案。</p>
 */
public final class DiplomacyCommands {

    private DiplomacyCommands() {
    }

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("diplo")
                .executes(context -> brief(context.getSource()))
                .then(Commands.literal("inbox")
                        .executes(context -> inbox(context.getSource(), null))
                        .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                .executes(context -> inbox(context.getSource(),
                                        IntegerArgumentType.getInteger(context, "polityId")))))
                .then(Commands.literal("send")
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (MailType type : MailType.values()) {
                                        builder.suggest(type.name());
                                    }
                                    return builder.buildFuture();
                                })
                                .then(Commands.argument("target", IntegerArgumentType.integer(1))
                                        .executes(context -> send(context.getSource(),
                                                StringArgumentType.getString(context, "type"),
                                                IntegerArgumentType.getInteger(context, "target"),
                                                ""))
                                        .then(Commands.argument("note", StringArgumentType.greedyString())
                                                .executes(context -> send(context.getSource(),
                                                        StringArgumentType.getString(context, "type"),
                                                        IntegerArgumentType.getInteger(context, "target"),
                                                        StringArgumentType.getString(context, "note")))))))
                .then(Commands.literal("respond")
                        .then(Commands.argument("mailId", LongArgumentType.longArg(1L))
                                .then(Commands.literal("accept")
                                        .executes(context -> respond(context.getSource(),
                                                LongArgumentType.getLong(context, "mailId"),
                                                MailStatus.ACCEPTED, null, null))
                                        .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                                .executes(context -> respond(context.getSource(),
                                                        LongArgumentType.getLong(context, "mailId"),
                                                        MailStatus.ACCEPTED, null,
                                                        IntegerArgumentType.getInteger(context, "polityId")))))
                                .then(Commands.literal("reject")
                                        .executes(context -> respond(context.getSource(),
                                                LongArgumentType.getLong(context, "mailId"),
                                                MailStatus.REJECTED, null, null))
                                        .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                                .executes(context -> respond(context.getSource(),
                                                        LongArgumentType.getLong(context, "mailId"),
                                                        MailStatus.REJECTED, null,
                                                        IntegerArgumentType.getInteger(context, "polityId")))))
                                .then(Commands.literal("counter")
                                        .then(Commands.argument("type", StringArgumentType.word())
                                                .suggests((context, builder) -> {
                                                    for (MailType type : MailType.values()) {
                                                        builder.suggest(type.name());
                                                    }
                                                    return builder.buildFuture();
                                                })
                                                .executes(context -> respond(context.getSource(),
                                                        LongArgumentType.getLong(context, "mailId"),
                                                        MailStatus.COUNTERED,
                                                        StringArgumentType.getString(context, "type"), null))
                                                .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                                        .executes(context -> respond(context.getSource(),
                                                                LongArgumentType.getLong(context, "mailId"),
                                                                MailStatus.COUNTERED,
                                                                StringArgumentType.getString(context, "type"),
                                                                IntegerArgumentType.getInteger(
                                                                        context, "polityId"))))))))
                .then(Commands.literal("alliance")
                        .then(Commands.literal("list")
                                .executes(context -> allianceList(context.getSource(), null))
                                .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                        .executes(context -> allianceList(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "polityId")))))
                        .then(Commands.literal("rename")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> allianceRename(context.getSource(),
                                                StringArgumentType.getString(context, "name"))))))
                .then(Commands.literal("vassal")
                        .then(Commands.literal("list")
                                .executes(context -> vassalList(context.getSource(), null))
                                .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                        .executes(context -> vassalList(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "polityId"))))));
    }

    // ---------------------------------------------------------------- 查询

    private static int brief(CommandSourceStack source) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int self = selfPolity(sim, source);
        String text = "外交办公室："
                + (self > 0 ? "你的国 #" + self + describePolity(sim.polity(self)) : "你还没有国")
                + "；信箱 " + sim.mails().size() + " 封，联盟 "
                + sim.diplomacyAlliances().size() + " 个。"
                + "\n可用：/worldbox diplo inbox | send <类型> <目标> [附言] | respond <信id> accept|reject|counter <类型> [polityId]"
                + " | alliance list | alliance rename <新名> | vassal list"
                + "\n答复末尾可以带 <polityId>：op / 上帝能代某个 AI 王国作答（普通玩家带了也只按自己的国算）"
                + "\n附庸和平退出：附庸发 send RELEASE_VASSAL <宗主>，宗主发 send RELEASE_VASSAL <附庸>，"
                + "对方 respond accept 即可（不打仗、不掉声望；造反那条路照样在）";
        return success(source, text);
    }

    private static int inbox(CommandSourceStack source, Integer askedPolityId) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int polityId = resolvePolity(sim, source, askedPolityId);
        if (polityId < 0) {
            return failure(source, "没有 #" + askedPolityId + " 这个王国");
        }
        if (polityId == 0) {
            return failure(source, "你还没有国，先建一个城再说");
        }
        List<DiplomacyMail> received = sim.inbox(polityId);
        List<DiplomacyMail> sent = sim.outbox(polityId);
        StringBuilder text = new StringBuilder();
        text.append("#").append(polityId).append(" ").append(polityName(sim, polityId))
                .append(" 的收件箱（").append(received.size()).append(" 封）：");
        if (received.isEmpty()) {
            text.append("\n（空）");
        }
        for (DiplomacyMail mail : received) {
            text.append('\n').append(describeMail(sim, mail));
        }
        text.append("\n发件箱（").append(sent.size()).append(" 封）：");
        if (sent.isEmpty()) {
            text.append("\n（空）");
        }
        for (DiplomacyMail mail : sent) {
            text.append('\n').append(describeMail(sim, mail));
        }
        return success(source, text.toString());
    }

    private static int allianceList(CommandSourceStack source, Integer askedPolityId) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        StringBuilder text = new StringBuilder();
        if (!isOpOrGod(source)) {
            // 普通玩家只看自己那个联盟
            int self = selfPolity(sim, source);
            if (self <= 0) {
                return failure(source, "你还没有国，也不在联盟里");
            }
            Alliance mine = sim.allianceOf(self);
            text.append(mine == null ? "你不在任何联盟里" : describeAlliance(sim, mine));
            return success(source, text.toString());
        }
        text.append("全服联盟（").append(sim.diplomacyAlliances().size()).append(" 个）：");
        if (sim.diplomacyAlliances().isEmpty()) {
            text.append("\n（一个都没有）");
        }
        for (Alliance alliance : sim.diplomacyAlliances()) {
            text.append('\n').append(describeAlliance(sim, alliance));
        }
        return success(source, text.toString());
    }

    private static int vassalList(CommandSourceStack source, Integer askedPolityId) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int polityId = resolvePolity(sim, source, askedPolityId);
        if (polityId < 0) {
            return failure(source, "没有 #" + askedPolityId + " 这个王国");
        }
        if (polityId == 0) {
            return failure(source, "你还没有国，没有附庸可看");
        }
        Polity self = sim.polity(polityId);
        List<Polity> vassals = sim.vassalsOf(polityId);
        StringBuilder text = new StringBuilder();
        text.append("#").append(polityId).append(" ").append(polityName(sim, polityId));
        if (self != null && self.vassalOf > 0) {
            text.append("（是 #").append(self.vassalOf).append(" ").append(polityName(sim, self.vassalOf))
                    .append(" 的附庸");
            long until = sim.daysUntilTribute(polityId);
            if (until >= 0) {
                text.append("，距下次上缴 ").append(until).append(" 天");
            }
            int owed = -sim.tributeDeltaOf(polityId);
            if (owed > 0) {
                text.append("，已上缴兵 ").append(owed);
            }
            text.append("）");
        }
        text.append(" 的附庸（").append(vassals.size()).append(" 个）：");
        if (vassals.isEmpty()) {
            text.append("\n（没有）");
        }
        for (Polity vassal : vassals) {
            int owed = -sim.tributeDeltaOf(vassal.id);
            long until = sim.daysUntilTribute(vassal.id);
            text.append('\n').append("#").append(vassal.id).append(' ').append(vassal.name)
                    .append(" 兵").append(vassal.totalTroops()).append(" 城").append(vassal.cityIds.size());
            if (owed > 0) {
                text.append(" 已上缴兵").append(owed);
            }
            if (until >= 0) {
                text.append(" 距下次上缴").append(until).append("天");
            }
        }
        return success(source, text.toString());
    }

    /**
     * 给自己的联盟改名（item 214 M10）。
     *
     * <p>外交面板 / 名牌 / 联盟列表读的都是 {@code Alliance.name} 本体，改完三处自然同步；
     * 面板靠服务端每 20 tick 的状态包刷新，所以命令这边只推一次就够了。</p>
     */
    private static int allianceRename(CommandSourceStack source, String name) {
        if (!canAct(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int self = selfPolity(sim, source);
        if (self <= 0) {
            return failure(source, "你还没有国，没有联盟可改名");
        }
        SimControl.MailResult result = sim.renameAlliance(self, name);
        if (result.ok()) {
            // 面板靠服务端每 20 tick 的状态包刷新，改完立刻推一份，不用等人等下个周期
            com.yumo233.worldbox.net.DiplomacyService.pushNow(source.getServer());
        }
        return reply(source, result);
    }

    // ---------------------------------------------------------------- 动作

    private static int send(CommandSourceStack source, String typeRaw, int targetPolityId, String note) {
        if (!canAct(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        MailType type = MailType.parse(typeRaw);
        if (type == null) {
            return failure(source, "没这种外交类型：「" + typeRaw + "」。可用：DECLARE_WAR / PEACE / ALLIANCE / "
                    + "BREAK_ALLIANCE / BETRAY / VASSAL / THREAT / RELEASE_VASSAL"
                    + "（也可以写中文：宣战 / 求和 / 结盟 / 解盟 / 背叛 / 附庸 / 威胁 / 解除附庸）");
        }
        int from = selfPolity(sim, source);
        if (from <= 0) {
            return failure(source, "你还没有国，发不了外交信");
        }
        SimControl.MailResult result = sim.sendMail(from, targetPolityId, type, note);
        return reply(source, result);
    }

    /**
     * 答复一封外交信。
     *
     * @param askedPolityId 以哪个王国的身份答复，{@code null} = 调用者自己的国；op / 剧本脚本可以
     *                      带一个 AI 王国的 id 代它作答（权限与 {@code inbox} 的 {@code <polityId>} 一致）
     */
    private static int respond(CommandSourceStack source, long mailId, MailStatus decision, String counterTypeRaw,
            Integer askedPolityId) {
        if (!canAct(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        boolean trial = GameService.isTrial(source.getServer());
        boolean mayActForOthers = !trial && (GameService.isCompetitiveRound(source.getServer())
                ? GodPermissions.allowed(source)
                : isOpOrGod(source));
        int own = selfPolity(sim, source);
        if (trial && askedPolityId != null && askedPolityId != own) {
            return failure(source, "只能代表自己的王国答复");
        }
        boolean askedExists = askedPolityId != null && sim.polity(askedPolityId) != null;
        int self = DiplomacyActor.resolve(askedPolityId, mayActForOthers, own, askedExists);
        if (self < 0) {
            return failure(source, "没有 #" + askedPolityId + " 这个王国");
        }
        if (self <= 0) {
            return failure(source, "你还没有国，答复不了外交信");
        }
        MailType counterType = null;
        if (decision == MailStatus.COUNTERED) {
            counterType = MailType.parse(counterTypeRaw);
            if (counterType == null) {
                return failure(source, "反提要写个类型（DECLARE_WAR / PEACE / ALLIANCE / VASSAL / THREAT…）");
            }
        }
        return reply(source, sim.respondMail(mailId, self, decision, counterType));
    }

    // ---------------------------------------------------------------- 工具

    private static boolean canAct(CommandSourceStack source) {
        if (GameService.isTrial(source.getServer())) {
            ServerPlayer player = source.getPlayer();
            if (!GameService.trialCommander(player)) {
                source.sendFailure(Component.literal("只有本局参战者可以处理外交"));
                return false;
            }
            if (!RealmCommandAccess.canIssue(player)) {
                source.sendFailure(Component.literal("请在沙盘内退出旁观后再处理外交"));
                return false;
            }
            return true;
        }
        if (GameService.isCompetitiveRound(source.getServer())
                && GameService.phase(source.getServer()) != GamePhase.RUNNING) {
            source.sendFailure(Component.literal("对局进行中才能处理外交"));
            return false;
        }
        return true;
    }

    private static SimControl sim(CommandSourceStack source) {
        SimControl sim = SimHost.get(source.getServer());
        if (sim == null) {
            source.sendFailure(Component.literal("沙盘维度没起来（服务端还没准备好，稍后重试）"));
            return null;
        }
        return sim;
    }

    /**
     * 调用者自己的王国。自由沙盘兼容旧的默认王国，多人局只认 UUID 绑定。
     */
    private static int selfPolity(SimControl sim, CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        boolean trial = GameService.isTrial(source.getServer());
        if (trial && (player == null || !GameService.trialCommander(player))) {
            return 0;
        }
        if (player != null) {
            int bound = sim.playerPolityId(player.getUUID().toString());
            if (bound > 0 && sim.polity(bound) != null) {
                return bound;
            }
        }
        return trial || GameService.isCompetitiveRound(source.getServer()) ? 0 : sim.playerPolityId();
    }

    /**
     * {@code <polityId>} 参数只有 op / god 能用；没传或没权限就用调用者自己的。查不到返回 -1。
     *
     * <p>判定本身在 {@link DiplomacyActor}（不碰 {@code net.minecraft}，有单测钉）。</p>
     */
    private static int resolvePolity(SimControl sim, CommandSourceStack source, Integer askedPolityId) {
        boolean askedExists = askedPolityId != null && sim.polity(askedPolityId) != null;
        return DiplomacyActor.resolve(askedPolityId, isOpOrGod(source), selfPolity(sim, source), askedExists);
    }

    private static boolean isOpOrGod(CommandSourceStack source) {
        return !GameService.isTrial(source.getServer())
                && (source.hasPermission(2) || GodPermissions.isGod(source));
    }

    private static String describeMail(SimControl sim, DiplomacyMail mail) {
        StringBuilder text = new StringBuilder();
        text.append('#').append(mail.id).append(' ').append(mail.type.label())
                .append(' ').append(polityName(sim, mail.fromPolityId)).append(" → ")
                .append(polityName(sim, mail.toPolityId))
                .append(" 第").append(mail.createdDay).append("天 ").append(mail.status.label());
        if (mail.counterId > 0) {
            text.append("（反提 #").append(mail.counterId).append("）");
        }
        if (mail.note != null && !mail.note.isBlank()) {
            text.append(" 「").append(mail.note).append("」");
        }
        return text.toString();
    }

    private static String describeAlliance(SimControl sim, Alliance alliance) {
        AllianceBonuses bonuses = alliance.allianceBonuses();
        StringBuilder text = new StringBuilder();
        text.append("联盟 #").append(alliance.id).append(' ').append(alliance.name)
                .append(" 等级").append(alliance.level)
                .append("（").append(bonuses.describe()).append("）")
                .append(" 成员 ");
        boolean first = true;
        for (Integer memberId : alliance.memberPolityIds) {
            if (!first) {
                text.append("、");
            }
            first = false;
            text.append('#').append(memberId).append(' ').append(polityName(sim, memberId));
        }
        if (first) {
            text.append("（空）");
        }
        return text.toString();
    }

    private static String describePolity(Polity polity) {
        return polity == null ? "（不存在）" : " " + polity.name + " 兵" + polity.totalTroops()
                + " 声望" + polity.renown;
    }

    private static String polityName(SimControl sim, int polityId) {
        Polity polity = sim.polity(polityId);
        return polity == null ? "#" + polityId : polity.name;
    }

    private static int reply(CommandSourceStack source, SimControl.MailResult result) {
        WorldBoxMod.LOGGER.info("[worldbox] diplo 回执（{}）：{}",
                result.ok() ? "成功" : "失败", result.message().replace('\n', ' '));
        if (result.ok()) {
            source.sendSuccess(() -> Component.literal(result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal(result.message()));
        return 0;
    }

    private static int success(CommandSourceStack source, String text) {
        WorldBoxMod.LOGGER.info("[worldbox] diplo：{}", text.replace('\n', ' '));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int failure(CommandSourceStack source, String text) {
        source.sendFailure(Component.literal(text));
        return 0;
    }
}
