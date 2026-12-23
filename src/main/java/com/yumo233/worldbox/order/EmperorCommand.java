package com.yumo233.worldbox.order;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.advisor.AdvisorMailKind;
import com.yumo233.worldbox.advisor.AdvisorTools;
import com.yumo233.worldbox.advisor.PendingOrders;
import com.yumo233.worldbox.sim.CityPolicy;

/**
 * 给世界下的具体一条命令：{@code kind} + 参数（纯 record），跟线上 {@code AiActionService} 的 kind/args 同形。
 *
 * <p>条件（when_day / when_troops）按 {@link PendingOrders#CONDITION_PREFIX} 的尾巴挂在参数最后一项，
 * 由 {@link #run(AdvisorTools.Backend)} 解出来后照样走 {@link AdvisorTools.Backend} —— 生产实现
 * 就是同一个后端、同一个 PendingOrders / AiActionService，单测塞假后端。</p>
 */
public record EmperorCommand(String kind, List<String> args) {

    public static final String KIND_SET_CITY_POLICY = "set_city_policy";
    public static final String KIND_ORDER_ARMY = "order_army";
    public static final String KIND_SEND_MAIL = "send_mail";
    /** Item 538：改名三件套 + 弃城（都不带条件，也不需要玩家确认闸门）。 */
    public static final String KIND_RENAME_CITY = "rename_city";
    public static final String KIND_RENAME_POLITY = "rename_polity";
    public static final String KIND_SET_CAPITAL = "set_capital";
    public static final String KIND_ABANDON_CITY = "abandon_city";
    public static final String CONFIRMED = "confirmed";

    public EmperorCommand {
        kind = kind == null ? "" : kind;
        args = args == null ? List.of() : List.copyOf(args);
    }

