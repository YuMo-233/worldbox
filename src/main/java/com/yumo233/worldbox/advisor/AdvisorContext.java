package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.Stance;

/**
 * 把一份 {@link SimSnapshot} 折成给 AI 参谋看的「世界上下文」（工单 §2）。
 *
 * <p>每段一行、总量压到 {@link #MAX_CHARS} 字以内：模型每轮都要吃这一整段，
 * 写长了不但贵，还会把真正要看的数字淹掉。所以：</p>
 * <ul>
 *   <li>自己的城最多列 {@value #MAX_CITY_LINES} 座，多的折成「另 N 座：总人口 X 总兵 Y」；</li>
 *   <li>事件只留最近 {@value #MAX_EVENT_LINES} 条；</li>
 *   <li>纯函数，不 import 任何 Minecraft 类，单测直接喂快照。</li>
 * </ul>
 *
 * <p>没有信箱数据：客户端目前没有邮件同步通道，硬编一个「0 封」等于骗模型，所以这一段不写。</p>
 */
public final class AdvisorContext {

    /** 城列表最多列几座。 */
    public static final int MAX_CITY_LINES = 12;
    /** 最近事件最多几条。 */
    public static final int MAX_EVENT_LINES = 10;
    /** 敌方动向最多列几支（别国军队正扑向我的城）。 */
    public static final int MAX_ENEMY_INTENT_LINES = 4;
    /** 最近战况最多回看几场战斗（从快照事件里数）。 */
    public static final int MAX_BATTLE_EVENTS = 10;
    /** 整段上下文最多多少字符。 */
    public static final int MAX_CHARS = 1400;
    /** 连快照都没有（没进世界 / 掉线）时的回话。 */
    public static final String NOT_IN_GAME = "玩家不在对局中";

    /** 有世界、但自己还没落座（沙盘旁观 / 还没建国）时那一句。 */
    public static final String NO_POLITY = "你还没有自己的王国";

    /** 事件文案怎么变人话：客户端用语言文件，单测给个假的。 */
    public interface EventText {
        String of(EventInfo event);
    }

    /** 兜底：语言文件以外的地方（单测 / 服务端）就读 key 和参数。 */
    private static final EventText RAW = event -> {
        List<String> params = event.params();
        return params.isEmpty() ? event.messageKey() : event.messageKey() + " " + String.join(" ", params);
    };

    private AdvisorContext() {}

    static String foodAmount(int food) {
        return food < 0 ? "0（上次日结缺口 " + -(long) food + "）" : Integer.toString(food);
    }

    /** 不带文案替换的版本（单测 / 服务端）。 */
    public static String build(SimSnapshot snapshot, int selfPolityId) {
        return build(snapshot, selfPolityId, RAW);
    }

    public static String build(SimSnapshot snapshot, int selfPolityId, EventText text) {
        if (snapshot == null) {
            return NOT_IN_GAME;
        }
        EventText resolver = text == null ? RAW : text;
        PolityInfo self = polity(snapshot, selfPolityId);
        if (self == null) {
            // 沙盘 / 还没建国：没有「我的城」，但世界本身是看得见的，整段抹掉等于骗模型
            return renderNoPolity(snapshot, resolver);
        }

        List<String> threats = enemyIntentLines(snapshot, self.id());
        String rendered = render(snapshot, self, resolver, threats, MAX_CITY_LINES, MAX_EVENT_LINES);
        if (rendered.length() <= MAX_CHARS) {
            return rendered;
        }
        // 先砍最旧的事件：从少留一条开始试，直到事件全砍。
        int keptEvents = Math.min(MAX_EVENT_LINES, snapshot.events().size());
        while (keptEvents > 0) {
            keptEvents--;
            rendered = render(snapshot, self, resolver, threats, MAX_CITY_LINES, keptEvents);
            if (rendered.length() <= MAX_CHARS) {
                return rendered;
            }
        }
        // 还不够就砍城明细，多出来的并进「另 N 座」折叠行。
        for (int cityLines = MAX_CITY_LINES - 1; cityLines >= 0; cityLines--) {
            rendered = render(snapshot, self, resolver, threats, cityLines, 0);
            if (rendered.length() <= MAX_CHARS) {
                return rendered;
            }
        }
        return clamp(rendered);
    }

