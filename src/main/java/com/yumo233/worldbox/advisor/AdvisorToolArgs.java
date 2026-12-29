package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.yumo233.worldbox.sim.CityPolicy;

/**
 * 工具参数的解析与校验（工单 §3）。
 *
 * <p>模型给的 JSON 什么都可能：少字段、字符串里混空格、数组里塞 200 个 id、policy 写个
 * 不存在的词。这里把「能收」和「不能收」一次性定死，出错只抛
 * {@link IllegalArgumentException}，由 {@link AdvisorTools} 转成一句中文失败回执；</p>
 *
 * <p>纯 Java（只依赖 Gson），单测直接喂字符串。上限：一次最多改
 * {@value #MAX_CITY_IDS} 座城、信正文最多 {@value #MAX_MAIL_CHARS} 字。</p>
 */
public final class AdvisorToolArgs {

    /** 一次 {@code set_city_policy} 最多改几座城。 */
    public static final int MAX_CITY_IDS = 64;
    /** 信件正文最多多少字。 */
    public static final int MAX_MAIL_CHARS = 200;

    /** {@code query_world} 的范围：自己的家底（缺省值）。 */
    public static final String SCOPE_SELF = "self";
    /** {@code query_world} 的范围：全世界总览（城数 / 人口 / 兵力 + 各国一行）。 */
    public static final String SCOPE_WORLD = "world";

    private AdvisorToolArgs() {}

    /** 工具名 → 参数对象；空串 / 空对象都当「没有参数」。 */
    public static JsonObject object(String inputJson) {
        if (inputJson == null || inputJson.isBlank()) {
            return new JsonObject();
        }
        JsonElement parsed;
        try {
            parsed = com.google.gson.JsonParser.parseString(inputJson);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("参数不是合法 JSON");
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("参数得是一个 JSON 对象");
        }
        return parsed.getAsJsonObject();
    }

    static int coordinate(JsonObject args, String field) {
        int value = asInt(args.get(field), field);
        if (value < 0) throw new IllegalArgumentException("开拓地点需要棋盘内的坐标");
        return value;
    }

