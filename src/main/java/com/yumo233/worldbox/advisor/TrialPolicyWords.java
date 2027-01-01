package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 试玩的单城长期交代。只有整句明确指向一座城和一项城策时才改写模型输入。 */
final class TrialPolicyWords {
    private static final String PREFIX = "(?:(?:军师|嗯)\\s*[,、:]\\s*)?"
            + "(?:(?:请|麻烦你?|帮我|替我|现在就|现在|马上|立刻|先)\\s*)*(?:让\\s*)?";
    private static final String CITY_NUMBER = "(?:城市|城)\\s*#?\\s*[0-9]+|[0-9]+\\s*号(?:城市|城)";
    private static final String NAME = "[\\p{L}\\p{Nd}]+?(?:[ \\t]+?[\\p{L}\\p{Nd}]+?)*?";
    private static final String TARGET = TrialFocus.CITY + "|" + CITY_NUMBER
            + "|「" + NAME + "」|“" + NAME + "”|" + NAME;
    private static final String DEFEND = "留守|留在(?:家里|城里|城内)";
    private static final String EXPAND = "恢复自主扩张|自己(?:往|向)外开拓|放手让(?:居民|百姓)自己(?:(?:往|向)外)?开拓";
    private static final Pattern ORDER = Pattern.compile(PREFIX + "(?<target>" + TARGET + ")\\s*"
            + "(?:(?:的)?(?:居民|百姓|守军|人)\\s*)?(?:都\\s*)?(?:平时(?:就)?)?(?:先\\s*)?"
            + "(?:(?<defend>" + DEFEND + ")|" + EXPAND + ")(?:\\s*吧)?[。.!\\s]*");
    // 地名不能吞掉命令开头、附加动作或范围词。
    private static final Pattern NON_CITY = Pattern.compile(
            "全国|全境|全体|各城|每(?:个|座)城|(?:所有|全部|多座|几座|两座|两地)|王国|国家|城镇"
            + "|不|别|勿|禁止|取消|暂停|停止|放弃|并非"
            + "|能否|可否|可以|吗|呢|是否|想|希望|觉得|认为|听说|如果|假如|一旦|否则|然后|之前|之后"
            + "|^(?:等|待|若|只要|除非|假设|万一)"
            + "|留守|留在|开拓|建城|改策|城策|政策|扩张|让|叫|命令|派人|派兵|去|留下|居民|百姓|的人|留[0-9零〇一二两三四五六七八九十百千万]"
            + "|(?:城|镇|村|关|港)(?:和|与|及|跟|还有|或者)"
            + "|^(?:军师|先|现在|就|这|那个|城里|城内|家里|大家|众人|他们|她们|我们|咱们|人|都|自己"
            + "|[0-9零〇一二两三四五六七八九十百千万]+)$");

    record Order(String target, String policy) {}

    private TrialPolicyWords() {}

    static String forModel(String words) {
        var order = parse(words);
        return order == null ? words : "把" + order.target() + "的城策改成" + order.policy();
    }

    static Order parse(String words) {
        if (words == null) return null;
        String text = Normalizer.normalize(words, Normalizer.Form.NFKC).strip();
        if (RealmDirective.isConsultation(text) || RealmDirective.hasTiming(text)) return null;
        var match = ORDER.matcher(text);
        if (!match.matches()) return null;
        String target = match.group("target");
        if (!target.matches(TrialFocus.CITY) && !target.matches(CITY_NUMBER)
                && NON_CITY.matcher(target.replaceAll("\\s+", "")).find()) return null;
        return new Order(target, match.group("defend") != null ? "守城" : "扩张");
    }
}
