package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.regex.Pattern;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.DevelopmentFocus;

/** 安全直办只认本条玩家原话中的单一方向和目标。 */
final class RealmDevelopment {
    private static final Pattern NOT_AN_ORDER = Pattern.compile(
            "不要|不必|不想|不应|不该|暂缓|先别|别再|别让|别(?:去|发展|研究|提升|增加)|禁止|停止|取消|"
            + "(?:不|别|勿|莫)(?:先|优先|继续|去|再|发展|研究|提高|增长|提升|增加)|"
            + "如果|假如|假设|等到|直到|再去|之后|明天|以后|或者|还是|建议|考虑|有没有|如何|询问|告诉我|听说|举例");
    private static final Pattern FOCUS_WORD = Pattern.compile("科技|科研|人口|均衡发展");
    private static final Pattern DEVELOPMENT_REQUEST = Pattern.compile(
            "(?:发展|研究|提升|提高|增加|促进|优先)(?:一下)?\s*(?:科技|科研|人口)|(?:科技|科研|人口)(?:优先|发展起来)|均衡发展");
    private static final Pattern DIRECTIVE = Pattern.compile(
            "(?:(?:请|麻烦|拜托|帮我|给我|替我|我想|我让你)\s*)*"
            + "(?:(?:让|给|为|在|把|将)\s*)?"
            + "(?<target>[^，,。；;！!？?：:\"「」《》\r\n]{0,128}?)\s*"
            + "(?:(?:的|先|现在|马上|立刻|优先|重点|着重|大力|去|来)\s*)*"
            + "(?:(?:发展|研究|提升|提高|增加|促进|推进)(?:一下)?\s*(?<area>科技|科研|人口)(?:增长|发展|研究|积累|起来)?"
            + "|(?<first>科技|科研|人口)(?:优先|发展起来)|(?<reset>恢复均衡发展))"
            + "\s*吧?[。！!]*");
    private static final Pattern WHOLE_REALM = Pattern.compile(
            "(?:全国|全境|全王国|本国|本王国|我国|我的王国|我们王国|咱们王国)(?:所有城(?:市)?|各城|全境)?|所有(?:本国)?城(?:市)?");
    private static final Pattern TRIAL_FOCUS = Pattern.compile(
            "(?:(?:请|麻烦你?|帮我|替我|先|现在)\\s*)*(?:把|将)?\\s*"
            + "(?<target>[^,、。；;！!？?:\\r\\n]{0,128}?)\\s*"
            + "(?:的)?(?:城策|政策|发展方向|发展重点|发展策略)\\s*"
            + "(?:改|调|设|切换)(?:成|为|到)?\\s*(?<focus>科研|科技|人口|均衡(?:发展)?)");
    private static final Pattern POINTING = Pattern.compile(
            "这里|此城|这城|这座城|这个城|这座城市|当前城(?:市)?|选中(?:的)?城(?:市)?|已选城(?:市)?");
    private static final Pattern CITY_ID = Pattern.compile(
            "(?:城(?:市)?\s*[#＃]?\s*|[#＃]\s*)([0-9]+)|([0-9]+)\s*号城(?:市)?");

    record Directive(DevelopmentFocus focus, String target) {
        boolean explicitlyWholeRealm(String kingdomName) {
            return WHOLE_REALM.matcher(target).matches() || !target.isEmpty() && target.equals(kingdomName);
        }

        List<String> args(SimSnapshot snapshot, int self, int selectedCity, int round) {
            if (snapshot == null || snapshot.phase() != SimSnapshot.PHASE_RUNNING) {
                throw new IllegalArgumentException("请先开始对局。");
            }
            var kingdom = snapshot.polity(self);
            if (self <= 0 || kingdom == null) throw new IllegalArgumentException("请先建立自己的王国。");
            int cityId = cityTarget(snapshot, kingdom, selectedCity);
            return List.of(Integer.toString(round), Integer.toString(self), focus.name(), Integer.toString(cityId));
        }

        private int cityTarget(SimSnapshot snapshot, SimSnapshot.PolityInfo kingdom, int selectedCity) {
            if (target.isEmpty() || explicitlyWholeRealm(kingdom.name())) return 0;
            SimSnapshot.CityInfo city;
            var number = CITY_ID.matcher(target);
            if (POINTING.matcher(target).matches()) {
                if (selectedCity <= 0) throw new IllegalArgumentException("请在地图上选中一座本国城市。");
                city = snapshot.city(selectedCity);
            } else if ("都城".equals(target) || "首都".equals(target)) {
                city = snapshot.city(kingdom.capitalCityId());
            } else if (number.matches()) {
                int cityId;
                try {
                    cityId = Integer.parseInt(number.group(1) == null ? number.group(2) : number.group(1));
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("城号超出范围。");
                }
                city = snapshot.city(cityId);
            } else {
                var cities = snapshot.cities().stream().filter(c -> target.equals(c.name())).toList();
                if (cities.size() > 1) throw new IllegalArgumentException("有重名城市，请指定城号。");
                city = cities.isEmpty() ? null : cities.getFirst();
            }
            if (city == null || city.polityId() != kingdom.id()) {
                throw new IllegalArgumentException("请指定一座确实属于本国的城市。");
            }
            return city.id();
        }
    }

    private RealmDevelopment() {}

    static boolean isDevelopmentTopic(String words) {
        return words != null && FOCUS_WORD.matcher(words).find();
    }

    static boolean isDevelopmentRequest(String words) {
        return words != null && DEVELOPMENT_REQUEST.matcher(words).find();
    }

    static Directive parse(String words) {
        if (!isDevelopmentTopic(words) || RealmDirective.isConsultation(words) || NOT_AN_ORDER.matcher(words).find()) {
            return null;
        }
        var match = DIRECTIVE.matcher(words.strip());
        if (!match.matches()) return null;
        String target = match.group("target").strip();
        // 另一道发展指示被吃进目标时，不把它当作地名或立即执行其中一项。
        if (isDevelopmentTopic(target)) return null;
        String focus = match.group("area") == null ? match.group("first") : match.group("area");
        DevelopmentFocus directed = focus == null ? DevelopmentFocus.BALANCED
                : "人口".equals(focus) ? DevelopmentFocus.POPULATION : DevelopmentFocus.RESEARCH;
        return new Directive(directed, target);
    }

    static Directive parseTrial(String order) {
        var legacy = parse(order);
        if (legacy != null) return legacy;
        if (RealmDirective.isConsultation(order) || NOT_AN_ORDER.matcher(order).find()) return null;
        var match = TRIAL_FOCUS.matcher(order);
        if (!match.matches()) return null;
        String target = match.group("target").strip();
        if (isDevelopmentTopic(target)) return null;
        var focus = switch (match.group("focus")) {
            case "科研", "科技" -> DevelopmentFocus.RESEARCH;
            case "人口" -> DevelopmentFocus.POPULATION;
            default -> DevelopmentFocus.BALANCED;
        };
        return new Directive(focus, target);
    }
}
