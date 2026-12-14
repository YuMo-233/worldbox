package com.yumo233.yumoai.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.yumoai.api.ApiPlan;
import org.junit.jupiter.api.Test;

/**
 * 计划卡的竖排节点链：一步一个节点，节点前挂「先 / 然后 / 再 / 最后」。
 *
 * <p>为什么测试放在 yumoai 的包里：{@code PlanCard} 是包私有的 Ui 类，worldbox 侧拿不到
 * {@code connector} / {@code chainHtml}。这个测试跟着包名走只是为了能直接调它们；
 * 它验证的仍是「世界盒子玩家点开计划卡看到的东西」（Artifact 就是 yumoai 的 jar）。</p>
 */
class PlanCardChainTest {

    private static final String PLAN_JSON = """
            {"summary":"对赤岩王国宣战",
             "risk":"声望掉一些",
             "steps":[
               {"title":"送出宣战信","detail":"toPolityId=2"},
               {"title":"全军备战","detail":"cityIds=[1,4,7]"},
               {"title":"调兵到前线","detail":"armyId=1 targetCityId=2"},
               {"title":"等 10 天看反应","detail":""}]}""";

    @Test
    void connectorLabelsRunFromFirstToLast() {
        assertEquals("先", PlanCard.connector(0, 1), "只有一步就是「先」");
        assertEquals("先", PlanCard.connector(0, 4), "第一步永远是「先」");
        assertEquals("然后", PlanCard.connector(1, 4), "第二步是「然后」");
        assertEquals("再", PlanCard.connector(2, 4), "中间的步骤是「再」");
        assertEquals("最后", PlanCard.connector(3, 4), "收尾那步是「最后」");

        assertEquals("先", PlanCard.connector(0, 2), "两步时第一步是「先」");
        assertEquals("最后", PlanCard.connector(1, 2), "两步时第二步直接是「最后」");
    }

    @Test
    void chainHtmlListsStepsInOrderWithArrows() {
        ApiPlan plan = ApiPlan.parse(PLAN_JSON);
        String html = PlanCard.chainHtml(plan);

        int first = html.indexOf(">先</span>");
        int then = html.indexOf(">然后</span>");
        int next = html.indexOf(">再</span>");
        int last = html.indexOf(">最后</span>");
        assertTrue(first >= 0 && then >= 0 && next >= 0 && last >= 0,
                "四个节点标记都得在：" + html);
        assertTrue(first < then && then < next && next < last,
                "节点顺序必须是从「先」一路排到「最后」：" + html);

        assertEquals(4, count(html, "class=\"ya-plan-node\""), "四步四个节点：" + html);
        assertEquals(3, count(html, "class=\"ya-plan-arrow\""), "四个节点之间三个箭头：" + html);

        assertTrue(html.indexOf("送出宣战信") < html.indexOf("全军备战")
                        && html.indexOf("全军备战") < html.indexOf("调兵到前线")
                        && html.indexOf("调兵到前线") < html.indexOf("等 10 天看反应"),
                "步骤正文也得按计划顺序排：" + html);
    }

    @Test
    void previewChainCollapsesExtraStepsWithAHint() {
        String html = PlanCard.previewChainHtml(ApiPlan.parse(PLAN_JSON));

        assertEquals(2, count(html, "class=\"ya-plan-node\""), "卡片里只预览前两步：" + html);
        assertTrue(html.contains("还有 2 步，点开看全的"), "剩下的步数要点明：" + html);
        assertFalse(html.contains("调兵到前线"), "预览里不该挤进第三、四步：" + html);
    }

    private static int count(String haystack, String needle) {
        int found = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) {
            found++;
        }
        return found;
    }
}