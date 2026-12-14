package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.plan.PlanText;
import org.junit.jupiter.api.Test;

/**
 * 计划卡上给玩家看的是人话，不是工具名。
 *
 * <p>清洗在 yumoai 侧完成：模型交上来的计划经 {@link ApiPlan#parse(String)} 落地时，
 * summary / 每一步的标题与说明 / risk 都会过一遍 {@link PlanText#clean(String)}。
 * 这里钉住 1.1.3 的这个行为——升级回来要是漏出 {@code send_mail}、{@code declare_war}，
 * 玩家看到的就是一串英文标识符。</p>
 */
class PlanHumanTextTest {

    /** 模型真实会交上来的那种计划：标题里带工具名，说明里带参数名。 */
    private static final String TOOL_CALL_PLAN = """
            {"summary":"调用 send_mail 对赤岩王国宣战",
             "risk":"不可逆，kind=declare_war",
             "steps":[
               {"title":"send_mail 送出宣战信","detail":"toPolityId=2，kind=declare_war"},
               {"title":"set_city_policy 全军备战","detail":"cityIds=[1,4,7]，policy=muster"},
               {"title":"order_army 调兵","detail":"armyId=1 targetCityId=2"},
               {"title":"等 10 天看反应","detail":""}]}""";

    /** 下划线连起来的标识符（send_mail / declare_war / set_city_policy…）。 */
    private static final String SNAKE_IDENTIFIER = "(?s).*[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+.*";

    @Test
    void planTextDropsToolNamesAndFieldWords() {
        String cleaned = PlanText.clean("调用 send_mail，kind=declare_war，toPolityId=2，text: 准备开战");

        assertFalse(cleaned.contains("send_mail"), "工具名要洗掉：" + cleaned);
        assertFalse(cleaned.contains("declare_war"), "外壳名要洗掉：" + cleaned);
        assertFalse(cleaned.contains("kind"), "字段名要洗掉：" + cleaned);
        assertTrue(cleaned.contains("准备开战"), "人话部分得留着，不能洗成空串：" + cleaned);
    }

    @Test
    void parsedPlanKeepsHumanWordsAndDropsToolNames() {
        ApiPlan plan = ApiPlan.parse(TOOL_CALL_PLAN);

        assertEquals(4, plan.steps.size(), "四步都要在");
        assertTrue(plan.summary.contains("宣战"), "摘要要留着人话：" + plan.summary);
        assertTrue(plan.risk.contains("不可逆"), "风险要留着人话：" + plan.risk);

        StringBuilder plain = new StringBuilder(plan.summary).append('\n').append(plan.risk);
        for (ApiPlan.Step step : plan.steps) {
            plain.append('\n').append(step.title).append(' ').append(step.detail);
        }
        String text = plain.toString();

        assertFalse(text.contains("send_mail"), "计划正文里不许出现工具名：" + text);
        assertFalse(text.contains("declare_war"), "计划正文里不许出现工具名：" + text);
        assertFalse(text.contains("set_city_policy"), "计划正文里不许出现工具名：" + text);
        assertFalse(text.contains("order_army"), "计划正文里不许出现工具名：" + text);
        assertFalse(text.contains("kind"), "计划正文里不许出现字段名：" + text);
        assertFalse(text.matches(SNAKE_IDENTIFIER), "计划正文里不许留下任何 snake_case 标识符：" + text);

        assertTrue(text.contains("送出宣战信"), "第一步的动词得在：" + text);
        assertTrue(text.contains("全军备战"), "第二步的动词得在：" + text);
        assertTrue(text.contains("调兵"), "第三步的动词得在：" + text);
        assertTrue(text.contains("等 10 天看反应"), "第四步的动词得在：" + text);
    }
}