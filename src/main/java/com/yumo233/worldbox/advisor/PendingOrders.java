package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimView;

/**
 * 带条件的待办（Item 103 第 ⑥ 条）。
 *
 * <p>玩家说「等第 30 天再出兵」「兵攒够 60 再打」时，工具把动作记在这里、不立刻执行；
 * 每个模拟日结之后由 {@link #tickDay} 检查一次条件，满足了才交给执行器。</p>
 *
 * <p><b>只在内存里</b>：按玩家 UUID 分组，不写存档。换了一个 {@link SimControl}（对局重建）时整队清空，
 * 不会把上一局的条件命令带进下一局；{@code SimHost} 在重置 / 停服时也会显式 {@link #clear()}。</p>
 *
 * <p>只认两种条件：不早于第 {@code whenDay} 天、城里的兵 ≥ {@code whenTroops}。两个都给就同时满足才动；
 * {@code whenDay=0} 表示不限日期，{@code whenTroops=0} 表示不限兵力。</p>
 *
 * <p>求值顺序固定：先查命令还在不在（城没了 / 易主了 / 军队没了就丢弃），再看日期，最后看兵力。
 * 兵力条件从 {@code whenDay} 当天（没给日期就从下单当天）算起，{@value #EXPIRE_DAYS} 天内没满足就过期丢弃。</p>
 */
public final class PendingOrders {

    /** 兵数条件最多等多少天，从 whenDay 当天（没给就按下单当天）算起。 */
    public static final int EXPIRE_DAYS = 60;

    /** 网络参数里的条件尾巴前缀，格式 {@code when:<绝对天>:<最少兵>}。 */
    public static final String CONDITION_PREFIX = "when:";

    /** 按玩家分组；同一个玩家的命令按登记顺序执行。只在服务端主线程读写。 */
    private static final Map<UUID, List<Order>> ORDERS = new LinkedHashMap<>();

    /** 当前这队命令属于哪个沙盘；换了对局就整队作废。 */
    private static SimControl boundSim;

    private PendingOrders() {}

    /** 一条命令的两个条件（0 = 不限）。 */
    public record Condition(int whenDay, int whenTroops) {
        public boolean none() {
            return whenDay <= 0 && whenTroops <= 0;
        }
    }

    /** 执行器的回话：成功 / 失败都给玩家看一句人话。 */
    public record Outcome(boolean ok, String message) {
        public static Outcome ok(String message) {
            return new Outcome(true, message);
        }

        public static Outcome fail(String message) {
            return new Outcome(false, message);
        }
    }

    /** 日结后要告诉玩家的一句话（执行了 / 作废了 / 过期了）。 */
    public record Notice(UUID playerId, String message) {}

    /** 到点命令的执行口；成功返回 {@link Outcome#ok}，失败返回原因。 */
    @FunctionalInterface
    public interface Executor {
        Outcome execute(SimControl sim, Order order);
    }

    /** 一条排上队的命令。参数里已经去掉条件尾巴，执行时照普通动作走。 */
    public static final class Order {
        private final UUID playerId;
        private final int polityId;
        private final String kind;
        private final List<String> args;
        private final int whenDay;
        private final int whenTroops;
        private final long orderDay;
        private final long expireDay;
        private final String label;
        private final boolean everyCity;
        private final ArmyDirective army;

        Order(UUID playerId, int polityId, String kind, List<String> args, int whenDay, int whenTroops,
                long orderDay, long expireDay, String label, boolean everyCity, ArmyDirective army) {
            this.playerId = playerId;
            this.polityId = polityId;
            this.kind = kind;
            this.args = List.copyOf(args);
            this.whenDay = whenDay;
            this.whenTroops = whenTroops;
            this.orderDay = orderDay;
            this.expireDay = expireDay;
            this.label = label;
            this.everyCity = everyCity;
            this.army = army;
        }

        public UUID playerId() {
            return playerId;
        }

        public int polityId() {
            return polityId;
        }

        public String kind() {
            return kind;
        }

        public List<String> args() {
            return args;
        }

        public int whenDay() {
            return whenDay;
        }

        public int whenTroops() {
            return whenTroops;
        }

        public long orderDay() {
            return orderDay;
        }

        public long expireDay() {
            return expireDay;
        }

        /** 人话动作，如「出兵打「北岭堡」」。 */
        public String label() {
            return label;
        }

        /** 兵数条件是不是要每座城都达标（批量改城策时为真）。 */
        public boolean everyCity() {
            return everyCity;
        }
    }

    // ---------------------------------------------------------------- 参数尾巴

