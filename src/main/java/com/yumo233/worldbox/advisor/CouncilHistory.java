package com.yumo233.worldbox.advisor;

import java.util.regex.Pattern;

/** 只投影旧聊天，不改当前发言、实况、委托或保存的原文。 */
final class CouncilHistory {
    private CouncilHistory() {}

    private static final String METRIC = "(?:总人口|人口|居民|存粮|粮食|粮库|粮草|驻军|守军|兵力|总兵|幸福度?|科技等级|城墙等级)";
    private static final String NUMBER = "[0-9０-９]+(?:[,.][0-9０-９]+)*";
    private static final Pattern READING = Pattern.compile(
            "(" + METRIC + "|当前|现在|现有|目前|还差|仅剩|账面余|最多留|尚余|剩余|现有驻军)"
            + "[ *：:|=]*(?:(?:当前|现在|目前|现有|已有|只有|仅有|为|有|是|剩下|剩|达到了|已达|还差|约为|约)[ *：:|=]*)*"
            + NUMBER + "(?: *(?:人|名|单位|份|级|天))?");
    private static final Pattern PREFIX = Pattern.compile(
            "(?:目前|当前|现在|现有|只有|已有|仅剩|共有|还剩|剩余|尚有|还差|总计|共|有) *"
            + NUMBER + " *(?:人|名|个|份|单位)? *" + METRIC);
    private static final Pattern POLICY = Pattern.compile(
            "(?:当前|现行|目前)?城策[ *：:|=]*(?:为|是|处于)?[「“]?(?:扩张|守城|征兵|发展)[」”]?");

    private static final Pattern BILL = Pattern.compile("开拓预览，当前城策为[^｜]{0,700}?迁出居民后实际留守人数。");
    private static final Pattern GOAL = Pattern.compile("(?:至少|保证|确保|保留|维持|希望|目标|如果|假设|假如|等到?|要求|需要|达到|改成|改为|设置|保持|优先)[^，。；！？、｜\n]{0,10}$");

    private static String mask(String text, Pattern reading, String replacement) {
        var match = reading.matcher(text);
        return match.replaceAll(m -> {
            String before = text.substring(Math.max(0, m.start() - 14), m.start());
            if (GOAL.matcher(before).find() || text.startsWith("再", m.end())
                    || text.startsWith("号", m.end()) || text.startsWith("座", m.end()))
                return java.util.regex.Matcher.quoteReplacement(m.group());
            return replacement;
        });
    }

    static String discussion(String text) {
        if (text.isBlank()) return text;
        var current = BILL.matcher(text).replaceAll("曾核算开拓成本，需重新查询");
        current = mask(current, PREFIX, "（旧读数）");
        current = mask(current, READING, "$1（旧读数）");
        return mask(current, POLICY, "（旧城策）");
    }
}
