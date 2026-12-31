package com.yumo233.worldbox.gametest;

import java.util.List;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.advisor.MailDigest;
import com.yumo233.worldbox.advisor.MailLabeler;
import com.yumo233.worldbox.advisor.MailWatch;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.DiplomacyService;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 外交信箱与参谋汇报在真服务端进程里的行为（工单 §1 / §3，G318 ~ G320）。
 *
 * <p>跟 {@link AdvisorActionGameTest} 一样不碰 {@code SimHost}：直接 new 一台定死 seed 的
 * {@link SimControl}，测的是「网络包进来之后那一半」。信箱视图走
 * {@link DiplomacyService#view}（面板和参谋读的是同一个产地），汇报节流走 {@link MailWatch}。</p>
 *
 * <p>每个用例独占一个 batch：{@code GameService} 的阶段是全局的，并发会互相拧走。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class AdvisorMailGameTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ G318

    /** G318：只有收信人自己能答复；第三方（哪怕客户端说自己就是收信人也不行）被拒且信还是待答复。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g318")
    public static void only_receiver_can_answer_mail(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int c = sim.foundPolity("丙国", 0xFF00FF00);
        var sent = sim.diplomacy().send(sim, a, b, MailType.THREAT, "把城南那块地让出来");
        check(sent.ok() && sent.mail() != null, "用例前提：威胁信应发得出去，实际：" + sent.message());
        long mailId = sent.mail().id;

        AiActionResultPayload denied = AiActionService.apply(sim, c, respond(mailId, "accept"));
        check(!denied.ok(), "丙不该能答复寄给乙的信，实际：" + denied.message());
        check(denied.message().contains("不是寄给你的"),
                "失败文案要说清这封信不是他的，实际：" + denied.message());
        check(sim.diplomacy().mail(mailId).status == MailStatus.PENDING, "越权被拒之后信还得等乙答复");

        AiActionResultPayload accepted = AiActionService.apply(sim, b, respond(mailId, "reject"));
        check(accepted.ok(), "收信人应能拒绝，实际：" + accepted.message());
        check(sim.diplomacy().mail(mailId).status == MailStatus.REJECTED,
                "拒绝要落盘，实际 " + sim.diplomacy().mail(mailId).status);

        pass("only_receiver_can_answer_mail");
        helper.succeed();
    }

    // ------------------------------------------------------------ G319

    /** G319：参谋只在「待答复封数变多」时说一句；同一份视图不重复说，冷却期内压住。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g319")
    public static void advisor_reports_new_mail_once(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我国", 0xFFFF0000);
        int a = sim.foundPolity("甲国", 0xFF0000FF);
        int b = sim.foundPolity("乙国", 0xFF00FF00);
        sim.foundCityForce(me, 60, 60, 100, "我的城");
        sim.foundCityForce(a, 160, 60, 100, "甲城");

        DiplomacyViewPayload quiet = DiplomacyService.view(sim, me, true, "");
        check(quiet.pendingInbox() == 0, "开局信箱应是空的，实际 " + quiet.pendingInbox());
        MailWatch watch = new MailWatch();
        check(watch.onView(quiet, 0L, LABELS) == null, "没信时不该主动汇报");

        check(sim.diplomacy().send(sim, a, me, MailType.VASSAL, "").ok(), "用例前提：附庸要求应发得出去");
        DiplomacyViewPayload firstMail = DiplomacyService.view(sim, me, true, "");
        check(firstMail.pendingInbox() == 1, "待答复应该是 1 封，实际 " + firstMail.pendingInbox());
        String said = watch.onView(firstMail, 100L, LABELS);
        check(said != null && !said.isBlank(), "新信应该主动说一句，实际：" + said);
        check(watch.onView(firstMail, 200L, LABELS) == null, "同一份视图不该重复汇报");

        // 同一 tick 内又来一封：受冷却约束，先不说
        check(sim.diplomacy().send(sim, b, me, MailType.THREAT, "趁早投降").ok(), "用例前提：威胁信应发得出去");
        DiplomacyViewPayload secondMail = DiplomacyService.view(sim, me, true, "");
        check(secondMail.pendingInbox() == 2, "待答复应该是 2 封，实际 " + secondMail.pendingInbox());
        check(watch.onView(secondMail, 300L, LABELS) == null,
                "冷却期内的新增信应该压住，实际还是说了");
        String later = watch.onView(secondMail, 300L + MailWatch.COOLDOWN_TICKS, LABELS);
        check(later != null && !later.isBlank(), "冷却过后应该补一句，实际：" + later);
        check(watch.lastPending() == 2, "汇报器记的待答复封数应是 2，实际 " + watch.lastPending());

        pass("advisor_reports_new_mail_once");
        helper.succeed();
    }

    // ------------------------------------------------------------ G320

    /** G320：参谋改完城策，导出的 SimStateRecord（存档 / 客户端读的那份）里真变了。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g320")
    public static void sim_state_sees_ai_city_policy(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我国", 0xFFFF0000);
        int city = sim.foundCityForce(me, 60, 60, 100, "我的城");

        SimStateRecord.CityRecord before = cityOf(sim, city);
        check(!"muster".equals(before.policyId()), "用例前提：城策本来不是征兵，实际 " + before.policyId());

        AiActionResultPayload result = AiActionService.apply(sim, me,
                action(AiActionService.KIND_SET_CITY_POLICY, "muster", Integer.toString(city),
                        AiActionService.CONFIRMED));
        check(result.ok(), "改自己的城应成功，实际：" + result.message());
        check(sim.city(city).policy == CityPolicy.MUSTER, "模拟核心里城策应变成征兵");
        check("muster".equals(cityOf(sim, city).policyId()),
                "导出的 SimStateRecord 里城策也该是征兵，实际 " + cityOf(sim, city).policyId());

        pass("sim_state_sees_ai_city_policy");
        helper.succeed();
    }

    // ------------------------------------------------------------ 脚手架

    /** 真机上由 {@code DiplomacyText} 走语言键；这里只要一句非空中文，断言看的是「说没说」。 */
    private static final MailLabeler LABELS = new MailLabeler() {
        @Override
        public String kind(int typeOrdinal) {
            MailType[] types = MailType.values();
            return typeOrdinal >= 0 && typeOrdinal < types.length ? types[typeOrdinal].label() : "事";
        }

        @Override
        public String status(int statusOrdinal) {
            MailStatus[] states = MailStatus.values();
            return statusOrdinal >= 0 && statusOrdinal < states.length ? states[statusOrdinal].label() : "已结案";
        }

        @Override
        public String phrase(String key, Object... args) {
            if (MailDigest.KEY_HEADLINE.equals(key) && args.length > 0) {
                return args[0] + "来了封信";
            }
            return key;
        }
    };

    private static AiActionPayload action(String kind, String... args) {
        return new AiActionPayload(1, kind, List.of(args));
    }

    private static AiActionPayload respond(long mailId, String option) {
        return new AiActionPayload(1, AiActionService.KIND_RESPOND_MAIL,
                List.of(Long.toString(mailId), option, "", "", AiActionService.CONFIRMED));
    }

    private static SimStateRecord.CityRecord cityOf(SimControl sim, int cityId) {
        for (SimStateRecord.CityRecord record : sim.currentState().cities) {
            if (record.id() == cityId) {
                return record;
            }
        }
        throw new AssertionError("导出的状态里找不到城 " + cityId);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void pass(String name) {
        System.out.println("[advisor-mail] " + name + " ok");
    }
}