    /** 按给定的城明细行数与事件条数拼一次完整上下文。 */
    private static String render(SimSnapshot snapshot, PolityInfo self, EventText resolver,
            List<String> threats, int maxCityLines, int maxEventLines) {
        List<String> lines = new ArrayList<>();

        lines.add("第 " + snapshot.day() + " 天，速度 x" + snapshot.speed()
                + "，阶段 " + SimSnapshot.phaseName(snapshot.phase()));

        List<CityInfo> allCities = snapshot.cities();
        List<CityInfo> cities = citiesOf(snapshot, self.id());
        lines.add("世界：共 " + allCities.size() + " 座城、" + sumPopulation(allCities) + " 人、"
                + snapshot.polities().size() + " 个国；我占 " + cities.size() + " 座、"
                + sumPopulation(cities) + " 人");

        lines.add("我是「" + self.name() + "」(#" + self.id() + ")：" + self.cityCount() + " 城，人口 "
                + sumPopulation(cities) + "，总兵 " + self.totalTroops() + "，粮 " + sumFood(cities));

        int shown = Math.min(cities.size(), maxCityLines);
        for (int i = 0; i < shown; i++) {
            CityInfo c = cities.get(i);
            lines.add("我的城：#" + c.id() + " " + c.name() + " 人口 " + c.population()
                    + " 粮 " + foodAmount(c.food()) + " 兵 " + c.troops()
                    + " 城策 " + CityPolicy.orDefault(CityPolicy.fromId(c.policy())).displayName()
                    + " 墙 " + c.walls());
        }
        if (cities.size() > shown) {
            List<CityInfo> rest = cities.subList(shown, cities.size());
            int pop = 0;
            int troops = 0;
            for (CityInfo c : rest) {
                pop += c.population();
                troops += c.troops();
            }
            lines.add("另 " + rest.size() + " 座：总人口 " + pop + " 总兵 " + troops);
        }

        lines.addAll(threats);
        for (ArmyInfo army : armiesOf(snapshot, self.id())) {
            lines.add(armyLine(snapshot, army));
        }

        String battleLoss = battleLossLine(snapshot, self.id());
        if (battleLoss != null) {
            lines.add(battleLoss);
        }

        for (PolityInfo other : snapshot.polities()) {
            if (other.id() == self.id()) {
                continue;
            }
            lines.add("各国：#" + other.id() + " " + other.name() + "，城 " + other.cityCount()
                    + "，人 " + populationOf(snapshot, other.id())
                    + "，兵 " + other.totalTroops() + " " + stanceText(snapshot, self.id(), other));
        }

        List<EventInfo> events = snapshot.events();
        if (!events.isEmpty() && maxEventLines > 0) {
            int from = Math.max(0, events.size() - maxEventLines);
            for (int i = from; i < events.size(); i++) {
                EventInfo event = events.get(i);
                lines.add("最近事件：[第" + event.day() + "天] " + resolver.of(event));
            }
        }

        return String.join("\n", lines);
    }

    /**
     * 有世界、但自己还没有王国时的上下文（沙盘旁观 / 还没落座 —— 工单 Item 190）。
     *
     * <p>以前这里整段回 {@link #NOT_IN_GAME}，沙盘里参谋就彻底瞎了：明明看得见几十座城、
     * 几个国家在打，模型手里却只有一句「玩家不在对局中」。现在改成照实说：世界合计一行、
     * 一句「你还没有自己的王国」、各国一行、最近事件 —— 查询够了，写操作仍由服务端
     * {@code AiActionService} 的 phase 校验挡住（沙盘不是对局）。</p>
     *
     * <p>没有「我的城 / 在外军队 / 各国态度」三块：这些都要先有自己才能算，编不出来也不编。</p>
     */
    private static String renderNoPolity(SimSnapshot snapshot, EventText resolver) {
        List<String> lines = new ArrayList<>();

        List<CityInfo> allCities = snapshot.cities();
        lines.add("世界：共 " + allCities.size() + " 座城、" + sumPopulation(allCities) + " 人、"
                + snapshot.polities().size() + " 个国");
        lines.add(NO_POLITY);

        for (PolityInfo p : snapshot.polities()) {
            lines.add("各国：#" + p.id() + " " + p.name() + "，城 " + p.cityCount()
                    + "，人 " + populationOf(snapshot, p.id()) + "，兵 " + p.totalTroops());
        }

        List<EventInfo> events = snapshot.events();
        if (!events.isEmpty()) {
            int from = Math.max(0, events.size() - MAX_EVENT_LINES);
            for (int i = from; i < events.size(); i++) {
                EventInfo event = events.get(i);
                lines.add("最近事件：[第" + event.day() + "天] " + resolver.of(event));
            }
        }

        return clamp(String.join("\n", lines));
    }

