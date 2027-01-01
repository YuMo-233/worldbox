package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.regex.Pattern;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.FieldOrders;
import com.yumo233.worldbox.sim.CityPolicy;

/** 用玩家发话时的选点和目标绑定命令，避免模型把别的军号、地名当坐标。 */
final class RealmDirective {
    private static final String WOODLAND_PLACE = "(?:(?:离母城最近|最近|附近|可达|走得到|能走过去|有路能到|和母城通路|方便伐木)的?)*"
            + "(?:林地|森林|树林)(?:旁边?|边上?|附近|里)?"
            + "|(?:能伐木|能砍树|走得到又有木材)的(?:地方|空地)";
    private static final String WOODLAND_FOUND = "建(?:立)?(?:一座|个|座|一个)?(?:新城|分城|城市|城)|立城|开拓新城|定居|派(?:出)?开拓队";
    private static final Pattern TRIAL_WOODLAND = Pattern.compile(
            "(?:(?:请|麻烦你?|帮我|替我|现在|马上|立刻|先))*(?:扩张)?(?:"
            + "(?:就)?(?:沿陆路)?(?:在|去|到|前往|从)?(?:找|挑|选)?(?:一?[处块片])?(?:" + WOODLAND_PLACE + ")"
            + "(?:(?:找|选|挑)(?:一?[处块片])?(?:能安家的)?(?:地方|空地)?|的地方)?(?:" + WOODLAND_FOUND + ")"
            + "|派(?:出)?开拓队(?:去|到|前往)(?:" + WOODLAND_PLACE + ")(?:建城)?)"
            + "(?:[，,]?(?:然后)?(?:方便|便于|好|用于)(?:砍树|伐木|采集木材))?(?:吧|一下)?[。！!]*");
    private static final Pattern COORDS = Pattern.compile(
            "(?<![0-9])(-?[0-9]+)\\s*[,，、]\\s*(-?[0-9]+)(?![0-9])");
    private static final Pattern FOUND = Pattern.compile(
            "建(?:一座|个|座|一个)?(?:新|分)?城|立城|造城|设城|派(?:出)?开拓队|开拓新城|定居|移民|建立(?:新城|城市)|殖民|筑城|(?i:\\bsettle\\b|found a city)");
    private static final Pattern ATTACK = Pattern.compile(
            "攻打|攻击|反攻|夺回|收复|反击|发兵|出征|宣战后|进攻|攻占|攻下|打击|拿下|征讨|攻陷|(?i:\\battack\\b)|打(?!算|探|听|消|开|造)");
    private static final Pattern NO_ACTION = Pattern.compile(
            "(?:别(?!的|处)|不|勿|停止|禁止|放弃|取消).{0,8}(?:建|派|开拓|出征|定居|攻|打|移民|拿下|收复|夺回)|(?i:don’t|don't|do not|should|could|what if|whether|can we|can i)|想知道|打算|能打|不打|不能|不想|不准|不该|先不|如果|假如|建议|是否|适合|怎么样|考虑|值得|可行|评估");
    private static final Pattern DENIED_INTENT = Pattern.compile(
            "(?:不(?:太|怎么)?|并非)(?:希望|愿意|赞成|同意|支持)|没有(?:想要|打算|计划)"
            + "|(?:别|勿|不要|不用|不必|无需|没必要)(?:再|现在)?(?:安排|下令)");
    private static final Pattern UNIT = Pattern.compile(
            "第\\s*[0-9０-９一二三四五六七八九十]+\\s*军|(?:军队?|部队)\\s*[#＃]?\\s*[0-9０-９一二三四五六七八九十]+|(?:这支|选中的?)(?:军|部队)");
    private static final Pattern HERE = Pattern.compile("这里|这儿|这个点|此处|这块|此地|这片|选中|所选|标记|落点|(?i:here|marked site)");
    private static final Pattern THIS_CITY = Pattern.compile("这城|这座|这个城|这处|此城|选中|所选|(?i:this city|selected city)");

    private RealmDirective() {}

