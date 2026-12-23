package com.yumo233.worldbox.advisor;

import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiTool;
import com.yumo233.yumoai.api.ApiToolReply;

/**
 * 参谋的工具（工单 §3、§5）。
 *
 * <p>这里只做三件事：<b>声明</b>（名字 / 中文描述 / JSON schema）、<b>解析</b>
 * （{@link AdvisorToolArgs}）、<b>转发</b>（{@link Backend}）。真正读快照的是客户端、
 * 真正改世界的是服务端 —— 工具本身不认识 Minecraft，单测可以拿假 Backend 直接跑。</p>
 *
 * <p>回执都截断：一般的截到 {@value #MAX_REPLY_CHARS} 字 —— 模型吃的是「改了几座、成没成」，
 * 不是整张城表；{@code read_mail} / {@code list_alliances} 这种翻清单的截到
 * {@value #MAX_BULK_REPLY_CHARS}，200 字装不下两边各 12 封信。</p>
 */
public final class AdvisorTools {

    public static final String QUERY_WORLD = "query_world";
    public static final String QUERY_POLITY = "query_polity";
    public static final String SET_CITY_POLICY = "set_city_policy";
    public static final String ORDER_ARMY = "order_army";
    public static final String SEND_MAIL = "send_mail";
    public static final String READ_MAIL = "read_mail";
    public static final String DRAFT_MAIL = "draft_mail";
    public static final String LIST_ALLIANCES = "list_alliances";
    /** AI 参谋自己动手建城（走服务端权限校验）。 */
    public static final String SETTLE = "settle";
    /** Item 538：给城改名。 */
    public static final String RENAME_CITY = "rename_city";
    /** Item 538：改国号。 */
    public static final String RENAME_POLITY = "rename_polity";
    /** Item 538：迁都。 */
    public static final String SET_CAPITAL = "set_capital";
    /** Item 538：弃城。 */
    public static final String ABANDON_CITY = "abandon_city";

    /** 每个工具回执最多多少字符。 */
    public static final int MAX_REPLY_CHARS = 200;

    /**
     * 读信、查联盟这类「翻清单」工具的回执上限。
     *
     * <p>不能用 {@value #MAX_REPLY_CHARS}：200 字装不下两边各 12 封信，会被拦腰砍，
     * 模型看到的就是半句话。这两样只在模型主动要看时才调，宽一点不占每轮上下文。</p>
     */
    public static final int MAX_BULK_REPLY_CHARS = 900;

    /** 两个可选条件参数的 schema（不含外面 properties 的收尾大括号），两个动作工具共用。 */
    private static final String CONDITION_SCHEMA =
            "\"when_day\":{\"type\":\"integer\",\"minimum\":0,"
                    + "\"description\":\"不早于这一天再执行，绝对天数，当前天数见查家底；0 或省略 = 不限日期\"},"
                    + "\"when_troops\":{\"type\":\"integer\",\"minimum\":0,"
                    + "\"description\":\"城里的兵至少到这个数再执行；0 或省略 = 不限兵力\"}";

    /** 条件待办的说明，接在工具描述后面。 */
    private static final String CONDITION_DESC =
            " 也可以带上条件：when_day=不早于第几天（绝对天数），when_troops=城里兵至少多少。"
                    + "带了条件就先记下来、当天不动，每天日结算一次，两个条件都满足才执行；"
                    + "兵数条件从 when_day 当天（没给就按下单当天）起 60 天没满足就作废；"
                    + "城没了或易主也作废。返回的话会说明记下了什么，照原话转告玩家。";

    /**
     * 玩家确认闸门的说明，接在工具描述后面。
     *
     * <p>Item 495：{@code order_army} / {@code set_city_policy} 和 {@code send_mail} 的宣战 / 背叛
     * 共用同一套闸门 —— 先预览、玩家点头才执行。</p>
     */
    private static final String CONFIRM_DESC =
            " 本动作需要玩家确认：调用后客户端只照实记下参数并给出人话执行预览，不会立刻执行；"
                    + "接着用 submit_plan 交一份计划，玩家在计划卡上点「就这么干」之后，系统才按记下的参数发出执行。"
                    + "confirmed=true 只在玩家刚确认过这份计划、让你照计划执行时填；平时省略。";

    /**
     * 工具要世界做什么。客户端实现：读本地快照 / 发包到服务端；单测实现：记下参数。
     */
    public interface Backend {
        /** 自己这边的全量摘要（多行文本）。 */
        String worldSummary();

        /**
         * 全世界总览（{@code scope=world}）：全世界几座城、多少人、总兵力，加各国一行。
         *
         * <p>与 {@link #worldSummary()} 分开，是因为两者的截断上限不同：家底截到
         * {@value #MAX_REPLY_CHARS} 就够，世界总览要装下各国，用
         * {@value #MAX_BULK_REPLY_CHARS}。没进对局时返回失败说明。</p>
         */
        String worldOverview();