    /** 必填的正整数 id。 */
    public static int requireId(JsonObject args, String field, String label) {
        JsonElement element = args.get(field);
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 " + field + "（" + label + "）");
        }
        int value = asInt(element, field);
        if (value <= 0) {
            throw new IllegalArgumentException(field + " 得是正整数（" + label + "），收到 " + value);
        }
        return value;
    }

    /** 可选 id：缺省 / 0 / null 都返回 0。 */
    public static int optionalId(JsonObject args, String field, String label) {
        JsonElement element = args.get(field);
        if (element == null || element.isJsonNull()) {
            return 0;
        }
        int value = asInt(element, field);
        if (value < 0) {
            throw new IllegalArgumentException(field + " 不能是负数（" + label + "），收到 " + value);
        }
        return value;
    }

    /**
     * {@code cityIds}：非空、最多 {@value #MAX_CITY_IDS} 个、每个都是正整数，重复的只留第一次。
     */
    public static List<Integer> cityIds(JsonObject args) {
        JsonElement element = args.get("cityIds");
        if (element == null || element.isJsonNull() || !element.isJsonArray()) {
            throw new IllegalArgumentException("缺少参数 cityIds（要一个城 id 数组）");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.isEmpty()) {
            throw new IllegalArgumentException("cityIds 不能是空数组");
        }
        if (array.size() > MAX_CITY_IDS) {
            throw new IllegalArgumentException("一次最多改 " + MAX_CITY_IDS + " 座城，收到 " + array.size());
        }
        List<Integer> out = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            int id = asInt(item, "cityIds");
            if (id <= 0) {
                throw new IllegalArgumentException("cityIds 里有不合法的城 id：" + id);
            }
            if (!out.contains(id)) {
                out.add(id);
            }
        }
        return List.copyOf(out);
    }

    /** {@code policy}：只认 muster / expand / defend（大小写不敏感）。 */
    public static CityPolicy policy(JsonObject args) {
        JsonElement element = args.get("policy");
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 policy（muster / expand / defend）");
        }
        String raw = element.getAsString();
        CityPolicy policy = CityPolicy.fromId(raw);
        if (policy == null) {
            throw new IllegalArgumentException("policy 只能是 muster / expand / defend，收到「"
                    + (raw == null ? "" : raw.trim()) + "」");
        }
        return policy;
    }

    /**
     * {@code scope}：只认 {@value #SCOPE_SELF} / {@value #SCOPE_WORLD}（大小写不敏感），缺省是 self。
     *
     * <p>模型可能填 all / global 之类的词：回一句人话点明合法值，别抛栈。</p>
     */
    public static String scope(JsonObject args) {
        JsonElement element = args == null ? null : args.get("scope");
        if (element == null || element.isJsonNull()) {
            return SCOPE_SELF;
        }
        String raw = element.getAsString() == null ? ""
                : element.getAsString().trim().toLowerCase(java.util.Locale.ROOT);
        if (raw.isEmpty() || SCOPE_SELF.equals(raw)) {
            return SCOPE_SELF;
        }
        if (SCOPE_WORLD.equals(raw)) {
            return SCOPE_WORLD;
        }
        throw new IllegalArgumentException("scope 只能是 self 或 world，收到「" + raw + "」");
    }

    /** {@code kind}：五种信之一。 */
    public static AdvisorMailKind mailKind(JsonObject args) {
        JsonElement element = args.get("kind");
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 kind（threat / negotiate / peace / declare_war / betray）");
        }
        AdvisorMailKind kind = AdvisorMailKind.parse(element.getAsString());
        if (kind == null) {
            throw new IllegalArgumentException("kind 只能是 threat / negotiate / peace / declare_war / betray，收到「"
                    + element.getAsString() + "」");
        }
        return kind;
    }

    /** 信正文：去掉首尾空白后不能为空，最长 {@value #MAX_MAIL_CHARS} 字（超出截断）。 */
    public static String mailText(JsonObject args) {
        JsonElement element = args.get("text");
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 text（信件正文）");
        }
        String text = element.getAsString().trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("text 不能是空的");
        }
        return text.length() <= MAX_MAIL_CHARS ? text : text.substring(0, MAX_MAIL_CHARS);
    }

    /** 可选的 {@code confirmed}：缺省 / null / 假都当 false。 */
    public static boolean mailConfirmed(JsonObject args) {
        return confirmed(args);
    }

    /**
     * 可选的 {@code confirmed}：缺省 / null / 假都当 false。
     *
     * <p>Item 495 起给 {@code order_army} / {@code set_city_policy} 共用：这两个动作也要玩家点头，
     * 模型在确认后的兜底轮里带 {@code confirmed=true} 调用。</p>
     */
    public static boolean confirmed(JsonObject args) {
        JsonElement element = args.get("confirmed");
        if (element == null || element.isJsonNull()) {
            return false;
        }
        if (element instanceof JsonPrimitive primitive) {
            if (primitive.isBoolean()) {
                return primitive.getAsBoolean();
            }
            if (primitive.isString()) {
                String raw = primitive.getAsString().trim();
                return "true".equalsIgnoreCase(raw) || "1".equals(raw) || "是".equals(raw);
            }
        }
        return false;
    }

    /** 必填的信件编号（信箱行里 #号后面的数字，正整数）。 */
    public static long requireMailId(JsonObject args) {
        JsonElement element = args.get("mailId");
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 mailId（信件编号）");
        }
        String raw = element.getAsString() == null ? "" : element.getAsString().trim();
        long value;
        try {
            value = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("mailId 得是整数，收到「" + raw + "」");
        }
        if (value <= 0) {
            throw new IllegalArgumentException("mailId 得是正整数（信件编号），收到 " + value);
        }
        return value;
    }

    /** {@code option}：只认 accept / reject / counter（大小写不敏感，也认中文）。 */
    public static String mailOption(JsonObject args) {
        JsonElement element = args.get("option");
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("缺少参数 option（accept / reject / counter）");
        }
        String raw = element.getAsString() == null ? "" : element.getAsString().trim().toLowerCase(java.util.Locale.ROOT);
        return switch (raw) {
            case "accept", "接受" -> "accept";
            case "reject", "拒绝" -> "reject";
            case "counter", "反提" -> "counter";
            default -> throw new IllegalArgumentException(
                    "option 只能是 accept / reject / counter，收到「" + element.getAsString() + "」");
        };
    }

    /** 可选的 {@code kind}：缺省 / null 返回 null（调用方给默认值）。 */
    public static AdvisorMailKind optionalMailKind(JsonObject args, String field) {
        JsonElement element = args.get(field);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        String raw = element.getAsString() == null ? "" : element.getAsString().trim();
        if (raw.isEmpty()) {
            return null;
        }
        AdvisorMailKind kind = AdvisorMailKind.parse(raw);
        if (kind == null) {
            throw new IllegalArgumentException(field + " 只能是 threat / negotiate / peace / declare_war / betray，收到「"
                    + raw + "」");
        }
        return kind;
    }

    /** 可选的正文：缺省 / null 返回空串，超出长度截断。 */
    public static String optionalText(JsonObject args, String field) {
        JsonElement element = args.get(field);
        if (element == null || element.isJsonNull()) {
            return "";
        }
        String text = element.getAsString();
        if (text == null) {
            return "";
        }
        text = text.trim();
        return text.length() <= MAX_MAIL_CHARS ? text : text.substring(0, MAX_MAIL_CHARS);
    }

    /** 截到 {@code max} 字（换行变「；」，省得回执里堆成一大段）。 */
    public static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replace('\n', '；');
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, Math.max(0, max - 1)) + "…";
    }

    private static int asInt(JsonElement element, String field) {
        if (element instanceof JsonPrimitive primitive && primitive.isNumber()) {
            try {
                return primitive.getAsBigDecimal().intValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                throw new IllegalArgumentException(field + " 得是整数且编号不能超出范围");
            }
        }
        if (element instanceof JsonPrimitive primitive && primitive.isString()) {
            try {
                return Integer.parseInt(primitive.getAsString().trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(field + " 得是整数，收到「" + primitive.getAsString() + "」");
            }
        }
        throw new IllegalArgumentException(field + " 得是整数");
    }
}
