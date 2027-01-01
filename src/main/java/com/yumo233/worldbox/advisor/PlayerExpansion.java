package com.yumo233.worldbox.advisor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;

/** 将玩家明确的口语目标转成开拓派遣，回执直接来自模拟核心。 */
public final class PlayerExpansion {
    private static final String EXPANSION = "(?:扩张(?:城市|领土|领地|地盘)?|向外扩张|分(?:出)?(?:一[座个])?(?:新)?城"
            + "|(?:开|建|建立|开辟|开拓|造|盖)(?:一)?(?:座|个)?新(?:城|村|村子|城镇)|扩城|拓地|扩建城市|建(?:一)?(?:座|个)?城"
            + "|派(?:一支)?开拓队|(?:派|挑|安排|带)(?:出)?(?:些|点|几个|一队|一批|一拨|一些|一群)?(?:居民|人|百姓|乡亲)(?:出去|去|出城)?(?:找(?:个|块)(?:地方|地))?(?:再)?(?:建|盖|开)(?:一)?(?:座|个)?(?:新)?(?:城|村|村子)|往外扩(?:一扩|扩|张)?(?:地盘|领土)?)";
    private static final String FERTILE_LAND = "(?:最近的?)?(?:(?:一)?(?:块|片|处))?"
            + "(?:肥沃(?:的)?(?:土地|土弟|地块|地|空地)|肥地|良田|好田)";
    private static final String TAKE_FARMLAND = "(?:(?:去)?(?:抢占|占领|占下|占|开拓)" + FERTILE_LAND
            + "|(?:把|将)" + FERTILE_LAND + "(?:给)?(?:占领|占下|占)(?:了|下来)?)";
    private static final String FARM_THERE = "[，,]?(?:然后|再)(?:在)?(?:上面|那里|那儿|当地)(?:开垦|种田)";
    private static final String FIND_FARMLAND = "(?:去)?(?:找|选)" + FERTILE_LAND;
    private static final Pattern ORDER = Pattern.compile(
            "(?:军师[，,：:]?)?(?:那就|就|请|你帮我|帮我|给我|替我|麻烦你?|我想要?|我要|我们要|现在|马上|立刻|先|再|接着|继续)*"
            + "(?:(?:从|由|让|我选)(?<mother>[^，,。！!？?；;]{1,24}?)(?:出发)?[，,]?(?:让(?:那里|城里)的居民出去)?)?"
            + "(?:去)?(?:" + EXPANSION + "(?:[，,]?" + "(?<farmlandAfter>" + TAKE_FARMLAND + "|" + FIND_FARMLAND + "))?"
            + "|(?<farmlandFirst>" + TAKE_FARMLAND + "(?:[，,]?" + EXPANSION + "|" + FARM_THERE + ")?|"
            + FIND_FARMLAND + "(?:来|去|用来)?" + EXPANSION + "))"
            + "(?:吧|一下)?[。！!]*");
    private static final String COORD = "(?:[0-9０-９]+|[零〇一二两三四五六七八九十百千]+)";
    private static final Pattern LOCATED = Pattern.compile(
            "(?:那就|就|请|我想|帮我|我要)?(?:(?:从|由|让|我选)(?<mother>[^，,。！!？?]{1,24}?)[，,]?)?"
            + "(?:让(?:那里|城里)的居民|(?:挑|派|安排|带)(?:出)?(?:一批|一些|几个|一队|些)?(?:居民|人|百姓))?"
            + "(?:去|到|在|前往)(?:地图上|坐标)?[（(]?(?:横着|横坐标)?(?<x>" + COORD + ")[，,、/]"
            + "(?:竖着|纵坐标)?(?<z>" + COORD + ")[）)]?(?:的地方|那儿|那里|附近|这里)?"
            + "(?:开|建|建立|盖|造)(?:一)?(?:座|个)?新?(?:城|城镇|村|村子)(?:吧|一下)?[。！!]*");

