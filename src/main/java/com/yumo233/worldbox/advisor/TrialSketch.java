package com.yumo233.worldbox.advisor;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Parses one read-only response from the trial advisor narrator. */
final class TrialSketch {
    private static final Set<String> STRING_FIELDS = Set.of("kind", "query", "target", "text");
    private static final Set<String> QUERY_TARGETS = Set.of("current", "point", "a", "b");
    private static final int TEXT_LIMIT = 280;

    // Older Gson accepts some invalid JSON string escapes even with lenient mode disabled.
    private static final Pattern JSON_TOKENS = Pattern.compile(
            "(?:\"(?:[^\"\\\\\\x00-\\x1f]|\\\\(?:[\"\\\\/bfnrt]|u[0-9a-fA-F]{4}))*+\"|[ \t\n\r{}\\[\\]:,])*+");

    private static final String SPEAKER = "(?:我(?:们)?|臣|军师|本人)";
    private static final String CLAUSE_START = "(?:^|[，。！？；：、,.!?;:])";
    private static final String ASSERTED = "(?:(?!核对|核实|查询|询问|查看|查到|看到|得知|是否)[^，。！？；：,.!?;:不未没])";
    private static final String ORDER = "(?:下令|发令|下达|下了(?:命令|令)|发出命令|提交命令|派单|派人|派出|执行)";
    private static final String CHANGE = "(?:运输|运粮|运送|送粮|运货|转运|输送|调拨|调运|派车|送达|调人|增派|减派|增员|减员"
            + "|(?:运|送)[^，。！？；：,.!?;:]{0,8}(?:过去|过来|到|回)"
            + "|(?:改动?|改变|调整|修改|增加|减少|提高|降低)[^，。！？；：,.!?;:]{0,8}(?:人数|人手|人员|兵力|驻军|工人|矿工|猎人)"
            + "|(?:改成|调到|调至|调|派|加|减|补|增|撤)[0-9一二三四五六七八九十百两几]+(?:个|名)?(?:人|兵|工人|矿工|猎人))";
    private static final Pattern ORDER_CLAIM = Pattern.compile(
            "(?:" + SPEAKER + "|" + CLAUSE_START + ")(?:代你|替你|为你|给你|帮你)?"
                    + "(?:已经|现已|已|刚刚|刚才|刚|成功)" + ASSERTED + "*" + ORDER
                    + "|(?:" + SPEAKER + ASSERTED + "*|" + CLAUSE_START + ")" + ORDER + "(?:了|成功)");
    private static final Pattern PROMISE = Pattern.compile(
            "(?:" + SPEAKER + "(?:会|将|要|来|马上|立即|立刻|这就|等会儿|随后|接下来|一定|定会)"
                    + "|" + CLAUSE_START + "(?:会|将|马上|立即|立刻|这就)"
                    + "|承诺|保证|确保|替你|帮你|为你)"
                    + ASSERTED + "*(?:" + CHANGE + "|" + ORDER + ")");

    private TrialSketch() {}

    record Sketch(String kind, String query, String target, List<String> evidence, String text) {
        Sketch {
            evidence = List.copyOf(evidence);
        }
    }

    static Sketch parse(String json, Set<String> availableQueries, Set<String> availableFacts) {
        if (json == null || availableQueries == null || availableFacts == null || !JSON_TOKENS.matcher(json).matches()) {
            throw new IllegalArgumentException("军师回复必须是一份合法的只读 JSON 对象。");
        }
        Map<String, String> fields = new HashMap<>();
        List<String> evidence = null;
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (field.equals("evidence") && evidence == null) {
                    evidence = readEvidence(reader, availableFacts);
                } else if (STRING_FIELDS.contains(field) && !fields.containsKey(field)) {
                    fields.put(field, readString(reader));
                } else {
                    throw new IllegalArgumentException("军师回复含未知或重复字段。");
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || evidence == null || fields.size() != STRING_FIELDS.size()) {
                throw new IllegalArgumentException("军师回复须完整填写五个字段。");
            }
        } catch (IOException | IllegalStateException malformed) {
            throw new IllegalArgumentException("军师回复必须是一份合法的只读 JSON 对象。", malformed);
        }

        var sketch = new Sketch(fields.get("kind"), fields.get("query"), fields.get("target"), evidence, fields.get("text"));
        switch (sketch.kind()) {
            case "query" -> {
                if (sketch.query().isBlank() || !availableQueries.contains(sketch.query())
                        || !QUERY_TARGETS.contains(sketch.target()) || !sketch.evidence().isEmpty() || !sketch.text().isEmpty()) {
                    throw new IllegalArgumentException("军师只能请求一次白名单查询并指定合法目标。");
                }
            }
            case "ask", "advice" -> {
                if (!sketch.query().isEmpty() || !sketch.target().isEmpty()
                        || sketch.kind().equals("advice") && sketch.evidence().isEmpty() || !validText(sketch.text())) {
                    throw new IllegalArgumentException("军师答复须为简短的只读文字，建议须引用已知事实。");
                }
            }
            default -> throw new IllegalArgumentException("军师回复类型无效。");
        }
        return sketch;
    }

    private static List<String> readEvidence(JsonReader reader, Set<String> availableFacts) throws IOException {
        List<String> evidence = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            String fact = readString(reader);
            if (fact.isBlank() || !availableFacts.contains(fact)) {
                throw new IllegalArgumentException("军师回复只能引用已知事实。");
            }
            evidence.add(fact);
        }
        reader.endArray();
        return evidence;
    }

    private static String readString(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException("军师回复字段类型无效。");
        return reader.nextString();
    }

    private static boolean validText(String text) {
        if (text.isBlank() || text.codePointCount(0, text.length()) > TEXT_LIMIT) return false;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (normalized.contains("```") || normalized.contains("~~~")) return false;
        String plain = normalized.replaceAll("[\\p{javaWhitespace}\\p{Cf}*`_#]", "");
        return !plain.isEmpty() && !ORDER_CLAIM.matcher(plain).find() && !PROMISE.matcher(plain).find();
    }
}