    /**
     * 世界总览（{@code query_world(scope=world)} 的内容，工单 Item 181）。
     *
     * <p>口径与上下文里那行「世界：共 N 座城、M 人、K 个国」一致，外加总兵力与各国一行
     * （#id 名字、城数、人口、兵力、跟我什么关系）。不折行、不砍事件：模型主动要世界总览
     * 时才调，{@link AdvisorTools#MAX_BULK_REPLY_CHARS} 字装得下十国四十城。</p>
     *
     * <p>兵力取各国 {@code totalTroops()} 之和 —— 与各国那行的「兵」同源，模型把行加起来
     * 就等于合计，不会看出两套数。自己的国家也列一行，标「（我）」。</p>
     *
     * <p>没有自己的王国时（沙盘 / 还没落座）不再回 {@link #NOT_IN_GAME}，直接复用
     * {@link #renderNoPolity} 那一段：世界合计、一句没王国、各国一行、最近事件。</p>
     */
    public static String worldOverview(SimSnapshot snapshot, int selfPolityId) {
        if (snapshot == null) {
            return NOT_IN_GAME;
        }
        PolityInfo self = polity(snapshot, selfPolityId);
        if (self == null) {
            return renderNoPolity(snapshot, RAW);
        }
        List<CityInfo> allCities = snapshot.cities();
        List<CityInfo> myCities = citiesOf(snapshot, selfPolityId);
        int worldTroops = 0;
        for (PolityInfo p : snapshot.polities()) {
            worldTroops += p.totalTroops();
        }

        List<String> lines = new ArrayList<>();
        lines.add("世界总览：共 " + allCities.size() + " 座城、" + sumPopulation(allCities) + " 人、"
                + snapshot.polities().size() + " 个国，总兵 " + worldTroops
                + "；我占 " + myCities.size() + " 座、" + sumPopulation(myCities) + " 人");
        for (PolityInfo p : snapshot.polities()) {
            if (p.id() == selfPolityId) {
                lines.add("各国：#" + p.id() + " " + p.name() + "（我），城 " + p.cityCount()
                        + "，人 " + populationOf(snapshot, p.id()) + "，兵 " + p.totalTroops());
            } else {
                lines.add("各国：#" + p.id() + " " + p.name() + "，城 " + p.cityCount()
                        + "，人 " + populationOf(snapshot, p.id()) + "，兵 " + p.totalTroops()
                        + " " + stanceText(snapshot, selfPolityId, p));
            }
        }
        return String.join("\n", lines);
    }

    /** 某座城的城策（给 {@code query_world} 用）。 */
    public static CityPolicy policyOf(CityInfo city) {
        return CityPolicy.orDefault(CityPolicy.fromId(city == null ? null : city.policy()));
    }

    /**
     * 没有自己的王国时 {@code query_world}（scope=self）该回的那一句人话（工单 Item 190）。
     *
     * <p>scope=self 问的是「我的家底」，而玩家还没建国 —— 这时不能只甩一句
     * {@link #NOT_IN_GAME}（他明明在世界里，看得见城），也不能假装有家底。
     * 所以说清两件事：你现在没王国、世界有多大，再指一下看全局该用哪个参数。</p>
     */
    public static String noPolitySummary(SimSnapshot snapshot) {
        List<CityInfo> allCities = snapshot.cities();
        return NO_POLITY + "，目前世界有 " + allCities.size() + " 座城、"
                + sumPopulation(allCities) + " 人 —— 看全局用 scope=world";
    }

    // ---------------------------------------------------------------- 内部

    private static PolityInfo polity(SimSnapshot snapshot, int id) {
        for (PolityInfo p : snapshot.polities()) {
            if (p.id() == id) {
                return p;
            }
        }
        return null;
    }

    private static List<CityInfo> citiesOf(SimSnapshot snapshot, int polityId) {
        List<CityInfo> out = new ArrayList<>();
        for (CityInfo c : snapshot.cities()) {
            if (c.polityId() == polityId) {
                out.add(c);
            }
        }
        out.sort(Comparator.comparingInt(CityInfo::id));
        return out;
    }

    private static List<ArmyInfo> armiesOf(SimSnapshot snapshot, int polityId) {
        List<ArmyInfo> out = new ArrayList<>();
        for (ArmyInfo a : snapshot.armies()) {
            if (a.polityId() == polityId) {
                out.add(a);
            }
        }
        out.sort(Comparator.comparingInt(ArmyInfo::id));
        return out;
    }

    private static int sumPopulation(List<CityInfo> cities) {
        int total = 0;
        for (CityInfo c : cities) {
            total += c.population();
        }
        return total;
    }

