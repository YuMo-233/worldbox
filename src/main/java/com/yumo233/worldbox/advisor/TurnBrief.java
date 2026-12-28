package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.net.SimSnapshot;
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
        return "城 #" + id + " 属于" + affiliation + "。" + FieldBrief.describe(snapshot, self, "city", id);
    }
}
