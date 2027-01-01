package com.yumo233.worldbox.advisor;

import java.util.regex.Pattern;
import com.yumo233.worldbox.net.SimSnapshot;

/** 常见的历史查询无需推理。带操作或多个意图的问题仍交问策工具处理。 */
record TrendQuestion(int cityId, int days) {
    private static final Pattern PERIOD = Pattern.compile("([0-9]+|三十|二十|十四|十|七|五|三)天");
    private static final Pattern ID = Pattern.compile("(?:#|编号|城市)([0-9]+)");

    static TrendQuestion parse(String words, SimSnapshot snapshot, int self, int selected) {
        String s = words.replace(" ", "");
        if (!s.matches(".*(?:人口|粮|收支|守军|驻军|走势|趋势).*" )
                || !s.matches(".*(?:趋势|走势|收支|最近|过去|近[0-9]+天|变化|为什么|怎么一直|怎么越来越|还能吃|还能撑|够吃几天|怎么少了).*" )
                || s.matches(".*(?:改成|改为|派|进攻|调兵|执行|自动|提醒|等到|委托|假设|假如|如果|然后|停征|下令|怎么办|帮我解决|顺便|city_trend|工具).*")) return null;
        int days = 30;
        var period = PERIOD.matcher(s);
        if (period.find()) days = switch (period.group(1)) {
            case "三十" -> 30; case "二十" -> 20; case "十四" -> 14; case "十" -> 10;
            case "七" -> 7; case "五" -> 5; case "三" -> 3;
            default -> number(period.group(1));
        };
        else if (s.contains("一周")) days = 7;
        if (days < 1 || days > 30) throw new IllegalArgumentException("可以查最近1到30天的日结记录。");
        int city = 0;
        var id = ID.matcher(s);
        if (id.find()) city = number(id.group(1));
        else if (s.contains("首都") && snapshot.polity(self) != null) city = snapshot.polity(self).capitalCityId();
        else if (s.matches(".*(?:这座城|选中|这里|这城).*")) {
            if (selected <= 0) throw new IllegalArgumentException("请先选中本国的一座城。");
            city = selected;
        } else if (!s.matches(".*(?:全国|各城|所有城).*")) {
            for (var town : snapshot.cities()) {
                if (!town.name().isBlank() && s.contains(town.name())) {
                    if (city != 0) return null;
                    city = town.id();
                }
            }
        }
        if (city != 0 && (snapshot.city(city) == null || snapshot.city(city).polityId() != self))
            throw new IllegalArgumentException("只能查本国城市的走势。");
        return new TrendQuestion(city, days);
    }

    private static int number(String s) {
        if (s.length() > 9 || Integer.parseInt(s) == 0) throw new IllegalArgumentException("请提供有效的正整数。");
        return Integer.parseInt(s);
    }

    static String report(String text) {
        String body = text.length() <= 850 ? text : text.substring(0, 820) + "…城市较多，可单独查某城。";
        return "【国事走势】" + body + "【走势结束】";
    }
}
