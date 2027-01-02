package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.yumo233.worldbox.sim.AttackOrderResult;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.Stance;

/** 玩家明令只从已验证玩家归属的服务端入口进入，并在模拟主线程执行。 */
public final class PlayerDiplomacy {
    private static final Pattern NON_ORDER = Pattern.compile(
            "[？?]|(?:^|[，,；;。\\s])(?:如果|假如|假设|要是|能否|能不能|可不可以|是否|要不要|该不该|该怎么|如何|怎么|为什么|先不|先别|暂不|不要|别|不必|不想|不用|禁止|取消)|"
                    + "(?:吗|啥意思|怎么样|如何|好不好|对不对|行不行|可行性|有什么后果|会怎样)$");
    private static final Pattern ORDER_PREFIX = Pattern.compile(
            "^(?:(?:军师|那就|那便|那我们就|我决定|决定|我想要|我想|我要|我们要|咱们|我们|请|你帮我|替我|帮我|给我|麻烦你|麻烦|马上|现在|立刻|立即|直接|下令|派兵去|派兵|正式|务必|赶紧|去)\\s*[，,：:]?\\s*)+");
    private static final Pattern ORDER_END = Pattern.compile("(?:吧|一下)?[。！!\\s]*$");
    private static final Pattern BREAK = Pattern.compile("[，,；;。！!、\r\n]");
    private static final Pattern DECLARE = Pattern.compile(
            "(?:(?:向|对|跟|和|与)\\s*(.+?)\\s*(?:正式)?(?:宣战|开战)|(?:宣战|开战)(?:\\s*(?:对|向)?\\s*(.+))?)");
    private static final Pattern ALLIANCE = Pattern.compile(
            "(?:(?:跟|和|与|同|找|向|邀请)\\s*(.+?)\\s*(?:结(?:个|成同)?盟|缔结盟约|签订盟约|组建联盟)|(?:派人去|给|向)\\s*(.+?)\\s*(?:发结盟邀请|送结盟信|递结盟信|提出结盟)|(?:结盟|邀请结盟|发结盟邀请)(?:\\s*(.+))?)");
    private static final Pattern VASSAL = Pattern.compile(
            "(?:(?:要求|让|要|命令|叫|逼)\\s*(.+?)\\s*(?:(?:向(?:我们|我方|我国|我))?(?:称臣|臣服|归顺|归降)|(?:成为|做|当)(?:我们|我方|我国|我)?(?:的)?附庸(?:国)?)|(?:收|把)\\s*(.+?)\\s*(?:为|收为|当作)附庸(?:国)?|(?:要求附庸|收附庸)(?:\\s*(.+))?)");
    private static final Pattern ATTACK = Pattern.compile(
            "(?:(?:攻打|进攻|攻下|攻占|攻取|拿下|打下|打掉|打过去|攻城|打)(?:\\s*(.+?))?|(?:把|将)\\s*(.+?)\\s*(?:打下来|攻下来|攻下|拿下))");
    private static final Pattern POLITY_REFERENCE = Pattern.compile("(?:这|那)(?:个)?(?:王国|国家|国)|(?:选中|所选)(?:的)?(?:王国|国家)|对方|他们");
    private static final Pattern CITY_REFERENCE = Pattern.compile("(?:这|那)(?:座|个)?(?:城池|城市|城)|(?:选中|所选)(?:的)?(?:城池|城市|城)");
    private static final Pattern ANY_CITY = Pattern.compile(
            "(?:随便|任意)?(?:一座|一个|一|个)(?:城池|城市|城)");
    private static final Pattern ANY_CITY_OF_POLITY = Pattern.compile(
            "(.+?)的?(?:随便|任意)?(?:一座|一个|一|个)(?:城池|城市|城)");
    private static final Pattern ANY_POLITY = Pattern.compile(
            "(?:随便|任意)?(?:(?:选|挑|找)(?:一)?个|(?:一)?个(?:别的)?(?:王国|国家|国))");
    private static final Pattern ANY_CHOICE = Pattern.compile(
            "(?:随便|任意)?(?:选|挑|找)(?:一)?(?:个|座)");
    private static final Pattern NON_CITY_TARGET = Pattern.compile(
            "(?:猎|(?:几|一|两|三|[0-9]+)[只头条].*|(?:点|些|一点|一些)?野味|采石场|伐木场|猎场|.*(?:矿点|矿山|矿脉|矿坑|野怪|野兽|牲畜))");
    private static final Pattern QUOTED = Pattern.compile("(?:「(.+)」|『(.+)』|“(.+)”|\"(.+)\")");

