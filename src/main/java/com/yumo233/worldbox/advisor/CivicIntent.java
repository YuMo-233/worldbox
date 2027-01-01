package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 复核模型已选的民生动作，并兼容旧指令入口。城市和地块由调用方核对。 */
final class CivicIntent {
    enum Action { INDUSTRY, WOOD, ORE, FARM, EXPAND_FIELD, HARVEST, HUNT, RELIEF,
        STOP_HUNT, STOP_ORE, STOP_WOOD, STOP_INDUSTRY, RESUME_INDUSTRY, HOLD, RESUME,
        STATUS, HUNT_REPORT, ADVICE, CLARIFY }

    record Part(Action action, String clause) {}

    private static final String COORD = "[（(]\s*[-−－]?[0-9０-９]+\s*[,，、]\s*[-−－]?[0-9０-９]+\s*[）)]";
    private static final String POINT_PREFIX = "(?:(?:地图标点|标点|坐标)[:：]?)?" + COORD + "[:：]?";
    private static final Pattern CLAUSE = Pattern.compile("(?:" + COORD + "|[^，,。；;！!、？?\r\n])+[？?]?");
    private static final Pattern CONNECTOR = Pattern.compile("顺便|同时|另外|并且|还要|以及|还有个事|再(?:叫|派|帮|让)|(?<=工业强国)就(?=帮|派|让|去)");
    private static final Pattern OTHER = Pattern.compile("委托|城策|城市策略|(?:长期|持续|自动)(?:向东|往东)?(?:开拓|建城)"
            + "|(?:兵|军队|部队|开拓队).{0,8}(?:撤回|回来|回城)|出兵|派兵|驻军|驻守|调兵|征兵|军令|反攻|攻打|攻城|宣战"
            + "|结盟|盟友|附庸|外交|和谈|议和|停战|称臣|归顺|送礼|赔款"
            + "|(?:占(?:领|住|下)?|夺|抢|拿下|守住|控制|进驻).{0,8}矿|矿.{0,8}(?:归谁|属[于谁]|拿下|归咱|归我们|占住|占领)");
    private static final Pattern CONDITION = Pattern.compile("如果|假如|假设|要是|万一|倘若|只有.{1,24}才|除非|否则|或者|要么"
            + "|等到|等有|等.{1,22}(?:再|才|以后)|(?:够了|入库了|回来后|完工后|弄完|做完).{0,8}(?:再|才|就)"
            + "|(?:回来|回城|入库|成熟|收完|砍完|挖完|种完)(?:之)?后|等(?:天亮|天黑|粮够|人齐)|确认前|明[天日]|后天|下周|改天|过几天|第[0-9一二三四五六七八九十]+天|[0-9一二两三四五六七八九十]+天[后内]"
            + "|达到|至少|不超过|不少于|别只|不要只|不只|不光|之前|之后|直到|以后|.完再|.好再|然后(?:再|才|回来|回城|回家)|只准|只许|不得|必须|除了|除外"
            + "|只(?:砍|伐|收|打猎|种|开垦)|只(?:采|挖)(?!(?:煤|铁|钻石)(?:矿)?(?:吧|呀|啊|呢|了)?(?:$|[。，,！？!?；;]))"
            + "|留(?:守|下|着|点|几)|保留|果树|果园|松树|橡树|桦树|[0-9一二两三四五六七八九十]+[棵株]"
            + "|(?:派|叫|让)[0-9一两二三四五六七八九十]+(?:个|名|位)?人|(?:去|到|在|往)(?:别国|他国|敌国)|提醒我|再决定|再考虑|再说|打算|举例|比如|[“”‘’「」『』\"]");
    private static final Pattern DISCUSSION = Pattern.compile("你觉得|我想问|想知道|只想了解|先问|只问|先聊|聊聊|商量"
            + "|请问|告诉我|分析|建议|教我|讲讲|说说|解释|计划|方案|想了解|想打听|只是看看|帮我(?:看看|查查|查一下|看一下)|能(?:帮我|替我)(?![^?？吗]*好吗)|如何|怎么(?!样了)|为什么|为何|啥时候|什么时候"
            + "|要不要|该不该|能不能|可不可以|能否|是否|会不会|有没有|有无|值不值|值得|好不好|可以吗|行不行"
            + "|可行|好处|后果|代价|会怎样|要多久|够不够|干嘛|哪里|哪儿|多少|什么|[?？]|吗|咋办|怎么办");
    private static final Pattern GLOBAL_ASK = Pattern.compile("我想问|想知道|只想了解|(?:先|只)(?:问|查|看看|聊|讨论)"
            + "|你觉得|请问|请教|给.{0,4}建议|给.{0,4}方案|(?:有没有|能不能|能否|是否).{0,30}[，,；;]"
            + "|[，,；;](?:这样|这么做|能|可以|行|要|会|有没有|要不要|怎么|是不是|是否|风险|好不好|好吗|合适吗|怎么样)"
            + "[^。！!？?;；，,]{0,20}(?:[？?]|吗|么|呢|怎么样)$");
    private static final Pattern POPUP_QUESTION = Pattern.compile("(?:这个地方|这里|那边|那块地|这块地)?不是有(?:不少|好多|很多|些)?树吗[？?，,]?(?=(?:过去|去|过来|来)(?:砍|伐))");
    private static final Pattern STOP = Pattern.compile("暂停|暂缓|暂时不|暂不|停止|停(?:一停|下|掉|了)?|取消|撤销|禁止|别|不要"
            + "|不许|不准|先不|不再|不想|不去|不用|不必|打住|搁置|放一放|缓一缓|不(?=砍|伐|挖|采|打猎|出猎|建城|开拓)");
    private static final Pattern NO_CHANGE = Pattern.compile("照旧|照常|不变|按原(?:来|计划)|(?:别|不要|不必|不用|不许|不准)"
            + "(?:停|取消|撤|召回|叫回|回来|回城|回家)|(?:别|不要|不必|不用|不许|不准)(?:叫|喊|让|把).{0,18}(?:回来|回城|回家|召回|撤回)");
    private static final Pattern RECALL = Pattern.compile("召回|叫回|喊回|拉回|撤回|撤走|回来|回家|回城|收队|返回");
    private static final Pattern RESTART = Pattern.compile("恢复|继续|解除|重启|重新|放开|又可以|可以.{0,12}(?:开拓|建.{0,5}城)了");
    private static final Pattern REQUEST = Pattern.compile("请|帮|替我|麻烦|给我|给咱|让|叫|派|组织|现在|立刻|赶紧|赶快|马上"
            + "|快点|我要|我想|安排|下令|先|再|顺便|同时|另外|并且|还要|试试|吧|一下|一点|多(?:开|种|挖|砍|打|收)|想(?:个)?办法|(?:就|过去|去|过来|来)(?:挖|采|伐|砍|打|种|开|收|发展)");
    private static final Pattern INDUSTRY = Pattern.compile("工业|启动生产|停产|复产");
    private static final Pattern WOOD = Pattern.compile("伐木|砍伐|(?:砍|锯|清理|清掉).{0,12}(?:树|木头|林子|树林)"
            + "|(?:采|采集|收集|弄|搞|攒).{0,6}(?:木头|木材)|(?:树|林子|树林).{0,6}(?:砍|伐|锯)");
    private static final String CLICKED_PLACE = "(?:我|你)?(?:刚(?:才|刚)?)?(?:点击(?:选中)?|点选|选中|点)(?:过|了)?的"
            + "(?:(?:[这那](?:一)?(?:个|块|片))?(?:地方|位置|地块|地点|点)|[这那](?:一)?格)";
    private static final Pattern CLICKED_PLACE_PATTERN = Pattern.compile(CLICKED_PLACE);
    private static final Pattern POINT_ORE = Pattern.compile(
            "(?:挖|采|开采|采掘)(?:取)?(?:点|些|一点|一些)?(?:" + CLICKED_PLACE
                    + "|这里|那里|这儿|那儿|此处|[这那](?:个(?:地方|位置|点)|块地)|照片里|截图里)"
                    + "(?:上|里|内|下面)?的(?:矿|煤|铁|钻石)(?:矿)?(?:吧|呀|啊)?");
    private static final Pattern ORE = Pattern.compile("采矿|开采|采掘|(?:挖|采|收集)(?:点|些|一[点下批]|一些)?(?:矿(?:石|物)?|煤|铁矿|铁|钻石)"
            + "|(?:矿工|挖矿的人|采矿的人).{0,8}(?:回|停)|^(?:煤|铁|钻石)矿?$");
    private static final Pattern LEGACY_ORE = Pattern.compile("(?:挖|采|开采|收集).{0,8}(?:矿(?:石|物)?|煤|铁矿|铁|钻石)");
    private static final Pattern FIELD = Pattern.compile("开[垦荒]|(?:开|扩|增加|新建|再弄).{0,8}(?:农田|麦田|田地|耕地)|扩田");
    private static final Pattern HARVEST = Pattern.compile("收割|收(?:些|点|一下|一批|一点)?(?:熟麦|麦子|小麦|成熟|庄稼|粮食(?!收支))|割麦|收麦");
    private static final Pattern FARM = Pattern.compile("种[田地]|耕种|务农|播种|补种|种(?:些|点|一[点些]|多点)?(?:粮|麦|作物|庄稼|小麦)"
            + "|(?:照料|打理|照看|种).{0,7}(?:农田|田地|麦田)|粮食增产|增产粮食");
    private static final String HUNT_VERB = "打(?:点儿?|一点|些|一些|一趟|一次|几次|个|一回|几回|一下)?猎|出猎|狩猎|捕猎|猎杀"
            + "|(?:打|抓|捉|猎|捕).{0,7}(?:野猪|野味|兔|鹿|羊)";
    private static final Pattern HUNT_ACTION = Pattern.compile(HUNT_VERB);
    private static final Pattern HUNT = Pattern.compile(HUNT_VERB + "|猎人|猎队|猎手|猎获|猎物|猎到|带回.{0,4}肉");
    private static final Pattern GRAIN = Pattern.compile("粮|饿|饥|吃的|吃饭|口粮|食物|救荒|救急|救济|赈灾");
    private static final Pattern AID = Pattern.compile("救荒|救济|赈灾|救急|解决|先弄|应急|找点|找些|找粮|想.{0,4}办法"
            + "|补点|补粮|筹粮|别让.{0,8}饿|救(?:救|一下|下)?(?:我们|咱们|居民|百姓|城)|赶紧.{0,5}(?:吃的|粮食)");
    private static final Pattern EXPANSION = Pattern.compile("建.{0,7}城|分城|盖.{0,7}城|新城|开拓|扩张|扩城|移民|迁居|往外(?:建|迁|搬)");
    private static final Pattern STATUS = Pattern.compile("工单|进度|进展|近况|现状|怎么样了|有没有动静|在干什么|干得|在忙什么|回报"
            + "|正在|还在|停了没|回来没|带回|入库|(?:挖|砍|收|种|猎|打到).{0,4}(?:了?多少|了没|了[吗么])"
            + "|(?:有|还剩|还有|剩|库存|存).{0,9}(?:粮|吃的|木材|木头|矿石|煤|铁矿|钻石)|存粮|库存|仓库有");
    private static final Pattern REPORT = Pattern.compile("猎获|带回|打到|猎到|(?:回家|回城|回来).{0,3}(?:了|没有|没|[?？吗])"
            + "|这趟|上趟|上次|进展|结果|收获|回没|还没回|回了没|回来没|怎么样|(?:猎人|猎队).{0,3}(?:呢|在哪)");
    private static final Pattern HISTORY = Pattern.compile("上次|上回|昨天|刚才|刚刚|先前|已经|(?:已|刚|早就)(?:派|安排|让)|原本|本来|据说|听说|我说的是"
            + "|没有让|没让|没叫|不是让|不是说|没说|没有说|不能|不会|不该|不应|不需要|不想|是不是|并非");
    private static final Pattern UNAUTHORIZED = Pattern.compile(
            "不[必用想会能要许准该应对]|不(?:是|做|动|碰|派|种|收|救)|没有|尚未|未必|勿|莫(?:要|急)|禁止|放弃|撤销|算了|作废|说错|改口"
                    + "|考虑|试着问|问一下|可否|能否|是不是|对不对|怎么样|(?:能|可)去|要不|要看|选一个"
                    + "|查(?:看|询)|看一下|看看|问问|报告|汇报|回顾|介绍|示范|休息|演示"
                    + "|等|待到|届时|稍后|晚点|一会儿|过(?:一|些)阵|有空|抽空|改日|暂时不要|明早|明晚|下个?回合|下月|下次"
                    + "|然后|接着|随后|之后|先[^，。；]*再|征兵|守城|迁都|科研|研究"
                    + "|(?:建|造|开|挖)(?:设|造|立|发)?(?:新|一座|一个|个)?(?:采矿场|矿场|矿区|矿井)");
    private static final Pattern EXPLICIT_RECALL = Pattern.compile(
            "(?:请|马上|立刻)?(?:把|让)?(?:猎人|猎队)(?:撤回|回来|回家|回城)吧?"
                    + "|(?:请|马上|立刻)?(?:撤回|召回|叫回)(?:猎人|猎队)吧?"
                    + "|(?:请|马上|立刻)?把(?:猎人|猎队)(?:叫|喊|召)回来吧?"
                    + "|(?:打猎|挖矿|采矿|伐木|砍树)的人(?:马上|立刻|先)(?:回来|回城|回家)(?:吧|了)?");

