package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonParser;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.api.ApiTool;
import com.yumo233.yumoai.api.ApiToolReply;

/**
 * 参谋工具的注册面与参数校验（工单 §3、§5，G322）。
 *
 * <p>全部走假 {@link AdvisorTools.Backend}：工具层不碰 Minecraft，直接喂 JSON 字符串，
 * 断言「谁被拒、拒的理由里有没有能给模型看的数字」。</p>
 */
class AdvisorToolsTest {

    @Test
    void realmToolsWithChineseDescriptionsAndValidSchema() {
        List<ApiTool> tools = AdvisorTools.all(new FakeBackend());
        List<String> names = new ArrayList<>();
        for (ApiTool tool : tools) {
            names.add(tool.name());
            assertTrue(tool.name().matches("[a-z][a-z_]*"), "工具名必须全小写英文：" + tool.name());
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
                AdvisorTools.SET_CITY_POLICY, AdvisorTools.ORDER_ARMY,
                AdvisorTools.SCHEDULE_CITY_POLICY, AdvisorTools.SCHEDULE_ARMY, AdvisorTools.SEND_MAIL,
                AdvisorTools.READ_MAIL, AdvisorTools.DRAFT_MAIL, AdvisorTools.LIST_ALLIANCES,
                AdvisorTools.SETTLE_AT_POSITION, AdvisorTools.LOCAL_WORK, AdvisorTools.SETTLE_NEAR_WOODLAND,
                AdvisorTools.CITY_TREND, AdvisorTools.PREVIEW_COLONY, AdvisorTools.POLITY_ATTACK), names);

        // 模型从 schema 与描述得知何时查数字、何时查专题简报。
        ApiTool world = tool(new FakeBackend(), AdvisorTools.QUERY_WORLD);
        String worldSchema = world.inputSchemaJson();
        for (String scope : List.of("self", "world", "overview", "supply", "defense", "city", "woodland")) {
            assertTrue(worldSchema.contains("\"" + scope + "\""), "缺少 scope：" + scope);
            assertTrue(world.description().contains("scope=" + scope), "模型需要知道何时查：" + scope);
        }
        assertTrue(worldSchema.contains("\"city_id\""), "模型需要知道可指定城市");

        // 宣战的「要玩家确认」必须写在描述里，否则模型会当成已经打完了
        ApiTool mail = tool(new FakeBackend(), AdvisorTools.SEND_MAIL);
        assertTrue(mail.description().contains("玩家确认"), "send_mail 描述要写明宣战/背叛要玩家确认：" + mail.description());

        // 回信只起草、不发送：这句必须写在 draft_mail 描述里
        ApiTool draft = tool(new FakeBackend(), AdvisorTools.DRAFT_MAIL);
        assertTrue(draft.description().contains("只起草") && draft.description().contains("直接展示确认卡"),
                "draft_mail 描述要写明只起草、系统出确认卡：" + draft.description());