    private static final Pattern LETTER = Pattern.compile("(?:给|向|致|让人给|派人去|派人向|派人告诉)([^，,。！!？?]{1,22}?)(?:写|递|送|发)(?:一)?(?:封)?(?:国书|信件?|邀请)[，,]?(.+)");
    private static final Pattern PLEDGE = Pattern.compile("(?:请|劝|劝说|要求|说服|让|命令|叫|逼|要)(.{1,24}?)(?:向(?:我们|我方|我国|我|咱们))?(?:称臣|臣服|归顺|投降|奉(?:我们|我|我国|咱们)为宗主|(?:成为|做|当)(?:咱们|我们|我方|我国|我)?的?附庸国?)(?:[，,]信里就写.+)?");
    private static final Pattern MARCH = Pattern.compile("(?:让|叫)(?:咱们|我们|我方)?(?:城里|城中|国内)?的?(?:兵|士兵|军队|部队)(?:出发|出城)?[，,]?(?:去)?(?:打|攻打|攻占|进攻|拿下)([^，,。！!？?]+)");

    static boolean requestsSubmission(String text) {
        return text != null && text.matches(".*(?:附庸|称臣|奉.{0,4}为宗主|臣服|归顺).*" );
    }

    private static final Pattern DETACHMENT = Pattern.compile("(?:从|让|由)([^，,。]{1,24}?)派(?:出)?([0-9零一两二三四五六七八九十百千]+)(?:个|名)?(?:兵|士兵|人)(?:去)?(?:进攻|攻打|打)([^，,。！!？?]+)(?:[，,](?:其余|剩下的)人?留守)?");

    private static final Pattern ENVOY = Pattern.compile(
            "(?:派|差)(?:一)?(?:个|位|名)?(?:人|使者|使臣)(?:去|到)([^，,。！？!?]{1,18}?)(?:问问|问一下|谈谈)[，,]?(?:看看?)?"
            + "(?:他们|对方|人家)?(?:愿不愿意|肯不肯|愿否)(?:(?:和|跟|向|与)(?:咱们|我们|我方|我国|我))?(结个?盟|称臣|归顺|臣服)");

    private PlayerDiplomacy() {}

    private static final Pattern DECISION = Pattern.compile("(?:回信告诉|接受|同意)([^，,。！!？?]{1,20}?)(?:的结盟(?:请求|来信|邀请|信)|[，,]我同意和他们结盟)[。！!]*");

    public static boolean matches(String words) {
        return words != null && (DECISION.matcher(words.strip()).matches() || parse(words) != null);
    }

    static boolean makesEnvoyRequest(String words) {
        String text = ORDER_END.matcher(words.strip()).replaceFirst("");
        return (LETTER.matcher(text).matches() || ENVOY.matcher(text).matches()) && parse(words) != null;
    }

    /** 只核对对外发出的请求，来信不能当成对方已接受。 */
    static String report(SimControl sim, int self, String words) {
        boolean all = words.contains("结盟") || words.contains("盟友") || words.contains("结个盟");
        boolean sub = requestsSubmission(words);
        var names = sim.polities().stream().filter(p -> p.id != self && words.contains(p.name)).toList();
        if (names.size() > 1)
            return "提到了多个国家，请说清要查哪一个。";
        var answers = new java.util.ArrayList<String>();
        var outbox = sim.outbox(self);
        for (var other : sim.polities()) {
            if (other.id == self || !names.isEmpty() && !names.contains(other)) continue;
            if (all && sim.stance(self, other.id) == Stance.ALLIANCE) answers.add(other.name + "已和我们结盟。");
            else if (sub && other.vassalOf == self) answers.add(other.name + "已成为我们的附庸。");
            else {
                var sent = outbox.stream().filter(m -> m.toPolityId == other.id
                        && (all && m.type == MailType.ALLIANCE || sub && m.type == MailType.VASSAL)).findFirst();
                if (sent.isPresent()) {
                    var letter = sent.get();
                    answers.add("发给" + other.name + "的" + letter.type.label() + "信" + letter.status.label()
                            + "，目前尚无这项关系。");
                }
            }
        }
        return answers.isEmpty() ? "没有查到对应的盟约、附庸关系或发出的请求。" : String.join("", answers);
    }

