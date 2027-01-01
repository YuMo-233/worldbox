package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CityPolicy;

/** 只描述城策允许的行为。上缴、外派和取整都会改变最终兵力，改完才报人数。 */
final class PolicyAdvice {
    private PolicyAdvice() {}

    static String effect(CityPolicy old, CityPolicy next) {
        return switch (next) {
            case DEFEND -> old == CityPolicy.MUSTER
                    ? "城防会加强，驻军可能减少，守军不再自动出击，居民仍不自行分城"
                    : "城防会加强，守军不再自动出击，居民也会暂停自行分城";
            case EXPAND -> old == CityPolicy.DEFEND
                    ? "守军可以自行出击，条件合适时居民会带人和粮去建新城"
                    : "日常粮耗会降低，驻军可能减少，居民可以带人和粮去建新城";
            case MUSTER -> old == CityPolicy.DEFEND
                    ? "能多备些兵，守军可以自行出击，但更费粮，人口增长也会放慢"
                    : "能多备些兵，但更费粮，人口增长会放慢，居民也会暂停自行分城";
        };
    }

    /** 复合的留守意图不能当成授权，也不能让只读回答替游戏宣布成功。 */
    static String clarification(String words) {
        if (words.matches("(?s).*(?:[?？]|吗|怎么|多少|为何|想问|要不要|能否|建议|如果|假如|能不能|是不是|哪座|什么|是否|别改|不要改).*")) return "";
        if (words.matches("(?s).*(?:让|给|叫|往后|以后).*(?:守着|留守|守住|留在城里|留在家里).*")
                && words.matches("(?s).*(?:别|不准|不要|不许).*(?:出击|出兵|出去打|跑出去|派兵).*"))
            return "这次没改城策。要让守军留在城里、不自行出击，可以点中那座城后说“让这座城留守”。";
        return "";
    }

    static boolean asksCurrent(String words) {
        return words.matches("(?s).*(?:现在|当前|目前|如今|还会|还在|还有|现有|眼下|驻军多少|有多少驻军|什么城策|(?:自行|自己|自动|擅自|主动)(?:出兵|出击|派兵)).*")
                && words.matches("(?s).*(?:守城|留守|驻军|兵力|守军|出兵|出击|派兵|开拓|扩张|分城|城策|征兵).*")
                && !words.matches("(?s).*(?:改完时|改的时候|刚改完|上次|确认|执行|回执).*");
    }

    static String name(CityInfo city) {
        return city.name() == null || city.name().isBlank() ? "城市 #" + city.id() : city.name();
    }

    static String question(CityInfo city, CityPolicy policy) {
        return name(city) + "改成" + policy.displayName() + "后，"
                + effect(AdvisorContext.policyOf(city), policy) + "。要现在改吗？";
    }
}
