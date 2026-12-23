package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 实体名排版测试：验证 「」 包裹、专名加粗+下划线、通名加粗不加下划线（断言 d/e）。 */
class EventRichTextTest {

    private static List<String> texts(List<EventRichText.Run> runs) {
        return runs.stream().map(EventRichText.Run::text).toList();
    }

    private static EventRichText.Run find(List<EventRichText.Run> runs, String text) {
        return runs.stream().filter(r -> r.text().equals(text)).findFirst().orElseThrow();
    }

    /** 文本里出现实体名 → 被「」包起来，且整体加粗。 */
    @Test
    void wrapsKnownNameInBrackets() {
        List<EventRichText.Run> runs = EventRichText.runs("白鹿部 攻下 青禾城", List.of("白鹿部", "青禾城"));
        assertTrue(texts(runs).contains("「"));
        assertTrue(texts(runs).contains("」"));
        // 白鹿 专名：加粗 + 下划线
        EventRichText.Run core = find(runs, "白鹿");
        assertTrue(core.bold());
        assertTrue(core.underline());
        // 部 通名：加粗、不加下划线
        EventRichText.Run generic = find(runs, "部");
        assertTrue(generic.bold());
        assertFalse(generic.underline());
    }

    /** 通名不被下划线（追加3：不是整串加下划线）。 */
    @Test
    void genericFragmentNotUnderlined() {
        List<EventRichText.Run> runs = EventRichText.runs("铁原王国", List.of("铁原王国"));
        EventRichText.Run core = find(runs, "铁原");
        EventRichText.Run generic = find(runs, "王国");
        assertTrue(core.underline());
        assertFalse(generic.underline());
    }

    /** 青禾城 vs 青禾自治领：各自切分正确，不串味。 */
    @Test
    void distinguishesSamePrefix() {
        List<EventRichText.Run> a = EventRichText.runs("青禾城", List.of("青禾城"));
        assertTrue(texts(a).contains("青禾"));
        assertTrue(texts(a).contains("城"));
        assertFalse(texts(a).contains("自治领"));
        List<EventRichText.Run> b = EventRichText.runs("青禾自治领", List.of("青禾自治领"));
        assertTrue(texts(b).contains("青禾"));
        assertTrue(texts(b).contains("自治领"));
        assertFalse(texts(b).contains("城"));
    }

    /** 已有「」包裹 → 不重复套（不双嵌套）。 */
    @Test
    void noDoubleNesting() {
        List<EventRichText.Run> runs = EventRichText.runs("「白鹿部」", List.of("白鹿部"));
        // 正文里本来就有括号：只保留原有的一对，不重复套 → 左右各 1 个
        assertEquals(1, texts(runs).stream().filter(s -> s.equals("「")).count());
        assertEquals(1, texts(runs).stream().filter(s -> s.equals("」")).count());
        assertEquals(texts(runs).indexOf("「") >= 0, texts(runs).indexOf("」") >= 0);
    }

    /** 不在词典里的名字 → 整串当专名，加粗加下划线（兜底）。 */
    @Test
    void unknownNameUnderlinedWhole() {
        List<EventRichText.Run> runs = EventRichText.runs("北岭", List.of("北岭"));
        EventRichText.Run core = find(runs, "北岭");
        assertTrue(core.bold());
        assertTrue(core.underline());
    }

    /** 空/无实体名 → 原样返回，不产生 run 为空或崩溃。 */
    @Test
    void noEntityPassesThrough() {
        List<EventRichText.Run> runs = EventRichText.runs("野兽出没", List.of());
        assertEquals(1, runs.size());
        assertEquals("野兽出没", runs.get(0).text());
        assertFalse(runs.get(0).bold());
    }
}