    // 检查玩家的建城意图，模型仍需独立选择行动。
    private static final Pattern FOUNDING = Pattern.compile(
            "(?:建|盖|开|造|建立)(?:起)?(?:咱们|我们|我国)?的?(?:第?[零一二两三四五六七八九十0-9]+)?(?:座|个)?(?:新|分)?(?:城|村)"
            + "|新(?:城|村)(?:给)?(?:建|开|盖|造)起来|开拓队");
    private static final Pattern GIVEN_POINT = Pattern.compile(
            "[（(](?<x>" + COORD + ")[，,、/](?<z>" + COORD + ")[）)]");
    private static final Pattern PICK_SITE = Pattern.compile(
            "(?:你|自己|自行|帮我|替我|军师|自动|随便|派人)(?:去|来|帮我)?(?:选|挑|找|决定|定|安排)(?:一)?(?:个|块|处|座|好)?(?:合适的?|能住的?|适合的?)?(?:落点|位置|地|空地|城址|址|地点)");

    static boolean founding(String text) { return FOUNDING.matcher(text).find(); }
    private record Request(String mother, boolean farmland, String x, String z) {}

    private static final Pattern INQUIRY = Pattern.compile("[？?]|能不能|可不可以|能否|是否|怎么|[吗么][。！!]*$");
    private static final Pattern NEGATED = Pattern.compile("(?:别|不要|不用|不必|不想|暂不|莫|勿|禁止|取消)[^。！？!?；;]{0,26}(?:扩张|分城|新城|建城|开拓|占)");
    private static final Pattern CITY_NUMBER = Pattern.compile("(?:城市?|母城)[#＃]?([0-9]+)|([0-9]+)号(?:城市?|母城)");
    private static final Pattern SELECTED = Pattern.compile("这(?:座|个)?城(?:市)?|此城|本城|(?:选中|所选)(?:的)?(?:城|城市)");

    private PlayerExpansion() {}

    public static boolean matches(String words) {
        return parse(words) != null;
    }

    public static String run(SimControl sim, int self, String words, int selectedCityId) {
        Request order = parse(words);
        if (order == null) throw new IllegalArgumentException("请直接说明要开新城，或要去占一块肥沃的地。");
        Polity owner = self > 0 ? sim.polity(self) : null;
        if (owner == null) throw new IllegalArgumentException("当前没有可由你下令的王国。请先加入有领地的王国。");
        City mother = motherCity(sim, owner, order.mother(), selectedCityId);
        if (mother == null || mother.polityId != self) {
            throw new IllegalArgumentException("请选一座本国城市作母城，或直接告诉我本国城号。");
        }

        boolean located = order.x() != null;
        com.yumo233.worldbox.sim.ColonyOrderResult result;
        if (located) {
            int x = coordinate(order.x()), z = coordinate(order.z());
            var survey = sim.surveyColonySite(self, x, z);
            if (survey.candidates().isEmpty()) {
                var nearby = sim.surveyColonyCandidates(self, mother.id, com.yumo233.worldbox.sim.ColonySurvey.Preference.ANY);
                String next = "";
                if (!nearby.candidates().isEmpty()) {
                    var point = nearby.candidates().getFirst().landing();
                    next = "可改在（" + point.x() + "，" + point.z() + "）建城，或让我自动选址开新城。";
                }
                throw new IllegalArgumentException("未派人。" + survey.reason() + "。" + next);
            }
            var proposed = survey.candidates().getFirst();
            if ((order.mother() != null || selectedCityId > 0) && proposed.cityId() != mother.id)
                throw new IllegalArgumentException("这个落点会从" + proposed.cityName() + "派人，与你选择的母城不符。未派人。");
            result = sim.orderColony(self, x, z);
        } else {
            boolean farmland = order.farmland();
            result = sim.orderPlayerExpansion(self, mother.id, farmland);
        }
        if (!result.success()) {
            String reason = result.reason();
            String next = switch (reason) {
                case String text when text.startsWith("粮库") -> "先补足粮食，或换一座本国母城。";
                case String text when text.contains("留守") -> "先补足护卫和留守，或换一座本国母城。";
                case String text when text.startsWith("人口") || text.startsWith("母城") -> "可以换一座本国城市再试。";
                default -> "";
            };
            throw new IllegalArgumentException("开拓队未派出。" + reason + "。" + next);
        }
        return "「" + result.sourceCityName() + "」的开拓队已出发，带上 " + result.population() + " 名居民、"
                + result.food() + " 粮和 " + result.escortStrength() + " 名护卫，沿陆路前往（"
                + result.x() + "，" + result.z() + "）。到达并确认落点安全后才会建城。";
    }

