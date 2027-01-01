package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.FieldOrder.Mode;
import com.yumo233.worldbox.sim.SimRules;

/** 将空地小队的明确托付和派遣问计整理成问策草稿。 */
final class FieldOrders {
    private static final Pattern POINT = Pattern.compile("(-?[0-9]+)\\s*[,，、/]\\s*(-?[0-9]+)");
    private static final Pattern TROOPS = Pattern.compile("([0-9]+|[零一二两三四五六七八九十]+)\\s*[个名位]?\\s*(?:士兵|人|兵)");
    private static final Pattern CITY_ID = Pattern.compile("(?:城|城号)\\s*#?\\s*([0-9]+)");
    private static final Pattern ARMY_ID = Pattern.compile("(?:小队|队伍|队|军队|军)\\s*#?\\s*([0-9]+)");
    private static final Pattern DISPATCH = Pattern.compile("派.{0,8}(?:小队|部队|军队|士兵|兵|军)|带兵|调.{0,6}兵|驻扎|驻守|巡逻|侦察|侦查|探路|站岗");
    private static final Pattern FIELD = Pattern.compile("野外|空地|此[处地]|这[里儿块片个]|那[里儿块片个]|附近|落点|坐标|地图|矿[区点]|林地|巡逻|侦察|侦查|探路|小队");
    private static final Pattern QUESTION = Pattern.compile("怎么|如何|是否|要不要|该不该|能不能|合不合适|多少|几[名位]兵|建议|划算|妥当|可行|怎么样|可不可以|能否|是否可以|[?？]|[吗呢][。！! ]*$");
    private static final Pattern DISPATCH_VERB = Pattern.compile("派(?:出)?|调.{0,6}兵|带兵");
    private static final Pattern REPORT = Pattern.compile("回报|汇报|报个|进展|到哪|到没到|情况|在哪|还剩|回来了吗");
    private static final Pattern RECALL = Pattern.compile("撤回|撤回来|叫.{0,6}回来|召回|撤兵|回城|回防|撤走");
    private static final Pattern CLAIM = Pattern.compile("占领|占住|夺下|拿下|圈占|开拓队|(?:建|盖|开|造|建立)(?:一)?(?:座|个)?新?(?:城|村)");
    private static final Pattern NEGATION = Pattern.compile("别派|别撤|不要派|不要撤|不用派|不用撤|暂缓|取消派");
    private static final int DEFAULT_TROOPS = 3;

    private FieldOrders() {}

    static boolean wantsPoint(String words) {
        return words != null && isDispatch(words) && !POINT.matcher(words).find();
    }

    static CounselOrders.Draft resolve(String words, SimSnapshot snapshot, int self, int selectedCity) {
        if (words == null || snapshot == null || self <= 0 || NEGATION.matcher(words).find()) {
            return null;
        }
        boolean question = QUESTION.matcher(words).find();
        boolean field = FIELD.matcher(words).find();
        if (field && (words.contains("小队") || words.contains("侦察") || words.contains("巡逻")
                || words.contains("野外") || ARMY_ID.matcher(words).find())
                && REPORT.matcher(words).find() && !DISPATCH_VERB.matcher(words).find()) {
            int id = armyId(words, snapshot, self);
            return new CounselOrders.Draft("查看野外小队回报", "从沙盘读取小队的实际状态和现场见闻。",
                    AiActionService.KIND_FIELD_REPORT, List.of(Integer.toString(id)), true);
        }
        if (field && RECALL.matcher(words).find()) {
            int id = armyId(words, snapshot, self);
            String subject = id == 0 ? "唯一一支在外的野外小队" : "小队 #" + id;
            return new CounselOrders.Draft("撤回野外小队", subject + "沿陆路撤回母城，抵达后幸存士兵归队。",
                    AiActionService.KIND_FIELD_RECALL, List.of(Integer.toString(id)), !question);
        }
        if (!isDispatch(words)) {
            return null;
        }
        var point = POINT.matcher(words);
        if (!point.find()) {
            return missing("请在地图上点出要派小队前往的空地，或写出棋盘坐标。");
        }
        return at(words, snapshot, self, selectedCity, number(point.group(1)), number(point.group(2)));
    }