    /** 批量改城策：{@code [城策 id, 城 id..., (when:天:兵)]}。 */
    public static EmperorCommand setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops) {
        List<String> args = new ArrayList<>();
        args.add(policy.id());
        for (Integer id : cityIds) {
            args.add(Integer.toString(id));
        }
        addCondition(args, whenDay, whenTroops);
        return new EmperorCommand(KIND_SET_CITY_POLICY, args);
    }

    /** 调兵：{@code [军队 id, 目标城 id, (when:天:兵)]}；目标城 0 = 原地驻守。 */
    public static EmperorCommand orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops) {
        List<String> args = new ArrayList<>();
        args.add(Integer.toString(armyId));
        args.add(Integer.toString(targetCityId));
        addCondition(args, whenDay, whenTroops);
        return new EmperorCommand(KIND_ORDER_ARMY, args);
    }

    /** 城改名：{@code [城 id, 新名字]}。 */
    public static EmperorCommand renameCity(int cityId, String name) {
        return new EmperorCommand(KIND_RENAME_CITY, List.of(Integer.toString(cityId), name == null ? "" : name));
    }

    /** 国号改名：{@code [新国号]}。 */
    public static EmperorCommand renamePolity(String name) {
        return new EmperorCommand(KIND_RENAME_POLITY, List.of(name == null ? "" : name));
    }

    /** 迁都：{@code [都城 id]}。 */
    public static EmperorCommand setCapital(int cityId) {
        return new EmperorCommand(KIND_SET_CAPITAL, List.of(Integer.toString(cityId)));
    }

    /** 弃城：{@code [城 id]}。 */
    public static EmperorCommand abandonCity(int cityId) {
        return new EmperorCommand(KIND_ABANDON_CITY, List.of(Integer.toString(cityId)));
    }

    /** 发信：{@code [收件国 id, 信种, 正文]}。发信不带条件。 */
    public static EmperorCommand sendMail(int toPolityId, AdvisorMailKind kind, String text) {
        return new EmperorCommand(KIND_SEND_MAIL,
                List.of(Integer.toString(toPolityId), kind.kind(), text == null ? "" : text));
    }

    private static void addCondition(List<String> args, int whenDay, int whenTroops) {
        String tail = PendingOrders.encodeCondition(whenDay, whenTroops);
        if (!tail.isEmpty()) {
            args.add(tail);
        }
    }

    /** 条件尾巴解析结果；没有条件返回 null。确认标记不参与条件解析。 */
    public PendingOrders.Condition condition() {
        return PendingOrders.peekCondition(withoutConfirmed());
    }

    /** 去掉条件尾巴后的纯参数（确认标记同样不算动作参数）。 */
    public List<String> plainArgs() {
        List<String> stripped = withoutConfirmed();
        return condition() == null ? stripped : PendingOrders.argsWithoutCondition(stripped);
    }

    /** 补上确认标记（玩家已点头，照这条令执行；标记在条件尾巴之后，不影响条件解析）。 */
    public EmperorCommand confirmed() {
        List<String> out = new ArrayList<>(args);
        out.add(CONFIRMED);
        return new EmperorCommand(kind, out);
    }

    /** 摘掉确认标记的参数；没有就原样返回。 */
    private List<String> withoutConfirmed() {
        if (!args.contains(CONFIRMED)) {
            return args;
        }
        List<String> out = new ArrayList<>(args);
        out.remove(CONFIRMED);
        return out;
    }

    /** 复盘一行：{@code order_army 7 12 when:0:90}（确认标记不上复盘）。 */
    public String line() {
        List<String> shown = withoutConfirmed();
        return shown.isEmpty() ? kind : kind + " " + String.join(" ", shown);
    }

    /** 走现成 {@link AdvisorTools.Backend} 执行这一条。 */
    public AdvisorTools.Result run(AdvisorTools.Backend backend) {
        if (backend == null) {
            return AdvisorTools.Result.fail("没有后端，这条令发不出去。");
        }
        try {
            List<String> plain = plainArgs();
            PendingOrders.Condition cond = condition();
            int whenDay = cond == null ? 0 : cond.whenDay();
            int whenTroops = cond == null ? 0 : cond.whenTroops();
            // 玩家点头后的令才带 confirmed（Item 495：调兵 / 改城策与宣战同一套闸门）
            boolean confirmed = args.contains(CONFIRMED);
            return switch (kind) {
                case KIND_SET_CITY_POLICY -> {
                    if (plain.size() < 2) {
                        yield AdvisorTools.Result.fail("改城策的参数不全");
                    }
                    CityPolicy policy = CityPolicy.fromId(plain.get(0));
                    if (policy == null) {
                        yield AdvisorTools.Result.fail("不认识的城策：" + plain.get(0));
                    }
                    List<Integer> ids = new ArrayList<>();
                    for (int i = 1; i < plain.size(); i++) {
                        ids.add(Integer.parseInt(plain.get(i)));
                    }
                    yield backend.setCityPolicy(ids, policy, whenDay, whenTroops, confirmed);
                }
                case KIND_ORDER_ARMY -> {
                    if (plain.size() != 2) {
                        yield AdvisorTools.Result.fail("调兵的参数不对");
                    }
                    yield backend.orderArmy(Integer.parseInt(plain.get(0)),
                            Integer.parseInt(plain.get(1)), whenDay, whenTroops, confirmed);
                }
                case KIND_RENAME_CITY -> {
                    if (plain.size() != 2) {
                        yield AdvisorTools.Result.fail("改城名的参数不对");
                    }
                    yield backend.renameCity(Integer.parseInt(plain.get(0)), plain.get(1));
                }
                case KIND_RENAME_POLITY -> {
                    if (plain.size() != 1) {
                        yield AdvisorTools.Result.fail("改国号的参数不对");
                    }
                    yield backend.renamePolity(plain.get(0));
                }
                case KIND_SET_CAPITAL -> {
                    if (plain.size() != 1) {
                        yield AdvisorTools.Result.fail("迁都的参数不对");
                    }
                    yield backend.setCapital(Integer.parseInt(plain.get(0)));
                }
                case KIND_ABANDON_CITY -> {
                    if (plain.size() != 1) {
                        yield AdvisorTools.Result.fail("弃城的参数不对");
                    }
                    yield backend.abandonCity(Integer.parseInt(plain.get(0)));
                }
                case KIND_SEND_MAIL -> {
                    if (plain.size() != 3) {

                        yield AdvisorTools.Result.fail("发信的参数不对");
                    }
                    AdvisorMailKind mailKind = AdvisorMailKind.parse(plain.get(1));
                    if (mailKind == null) {
                        yield AdvisorTools.Result.fail("不认识的信种：" + plain.get(1));
                    }
                    yield backend.sendMail(Integer.parseInt(plain.get(0)), mailKind, plain.get(2), confirmed);
                }
                default -> AdvisorTools.Result.fail("不认识的令：" + kind);
            };
        } catch (RuntimeException e) {
            return AdvisorTools.Result.fail("命令参数不对：" + e.getMessage());
        }
    }
}