    static String job(String words) {
        if (DECISION.matcher(words.strip()).matches()) return "接受结盟";
        Order order = parse(words);
        if (order == null) return "";
        return switch (order.type()) {
            case DECLARE -> "宣战";
            case ALLIANCE -> "结盟";
            case VASSAL -> "要求附庸";
            case ATTACK -> "攻城";
        };
    }

    public static boolean needsConfirmation(String words) {
        Order order = parse(words);
        return order != null && (order.type() == Kind.DECLARE || order.type() == Kind.ATTACK);
    }

    public static String run(SimControl sim, int self, String words, int selectedCityId) {
        var decision = DECISION.matcher(words.strip());
        if (decision.matches()) {
            var senders = findPolities(sim, decision.group(1), null);
            if (senders.size() != 1) throw new IllegalArgumentException("请说清要答复哪个王国。");
            int sender = senders.getFirst().id;
            if (sim.stance(self, sender) == Stance.ALLIANCE) return "两国已结盟。";
            var requests = sim.inbox(self).stream().filter(m -> m.pending() && m.type == MailType.ALLIANCE
                    && m.fromPolityId == sender).toList();
            if (requests.size() != 1) throw new IllegalArgumentException("没找到这个国家唯一待答的结盟邀请。可以先看看信箱。");
            var result = sim.respondMail(requests.getFirst().id, self, com.yumo233.worldbox.sim.MailStatus.ACCEPTED, null);
            if (!result.ok()) throw new IllegalArgumentException(result.message());
            return result.message();
        }
        Order order = parse(words);
        if (order == null) {
            throw new IllegalArgumentException("请直接说清你想办哪件外交或军事行动。");
        }
        if (self <= 0 || sim.polity(self) == null) {
            throw new IllegalArgumentException("请先加入一个王国，再下令。");
        }
        if (sim.ending() != null) {
            throw new IllegalArgumentException("本局已经结束，请在新的一局下令。");
        }
        City selected = selectedCityId > 0 ? sim.city(selectedCityId) : null;
        if (order.type() == Kind.ATTACK) {
            return attack(sim, self, order, selected);
        }
        List<Polity> targets = ANY_POLITY.matcher(order.target()).matches()
                ? sim.polities().stream().filter(polity -> polity.id != self).toList()
                : findPolities(sim, order.target(), selected);
        if (targets.size() != 1) {
            throw new IllegalArgumentException(targets.isEmpty()
                    ? "请说清一个目标王国的名字，或选中它的一座城并说“这个王国”。"
                    : "请从这些王国里指定一个：" + targets.stream()
                            .map(polity -> polity.name + "（#" + polity.id + "）").collect(Collectors.joining("、"))
                            + "。也可以选中目标王国的一座城，再说“这个王国”。");
        }
        Polity target = targets.getFirst();
        if (target.id == self) {
            throw new IllegalArgumentException("你选的是自己王国，请指定另一个王国。");
        }
        return send(sim, self, target, order.type());
    }

    private static String send(SimControl sim, int self, Polity target, Kind type) {
        if (type == Kind.DECLARE) {
            Stance stance = sim.stance(self, target.id);
            if (stance == Stance.TRUCE || sim.isInTruce(self, target.id)) {
                throw new IllegalArgumentException("双方仍在停战期，期满才能宣战。");
            }
            if (stance == Stance.ALLIANCE) {
                throw new IllegalArgumentException("双方还是盟友，须先解除盟约才能宣战。");
            }
        }
        SimControl.MailResult result = sim.sendMail(self, target.id, type.mail, "");
        if (!result.ok()) {
            String reason = result.message();
            if (reason.startsWith("声望不够")) {
                reason += "。请等声望达到要求后再下令。";
            }
            throw new IllegalArgumentException(reason);
        }
        return switch (type) {
            case ALLIANCE -> "结盟邀请已送给" + target.name + "，等对方答复。";
            case VASSAL -> "已向" + target.name + "提出称臣要求，等对方答复。";
            case DECLARE -> result.message();
            case ATTACK -> throw new IllegalArgumentException("攻城军令不能当外交信发送");
        };
    }