    /**
     * 从动作参数的最后一项认出条件；没有条件返回 {@code null}。
     *
     * @throws IllegalArgumentException 尾巴以 {@value #CONDITION_PREFIX} 开头但格式不对
     */
    public static Condition peekCondition(List<String> args) {
        if (args == null || args.isEmpty()) {
            return null;
        }
        String last = args.get(args.size() - 1);
        if (last == null || !last.startsWith(CONDITION_PREFIX)) {
            return null;
        }
        String[] parts = last.substring(CONDITION_PREFIX.length()).split(":", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("条件参数得是 when:<天>:<兵>，收到「" + last + "」");
        }
        return new Condition(nonNegative(parts[0], "when_day"), nonNegative(parts[1], "when_troops"));
    }

    /** 去掉最后那项条件尾巴。 */
    public static List<String> argsWithoutCondition(List<String> args) {
        return args.subList(0, args.size() - 1);
    }

    /** 编码条件尾巴；两个条件都不限时返回空串（调用方别往参数里塞）。 */
    public static String encodeCondition(int whenDay, int whenTroops) {
        if (whenDay <= 0 && whenTroops <= 0) {
            return "";
        }
        return CONDITION_PREFIX + Math.max(0, whenDay) + ":" + Math.max(0, whenTroops);
    }

    // ---------------------------------------------------------------- 登记

    /**
     * 把一条带条件的命令记下来，返回给玩家／模型看的人话。
     *
     * <p>只登记，不执行。参数必须已经通过 {@link AiActionService} 的合法性校验（城 / 军队还是自己的）。</p>
     *
     * @param everyCity 批量改城策时为 {@code true}，兵数条件要求每座城都达标
     */
    public static String schedule(SimControl sim, UUID playerId, int polityId, String kind, List<String> args,
            Condition condition, String label, boolean everyCity) {
        if (sim == null || playerId == null) {
            throw new IllegalArgumentException("带条件的命令得绑定玩家和对局");
        }
        if (condition == null || condition.none()) {
            throw new IllegalArgumentException("这条命令没有条件，应该立刻执行");
        }
        ArmyDirective army = null;
        if (AiActionService.KIND_ORDER_ARMY.equals(kind)) {
            army = ArmyDirective.parse(sim, polityId, args);
            if (label == null || label.isBlank()) {
                label = army.label(sim);
            }
        }
        bind(sim);
        long orderDay = sim.day();
        long anchor = Math.max(condition.whenDay(), orderDay);
        Order order = new Order(playerId, polityId, kind, args, condition.whenDay(), condition.whenTroops(),
                orderDay, anchor + EXPIRE_DAYS, label == null || label.isBlank() ? kind : label, everyCity, army);
        ORDERS.computeIfAbsent(playerId, id -> new ArrayList<>()).add(order);
        return "已记下：" + conditionText(order) + (order.whenTroops() > 0 ? " " : "") + "时"
                + order.label() + "。早于条件不会动。";
    }

    // ---------------------------------------------------------------- 日结求值

    /**
     * 每推进一天调一次。丢掉不该再等的命令，执行到点的命令，返回要告诉玩家的话。
     *
     * <p>顺序：核身份（城 / 军队还在不在、还是不是这个玩家的）→ 看日期 → 看兵力 → 过期。
     * 下单当天的日结不判（要求的是「从下一个日结起」），所以同一日重复调用也不会提前动手。</p>
     */
    public static List<Notice> tickDay(SimControl sim, Executor executor) {
        if (sim == null) {
            return List.of();
        }
        if (boundSim != sim) {
            ORDERS.clear();
            boundSim = sim;
        }
        if (ORDERS.isEmpty()) {
            return List.of();
        }
        List<Notice> notices = new ArrayList<>();
        Iterator<Map.Entry<UUID, List<Order>>> players = ORDERS.entrySet().iterator();
        while (players.hasNext()) {
            Map.Entry<UUID, List<Order>> entry = players.next();
            UUID playerId = entry.getKey();
            Iterator<Order> it = entry.getValue().iterator();
            while (it.hasNext()) {
                Order order = it.next();
                String problem = subjectProblem(sim, order);
                if (problem != null) {
                    it.remove();
                    notices.add(new Notice(playerId, "这条命令作废（" + order.label() + "）：" + problem + "。"));
                    continue;
                }
                if (sim.day() <= order.orderDay()) {
                    continue;
                }
                if (order.whenDay() > 0 && sim.day() < order.whenDay()) {
                    continue;
                }
                int troops = subjectTroops(sim, order);
                if (order.whenTroops() > 0 && troops < order.whenTroops()) {
                    if (sim.day() >= order.expireDay()) {
                        it.remove();
                        notices.add(new Notice(playerId, "等了 " + EXPIRE_DAYS + " 天，"
                                + expireText(order, troops) + "，这条命令作废（" + order.label() + "）。"));
                    }
                    continue;
                }
                it.remove();
                Outcome outcome;
                try {
                    outcome = executor == null ? null : executor.execute(sim, order);
                } catch (RuntimeException e) {
                    outcome = Outcome.fail(e.getMessage() == null ? "执行时发生异常" : e.getMessage());
                }
                if (outcome != null && outcome.ok()) {
                    String done = outcome.message() == null || outcome.message().isBlank()
                            ? order.label()
                            : outcome.message();
                    notices.add(new Notice(playerId, "条件到了，已执行：" + done));
                } else {
                    String reason = outcome == null || outcome.message() == null || outcome.message().isBlank()
                            ? "没有收到执行回执，请核对战况" : outcome.message();
                    notices.add(new Notice(playerId, "这条命令没执行成（" + order.label() + "）：" + reason + "。"));
                }
            }
            if (entry.getValue().isEmpty()) {
                players.remove();
            }
        }
        return notices;
    }

