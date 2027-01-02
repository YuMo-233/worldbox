package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.yumo233.worldbox.client.ui.CouncilMap;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/** 本地军师只读局势和预演，动作参数留给对局绑定和服务端校验。 */
public final class CounselOrders {
    public static final String MISSION_PAUSE = "MISSION_PAUSE";
    public static final String MISSION_RESUME = "MISSION_RESUME";
    public static final String MISSION_CANCEL = "MISSION_CANCEL";
    public static final String MISSION_ADJUST = "MISSION_ADJUST";
    public static final String MISSION_DISPATCH = "MISSION_DISPATCH";

    private static final String REQUEST = "(?:(?:请|帮我|替我|麻烦你|军师)[，,]?)*";
    private static final String FOUND = "(?:建(?:一座|座|一个|个)?(?:新|分)?城|开拓(?:一座|座)?(?:新城)?|派(?:出)?开拓队)";
    private static final String EAST = "(?:往东(?:边|面)?|向东(?:边|面)?|东边|东面|东侧|东方)";
    private static final String WOOD = "(?:附近的?)?(?:林地|森林|树林)(?:边|附近)?";
    private static final String HERE = "(?:这里|这儿|此处|此地|这块地|这片地|这个点|选中点|标记点|我点的(?:地方|点|位置)|标记的(?:地方|点|位置))";
    private static final Pattern EAST_PLACE = Pattern.compile(EAST);
    private static final Pattern HERE_PLACE = Pattern.compile(HERE);
    private static final Pattern ENOUGH_PEOPLE = Pattern.compile(REQUEST + "(?:人口够了|等人够了|等人口够了|够人|人够了)(?:就|再)(?:走|出发|派队|开拓|建城)(?:吗|行吗|可以吗)?");
    private static final Pattern GROW_FIRST = Pattern.compile(REQUEST
            + "(?:(?:能不能|可不可以|能否)(?:那(?:就)?)?|那(?:就)?|先)(?:先|优先)?(?:发展(?:一下)?人口|把人口发展起来)(?:呢|吧|吗)?(?:[，,]?(?:再)?多(?:弄|盖|建)(?:一点|点|几座)?房子(?:什么(?:的)?)?)?");
    private static final Pattern CONFIRM = Pattern.compile("(?:好[，,]?)?(?:那就这么做|那就这样做|就这么做|那就照办|按这个方案办)");
    private static final Pattern OPENING = Pattern.compile(REQUEST
            + "(?:(?:开局|刚开局|开场)[，,]?(?:问计|怎么开局|怎么开|怎么办|怎么发展|该怎么发展|怎么打|该怎么走|怎么走|有什么建议|怎么安排|先做什么|先干什么|先做啥|先干啥|给个建议|给个方案)|怎么开局|开局建议|军师问计|现在(?:该)?干什么(?:好)?(?:啊|呢|呀)?|现在(?:该)?做什么(?:好)?(?:啊|呢|呀)?)");
    private static final Pattern STATUS = Pattern.compile(REQUEST
            + "(?:近况|报(?:一下)?近况|汇报(?:一下)?近况|最近怎么样|近况如何|现在怎么样|现在什么情况|现在局势如何|现在局势怎么样|看看近况|说说(?:近况|现在的局势)|最近发生了什么|刚才(?:是什么情况|怎么了|怎么样了|发生了什么))");
    private static final Pattern STRATEGY = Pattern.compile(REQUEST
            + "(?:战略方向|怎么看战略方向|给(?:我)?(?:一个|个)?战略方向|接下来(?:怎么走|该往哪发展|往哪发展|怎么发展|该怎么发展)|下一步(?:怎么走|该怎么走|往哪发展|怎么发展)|战略上怎么走|有什么战略建议)");
    private static final Pattern CONFLICT = Pattern.compile(REQUEST
            + "(?:冲突(?:情况|怎么样|如何|怎么办)?|边境(?:冲突|军情)(?:如何|怎么样|怎么办)?|战况(?:如何|怎么样)?|有(?:没有)?什么冲突|有(?:没有)?(?:冲突|战事)(?:吗)?|哪里有冲突|如何应对冲突|现在有战事吗)");
    private static final Pattern MINERAL_OCCUPATION = Pattern.compile(REQUEST
            + "(?:能不能|可不可以|可以|是否可以|要不要)(?:派(?:出)?军队|派兵|出兵)(?:去)?(?:占领|占住|驻守)(?:旁边|附近|这里|那边|这个|这处|这块)?(?:矿物点|矿点|矿区|矿地|矿场)(?:吗|呢)?");
    private static final Pattern MINERAL = Pattern.compile(REQUEST
            + "(?:矿点边界|(?:这个|这处|这片|这块)?(?:矿点|矿区|矿地)(?:在谁的地盘|属于谁|归谁|在谁家|在边界哪边|在不在边界|在不在领地里|是不是我们的)?|(?:这里|这块地)(?:的)?(?:矿点|矿区)(?:归谁|属于谁|在谁的地盘)|看看(?:这个|这处)?矿点(?:边界)?|矿点是不是在边界上)");
    private static final Pattern MISSION_LIST = Pattern.compile(REQUEST
            + "(?:委托|(?:查看|看看|汇报)(?:一下)?(?:我的|当前|持续)?委托|(?:当前|我的|持续)?委托(?:近况|进展|状态|怎么样|有哪些)|还有哪些委托)");
    private static final Pattern REVIEW = Pattern.compile(REQUEST
            + "(?:先(?:发展人口|把人口发展起来)[，,]?(?:等|到|等到)?|等(?:到)?|(?=人口))(?:人口)?(?:到|达到|满|够)?(?<count>[0-9０-９]+)(?:个人|人)?(?:时|以后|后|了)?[，,]?(?:再)?"
            + "(?<follow>看看能不能开拓|再看看|复查|复核|提醒我(?:看(?:看)?开拓|(?:再)?(?:决定|考虑)(?:是否)?开拓)?|再议(?:开拓)?|(?:向东|往东)?" + FOUND + ")");
    private static final Pattern AUTO_AFTER_POP = Pattern.compile(REQUEST
            + "(?:先发展人口[，,]?)?(?:等(?:到)?|让)?人口(?:到|达到|满)(?<count>[0-9０-９]+)(?:个人|人)?(?:时|以后|后|了)?[，,]?(?:就|再)?(?:自动|不用再问我(?:就)?|不必再问(?:我)?(?:就)?)"
            + "(?<east>" + EAST + ")?" + FOUND);
    private static final Pattern AUTO = Pattern.compile(REQUEST
            + "(?:(?:我(?:授权|同意)(?:你)?|(?:建立|设立|新增)(?:一个|个)?(?:自动|持续)开拓委托)[，,]?)?(?:持续|自动|长期|条件满足(?:时|后)?(?:就)?自动|符合条件(?:后)?(?:就)?自动)"
            + "(?<east>" + EAST + ")?" + FOUND + "(?:[，,]?(?:不用|不必)再问(?:我)?)?");
    private static final Pattern FLOOR = Pattern.compile(REQUEST
            + "(?:让)?(?<target>.{0,128}?)(?:今后|始终|长期|一直|每次|至少|必须|保持|保留|留守|守军|驻军|留下){1,6}(?:不少于|不得少于|不低于|至少|底线(?:设(?:为|成))?|下限(?:设(?:为|成))?)?(?<count>[0-9０-９]+)(?:名|个)?(?:守军|驻军|兵|士兵|人)?");
    private static final String MISSION_REF = "(?:委托(?:[＃#]?(?<id>[0-9０-９]+))?|(?<idBefore>[0-9０-９]+)号委托)";
    private static final Pattern MISSION_CHANGE = Pattern.compile(REQUEST
            + "(?<verb>暂停|恢复|继续|取消|终止|调整|修改|派出|执行)" + MISSION_REF
            + "(?:[，,]?(?:阈值|门槛|人口|守军下限)?(?:到|为|成|设为|改到|改为)(?<count>[0-9０-９]+)(?:名|人|兵)?)?");
    private static final Pattern MISSION_ADJUST_COLLOQUIAL = Pattern.compile(REQUEST
            + "(?:把|将)" + MISSION_REF + "(?:的)?(?:阈值|门槛|人口|守军下限)(?:调到|调整到|改成|改为|设成|设为)(?<count>[0-9０-９]+)(?:名|人|兵)?");
    private static final Pattern FOUND_DIRECTION = Pattern.compile(REQUEST + "(?:(?:先|现在|就))?(?:去|在)?(?<place>"
            + EAST + "|" + WOOD + "|" + HERE + ")(?:去|找(?:个|块|一处)?(?:地方|地块|城址))?" + FOUND + "(?:[，,]?(?:请)?" + FOUND + ")?");
    private static final Pattern FOUND_REVERSE = Pattern.compile(REQUEST + "(?:先|现在|就)?" + FOUND
            + "(?:到|去|往|在)?(?<place>" + EAST + "|" + WOOD + "|" + HERE + ")");
    private static final Pattern FOUND_COORD = Pattern.compile(REQUEST
            + "(?:先|现在|就)?(?:去|在)?[（(]?(?<x>-?[0-9０-９]+)[，,、](?<z>-?[0-9０-９]+)[)）]?" + FOUND);
    private static final Pattern SURVEY_PLACE = Pattern.compile(REQUEST + "(?:先)?勘察(?:一下)?(?<place>"
            + EAST + "|" + WOOD + "|" + HERE + ")(?:的城址|城址)?");
    private static final Pattern FOUND_ASK = Pattern.compile(REQUEST + "(?:看看|找(?:一个|个)|勘察)?(?:去|在)?(?<place>"
            + EAST + "|" + WOOD + "|" + HERE + ")(?:去)?(?:(?:有没有|有无|哪里适合|适合)?" + FOUND
            + "(?:的(?:地方|城址|点))?(?:合适吗|怎么样|好吗|可行吗|行吗|吗)?|有没有(?:适合开拓的)?城址)");

