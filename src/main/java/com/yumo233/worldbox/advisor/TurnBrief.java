package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 每轮只取明确提及的城或地图选中项。编号属于城、军队或王国，不能串用。 */
final class TurnBrief {
    private static final Pattern CITY = Pattern.compile(
            "(?:城(?:市)?|city(?:_id)?)\\s*[:：=]?\\s*[#＃]?\\s*([0-9]+)|[#＃]?([0-9]+)\\s*号城",
            Pattern.CASE_INSENSITIVE);

    private TurnBrief() {}

    static String describe(SimSnapshot snapshot, int self, String message, int kind, int selectedId) {
        if (snapshot == null) return "";
        String ask = message == null ? "" : message;
        Matcher id = CITY.matcher(ask);
        if (id.find()) {
            try {
                int city = Integer.parseInt(id.group(1) != null ? id.group(1) : id.group(2));
                return detail(snapshot, self, city);
            } catch (NumberFormatException ignored) {
                return "城市编号超出范围，请玩家核对。";
            }
        }
        CityInfo named = null;
        for (CityInfo c : snapshot.cities()) {
            if (c.name() == null || c.name().isBlank() || !ask.contains(c.name())) continue;
            if (named != null) return "提及了多个同名或不同的城，请逐一用城市编号查询。";
            named = c;
        }
        if (named != null) return detail(snapshot, self, named.id());
        if (ask.contains("首都") && snapshot.polity(self) != null) {
            return detail(snapshot, self, snapshot.polity(self).capitalCityId());
        }
        if (kind == SimSnapshot.SELECT_CITY && selectedId > 0) return detail(snapshot, self, selectedId);
        if (kind == SimSnapshot.SELECT_ARMY && selectedId > 0) {
            var army = snapshot.army(selectedId);
            if (army == null) return "所选军队已不在地图上。";
            return "所选军队 #" + army.id() + "，王国 #" + army.polityId() + "，兵力 " + army.strength()
                    + (army.marching() ? "，行军目标城 #" + army.targetCityId() : "，驻扎中") + "。";
        }
        return FieldBrief.describe(snapshot, self, "overview", 0);
    }

    private static String detail(SimSnapshot snapshot, int self, int id) {
        CityInfo c = snapshot.city(id);
        if (c == null || id <= 0) return "未找到城市 #" + id + "，请核实编号。";
        var owner = snapshot.polity(c.polityId());
        String affiliation = owner == null ? "王国 #" + c.polityId() : owner.name() + "（王国 #" + owner.id() + "）";
        return "城 #" + id + " 属于" + affiliation + "。" + FieldBrief.describe(snapshot, self, "city", id)
                + (c.polityId() == self ? escortBrief(c.troops()) : "");
    }

    private static final Pattern ASSUMED_TROOPS = Pattern.compile("(?:守军|驻军)([0-9]{1,7})(?:名|人|个)?|([0-9]{1,7})(?:名|人|个)?(?:守军|驻军)");

    private static Integer assumedTroops(String words) {
        if (words == null || !(words.contains("假设") || words.contains("假如"))
                || !(words.contains("开拓队") || words.contains("分城"))) return null;
        Matcher count = ASSUMED_TROOPS.matcher(words.replace(" ", ""));
        if (!count.find()) return null;
        int troops = Integer.parseInt(count.group(1) == null ? count.group(2) : count.group(1));
        return count.find() ? null : troops;
    }

    private static final Pattern REMAINING = Pattern.compile(
            "(?:最多|至多|还剩|剩下|仅剩)[^0-9。，；]{0,6}([0-9]{1,7})(?:[-—~～至到]([0-9]{1,7}))?(?:名|人|个)?(?:守军|驻军|守城|留守)");

    static String verifyReply(String question, String reply) {
        String checked = AdvisorTurn.verifyUnconfirmed(reply);
        Integer troops = assumedTroops(question);
        if (!checked.equals(reply) || troops == null || !question.contains("剩")) return checked;
        int escort = SimRules.ATTACK_MIN_STRENGTH;
        int limit = troops - escort;
        Matcher remaining = REMAINING.matcher(reply.replace(" ", "").replace("*", ""));
        while (remaining.find()) {
            int high = Integer.parseInt(remaining.group(remaining.group(2) == null ? 1 : 2));
            if (limit >= SimRules.MIN_HOME_GARRISON && high > limit) {
                return "按题设推演，守城暂停自动分城。直接下令且其他条件满足时，"
                        + troops + " 名守军减去 " + escort + " 名护卫，最多剩 " + limit + " 名守军。未下令。";
            }
        }
        return checked;
    }

    static String scenario(String words) {
        Integer troops = assumedTroops(words);
        if (troops == null) return "";
        return "本轮为假设推演，只回答假设，不使用存档实况，不下令。按题设守军 " + troops + " 人计算。"
                + escortBrief(troops) + "说明主动派遣后剩余守军，不额外列门槛，不查当前城。";
    }

    static String escortBrief(int troops) {
        int escort = SimRules.ATTACK_MIN_STRENGTH;
        int reserve = SimRules.MIN_HOME_GARRISON;
        int minimum = escort + reserve;
        return "总人口门槛 " + SimRules.EXPAND_MIN_POPULATION + " 人，驻军门槛至少 " + minimum
                + " 名（护卫 " + escort + " 名加最低留守 " + reserve + " 名）。两种门槛不可混用。不要推算成年劳动力。"
                + (troops < minimum ? "当前护卫不足或留守不足，驻军还差 " + (minimum - troops)
                + " 人，禁止派队，守军仍为 " + troops + " 人。"
                : "当前驻军 " + troops + " 人，派一队后最多剩 " + (troops - escort)
                + " 名守军，实际人数以迁出后成年人口和选址预演为准。")
                + "守城只暂停自动分城。玩家可以直接要求开一座新城。";
    }
}
