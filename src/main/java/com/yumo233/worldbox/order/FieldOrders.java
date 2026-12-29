package com.yumo233.worldbox.order;

import java.util.List;
import java.util.regex.Pattern;

import com.yumo233.worldbox.advisor.PlanConfirm;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

/** 精确军号的常用军令直接按规则出确认计划，也供聊天入口复用。 */
public final class FieldOrders {
    private static final String DIGITS = "[0-9０-９]+";
    private static final String HAN_DIGITS = "一二三四五六七八九";
    private static final String NUMBER = DIGITS + "|[" + HAN_DIGITS + "]?十[" + HAN_DIGITS + "]?|[" + HAN_DIGITS + "]";
    private static final Pattern ARMY = Pattern.compile("第\\s*(" + NUMBER + ")\\s*(?:军团|军队|军)|"
            + "(?:军队|部队)\\s*[#＃]?\\s*(" + NUMBER + ")");
    private static final Pattern SELECTED_ARMY = Pattern.compile("这支(?:军队|部队)|选中(?:的)?(?:军队|部队)");
    private static final Pattern PREFIX = Pattern.compile("(?:请\\s*)?(?:(?:命令|让|派|叫|把|将)\\s*)?");
    private static final Pattern VERB = Pattern.compile("回撤|撤回|撤军|撤退|回城|回母城|回老家|返回|增援|支援|回援|"
            + "停止|停下|待命|驻守|改道|改去|转向|攻打|进攻");
    private static final Pattern QUESTION = Pattern.compile("[?？]|请问|想问|能否|可否|是否|要不要|可不可以|能不能|该不该|"
            + "是不是|会不会|为什么|为何|怎么|会怎样|好吗|[吗呢][。！!\\s]*$");
    private static final Pattern NEGATED = Pattern.compile("不要|不许|不用|不必|暂不|(?:先)?别\\s*(?:再\\s*)?"
            + "(?:让|派|撤|回|增援|支援|停|驻|改|打|攻|进军|进攻|走|动)");
    private static final Pattern HOME = Pattern.compile("(?:回撤|撤回|撤军|撤退)(?:(?:到|至)?(?:母城|老家|出发城))?"
            + "|(?:回|返回)(?:母城|老家|城)");
    private static final String STAY = "(?:原地)?(?:待命|驻守)";
    private static final Pattern HOLD = Pattern.compile("(?:(?:原地)?停(?:下(?:来)?|止(?:行军|进军|前进|进攻)?)"
            + "(?:\\s*[,，]\\s*" + STAY + ")?|" + STAY + ")");
    private static final Pattern REINFORCE = Pattern.compile("(?:改道\\s*)?(?:增援|支援|回援)\\s*(.*)");
    private static final Pattern REDIRECT = Pattern.compile("(?:改道|改去|转向)\\s*(?:去|至|到|前往)?\\s*(.*)");
    private static final Pattern ATTACK = Pattern.compile("(?:攻打|进攻|打)\\s*(.*)");
    private static final Pattern CITY_ID = Pattern.compile("(?:城\\s*)?[#＃]\\s*(" + DIGITS + ")(?:\\s*号城)?|("
            + DIGITS + ")\\s*号城");

    private FieldOrders() {}

    /** 聊天可照常回答询问，但这一轮不应起草军令。 */
    public static boolean isInquiryOrNegated(String text) {
        return text != null && (QUESTION.matcher(text).find() || NEGATED.matcher(text).find());
    }

    /** 返回 null 时，把输入交给原来的解释器。识别出的咨询和歧义不会生成军令。 */
    public static OrderOutcome interpret(SimSnapshot snapshot, int selfPolityId, String input, PlanGate plans) {
        int selectedArmyId = snapshot != null && snapshot.selectedKind() == SimSnapshot.SELECT_ARMY
                ? snapshot.selectedId() : 0;
        return interpret(snapshot, selfPolityId, input, selectedArmyId, plans);
    }