    private enum ColonyIntent { SURVEY, PROPOSE, DISPATCH }

    private CounselOrders() {}

    public record Draft(String title, String detail, String kind, List<String> args, boolean direct) {
        public Draft { args = List.copyOf(args); }
    }

    public record Result(String message, Draft draft, boolean confirmPrevious, boolean awaitingSurvey, FollowUp followUp) {
        public Result(String message, Draft draft, boolean confirmPrevious) {
            this(message, draft, confirmPrevious, false, null);
        }

        public Result(String message, Draft draft, boolean confirmPrevious, boolean awaitingSurvey) {
            this(message, draft, confirmPrevious, awaitingSurvey, null);
        }
    }

    /** 上一次开拓话题中已知的母城、方向或落点。由调用方按对局和王国保管。 */
    public record FollowUp(int cityId, int x, int z, int populationThreshold) {}

    public record Advice(String key, String message) {}

    public record Context(SimSnapshot snapshot, int self, int round, int selectedCity, CouncilSite markedSite,
                          List<Mission> missions, List<RealmAlert.Alert> alerts, Survey survey, FollowUp followUp) {
        public Context(SimSnapshot snapshot, int self, int round, int selectedCity, CouncilSite markedSite,
                       List<Mission> missions, List<RealmAlert.Alert> alerts, Survey survey) {
            this(snapshot, self, round, selectedCity, markedSite, missions, alerts, survey, null);
        }

        public Context withFollowUp(FollowUp previous) {
            return new Context(snapshot, self, round, selectedCity, markedSite, missions, alerts, survey, previous);
        }

        public Context {
            missions = missions.stream().filter(mission -> mission.polityId() == self).toList();
            alerts = List.copyOf(alerts);
        }
    }