    // ---------------------------------------------------------------- 身份与条件

    /** 命令指向的城 / 军队现在还对不对得上；返回问题描述，{@code null} 表示没问题。 */
    private static String subjectProblem(SimControl sim, Order order) {
        if (order.army != null) {
            if (sim.playerPolityId(order.playerId().toString()) != order.polityId()) {
                return "你已不再指挥这个王国";
            }
            String problem = order.army.problem(sim, order.polityId());
            if (problem != null) {
                return problem;
            }
            Army army = sim.army(order.army.armyId());
            City home = sim.city(army.homeCityId);
            if (home == null || home.polityId != order.polityId()) {
                return "老家城 #" + army.homeCityId + " 已失守或不在了，请重新下令";
            }
            return null;
        }
        if (AiActionService.KIND_SET_CITY_POLICY.equals(order.kind())) {
            return policyProblem(sim, order);
        }
        return "不认识的动作：" + order.kind();
    }

    private static String policyProblem(SimView sim, Order order) {
        for (int i = 1; i < order.args().size(); i++) {
            Integer cityId = idAt(order.args(), i);
            if (cityId == null) {
                return "城参数坏了";
            }
            City city = sim.city(cityId);
            if (city == null) {
                return "城 #" + cityId + " 已经不在了";
            }
            if (city.polityId != order.polityId()) {
                return "城「" + city.name + "」已经不是你的了";
            }
        }
        return null;
    }

    /** 兵数条件看的数：调兵看老家城驻军，批量改城策看最少的那个。 */
    private static int subjectTroops(SimView sim, Order order) {
        if (AiActionService.KIND_ORDER_ARMY.equals(order.kind())) {
            Integer armyId = idAt(order.args(), 0);
            Army army = armyId == null ? null : sim.army(armyId);
            City home = army == null ? null : sim.city(army.homeCityId);
            return home == null ? 0 : home.troops;
        }
        int min = Integer.MAX_VALUE;
        for (int i = 1; i < order.args().size(); i++) {
            Integer cityId = idAt(order.args(), i);
            City city = cityId == null ? null : sim.city(cityId);
            if (city != null) {
                min = Math.min(min, city.troops);
            }
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    private static String conditionText(Order order) {
        if (order.whenDay() > 0 && order.whenTroops() > 0) {
            return "第 " + order.whenDay() + " 天且" + troopWord(order) + "兵≥" + order.whenTroops();
        }
        if (order.whenDay() > 0) {
            return "第 " + order.whenDay() + " 天";
        }
        return troopWord(order) + "兵≥" + order.whenTroops();
    }

    private static String expireText(Order order, int current) {
        if ("每座城".equals(troopWord(order))) {
            return "每座城的兵还不到 " + order.whenTroops() + "（现在最少 " + current + "）";
        }
        return "城里的兵还不到 " + order.whenTroops() + "（现在 " + current + "）";
    }

    /** 只有真批量（两座城以上）才说「每座城」，单城说「城里」更像人话。 */
    private static String troopWord(Order order) {
        return order.everyCity() && order.args().size() > 2 ? "每座城" : "城里";
    }

    // ---------------------------------------------------------------- 生命周期

    /** 对局重建 / 停服时清空（不写存档）。 */
    public static void clear() {
        ORDERS.clear();
        boundSim = null;
    }

    /** 等待中的命令条数（给测试和调试看）。 */
    public static int pendingCount() {
        int total = 0;
        for (List<Order> orders : ORDERS.values()) {
            total += orders.size();
        }
        return total;
    }

    /** 某个玩家等待中的命令条数。 */
    public static int pendingCount(UUID playerId) {
        List<Order> orders = ORDERS.get(playerId);
        return orders == null ? 0 : orders.size();
    }

    // ---------------------------------------------------------------- 小工具

    private static void bind(SimControl sim) {
        if (boundSim != sim) {
            ORDERS.clear();
            boundSim = sim;
        }
    }

    private static Integer idAt(List<String> args, int index) {
        if (args == null || index < 0 || index >= args.size() || args.get(index) == null) {
            return null;
        }
        try {
            return Integer.parseInt(args.get(index).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int nonNegative(String raw, String field) {
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 0) {
                throw new IllegalArgumentException(field + " 不能是负数，收到 " + value);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " 得是整数，收到「" + raw + "」");
        }
    }
}
