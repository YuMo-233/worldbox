package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimView;

/**
 * 世界对君主说的一句人话（Item 373 Phase 2A，设计稿 §C.3 ② 与 §F Phase 2）。
 *
 * <p>规则驱动的反应句模板：读一次世界读数（王国声望 / 各城幸福度 / 最近事件），
 * 命中阈值就吐 <b>0 或 1 句</b>中文，一次只来一句，不排队、不带按钮、不带问句。
 * 全程不出网、不碰任何 LLM —— 输入是 {@link SimView} 里的只读数据（或调用方自己拼的
 * {@link Reading}），输出是一个字符串。</p>
 *
 * <p><b>触发规则（写死）</b>：</p>
 * <ul>
 *   <li>冷却：同一会话两次出句的 day 差必须 &ge; {@value #COOLDOWN_DAYS}；差 &lt; 2 不出句（但基线照常更新）；</li>
 *   <li>玩家政体 renown 相对上次读数变化 &ge; {@value #RENOWN_STEP}（涨或跌）；</li>
 *   <li>任一城市 happiness 跨线：&lt;{@value #UNREST_LINE} 变 &ge;30＝民怨缓和，
 *       &ge;30 变 &lt;30＝民怨起；&lt;{@value #CONTENT_LINE} 变 &ge;70＝民喜，&ge;70 变 &lt;70＝民喜退；</li>
 *   <li>最近事件（比上次读数新、且牵涉玩家政体）里有 {@link SimEventKind} 的
 *       {@code BATTLE}（胜仗/败仗）、{@code CITY_CAPTURED}（城陷/得城）、
 *       {@code WAR_DECLARED}（被宣战/宣战）、{@code ALLIANCE_FORMED}（结盟）、
 *       {@code WAR_ENDED}（和约）。</li>
 * </ul>
 *
 * <p>多个候选同时命中时取权重最大的那条，只出 1 句（权重见 {@link #weightOf}）。</p>
 *
 * <p>纯 Java：不依赖游戏层或模型库的任何类，单测直接喂读数。</p>
 */
public final class WorldVoice {

    /** 冷却：两次出句的 day 差至少这么多天。 */
    public static final int COOLDOWN_DAYS = 2;
    /** 声望（renown）相对上次读数变化达到这个数才算候选。 */
    public static final int RENOWN_STEP = 5;
    /** 民怨线：happiness 跨过 30 算民怨起 / 民怨缓和。 */
    public static final int UNREST_LINE = 30;
    /** 民喜线：happiness 跨过 70 算民喜 / 民喜退。 */
    public static final int CONTENT_LINE = 70;
    /** 从 {@link SimView#recentEvents(int)} 一次读多少条最近事件。 */
    public static final int RECENT_EVENTS = 12;

    /** 一句话说的是哪一类事。每个类目都至少有一条模板。 */
    public enum Kind {
        /** 我方城陷落（败仗里重的那一档）。 */
        CITY_LOST,
        /** 我军攻下一城。 */
        CITY_TAKEN,
        /** 别国对我国宣战。 */
        WAR_DECLARED,
        /** 我国向别国宣战。 */
        WAR_SENT,
        /** 和约 / 停战。 */
        WAR_ENDED,
        /** 结盟。 */
        ALLIANCE_FORMED,
        /** 胜仗（战斗结算我方占优）。 */
        VICTORY,
        /** 败仗（战斗结算我方失利）。 */
        DEFEAT,
        /** 声望涨。 */
        RENOWN_UP,
        /** 声望跌。 */
        RENOWN_DOWN,
        /** 民怨起（happiness 从 &ge;30 掉到 &lt;30）。 */
        UNREST,
        /** 民怨缓和（happiness 从 &lt;30 回到 &ge;30）。 */
        UNREST_EASED,
        /** 民喜（happiness 从 &lt;70 升到 &ge;70）。 */
        JOY,
        /** 民喜退（happiness 从 &ge;70 掉到 &lt;70）。 */
        JOY_FADED
    }

    /** 一个王国的一帧只读读数。 */
    public record PolityRead(int id, String name, int renown) {
        public PolityRead {
            name = name == null ? "" : name;
        }
    }

    /** 一座城的一帧只读读数（happiness 0..100）。 */
    public record CityRead(int id, int polityId, String name, int happiness) {
        public CityRead {
            name = name == null ? "" : name;
        }
    }