    public interface Survey {
        ColonySurvey site(int x, int z);
        ColonySurvey candidates(int city, String preference);
        boolean requestSite(int x, int z);
        boolean requestCandidates(int city, String preference);
        int siteOwner(SimSnapshot snapshot, int x, int z);
    }

    private static final Survey MAP = new Survey() {
        @Override public ColonySurvey site(int x, int z) { return CouncilMap.sitePreview(x, z); }
        @Override public ColonySurvey candidates(int city, String preference) { return CouncilMap.candidates(city, preference); }
        @Override public boolean requestSite(int x, int z) { return CouncilMap.requestSite(x, z, ignored -> CounselDesk.surveyReady()); }
        @Override public boolean requestCandidates(int city, String preference) { return CouncilMap.requestCandidates(city, preference, ignored -> CounselDesk.surveyReady()); }
        @Override public int siteOwner(SimSnapshot snapshot, int x, int z) { return CouncilMap.siteOwner(snapshot, x, z); }
    };

    public static Context context(SimSnapshot snapshot, int self, int round, int selectedCity, List<Mission> missions) {
        return new Context(snapshot, self, round, selectedCity, SimClientState.markedSite(), missions, AdvisorClient.alerts(), MAP);
    }

    static boolean confirms(String words) {
        return words != null && CONFIRM.matcher(words.strip().replaceFirst("[。！!]+$", "")).matches();
    }

    public static Result resolve(String words, Context context) {
        return resolve(words, context, true);
    }

    /** 待预演回答时只取缓存，避免每刻重复发请求。 */
    public static Result resolvePending(String words, Context context) {
        return resolve(words, context, false);
    }