    public static OrderOutcome interpret(SimSnapshot snapshot, int selfPolityId, String input, int selectedArmyId,
            PlanGate plans) {
        String text = input == null ? "" : input.strip();
        var army = ARMY.matcher(text);
        var selected = SELECTED_ARMY.matcher(text);
        boolean numbered = army.find();
        if (!numbered && !selected.find()) return null;
        var subject = numbered ? army : selected;
        String beforeArmy = text.substring(0, subject.start());
        String afterArmy = text.substring(subject.end());
        String action = afterArmy.replaceFirst("[。！!\\s]+$", "").strip();
        if (action.endsWith("吧")) action = action.substring(0, action.length() - 1).stripTrailing();
        if (action.startsWith("先")) action = action.substring(1).stripLeading();
        if (!VERB.matcher(afterArmy).find() && !VERB.matcher(beforeArmy).find()
                && !HOLD.matcher(action).matches() && !ATTACK.matcher(action).matches()) {
            return null;
        }
        if (isInquiryOrNegated(text)) {
            return reply(OrderOutcome.Status.REFUSED, "这句没有给出明确军令，军队保持当前命令。");
        }
        if (!PREFIX.matcher(beforeArmy).matches() || ARMY.matcher(afterArmy).find()
                || SELECTED_ARMY.matcher(afterArmy).find()) {
            return reply(OrderOutcome.Status.NEED_CLARIFY, "请按军号下令，例如「第2军撤回母城」。");
        }
        int armyId;
        try {
            armyId = numbered ? armyNumber(army.group(1) == null ? army.group(2) : army.group(1)) : selectedArmyId;
        } catch (NumberFormatException e) {
            return reply(OrderOutcome.Status.NEED_CLARIFY, "这个军队编号超出范围，请核对军号。");
        }
        if (!numbered && armyId <= 0) {
            return reply(OrderOutcome.Status.NEED_CLARIFY, "请先选中一支自己的军队，或直接说军号。");
        }
        try {
            var order = resolve(snapshot, selfPolityId, armyId, action);
            return order == null ? reply(OrderOutcome.Status.NEED_CLARIFY,
                    "请每次点明一支军队和一项动作，例如「第2军撤回母城」或「第2军改道去城 #12」。")
                    : confirm(snapshot, order, plans);
        } catch (IllegalArgumentException e) {
            return reply(OrderOutcome.Status.REFUSED, e.getMessage());
        }
    }

    private static PlanConfirm.OrderArmy resolve(SimSnapshot snapshot, int selfPolityId, int armyId, String action) {
        ArmyOrderMode mode;
        int destination = 0;
        if (HOME.matcher(action).matches()) {
            mode = ArmyOrderMode.RETURN_HOME;
        } else if (HOLD.matcher(action).matches()) {
            mode = ArmyOrderMode.HOLD;
        } else {
            var reinforce = REINFORCE.matcher(action);
            var redirect = REDIRECT.matcher(action);
            var attack = ATTACK.matcher(action);
            if (reinforce.matches()) {
                mode = ArmyOrderMode.REINFORCE;
                destination = destination(snapshot, selfPolityId, reinforce.group(1)).id();
            } else if (redirect.matches()) {
                CityInfo city = destination(snapshot, 0, redirect.group(1));
                mode = city.polityId() == selfPolityId ? ArmyOrderMode.REINFORCE : ArmyOrderMode.ATTACK;
                destination = city.id();
            } else if (attack.matches()) {
                mode = ArmyOrderMode.ATTACK;
                destination = destination(snapshot, 0, attack.group(1)).id();
            } else {
                return null;
            }
        }
        return PlanConfirm.OrderArmy.prepare(snapshot, selfPolityId, armyId, destination, 0, 0, mode, 0);
    }

