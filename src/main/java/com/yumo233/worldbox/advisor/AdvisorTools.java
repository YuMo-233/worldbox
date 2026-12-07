package com.yumo233.worldbox.advisor;

import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.tool.AiTool;
import com.yumo233.yumoai.tool.ToolReply;

/**
 * 参谋的五个工具（工单 §3）。
 *
 * <p>这里只做三件事：<b>声明</b>（名字 / 中文描述 / JSON schema）、<b>解析</b>
 * （{@link AdvisorToolArgs}）、<b>转发</b>（{@link Backend}）。真正读快照的是客户端、
 * 真正改世界的是服务端 —— 工具本身不认识 Minecraft，单测可以拿假 Backend 直接跑。</p>
 *
 * <p>所有回执都截到 {@value #MAX_REPLY_CHARS} 字：模型吃的是「改了几座、成没成」，
 * 不是整张城表。</p>
 */
public final class AdvisorTools {

    public static final String QUERY_WORLD = "query_world";
    public static final String QUERY_POLITY = "query_polity";
    public static final String SET_CITY_POLICY = "set_city_policy";
    public static final String ORDER_ARMY = "order_army";
    public static final String SEND_MAIL = "send_mail";

    /** 每个工具回执最多多少字符。 */
    public static final int MAX_REPLY_CHARS = 200;

    /**
     * 工具要世界做什么。客户端实现：读本地快照 / 发包到服务端；单测实现：记下参数。
     */
    public interface Backend {
        /** 自己这边的全量摘要（多行文本）。 */
        String worldSummary();

        /** 某个国家的摘要；不存在时返回失败说明。 */
        String politySummary(int polityId);

        /** 批量改城策。 */
        Result setCityPolicy(List<Integer> cityIds, CityPolicy policy);

        /** 给一支在外军队下令：{@code targetCityId == 0} 表示原地驻守。 */
        Result orderArmy(int armyId, int targetCityId);