    private static int populationOf(SimSnapshot snapshot, int polityId) {
        int total = 0;
        for (CityInfo c : snapshot.cities()) {
            if (c.polityId() == polityId) {
                total += c.population();
            }
        }
        return total;
    }

    private static int sumFood(List<CityInfo> cities) {
        int total = 0;
        for (CityInfo c : cities) {
            total += Math.max(0, c.food());
        }
        return total;
    }

    /** 「我」跟某个国家现在什么关系。 */
    public static String stanceText(SimSnapshot snapshot, int selfPolityId, PolityInfo other) {
        if (other.allyPolityIds().contains(selfPolityId)) {
            return "同盟";
        }
        StanceInfo pair = stanceBetween(snapshot, selfPolityId, other.id());
        if (pair == null) {
            return "和平";
        }
        return switch (pair.stanceEnum()) {
            case WAR -> "战争中";
            case TRUCE -> "停战中(剩" + pair.daysLeft() + "天)";
            case ALLIANCE -> "同盟";
            case TENSION -> "关系紧张";
            case VASSAL -> "附庸";
            case PEACE -> "和平";
        };
    }

    /** 快照里的两国关系；查不到（和平）返回 null。 */
    public static StanceInfo stanceBetween(SimSnapshot snapshot, int a, int b) {
        for (StanceInfo pair : snapshot.stances()) {
            if ((pair.polityA() == a && pair.polityB() == b) || (pair.polityA() == b && pair.polityB() == a)) {
                return pair;
            }
        }
        return null;
    }