    private static String attack(SimControl sim, int self, Order order, City selected) {
        String name = order.target();
        List<City> cities;
        if (CITY_REFERENCE.matcher(name).matches()) {
            cities = selected == null ? List.of() : List.of(selected);
        } else {
            cities = sim.cities().stream().filter(city -> namesCity(sim, city, name)).toList();
            if (cities.isEmpty()) {
                cities = cityChoices(sim, self, name);
            }
        }
        if (cities.size() != 1) {
            throw new IllegalArgumentException(cities.isEmpty()
                    ? "请说清要攻打哪座城，或在地图上选中目标城并说“攻打这座城”。"
                    : "请从这些城里指定一座：" + cities.stream()
                            .map(city -> cityChoiceLabel(sim, city)).collect(Collectors.joining("、"))
                            + "。也可以选中目标城再说“攻打这座城”。");
        }
        City target = cities.getFirst();
        if (target.polityId == self) {
            throw new IllegalArgumentException(target.name + "是自己的城，请指定别国的城。");
        }
        AttackOrderResult result;
        if (order.home() != null) {
            var homes = sim.cities().stream().filter(c -> c.polityId == self && namesCity(sim, c, order.home())).toList();
            if (homes.size() != 1) throw new IllegalArgumentException("请指定一座本国城市出兵。");
            try {
                result = sim.orderDetachment(self, homes.getFirst().id, target.id,
                        Math.toIntExact(RealmDirective.timingNumber(order.troops())));
            } catch (ArithmeticException | NumberFormatException invalid) {
                throw new IllegalArgumentException("请核对出兵人数。");
            }
        } else result = sim.orderPolityAttack(self, target.polityId, target.id);
        if (!result.success()) {
            throw new IllegalArgumentException(result.reason());
        }
        if (result.queued()) {
            String start = result.declaredWar() ? "已宣战，" : "双方正在备战，";
            return start + "攻打" + result.targetCityName() + "的军令已排好。第 "
                    + result.warStartDay() + " 天正式开战后，会再核对情况，条件允许就出兵。";
        }
        return "已从" + result.sourceCityName() + "派出 " + result.strength() + " 名士兵，正前往"
                + result.targetCityName() + "。";
    }

    private static List<Polity> findPolities(SimControl sim, String name, City selected) {
        if (POLITY_REFERENCE.matcher(name).matches()) {
            Polity owner = selected == null ? null : sim.polity(selected.polityId);
            return owner == null ? List.of() : List.of(owner);
        }
        return sim.polities().stream().filter(polity -> polity.name.equalsIgnoreCase(name)
                || name.equals("#" + polity.id)).toList();
    }

    private static boolean namesCity(SimControl sim, City city, String name) {
        if (city.name.equalsIgnoreCase(name) || name.equals("#" + city.id)) {
            return true;
        }
        Polity owner = sim.polity(city.polityId);
        String shortName = city.name.replaceFirst("[0-9]+$", "");
        return !shortName.isEmpty() && shortName.equalsIgnoreCase(name) || owner != null
                && ((owner.name + "的" + city.name).equalsIgnoreCase(name)
                || (owner.name + "的" + shortName).equalsIgnoreCase(name));
    }

    private static List<City> cityChoices(SimControl sim, int self, String name) {
        if (ANY_CHOICE.matcher(name).matches() || ANY_CITY.matcher(name).matches()) {
            return sim.cities().stream().filter(city -> city.polityId != self).toList();
        }
        Matcher one = ANY_CITY_OF_POLITY.matcher(name);
        if (!one.matches()) {
            return List.of();
        }
        String owner = one.group(1);
        return sim.cities().stream().filter(city -> {
            Polity polity = sim.polity(city.polityId);
            return city.polityId != self && polity != null && polity.name.equalsIgnoreCase(owner);
        }).toList();
    }

    private static String cityChoiceLabel(SimControl sim, City city) {
        Polity owner = sim.polity(city.polityId);
        return (owner == null ? "" : owner.name + "的") + city.name + "（#" + city.id + "）";
    }

