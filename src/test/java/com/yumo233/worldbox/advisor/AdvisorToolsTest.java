package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.tool.AiTool;
import com.yumo233.yumoai.tool.ToolReply;

/**
 * 五个工具的注册面与参数校验（工单 §3，G252）。
 *
 * <p>全部走假 {@link AdvisorTools.Backend}：工具层不碰 Minecraft，直接喂 JSON 字符串，
 * 断言「谁被拒、拒的理由里有没有能给模型看的数字」。</p>
 */
class AdvisorToolsTest {

    @Test
    void fiveToolsWithChineseDescriptionsAndValidSchema() {
        List<AiTool> tools = AdvisorTools.all(new FakeBackend());
        List<String> names = new ArrayList<>();
        for (AiTool tool : tools) {
            names.add(tool.name());
            assertFalse(tool.description().isBlank(), tool.name() + " 缺描述");
            assertTrue(tool.description().length() > 10, tool.name() + " 描述太短，模型看不懂参数怎么填");
            assertFalse(tool.humanLabel().isBlank(), tool.name() + " 缺中文短名（工具观察者会显示它）");
            // 单测的 classpath 上没有 Gson（主源集从 NeoForge 那边拿），所以只看字面量：
            // schema 必须是对象、必须有 properties，且本身能被 JDK 之外的解析器接受 —— 这里退一步查字符串。
            String schema = tool.inputSchemaJson();
            assertTrue(schema.startsWith("{\"type\":\"object\""), tool.name() + " 的 schema 顶层必须是 object：" + schema);
            assertTrue(schema.contains("\"properties\""), tool.name() + " 的 schema 缺 properties：" + schema);
            assertTrue(schema.contains("\"required\""), tool.name() + " 的 schema 缺 required：" + schema);
        }
        assertEquals(List.of(AdvisorTools.QUERY_WORLD, AdvisorTools.QUERY_POLITY,
                AdvisorTools.SET_CITY_POLICY, AdvisorTools.ORDER_ARMY, AdvisorTools.SEND_MAIL), names);

        // 宣战的「要玩家确认」必须写在描述里，否则模型会当成已经打完了
        AiTool mail = tools.get(4);
        assertTrue(mail.description().contains("玩家确认"), "send_mail 描述要写明宣战/背叛要玩家确认：" + mail.description());
    }

    @Test
    void invalidPolicyIsRejected() {
        FakeBackend backend = new FakeBackend();
        AiTool tool = tool(backend, AdvisorTools.SET_CITY_POLICY);
        Recorder reply = new Recorder();

        tool.execute("{\"cityIds\":[1,2],\"policy\":\"attack\"}", reply);

        assertTrue(reply.failed, "非法 policy 应失败，实际：" + reply.message);
        assertTrue(reply.message.contains("muster"), "失败文案要把合法值列给模型：" + reply.message);
        assertTrue(backend.cityPolicyCalls == 0, "校验没过就不该打到后端");
    }

    @Test
    void tooManyCityIdsIsRejected() {
        FakeBackend backend = new FakeBackend();
        AiTool tool = tool(backend, AdvisorTools.SET_CITY_POLICY);
        Recorder reply = new Recorder();

        StringBuilder json = new StringBuilder("{\"cityIds\":[");
        for (int i = 1; i <= AdvisorToolArgs.MAX_CITY_IDS + 1; i++) {
            if (i > 1) {
                json.append(',');
            }
            json.append(i);
        }
        json.append("],\"policy\":\"muster\"}");

        tool.execute(json.toString(), reply);

        assertTrue(reply.failed, "超 64 座应失败，实际：" + reply.message);
        assertTrue(reply.message.contains(Integer.toString(AdvisorToolArgs.MAX_CITY_IDS)),
                "失败文案里要带上限：" + reply.message);
        assertTrue(backend.cityPolicyCalls == 0, "校验没过就不该打到后端");
    }

