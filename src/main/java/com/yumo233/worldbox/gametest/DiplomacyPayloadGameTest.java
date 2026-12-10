package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;

import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.DiplomacyActionPayload;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.sim.DiplomacyPanelModel;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 外交两条包的编解码往返（G317）。
 *
 * <p>为什么放在 GameTest 而不是单测：{@code STREAM_CODEC} 是
 * {@code StreamCodec<FriendlyByteBuf, ...>}，跑它得看见 {@code net.minecraft} 与 {@code io.netty}，
 * 而本仓库的单测源集只有 JUnit（moddev 的 unitTest 模式会跟 yumoai 撞导出包，见 build.gradle 注释）。
 * 这里借真服务端进程的类路径跑，不碰 {@code SimHost}、不开客户端。</p>
 *
 * <p>钉四件事：往返后每个字段还在；超限列表在写侧就截断（否则读侧的
 * {@code DecoderException} 会把整包读炸）；恶意长度被读侧拒；空 action 被拒。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class DiplomacyPayloadGameTest {

    /** G317：编解码往返与畸形包拒绝。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "g317")
    public static void diplomacy_payloads_round_trip(GameTestHelper helper) {
        DiplomacyViewPayload original = new DiplomacyViewPayload(
                7, 23L, true, "寄出去了",
                List.of(new DiplomacyViewPayload.MailView(11L, 3, "赤岩王国（3 号）", 7, "我的国（7 号）",
                        20L, MailType.VASSAL.ordinal(), 0, 2, "要么臣服要么开打")),
                List.of(new DiplomacyViewPayload.MailView(12L, 7, "我的国（7 号）", 3, "赤岩王国（3 号）",
                        21L, MailType.THREAT.ordinal(), 1, 4, "别碰我的边境")),
                List.of(new DiplomacyViewPayload.AllianceView(2, "北方同盟", 1, 15L, List.of("甲国", "乙国"))),
                List.of(new DiplomacyViewPayload.TargetView(3, "赤岩王国（3 号）",
                        DiplomacyPanelModel.StanceLabel.WAR.ordinal(), 120, 4, 0, "")),
                List.of("与「乙国」停战到第 30 天"),
                1,
                List.of(new DiplomacyViewPayload.VassalView(9, "乙国（9 号）", 40, 2)),
                new DiplomacyViewPayload.SuzerainView(2, "北方同盟（2 号）"));

        DiplomacyViewPayload decoded = roundTripView(original);
        check(original.equals(decoded), "状态包往返之后每个字段都要一模一样，实际：" + decoded);

        // 写侧按上限截断，读侧才不会因为长度越界抛
        List<DiplomacyViewPayload.MailView> manyMails = new ArrayList<>();
        for (int i = 0; i < DiplomacyViewPayload.MAIL_LIMIT + 8; i++) {
            manyMails.add(new DiplomacyViewPayload.MailView(i, 1, "甲", 2, "乙", 0L,
                    MailType.THREAT.ordinal(), 0, 1, ""));
        }
        List<DiplomacyViewPayload.TargetView> manyTargets = new ArrayList<>();
        for (int i = 0; i < DiplomacyViewPayload.TARGET_LIMIT + 4; i++) {
            manyTargets.add(new DiplomacyViewPayload.TargetView(i + 1, "国",
                    DiplomacyPanelModel.StanceLabel.NEUTRAL.ordinal(), 10, 1, 0, ""));
        }
        List<DiplomacyViewPayload.VassalView> manyVassals = new ArrayList<>();
        for (int i = 0; i < DiplomacyViewPayload.VASSAL_LIMIT + 4; i++) {
            manyVassals.add(new DiplomacyViewPayload.VassalView(i + 1, "附庸", 10, 1));
        }
        DiplomacyViewPayload capped = new DiplomacyViewPayload(7, 1L, false, "", manyMails, manyMails,
                List.of(), manyTargets, List.of(), 0, manyVassals, null);
        check(roundTripView(capped).equals(capped), "超限列表截断之后要能正常往返");

        // 动作包三条路
        DiplomacyActionPayload send = DiplomacyActionPayload.ofSend(3, MailType.DECLARE_WAR, "最后通牒");
        DiplomacyActionPayload sendBack = roundTripAction(send);
        check(send.equals(sendBack), "发信包往返要一致，实际：" + sendBack);
        check(sendBack.mailType() == MailType.DECLARE_WAR, "往返后类型还得是宣战");

        DiplomacyActionPayload counter = DiplomacyActionPayload.ofRespond(11L,
                DiplomacyActionPayload.OPTION_COUNTER, MailType.PEACE);
        DiplomacyActionPayload counterBack = roundTripAction(counter);
        check(counter.equals(counterBack), "答复包往返要一致，实际：" + counterBack);
        check(counterBack.counterType() == MailType.PEACE, "往返后反提类型还得是求和");

        check(DiplomacyActionPayload.ofList().equals(roundTripAction(DiplomacyActionPayload.ofList())),
                "列信箱动作往返要一致");
        check(DiplomacyActionPayload.ofAlliances().equals(
                roundTripAction(DiplomacyActionPayload.ofAlliances())), "列联盟动作往返要一致");

        String longNote = "边".repeat(SimRules.MAX_MAIL_NOTE_CHARS + 20);
        DiplomacyActionPayload cut = DiplomacyActionPayload.ofSend(3, MailType.THREAT, longNote);
        check(cut.note().length() == SimRules.MAX_MAIL_NOTE_CHARS, "正文超限要在构造时截断");
        check(cut.equals(roundTripAction(cut)), "截断之后要能正常往返");

        // 畸形包：读侧必须抛，而不是分配一个巨型列表
        FriendlyByteBuf huge = new FriendlyByteBuf(Unpooled.buffer());
        huge.writeVarInt(7);
        huge.writeVarLong(1L);
        huge.writeBoolean(false);
        huge.writeUtf("");
        huge.writeVarInt(0);
        huge.writeVarInt(999);
        check(throwsOnDecodeView(huge), "恶意列表长度要让解码抛异常");

        FriendlyByteBuf blank = new FriendlyByteBuf(Unpooled.buffer());
        blank.writeUtf("");
        check(throwsOnDecodeAction(blank), "空 action 要让解码抛异常");

        System.out.println("[diplomacy-payload] diplomacy_payloads_round_trip ok");
        helper.succeed();
    }

    // ------------------------------------------------------------ 脚手架

    private static DiplomacyViewPayload roundTripView(DiplomacyViewPayload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        DiplomacyViewPayload.STREAM_CODEC.encode(buf, payload);
        return DiplomacyViewPayload.STREAM_CODEC.decode(buf);
    }

    private static DiplomacyActionPayload roundTripAction(DiplomacyActionPayload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        DiplomacyActionPayload.STREAM_CODEC.encode(buf, payload);
        return DiplomacyActionPayload.STREAM_CODEC.decode(buf);
    }

    private static boolean throwsOnDecodeView(FriendlyByteBuf buf) {
        try {
            DiplomacyViewPayload.STREAM_CODEC.decode(buf);
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    private static boolean throwsOnDecodeAction(FriendlyByteBuf buf) {
        try {
            DiplomacyActionPayload.STREAM_CODEC.decode(buf);
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
