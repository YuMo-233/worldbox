package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.order.Intent;

/**
 * 生产 {@code LlmPort} 的纯函数（提示词 / 解析）—— 不碰引擎、不碰 Minecraft，CI 直接跑。
 */
class AdvisorOrderLlmTest {

    @Test
    void parse_prompt_carries_words_and_context_and_forbids_tools() {
        String prompt = AdvisorOrderLlm.buildParsePrompt("打下东南那个城", "第 3 天：我方 城甲 (60,60)");
        assertTrue(prompt.contains("打下东南那个城"), "提示词要带上玩家原话");
        assertTrue(prompt.contains("城甲 (60,60)"), "提示词要带上局势");
        assertTrue(prompt.contains("\"action\""), "提示词要说清 JSON 字段");
        assertTrue(prompt.contains("不要调用任何工具"), "要明说不许调工具");
        assertTrue(prompt.contains("UNKNOWN"), "听不懂的兜底动作要写出来");
    }

    @Test
    void parse_prompt_truncates_context() {
        String huge = "国".repeat(AdvisorOrderLlm.MAX_CONTEXT_CHARS * 3);
        String prompt = AdvisorOrderLlm.buildParsePrompt("查家底", huge);
        assertTrue(prompt.length() < huge.length(), "局势要截断，不能把整段世界塞进去");
    }

    @Test
    void parse_prompt_tolerates_missing_context() {
        String prompt = AdvisorOrderLlm.buildParsePrompt("查家底", null);
        assertTrue(prompt.contains("查家底"));
        assertTrue(!prompt.contains("当前局势"), "没局势就别空一节出来");
    }

    @Test
    void parse_reply_maps_full_json() {
        Intent intent = AdvisorOrderLlm.parseReply("{\"action\":\"ATTACK\",\"targetRef\":\"\","
                + "\"direction\":\"东南\",\"text\":\"\",\"whenDay\":0,\"whenTroops\":0}");
        assertEquals(Intent.Action.ATTACK, intent.action());
        assertEquals("东南", intent.direction());
        assertEquals("", intent.targetRef());
    }

    @Test
    void parse_reply_strips_code_fence_and_surrounding_talk() {
        String reply = "好的，解析结果如下：\n```json\n{\"action\":\"MAKE_PEACE\",\"targetRef\":\"黄沙联盟\","
                + "\"text\":\"停战吧\"}\n```\n以上。";
        Intent intent = AdvisorOrderLlm.parseReply(reply);
        assertEquals(Intent.Action.MAKE_PEACE, intent.action());
        assertEquals("黄沙联盟", intent.targetRef());
        assertEquals("停战吧", intent.text());
    }

    @Test
    void parse_reply_accepts_lowercase_and_snake_case() {
        assertEquals(Intent.Action.ATTACK, AdvisorOrderLlm.parseReply("{\"action\":\"attack\"}").action());
        assertEquals(Intent.Action.WORLD_OVERVIEW,
                AdvisorOrderLlm.parseReply("{\"action\":\"world-overview\"}").action());
        assertEquals(Intent.Action.SCOUT,
                AdvisorOrderLlm.parseReply("{\"action\":\"SCOUTING\"}").action());
    }

    @Test
    void parse_reply_bad_input_is_always_unknown() {
        assertTrue(AdvisorOrderLlm.parseReply(null).unclear());
        assertTrue(AdvisorOrderLlm.parseReply("").unclear());
        assertTrue(AdvisorOrderLlm.parseReply("我没听懂，你再说一遍").unclear());
        assertTrue(AdvisorOrderLlm.parseReply("{\"action\":\"FLY_TO_MOON\"}").unclear());
        assertTrue(AdvisorOrderLlm.parseReply("{\"action\":\"UNKNOWN\"}").unclear());
        assertTrue(AdvisorOrderLlm.parseReply("{\"action\":\"ATTACK\"").unclear(), "半截 JSON 不能崩");
        assertTrue(AdvisorOrderLlm.parseReply("[1,2,3]").unclear());
    }

    @Test
    void parse_reply_clamps_negative_numbers_and_tolerates_junk_numbers() {
        Intent negative = AdvisorOrderLlm.parseReply(
                "{\"action\":\"ATTACK\",\"direction\":\"北\",\"whenDay\":-5,\"whenTroops\":-1}");
        assertEquals(0, negative.whenDay());
        assertEquals(0, negative.whenTroops());
        Intent junk = AdvisorOrderLlm.parseReply(
                "{\"action\":\"ATTACK\",\"whenDay\":\"第3天\",\"whenTroops\":\"等兵够了\"}");
        assertEquals(0, junk.whenDay());
        assertEquals(0, junk.whenTroops());
        Intent real = AdvisorOrderLlm.parseReply(
                "{\"action\":\"ATTACK\",\"whenDay\":3,\"whenTroops\":90}");
        assertEquals(3, real.whenDay());
        assertEquals(90, real.whenTroops());
    }

    @Test
    void parse_empty_text_goes_nowhere_near_the_model() {
        AdvisorOrderLlm llm = new AdvisorOrderLlm(10L, 10L, null);
        assertTrue(llm.parseOrder("   ", "局势").unclear());
        assertTrue(llm.parseOrder(null, "局势").unclear());
        // 模型没就绪 / 没引擎时也必须安全回落，不抛异常
        assertTrue(llm.parseOrder("打下东南那个城", "局势").unclear());
    }

    @Test
    void polish_prompt_keeps_the_original_line() {
        String prompt = AdvisorOrderLlm.buildPolishPrompt("已让第 1 军出发打「东城」。");
        assertTrue(prompt.contains("已让第 1 军出发打「东城」。"));
        assertTrue(prompt.contains("不要调用任何工具"));
    }

    @Test
    void polish_without_engine_returns_null_so_caller_keeps_original() {
        AdvisorOrderLlm llm = new AdvisorOrderLlm(10L, 10L, null);
        assertEquals(null, llm.polish("已让第 1 军出发打「东城」。"));
        assertEquals(null, llm.polish(""));
        assertEquals(null, llm.polish(null));
    }

    @Test
    void defaults_are_sane() {
        AdvisorOrderLlm llm = new AdvisorOrderLlm();
        assertNotNull(llm);
        assertTrue(AdvisorOrderLlm.PARSE_TIMEOUT_MILLIS >= 10_000L, "本地模型一句话要好幾秒，超时不能太短");
        assertTrue(AdvisorOrderLlm.POLISH_TIMEOUT_MILLIS >= 5_000L);
    }
}