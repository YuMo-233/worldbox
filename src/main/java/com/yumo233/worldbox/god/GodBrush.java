package com.yumo233.worldbox.god;

import java.util.List;
import java.util.Locale;

/**
 * 上帝的笔刷：半径 + 强度这一对值，以及它的档位清单和服务端收口。
 *
 * <p><b>为什么单拎一个类</b>：半径（{@code 1..256}）与强度（{@code 1..32}）原来写死在
 * {@link GodActionService} 里（12 / 4），面板每一格捏地形都只能用那一对。现在面板要能选档、
 * 网络包里也会带着客户端选的值上来 —— 那个值<b>是输入不是决定</b>，所以收口逻辑必须只有一份、
 * 且能被单测直接打到：本类不引用任何 {@code net.minecraft} 类型，单测源集里没有 MC 也能跑
 * （跟 {@link GodActionKind}、{@link GodAccess} 同一用意）。</p>
 *
 * <p><b>三档语义</b>：
 * <ul>
 *   <li>面板给了正的半径 / 强度 → 用它（越界夹进 {@link #RADIUS_MIN}..{@link #RADIUS_MAX} /
 *       {@link #AMOUNT_MIN}..{@link #AMOUNT_MAX}）；</li>
 *   <li>面板某一档传 {@code 0} 或负数 → 这一档<b>跟随自定义档</b>（{@link #custom()}）；</li>
 *   <li>自定义档没人设过 → 就是 {@link #DEFAULT}（12 / 4），也就是本工单之前的面板口径，
 *       老客户端 / 老存档读到的数一个都不变。</li>
 * </ul></p>
 *
 * <p><b>自定义档只活在进程内</b>：工单写明不动存档，所以它是 {@code static} 的一份，
 * 重开游戏回到默认值。{@code /worldbox god brush <半径> <强度>} 改它，面板的「自定义」档读它。</p>
 */
public record GodBrush(int radius, int amount) {

    /** 半径下限 / 上限：跟 {@code /worldbox sculpt ... <radius>} 的参数界同值，别处只读这里。 */
    public static final int RADIUS_MIN = 1;
    public static final int RADIUS_MAX = 256;
    /** 强度（升降量）下限 / 上限：跟 {@code /worldbox sculpt ... <amount>} 同值。 */
    public static final int AMOUNT_MIN = 1;
    public static final int AMOUNT_MAX = 32;

    /** 面板默认档：本工单之前的写死值（报告 §4.2 的「一眼能看出地形变了」档）。 */
    public static final int RADIUS_DEFAULT = 12;
    public static final int AMOUNT_DEFAULT = 4;

    /**
     * 面板半径档位（细 / 常用 / 粗）。
     *
     * <p>点数不求多：面板在 427×240 逻辑屏上本来就挤，一档一个按钮，五个刚好排一行；
     * 想要别的数走「自定义」（{@code /worldbox god brush}）。</p>
     */
    public static final List<Integer> RADIUS_PRESETS = List.of(4, 8, 12, 24, 48);
    /** 面板强度档位（1 格微调到 16 格一刀）。 */
    public static final List<Integer> AMOUNT_PRESETS = List.of(1, 2, 4, 8, 16);

    /** 谁都没选过时的那一对。 */
    public static final GodBrush DEFAULT = new GodBrush(RADIUS_DEFAULT, AMOUNT_DEFAULT);

    /** 自定义档（面板「自定义」按钮 / 指令改它）。进程内一份，不进存档。 */
    private static volatile GodBrush custom = DEFAULT;

    /** 构造即收口：任何路径造出来的笔刷都已经在合法区间里，下游不用再夹一次。 */
    public GodBrush {
        radius = clamp(radius, RADIUS_MIN, RADIUS_MAX);
        amount = clamp(amount, AMOUNT_MIN, AMOUNT_MAX);
    }

    /** 半径收口：{@code < 1} 抬到 1，超过 256 压到 256。 */
    public static int clampRadius(int radius) {
        return clamp(radius, RADIUS_MIN, RADIUS_MAX);
    }

    /** 强度收口：{@code < 1} 抬到 1，超过 32 压到 32。 */
    public static int clampAmount(int amount) {
        return clamp(amount, AMOUNT_MIN, AMOUNT_MAX);
    }

    /**
     * 网络包 / 面板传来的那一对 → 真的要用的那一对。
     *
     * <p>非正数表示「这一档没指定」，回落到自定义档的同名那一半；正数照收，收口交给构造器。
     * 所以客户端发 {@code (0,0)} 与发 {@code (12,4)} 都能跑，发 {@code (99999,99999)} 只会变成
     * {@code (256,32)} —— 一个字都不越界。</p>
     */
    public static GodBrush requested(int radius, int amount) {
        GodBrush fallback = custom;
        return new GodBrush(radius >= RADIUS_MIN ? radius : fallback.radius,
                amount >= AMOUNT_MIN ? amount : fallback.amount);
    }

    /** 当前自定义档（没设过就是 {@link #DEFAULT}）。 */
    public static GodBrush custom() {
        return custom;
    }

    /** 改自定义档；传进来的值一样收口，返回真正生效的那一对。 */
    public static GodBrush setCustom(int radius, int amount) {
        GodBrush next = new GodBrush(radius, amount);
        custom = next;
        return next;
    }

    /** 自定义档回到默认（单测之间互不影响用；线上没有入口）。 */
    public static void resetCustom() {
        custom = DEFAULT;
    }

    /** 沿档位移动一格。自定义档由服务器决定，第一次滚动从标准档开始。 */
    public static int nextRadius(int radius, boolean larger) {
        int i = RADIUS_PRESETS.indexOf(radius);
        if (i < 0) i = RADIUS_PRESETS.indexOf(RADIUS_DEFAULT);
        return RADIUS_PRESETS.get(Math.clamp(i + (larger ? 1 : -1), 0, RADIUS_PRESETS.size() - 1));
    }

    /** 半径是不是面板上的一档（面板按它挂选中色）。 */
    public static boolean isRadiusPreset(int radius) {
        return RADIUS_PRESETS.contains(radius);
    }

    /** 强度是不是面板上的一档。 */
    public static boolean isAmountPreset(int amount) {
        return AMOUNT_PRESETS.contains(amount);
    }

    /** 一行读数（日志 / 门禁读这串）：{@code r=12 a=4}。 */
    public String describe() {
        return String.format(Locale.ROOT, "r=%d a=%d", radius, amount);
    }

    /** 档位清单的一行读数：{@code r=4/8/12/24/48 a=1/2/4/8/16}。 */
    public static String presets() {
        return "r=" + join(RADIUS_PRESETS) + " a=" + join(AMOUNT_PRESETS);
    }

    private static String join(List<Integer> values) {
        StringBuilder out = new StringBuilder();
        for (int value : values) {
            if (out.length() > 0) {
                out.append('/');
            }
            out.append(value);
        }
        return out.toString();
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }
}