    private static final String HAN_DIGITS = "零一二三四五六七八九";
    private static final String TIMING_NUMBER = "[0-9０-９]+|[零〇一二两兩三四五六七八九十百千万萬亿億]+";
    private static final String TROOPS = "(?:驻军(?:人数)?|守军(?:人数)?|兵力|士兵(?:人数)?|士卒|兵员|兵(?:数)?)";
    private static final String TROOP_UNIT = "(?:(?:名|个|人)?(?:士兵|守军|驻军|兵)|名|人)";
    private static final Pattern MOTHER_CITY_TROOPS = Pattern.compile(
            "母城(?:的)?" + TROOPS + "|(?:等(?:待)?(?:到)?|待)\\s*母城(?:有\\s*)?(?:" + TIMING_NUMBER + ")");
    private static final String WAIT = "(?:等(?:待)?(?:到)?\\s*)?";
    private static final Pattern DATE_CONDITION = Pattern.compile(WAIT + "(?:"
            + "(?:(?:不早于|直到|到)\\s*)?第\\s*(?<absolute>" + TIMING_NUMBER + ")\\s*[天日]\\s*(?<exclusive>之后|以后|后)?"
            + "|(?<named>大后天|后天|明天|明日)"
            + "|(?:再过|过了?|等上?|等待)\\s*(?<offset>" + TIMING_NUMBER + ")\\s*[天日](?:后|之后|以后)?"
            + "|(?<elapsed>" + TIMING_NUMBER + ")\\s*[天日]\\s*(?:之后|以后|后|(?=再|才)))");
    private static final Pattern TROOP_CONDITION = Pattern.compile(WAIT + "(?:"
            + "(?:母城|城内|城里|本城|家里)?(?:的)?" + TROOPS
            + "\\s*(?:达(?:到)?|满|够|攒(?:到|够)|凑(?:到|够)|不少于|至少(?:有)?|不低于|(?<strict>超过|多于|大于)|[≥])"
            + "\\s*(?<count>" + TIMING_NUMBER + ")\\s*" + TROOP_UNIT + "?"
            + "|(?:至少(?:要|有)?|不少于|不低于|攒够|凑够|满|达到)\\s*(?<floor>"
            + TIMING_NUMBER + ")\\s*" + TROOP_UNIT + "(?=\\s*(?:(?:以上)?\\s*(?:之后|以后|后|时|再|才|就)))"
            + "|(?:等(?:待)?(?:到)?|待)\\s*(?:母城|城内|城里|本城|家里)?(?:有\\s*)?(?<waitCount>" + TIMING_NUMBER + ")\\s*" + TROOP_UNIT
            + ")\\s*(?:以上)?");
    // 这些措辞提示还有未核实的等待、期限或动作顺序。
    private static final Pattern LATER = Pattern.compile(
            "等到|等待|等[^。！？!?]*(?:再|才|后)|待.+(?:再|才)|兵够|足够|够了|攒够|凑够|之后|以后|日后|天后|明天|明日|后天"
            + "|第\\s*[-+＋－]?(?:" + TIMING_NUMBER + "|几|数)(?:\\s*[至到～~—－.．点-]\\s*(?:" + TIMING_NUMBER + "))?\\s*[日天]|再过|过(?:了)?\\s*(?:"
            + TIMING_NUMBER + "|几|数)\\s*[日天]|再去|然后|先.*再|达到|不少于|不低于|至少|超过"
            + "|(?:兵力|驻军|守军|兵数)\\s*(?:要|有|等于|少于|不超过|未满|不得低于|不能少于|至少|[<>≤=])"
            + "|满\\s*(?:" + TIMING_NUMBER + ")|届时|下个?回合|过些[天日]|晚点|稍后|推迟|延期|未来|今后|下周|下月|最晚|至迟|截至|不晚于|不迟于|(?:等[^。！？!?]{0,20}(?:时|好了|来了))"
            + "|(?i:\\bwhen\\b|\\bafter\\b)");
    private static final Pattern TIMING_TAIL = Pattern.compile(
            "\\s*(?:(?:之后|以后|的时候|时|后)\\s*)?(?:[，,、]\\s*)?(?:(?:并且|且|再|才|就)\\s*)?");
    private static final Pattern UNSUPPORTED_TAIL = Pattern.compile(
            "\\s*(?:之前|以前|前|以内|之内|截止|为止|左右|上下|或者|或是?|否则|之[前内]|[至到～~—－-]\\s*(?:"
            + TIMING_NUMBER + ")|[点.．]\\s*(?:" + TIMING_NUMBER + "))");
    private static final Pattern TIMING_ALTERNATIVE = Pattern.compile("或者|或是?|否则|要么");
    private static final String POLICY_NAME = "征兵|守城|扩张|发展";
    private static final Pattern POLICY = Pattern.compile(POLICY_NAME);
    private static final Pattern POLICY_SOURCE = Pattern.compile(
            "(?:从|由)\\s*(?:" + POLICY_NAME + ")\\s*(?=(?:改|设|调|切换)(?:成|为|到))");
    private static final Pattern DEFEND_AT_HOME = Pattern.compile(
            "(?:那就|好[，,])?(?:先|请|帮我|麻烦你)*(?:(?:让(?:大家|居民|所有人))?留在(?:城里|城内|家里)[，,]?)?把城守(?:住|好)吧?");
    private static final Pattern THIS_POLICY_CITY = Pattern.compile(TrialFocus.CITY + "|选中|所选|(?i:this city|selected city)");
    private static final Pattern ONLY_CITY = Pattern.compile("唯一(?:的)?(?:(?:这|一)?座)?城");
    private static final Pattern CAPITAL_CITY = Pattern.compile("首都|都城");
    private static final Pattern UNSPECIFIED_POLICY_CITY = Pattern.compile(
            "(?:好[，,]|那就)?(?:先|请|麻烦你?|帮我|现在|就|立刻|马上)*(?:(?:把|将)?城策)?"
            + "(?:(?:从|由)(?:" + POLICY_NAME + "))?(?:改|设|调)(?:成|为)(?:" + POLICY_NAME + ")吧?[。！!]*");
    private static final Pattern POLICY_PLURAL = Pattern.compile("全国|全境|各城|每座城|(?:所有|全部)(?:本国)?城|[两二三四五六七八九十多2-9]座城");
    private static final Pattern POLICY_NEGATION = Pattern.compile(
            "(?:别|勿|莫|不要|不必|不用|不准|不许|停止|禁止|取消|先不|暂不|不想)[^。！？!?；;]{0,32}(?:守城|留在(?:城里|城内|家里)|城策|(?:改|设)(?:成|为))"
            + "|不\\s*(?:守城|留在(?:城里|城内|家里)|(?:改|设)(?:成|为))");
    private static final Pattern JUST_TALK = Pattern.compile(
            "哪里|哪座|哪个|何时|如何|多少|好处|风险|局势|汇报|告诉我|分析|推演|万一|被攻|遭到|报告|为何|假设|有没有|想要了解|发生了|应该|咋办|咋整|干什么好|做什么好|要不要|怎么办|请教|暂缓|无需|别再");