    private static int coordinate(String number) {
        try {
            return Math.toIntExact(RealmDirective.timingNumber(number));
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException("请核对建城坐标，未派人。");
        }
    }

    private static Request parse(String words) {
        if (words == null) return null;
        String text = words.replaceFirst("[，,。](?:按|根据)(?:实际|真实)?回执(?:告诉我|汇报|回复我)[。！!]*$", "");
        text = text.replaceAll("[\\s　]", "");
        // 去同一块地开垦是选址目标。其他时间和先后条件仍交由对应的指令处理。
        String timing = text.replaceFirst(FARM_THERE + "(?=(?:吧|一下)?[。！!]*$)", "");
        if (AdvisorTurn.mode(text) != AdvisorTurn.Mode.ACT || RealmDirective.hasTiming(timing)
                || INQUIRY.matcher(text).find() || NEGATED.matcher(text).find()) return null;
        var located = LOCATED.matcher(text);
        if (located.matches()) return new Request(located.group("mother"), false, located.group("x"), located.group("z"));
        var match = ORDER.matcher(text);
        if (match.matches()) return new Request(match.group("mother"),
                match.group("farmlandAfter") != null || match.group("farmlandFirst") != null, null, null);
        if (!founding(text) || !text.matches(".*(?:我想|咱们想|我们想|我要|让|派|安排|去|帮我|请|自动选址|你来|你挑|你选).*")
                || text.matches(".*(?:先看|先查|查一下|规划|预演|行不行|不|别|等|如果|假如|打算|建议|想问|想知道|合适吗|讨论|准备|还没|已经|之前|上次|条件|听说|希望|要是|发兵|驻守|巡逻|侦察|攻打|打猎|砍树|取消|改|出征|宣战|人数|多少|为何|为什么|哪里|怎样|能否|要不要|[？?]).*")) return null;
        // 指明母城、特殊地形、人数或多个落点时不丢掉约束。
        if (text.matches(".*(?:从|由|我选|林地|肥沃|森林|河边|水边|[0-9一二两三四五六七八九十百千]+[个位名]?(?:人|居民|百姓|士兵|粮)).*")) return null;
        var point = GIVEN_POINT.matcher(text);
        if (point.find()) {
            if (!text.matches(".*(?:派人|派一批|让.{0,15}百姓|让.{0,15}居民|带着口粮|带上粮食|迁居).*")) return null;
            var request = new Request(null, false, point.group("x"), point.group("z"));
            return point.find() ? null : request;
        }
        if (!PICK_SITE.matcher(text).find() || text.matches(".*(?:坐标|地图|东|南|西|北|这里|那块|[0-9]).*")) return null;
        return new Request(null, false, null, null);
    }

    private static City motherCity(SimControl sim, Polity owner, String source, int selectedCityId) {
        if (source == null) return sim.city(selectedCityId > 0 ? selectedCityId : owner.capitalCityId);
        String name = source.replaceFirst("^(?:咱们|我们|本国|我国|我方)的?(?=首都|都城|母城)", "")
                .replaceFirst("^[「“](.+)[」”]$", "$1");
        if (SELECTED.matcher(name).matches()) return sim.city(selectedCityId);
        if ("首都".equals(name) || "都城".equals(name) || "母城".equals(name)) return sim.city(owner.capitalCityId);
        Matcher number = CITY_NUMBER.matcher(name);
        if (number.matches()) {
            try {
                return sim.city(Integer.parseInt(number.group(1) == null ? number.group(2) : number.group(1)));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        var named = sim.cities().stream().filter(city -> name.equals(city.name)).limit(2).toList();
        return named.size() == 1 ? named.getFirst() : null;
    }
}