    private CivicIntent() {}

    /** 复核已选动作的授权和互斥条件。仅旧手动入口使用 parse 选择动作。 */
    static boolean supports(Action candidate, String words, boolean explicitStop) {
        String text = compact(words).replaceFirst("[，,。](?:按|根据)(?:实际|真实)?回执(?:告诉我|汇报|回复我)[。!]*$", "")
                .replaceFirst("^" + POINT_PREFIX + "[,、]?", "").replaceFirst("[。!]+$", "");
        boolean wood = has(WOOD, text);
        boolean ore = has(ORE, text) || has(POINT_ORE, text);
        boolean hunt = has(HUNT, text);
        boolean field = has(FIELD, text);
        boolean harvest = has(HARVEST, text);
        boolean farm = has(FARM, text);
        boolean industry = has(INDUSTRY, text);
        boolean expansion = has(EXPANSION, text);
        int kinds = (wood ? 1 : 0) + (ore ? 1 : 0) + (hunt ? 1 : 0) + (field ? 1 : 0)
                + (harvest ? 1 : 0) + (farm ? 1 : 0) + (industry ? 1 : 0) + (expansion ? 1 : 0);
        if (kinds > 1 || has(OTHER, text) || has(DISCUSSION, text.replace("工业计划", "工业"))
                || has(CONDITION, text) || has(NO_CHANGE, text) || RealmDirective.deniesIntent(text)) return false;
        if (explicitStop) return switch (candidate) {
            case STOP_WOOD -> wood;
            case STOP_ORE -> ore;
            case STOP_HUNT -> hunt;
            case STOP_INDUSTRY -> industry;
            case HOLD -> expansion;
            default -> false;
        };
        boolean recall = EXPLICIT_RECALL.matcher(text).matches();
        if (recall) return switch (candidate) {
            case STOP_HUNT -> hunt;
            case STOP_WOOD -> wood;
            case STOP_ORE -> ore;
            default -> false;
        };
        boolean restart = has(RESTART, text);
        boolean undoStop = text.matches("(?:请)?(?:解除|取消)(?:工业)?(?:停产|暂停|禁令|限制)(?:工业|开拓)?");
        if (has(UNAUTHORIZED, text) || has(HISTORY, CLICKED_PLACE_PATTERN.matcher(text).replaceAll(""))
                || has(RECALL, text)) return false;
        if (undoStop) return candidate == Action.RESUME_INDUSTRY && industry || candidate == Action.RESUME && expansion;
        if (has(STOP, text)) return false;
        if (!has(REQUEST, text) && !bareCommand(text) && !POINT_ORE.matcher(text).matches() && !restart) return false;
        return switch (candidate) {
            case WOOD -> wood;
            case ORE -> ore;
            case HUNT -> has(HUNT_ACTION, text);
            case EXPAND_FIELD -> field;
            case HARVEST -> harvest;
            case FARM -> farm;
            case INDUSTRY -> industry && !restart;
            case RESUME_INDUSTRY -> industry && restart;
            case RESUME -> expansion && restart;
            case RELIEF -> kinds == 0 && has(GRAIN, text) && has(AID, text);
            default -> false;
        };
    }