    private static final Pattern DEVELOP = Pattern.compile(
            "(?:请|帮我)?(?:把|将)?(?:这片地|这片区域|这里|此地|这块地)(?:发展起来|开发起来)|(?:请|帮我)?(?:发展|开发)(?:这里|这片地|这块地)");
    private static final Pattern FOUND_THEN = Pattern.compile(
            "(?:请|帮我)?(?:先)?(?:在)?(?:这里|此地|这片地|这块地)(?:建(?:一座|个)?(?:新|分)?城|派开拓队)"
                    + "(?:[，,])?(?:然后|再|之后|后|并)(?:将|把|让)?(?:新城)?(?:设为|设成|改成|改为)?(守城|征兵|扩张|发展)");

    /** 识别有单一明确目标的口令。询问、调兵和复杂条件留给参谋。 */
    static PlanConfirm.Orders local(SimSnapshot snapshot, int self, String words, CouncilSite site, int selected) {
        if (snapshot == null || isConsultation(words) || UNIT.matcher(words).find()
                || RealmDevelopment.isDevelopmentRequest(words)) return null;
        String request = words.replaceAll("[\\s。!！]", "");
        var sequence = FOUND_THEN.matcher(request);
        boolean foundThen = sequence.matches();
        if (foundThen || DEVELOP.matcher(request).matches()) {
            String policy = foundThen ? sequence.group(1) : "扩张";
            if (snapshot.phase() != SimSnapshot.PHASE_RUNNING || self <= 0 || snapshot.polity(self) == null) {
                throw new IllegalArgumentException("请先在本局建立自己的王国");
            }
            if (site == null || site.water() || site.x() < 0 || site.z() < 0
                    || site.x() >= snapshot.size() || site.z() >= snapshot.size()) {
                throw new IllegalArgumentException("请在地图点选要开拓的陆地");
            }
            var steps = Plans.develop(site.x(), site.z(), policyFor(policy));
            String title = "开拓 (" + site.x() + "," + site.z() + ") 并发展新城";
            return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_PLAN,
                    Plans.encodePayload(title, steps))), title);
        }
        if (hasTiming(words)) return null;
        boolean found = FOUND.matcher(words).find();
        boolean attack = ATTACK.matcher(words).find();
        boolean changePolicy = isPolicyOrder(words);
        if (!found && !attack && !changePolicy) return null;
        if (snapshot.phase() != SimSnapshot.PHASE_RUNNING) throw new IllegalArgumentException("请先开始对局");
        if (self <= 0 || snapshot.polity(self) == null) throw new IllegalArgumentException("请先建立自己的王国");
        if ((found && attack) || (found || attack) && changePolicy) {
            throw new IllegalArgumentException("请分开下令，每次确认一个动作");
        }
        if (found) {
            var pair = COORDS.matcher(words);
            int x, z;
            if (pair.find()) {
                x = number(pair.group(1));
                z = number(pair.group(2));
            } else {
                if (site == null || !HERE.matcher(words).find()) throw new IllegalArgumentException("请先点地，或写明坐标");
                x = site.x();
                z = site.z();
            }
            return prepare(snapshot, self, words, site, selected, AiActionService.KIND_SETTLE, x, z);
        }
        if (attack) {
            Target target = resolveTarget(snapshot, words, selected);
            return prepare(snapshot, self, words, site, selected, AiActionService.KIND_POLITY_ATTACK,
                    target.owner(), target.city());
        }
        if (POLICY_PLURAL.matcher(words).find()) return null;
        var setting = requestedPolicy(words);
        var city = policyCity(snapshot, self, words, selected);
        return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_SET_CITY_POLICY,
                List.of(setting.id(), Integer.toString(city.id())))),
                "将「" + city.name() + "」#" + city.id() + "改为" + setting.displayName());
    }

    private static boolean isPolicyOrder(String words) {
        return defendsAtHome(words) || POLICY.matcher(words).find() && (THIS_CITY.matcher(words).find()
                || words.contains("城策") || words.contains("改成") || words.contains("改为"));
    }

    private static boolean defendsAtHome(String words) {
        for (String clause : words.replaceAll("\\s", "").split("[。！!；;]")) {
            if (DEFEND_AT_HOME.matcher(clause).matches()) return true;
        }
        return false;
    }

    private static CityPolicy requestedPolicy(String words) {
        boolean defendAtHome = defendsAtHome(words);
        var policy = POLICY.matcher(POLICY_SOURCE.matcher(words).replaceAll(""));
        if (!policy.find()) {
            if (defendAtHome) return CityPolicy.DEFEND;
            throw new IllegalArgumentException("请明确要实行的城策");
        }
        var setting = policyFor(policy.group());
        if (policy.find() || defendAtHome && setting != CityPolicy.DEFEND) {
            throw new IllegalArgumentException("一次只能选择一种城策");
        }
        return setting;
    }

    static void validateImmediatePolicy(SimSnapshot snapshot, int self, String words, int selected,
                                        PlanConfirm.SetCityPolicy action) {
        if (isConsultation(words) || hasTiming(words)
                || FOUND.matcher(words).find() || ATTACK.matcher(words).find() || UNIT.matcher(words).find()
                || POLICY_PLURAL.matcher(words).find() || woodlandRequest(words)
                || requestedPolicy(words) != action.policy()
                || policyCity(snapshot, self, words, selected).id() != action.cityIds().getFirst()) {
            throw new IllegalArgumentException("请核对原话指定的本国城市和城策。");
        }
    }

    static void validateTrialPolicyTarget(SimSnapshot snapshot, int self, String target, int selected, int cityId) {
        if (policyCity(snapshot, self, target, selected).id() != cityId) {
            throw new IllegalArgumentException("请核对原话指定的本国城市。");
        }
    }

    private static SimSnapshot.CityInfo policyCity(SimSnapshot snapshot, int self, String words, int selected) {
        var ownCities = snapshot.cities().stream().filter(city -> city.polityId() == self).toList();
        boolean onlyCity = ONLY_CITY.matcher(words).find();
        if (onlyCity && ownCities.size() != 1) throw new IllegalArgumentException("请指定一座本国城市");
        int realm = singleId(REALM_ID, words);
        if ((realm != 0 && realm != self) || snapshot.polities().stream().anyMatch(p -> p.id() != self
                && !p.name().isBlank() && words.contains(p.name()))) {
            throw new IllegalArgumentException("请指定一座本国城市");
        }
        int cityId = explicitCityId(words);
        String compact = words.replaceAll("\\s", "");
        var named = snapshot.cities().stream().filter(c -> !c.name().isBlank()
                && compact.contains(c.name().replaceAll("\\s", ""))).toList();
        if (named.size() > 1 || cityId > 0 && !named.isEmpty() && named.getFirst().id() != cityId) {
            throw new IllegalArgumentException("请指定唯一的城市");
        }
        if (cityId == 0 && !named.isEmpty()) cityId = named.getFirst().id();
        if (CAPITAL_CITY.matcher(words).find() && snapshot.polity(self) != null) {
            int capital = snapshot.polity(self).capitalCityId();
            if (cityId != 0 && cityId != capital) throw new IllegalArgumentException("指定城市与首都不一致");
            cityId = capital;
        }
        boolean pointing = THIS_POLICY_CITY.matcher(words).find();
        if (cityId == 0 && pointing && !onlyCity) cityId = selected;
        if (cityId == 0 && ownCities.size() == 1 && (onlyCity || pointing
                || UNSPECIFIED_POLICY_CITY.matcher(compact).matches()
                || defendsAtHome(words) && !POLICY.matcher(words).find())) {
            cityId = ownCities.getFirst().id();
        }
        var city = snapshot.city(cityId);
        if (city == null || city.polityId() != self) throw new IllegalArgumentException("请指定一座本国城市");
        return city;
    }

    private static CityPolicy policyFor(String choice) {
        return switch (choice) {
            case "守城" -> CityPolicy.DEFEND;
            case "征兵" -> CityPolicy.MUSTER;
            default -> CityPolicy.EXPAND;
        };
    }

    static boolean woodlandRequest(String words) {
        return words != null && (words.contains("森林") || words.contains("林地") || words.contains("树林")
                || words.contains("砍树") || words.contains("伐木") || words.contains("木材"))
                && !COORDS.matcher(words).find() && !HERE.matcher(words).find();
    }

    static boolean woodlandOrder(String words) {
        if (!woodlandRequest(words) || !FOUND.matcher(words).find() || ATTACK.matcher(words).find()) return false;
        String request = words.replaceAll("然后(?:方便|便于|好|用于|可以)", "");
        return !hasTiming(request) && !request.matches(".*(?:不要|别|禁止|取消|不准|暂停|不许|停止).*建.*");
    }

    static boolean trialWoodlandOrder(String words) {
        return !isConsultation(words) && TRIAL_WOODLAND.matcher(words.replaceAll("\\s+", "")).matches();
    }

    static boolean waitsForMotherCity(String words) {
        return MOTHER_CITY_TROOPS.matcher(words).find();
    }

    static boolean hasTiming(String words) {
        return words != null && (DATE_CONDITION.matcher(words).find()
                || TROOP_CONDITION.matcher(words).find() || LATER.matcher(words).find());
    }

    record Timing(int day, int troops, String orderWords) {}

    static Timing timing(String words, long currentDay) {
        if (!hasTiming(words)) return new Timing(0, 0, words);
        if (TIMING_ALTERNATIVE.matcher(words).find()) {
            throw new IllegalArgumentException("日期和兵力只能同时满足，不能安排任选条件。未下令。");
        }
        Condition date = readCondition(words, DATE_CONDITION, currentDay);
        Condition troops = readCondition(date.remainder(), TROOP_CONDITION, currentDay);
        String remainder = troops.remainder()
                .replaceAll("^[\\s，,、]+|[\\s，,、。！!]+$", "");
        if (hasTiming(remainder) || remainder.isBlank()) {
            throw new IllegalArgumentException("原话的等待条件或先后顺序不明确，请说明具体日期或兵数。未下令。");
        }
        return new Timing(date.value(), troops.value(), remainder);
    }

    private record Condition(int value, String remainder) {}

    private static Condition readCondition(String input, Pattern pattern, long currentDay) {
        int value = 0;
        int end = 0;
        StringBuilder remainder = new StringBuilder();
        var match = pattern.matcher(input);
        while (match.find(end)) {
            int next = pattern == DATE_CONDITION ? conditionDay(match, currentDay) : conditionTroops(match);
            if ((value != 0 && value != next) || UNSUPPORTED_TAIL.matcher(input).region(match.end(), input.length()).lookingAt()) {
                throw new IllegalArgumentException("原话的等待条件有冲突或无法表示，请给出一项明确条件。未下令。");
            }
            value = next;
            remainder.append(input, end, match.start());
            var tail = TIMING_TAIL.matcher(input).region(match.end(), input.length());
            tail.lookingAt();
            end = tail.end();
        }
        return new Condition(value, remainder.append(input, end, input.length()).toString());
    }

    private static int conditionDay(java.util.regex.Matcher match, long currentDay) {
        String absolute = match.group("absolute");
        if (absolute != null) return conditionValue(absolute, match.group("exclusive") == null ? 0 : 1);
        String named = match.group("named");
        if (currentDay < 0 || currentDay >= Integer.MAX_VALUE) {
            throw new IllegalArgumentException("无法确认发话时的游戏日期，请指定第几天执行。未下令。");
        }
        if (named != null) {
            int offset = switch (named) {
                case "大后天" -> 3;
                case "后天" -> 2;
                default -> 1;
            };
            return conditionValue(Integer.toString(offset), currentDay);
        }
        String offset = match.group("offset");
        return conditionValue(offset == null ? match.group("elapsed") : offset, currentDay);
    }

    private static int conditionTroops(java.util.regex.Matcher match) {
        String count = match.group("count");
        if (count == null) count = match.group("floor");
        if (count == null) count = match.group("waitCount");
        return conditionValue(count, match.group("strict") == null ? 0 : 1);
    }

    private static int conditionValue(String number, long offset) {
        try {
            long value = timingNumber(number);
            if (value > 0) return Math.toIntExact(value + offset);
        } catch (NumberFormatException | ArithmeticException ignored) {
            // 超出条件字段所能表示的范围。
        }
        throw new IllegalArgumentException("执行日期或等待兵数无效，请给出正整数。未下令。");
    }

    static long timingNumber(String number) {
        String normalized = number.replace('〇', '零').replace('两', '二').replace('兩', '二')
                .replace('萬', '万').replace('億', '亿');
        if (normalized.matches("[0-9０-９]+")) return Integer.parseInt(normalized);
        if (normalized.matches("[" + HAN_DIGITS + "]+")) {
            int value = 0;
            for (int i = 0; i < normalized.length(); i++) {
                value = Math.addExact(Math.multiplyExact(value, 10), HAN_DIGITS.indexOf(normalized.charAt(i)));
            }
            return value;
        }
        return hanSection(normalized, "亿万千百十", 0);
    }

    private static long hanSection(String number, String units, int rank) {
        if (number.isEmpty()) return 0;
        if (rank == units.length()) {
            if (number.length() == 1 && HAN_DIGITS.indexOf(number.charAt(0)) >= 0) {
                return HAN_DIGITS.indexOf(number.charAt(0));
            }
            throw new NumberFormatException(number);
        }
        char unit = units.charAt(rank);
        int position = number.indexOf(unit);
        if (position < 0) return hanSection(number, units, rank + 1);
        String leading = number.substring(0, position);
        String trailing = number.substring(position + 1);
        long factor = switch (unit) {
            case '亿' -> 100_000_000;
            case '万' -> 10_000;
            case '千' -> 1_000;
            case '百' -> 100;
            default -> 10;
        };
        int higherRank = rank < 2 ? rank + 1 : units.length();
        long count = leading.isEmpty() && unit == '十' ? 1 : hanSection(leading, units, higherRank);
        if (count <= 0) throw new NumberFormatException(number);
        if (factor > 10 && trailing.length() == 1 && HAN_DIGITS.indexOf(trailing.charAt(0)) > 0) {
            return count * factor + HAN_DIGITS.indexOf(trailing.charAt(0)) * (factor / 10);
        }
        return count * factor + hanSection(trailing.replaceFirst("^零", ""), units, rank + 1);
    }

    static boolean isConsultation(String words) {
        return words == null || words.isBlank() || FieldOrders.isInquiryOrNegated(words)
                || deniesIntent(words) || NO_ACTION.matcher(words).find() || JUST_TALK.matcher(words).find()
                || POLICY_NEGATION.matcher(words).find();
    }

    static boolean deniesIntent(String words) {
        return DENIED_INTENT.matcher(words.replaceAll("\s+", "")).find();
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("坐标或编号超出范围");
        }
    }

    private record Target(int owner, int city) {}

    private static final Pattern CITY_ID = idPattern("城市|城");
    private static final Pattern REALM_ID = idPattern("王国|国家|国");

    static int explicitCityId(String words) {
        return singleId(CITY_ID, words);
    }

    private static Pattern idPattern(String noun) {
        return Pattern.compile("(?:" + noun + ")\\s*[#＃]?\\s*([0-9]+)(?![0-9])|(?<![0-9])([0-9]+)\\s*号(?:" + noun + ")");
    }

    private static int singleId(Pattern pattern, String words) {
        var match = pattern.matcher(words);
        if (!match.find()) return 0;
        int id = number(match.group(1) == null ? match.group(2) : match.group(1));
        if (id < 1 || match.find()) throw new IllegalArgumentException("请指定一个有效编号");
        return id;
    }

    private static Target resolveTarget(SimSnapshot snapshot, String words, int selected) {
        int polityId = singleId(REALM_ID, words);
        int cityId = singleId(CITY_ID, words);
        var realms = snapshot.polities().stream().filter(p -> !p.name().isBlank() && words.contains(p.name())).toList();
        var cities = snapshot.cities().stream().filter(c -> !c.name().isBlank() && words.contains(c.name())).toList();
        boolean pointing = THIS_CITY.matcher(words).find();
        if (pointing && selected <= 0) throw new IllegalArgumentException("请在地图上选中一座城");
        if (cityId == 0) {
            if (pointing) cityId = selected;
            else if (cities.size() == 1) cityId = cities.getFirst().id();
            else if (cities.size() > 1) throw new IllegalArgumentException("请用城号指定唯一的目标");
        }
        var target = snapshot.city(cityId);
        if (cityId > 0 && target == null) throw new IllegalArgumentException("没有这座城，请核对城号");
        if (target != null && polityId == 0) polityId = target.polityId();
        if (polityId == 0 && realms.size() == 1) polityId = realms.getFirst().id();
        var owner = snapshot.polity(polityId);
        if (owner == null) throw new IllegalArgumentException("请指定一个王国或一座城");
        if (pointing && cityId != selected || target != null && target.polityId() != polityId
                || realms.stream().anyMatch(p -> !p.name().equals(owner.name()))
                || cities.stream().anyMatch(c -> target == null || !c.name().equals(target.name()))) {
            throw new IllegalArgumentException("目标不一致，请只指定一处");
        }
        return new Target(polityId, cityId);
    }

    static PlanConfirm.Orders prepare(SimSnapshot snapshot, int self, String words, CouncilSite site,
                                      int selectedCity, String kind, int first, int second) {
        if (snapshot == null || self <= 0 || snapshot.polity(self) == null) {
            throw new IllegalArgumentException("先在本局建立自己的王国");
        }
        if (words == null || FieldOrders.isInquiryOrNegated(words) || NO_ACTION.matcher(words).find()
                || JUST_TALK.matcher(words).find() || hasTiming(words)) {
            throw new IllegalArgumentException("这是咨询或保留意见，没有下令");
        }
        String label;
        if (AiActionService.KIND_SETTLE.equals(kind)) {
            if (!FOUND.matcher(words).find()) throw new IllegalArgumentException("请明确下令建城");
            var pair = COORDS.matcher(words);
            if (pair.find()) {
                if (!pair.group(1).equals(Integer.toString(first)) || !pair.group(2).equals(Integer.toString(second))
                        || pair.find()) throw new IllegalArgumentException("请一次指定一处，使用原话里的坐标");
            } else if (!HERE.matcher(words).find() || site == null || site.x() != first || site.z() != second) {
                throw new IllegalArgumentException("请先在地图点选要建城的陆地，或在命令里写明坐标");
            }
            if (first < 0 || second < 0 || first >= snapshot.size() || second >= snapshot.size()
                    || site != null && site.x() == first && site.z() == second && site.water()) {
                throw new IllegalArgumentException("请在棋盘内的陆地选址");
            }
            label = "向 (" + first + "," + second + ") 附近派开拓队，扣除母城人口、口粮和护卫，抵达复核后建城";
        } else if (AiActionService.KIND_POLITY_ATTACK.equals(kind)) {
            if (!ATTACK.matcher(words).find() || UNIT.matcher(words).find()) {
                throw new IllegalArgumentException("未下达代选兵源的出征令。指定军号请用调兵。");
            }
            var polity = snapshot.polity(first);
            if (polity == null || self == first || second < 0) throw new IllegalArgumentException("请选择对方王国");
            var city = snapshot.city(second);
            if (second > 0 && (city == null || city.polityId() != first)) throw new IllegalArgumentException("敌城归属不符");
            checkTarget(snapshot, words, selectedCity, first, second);
            validateEnemy(snapshot, self, first, second);
            label = "进攻「" + polity.name() + "」" + (city == null ? "（自选敌城）" : "的「" + city.name() + "」#" + second)
                    + "，必要时宣战，选有余兵的本国城市出兵";
        } else throw new IllegalArgumentException("不认识这道命令");
        return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(kind,
                List.of(Integer.toString(first), Integer.toString(second)))), label);
    }

    private static void checkTarget(SimSnapshot snapshot, String words, int selectedCity, int owner, int target) {
        Target expected = resolveTarget(snapshot, words, selectedCity);
        if (expected.owner() != owner || expected.city() != target) {
            throw new IllegalArgumentException("目标和原话不符，请核对王国与城市");
        }
    }

    static void validateEnemy(SimSnapshot snapshot, int self, int polity, int city) {
        if (snapshot == null || self <= 0 || self == polity) throw new IllegalArgumentException("王国已变更");
        var target = city == 0 ? snapshot.cities().stream().filter(c -> c.polityId() == polity).findFirst().orElse(null)
                : snapshot.city(city);
        if (target == null || target.polityId() != polity) throw new IllegalArgumentException("目标城易主或已消失");
        PlanConfirm.checkDiplomacy(snapshot, self, target);
    }
}
