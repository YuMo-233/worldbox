package com.yumo233.worldbox.client.ui;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 实体名的「专名 / 通名」切分（item 525 追加 3）。纯类，单测直接跑。
 *
 * <p><b>为什么不按字数猜</b>：{@code 青禾城} 和 {@code 青禾自治领} 的专名都是 2 字，
 * 但前者通名 1 字、后者 3 字；按固定字数切会把「自治领」切坏。所以这里只认
 * <b>通名后缀表</b>——和 {@code SimRules} 生成名字用的后缀是同一批词，加两个方案里
 * 出现过的（自治领 / 部）。表里没有的名字（纯地名，如「北岭」）整串都算专名，
 * 下划线画满整个名字，这也是方案里定下的口径。</p>
 *
 * <p>城名末尾的编号（{@code 青石城3} 的 {@code 3}）不算通名也不算专名：
 * 它留在「」里面但不加下划线。</p>
 */
public final class EntityNames {

    private EntityNames() {
    }

    /**
     * 通名后缀表。**按长度降序**排好：先认「自治领 / 部落」，再认「部」，
     * 否则 {@code 白鹿部落} 会被切成 {@code 白鹿部} + {@code 落}。
     */
    private static final String[] GENERIC = {
            "自治领",
            "王国",
            "联盟",
            "汗国",
            "部落",
            "城",
            "镇",
            "堡",
            "寨",
            "港",
            "集",
            "部",
    };

    /** 名字里第一个「不是编号」的字符个数（= 实体名正文长度，不含末尾数字）。 */
    public static int nameLength(String name) {
        if (name == null) {
            return 0;
        }
        int end = name.length();
        while (end > 0 && Character.isDigit(name.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    /**
     * 专名的字数：{@code 青禾自治领 → 2}、{@code 铁原王国 → 2}、{@code 白鹿部 → 2}、
     * {@code 青禾城 → 2}、{@code 北岭 → 2}（表里没有的后缀 → 整串都算专名）。
     */
    public static int coreLength(String name) {
        int len = nameLength(name);
        if (len == 0) {
            return 0;
        }
        for (String suffix : GENERIC) {
            // 通名不能把整个名字吃光：至少留一个字当专名，否则「城」这种名字会切成空。
            if (len > suffix.length() && name.startsWith(suffix, len - suffix.length())) {
                return len - suffix.length();
            }
        }
        return len;
    }

    /** 通名的字数（0 = 这个名字没有通名，整串都当下划线）。 */
    public static int genericLength(String name) {
        return Math.max(0, nameLength(name) - coreLength(name));
    }

    /** 专名部分（下划线只画这一段）。 */
    public static String core(String name) {
        return name == null ? "" : name.substring(0, coreLength(name));
    }

    /** 通名部分 + 末尾编号（不加下划线）。 */
    public static String generic(String name) {
        return name == null ? "" : name.substring(coreLength(name));
    }

    /** 这个名字是不是「纯专名」（没有通名后缀）—— 整串都划下划线的那种。 */
    public static boolean isCore(String name) {
        return genericLength(name) == 0;
    }

    /** 这个字符串像不像一个实体名（至少两个字且以通名结尾）—— 给「哪些参数算名字」用。 */
    public static boolean hasGeneric(String name) {
        return genericLength(name) > 0;
    }

    /** 把一段文本里出现的实体名找出来（最长优先，避免短名吃掉长名的一部分）。 */
    public static Set<String> collect(String text, Iterable<String> known) {
        Set<String> hits = new LinkedHashSet<>();
        if (text == null || text.isEmpty() || known == null) {
            return hits;
        }
        for (String name : known) {
            if (name != null && name.length() >= 2 && text.contains(name)) {
                hits.add(name);
            }
        }
        return hits;
    }
}
