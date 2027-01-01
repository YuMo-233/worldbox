package com.yumo233.worldbox.net;

import java.util.EnumSet;
import java.util.Locale;
import java.util.stream.Collectors;

import com.yumo233.worldbox.sim.CityTrend;

final class CityTrendBrief {
    private CityTrendBrief() {}

    static String describe(CityTrendPayload.Result result) {
        return switch (result.status()) {
            case OK -> result.cities().stream().map(CityTrendBrief::describeCity).collect(Collectors.joining("\n"))
                    + (result.truncated() ? "\n城市过多，只展示部分城市。可以按城市单独查询。" : "");
            case NO_HISTORY -> "查询范围内没有城市日结数据，暂无趋势。";
            case NO_ACCESS -> "只能查询本局本国城市的趋势。";
            case STALE_GAME -> "对局状态已变化，请重新查询城市趋势。";
            case UNAVAILABLE -> "暂时无法读取城市趋势。";
            case INVALID_QUERY -> "城市编号或查询天数无效。";
            case BUSY -> "已有多项城市趋势查询，请稍后再试。";
        };
    }

    private static String describeCity(CityTrend city) {
        var days = city.days();
        if (days.isEmpty()) {
            return city.cityName() + "没有日结数据，暂无趋势。";
        }
        var first = days.getFirst();
        var last = days.getLast();
        if (days.size() < 2) {
            return "%s只有第 %d 天的日结数据，数据不足，暂无趋势。当日产粮 %d、耗粮 %d。"
                    .formatted(city.cityName(), last.day(), last.foodProduced(), last.foodConsumed());
        }

        var causes = EnumSet.noneOf(CityTrend.Cause.class);
        days.forEach(day -> causes.addAll(day.causes()));
        String reasons = causes.isEmpty() ? "未记录明确原因"
                : causes.stream().map(CityTrendBrief::describeCause).collect(Collectors.joining("、"));

        var recent = days.subList(Math.max(0, days.size() - 4), days.size());
        boolean cycle = recent.size() == 4 && last.day() - recent.getFirst().day() == 3;
        long income = recent.stream().mapToLong(CityTrend.Day::foodProduced).sum();
        long consumption = recent.stream().mapToLong(CityTrend.Day::foodConsumed).sum();
        double netConsumption = cycle ? (consumption - income) / 4.0 : (long) last.foodConsumed() - last.foodProduced();
        String foodDays = cycle ? "最近四天收获足以覆盖同期口粮。" : "最近一日没有粮食净消耗，暂无法估算可用天数。";
        String suggestion = "继续观察人口、库存和驻军变化。";
        if (last.food() <= 0) {
            foodDays = last.food() == 0 ? "粮食库存见底，现有库存预计可用 0 天。"
                    : "当日口粮未供足，现有库存预计可用 0 天。";
            suggestion = "优先补充粮食。";
        } else if (netConsumption > 0) {
            double available = (double) last.food() / netConsumption;
            String estimate = available < 0.1 ? "不足 0.1 天" : String.format(Locale.ROOT, "约 %.1f 天", available);
            foodDays = (cycle ? "按近四天平均收支估算，粮食可用" : "按最近一日产粮和耗粮估算，粮食可用") + estimate + "。";
            suggestion = available <= 3 ? "优先补充粮食并暂缓扩军。" : "增加产粮或补给，持续观察库存。";
        } else if (last.food() < first.food()) {
            suggestion = "检查库存减少的原因，并准备粮食补给。";
        } else if (last.population() < first.population()) {
            suggestion = causes.contains(CityTrend.Cause.FAMINE) ? "有过缺粮记录，关注赈济和粮食储备。"
                    : "期内未记录缺粮，不能把人口下降归因于饥荒。可核对近期事件。";
        }

        if (cycle) {
            foodDays = "近四天共收 " + income + "、耗 " + consumption + "。" + foodDays;
            if (income == 0) suggestion = "先查耕地、渠水和麦苗。无田时可靠猎人捕猎或同国赈粮，暂缓扩军。";
        }
        return ("%s（第 %d—%d 天）人口 %d→%d，粮食 %s→%s，驻军 %d→%d。"
                + "最新日结产粮 %d、耗粮 %d。记录原因：%s。%s建议：%s")
                .formatted(city.cityName(), first.day(), last.day(), first.population(), last.population(),
                        foodStock(first.food()), foodStock(last.food()), first.garrison(), last.garrison(),
                        last.foodProduced(), last.foodConsumed(), reasons, foodDays, suggestion);
    }

    private static String foodStock(int food) {
        return food < 0 ? "缺口 " + -(long) food : Integer.toString(food);
    }

    private static String describeCause(CityTrend.Cause cause) {
        return switch (cause) {
            case CROP_HARVEST -> "收割入库";
            case HUNT -> "狩猎入库";
            case NO_HARVEST -> "当日无收获";
            case FOUNDED -> "建城";
            case EXPANSION -> "开拓";
            case BIRTHS -> "人口出生";
            case FAMINE -> "缺粮";
            case OVERCAPACITY -> "超过居住容量";
            case MIGRATION -> "人口迁移";
            case GRAIN_RELIEF -> "赈粮";
            case OWNERSHIP_CHANGED -> "城市易主";
            case RESIDENT_DEATH -> "居民死亡";
            case BATTLE_LOSS -> "战斗减员";
            case BEAST_LOSS -> "野兽袭击减员";
            case OTHER_POPULATION_CHANGE -> "其他人口变化";
        };
    }
}