        /**
         * 发信。宣战 / 背叛在这里只会变成「暂存、等玩家确认」，不会直接生效；
         * 只有玩家刚在计划卡上确认过（客户端开了确认额度）且 {@code confirmed=true} 才直接发。
         */
        Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed);
    }

    /** 一次动作的结果（成功文案 / 失败原因都给模型看）。 */
    public record Result(boolean ok, String message) {
        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    private AdvisorTools() {}

    /** 五个工具，注册顺序就是模型看到的顺序。 */
    public static List<AiTool> all(Backend backend) {
        return List.of(
                new SimpleTool(QUERY_WORLD, "查自己的家底",
                        "查自己王国的完整情况：天数、城数、每座城的人口/粮/兵/城策/墙，"
                                + "在外军队在哪、各国跟我的关系、最近事件。不需要参数。",
                        "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                        (args, reply) -> reply.ok(shorten(backend.worldSummary()))),
                new SimpleTool(QUERY_POLITY, "查某个国家",
                        "查某个王国的详情：每座城的兵力和城策、总兵力、跟我是什么关系。"
                                + "polityId 用上下文「各国」那一行里的 #号后面的数字。",
                        "{\"type\":\"object\",\"properties\":{\"polityId\":{\"type\":\"integer\","
                                + "\"description\":\"国家 id，正整数\"}},\"required\":[\"polityId\"]}",
                        (args, reply) -> {
                            int polityId = AdvisorToolArgs.requireId(args, "polityId", "国家 id");
                            reply.ok(shorten(backend.politySummary(polityId)));
                        }),
                new SimpleTool(SET_CITY_POLICY, "批量改城策",
                        "给自己的一座或多座城改城策。policy：muster=征兵、expand=扩张、defend=守城。"
                                + "一次最多 64 座，只能改自己的城。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"cityIds\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},"
                                + "\"maxItems\":64,\"description\":\"要改的城 id，最多 64 座\"},"
                                + "\"policy\":{\"type\":\"string\",\"enum\":[\"muster\",\"expand\",\"defend\"],"
                                + "\"description\":\"muster 征兵 / expand 扩张 / defend 守城\"}},"
                                + "\"required\":[\"cityIds\",\"policy\"]}",
                        (args, reply) -> relay(reply,
                                backend.setCityPolicy(AdvisorToolArgs.cityIds(args), AdvisorToolArgs.policy(args)))),
                new SimpleTool(ORDER_ARMY, "调兵",
                        "给一支在外军队下令：去某座城开打，或者原地驻守。"
                                + "armyId 是「在外军队」里的 #号数字；targetCityId 省略或填 0 表示原地驻守。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"armyId\":{\"type\":\"integer\",\"description\":\"军队 id\"},"
                                + "\"targetCityId\":{\"type\":\"integer\","
                                + "\"description\":\"目标城 id；省略或 0 = 原地驻守\"}},"
                                + "\"required\":[\"armyId\"]}",
                        (args, reply) -> relay(reply, backend.orderArmy(
                                AdvisorToolArgs.requireId(args, "armyId", "军队 id"),
                                AdvisorToolArgs.optionalId(args, "targetCityId", "目标城 id")))),
                new SimpleTool(SEND_MAIL, "发外交信",
                        "给别的国家发一封信。kind：threat=威胁、negotiate=谈判（结盟请求）、peace=求和、"
                                + "declare_war=宣战、betray=背叛。threat/negotiate/peace 直接发；"
                                + "宣战和背叛会改两国关系，必须先用本工具把这条动作记下来（这时不会执行），"
                                + "再用 submit_plan 交一份计划，玩家点「就这么干」后系统按记下来的参数直接发出 —— "
                                + "玩家确认前别说已经宣战。confirmed=true 只在玩家刚确认过、让你照计划执行时用。"
                                + "text 写一句人话，最多 200 字。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"toPolityId\":{\"type\":\"integer\",\"description\":\"收信国家 id\"},"
                                + "\"kind\":{\"type\":\"string\","
                                + "\"enum\":[\"threat\",\"negotiate\",\"peace\",\"declare_war\",\"betray\"],"
                                + "\"description\":\"信的类型\"},"
                                + "\"text\":{\"type\":\"string\",\"maxLength\":200,"
                                + "\"description\":\"信件正文，一句人话\"},"
                                + "\"confirmed\":{\"type\":\"boolean\","
                                + "\"description\":\"玩家刚确认过这份计划时才填 true；平时省略\"}},"
                                + "\"required\":[\"toPolityId\",\"kind\",\"text\"]}",
                        (args, reply) -> relay(reply, backend.sendMail(
                                AdvisorToolArgs.requireId(args, "toPolityId", "收信国家 id"),
                                AdvisorToolArgs.mailKind(args),
                                AdvisorToolArgs.mailText(args),
                                AdvisorToolArgs.mailConfirmed(args)))));
    }

    /** 工具执行体：已经解析好的参数 + 回执口。 */
    @FunctionalInterface
    public interface Body {
        void run(JsonObject args, ToolReply reply);
    }

    /** 一个只带中文描述和 JSON schema 的简单工具。 */
    public static final class SimpleTool implements AiTool {

        private final String name;
        private final String label;
        private final String description;
        private final String schema;
        private final Body body;

        public SimpleTool(String name, String label, String description, String schema, Body body) {
            this.name = name;
            this.label = label;
            this.description = description;
            this.schema = schema;
            this.body = body;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public String inputSchemaJson() {
            // 构造时就该是合法 JSON；这里再 parse 一次，坏了立刻抛，别等模型那头 400
            JsonParser.parseString(schema);
            return schema;
        }

        @Override
        public String humanLabel() {
            return label;
        }

        @Override
        public void execute(String inputJson, ToolReply reply) {
            JsonObject args;
            try {
                args = AdvisorToolArgs.object(inputJson);
                body.run(args, reply);
            } catch (IllegalArgumentException e) {
                reply.fail(shorten(e.getMessage()));
            } catch (RuntimeException e) {
                reply.fail(shorten("工具执行出错：" + e));
            }
        }
    }

    /** 把 {@link Result} 变成工具回执。 */
    static void relay(ToolReply reply, Result result) {
        if (result == null) {
            reply.fail("没有拿到结果");
            return;
        }
        if (result.ok()) {
            reply.ok(shorten(result.message()));
        } else {
            reply.fail(shorten(result.message()));
        }
    }

    /** 截到 {@value #MAX_REPLY_CHARS} 字。 */
    public static String shorten(String text) {
        return AdvisorToolArgs.shorten(text, MAX_REPLY_CHARS);
    }
}
