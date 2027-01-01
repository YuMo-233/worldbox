package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.Gson;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TrialSketchTest {
    private static final Gson GSON = new Gson();
    private static final Set<String> QUERIES = Set.of("research", "work");
    private static final Set<String> FACTS = Set.of("stock", "rain");

    @Test void queryRequiresExactlyOneAvailableIdAndAnAllowedTarget() {
        for (String target : List.of("current", "point", "a", "b")) {
            assertEquals(new TrialSketch.Sketch("query", "research", target, List.of(), ""),
                    parse(json("query", "research", target, List.of(), "")));
        }
        assertRejected(json("query", "not_available", "current", List.of(), ""));
        assertRejected(json("query", "research,work", "current", List.of(), ""));
        assertRejected(json("query", "research", "city", List.of(), ""));
        assertRejected(json("query", "research", "", List.of(), ""));
        assertRejected(json("query", "research", "current", List.of("stock"), ""));
        assertRejected(json("query", "research", "current", List.of(), " "));
    }

    @Test void adviceCitesKnownFactsAndAskMayOmitEvidence() {
        String ask = "你想先查哪座城？";
        String advice = "库存不足，建议先核对运输和当前人数。";
        assertEquals(ask, parse(json("ask", "", "", List.of(), ask)).text());
        var sketch = parse(json("advice", "", "", List.of("rain", "stock"), advice));
        assertEquals(advice, sketch.text());
        assertEquals(List.of("rain", "stock"), sketch.evidence());
        assertThrows(UnsupportedOperationException.class, () -> sketch.evidence().add("stock"));
        assertRejected(json("advice", "", "", List.of(), advice));
        assertRejected(json("advice", "", "", List.of("stock", "invented"), advice));
        assertRejected(json("ask", "", "", List.of("invented"), ask));
        assertRejected(json("ask", "research", "", List.of(), ask));
        assertRejected(json("advice", "", "current", List.of("stock"), advice));
        assertRejected(json("order", "", "", List.of("stock"), advice));
    }

    @Test void answerTextIsBoundedAndReadOnly() {
        String max = "问".repeat(279) + "🌾";
        assertEquals(max, parse(json("ask", "", "", List.of(), max)).text());
        assertRejected(json("ask", "", "", List.of(), max + "？"));
        assertRejected(json("ask", "", "", List.of(), " \n"));
        for (String text : List.of("我已经下令。", "已替你把命令下达了。", "我会安排运输。", "我将把粮食运过去。",
                "我会把采矿人数改成五人。", "马上为你调整矿工人数。", "我保证派三名矿工。", "```json\n{}\n```")) {
            assertRejected(json("ask", "", "", List.of(), text));
            assertRejected(json("advice", "", "", List.of("stock"), text));
        }
        for (String text : List.of("建议先核对运输条件。", "我还没下令，你想先查看库存吗？", "我会先核对运输条件。",
                "你是想查南城是否已经下令运粮吗？", "人数需根据现有工单核对。")) {
            assertEquals(text, parse(json("ask", "", "", List.of(), text)).text());
        }
    }

    @Test void jsonMustBeAnExactObjectWithUniqueKeysAndCorrectTypes() {
        assertEquals("哪座城？", parse(" { \"text\": \"哪座城？\", \"target\": \"\", "
                + "\"evidence\": [], \"query\": \"\", \"kind\": \"ask\" } ").text());
        String valid = json("ask", "", "", List.of(), "哪座城？");
        assertRejected(null);
        assertRejected("```json\n" + valid + "\n```");
        assertRejected("// answer\n" + valid);
        assertRejected(valid + valid);
        assertRejected(valid + "x");
        assertRejected("[" + valid + "]");
        assertRejected(valid.substring(0, valid.length() - 1) + ",}");
        assertRejected(valid.replace("\"kind\":", "\"kind\":\"ask\",\"kind\":"));
        assertRejected(valid.replace("\"evidence\":", "\"evidence\":[],\"evidence\":"));
        assertRejected(valid.replace("\"query\":", "\"query\":\"\",\"qu\\u0065ry\":"));
        assertRejected(valid.replace("\"target\":\"\",", ""));
        assertRejected(valid.replace("\"target\":", "\"action\":\"\",\"target\":"));
        assertRejected(valid.replace("\"target\":\"\"", "\"target\":null"));
        assertRejected(valid.replace("\"evidence\":[]", "\"evidence\":{ }"));
        assertRejected(valid.replace("\"evidence\":[]", "\"evidence\":[\"rain\",]"));
        assertRejected(valid.replace("哪座城？", "哪座\n城？"));
        assertRejected(valid.replace("哪座城？", "哪座\\'城？"));
    }

    private static String json(String kind, String query, String target, List<String> evidence, String text) {
        return GSON.toJson(new TrialSketch.Sketch(kind, query, target, evidence, text));
    }

    private static TrialSketch.Sketch parse(String json) {
        return TrialSketch.parse(json, QUERIES, FACTS);
    }

    private static void assertRejected(String json) {
        assertThrows(IllegalArgumentException.class, () -> parse(json), json);
    }
}