    static List<Part> parse(String words) {
        if (words == null || words.isBlank()) return List.of();
        String text = compact(words);
        if (has(OTHER, text)) return List.of();
        if (!relevant(text)) return List.of();
        if (words.length() > 256) return clarify("能把这条命令说短一些吗？");
        String request = POPUP_QUESTION.matcher(text).replaceAll("");
        if (has(GLOBAL_ASK, request) || RealmDirective.deniesIntent(request)) {
            return List.of(new Part(Action.ADVICE, words.strip()));
        }
        if (has(CONDITION, request)) {
            if (has(DISCUSSION, request) && !has(REQUEST, request)) return List.of(new Part(Action.ADVICE, words.strip()));
            return clarify("请说明现在就办哪件事，以及要遵守什么条件？");
        }
        var parts = new ArrayList<Part>();
        var clauses = CLAUSE.matcher(words);
        int pointPrefix = -1;
        while (clauses.find()) {
            if (pointPrefix < 0 && compact(clauses.group()).matches(POINT_PREFIX)) {
                pointPrefix = clauses.start();
                continue;
            }
            int startOfClause = pointPrefix < 0 ? clauses.start() : pointPrefix;
            pointPrefix = -1;
            String original = words.substring(startOfClause, clauses.end()).strip();
            var conjuncts = CONNECTOR.matcher(original);
            int start = 0;
            while (conjuncts.find()) {
                if (conjuncts.start() > start) {
                    Part ambiguity = append(parts, original.substring(start, conjuncts.start()).strip());
                    if (ambiguity != null) return List.of(ambiguity);
                }
                start = conjuncts.start();
            }
            Part ambiguity = append(parts, original.substring(start).strip());
            if (ambiguity != null) return List.of(ambiguity);
        }
        return parts.isEmpty() ? clarify("请说清要安排哪项工作，或者想查什么？") : List.copyOf(parts);
    }