    private static Result resolve(String words, Context context, boolean requestSurvey) {
        if (words == null || words.isBlank()) return null;
        String text = words.replaceAll("[\\s　]", "");
        boolean question = text.endsWith("?") || text.endsWith("？");
        text = text.replaceFirst("[。！!？?]+$", "");
        if (!question && CONFIRM.matcher(text).matches()) return new Result("", null, true);
        if (OPENING.matcher(text).matches()) return opening(context, requestSurvey);
        if (STATUS.matcher(text).matches()) return status(context);
        if (text.matches("(?:军师[，,]?)?(?:首都|这座城|这城)?(?:缺粮|断粮|粮食不够|快没粮了?|粮仓见底)(?:了)?(?:怎么办|咋办|怎么解决|有什么办法)")) {
            CityInfo town = text.contains("首都") && context.snapshot() != null && context.snapshot().polity(context.self()) != null
                    ? context.snapshot().city(context.snapshot().polity(context.self()).capitalCityId()) : home(context);
            if (town == null || town.polityId() != context.self()) return reply(unavailable(context));
            return running(context) && shortOnFood(town) ? stabilize(town)
                    : reply(cityFacts(town) + "。目前没有跌破开拓储粮线。可以查最近七天粮食收支，确认是否持续消耗库存。");
        }
        if (STRATEGY.matcher(text).matches()) return strategy(context);
        if (CONFLICT.matcher(text).matches()) return reply(conflict(context));
        if (MINERAL.matcher(text).matches()) return mineral(context, false);
        if (MINERAL_OCCUPATION.matcher(text).matches()) return mineral(context, true);
        if (GROW_FIRST.matcher(text).matches()) {
            Result growth = growFirst(context, text.equals("先发展人口"));
            if (growth != null) return growth;
        }
        if (MISSION_LIST.matcher(text).matches()) return reply(missionList(context));
        try {
            var shortSurvey = SURVEY_PLACE.matcher(text);
            if (shortSurvey.matches()) return colonyAt(context, shortSurvey.group("place"), null, ColonyIntent.SURVEY, requestSurvey);
            var surveyAsk = FOUND_ASK.matcher(text);
            if (surveyAsk.matches() && (question || RealmDirective.isConsultation(words)
                    || text.contains("找") || text.contains("勘察") || text.contains("有无"))) {
                return colonyAt(context, surveyAsk.group("place"), null, ColonyIntent.SURVEY, requestSurvey);
            }
            if (ENOUGH_PEOPLE.matcher(text).matches()) return followUp(context, !question && !text.endsWith("吗"));
            if (question) return null;
            var change = MISSION_CHANGE.matcher(text);
            if (change.matches()) return change(context, change, change.group("verb"));
            change = MISSION_ADJUST_COLLOQUIAL.matcher(text);
            if (change.matches()) return change(context, change, "调整");
            var review = REVIEW.matcher(text);
            if (review.matches()) return schedule(context, Mission.Type.POPULATION_REVIEW,
                    positive(review.group("count")), EAST_PLACE.matcher(review.group("follow")).find());
            var auto = AUTO_AFTER_POP.matcher(text);
            if (auto.matches()) return schedule(context, Mission.Type.AUTO_EXPANSION,
                    positive(auto.group("count")), auto.group("east") != null);
            auto = AUTO.matcher(text);
            if (auto.matches()) return schedule(context, Mission.Type.AUTO_EXPANSION,
                    SimRules.EXPAND_MIN_POPULATION, auto.group("east") != null);
            var floor = FLOOR.matcher(text);
            if (floor.matches() && (text.contains("守军") || text.contains("驻军") || text.contains("留守"))) {
                return garrisonFloor(context, floor.group("target").replaceFirst("的$", ""), number(floor.group("count")));
            }
            var directed = FOUND_DIRECTION.matcher(text);
            if (directed.matches()) return colonyAt(context, directed.group("place"), null, ColonyIntent.DISPATCH, requestSurvey);
            directed = FOUND_REVERSE.matcher(text);
            if (directed.matches()) return colonyAt(context, directed.group("place"), null, ColonyIntent.DISPATCH, requestSurvey);
            var coordinate = FOUND_COORD.matcher(text);
            if (coordinate.matches()) {
                var point = new ColonySurvey.Point(number(coordinate.group("x")), number(coordinate.group("z")));
                return colonyAt(context, null, point, ColonyIntent.DISPATCH, requestSurvey);
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return reply(ex.getMessage());
        }
    }

    private static Result stabilize(CityInfo city) {
        String facts = cityFacts(city) + "。存粮低于开拓所需储备。";
        if (CityPolicy.fromIdOrDefault(city.policy()) == CityPolicy.DEFEND)
            return reply(facts + "已经在守城。问我“最近七天粮食收支”，先查本地产量能否养活现有人口。");
        double base = city.population() * SimRules.FOOD_CONSUMPTION_PER_CAPITA;
        int current = (int) Math.floor(base * SimRules.foodConsumptionMultiplier(CityPolicy.fromIdOrDefault(city.policy())));
        int defend = (int) Math.floor(base * SimRules.foodConsumptionMultiplier(CityPolicy.DEFEND));
        if (current <= defend) return reply(facts + "按现有人口，改守城也省不下整份口粮。先查最近七天粮食收支。");
        String reason = facts + "建议暂改守城。按现有人口，日耗从 " + current + " 降到 " + defend
                + "，每天可省 " + (current - defend) + " 粮。代价是暂停从本城开拓，恢复后要另行改策。"
                + "若土地产粮仍不够，单靠守城也无法解决缺口。";
        return proposed(reason, new Draft(cityName(city) + "守城节粮", reason, AiActionService.KIND_SET_CITY_POLICY,
                List.of(CityPolicy.DEFEND.id(), Integer.toString(city.id())), false));
    }

    private static Result opening(Context ctx, boolean requestSurvey) {
        var home = home(ctx);
        if (home == null) return reply(unavailable(ctx));
        if (!running(ctx)) return reply(cityFacts(home) + "。开局后，我可以根据当时局势拟一项先做的事。");
        if (!ctx.alerts().isEmpty() || underWar(ctx)) {
            var threatened = ctx.alerts().stream().filter(a -> a.kind() == RealmAlert.Kind.INCOMING)
                    .map(a -> ctx.snapshot().city(a.cityId())).filter(c -> c != null && c.polityId() == ctx.self())
                    .findFirst().orElse(home);
            String title = "让" + cityName(threatened) + "守城";
            String detail = conflict(ctx) + " 建议优先守城，减少抽调。";
            return proposed(detail, new Draft(title, detail, AiActionService.KIND_SET_CITY_POLICY,
                    List.of(CityPolicy.DEFEND.id(), Integer.toString(threatened.id())), false));
        }
        if (shortOnFood(home)) return stabilize(home);
        if (home.population() < SimRules.EXPAND_MIN_POPULATION) {
            String detail = cityFacts(home) + "。建议先稳住粮仓、发展人口，留住守军，等粮食和人口恢复再勘察。";
            return proposed(detail, development(ctx, home, DevelopmentFocus.POPULATION, detail, false));
        }
        if (ctx.missions().stream().anyMatch(m -> m.cityId() == home.id() && expansionInProgress(m))) {
            return reply(cityFacts(home) + "。已有关联的开拓委托，建议先等当前进展。" + missionList(ctx));
        }
        return colonyAt(ctx, null, null, ColonyIntent.PROPOSE, requestSurvey);
    }

    private static Draft development(Context ctx, CityInfo city, DevelopmentFocus focus, String detail, boolean direct) {
        return new Draft(cityName(city) + "优先发展" + focus.displayName(), detail, AiActionService.KIND_DEVELOP_REALM,
                List.of(Integer.toString(ctx.round()), Integer.toString(ctx.self()), focus.name(), Integer.toString(city.id())), direct);
    }

    private static Result growFirst(Context ctx, boolean plainDirective) {
        if (running(ctx) && ctx.followUp() != null) {
            FollowUp previous = ctx.followUp();
            CityInfo source = ctx.snapshot().city(previous.cityId());
            if (source != null && source.polityId() == ctx.self() && source.population() < previous.populationThreshold()) {
                String destination = destination(ctx, previous);
                String detail = cityFacts(source) + "。先发展人口，达到 " + previous.populationThreshold()
                        + " 人时重新核验" + destination + "的开拓条件，届时请你决定是否派遣。";
                return proposed(detail, mission("发展人口，达标后复查开拓", detail, Mission.Type.POPULATION_REVIEW,
                        source.id(), previous.x(), previous.z(), previous.populationThreshold(), true));
            }
        }
        if (plainDirective) return null;
        CityInfo city = home(ctx);
        if (city == null) return reply(unavailable(ctx));
        if (!running(ctx)) return reply("请先开始对局。");
        String detail = cityFacts(city) + "。人口优先会在有余粮且未到承载上限时添补新居民口粮。";
        return proposed(detail, development(ctx, city, DevelopmentFocus.POPULATION, detail, true));
    }

    private static Result followUp(Context ctx, boolean direct) {
        requireHome(ctx);
        FollowUp previous = ctx.followUp();
        if (previous == null) return reply("请先说向哪个方向开拓，或在地图标记要去的地块。");
        CityInfo city = ctx.snapshot().city(previous.cityId());
        if (city == null || city.polityId() != ctx.self()) return reply("母城归属有变，请重新指定开拓目标。");
        String destination = destination(ctx, previous);
        String detail = cityFacts(city) + "。委托生效后，等人口达到 " + previous.populationThreshold()
                + " 且开拓条件满足，系统自动派队" + destination + "。";
        return proposed(detail, mission("人口足够时派开拓队" + destination, detail, Mission.Type.AUTO_EXPANSION,
                city.id(), previous.x(), previous.z(), previous.populationThreshold(), direct));
    }

    private static String destination(Context ctx, FollowUp followUp) {
        if (followUp.x() == ctx.snapshot().size()) return "向东";
        if (followUp.x() < 0) return "就近";
        return "前往 " + coords(followUp.x(), followUp.z());
    }

    private static boolean expansionInProgress(Mission mission) {
        return mission.type() != Mission.Type.GARRISON_FLOOR && switch (mission.state()) {
            case ACTIVE, NEEDS_REVIEW, EN_ROUTE, REDIRECTED -> true;
            default -> false;
        };
    }

    private static Result schedule(Context ctx, Mission.Type type, int threshold, boolean east) {
        CityInfo city = requireHome(ctx);
        String direction = east ? "向东" : "";
        boolean auto = type == Mission.Type.AUTO_EXPANSION;
        String title = auto ? "条件满足时自动" + direction + "开拓" : "发展人口，到 " + threshold + " 人时复查" + direction + "开拓";
        String detail = cityFacts(city) + "。人口门槛 " + threshold + "。"
                + (auto ? "符合开拓条件时从该城自动派出一支开拓队，消耗人口、口粮和护卫。"
                : "确认后将该城设为人口优先，到达门槛才回报并请你决定是否派遣。");
        return proposed(detail, mission(title, detail, type, city.id(), east ? ctx.snapshot().size() : -1,
                east ? 0 : -1, threshold));
    }

    private static Result garrisonFloor(Context ctx, String target, int threshold) {
        CityInfo city = requireHome(ctx);
        if (!target.isEmpty()) {
            var owned = ctx.snapshot().cities().stream().filter(c -> c.polityId() == ctx.self())
                    .filter(c -> target.equals(c.name()) || target.equals("城#" + c.id()) || target.equals("城" + c.id())).toList();
            if (target.equals("首都") || target.equals("都城")) {
                city = ctx.snapshot().city(ctx.snapshot().polity(ctx.self()).capitalCityId());
            } else if (target.equals("这里") || target.equals("这座城") || target.equals("选中的城")) {
                city = ctx.snapshot().city(ctx.selectedCity());
            } else {
                city = owned.size() == 1 ? owned.getFirst() : null;
            }
            if (city == null || city.polityId() != ctx.self()) throw new IllegalArgumentException("请指定一座可核对的本国城市。");
        }
        String title = cityName(city) + "守军底线 " + threshold;
        String detail = "当前驻军 " + city.troops() + "，确认后，该城的开拓委托出发前须给城中保留至少 " + threshold + " 兵。";
        return proposed(detail, mission(title, detail, Mission.Type.GARRISON_FLOOR, city.id(), -1, -1, threshold));
    }

    private static Result change(Context ctx, Matcher match, String verb) {
        requireHome(ctx);
        String id = match.group("id") == null ? match.group("idBefore") : match.group("id");
        int missionId = id == null ? 0 : positive(id);
        List<Mission> matching = missionId == 0 ? ctx.missions().stream().filter(CounselOrders::ongoing).toList()
                : ctx.missions().stream().filter(m -> m.id() == missionId).toList();
        if (matching.isEmpty()) return reply("当前局没有匹配的本国委托。");
        if (matching.size() != 1) return reply("请指定委托编号。" + missionList(ctx));
        Mission mission = matching.getFirst();
        String value = match.group("count");
        String kind = switch (verb) {
            case "暂停" -> MISSION_PAUSE;
            case "恢复", "继续" -> MISSION_RESUME;
            case "取消", "终止" -> MISSION_CANCEL;
            case "调整", "修改" -> MISSION_ADJUST;
            default -> MISSION_DISPATCH;
        };
        if (!ongoing(mission)) return reply("委托 #" + mission.id() + " 已结束。");
        if (MISSION_DISPATCH.equals(kind) && (mission.type() != Mission.Type.POPULATION_REVIEW
                || mission.state() != Mission.State.NEEDS_REVIEW)) return reply("该委托目前没有待确认的派遣。");
        if (MISSION_ADJUST.equals(kind)) {
            if (value == null) return reply("请说出新的阈值，例如把委托 #" + mission.id() + " 的门槛改为 200。");
            if (mission.type() == Mission.Type.EXPANSION) return reply("这条单次开拓委托没有人口或守军阈值。");
            int threshold = mission.type() == Mission.Type.GARRISON_FLOOR ? number(value) : positive(value);
            return proposed(mission.report(), new Draft("调整委托 #" + mission.id() + " 的门槛为 " + threshold,
                    mission.report(), kind, List.of(Integer.toString(mission.id()), Integer.toString(threshold)), false));
        }
        if (value != null) return reply("请把委托操作和门槛调整分开说。");
        String detail = MISSION_DISPATCH.equals(kind) ? "确认后重新核对城址、人口、口粮和护卫。" : mission.report();
        return proposed(detail, new Draft(verb + "委托 #" + mission.id(), detail, kind,
                List.of(Integer.toString(mission.id())), false));
    }

    private static Result colonyAt(Context ctx, String place, ColonySurvey.Point explicit, ColonyIntent intent, boolean request) {
        CityInfo home = requireHome(ctx);
        var selected = ctx.markedSite();
        boolean pointing = place != null && HERE_PLACE.matcher(place).matches();
        ColonySurvey.Point point = explicit;
        if (pointing) {
            if (selected == null) return reply("请在地图上点选一块陆地。");
            if (selected.water()) return reply("点选处是水域，请选一块陆地。");
            point = new ColonySurvey.Point(selected.x(), selected.z());
        }
        if (point == null && place != null && EAST_PLACE.matcher(place).matches()
                && home.population() < SimRules.EXPAND_MIN_POPULATION) {
            int minimum = SimRules.EXPAND_MIN_POPULATION;
            return new Result(cityName(home) + "人口至少需要 " + minimum + "，当前 " + home.population()
                    + "，还差 " + (minimum - home.population()) + " 人。未派队。"
                    + (shortOnFood(home) ? "存粮也不足，人口优先要有余粮才能生效。" : ""),
                    null, false, false, new FollowUp(home.id(), ctx.snapshot().size(), 0, minimum));
        }
        ColonySurvey survey;
        boolean sent;
        if (point != null) {
            if (!onBoard(ctx.snapshot(), point.x(), point.z())) return reply("请在棋盘内选址。");
            survey = ctx.survey().site(point.x(), point.z());
            sent = survey != null || !request || ctx.survey().requestSite(point.x(), point.z());
        } else {
            String preference = place == null ? "ANY" : EAST_PLACE.matcher(place).matches() ? "EAST" : "WOODLAND";
            survey = ctx.survey().candidates(home.id(), preference);
            sent = survey != null || !request || ctx.survey().requestCandidates(home.id(), preference);
        }
        if (survey == null) return sent ? new Result("正在勘察城址和陆路。", null, false, true)
                : reply("暂时无法请求城址勘察，请稍后重试。");
        if (survey.candidates().isEmpty()) {
            String reason = survey.reason().isBlank() ? "当前勘察没有找到可达的城址。" : survey.reason();
            boolean hasTarget = point != null || place != null && EAST_PLACE.matcher(place).matches();
            if (home.population() < SimRules.EXPAND_MIN_POPULATION && hasTarget) {
                int x = point == null ? ctx.snapshot().size() : point.x();
                int z = point == null ? 0 : point.z();
                FollowUp previous = new FollowUp(home.id(), x, z, SimRules.EXPAND_MIN_POPULATION);
                return new Result(reason + " 母城需至少 " + previous.populationThreshold()
                        + " 人。可以等人口达标后重新核验。", null, false, false, previous);
            }
            return reply(reason);
        }
        var candidate = survey.candidates().getFirst();
        CityInfo source = ctx.snapshot().city(candidate.cityId());
        if (source == null || source.polityId() != ctx.self()) return reply("母城归属有变，请重新勘察。");
        var landing = candidate.landing();
        String pointText = coords(landing.x(), landing.z());
        String shift = point != null && !point.equals(landing) ? "所选点附近的可建落点为 " : "候选落点 ";
        long days = Math.ceilDiv((long) candidate.steps(), Math.max(1, ctx.snapshot().marchSpeed()));
        String detail = cityName(source) + "出发，" + shift + pointText + "，附近林地占 " + candidate.woodlandPercent()
                + "%。预演" + (candidate.bySea() ? "陆海路线 " : "陆路 ") + candidate.steps()
                + " 格，按当前行军速度约 " + days + " 天。"
                + "需要移民 " + candidate.migrants() + " 人、口粮 " + candidate.food() + "、护卫 " + candidate.escort()
                + " 人，预计母城留下 " + candidate.garrisonLeft() + " 兵。";
        FollowUp previous = new FollowUp(source.id(), landing.x(), landing.z(), SimRules.EXPAND_MIN_POPULATION);
        if (intent == ColonyIntent.SURVEY) return new Result(detail, null, false, false, previous);
        boolean direct = intent == ColonyIntent.DISPATCH;
        detail += direct ? " 派遣时会重新核验。" : " 确认后重新核验，可在地图核对预演路线。";
        Draft draft = mission("派开拓队前往 " + pointText, detail, Mission.Type.EXPANSION,
                source.id(), landing.x(), landing.z(), 0, direct);
        return new Result(detail, draft, false, false, previous);
    }

    private static boolean onBoard(SimSnapshot snapshot, int x, int z) {
        return x >= 0 && z >= 0 && x < snapshot.size() && z < snapshot.size();
    }

    private static Result mineral(Context ctx, boolean occupation) {
        CouncilSite site = ctx.markedSite();
        if (ctx.snapshot() == null || site == null) return reply("请在地图上标记要查的矿点。");
        if (!onBoard(ctx.snapshot(), site.x(), site.z())) return reply("请在当前棋盘重新标记矿点。");
        if (site.water()) return reply("标记点在水域，请标记陆上的矿点。");
        String lead = "标记点 " + coords(site.x(), site.z()) + " 周边岩矿占 " + site.resources().mineralPercent() + "%。";
        int owner = ctx.survey().siteOwner(ctx.snapshot(), site.x(), site.z());
        if (owner < 0) return reply(lead + " 领地图层还没读到归属。");
        if (owner == 0) return reply(lead + " 该点位于当前领地图层的无主区域。"
                + (occupation ? "若只想守住该点，可先核对派兵的陆路和母城守军；长期纳入疆域要看实际城址。"
                : "实际开拓资格须经勘察。"));
        PolityInfo polity = ctx.snapshot().polity(owner);
        if (polity == null) return reply(lead + " 王国读数有变，请重新查看。");
        if (owner == ctx.self()) return reply(lead + " 该点在本国疆域内。"
                + (occupation ? "如要驻守，可以先核对派兵路程和抽调后剩余的守军。" : ""));
        return reply(lead + " 该点位于" + polity.name() + "疆域内，请先核对外交关系。"
                + (occupation ? "可先勘察本方一侧的驻点，避免无意进入他国领地。" : ""));
    }

    private static Result status(Context ctx) {
        return reply(StrategicBrief.recent(ctx));
    }

    private static Result strategy(Context ctx) {
        return reply(StrategicBrief.priority(ctx));
    }

    private static String conflict(Context ctx) {
        if (home(ctx) == null) return unavailable(ctx);
        if (!ctx.alerts().isEmpty()) {
            RealmAlert.Alert alert = ctx.alerts().getFirst();
            return alert.message() + " " + alert.advice();
        }
        if (underWar(ctx)) {
            List<String> names = ctx.snapshot().wars().stream()
                    .filter(w -> w.polityA() == ctx.self() || w.polityB() == ctx.self())
                    .map(w -> ctx.snapshot().polity(w.polityA() == ctx.self() ? w.polityB() : w.polityA()))
                    .filter(p -> p != null).map(PolityInfo::name).toList();
            return names.isEmpty() ? "快照显示本国处于交战中，请先核对城防。"
                    : "本国正与" + String.join("、", names) + "交战。可先核对各城守军和在途部队。";
        }
        var tense = ctx.snapshot().stances().stream()
                .filter(s -> s.stanceEnum() == Stance.TENSION && (s.polityA() == ctx.self() || s.polityB() == ctx.self()))
                .map(s -> ctx.snapshot().polity(s.polityA() == ctx.self() ? s.polityB() : s.polityA()))
                .filter(p -> p != null).map(PolityInfo::name).toList();
        return tense.isEmpty() ? "当前快照没有本国交战或来袭告警。"
                : "本国与" + String.join("、", tense) + "关系紧张。建议暂留守军，并留意边境动向。";
    }

    private static boolean underWar(Context ctx) {
        return ctx.snapshot().wars().stream().anyMatch(w -> w.polityA() == ctx.self() || w.polityB() == ctx.self())
                || ctx.snapshot().stances().stream().anyMatch(s -> s.stanceEnum() == Stance.WAR
                && (s.polityA() == ctx.self() || s.polityB() == ctx.self()));
    }

    public static Advice proactive(Context ctx) {
        if (!running(ctx) || ctx.self() <= 0 || !ctx.alerts().isEmpty()) return null;
        return ctx.snapshot().cities().stream().filter(city -> city.polityId() == ctx.self() && shortOnFood(city))
                .min(Comparator.comparingInt(CityInfo::food).thenComparingInt(CityInfo::id))
                .map(city -> new Advice("low-food:" + city.id(), cityFacts(city)
                        + "。存粮低于分城门槛，建议先留足人口和口粮。"))
                .orElse(null);
    }

    private static boolean shortOnFood(CityInfo city) {
        return city.food() < (long) city.population() * SimRules.EXPAND_MIN_FOOD_DAYS;
    }

    private static String missionList(Context ctx) {
        if (home(ctx) == null) return unavailable(ctx);
        if (ctx.missions().isEmpty()) return "还没有本国委托。";
        List<Mission> recent = ctx.missions().stream().sorted(Comparator.comparingLong(Mission::revision).reversed())
                .limit(3).toList();
        String entries = String.join("；", recent.stream().map(m -> "#" + m.id() + " " + m.report()).toList());
        return "最近更新的委托有 " + entries + (ctx.missions().size() > recent.size() ? "。共 " + ctx.missions().size() + " 条。" : "。");
    }

    private static boolean ongoing(Mission mission) {
        return !mission.state().terminal();
    }

    private static CityInfo requireHome(Context ctx) {
        if (!running(ctx)) throw new IllegalArgumentException("请先开始对局。");
        CityInfo city = home(ctx);
        if (city == null) throw new IllegalArgumentException(unavailable(ctx));
        return city;
    }

    private static CityInfo home(Context ctx) {
        if (ctx.snapshot() == null || ctx.self() <= 0) return null;
        PolityInfo polity = ctx.snapshot().polity(ctx.self());
        if (polity == null) return null;
        CityInfo selected = ctx.snapshot().city(ctx.selectedCity());
        if (selected != null && selected.polityId() == ctx.self()) return selected;
        CityInfo capital = ctx.snapshot().city(polity.capitalCityId());
        if (capital != null && capital.polityId() == ctx.self()) return capital;
        return ctx.snapshot().cities().stream().filter(c -> c.polityId() == ctx.self())
                .min(Comparator.comparingInt(CityInfo::id)).orElse(null);
    }

    private static boolean running(Context ctx) {
        return ctx.snapshot() != null && ctx.snapshot().phase() == SimSnapshot.PHASE_RUNNING;
    }

    private static String unavailable(Context ctx) {
        return ctx.snapshot() == null ? "还没有收到当前对局的局势。" : "请先建立拥有城市的王国。";
    }

    private static String cityFacts(CityInfo city) {
        return cityName(city) + "有 " + city.population() + " 人、粮 " + AdvisorContext.foodAmount(city.food()) + "、驻军 " + city.troops();
    }

    private static String cityName(CityInfo city) { return "「" + city.name() + "」#" + city.id(); }
    private static String coords(int x, int z) { return "(" + x + "," + z + ")"; }

    private static int positive(String input) {
        int value = number(input);
        if (value <= 0) throw new IllegalArgumentException("请填写大于零的数值。");
        return value;
    }

    private static int number(String input) {
        try {
            return Integer.parseInt(input);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("数值超出范围，请核对后重试。");
        }
    }

    private static Draft mission(String title, String detail, Mission.Type type, int city, int x, int z, int threshold) {
        return mission(title, detail, type, city, x, z, threshold, false);
    }

    private static Draft mission(String title, String detail, Mission.Type type, int city, int x, int z, int threshold, boolean direct) {
        return new Draft(title, detail, type.name(), List.of(Integer.toString(city), Integer.toString(x),
                Integer.toString(z), Integer.toString(threshold)), direct);
    }

    private static Result reply(String message) { return new Result(message, null, false); }
    private static Result proposed(String message, Draft draft) { return new Result(message, draft, false); }
}
