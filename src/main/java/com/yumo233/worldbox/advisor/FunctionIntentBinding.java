package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** 将封闭指代绑定到发话时冻结的数据。绑定成功后，写入仍需要游戏审核。 */
public final class FunctionIntentBinding {
    private static final String PAIR = "(-?[0-9]+)\\s*[,、]\\s*(-?[0-9]+)";
    private static final Pattern COORDINATES = Pattern.compile(
            "\\(\\s*" + PAIR + "\\s*\\)|(?:坐标|标点)\\s*:?\\s*" + PAIR + "(?![0-9])");

    private static final String ARMY_NUMBER = "[0-9零〇一二两兩三四五六七八九十百千万萬亿億]+";
    private static final Pattern ARMY_ID = Pattern.compile(
            "第\\s*(" + ARMY_NUMBER + ")\\s*军|(?:军队|部队)\\s*#?\\s*("
                    + ARMY_NUMBER + ")(?![0-9零〇一二两兩三四五六七八九十百千万萬亿億]|\\s*[名个人兵])");

    private static final Pattern MIXED_SCRIPT_SPACE = Pattern.compile(
            "(?<=\\p{IsLatin})\\s+(?=\\p{IsHan})|(?<=\\p{IsHan})\\s+(?=\\p{IsLatin})",
            Pattern.UNICODE_CHARACTER_CLASS);

    public record Point(int x, int z) {}

    public record Named(int id, String name) {
        public Named {
            if (id <= 0) throw new IllegalArgumentException("候选需要正整数编号");
            name = name == null ? "" : name;
        }
    }

    /** point 来自本轮原话经棋盘校验的坐标、标点或照片锚点，-1 表示未知天数。 */
    public record Context(int cityId, int armyId, int polityId, long mailId, Point point,
            List<Named> cities, List<Named> polities, long currentDay, int capitalId) {
        public Context {
            cities = cities.stream().filter(entry -> !entry.name().isBlank()).toList();
            polities = polities.stream().filter(entry -> !entry.name().isBlank()).toList();
            if (cityId < 0 || armyId < 0 || polityId < 0 || mailId < 0 || capitalId < 0 || currentDay < -1) {
                throw new IllegalArgumentException("冻结编号或天数无效");
            }
        }

        public Context(int cityId, int armyId, int polityId, long mailId, Point point,
                List<Named> cities, List<Named> polities, long currentDay) {
            this(cityId, armyId, polityId, mailId, point, cities, polities, currentDay, 0);
        }
    }

    public record Bound(FunctionIntent intent, int cityId, int armyId, int polityId, long mailId,
            Point point, int whenDay, int whenTroops) {}

    private FunctionIntentBinding() {}