    @Test
    void missingArmyIdIsRejectedAndMissingTargetMeansHold() {
        FakeBackend backend = new FakeBackend();
        AiTool tool = tool(backend, AdvisorTools.ORDER_ARMY);

        Recorder missing = new Recorder();
        tool.execute("{}", missing);
        assertTrue(missing.failed, "缺 armyId 应失败，实际：" + missing.message);
        assertTrue(missing.message.contains("armyId"), "失败文案要点名缺的字段：" + missing.message);

        Recorder hold = new Recorder();
        tool.execute("{\"armyId\":7}", hold);
        assertFalse(hold.failed, "只给 armyId 应成功（= 原地驻守），实际：" + hold.message);
        assertEquals(7, backend.lastArmyId);
        assertEquals(0, backend.lastTargetCityId, "没给 targetCityId 就是 0（驻守）");
    }

    @Test
    void sendMailPassesKindAndTrimsText() {
        FakeBackend backend = new FakeBackend();
        AiTool tool = tool(backend, AdvisorTools.SEND_MAIL);
        Recorder reply = new Recorder();

        String longText = "  " + "宣".repeat(260) + "  ";
        tool.execute("{\"toPolityId\":2,\"kind\":\"declare_war\",\"text\":\"" + longText + "\"}", reply);

        assertFalse(reply.failed, "参数合法应走到后端，实际：" + reply.message);
        assertEquals(2, backend.lastToPolityId);
        assertEquals(AdvisorMailKind.DECLARE_WAR, backend.lastKind, "宣战要按 needsPlan 走确认，不能悄悄降级");
        assertEquals(AdvisorToolArgs.MAX_MAIL_CHARS, backend.lastText.length(), "正文应截到 200 字");
        assertFalse(backend.lastConfirmed, "没写 confirmed 就是 false（先暂存、等玩家点头）");

        Recorder confirmed = new Recorder();
        tool.execute("{\"toPolityId\":2,\"kind\":\"declare_war\",\"text\":\"打\",\"confirmed\":\"true\"}", confirmed);
        assertFalse(confirmed.failed, "确认标记写字符串也要认，实际：" + confirmed.message);
        assertTrue(backend.lastConfirmed, "confirmed 应传到后端（玩家刚点过确认）");
    }

    @Test
    void replyIsShortenedAndBrokenJsonIsRejected() {
        FakeBackend backend = new FakeBackend();
        backend.world = "城".repeat(900);
        AiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        Recorder reply = new Recorder();
        query.execute("", reply);
        assertFalse(reply.failed, "空参数是合法的（query_world 不要参数）");
        assertTrue(reply.message.length() <= AdvisorTools.MAX_REPLY_CHARS,
                "回执应截到 " + AdvisorTools.MAX_REPLY_CHARS + " 字，实际 " + reply.message.length());

        Recorder broken = new Recorder();
        query.execute("{not json", broken);
        assertTrue(broken.failed, "坏 JSON 应失败，实际：" + broken.message);
        assertNotNull(broken.message);
    }

    // ---------------------------------------------------------------- 脚手架

    private static AiTool tool(AdvisorTools.Backend backend, String name) {
        return AdvisorTools.all(backend).stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** 记下最后一次参数、默认全部成功。 */
    private static final class FakeBackend implements AdvisorTools.Backend {
        String world = "第 42 天，一切正常";
        int cityPolicyCalls;
        int lastArmyId;
        int lastTargetCityId;
        int lastToPolityId;
        AdvisorMailKind lastKind;
        String lastText = "";
        boolean lastConfirmed;

        @Override
        public String worldSummary() {
            return world;
        }

        @Override
        public String politySummary(int polityId) {
            return "国家 #" + polityId;
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy) {
            cityPolicyCalls++;
            return AdvisorTools.Result.ok("改好了 " + cityIds.size() + " 座");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId) {
            lastArmyId = armyId;
            lastTargetCityId = targetCityId;
            return AdvisorTools.Result.ok("下好令了");
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            lastToPolityId = toPolityId;
            lastKind = kind;
            lastText = text;
            lastConfirmed = confirmed;
            return AdvisorTools.Result.ok("收到");
        }
    }

    /** 收一条回执。 */
    private static final class Recorder implements ToolReply {
        boolean failed;
        String message = "";

        @Override
        public void ok(String message) {
            this.failed = false;
            this.message = message;
        }

        @Override
        public void fail(String message) {
            this.failed = true;
            this.message = message;
        }
    }
}