    private static Order parse(String words) {
        if (words == null || words.length() > 256) {
            return null;
        }
        String raw = words.strip().replaceFirst("[。！!]+$", "");
        if (raw.matches(".*(?:[?？]|如果|暂缓|不要|先别|拒绝|不让|先不|不要再|先等等|不想|算了|能否|能不能|怎么样|会怎样|可以吗|该不该|怎么|为什么|是否|考虑|只拟|先拟|草拟|起草|先写|别发|之后再|以后再).*")) return null;
        raw = ORDER_END.matcher(raw).replaceFirst("");
        var sendInvitation = Pattern.compile("(?:嗯[，,]?)?(?:就)?把结盟的?信(?:送|发|递)给([^，,。！!？?]{1,20})").matcher(raw);
        if (sendInvitation.matches()) return new Order(Kind.ALLIANCE, sendInvitation.group(1));
        var envoy = ENVOY.matcher(raw);
        if (envoy.matches()) return new Order(envoy.group(2).startsWith("结") ? Kind.ALLIANCE : Kind.VASSAL, envoy.group(1));
        var letter = LETTER.matcher(raw);
        if (letter.matches()) {
            String body = letter.group(2);
            if (body.replace("愿不愿意", "愿否").replace("肯不肯", "愿否").matches(".*(?:无意|不愿|不会|无法|不再|拒绝|解除|不肯|别|先不|不结盟|我们向|我方向|咱们向|我们愿意称臣|咱们愿意称臣|我方愿意称臣|只写|先拟|不发|不要发).*")) return null;
            if (body.contains("结盟") && !requestsSubmission(body)) return new Order(Kind.ALLIANCE, letter.group(1));
            if (!body.contains("结盟") && requestsSubmission(body)) return new Order(Kind.VASSAL, letter.group(1));
        }
        var pledge = PLEDGE.matcher(raw);
        if (pledge.matches()) return new Order(Kind.VASSAL, pledge.group(1));
        var force = DETACHMENT.matcher(raw);
        if (force.matches()) return new Order(Kind.ATTACK, force.group(3), force.group(1), force.group(2));
        var march = MARCH.matcher(raw);
        if (march.matches() && !NON_CITY_TARGET.matcher(march.group(1)).matches()) return new Order(Kind.ATTACK, march.group(1));
        String text = ORDER_PREFIX.matcher(words.strip()).replaceFirst("");
        text = text.replaceFirst("[，,。](?:按|根据)(?:实际|真实)?回执(?:告诉我|汇报|回复我)[。！!]*$", "");
        text = ORDER_END.matcher(text).replaceFirst("");
        text = text.replaceFirst("[，,](?:你)?(?:帮我|替我)?(?:去)?(?:(?:跟|和)(?:他们|对方))?(?:谈谈|谈一下|谈一谈|联系一下|说一声|派人去问问他们|派人去谈谈)$", "");
        if (NON_ORDER.matcher(text).find()) {
            return null;
        }
        for (Kind kind : Kind.values()) {
            var shape = kind.pattern.matcher(text);
            if (shape.matches()) {
                String target = firstGroup(shape);
                var separator = BREAK.matcher(target);
                if (separator.find()) {
                    return kind == Kind.ATTACK && NON_CITY_TARGET.matcher(target.substring(0, separator.start()).strip()).matches()
                            ? null : new Order(kind, "");
                }
                var quoted = QUOTED.matcher(target);
                if (quoted.matches()) {
                    target = firstGroup(quoted);
                } else if (kind == Kind.ATTACK && NON_CITY_TARGET.matcher(target).matches()) {
                    return null;
                }
                return new Order(kind, target);
            }
        }
        return null;
    }

    private static String firstGroup(Matcher shape) {
        for (int i = 1; i <= shape.groupCount(); i++) {
            String target = shape.group(i);
            if (target != null) {
                return target.strip();
            }
        }
        return "";
    }

    private record Order(Kind type, String target, String home, String troops) {
        Order(Kind type, String target) { this(type, target, null, null); }
    }

    private enum Kind {
        DECLARE(PlayerDiplomacy.DECLARE, MailType.DECLARE_WAR),
        ALLIANCE(PlayerDiplomacy.ALLIANCE, MailType.ALLIANCE),
        VASSAL(PlayerDiplomacy.VASSAL, MailType.VASSAL),
        ATTACK(PlayerDiplomacy.ATTACK, null);

        final Pattern pattern;
        final MailType mail;

        Kind(Pattern pattern, MailType mail) {
            this.pattern = pattern;
            this.mail = mail;
        }
    }
}