    /**
     * 一条最近事件的只读读数。
     *
     * @param day           发生当天
     * @param kind          事件种类（{@link SimEventKind} 原名）
     * @param polityId      主方王国 id（攻方 / 宣战方）
     * @param otherPolityId 次方王国 id（守方 / 被宣战方）
     * @param params        事件参数（{@link SimEvent#params()} 转成字符串）
     */
    public record EventRead(long day, SimEventKind kind, int polityId, int otherPolityId,
                            List<String> params) {
        public EventRead {
            kind = java.util.Objects.requireNonNull(kind, "kind");
            params = params == null ? List.of() : List.copyOf(params);
        }
    }

    /** 一帧世界读数（某一天的只读快照）。 */
    public record Reading(long day, int selfPolityId, List<PolityRead> polities,
                          List<CityRead> cities, List<EventRead> events) {
        public Reading {
            polities = polities == null ? List.of() : List.copyOf(polities);
            cities = cities == null ? List.of() : List.copyOf(cities);
            events = events == null ? List.of() : List.copyOf(events);
        }
    }

    /** 候选：类别 + 填句用的真实名字（name 是句子的主角，other 是第二个名字，可为空串）。 */
    private record Candidate(Kind kind, String name, String other) {}

    /** 句库：每个类目两条模板，%s 按 {@link #argsOf} 的顺序填真实城名 / 国名。 */
    private static final Map<Kind, List<String>> TEMPLATES = buildTemplates();

    private static Map<Kind, List<String>> buildTemplates() {
        Map<Kind, List<String>> m = new LinkedHashMap<>();
        m.put(Kind.CITY_LOST, List.of(
                "「%s」陷落了，%s的旗子插上了城头。",
                "%s没能守住，%s的兵已经进了城。"));
        m.put(Kind.CITY_TAKEN, List.of(
                "我军攻下了「%s」，%s的旗子倒下了。",
                "%s城门已开，%s那边丢了这座城。"));
        m.put(Kind.WAR_DECLARED, List.of(
                "%s递来了战书，说要同我国开战。",
                "%s翻脸了，边关传来开战的消息。"));
        m.put(Kind.WAR_SENT, List.of(
                "我国向%s递了战书，刀兵就此起了。",
                "给%s的战书已经送出，边关要动兵了。"));
        m.put(Kind.WAR_ENDED, List.of(
                "我国同%s罢了兵，边关暂且安稳下来。",
                "%s那边收了兵，仗总算停了下来。"));
        m.put(Kind.ALLIANCE_FORMED, List.of(
                "我国同%s结了盟，从此互为臂膀。",
                "%s派使臣来盟誓，两国从此站在一处。"));
        m.put(Kind.VICTORY, List.of(
                "同%s这一仗打赢了，军中上下欢声雷动。",
                "同%s这一仗打赢了，边关百姓自发放起了灯。"));
        m.put(Kind.DEFEAT, List.of(
                "同%s这一仗没打赢，回来的将士少了许多。",
                "%s那边来势太猛，这一仗我军失利了。"));
        m.put(Kind.RENOWN_UP, List.of(
                "陛下的声望涨了，%s的名号如今列国都高看一眼。",
                "列国都在传%s的名号，陛下的声望高了。"));
        m.put(Kind.RENOWN_DOWN, List.of(
                "陛下的声望跌了，%s的名号在列国跟前淡了几分。",
                "外头议论声多了，%s的声望落了下来。"));
        m.put(Kind.UNREST, List.of(
                "%s的百姓怨声渐起，市集冷清了不少。",
                "%s城里人心浮动，街巷间怨言多了起来。"));
        m.put(Kind.UNREST_EASED, List.of(
                "%s的民怨缓和下来，市集又有了人声。",
                "%s城里的怨气散了些，街头又见行人。"));
        m.put(Kind.JOY, List.of(
                "%s的百姓喜上眉梢，城里处处透着喜气。",
                "%s城里张灯结彩，百姓脸上都是喜色。"));
        m.put(Kind.JOY_FADED, List.of(
                "%s的喜气淡了，百姓脸上又添了愁容。",
                "%s城里的笑声少了，人心也不如先前。"));
        return Map.copyOf(m);
    }

    /** 句库里的模板（只读）。 */
    public static List<String> templateTexts(Kind kind) {
        List<String> list = TEMPLATES.get(kind);
        return list == null ? List.of() : list;
    }

    /** 句库里全部模板的条数（≥ 8）。 */
    public static int templateCount() {
        int n = 0;
        for (List<String> list : TEMPLATES.values()) {
            n += list.size();
        }
        return n;
    }

    /** 候选权重：大的优先。同一帧多个候选只出最重的那一条。 */
    static int weightOf(Kind kind) {
        return switch (kind) {
            case CITY_LOST -> 100;
            case CITY_TAKEN -> 95;
            case WAR_DECLARED -> 90;
            case WAR_SENT -> 88;
            case DEFEAT -> 85;
            case VICTORY -> 80;
            case WAR_ENDED -> 70;
            case ALLIANCE_FORMED -> 65;
            case RENOWN_DOWN -> 60;
            case RENOWN_UP -> 58;
            case UNREST -> 50;
            case JOY -> 48;
            case UNREST_EASED -> 45;
            case JOY_FADED -> 38;
        };
    }