    private static Part append(List<Part> parts, String original) {
        String text = POPUP_QUESTION.matcher(compact(original)).replaceAll("");
        String command = text.replaceFirst("^" + POINT_PREFIX + "[,，、]?", "");
        if (!relevant(text)) {
            if (!parts.isEmpty() && text.matches("不|不是|不对|说错了|我说错了")) {
                return new Part(Action.CLARIFY, "听到你改口了，请重新说一遍要办的事。");
            }
            if (text.isBlank() || text.matches("[?？]*|(?:等等|等一下|等会儿|改口|算了|等等我改一下)|(?:.*(?:粮|口粮).*省着点吃.*)")) return null;
            if (has(STOP, text) || has(DISCUSSION, text) && text.matches(".*(?:这样|这么做|行吗|好吗|怎么样|合适吗|可不可以|可以吗).*")) {
                return new Part(Action.CLARIFY, "你是想先问问，还是现在下令？要办哪件事？");
            }
            return null;
        }
        Action action = action(command);
        if (action == null) return new Part(Action.CLARIFY, "这里提到几件事。请分别说清每件要开始、停止还是查看？");
        Action opposite = switch (action) {
            case WOOD -> Action.STOP_WOOD;
            case STOP_WOOD -> Action.WOOD;
            case ORE -> Action.STOP_ORE;
            case STOP_ORE -> Action.ORE;
            case HUNT -> Action.STOP_HUNT;
            case STOP_HUNT -> Action.HUNT;
            case INDUSTRY, RESUME_INDUSTRY -> Action.STOP_INDUSTRY;
            case STOP_INDUSTRY -> Action.INDUSTRY;
            case HOLD -> Action.RESUME;
            case RESUME -> Action.HOLD;
            default -> null;
        };
        parts.removeIf(part -> part.action() == opposite
                || action == Action.STOP_INDUSTRY && part.action() == Action.RESUME_INDUSTRY
                || action == Action.RESUME_INDUSTRY && part.action() == Action.INDUSTRY
                || action == Action.INDUSTRY && part.action() == Action.RESUME_INDUSTRY
                || part.action() == action && part.clause().equals(original));
        parts.add(new Part(action, original));
        return null;
    }

