package com.yumo233.yumoai.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.yumoai.api.ApiPlan;
import org.junit.jupiter.api.Test;

/**
 * 计划卡正文里不能再出现参数名、JSON 残片和反引号。
 *
 * <p>1.1.3 只洗工具名和字段名，模型把 {@code toPolityId=2}、{@code {"kind":"declare_war"}}
 * 这类东西写进步骤正文时，玩家在卡片上会直接看到机器码。1.1.4 的 {@code PlanText} 补了参数级清洗，
 * 这个测试钉住的是「玩家眼睛看到的正文」：把带这些脏东西的计划 JSON 走一遍
 * {@code ApiPlan.parse} → {@link PlanCard} 的三段渲染，剥掉标签之后正文里不该再有
 * {@code =}、{@code &#123;}、{@code &#125;}、{@code ";} 和反引号，同时纯人话要原样保留。</p>
 *
 * <p>为什么测试放在 yumoai 的包里：{@code PlanCard} 是包私有的 Ui 类，worldbox 侧调不到
 * {@code summaryHtml} / {@code chainHtml} / {@code riskHtml}。被测物仍是 yumoai 的 jar，
 * 与 {@link PlanCardChainTest} 同一个理由。降回 1.1.3 这条测试会立刻变红（那时
 * {@code toPolityId=2} 会原样留在正文里）。</p>
 */
class PlanCardBodyTest {

    /** 模型真会交出来的坏计划：参数赋值、JSON 残片、反引号包着的名字，混着人话。 */
    private static final String BAD_PLAN_JSON = """
            {"summary":"对 `赤岩王国` 宣战，toPolityId=2",
             "risk":"kind=declare_war 不可逆",
             "steps":[
               {"title":"派 1 号军队去打 2 号城","detail":"order_army armyId=1 targetCityId=2"},
               {"title":"把 `1 号军队` 送去 #2","detail":"{\\" \\":\\" \\",\\" \\":2}"},
               {"title":"发一封战书","detail":"send_mail(toPolityId=2, kind=declare_war)"}]}""";

    private static final String[] MACHINE_NOISE = {"=", "{", "}", "\":"};

    @Test
    void planCardBodyDropsParametersJsonAndBackticks() {
        ApiPlan plan = ApiPlan.parse(BAD_PLAN_JSON);

        // 数据层：卡片渲染的就是这些字符串，先钉住它们本身是干净的。
        assertClean(plan.summary, "summary");
        assertClean(plan.risk, "risk");
        for (ApiPlan.Step step : plan.steps) {
            assertClean(step.title, "步骤标题");
            assertClean(step.detail, "步骤正文");
        }

        // 渲染层：把卡片三段（概要 / 节点链 / 风险）拼起来、剥标签、解实体，玩家读到的正文也要干净。
        String body = visibleText(PlanCard.summaryHtml(plan) + PlanCard.chainHtml(plan) + PlanCard.riskHtml(plan));
        for (String noise : MACHINE_NOISE) {
            assertFalse(body.contains(noise), "卡片正文不该出现「" + noise + "」：" + body);
        }
        assertFalse(body.contains("`"), "反引号也该洗掉：" + body);
        assertFalse(body.contains("toPolityId"), "参数名不该漏到卡片上：" + body);

        // 人话必须原样保留：清洗不能把玩家看得懂的东西也吃掉。
        assertTrue(body.contains("派 1 号军队去打 2 号城"), "人话步骤要原样留着：" + body);
        assertTrue(body.contains("对 赤岩王国 宣战"), "摘要里的人话要原样留着：" + body);
        assertTrue(body.contains("不可逆"), "风险里的人话要原样留着：" + body);
    }

    private static void assertClean(String text, String where) {
        assertFalse(text == null, where + " 不该是 null");
        for (String noise : MACHINE_NOISE) {
            assertFalse(text.contains(noise), where + " 不该出现「" + noise + "」：" + text);
        }
        assertFalse(text.contains("`"), where + " 不该出现反引号：" + text);
    }

    /** 剥掉 HTML 标签、解开常见实体，得到玩家真正看到的文字。 */
    private static String visibleText(String html) {
        String text = html.replaceAll("<[^>]*>", " ");
        return text.replace("&quot;", "\"")
                .replace("&#34;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}