    /** 上一帧读数：声望 / 幸福度 / 事件的比较基线。 */
    private Reading last;
    /** 本会话有没有出过句；没出过就不受冷却约束。 */
    private boolean spoke;
    /** 上次出句的 day。 */
    private long lastSpokeDay;

    /**
     * 喂一帧世界读数，返回这次该说的一句（不说就是空）。
     *
     * <p>第一帧只记基线不出句；之后每帧都更新基线（冷却期里吞掉的变化不再补说）。</p>
     */
    public Optional<String> onReading(Reading now) {
        if (now == null) {
            return Optional.empty();
        }
        Reading prev = last;
        last = now;
        if (prev == null) {
            return Optional.empty();
        }
        Candidate best = pick(prev, now);
        if (best == null) {
            return Optional.empty();
        }
        if (spoke && now.day() - lastSpokeDay < COOLDOWN_DAYS) {
            return Optional.empty();
        }
        spoke = true;
        lastSpokeDay = now.day();
        return Optional.of(lineFor(best, now.day()));
    }

    /** 直接从只读视图读一帧（最近事件读 {@value #RECENT_EVENTS} 条）。 */
    public Optional<String> onReading(SimView view, int selfPolityId) {
        return onReading(read(view, selfPolityId));
    }

    /** 把 {@link SimView} 的只读数据折成一帧 {@link Reading}；{@code view} 为空返回 {@code null}。 */
    public static Reading read(SimView view, int selfPolityId) {
        if (view == null) {
            return null;
        }
        List<PolityRead> polities = new ArrayList<>();
        for (Polity p : view.polities()) {
            polities.add(new PolityRead(p.id, p.name, p.renown));
        }
        List<CityRead> cities = new ArrayList<>();
        for (City c : view.cities()) {
            cities.add(new CityRead(c.id, c.polityId, c.name, c.happiness));
        }
        List<EventRead> events = new ArrayList<>();
        for (SimEvent e : view.recentEvents(RECENT_EVENTS)) {
            Object[] raw = e.params();
            List<String> params = new ArrayList<>(raw.length);
            for (Object o : raw) {
                params.add(String.valueOf(o));
            }
            events.add(new EventRead(e.day(), e.kind(), e.polityId(), e.otherPolityId(), params));
        }
        return new Reading(view.day(), selfPolityId, polities, cities, events);
    }

    /** 把某一类事的模板按名字填成一句（{@code variant} 决定用该类的第几条模板）。 */
    static String format(Kind kind, int variant, String name, String other) {
        List<String> list = templateTexts(kind);
        String tpl = list.get(Math.floorMod(variant, list.size()));
        String[] args = argsOf(kind, name, other);
        return String.format(tpl, (Object[]) args);
    }

    /** 模板占位符对应的实参：城名 / 国名全都来自读数。 */
    private static String[] argsOf(Kind kind, String name, String other) {
        return switch (kind) {
            case CITY_LOST, CITY_TAKEN -> new String[] {name, other};
            case WAR_DECLARED, WAR_SENT, WAR_ENDED, ALLIANCE_FORMED,
                 VICTORY, DEFEAT, RENOWN_UP, RENOWN_DOWN,
                 UNREST, UNREST_EASED, JOY, JOY_FADED -> new String[] {name};
        };
    }

    private String lineFor(Candidate c, long day) {
        int variant = Math.floorMod((int) (day * 31L) + c.name().hashCode() * 7 + c.other().hashCode(),
                templateTexts(c.kind()).size());
        return format(c.kind(), variant, c.name(), c.other());
    }

    private static Candidate pick(Reading prev, Reading now) {
        Candidate best = null;
        best = heavier(best, fromEvents(prev, now));
        best = heavier(best, fromRenown(prev, now));
        best = heavier(best, fromHappiness(prev, now));
        return best;
    }

    private static Candidate heavier(Candidate a, Candidate b) {
        if (b == null) {
            return a;
        }
        if (a == null) {
            return b;
        }
        return weightOf(b.kind()) > weightOf(a.kind()) ? b : a;
    }

    private static Candidate fromRenown(Reading prev, Reading now) {
        int self = now.selfPolityId();
        if (self == 0) {
            return null;
        }
        PolityRead before = polity(prev, self);
        PolityRead after = polity(now, self);
        if (before == null || after == null || after.name().isBlank()) {
            return null;
        }
        int delta = after.renown() - before.renown();
        if (delta >= RENOWN_STEP) {
            return new Candidate(Kind.RENOWN_UP, after.name(), "");
        }
        if (delta <= -RENOWN_STEP) {
            return new Candidate(Kind.RENOWN_DOWN, after.name(), "");
        }
        return null;
    }

