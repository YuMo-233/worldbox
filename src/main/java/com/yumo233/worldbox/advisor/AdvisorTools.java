package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.Locale;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiPlan;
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

    public static final String LOCAL_WORK = "local_work";
    public static final String QUERY_WORLD = "query_world";
    public static final String QUERY_POLITY = "query_polity";
    public static final String SET_CITY_POLICY = "set_city_policy";
    public static final String SCHEDULE_CITY_POLICY = "schedule_city_policy";
    public static final String ORDER_ARMY = "order_army";
    public static final String SCHEDULE_ARMY = "schedule_army";
    public static final String SEND_MAIL = "send_mail";
    public static final String READ_MAIL = "read_mail";
    public static final String DRAFT_MAIL = "draft_mail";
    public static final String LIST_ALLIANCES = "list_alliances";
    public static final String SETTLE_AT_POSITION = "settle_at_position";
    public static final String SETTLE_NEAR_WOODLAND = "settle_near_woodland";
    public static final String CITY_TREND = "city_trend";
    public static final String PREVIEW_COLONY = "preview_colony";
    /** 内部计划步骤的类型。 */
    public static final String SETTLE = "settle";
    public static final String POLITY_ATTACK = "order_polity_attack";

    /** 每个工具回执最多多少字符。 */
    public static final int MAX_REPLY_CHARS = 200;

    /**
     * 读信、查联盟这类「翻清单」工具的回执上限。
     *
     * <p>不能用 {@value #MAX_REPLY_CHARS}：200 字装不下两边各 12 封信，会被拦腰砍，
     * 模型看到的就是半句话。这两样只在模型主动要看时才调，宽一点不占每轮上下文。</p>
     */
    public static final int MAX_BULK_REPLY_CHARS = 900;

    private static final String CONDITION_PROPERTIES =
            ",\"when_day\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":2147483647,"
                    + "\"description\":\"不早于这一天再执行，绝对天数，当前天数见查家底；0 或省略 = 不限日期\"},"
                    + "\"when_troops\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":2147483647,"
                    + "\"description\":\"城里的兵至少到这个数再执行；0 或省略 = 不限兵力\"}";

    private static final String CONDITION_DESC =
            " 至少填一个正整数条件：when_day=不早于第几天（绝对天数），when_troops=城里兵至少多少。"
                    + "先记下来、当天不动，每天日结算一次，所填条件都满足才执行；"
                    + "兵数条件从 when_day 当天（没给就按下单当天）起 60 天没满足就作废；"
                    + "城没了或易主也作废。返回的话会说明记下了什么，照原话转告玩家。";

    /**
     * 玩家确认闸门的说明，接在工具描述后面。
     *
     * <p>Item 495：{@code order_army} / {@code set_city_policy} 和 {@code send_mail} 的宣战 / 背叛
     * 共用同一套闸门 —— 先预览、玩家点头才执行。</p>
     */
    private static final String CONFIRM_DESC =
            " 本动作需要玩家确认。每轮只准备一条，工具成功准备后系统会直接展示确认卡。"
                    + "玩家确认后系统会提交卡片上列出的动作，结果以服务端回执为准。";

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

        /** 当前快照的短简报，{@code cityId == 0} 表示未指定城市。 */
        default String fieldBrief(String topic, int cityId) {
            return "当前无法查看局势简报。";
        }

        default Result attackPolity(int polityId, int cityId) {
            return Result.fail("当前参谋不能代选出征城市");
        }

        /** 某个国家的摘要；不存在时返回失败说明。 */
        String politySummary(int polityId);

        /**
         * 批量改城策。
         *
         * @param whenDay 不早于第几天（绝对天数，0 = 不限）；{@code whenTroops} 城里兵至少多少（0 = 不限）。
         *                两个都 0 立刻执行，否则由服务端排队等条件。
         * @param confirmed 兼容旧调用，生产实现以计划卡确认结果为准
         */
        Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops,
                boolean confirmed);

        /**
         * 给一支在外军队下令：{@code targetCityId == 0} 表示原地驻守。
         *
         * <p>{@code whenDay} / {@code whenTroops} 同 {@link #setCityPolicy}，兵数看的是这支军队老家的城。</p>
         *
         * @param confirmed 兼容旧调用，生产实现以计划卡确认结果为准
         */
        Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops, boolean confirmed);

        default Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops, boolean confirmed,
                ArmyOrderMode mode, int expectedTargetPolityId) {
            if (mode == ArmyOrderMode.legacy(targetCityId) && expectedTargetPolityId == 0) {
                return orderArmy(armyId, targetCityId, whenDay, whenTroops, confirmed);
            }
            return Result.fail("当前后端无法按指定军令核对目的地");
        }

        /**
         * 发信。宣战 / 背叛先准备动作，由玩家在计划卡上确认后提交。
         * @param confirmed 兼容旧调用，生产实现以计划卡确认结果为准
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

        default Result localWork(String job, String say) { return Result.blocked("请在本局问策里安排本城工作。"); }

        /** 查询和派遣共用当前轮的林地勘察结果。 */
        default Result woodland(boolean dispatch) {
            return Result.fail("此处不能勘察林地");
        }

        default Result settle(int x, int z, String name) {
            return Result.fail("这个后端还不支持建城（settle）");
        }

        /** 查看指定城市派遣开拓队的出发影响。 */
        default Result cityTrend(int cityId, int days) {
            return Result.fail("暂时无法查询历史。");
        }

        default Result previewColony(int cityId) {
            return Result.fail("此处不能查看开拓队出发影响");
        }
    }

    /** 一次动作的结果（成功文案 / 失败原因都给模型看）。 */
    public record Result(boolean ok, String message, ApiPlan confirmationPlan, boolean blocked) {
        public Result(boolean ok, String message, ApiPlan confirmationPlan) {
            this(ok, message, confirmationPlan, false);
        }

        static Result blocked(String reason) { return new Result(false, reason, null, true); }
        public Result(boolean ok, String message) {
            this(ok, message, null);
        }

        static Result confirmationRequired(ApiPlan plan) {
            return new Result(true, "待玩家确认", plan);
        }

        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    private AdvisorTools() {}

    /** 参谋工具，注册顺序就是模型看到的顺序。 */
    public static List<ApiTool> all(Backend backend) {
        return List.of(
                new SimpleTool(QUERY_WORLD, "查家底 / 查世界",
                        "回答当前局势、给建议或拟指令前，按问题查最新快照。"
                                + "scope=woodland 查最近可达林地城址（只读，不派队），scope=overview 查当务之急，scope=supply 查粮食民生，scope=defense 查来袭防务，"
                                + "scope=city 诊断单城。指定城市时填 city_id。"
                                + "scope=self（默认）查自己王国的城市、军队和外交，scope=world 查全局合计及各国明细。"
                                + "玩家无所属时按旁观者视角客观回答。",
                        "{\"type\":\"object\",\"properties\":{\"scope\":{\"type\":\"string\","
                                + "\"enum\":[\"self\",\"world\",\"overview\",\"supply\",\"defense\",\"city\",\"woodland\"]},"
                                + "\"city_id\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":2147483647,"
                                + "\"description\":\"四类局势简报可指定城市编号，省略或填 0 表示未指定\"}},"
                                + "\"required\":[]}",
                        (args, reply) -> queryWorld(backend, args, reply)),
                new SimpleTool(QUERY_POLITY, "查某个国家",
                        "查某个王国的详情：每座城的兵力和城策、总兵力、跟我是什么关系。"
                                + "polityId 用上下文「各国」那一行里的 #号后面的数字。",
                        "{\"type\":\"object\",\"properties\":{\"polityId\":{\"type\":\"integer\","
                                + "\"description\":\"国家 id，正整数\"}},\"required\":[\"polityId\"]}",
                        (args, reply) -> {
                            int polityId = AdvisorToolArgs.requireId(args, "polityId", "国家 id");
                            reply.ok(shorten(backend.politySummary(polityId)));
                        }),
                cityPolicyTool(backend, false),
                armyTool(backend, false),
                cityPolicyTool(backend, true),
                armyTool(backend, true),
                new SimpleTool(SEND_MAIL, "发外交信",
                        "给别的国家发一封信。kind：threat=威胁、negotiate=结盟请求、vassal=要求对方称臣或成为附庸、peace=求和、"
                                 + "declare_war=宣战、betray=背叛。text 写一句人话，最多 200 字。"
                                 + "宣战和背叛会改变两国关系。" + CONFIRM_DESC,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"toPolityId\":{\"type\":\"integer\",\"description\":\"收信国家 id\"},"
                                + "\"kind\":{\"type\":\"string\","
                                + "\"enum\":[\"threat\",\"negotiate\",\"vassal\",\"peace\",\"declare_war\",\"betray\"],"
                                + "\"description\":\"信的类型\"},"
                                + "\"text\":{\"type\":\"string\",\"maxLength\":200,"
                                + "\"description\":\"信件正文，一句人话\"}},"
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
                        "只起草回信，确认前不会发送。option：accept=接受、reject=拒绝、counter=反提（回一封同类型的信）。"
                                + "反提时 kind 说明回哪种信：threat=威胁、negotiate=谈判（结盟）、peace=求和；省略就沿用收到的那种。"
                                 + "反提时 text 是拟发送的正文，一句人话、最多 200 字。"
                                + CONFIRM_DESC,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"mailId\":{\"type\":\"integer\",\"description\":\"信件编号，收件行里 #号后面的数字\"},"
                                + "\"option\":{\"type\":\"string\",\"enum\":[\"accept\",\"reject\",\"counter\"],"
                                + "\"description\":\"接受 / 拒绝 / 反提\"},"
                                + "\"kind\":{\"type\":\"string\","
                                + "\"enum\":[\"threat\",\"negotiate\",\"vassal\",\"peace\",\"declare_war\",\"betray\"],"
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
                new SimpleTool(SETTLE_AT_POSITION, "按坐标开拓",
                        "在指定坐标派开拓队。只传玩家给出的 x,z 或标记坐标。"
                                + "普通建城直接执行，计划模式只出卡。抵达复查后才建城。",
                        "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\",\"minimum\":0},"
                                + "\"z\":{\"type\":\"integer\",\"minimum\":0}},"
                                + "\"required\":[\"x\",\"z\"],\"additionalProperties\":false}",
                        (args, reply) -> {
                            if (args.size() != 2 || !args.has("x") || !args.has("z")) {
                                throw new IllegalArgumentException("按坐标开拓只传 x、z");
                            }
                            relay(reply, backend.settle(AdvisorToolArgs.coordinate(args, "x"),
                                    AdvisorToolArgs.coordinate(args, "z"), ""));
                        }),
                new SimpleTool(LOCAL_WORK, "办理玩家目标",
                        "按玩家本轮原话只选一件事。砍树选伐木，增产选种田，断粮求救选救荒，建第二座城或外出安家选建城。查进展只用查询。",
                        "{\"type\":\"object\",\"properties\":{\"job\":{\"type\":\"string\",\"enum\":" + new com.google.gson.Gson().toJson(PlayerGoals.jobs)
                                + "},\"reply\":{\"type\":\"string\",\"description\":\"用一句口语向玩家说明你准备怎么办。不能提前声称成功、虚构数字或先决条件。\"}},\"required\":[\"job\",\"reply\"],\"additionalProperties\":false}",
                        (args, reply) -> {
                            String job = args.has("job") ? args.get("job").getAsString() : "";
                            String say = args.has("reply") ? args.get("reply").getAsString().strip() : "";
                            if (args.size() != 2 || !PlayerGoals.jobs.contains(job) || say.isBlank())
                                throw new IllegalArgumentException("没有听清要办的事情，尚未下令。");
                            relay(reply, backend.localWork(job, say), MAX_BULK_REPLY_CHARS);
                        }),
                new SimpleTool(SETTLE_NEAR_WOODLAND, "林地附近开拓",
                        "仅限明确要求在林地附近建立新城。伐木、种田和打猎一律不能用它。"
                                + "无需参数。普通建城直接执行，计划模式只出卡。抵达复查后才建城。",
                        "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}",
                        (args, reply) -> {
                            if (args.size() != 0) {
                                throw new IllegalArgumentException("林地附近开拓无需参数");
                            }
                            relay(reply, backend.woodland(true));
                        }),
                new SimpleTool(CITY_TREND, "查城市走势",
                        "调查过去1到30天人口、粮食、守军的变化和原因。只查本国，默认30天。",
                        "{\"type\":\"object\",\"properties\":{\"city_id\":{\"type\":\"integer\",\"minimum\":0,\"description\":\"本国城市编号，省略查全国\"},\"days\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":30}},\"additionalProperties\":false,\"required\":[]}",
                        (args, reply) -> {
                            if (!java.util.Set.of("city_id", "days").containsAll(args.keySet()))
                                throw new IllegalArgumentException("只接受 city_id 和 days");
                            int city = AdvisorToolArgs.optionalId(args, "city_id", "城市编号");
                            int days = args.has("days") ? AdvisorToolArgs.requireId(args, "days", "统计天数") : 30;
                            if (days > 30) throw new IllegalArgumentException("最多查询最近30天。");
                            relay(reply, backend.cityTrend(city, days), MAX_BULK_REPLY_CHARS);
                        }),
                new SimpleTool(PREVIEW_COLONY, "查开拓出发影响",
                        "查询指定城市派遣开拓队的出发影响。city_id 填本国出发城市编号。只读查询。",
                        "{\"type\":\"object\",\"properties\":{\"city_id\":{\"type\":\"integer\",\"minimum\":1,"
                                + "\"maximum\":2147483647}},\"required\":[\"city_id\"],\"additionalProperties\":false}",
                        (args, reply) -> {
                            if (args.size() != 1 || !args.has("city_id")) {
                                throw new IllegalArgumentException("查询开拓影响只传 city_id");
                            }
                            int cityId = AdvisorToolArgs.requireId(args, "city_id", "出发城市");
                            relay(reply, backend.previewColony(cityId), MAX_BULK_REPLY_CHARS);
                        }),
                new SimpleTool(POLITY_ATTACK, "选兵出征",
                        "明确要求攻打一个王国或敌城，且未指定军号时用。polityId 是敌国编号，cityId 不填则自动选城。"
                                + "自动留守并从有余力的本国城市出兵，需要时按外交规则备战。不要重复发宣战信。" + CONFIRM_DESC,
                        "{\"type\":\"object\",\"properties\":{\"polityId\":{\"type\":\"integer\",\"minimum\":1},\"cityId\":{\"type\":\"integer\",\"minimum\":0}},\"required\":[\"polityId\"]}",
                        (args, reply) -> relay(reply, backend.attackPolity(
                                AdvisorToolArgs.requireId(args, "polityId", "对方王国"),
                                AdvisorToolArgs.optionalId(args, "cityId", "目标城")))));
    }

    private static ApiTool cityPolicyTool(Backend backend, boolean scheduled) {
        return new SimpleTool(scheduled ? SCHEDULE_CITY_POLICY : SET_CITY_POLICY,
                scheduled ? "按条件改城策" : "立即改城策",
                "给自己的一座或多座城改城策。policy：muster=征兵、expand=扩张、defend=守城。"
                        + "一次最多 64 座，只能改自己的城。"
                        + (scheduled ? CONDITION_DESC + CONFIRM_DESC
                                : "单城即时指令直接执行。批量或计划模式会等待玩家确认。"),
                actionSchema("\"cityIds\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},"
                                + "\"maxItems\":64,\"description\":\"要改的城 id，最多 64 座\"},"
                                + "\"policy\":{\"type\":\"string\",\"enum\":[\"muster\",\"expand\",\"defend\"],"
                                + "\"description\":\"muster 征兵 / expand 扩张 / defend 守城\"}",
                        "\"cityIds\",\"policy\"", scheduled),
                (args, reply) -> {
                    Timing timing = timing(args, scheduled, SCHEDULE_CITY_POLICY);
                    relay(reply, backend.setCityPolicy(AdvisorToolArgs.cityIds(args), AdvisorToolArgs.policy(args),
                            timing.day(), timing.troops(), AdvisorToolArgs.confirmed(args)));
                });
    }

    private static ApiTool armyTool(Backend backend, boolean scheduled) {
        return new SimpleTool(scheduled ? SCHEDULE_ARMY : ORDER_ARMY, scheduled ? "按条件调兵" : "立即调兵",
                "只在玩家明确下令时准备军令。询问可否撤回、是否该增援或问战况时，用查询工具。"
                        + "armyId 必须来自实际在外军队的编号。mode=return_home 撤回母城并省略目标城；"
                        + "reinforce 增援同国城，attack 攻打或改道去敌方城，hold 停止行军、原地驻守。"
                        + "增援和攻打须提供准确的 targetCityId。省略 mode 时有目标城则攻打，否则驻守。"
                        + (scheduled ? CONDITION_DESC : "") + CONFIRM_DESC,
                actionSchema("\"armyId\":{\"type\":\"integer\",\"description\":\"军队 id\"},"
                                + "\"targetCityId\":{\"type\":\"integer\","
                                + "\"description\":\"攻打或增援的城号；撤回母城或驻守请省略\"},"
                                + "\"mode\":{\"type\":\"string\",\"enum\":[\"attack\",\"reinforce\",\"return_home\",\"hold\"]}",
                        "\"armyId\"", scheduled),
                (args, reply) -> {
                    Timing timing = timing(args, scheduled, SCHEDULE_ARMY);
                    int targetCityId = AdvisorToolArgs.optionalId(args, "targetCityId", "目标城 id");
                    JsonElement modeArg = args.get("mode");
                    if (modeArg != null && !modeArg.isJsonNull()
                            && (!(modeArg instanceof JsonPrimitive primitive) || !primitive.isString())) {
                        throw new IllegalArgumentException("军令类型须为字符串");
                    }
                    ArmyOrderMode mode = modeArg == null || modeArg.isJsonNull()
                            ? ArmyOrderMode.legacy(targetCityId) : ArmyOrderMode.parse(modeArg.getAsString());
                    relay(reply, backend.orderArmy(AdvisorToolArgs.requireId(args, "armyId", "军队 id"),
                            targetCityId, timing.day(), timing.troops(), AdvisorToolArgs.confirmed(args), mode, 0));
                });
    }

    private static String actionSchema(String properties, String required, boolean scheduled) {
        return "{\"type\":\"object\",\"properties\":{" + properties + (scheduled ? CONDITION_PROPERTIES : "")
                + "},\"required\":[" + required + "]}";
    }

    private record Timing(int day, int troops) {
        private static final Timing IMMEDIATE = new Timing(0, 0);
    }

    private static Timing timing(JsonObject args, boolean scheduled, String scheduleName) {
        if (!scheduled) {
            if (args.has("when_day") || args.has("when_troops")) {
                throw new IllegalArgumentException("即时指令不填条件；按条件执行请用 " + scheduleName);
            }
            return Timing.IMMEDIATE;
        }
        int day = AdvisorToolArgs.optionalId(args, "when_day", "不早于第几天");
        int troops = AdvisorToolArgs.optionalId(args, "when_troops", "城里最少兵数");
        if (day == 0 && troops == 0) {
            throw new IllegalArgumentException("按条件执行至少需要一个正整数条件：when_day 或 when_troops");
        }
        return new Timing(day, troops);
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
                reply.blocked(shorten(e.getMessage()));
            } catch (RuntimeException e) {
                reply.fail(shorten("工具执行出错：" + e));
            }
        }
    }

    private static void queryWorld(Backend backend, JsonObject args, ApiToolReply reply) {
        String scope = queryWorldScope(args);
        int cityId = queryWorldCityId(args);
        if (cityId > 0 && (AdvisorToolArgs.SCOPE_SELF.equals(scope) || AdvisorToolArgs.SCOPE_WORLD.equals(scope) || "woodland".equals(scope))) {
            reply.blocked("指定 city_id 时，请把 scope 设为 overview、supply、defense 或 city。");
            return;
        }
        switch (scope) {
            case "woodland" -> relay(reply, backend.woodland(false));
            case AdvisorToolArgs.SCOPE_SELF -> reply.ok(shorten(backend.worldSummary()));
            case AdvisorToolArgs.SCOPE_WORLD -> reply.ok(shorten(backend.worldOverview(), MAX_BULK_REPLY_CHARS));
            case "overview", "supply", "defense", "city" -> reply.ok(backend.fieldBrief(scope, cityId));
            default -> reply.blocked("scope 只能是 self、world、overview、supply、defense、city 或 woodland。");
        }
    }

    private static String queryWorldScope(JsonObject args) {
        JsonElement element = args.get("scope");
        if (element == null || element.isJsonNull()) {
            return AdvisorToolArgs.SCOPE_SELF;
        }
        if (!(element instanceof JsonPrimitive value) || !value.isString()) {
            throw new IllegalArgumentException("scope 得是文本，能填 self、world、overview、supply、defense、city 或 woodland。");
        }
        String scope = value.getAsString().trim().toLowerCase(Locale.ROOT);
        return scope.isEmpty() ? AdvisorToolArgs.SCOPE_SELF : scope;
    }

    private static int queryWorldCityId(JsonObject args) {
        JsonElement element = args.get("city_id");
        if (element == null || element.isJsonNull()) {
            return 0;
        }
        String error = "city_id 得是 0 或有效的正整数城市编号。";
        if (!(element instanceof JsonPrimitive value) || !value.isNumber()) {
            throw new IllegalArgumentException(error);
        }
        int cityId;
        try {
            cityId = value.getAsBigDecimal().intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(error, e);
        }
        if (cityId < 0) {
            throw new IllegalArgumentException(error);
        }
        return cityId;
    }

    /** 把 {@link Result} 变成工具回执。 */
    static void relay(ApiToolReply reply, Result result) {
        relay(reply, result, MAX_REPLY_CHARS);
    }

    private static void relay(ApiToolReply reply, Result result, int maxChars) {
        if (result == null) {
            reply.fail("没有拿到结果");
            return;
        }
        if (result.ok()) {
            if (result.confirmationPlan() == null) {
                reply.ok(shorten(result.message(), maxChars));
            } else {
                JsonObject receipt = new JsonObject();
                receipt.addProperty("status", "confirmation_required");
                receipt.add("plan", JsonParser.parseString(result.confirmationPlan().toJson()));
                reply.ok(receipt.toString());
            }
        } else {
            if (result.blocked()) reply.blocked(shorten(result.message(), MAX_BULK_REPLY_CHARS));
            else reply.fail(shorten(result.message(), maxChars));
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