    /** 我打谁 / 谁打我（给 {@code query_world} 用）。 */
    public static Set<Integer> warOpponents(SimSnapshot snapshot, int selfPolityId) {
        Set<Integer> out = new HashSet<>();
        for (StanceInfo pair : snapshot.stances()) {
            if (pair.stanceEnum() != Stance.WAR) {
                continue;
            }
            if (pair.polityA() == selfPolityId) {
                out.add(pair.polityB());
            } else if (pair.polityB() == selfPolityId) {
                out.add(pair.polityA());
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 军队段：坐标 / 距离 / 敌方动向 / 战况

    /**
     * 一支在外军队的一行：编号、兵力、坐标、目标城（名字 / 坐标 / 距离 / 预计天数）、是否在行军。
     *
     * <p>坐标、目标城、行军状态都直接取快照；距离是切比雪夫距离、天数按快照里的行军速度向上取整 ——
     * 快照里找不到目标城（数据缺失 / 城已不在）就只报编号，不编距离。没有目标 = 驻守。</p>
     */
    private static String armyLine(SimSnapshot snapshot, ArmyInfo army) {
        StringBuilder sb = new StringBuilder();
        sb.append("在外军队：#").append(army.id()).append(" 兵力 ").append(army.strength())
                .append(" 在 (").append(army.x()).append(",").append(army.z()).append(")");
        if (army.targetCityId() <= 0) {
            sb.append(" 驻守");
            return sb.toString();
        }
        sb.append(" 前往 #").append(army.targetCityId());
        CityInfo target = cityById(snapshot, army.targetCityId());
        if (target != null) {
            sb.append("「").append(target.name()).append("」(")
                    .append(target.x()).append(",").append(target.z()).append(")")
                    .append(marchTail(snapshot, army, target));
        }
        if (!army.marching()) {
            sb.append("（已停下）");
        }
        return sb.toString();
    }

    /**
     * 敌方动向：别国的军队正扑向我的城 —— 快照里有谁在打我就照实说，不猜意图。
     * 最多 {@value #MAX_ENEMY_INTENT_LINES} 行；没有这种军队就一行不出。
     */
    private static List<String> enemyIntentLines(SimSnapshot snapshot, int selfPolityId) {
        record Incoming(ArmyInfo army, CityInfo target, int days) {}
        List<Incoming> arrivals = new ArrayList<>();
        Map<Integer, CityInfo> own = new HashMap<>();
        Map<Integer, Long> totals = new HashMap<>();
        for (CityInfo c : snapshot.cities()) {
            if (c.polityId() == selfPolityId) {
                own.put(c.id(), c);
            }
        }
        for (ArmyInfo army : snapshot.armies()) {
            CityInfo target = own.get(army.targetCityId());
            if (army.polityId() == selfPolityId || army.strength() <= 0 || !army.marching() || target == null) {
                continue;
            }
            arrivals.add(new Incoming(army, target, travelDays(snapshot, army, target)));
            totals.merge(target.id(), (long) army.strength(), Long::sum);
        }
        // 快照按编号排序。先报最早接敌的部队，同日先报强军，守城情报计入截断的其他来军。
        arrivals.sort(Comparator.comparingInt(Incoming::days)
                .thenComparing(Comparator.comparingInt((Incoming a) -> a.army().strength()).reversed())
                .thenComparingInt(a -> a.army().id()));
        List<String> lines = new ArrayList<>();
        for (Incoming incoming : arrivals) {
            if (lines.size() >= MAX_ENEMY_INTENT_LINES) {
                break;
            }
            ArmyInfo army = incoming.army();
            CityInfo target = incoming.target();
            PolityInfo owner = polity(snapshot, army.polityId());
            String ownerName = owner == null ? "未知王国" : owner.name();
            Long total = totals.remove(target.id());
            String defense = total == null ? "" : "。该城来军共 " + total + " 兵，守军 "
                    + target.troops() + "，城墙 " + target.walls() + " 级";
            lines.add("敌方动向：#" + army.id() + " 兵力 " + army.strength() + "（" + ownerName + " #"
                    + army.polityId() + "）正扑我的城 #" + target.id() + "「" + target.name() + "」"
                    + marchTail(snapshot, army, target) + defense);
        }
        return lines;
    }

    /**
     * 最近战况：从快照里的战斗事件算我方 / 敌方战损；一场都没有就回 {@code null}（不编）。
     *
     * <p>只认快照 {@code events()} 里 {@link SimEventKind#BATTLE} 的事件 —— 服务端结算战斗时发的那条，
     * params 依次是攻方损失、守方损失、是否夺城。战争累计战损（WarState）不上网络快照，客户端拿不到，
     * 所以这里按最近 {@value #MAX_BATTLE_EVENTS} 场战斗数 —— 有就算，没有就不说。</p>
     */
    private static String battleLossLine(SimSnapshot snapshot, int selfPolityId) {
        List<EventInfo> events = snapshot.events();
        int from = Math.max(0, events.size() - MAX_BATTLE_EVENTS);
        int battles = 0;
        int selfLoss = 0;
        int enemyLoss = 0;
        for (int i = events.size() - 1; i >= from; i--) {
            EventInfo event = events.get(i);
            boolean involved = event.polityId() == selfPolityId || event.otherPolityId() == selfPolityId;
            if (event.eventKind() != SimEventKind.BATTLE || !involved) {
                continue;
            }
            List<String> params = event.params();
            if (params == null || params.size() < 2) {
                continue;
            }
            int attackerLoss;
            int defenderLoss;
            try {
                attackerLoss = Integer.parseInt(params.get(0));
                defenderLoss = Integer.parseInt(params.get(1));
            } catch (NumberFormatException e) {
                continue;
            }
            battles++;
            if (event.polityId() == selfPolityId) {
                selfLoss += attackerLoss;
                enemyLoss += defenderLoss;
            } else {
                selfLoss += defenderLoss;
                enemyLoss += attackerLoss;
            }
        }
        if (battles == 0) {
            return null;
        }
        return "最近战况：近 " + battles + " 场战斗，我方损 " + selfLoss + " 兵、敌方损 " + enemyLoss + " 兵";
    }

    /** 从军队当前位置到目标城还要走几天：切比雪夫距离 ÷ 快照行军速度，向上取整。 */
    private static int travelDays(SimSnapshot snapshot, ArmyInfo army, CityInfo target) {
        int speed = Math.max(1, snapshot.marchSpeed());
        int dist = chebyshev(army.x(), army.z(), target.x(), target.z());
        return (dist + speed - 1) / speed;
    }

    /** 距离 + 预计天数那段尾巴（军队行与敌方动向行共用）。 */
    private static String marchTail(SimSnapshot snapshot, ArmyInfo army, CityInfo target) {
        int dist = chebyshev(army.x(), army.z(), target.x(), target.z());
        return " 距 " + dist + " 格 约 " + travelDays(snapshot, army, target) + " 天";
    }

    private static int chebyshev(int x0, int z0, int x1, int z1) {
        return Math.max(Math.abs(x0 - x1), Math.abs(z0 - z1));
    }

    private static CityInfo cityById(SimSnapshot snapshot, int id) {
        for (CityInfo c : snapshot.cities()) {
            if (c.id() == id) {
                return c;
            }
        }
        return null;
    }

    private static String clamp(String text) {
        if (text.length() <= MAX_CHARS) {
            return text;
        }
        return text.substring(0, MAX_CHARS - 1) + "…";
    }
}