    /** 任一城市 happiness 跨过 30 / 70 的线。 */
    private static Candidate fromHappiness(Reading prev, Reading now) {
        Map<Integer, Integer> before = new HashMap<>();
        for (CityRead c : prev.cities()) {
            before.put(c.id(), c.happiness());
        }
        Candidate best = null;
        for (CityRead c : now.cities()) {
            Integer old = before.get(c.id());
            if (old == null || c.name().isBlank()) {
                continue;
            }
            int was = old;
            int is = c.happiness();
            if (was < UNREST_LINE && is >= UNREST_LINE) {
                best = heavier(best, new Candidate(Kind.UNREST_EASED, c.name(), ""));
            } else if (was >= UNREST_LINE && is < UNREST_LINE) {
                best = heavier(best, new Candidate(Kind.UNREST, c.name(), ""));
            }
            if (was < CONTENT_LINE && is >= CONTENT_LINE) {
                best = heavier(best, new Candidate(Kind.JOY, c.name(), ""));
            } else if (was >= CONTENT_LINE && is < CONTENT_LINE) {
                best = heavier(best, new Candidate(Kind.JOY_FADED, c.name(), ""));
            }
        }
        return best;
    }

    /** 比上次读数新、且牵涉玩家政体的最近事件。 */
    private static Candidate fromEvents(Reading prev, Reading now) {
        if (now.selfPolityId() == 0) {
            return null;
        }
        Candidate best = null;
        for (EventRead e : now.events()) {
            if (e.day() <= prev.day() || e.day() > now.day()) {
                continue;
            }
            best = heavier(best, fromEvent(e, now));
        }
        return best;
    }

    private static Candidate fromEvent(EventRead e, Reading now) {
        int self = now.selfPolityId();
        int a = e.polityId();
        int b = e.otherPolityId();
        if (a != self && b != self) {
            return null;
        }
        switch (e.kind()) {
            case CITY_CAPTURED: {
                String city = param(e, 0);
                if (city.isBlank()) {
                    return null;
                }
                if (b == self) {
                    // 我方是守方：城陷
                    String enemy = polityName(now, a);
                    return enemy.isBlank() ? null : new Candidate(Kind.CITY_LOST, city, enemy);
                }
                // 我方是攻方：得城
                String enemy = polityName(now, b);
                return enemy.isBlank() ? null : new Candidate(Kind.CITY_TAKEN, city, enemy);
            }
            case WAR_DECLARED: {
                if (b == self) {
                    String enemy = polityName(now, a);
                    return enemy.isBlank() ? null : new Candidate(Kind.WAR_DECLARED, enemy, "");
                }
                String enemy = polityName(now, b);
                return enemy.isBlank() ? null : new Candidate(Kind.WAR_SENT, enemy, "");
            }
            case ALLIANCE_FORMED: {
                String other = polityName(now, a == self ? b : a);
                return other.isBlank() ? null : new Candidate(Kind.ALLIANCE_FORMED, other, "");
            }
            case WAR_ENDED: {
                String other = polityName(now, a == self ? b : a);
                return other.isBlank() ? null : new Candidate(Kind.WAR_ENDED, other, "");
            }
            case BATTLE: {
                int attackerLosses = intParam(e, 0);
                int defenderLosses = intParam(e, 1);
                boolean captured = "1".equals(param(e, 2));
                // 破城算攻方赢；没破城就看谁伤亡小，攻方没占便宜算守方守住。
                int winner = captured ? a : (attackerLosses < defenderLosses ? a : b);
                String enemy = polityName(now, a == self ? b : a);
                if (enemy.isBlank()) {
                    return null;
                }
                return winner == self
                        ? new Candidate(Kind.VICTORY, enemy, "")
                        : new Candidate(Kind.DEFEAT, enemy, "");
            }
            default:
                return null;
        }
    }

    private static PolityRead polity(Reading r, int id) {
        for (PolityRead p : r.polities()) {
            if (p.id() == id) {
                return p;
            }
        }
        return null;
    }

    private static String polityName(Reading r, int id) {
        PolityRead p = polity(r, id);
        return p == null ? "" : p.name().trim();
    }

    private static String param(EventRead e, int index) {
        List<String> params = e.params();
        return index >= 0 && index < params.size() && params.get(index) != null
                ? params.get(index).trim() : "";
    }

    private static int intParam(EventRead e, int index) {
        String raw = param(e, index);
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