    static CounselOrders.Draft at(String words, SimSnapshot snapshot, int self, int selectedCity, int x, int z) {
        if (words == null || snapshot == null || self <= 0 || NEGATION.matcher(words).find()
                || PlayerExpansion.founding(words) || CLAIM.matcher(words).find() || RECALL.matcher(words).find() || !DISPATCH.matcher(words).find()) {
            return null;
        }
        if (x < 0 || z < 0 || x >= snapshot.size() || z >= snapshot.size()) {
            return missing("落点超出了棋盘，请重新选点。");
        }
        if (snapshot.cities().stream().anyMatch(city -> city.x() == x && city.z() == z)) {
            return missing("此处已有城市，请为野外小队选择空地。");
        }
        Mode mode = mode(words);
        int requested = troops(words.replaceFirst(POINT.pattern(), ""));
        if (requested < 0) {
            return missing("请给出一个有效兵数。");
        }
        int sourceId = source(words, snapshot, self);
        if (sourceId < 0) {
            return missing("请选择本国的出发城。");
        }
        CityInfo city = sourceId != 0 ? snapshot.city(sourceId) : snapshot.city(selectedCity);
        if (sourceId == 0 && !canSend(snapshot, city, self, requested)) {
            city = snapshot.cities().stream().filter(candidate -> canSend(snapshot, candidate, self, requested))
                    .min(Comparator.<CityInfo>comparingLong(candidate -> distance(candidate, x, z))
                            .thenComparingInt(CityInfo::id)).orElse(null);
        }
        if (!canSend(snapshot, city, self, requested)) {
            return missing("现有城市无法按这个人数出兵。小队最多使用半数守军，且出发城要有空余军队名额。");
        }
        int count = requested > 0 ? requested : Math.min(DEFAULT_TROOPS, city.troops() / 2);
        String detail = "从" + city.name() + "派 " + count + " 人去 (" + x + ", " + z + ") " + mode.label()
                + "，城内至少留 " + (city.troops() - count) + " 人。出发时还会核对实际驻军和陆路。";
        return new CounselOrders.Draft("派小队去" + mode.label(), detail, AiActionService.KIND_FIELD_DISPATCH,
                List.of(Integer.toString(city.id()), mode.name(), Integer.toString(x), Integer.toString(z),
                        Integer.toString(count)), !QUESTION.matcher(words).find());
    }

    private static CounselOrders.Draft missing(String detail) {
        return new CounselOrders.Draft("野外小队", detail, "", List.of(), false);
    }

    private static boolean isDispatch(String words) {
        return DISPATCH.matcher(words).find() && (FIELD.matcher(words).find() || POINT.matcher(words).find())
                && !NEGATION.matcher(words).find() && !RECALL.matcher(words).find() && !CLAIM.matcher(words).find() && !PlayerExpansion.founding(words);
    }

    private static Mode mode(String words) {
        if (words.contains("巡逻")) {
            return Mode.PATROL;
        }
        if (words.contains("侦察") || words.contains("侦查") || words.contains("探路") || words.contains("探一探")) {
            return Mode.SCOUT;
        }
        return Mode.GARRISON;
    }

    private static int armyId(String words, SimSnapshot snapshot, int self) {
        var army = ARMY_ID.matcher(words);
        if (army.find()) {
            return number(army.group(1));
        }
        if (snapshot.selectedKind() == SimSnapshot.SELECT_ARMY) {
            var selected = snapshot.army(snapshot.selectedId());
            if (selected != null && selected.polityId() == self) {
                return selected.id();
            }
        }
        return 0;
    }

    private static int source(String words, SimSnapshot snapshot, int self) {
        var id = CITY_ID.matcher(words);
        if (id.find()) {
            return number(id.group(1));
        }
        return snapshot.cities().stream().filter(city -> words.contains("从" + city.name()))
                .max(Comparator.comparingInt(city -> city.name().length()))
                .map(city -> city.polityId() == self ? city.id() : -1).orElse(0);
    }

    private static boolean canSend(SimSnapshot snapshot, CityInfo city, int self, int requested) {
        return city != null && city.polityId() == self && city.troops() / 2 >= Math.max(1, requested)
                && snapshot.armies().stream().filter(army -> army.homeCityId() == city.id() && army.polityId() == self)
                        .count() < SimRules.MAX_ARMIES_PER_CITY;
    }

    private static long distance(CityInfo city, int x, int z) {
        long dx = (long) city.x() - x;
        long dz = (long) city.z() - z;
        return dx * dx + dz * dz;
    }

    private static int troops(String words) {
        var match = TROOPS.matcher(words);
        if (!match.find()) {
            return 0;
        }
        String count = match.group(1).replace('两', '二');
        if (Character.isDigit(count.charAt(0))) {
            int parsed = number(count);
            return parsed > 0 ? parsed : -1;
        }
        String digits = "零一二三四五六七八九";
        if (count.length() == 1) {
            return count.equals("十") ? 10 : count.equals("零") ? -1 : digits.indexOf(count.charAt(0));
        }
        int tens = count.indexOf('十');
        if (tens < 0 || tens > 1 || count.length() > tens + 2) {
            return -1;
        }
        int high = tens == 0 ? 1 : digits.indexOf(count.charAt(0));
        int low = tens + 1 == count.length() ? 0 : digits.indexOf(count.charAt(tens + 1));
        return high > 0 && low >= 0 ? high * 10 + low : -1;
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }
}