    private static Action action(String text) {
        boolean wood = has(WOOD, text);
        boolean ore = has(ORE, text) || has(POINT_ORE, text) || has(LEGACY_ORE, text);
        boolean hunt = has(HUNT, text);
        boolean field = has(FIELD, text);
        boolean harvest = has(HARVEST, text);
        boolean farm = has(FARM, text);
        boolean stop = has(STOP, text) && !text.matches(".*别让.{0,8}饿.*");
        boolean restart = has(RESTART, text);
        boolean industry = has(INDUSTRY, text);
        boolean expansion = has(EXPANSION, text) && (stop || restart || status(text));
        boolean recall = has(RECALL, text);
        boolean food = has(GRAIN, text);
        boolean aid = food && has(AID, text);
        // 只有清楚的祈使句才可把口语客套的「好吗」当作下令。
        String withoutCourtesy = text.replaceFirst("(?:好吗|行吗|好嘛)[?？]?$", "");
        boolean courtesy = !withoutCourtesy.equals(text) && has(REQUEST, withoutCourtesy)
                && !stop && !recall && !has(DISCUSSION, withoutCourtesy);
        boolean question = !courtesy && (has(DISCUSSION, text.replace("工业计划", "工业")) || text.endsWith("好吗"));
        boolean report = hunt && has(REPORT, text);
        if (question || has(HISTORY, text)) {
            if (report) return Action.HUNT_REPORT;
            return status(text) ? Action.STATUS : Action.ADVICE;
        }
        if (has(NO_CHANGE, text)) return Action.STATUS;
        if (report && (!recall || text.matches(".*(?:回来了|回来没有|回城了|回家了|什么时候).*")) && !has(REQUEST, text))
            return Action.HUNT_REPORT;
        if (status(text) && !has(REQUEST, text) && !stop && !recall) return Action.STATUS;
        int kinds = (wood ? 1 : 0) + (ore ? 1 : 0) + (hunt ? 1 : 0) + (field ? 1 : 0)
                + (harvest ? 1 : 0) + (farm ? 1 : 0) + (expansion ? 1 : 0);
        if (kinds > 1 || industry && kinds != 0 && (stop || restart)) return null;
        if (expansion) {
            if (text.matches(".*(?:解除|取消).{0,8}(?:暂停|禁令|限制).*")) return Action.RESUME;
            return stop ? Action.HOLD : restart ? Action.RESUME : Action.STATUS;
        }
        if (hunt && (stop || recall)) return Action.STOP_HUNT;
        if (wood && (stop || recall)) return Action.STOP_WOOD;
        if (ore && (stop || recall)) return Action.STOP_ORE;
        if (industry && (stop || restart || text.contains("复产"))) {
            if (text.matches(".*(?:解除|取消).{0,8}(?:停产|暂停|禁令).*")) return Action.RESUME_INDUSTRY;
            return stop ? Action.STOP_INDUSTRY : Action.RESUME_INDUSTRY;
        }
        if (stop || recall) return null;
        if (!has(REQUEST, text) && !bareCommand(text)) return aid || status(text) ? Action.STATUS : Action.ADVICE;
        if (wood) return Action.WOOD;
        if (ore) return Action.ORE;
        if (hunt) return Action.HUNT;
        if (field) return Action.EXPAND_FIELD;
        if (harvest) return Action.HARVEST;
        if (farm) return Action.FARM;
        if (industry) return Action.INDUSTRY;
        return aid ? Action.RELIEF : Action.STATUS;
    }