    public static Optional<Bound> bind(FunctionIntent intent, String words, Context context) {
        if (intent == null || context == null || words == null || words.isBlank()) return Optional.empty();
        try {
            return Optional.of(bindRequired(intent, words, context));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private static Bound bindRequired(FunctionIntent intent, String words, Context context) {
        String target = intent.argument("target");
        Point point = switch (target) {
            case "point" -> point(words, context.point());
            default -> null;
        };
        boolean mineQuery = intent.tool().equals("query") && intent.argument("topic").equals("mine");
        boolean usesLocation = switch (intent.tool()) {
            case "settle", "civic", "sequence" -> true;
            default -> mineQuery;
        };
        if (point == null && usesLocation && (mineQuery && context.point() != null
                || COORDINATES.matcher(normalize(words)).find())) {
            throw new IllegalArgumentException("原话所指的坐标未绑定");
        }
        int city = intent.tool().equals("policy") ? policyCity(words, context, target) : switch (target) {
            case "city" -> selected(words, context.cities(), context.cityId());
            case "named_city" -> required(named(words, context.cities()).orElse(0));
            case "capital" -> selected(words, context.cities(), context.capitalId());
            default -> 0;
        };
        int polity = switch (target) {
            case "polity" -> selected(words, context.polities(), context.polityId());
            case "named_polity" -> required(named(words, context.polities()).orElse(0));
            default -> 0;
        };
        int army = intent.tool().equals("army") ? armyId(words, context.armyId()) : 0;
        if (target.equals("army")) required(army);
        long mail = target.equals("mail") ? context.mailId() : 0;
        if (target.equals("mail") && mail == 0) throw new IllegalArgumentException("当前信件未固定");
        RealmDirective.Timing timing = timing(intent, words, context.currentDay());
        return new Bound(intent, city, army, polity, mail, point, timing.day(), timing.troops());
    }

    private static RealmDirective.Timing timing(FunctionIntent intent, String words, long day) {
        String when = intent.argument("when");
        if (when.isEmpty()) {
            // 民生顺序由 CivicOrders 核对原话中的两段动作和交粮依赖。
            if (intent.writes() && !intent.tool().equals("sequence") && RealmDirective.hasTiming(words)) {
                throw new IllegalArgumentException("这个动作没有可用的执行条件");
            }
            return new RealmDirective.Timing(0, 0, words);
        }
        RealmDirective.Timing timing = RealmDirective.timing(words, day);
        String actual = timing.day() > 0 ? (timing.troops() > 0 ? "both" : "day")
                : (timing.troops() > 0 ? "troops" : "now");
        if (!actual.equals(when)) throw new IllegalArgumentException("执行条件和原话不符");
        return timing;
    }

    private static Point point(String words, Point frozen) {
        Objects.requireNonNull(words);
        if (frozen == null) throw new IllegalArgumentException("没有可用的标点或坐标");
        var match = COORDINATES.matcher(normalize(words));
        while (match.find()) {
            int offset = match.group(1) == null ? 3 : 1;
            var explicit = new Point(Integer.parseInt(match.group(offset)), Integer.parseInt(match.group(offset + 1)));
            if (!frozen.equals(explicit)) throw new IllegalArgumentException("冻结地点和原话坐标不符");
        }
        return frozen;
    }

    private static int armyId(String words, int selectedId) {
        var mention = ARMY_ID.matcher(normalize(words));
        int explicit = 0;
        while (mention.find()) {
            String number = mention.group(1) == null ? mention.group(2) : mention.group(1);
            int id;
            try {
                id = required(Math.toIntExact(RealmDirective.timingNumber(number)));
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("军队编号超出范围", ex);
            }
            if (explicit != 0 && id != explicit) throw new IllegalArgumentException("原话指定了多支部队");
            explicit = id;
        }
        return explicit == 0 ? selectedId : explicit;
    }

    private static int selected(String words, List<Named> candidates, int id) {
        if (named(words, candidates).orElse(id) != id) throw new IllegalArgumentException("点名和选中对象不符");
        return required(id);
    }

    private static OptionalInt named(String words, List<Named> candidates) {
        return named(words, candidates, FunctionIntentBinding::normalize);
    }

    private static int policyCity(String words, Context context, String target) {
        if (target.equals("local")) return 0;
        int number = RealmDirective.explicitCityId(normalize(words));
        int name = named(words, context.cities(), FunctionIntentBinding::cityNameText).orElse(0);
        if (number != 0 && name != 0 && number != name) {
            throw new IllegalArgumentException("城名和编号不符");
        }
        if (target.equals("named_city")) return required(name);
        int explicit = number == 0 ? name : number;
        int selected = target.equals("capital") ? context.capitalId() : context.cityId();
        if (explicit != 0 && selected != 0 && explicit != selected) {
            throw new IllegalArgumentException("原话所指城市和选中对象不符");
        }
        if (target.equals("city") && selected == 0 && explicit != 0
                && context.cities().stream().anyMatch(city -> city.id() == explicit)) return explicit;
        return required(selected);
    }

    private static OptionalInt named(String words, List<Named> candidates, UnaryOperator<String> normalizeName) {
        String text = normalizeName.apply(words);
        int match = 0;
        for (Named candidate : candidates) {
            if (!text.contains(normalizeName.apply(candidate.name()))) continue;
            if (match != 0 && match != candidate.id()) throw new IllegalArgumentException("原话所指对象不唯一");
            match = candidate.id();
        }
        return match == 0 ? OptionalInt.empty() : OptionalInt.of(match);
    }

    private static int required(int id) {
        if (id <= 0) throw new IllegalArgumentException("没有可用的对象编号");
        return id;
    }

    static String cityNameText(String text) {
        return MIXED_SCRIPT_SPACE.matcher(normalize(text)).replaceAll("");
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replace('−', '-');
    }
}