        /** 某个国家的摘要；不存在时返回失败说明。 */
        String politySummary(int polityId);

        /**
         * 批量改城策。
         *
         * @param whenDay 不早于第几天（绝对天数，0 = 不限）；{@code whenTroops} 城里兵至少多少（0 = 不限）。
         *                两个都 0 立刻执行，否则由服务端排队等条件。
         * @param confirmed 玩家刚在计划卡上确认过这份计划才为 true；否则只记预览、不执行（Item 495）
         */
        Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops,
                boolean confirmed);

        /**
         * 给一支在外军队下令：{@code targetCityId == 0} 表示原地驻守。
         *
         * <p>{@code whenDay} / {@code whenTroops} 同 {@link #setCityPolicy}，兵数看的是这支军队老家的城。</p>
         *
         * @param confirmed 玩家刚在计划卡上确认过这份计划才为 true；否则只记预览、不执行（Item 495）
         */
        Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops, boolean confirmed);

        /**
         * 发信。宣战 / 背叛在这里只会变成「暂存、等玩家确认」，不会直接生效；
         * 只有玩家刚在计划卡上确认过（客户端开了确认额度）且 {@code confirmed=true} 才直接发。
         */
        Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed);

        /** 自己的信箱全文（收件、寄出、联盟），多行文本。 */
        String mailboxText();

        /** 联盟与停战清单，多行文本。 */
        String allianceText();

        /**
         * 起草一封回信。{@code option} = {@code accept} / {@code reject} / {@code counter}；
         * 反提时 {@code counterKind} 是要回哪种信（null = 沿用收到的那种）。
         *
         * <p>只起草、不发送：正文给玩家看，玩家在计划卡上点头之后才真答复。</p>
         */
        Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text);

        /** 让自己的王国在 (x,z) 放移民建城。不支持的旧后端给一句失败。 */
        default Result settle(int x, int z, String name) {
            return Result.fail("这个后端还不支持建城（settle）");
        }

        /** 记下一条 2–4 步的长线计划。不支持的旧后端给一句失败。 */
        default Result startPlan(String title, List<Plans.Step> steps) {
            return Result.fail("这个后端还不支持长线计划");
        }

        /** Item 538：给自己的城改名。名字空 / 超长 / 带控制字符由服务端明确拒绝。 */
        default Result renameCity(int cityId, String name) {
            return Result.fail("这个后端还不支持给城改名（rename_city）");
        }

        /** Item 538：改自己的国号。 */
        default Result renamePolity(String name) {
            return Result.fail("这个后端还不支持改国号（rename_polity）");
        }

        /** Item 538：迁都到自己名下的某座城。 */
        default Result setCapital(int cityId) {
            return Result.fail("这个后端还不支持迁都（set_capital）");
        }

        /** Item 538：弃城（整座城连同人口 / 驻军一起消失，只剩最后一座城时会被拒）。 */
        default Result abandonCity(int cityId) {
            return Result.fail("这个后端还不支持弃城（abandon_city）");
        }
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

    /** 十三个工具，注册顺序就是模型看到的顺序。 */
    public static List<ApiTool> all(Backend backend) {
        return List.of(
                new SimpleTool(QUERY_WORLD, "查家底 / 查世界",
                        "查数字。scope=self（缺省）：自己王国的完整情况——天数、城数、每座城的人口/粮/兵/城策/墙，"
                                + "在外军队在哪、各国跟我的关系、最近事件。"
                                + "scope=world：全世界总览——全世界共几座城、多少人、总兵力，"
                                + "以及各国一行（#id 名字、城数、人口、兵力、态度）。"
                                + "问「世界上一共几座城、多少人」这种全局问题就用 scope=world，别自己相加。",
                        "{\"type\":\"object\",\"properties\":{\"scope\":{\"type\":\"string\","
                                + "\"enum\":[\"self\",\"world\"],"
                                + "\"description\":\"self=自己的家底（缺省）；world=全世界总览\"}},"
                                + "\"required\":[]}",
                        (args, reply) -> {
                            if (AdvisorToolArgs.SCOPE_WORLD.equals(AdvisorToolArgs.scope(args))) {
                                // 世界总览要装下各国，用宽上限（不是 200 字）
                                reply.ok(shorten(backend.worldOverview(), MAX_BULK_REPLY_CHARS));
                            } else {
                                reply.ok(shorten(backend.worldSummary()));
                            }
                        }),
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
                                + "一次最多 64 座，只能改自己的城。"
                                + CONDITION_DESC
                                + CONFIRM_DESC,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"cityIds\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},"
                                + "\"maxItems\":64,\"description\":\"要改的城 id，最多 64 座\"},"
                                + "\"policy\":{\"type\":\"string\",\"enum\":[\"muster\",\"expand\",\"defend\"],"
                                + "\"description\":\"muster 征兵 / expand 扩张 / defend 守城\"},"
                                + CONDITION_SCHEMA
                                + ",\"confirmed\":{\"type\":\"boolean\",\"description\":\"玩家刚确认过这份计划时才填 true；平时省略\"}"
                                + "},"
                                + "\"required\":[\"cityIds\",\"policy\"]}",
                        (args, reply) -> relay(reply,
                                backend.setCityPolicy(AdvisorToolArgs.cityIds(args), AdvisorToolArgs.policy(args),
                                        AdvisorToolArgs.optionalId(args, "when_day", "不早于第几天"),
                                        AdvisorToolArgs.optionalId(args, "when_troops", "城里最少兵数"),
                                        AdvisorToolArgs.confirmed(args)))),
                new SimpleTool(ORDER_ARMY, "调兵",
                        "给一支在外军队下令：去某座城开打，或者原地驻守。"
                                + "armyId 是「在外军队」里的 #号数字；targetCityId 省略或填 0 表示原地驻守。"
                                + CONDITION_DESC
                                + CONFIRM_DESC,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"armyId\":{\"type\":\"integer\",\"description\":\"军队 id\"},"
                                + "\"targetCityId\":{\"type\":\"integer\","
                                + "\"description\":\"目标城 id；省略或 0 = 原地驻守\"},"
                                + CONDITION_SCHEMA
                                + ",\"confirmed\":{\"type\":\"boolean\",\"description\":\"玩家刚确认过这份计划时才填 true；平时省略\"}"
                                + "},"
                                + "\"required\":[\"armyId\"]}",
                        (args, reply) -> relay(reply, backend.orderArmy(
                                AdvisorToolArgs.requireId(args, "armyId", "军队 id"),
                                AdvisorToolArgs.optionalId(args, "targetCityId", "目标城 id"),
                                AdvisorToolArgs.optionalId(args, "when_day", "不早于第几天"),
                                AdvisorToolArgs.optionalId(args, "when_troops", "城里最少兵数"),
                                AdvisorToolArgs.confirmed(args)))),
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
                                AdvisorToolArgs.mailConfirmed(args)))),
                new SimpleTool(READ_MAIL, "读信箱",
                        "读自己王国的信箱全文：收到哪些信（谁、第几天、什么事、还剩几天、答复了没有）、"
                                + "自己寄出过什么、加入了什么联盟。不需要参数。"
                                + "只知道摘要、要看正文或要答复时用这个。",
                        "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                        (args, reply) -> reply.ok(shorten(backend.mailboxText(), MAX_BULK_REPLY_CHARS))),
                new SimpleTool(DRAFT_MAIL, "起草回信",
                        "对收到的某一封信起草答复。option：accept=接受、reject=拒绝、counter=反提（回一封同类型的信）。"
                                + "反提时 kind 说明回哪种信：threat=威胁、negotiate=谈判（结盟）、peace=求和；省略就沿用收到的那种。"
                                + "text 是你替玩家拟的正文，一句人话、最多 200 字。"
                                + "本工具只起草，不发送：起草完必须再用 submit_plan 交一份计划，"
                                + "玩家在计划卡上点「就这么干」之后才真的答复。玩家确认前别说已经答复。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"mailId\":{\"type\":\"integer\",\"description\":\"信件编号，收件行里 #号后面的数字\"},"
                                + "\"option\":{\"type\":\"string\",\"enum\":[\"accept\",\"reject\",\"counter\"],"
                                + "\"description\":\"接受 / 拒绝 / 反提\"},"
                                + "\"kind\":{\"type\":\"string\","
                                + "\"enum\":[\"threat\",\"negotiate\",\"peace\",\"declare_war\",\"betray\"],"
                                + "\"description\":\"反提时回哪种信；其它情况省略\"},"
                                + "\"text\":{\"type\":\"string\",\"maxLength\":200,"
                                + "\"description\":\"回复正文，一句人话\"}},"
                                + "\"required\":[\"mailId\",\"option\",\"text\"]}",
                        (args, reply) -> relay(reply, backend.draftMail(
                                AdvisorToolArgs.requireMailId(args),
                                AdvisorToolArgs.mailOption(args),
                                AdvisorToolArgs.optionalMailKind(args, "kind"),
                                AdvisorToolArgs.mailText(args)))),
                new SimpleTool(LIST_ALLIANCES, "查联盟与停战",
                        "列出自己参与的联盟（名字、等级、成员）和所有还在生效的停战协议（跟谁、停到第几天）。"
                                + "不需要参数。",
                        "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                        (args, reply) -> reply.ok(shorten(backend.allianceText(), MAX_BULK_REPLY_CHARS))),
                new SimpleTool(SETTLE, "放移民建城",
                        "让自己的王国在 (x,z) 建一座新城。x、z 是世界坐标格（整数），name 可选（最多 24 字，缺省「新移民城」）。"
                                + "离别的城太近 / 没地 / 越界会被拒并说明；建完想让它发展，再用 set_city_policy 把新城设成 expand。",
                        "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\",\"description\":\"世界 x 坐标\"},"
                                + "\"z\":{\"type\":\"integer\",\"description\":\"世界 z 坐标\"},"
                                + "\"name\":{\"type\":\"string\",\"description\":\"城名，可选，最多 24 字\"}},"
                                + "\"required\":[\"x\",\"z\"]}",
                        (args, reply) -> {
                            JsonElement xe = args.get("x");
                            JsonElement ze = args.get("z");
                            if (xe == null || ze == null || !xe.isJsonPrimitive() || !ze.isJsonPrimitive()) {
                                throw new IllegalArgumentException("缺少参数 x / z（建城的坐标格，整数）");
                            }
                            int x = xe.getAsInt();
                            int z = ze.getAsInt();
                            String name = "";
                            JsonElement ne = args.get("name");
                            if (ne != null && !ne.isJsonNull()) {
                                if (!ne.isJsonPrimitive()) {
                                    throw new IllegalArgumentException("name 得是字符串");
                                }
                                name = ne.getAsString();
                            }
                            relay(reply, backend.settle(x, z, name));
                        }),
                new SimpleTool(RENAME_CITY, "给城改名",
                        "给自己的一座城改名，玩家马上能看到新城名（事件记录里也会留一条）。"
                                + "cityId 用家底里每座城前面的 #号数字。名字不能为空、不能超过 16 字（中英文都按字数算），"
                                + "超了 / 空了 / 带乱码会被明确拒绝并告诉你原因，不会静默失败。"
                                + "名字非法时要照实把拒绝原因转告玩家，别说改好了。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"cityId\":{\"type\":\"integer\",\"description\":\"要改名的城 id\"},"
                                + "\"name\":{\"type\":\"string\",\"description\":\"新城名，1–16 字\"}},"
                                + "\"required\":[\"cityId\",\"name\"]}",
                        (args, reply) -> relay(reply, backend.renameCity(
                                AdvisorToolArgs.requireId(args, "cityId", "要改名的城 id"),
                                AdvisorToolArgs.optionalText(args, "name")))),
                new SimpleTool(RENAME_POLITY, "改国号",
                        "给自己的国家改国号，玩家马上能看到（事件记录里也会留一条）。名字最多 16 字。"
                                + "不能为空、不能超过 16 字，非法会被明确拒绝并说明原因。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"name\":{\"type\":\"string\",\"description\":\"新国号，1–16 字\"}},"
                                + "\"required\":[\"name\"]}",
                        (args, reply) -> relay(reply, backend.renamePolity(
                                AdvisorToolArgs.optionalText(args, "name")))),
                new SimpleTool(SET_CAPITAL, "迁都",
                        "把自己的都城迁到名下另一座城。cityId 用家底里每座城前面的 #号数字，只能迁到自己的城。"
                                + "迁完都城标记和事件记录都会更新。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"cityId\":{\"type\":\"integer\",\"description\":\"新都城 id\"}},"
                                + "\"required\":[\"cityId\"]}",
                        (args, reply) -> relay(reply, backend.setCapital(
                                AdvisorToolArgs.requireId(args, "cityId", "新都城 id")))),
                new SimpleTool(ABANDON_CITY, "弃城",
                        "放弃名下的一座城：城连同人口、驻军一起消失，领地收回。"
                                + "只剩最后一座城时会被拒绝（那等于灭国）。这个动作撤不回，下之前要跟玩家说清楚。",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"cityId\":{\"type\":\"integer\",\"description\":\"要放弃的城 id\"}},"
                                + "\"required\":[\"cityId\"]}",
                        (args, reply) -> relay(reply, backend.abandonCity(
                                AdvisorToolArgs.requireId(args, "cityId", "要放弃的城 id")))));
    }

    /** 工具执行体：已经解析好的参数 + 回执口。 */
    @FunctionalInterface
    public interface Body {
        void run(JsonObject args, ApiToolReply reply);
    }

    /** 一个只带中文描述和 JSON schema 的简单工具。 */
    public static final class SimpleTool implements ApiTool {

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
        public void execute(String inputJson, ApiToolReply reply) {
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
    static void relay(ApiToolReply reply, Result result) {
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

    /** 截到 {@code max} 字（翻清单类工具用 {@link #MAX_BULK_REPLY_CHARS}）。 */
    public static String shorten(String text, int max) {
        return AdvisorToolArgs.shorten(text, max);
    }
}