    private static CityInfo destination(SimSnapshot snapshot, int selfPolityId, String raw) {
        if (snapshot == null) throw new IllegalArgumentException("还没进对局，没法下令");
        String name = raw.strip();
        if (name.isEmpty()) throw new IllegalArgumentException("请点明要去的城名或城 #编号");
        var cityId = CITY_ID.matcher(name);
        if (cityId.matches()) {
            int id;
            try {
                id = Integer.parseInt(cityId.group(1) == null ? cityId.group(2) : cityId.group(1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("这个城号超出范围，请核对编号");
            }
            CityInfo city = snapshot.city(id);
            if (city == null) throw new IllegalArgumentException("找不到城 #" + id);
            return city;
        }
        if ((name.startsWith("「") && name.endsWith("」")) || (name.startsWith("“") && name.endsWith("”"))) {
            name = name.substring(1, name.length() - 1).strip();
        }
        var cities = namedCities(snapshot, selfPolityId, name);
        if (cities.isEmpty() && name.endsWith("城")) {
            cities = namedCities(snapshot, selfPolityId, name.substring(0, name.length() - 1));
        }
        if (cities.size() == 1) return cities.getFirst();
        if (cities.isEmpty()) throw new IllegalArgumentException("找不到可调兵的目标城「" + name + "」，请核对城号");
        String ids = String.join("、", cities.stream().map(CityInfo::id).sorted().limit(8).map(id -> "#" + id).toList());
        throw new IllegalArgumentException("有多座城叫「" + name + "」（" + ids + "），请用城号指定一座");
    }

    private static List<CityInfo> namedCities(SimSnapshot snapshot, int selfPolityId, String name) {
        return snapshot.cities().stream().filter(city -> city.name().equals(name))
                .filter(city -> selfPolityId == 0 || city.polityId() == selfPolityId).toList();
    }

    private static int armyNumber(String raw) {
        int ten = raw.indexOf('十');
        if (ten >= 0) {
            int tens = ten == 0 ? 1 : HAN_DIGITS.indexOf(raw.charAt(0)) + 1;
            int ones = raw.length() == ten + 1 ? 0 : HAN_DIGITS.indexOf(raw.charAt(ten + 1)) + 1;
            return 10 * tens + ones;
        }
        if (raw.length() == 1 && HAN_DIGITS.indexOf(raw.charAt(0)) >= 0) {
            return HAN_DIGITS.indexOf(raw.charAt(0)) + 1;
        }
        return Integer.parseInt(raw);
    }

    private static OrderOutcome confirm(SimSnapshot snapshot, PlanConfirm.OrderArmy order, PlanGate plans) {
        var target = new Target.Army(order.armyId());
        var commands = List.of(order.command());
        String step = order.label();
        if (order.targetCityId() != 0) {
            step += "「" + snapshot.city(order.targetCityId()).name() + "」";
        }
        String risk = switch (order.mode()) {
            case HOLD -> "军队会停止当前行军并留在当前位置。";
            case REINFORCE, RETURN_HOME -> "军队会改走这条路线，途中仍可能遭遇敌军。";
            case ATTACK -> "军队会改走这条进攻路线，战果以实际交战为准。";
        };
        plans.submit(new PlanGate.PlanRequest(step, List.of(step), order.situation(snapshot) + risk, commands));
        return new OrderOutcome(OrderOutcome.Status.NEED_CONFIRM, step + "，等待你确认。", target,
                List.of(new Order(Order.Action.ORDER_ARMY, target, 0, 0)), commands, List.of());
    }

    private static OrderOutcome reply(OrderOutcome.Status status, String message) {
        return new OrderOutcome(status, message, null, List.of(), List.of(), List.of());
    }

    /** 正常聊天同样按玩家原话核对军号、动作和目的地，模型不能替歧义句补目标。 */
    public static String toolOrderProblem(SimSnapshot snapshot, int selfPolityId, String text, int selectedArmyId,
            PlanConfirm.OrderArmy proposed) {
        if (isInquiryOrNegated(text)) {
            return "这句话是在咨询或否定动作，请直接回答局势。";
        }
        OrderOutcome explicit = interpret(snapshot, selfPolityId, text, selectedArmyId, PlanGate.NONE);
        if (explicit == null) return null;
        if (explicit.status() != OrderOutcome.Status.NEED_CONFIRM) return explicit.message();
        return explicit.commands().getFirst().equals(proposed.command()) ? null
                : "准备的军令与玩家原话不一致，请核对军号、动作和目标城。";
    }
}