    private static boolean bareCommand(String text) {
        String verb = "砍(?:点|些)?树|伐木|砍伐|采木|挖矿|采矿|开采|采掘|(?:挖|采)(?:煤|铁|钻石)(?:矿)?|开垦|开荒|扩田"
                + "|收割|收麦|割麦|种田|种地|种(?:点|些)?(?:粮食|小麦|庄稼)|播种|补种|耕种|务农|打(?:点|些)?猎|狩猎|出猎|救荒|救急|救济|赈灾|发展工业|启动工业|启动生产";
        String place = "这里|这儿|城边|城周围|城附近|附近|周围|这边|那边|[这那](?:块|片)地|[这那]个(?:地方|点|位置)"
                + "|" + CLICKED_PLACE + "|照片里|图中|" + COORD;
        return text.matches("(?:那(?:就)?|就|去|来|在|到|过去)*(?:(?:" + place + ")(?:去)?[:：]?)?(?:"
                + verb + ")(?:吧|呀|啊|了)?")
                || text.matches("(?:就)?只(?:挖|采)(?:煤|铁|钻石)(?:矿)?(?:吧|呀|啊)?");
    }

    private static boolean relevant(String text) {
        return has(WOOD, text) || has(ORE, text) || has(POINT_ORE, text) || has(LEGACY_ORE, text)
                || has(HUNT, text) || has(FARM, text) || has(FIELD, text)
                || has(HARVEST, text) || has(INDUSTRY, text) || has(GRAIN, text) && (has(AID, text) || status(text) || has(DISCUSSION, text))
                || has(EXPANSION, text) && (has(STOP, text) || has(RESTART, text) || status(text))
                || status(text) && text.matches(".*(?:工单|农务|农田|伐木|采矿|木材|木头|矿石|煤矿|铁矿|钻石|在忙什么).*");
    }

    private static boolean status(String text) { return has(STATUS, text) || text.matches(".*(?:(?:开拓|建城|扩张).*停了|(?:还|已)[经]?(?:暂停|停止).{0,8}(?:开拓|建城|扩张)).*"); }
    private static boolean has(Pattern pattern, String text) { return pattern.matcher(text).find(); }
    private static String compact(String text) { return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\s　]", ""); }
    private static List<Part> clarify(String question) { return List.of(new Part(Action.CLARIFY, question)); }
}