        // 调兵 / 改城策的确认闸门也要写在描述里（Item 495），否则模型会当成已经生效了
        ApiTool policy = tool(new FakeBackend(), AdvisorTools.SET_CITY_POLICY);
        assertTrue(policy.description().contains("玩家确认"),
                "set_city_policy 描述要写明要玩家确认：" + policy.description());
        ApiTool army = tool(new FakeBackend(), AdvisorTools.ORDER_ARMY);
        assertTrue(army.description().contains("玩家确认"),
                "order_army 描述要写明要玩家确认：" + army.description());
    }

    @Test
    void policyAndArmyToolsPassConfirmedFlagThrough() {
        // Item 495：confirmed 标记要原样透传后端 —— 不带默认 false，带 true 就真是 true
        FakeBackend policy = new FakeBackend();
        Recorder p1 = new Recorder();
        tool(policy, AdvisorTools.SET_CITY_POLICY).execute("{\"cityIds\":[1],\"policy\":\"muster\"}", p1);
        assertFalse(p1.failed, "参数合法应走到后端：" + p1.message);
        assertFalse(policy.lastConfirmed, "不带 confirmed 默认不确认");

        Recorder p2 = new Recorder();
        tool(policy, AdvisorTools.SET_CITY_POLICY).execute("{\"cityIds\":[1],\"policy\":\"muster\",\"confirmed\":true}", p2);
        assertFalse(p2.failed, "参数合法应走到后端：" + p2.message);
        assertTrue(policy.lastConfirmed, "confirmed=true 要原样传给后端");

        FakeBackend army = new FakeBackend();
        Recorder a1 = new Recorder();
        tool(army, AdvisorTools.ORDER_ARMY).execute("{\"armyId\":7,\"targetCityId\":12}", a1);
        assertFalse(a1.failed, "参数合法应走到后端：" + a1.message);
        assertFalse(army.lastConfirmed, "不带 confirmed 默认不确认");

        Recorder a2 = new Recorder();
        tool(army, AdvisorTools.ORDER_ARMY).execute("{\"armyId\":7,\"targetCityId\":12,\"confirmed\":true}", a2);
        assertFalse(a2.failed, "参数合法应走到后端：" + a2.message);
        assertTrue(army.lastConfirmed, "confirmed=true 要原样传给后端");
    }

    @Test
    void armyToolForwardsExplicitModeAndRejectsAnImpreciseId() {
        FakeBackend backend = new FakeBackend();
        ApiTool tool = tool(backend, AdvisorTools.ORDER_ARMY);
        Recorder recall = new Recorder();
        tool.execute("{\"armyId\":7,\"mode\":\"return_home\"}", recall);
        assertFalse(recall.failed, recall.message);
        assertEquals(7, backend.lastArmyId);
        assertEquals(0, backend.lastTargetCityId);
        assertEquals(ArmyOrderMode.RETURN_HOME, backend.lastArmyMode);
        assertFalse(backend.lastConfirmed);

        Recorder reinforce = new Recorder();
        tool.execute("{\"armyId\":7,\"targetCityId\":12,\"mode\":\"reinforce\"}", reinforce);
        assertFalse(reinforce.failed, reinforce.message);
        assertEquals(12, backend.lastTargetCityId);
        assertEquals(ArmyOrderMode.REINFORCE, backend.lastArmyMode);

        for (String input : List.of("{\"armyId\":7.5}", "{\"armyId\":4294967303}",
                "{\"armyId\":7,\"targetCityId\":12.5}", "{\"armyId\":7,\"mode\":\"unknown\"}")) {
            Recorder invalid = new Recorder();
            tool.execute(input, invalid);
            assertTrue(invalid.failed, input);
        }
        assertEquals(ArmyOrderMode.REINFORCE, backend.lastArmyMode);
    }

    @Test
    void readMailAndAllianceListGoToBackendAndAreShortened() {
        FakeBackend backend = new FakeBackend();
        backend.mailbox = "信".repeat(500);
        backend.alliances = "联盟与停战：既没联盟也没停战";

        Recorder mail = new Recorder();
        tool(backend, AdvisorTools.READ_MAIL).execute("", mail);
        assertFalse(mail.failed, mail.message);
        assertTrue(mail.message.length() <= AdvisorTools.MAX_BULK_REPLY_CHARS, "读信回执也有限度");

        Recorder alliances = new Recorder();
        tool(backend, AdvisorTools.LIST_ALLIANCES).execute("{}", alliances);
        assertFalse(alliances.failed, alliances.message);
        assertEquals("联盟与停战：既没联盟也没停战", alliances.message);
    }

    @Test
    void draftMailValidatesMailIdOptionAndText() {
        FakeBackend backend = new FakeBackend();
        ApiTool tool = tool(backend, AdvisorTools.DRAFT_MAIL);

        Recorder noId = new Recorder();
        tool.execute("{\"option\":\"accept\",\"text\":\"行\"}", noId);
        assertTrue(noId.failed, "缺 mailId 应失败，实际：" + noId.message);
        assertTrue(noId.message.contains("mailId"), noId.message);

        Recorder noOption = new Recorder();
        tool.execute("{\"mailId\":3,\"text\":\"行\"}", noOption);
        assertTrue(noOption.failed, "缺 option 应失败，实际：" + noOption.message);
        assertTrue(noOption.message.contains("accept") && noOption.message.contains("counter"),
                "失败文案要把合法值列给模型：" + noOption.message);

        Recorder badOption = new Recorder();
        tool.execute("{\"mailId\":3,\"option\":\"maybe\",\"text\":\"行\"}", badOption);
        assertTrue(badOption.failed, "乱填 option 应失败，实际：" + badOption.message);

        Recorder noText = new Recorder();
        tool.execute("{\"mailId\":3,\"option\":\"accept\"}", noText);
        assertTrue(noText.failed, "缺正文应失败（回信不能空着），实际：" + noText.message);
        assertTrue(noText.message.contains("text"), noText.message);
        assertEquals(0, backend.draftCalls, "校验没过就不该打到后端");
    }

    @Test
    void draftMailPassesParsedChineseOptionAndCounterKind() {
        FakeBackend backend = new FakeBackend();
        Recorder reply = new Recorder();

        tool(backend, AdvisorTools.DRAFT_MAIL).execute(
                "{\"mailId\":5,\"option\":\"反提\",\"kind\":\"求和\",\"text\":\"  再逼我就打回去  \"}", reply);

        assertFalse(reply.failed, "参数合法应走到后端，实际：" + reply.message);
        assertEquals(5L, backend.lastMailId);
        assertEquals("counter", backend.lastOption, "中文「反提」要归一成 counter");
        assertEquals(AdvisorMailKind.PEACE, backend.lastCounterKind);
        assertEquals("再逼我就打回去", backend.lastText, "正文两头的空白要去掉");
    }

    @Test
    void invalidPolicyIsRejected() {
        FakeBackend backend = new FakeBackend();
        ApiTool tool = tool(backend, AdvisorTools.SET_CITY_POLICY);
        Recorder reply = new Recorder();

        tool.execute("{\"cityIds\":[1,2],\"policy\":\"attack\"}", reply);

        assertTrue(reply.failed, "非法 policy 应失败，实际：" + reply.message);
        assertTrue(reply.message.contains("muster"), "失败文案要把合法值列给模型：" + reply.message);
        assertTrue(backend.cityPolicyCalls == 0, "校验没过就不该打到后端");
    }

    @Test
    void tooManyCityIdsIsRejected() {
        FakeBackend backend = new FakeBackend();
        ApiTool tool = tool(backend, AdvisorTools.SET_CITY_POLICY);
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
        ApiTool tool = tool(backend, AdvisorTools.ORDER_ARMY);

        Recorder missing = new Recorder();
        tool.execute("{}", missing);
        assertTrue(missing.failed, "缺 armyId 应失败，实际：" + missing.message);
        assertTrue(missing.message.contains("armyId"), "失败文案要点名缺的字段：" + missing.message);

        Recorder hold = new Recorder();
        tool.execute("{\"armyId\":7}", hold);
        assertFalse(hold.failed, "只给 armyId 应成功（= 原地驻守），实际：" + hold.message);
        assertEquals(7, backend.lastArmyId);
        assertEquals(0, backend.lastTargetCityId, "没给 targetCityId 就是 0（驻守）");
        assertEquals(0, backend.lastWhenDay, "不写条件就是不限日期");
        assertEquals(0, backend.lastWhenTroops, "不写条件就是不限兵力");
    }

    @Test
    void scheduledToolsForwardEachValidCombination() {
        FakeBackend backend = new FakeBackend();
        Recorder reply = new Recorder();
        tool(backend, AdvisorTools.SCHEDULE_ARMY).execute(
                "{\"armyId\":7,\"targetCityId\":3,\"when_day\":30,\"when_troops\":60}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals(7, backend.lastArmyId);
        assertEquals(3, backend.lastTargetCityId);
        assertEquals(30, backend.lastWhenDay);
        assertEquals(60, backend.lastWhenTroops);

        ApiTool policy = tool(backend, AdvisorTools.SCHEDULE_CITY_POLICY);
        policy.execute("{\"cityIds\":[1,2],\"policy\":\"muster\",\"when_day\":30}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals(30, backend.lastWhenDay);
        assertEquals(0, backend.lastWhenTroops);

        policy.execute("{\"cityIds\":[1],\"policy\":\"muster\",\"when_troops\":25}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals(0, backend.lastWhenDay);
        assertEquals(25, backend.lastWhenTroops);
    }

    @Test
    void scheduledToolsRejectMissingZeroOrMalformedConditions() {
        FakeBackend backend = new FakeBackend();
        Recorder reply = new Recorder();
        ApiTool army = tool(backend, AdvisorTools.SCHEDULE_ARMY);
        for (String input : List.of("{\"armyId\":7}", "{\"armyId\":7,\"when_day\":0,\"when_troops\":0}",
                "{\"armyId\":7,\"when_day\":-1}", "{\"armyId\":7,\"when_troops\":2.5}",
                "{\"armyId\":7,\"when_day\":2147483648}")) {
            army.execute(input, reply);
            assertTrue(reply.failed, input);
            assertTrue(reply.message.contains("when_day") || reply.message.contains("when_troops"), reply.message);
        }
        tool(backend, AdvisorTools.SCHEDULE_CITY_POLICY).execute(
                "{\"cityIds\":[1],\"policy\":\"muster\",\"when_day\":null}", reply);
        assertTrue(reply.failed, reply.message);
        assertEquals(0, backend.lastArmyId);
        assertEquals(0, backend.cityPolicyCalls);
    }

    @Test
    void immediateToolsRejectConditionKeysBeforeCallingBackend() {
        FakeBackend backend = new FakeBackend();
        Recorder reply = new Recorder();
        tool(backend, AdvisorTools.ORDER_ARMY).execute("{\"armyId\":7,\"when_day\":20}", reply);
        assertTrue(reply.failed, reply.message);
        assertTrue(reply.message.contains(AdvisorTools.SCHEDULE_ARMY), reply.message);
        tool(backend, AdvisorTools.SET_CITY_POLICY).execute(
                "{\"cityIds\":[1],\"policy\":\"muster\",\"when_troops\":0}", reply);
        assertTrue(reply.failed, reply.message);
        assertTrue(reply.message.contains(AdvisorTools.SCHEDULE_CITY_POLICY), reply.message);
        assertEquals(0, backend.lastArmyId);
        assertEquals(0, backend.cityPolicyCalls);
    }

    @Test
    void onlyScheduledToolsDeclareConditions() {
        FakeBackend backend = new FakeBackend();
        for (String name : List.of(AdvisorTools.ORDER_ARMY, AdvisorTools.SET_CITY_POLICY)) {
            var properties = JsonParser.parseString(tool(backend, name).inputSchemaJson())
                    .getAsJsonObject().getAsJsonObject("properties");
            assertFalse(properties.has("when_day"), name);
            assertFalse(properties.has("when_troops"), name);
        }
        for (String name : List.of(AdvisorTools.SCHEDULE_ARMY, AdvisorTools.SCHEDULE_CITY_POLICY)) {
            ApiTool tool = tool(backend, name);
            var schema = JsonParser.parseString(tool.inputSchemaJson()).getAsJsonObject();
            var properties = schema.getAsJsonObject("properties");
            assertTrue(properties.has("when_day"), name);
            assertTrue(properties.has("when_troops"), name);
            assertFalse(schema.has("anyOf"), "本地模板须保留属性列表，条件交执行端检查");
            assertTrue(tool.description().contains("正整数条件"), name);
        }
    }

    @Test
    void sendMailPassesKindAndTrimsText() {
        FakeBackend backend = new FakeBackend();
        ApiTool tool = tool(backend, AdvisorTools.SEND_MAIL);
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
    void confirmationReceiptKeepsTheEntirePlan() {
        FakeBackend backend = new FakeBackend();
        ApiPlan plan = new ApiPlan();
        plan.summary = "向邻国发信";
        String body = "信".repeat(200);
        plan.steps.add(new ApiPlan.Step("发信", body));
        backend.mailResult = AdvisorTools.Result.confirmationRequired(plan);
        Recorder reply = new Recorder();

        tool(backend, AdvisorTools.SEND_MAIL).execute("{\"toPolityId\":2,\"kind\":\"peace\",\"text\":\"求和\"}", reply);

        assertFalse(reply.failed);
        var receipt = JsonParser.parseString(reply.message).getAsJsonObject();
        assertEquals("confirmation_required", receipt.get("status").getAsString());
        assertEquals(body, ApiPlan.parse(receipt.get("plan").toString()).steps.getFirst().detail);
    }

    @Test
    void queryWorldScopeDefaultsToSelfAndKeepsOldReply() {
        FakeBackend backend = new FakeBackend();
        backend.world = "城".repeat(900);
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        // 不带参数 / 显式 self：走老路，回执与改 scope 之前逐字一致（截到 200 字）
        String expected = AdvisorToolArgs.shorten(backend.world, AdvisorTools.MAX_REPLY_CHARS);
        Recorder bare = new Recorder();
        query.execute("", bare);
        assertFalse(bare.failed, bare.message);
        assertEquals(expected, bare.message, "不带参数要跟旧 worldSummary 完全一致");
        assertEquals(1, backend.worldCalls);
        assertEquals(0, backend.overviewCalls, "默认不该去要世界总览");

        Recorder explicitSelf = new Recorder();
        query.execute("{\"scope\":\"self\"}", explicitSelf);
        assertEquals(expected, explicitSelf.message, "显式 self 也要跟旧输出一致");
        assertEquals(2, backend.worldCalls);
        assertEquals(0, backend.overviewCalls);

        Recorder upper = new Recorder();
        query.execute("{\"scope\":\" SELF \"}", upper);
        assertEquals(expected, upper.message, "大小写与空白要认");
    }

    @Test
    void queryWorldScopeWorldUsesBulkLimit() {
        FakeBackend backend = new FakeBackend();
        backend.overview = "世界总览：共 18 座城、1027 人" + "国".repeat(400);
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        Recorder reply = new Recorder();
        query.execute("{\"scope\":\"world\"}", reply);

        assertFalse(reply.failed, reply.message);
        assertEquals(0, backend.worldCalls, "scope=world 不该去读自己家底");
        assertEquals(1, backend.overviewCalls);
        assertTrue(reply.message.startsWith("世界总览：共 18 座城、1027 人"), "世界总览要原样带上合计行：" + reply.message);
        assertTrue(reply.message.length() > AdvisorTools.MAX_REPLY_CHARS,
                "世界总览不能被 200 字截断，实际 " + reply.message.length());
        assertEquals(AdvisorToolArgs.shorten(backend.overview, AdvisorTools.MAX_BULK_REPLY_CHARS), reply.message);
    }

    @Test
    void invalidQueryWorldScopeIsRejectedInPlainChinese() {
        FakeBackend backend = new FakeBackend();
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        Recorder reply = new Recorder();
        query.execute("{\"scope\":\"all\"}", reply);

        assertTrue(reply.failed, "非法 scope 应失败，实际：" + reply.message);
        assertTrue(reply.message.contains("scope 只能是 self、world、overview、supply、defense、city 或 woodland"),
                "失败文案要点明合法值：" + reply.message);
        assertEquals(0, backend.worldCalls + backend.overviewCalls + backend.briefCalls, "校验没过就不该打到后端");
    }

    @Test
    void briefTopicsPassCityIdAndPreserveCompleteReply() {
        FakeBackend backend = new FakeBackend();
        backend.brief = "要先保障粮食。" + "城".repeat(205) + "。快照第 18 天。";
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        for (String scope : List.of("overview", "supply", "defense", "city")) {
            Recorder reply = new Recorder();
            query.execute("{\"scope\":\"" + scope + "\",\"city_id\":42}", reply);
            assertFalse(reply.failed, reply.message);
            assertEquals(backend.brief, reply.message, "短简报应完整保留末尾的快照日期");
            assertEquals(scope, backend.lastBriefTopic);
            assertEquals(42, backend.lastBriefCityId);
        }

        Recorder omittedCity = new Recorder();
        query.execute("{\"scope\":\" SUPPLY \"}", omittedCity);
        assertFalse(omittedCity.failed, omittedCity.message);
        assertEquals("supply", backend.lastBriefTopic);
        assertEquals(0, backend.lastBriefCityId);

        Recorder zeroCity = new Recorder();
        query.execute("{\"scope\":\"city\",\"city_id\":0}", zeroCity);
        assertFalse(zeroCity.failed, zeroCity.message);
        assertEquals("city", backend.lastBriefTopic);
        assertEquals(0, backend.lastBriefCityId);
        assertEquals(6, backend.briefCalls);
        assertEquals(0, backend.worldCalls + backend.overviewCalls, "局势简报应走专题后端");
    }

    @Test
    void invalidBriefArgumentsAreRejectedBeforeQuerying() {
        FakeBackend backend = new FakeBackend();
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

        for (String invalidId : List.of("-1", "1.5", "2147483648", "[]", "true", "\"7\"")) {
            Recorder reply = new Recorder();
            query.execute("{\"scope\":\"city\",\"city_id\":" + invalidId + "}", reply);
            assertTrue(reply.failed, "无效 city_id 应失败：" + invalidId);
            assertTrue(reply.message.contains("city_id"), reply.message);
        }

        Recorder wrongScopeType = new Recorder();
        query.execute("{\"scope\":[\"city\"]}", wrongScopeType);
        assertTrue(wrongScopeType.failed, wrongScopeType.message);
        assertTrue(wrongScopeType.message.contains("scope 得是文本"), wrongScopeType.message);

        Recorder incompatibleScope = new Recorder();
        query.execute("{\"scope\":\"world\",\"city_id\":7}", incompatibleScope);
        assertTrue(incompatibleScope.failed, incompatibleScope.message);
        assertTrue(incompatibleScope.message.contains("city_id"), incompatibleScope.message);
        assertEquals(0, backend.worldCalls + backend.overviewCalls + backend.briefCalls);
    }

    @Test
    void replyIsShortenedAndBrokenJsonIsRejected() {
        FakeBackend backend = new FakeBackend();
        backend.world = "城".repeat(900);
        ApiTool query = tool(backend, AdvisorTools.QUERY_WORLD);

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

    private static ApiTool tool(AdvisorTools.Backend backend, String name) {
        return AdvisorTools.all(backend).stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** 记下最后一次参数、默认全部成功。 */
    private static final class FakeBackend implements AdvisorTools.Backend {
        String world = "第 42 天，一切正常";
        String overview = "世界总览：共 18 座城、1027 人、3 个国，总兵 36；我占 6 座、345 人";
        int worldCalls;
        int overviewCalls;
        int briefCalls;
        String brief = "局势平稳。快照第 18 天。";
        String lastBriefTopic = "";
        int lastBriefCityId;
        int cityPolicyCalls;
        int lastArmyId;
        int lastTargetCityId;
        int lastWhenDay;
        int lastWhenTroops;
        int lastToPolityId;
        AdvisorMailKind lastKind;
        String lastText = "";
        boolean lastConfirmed;
        int surveys, expeditions;
        int positionSettles;
        int lastSettleX;
        int lastSettleZ;
        int previews;
        int lastPreviewCityId;
        String preview = "出发影响".repeat(60) + "出发门槛和限制";

        @Override public AdvisorTools.Result woodland(boolean dispatch) {
            if (dispatch) expeditions++; else surveys++;
            return AdvisorTools.Result.ok(dispatch ? "已派队" : "仅勘察");
        }

        @Override public AdvisorTools.Result settle(int x, int z, String name) {
            positionSettles++;
            lastSettleX = x;
            lastSettleZ = z;
            return AdvisorTools.Result.ok("按坐标开拓");
        }

        @Override public AdvisorTools.Result previewColony(int cityId) {
            previews++;
            lastPreviewCityId = cityId;
            return AdvisorTools.Result.ok(preview);
        }
        AdvisorTools.Result mailResult = AdvisorTools.Result.ok("收到");
        ArmyOrderMode lastArmyMode;
        String mailbox = "你的信箱（0 封等你答复）\n收到：（空）\n寄出：（空）";
        String alliances = "联盟与停战：既没联盟也没停战";
        int draftCalls;
        long lastMailId;
        String lastOption = "";
        AdvisorMailKind lastCounterKind;

        @Override
        public String worldSummary() {
            worldCalls++;
            return world;
        }

        @Override
        public String worldOverview() {
            overviewCalls++;
            return overview;
        }

        @Override
        public String fieldBrief(String topic, int cityId) {
            briefCalls++;
            lastBriefTopic = topic;
            lastBriefCityId = cityId;
            return brief;
        }

        @Override
        public String politySummary(int polityId) {
            return "国家 #" + polityId;
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops, boolean confirmed) {
            cityPolicyCalls++;
            lastWhenDay = whenDay;
            lastWhenTroops = whenTroops;
            lastConfirmed = confirmed;
            return AdvisorTools.Result.ok("改好了 " + cityIds.size() + " 座");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops, boolean confirmed) {
            lastArmyId = armyId;
            lastTargetCityId = targetCityId;
            lastWhenDay = whenDay;
            lastWhenTroops = whenTroops;
            lastConfirmed = confirmed;
            return AdvisorTools.Result.ok("下好令了");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed, ArmyOrderMode mode, int expectedTargetPolityId) {
            lastArmyMode = mode;
            return orderArmy(armyId, targetCityId, whenDay, whenTroops, confirmed);
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            lastToPolityId = toPolityId;
            lastKind = kind;
            lastText = text;
            lastConfirmed = confirmed;
            return mailResult;
        }

        @Override
        public String mailboxText() {
            return mailbox;
        }

        @Override
        public String allianceText() {
            return alliances;
        }

        @Override
        public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) {
            draftCalls++;
            lastMailId = mailId;
            lastOption = option;
            lastCounterKind = counterKind;
            lastText = text;
            return AdvisorTools.Result.ok("回信已经拟好（" + mailId + "）");
        }
    }

    @Test
    void colonyToolsSeparateSurveyDispatchAndPreview() {
        var backend = new FakeBackend();
        var reply = new Recorder();
        tool(backend, AdvisorTools.QUERY_WORLD).execute("{\"scope\":\"woodland\"}", reply);
        assertEquals("仅勘察", reply.message);
        assertEquals(1, backend.surveys);
        assertEquals(0, backend.expeditions);

        ApiTool woodland = tool(backend, AdvisorTools.SETTLE_NEAR_WOODLAND);
        ApiTool position = tool(backend, AdvisorTools.SETTLE_AT_POSITION);
        for (String input : List.of("{\"x\":34,\"z\":56}", "{\"target\":\"woodland\"}")) {
            woodland.execute(input, reply);
            assertTrue(reply.failed, input);
        }
        for (String input : List.of("{\"x\":34}", "{\"x\":34,\"z\":56,\"target\":\"woodland\"}",
                "{\"x\":34,\"z\":-1}")) {
            position.execute(input, reply);
            assertTrue(reply.failed, input);
        }
        assertEquals(0, backend.expeditions);
        assertEquals(0, backend.positionSettles);

        woodland.execute("{}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals("已派队", reply.message);
        assertEquals(1, backend.expeditions);
        position.execute("{\"x\":34,\"z\":56}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals(1, backend.positionSettles);
        assertEquals(34, backend.lastSettleX);
        assertEquals(56, backend.lastSettleZ);

        ApiTool preview = tool(backend, AdvisorTools.PREVIEW_COLONY);
        for (String input : List.of("{}", "{\"city_id\":0}", "{\"city_id\":2,\"x\":34}")) {
            preview.execute(input, reply);
            assertTrue(reply.failed, input);
        }
        assertEquals(0, backend.previews);
        preview.execute("{\"city_id\":2}", reply);
        assertFalse(reply.failed, reply.message);
        assertEquals(backend.preview, reply.message);
        assertEquals(1, backend.previews);
        assertEquals(2, backend.lastPreviewCityId);
        assertEquals(1, backend.expeditions);
        assertEquals(1, backend.positionSettles);
    }

    private static final class Recorder implements ApiToolReply {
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
