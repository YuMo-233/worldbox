package com.yumo233.worldbox.client.ui;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 「对局设置」简单档的六张卡与全部预设按钮。
 *
 * <p>这里是按钮 id、规则字段与取值的唯一口径：页面按它摆按钮，{@link GameSetupScreen}
 * 按它把点击翻译成规则包，单测按它核对页面里的 id 与 {@link SetupHitTest} 的命中框。
 * 高级档的输入框不在这里——那些仍然按 {@code GameRules.UI_FIELDS} 排。</p>
 */
public final class SetupPresets {

    /** 一张卡：一个规则字段 + 一组预设。字段键必须能在 {@code GameRules.Field.byKey} 里查到。 */
    public record Card(String fieldKey, String title, String note, List<Preset> presets) {}

    /** 一个预设按钮：id 就是页面里的元素 id，点击后发 {@code field = value}。 */
    public record Preset(String id, String fieldKey, String value, String label) {}

    private static Preset preset(String fieldKey, String value, String label) {
        return new Preset("preset-" + fieldKey + "-" + value, fieldKey, value, label);
    }

    public static final List<Card> CARDS = List.of(
            new Card("worldSize", "世界大小", "小世界跑得快，适合两个人玩", List.of(
                    preset("worldSize", "256", "小"),
                    preset("worldSize", "512", "中"),
                    preset("worldSize", "1024", "大"))),
            new Card("startPopulation", "开局人口", "每座城开局住多少人", List.of(
                    preset("startPopulation", "80", "标准"),
                    preset("startPopulation", "100", "较多"),
                    preset("startPopulation", "120", "众多"))),
            new Card("maxGameDays", "这局打多久", "到期后单人暂停，多人按积分决胜", List.of(
                    preset("maxGameDays", "3600", "短局"),
                    preset("maxGameDays", "7200", "标准"),
                    preset("maxGameDays", "14400", "长局"),
                    preset("maxGameDays", "0", "不限"))),
            new Card("globalSpeed", "游戏速度", "时间走多快，开局后也能改", List.of(
                    preset("globalSpeed", "1", "1x"),
                    preset("globalSpeed", "2", "2x"),
                    preset("globalSpeed", "4", "4x"),
                    preset("globalSpeed", "8", "8x"))),
            new Card("wildAiPolities", "野外部落", "沙盘里随机游荡的野生部落", List.of(
                    preset("wildAiPolities", "0", "无"),
                    preset("wildAiPolities", "3", "少量"),
                    preset("wildAiPolities", "6", "一些"))),
            new Card("godToolsEnabled", "上帝工具", "开＝只有房主有上帝按钮；关＝所有 OP 都能用", List.of(
                    preset("godToolsEnabled", "false", "所有 OP"),
                    preset("godToolsEnabled", "true", "仅房主"))));

    /** 扁平化后的全部预设，顺序与页面一致。 */
    public static final List<Preset> PRESETS;

    static {
        List<Preset> all = new ArrayList<>();
        for (Card card : CARDS) {
            all.addAll(card.presets());
        }
        PRESETS = List.copyOf(all);
    }

    private SetupPresets() {}

    // ------------------------------------------------------------------ 卡头「标题（明细）」

    /**
     * 翻译出口。运行期是 {@link HudText#tr}，单测换成读语言文件的小实现——
     * 这样卡头的文案与量宽都能离线验，不依赖正在跑的客户端。
     */
    @FunctionalInterface
    public interface Phrase {
        String tr(String key, Object... args);
    }

    /** 卡标题在语言文件里的键：{@code card.<langField>}，与 {@code card.<fieldKey>} 不是一套命名。 */
    private static final Map<String, String> LANG_FIELD = Map.of(
            "worldSize", "world_size",
            "startPopulation", "start_population",
            "maxGameDays", "max_game_days",
            "globalSpeed", "global_speed",
            "wildAiPolities", "wild_ai_polities",
            "godToolsEnabled", "god_tools");

    /** 卡头的两个字号档，与 {@code hud.css} 里 {@code .wb-card-name} 的 9px / {@code @media (min-height:300px)} 的 13px 对齐。 */
    public static final int SMALL_FONT_PX = 9;

    public static final int LARGE_FONT_PX = 13;

    /**
     * 明细比标题再矮一档（9 → 8 / 13 → 12），与 {@code hud.css} 里 {@code .wb-card-detail}
     * 的 8px / {@code @media (min-height:300px)} 的 12px 对齐。主人 2026-12-10 定「矮一点」：
     * 明细是注解，字号必须明显小于标题。
     */
    public static final int SMALL_DETAIL_FONT_PX = 8;

    public static final int LARGE_DETAIL_FONT_PX = 12;

    /**
     * 明细字号下限：卡头塞不下时明细逐档降，降到这档就停，再长的文案交给 CSS 省略号。
     * 低于 6px 注解就失去可读性，所以只降这一档，不无限缩。
     */
    public static final int MIN_DETAIL_FONT_PX = 6;

    /** 明细字号：跟着卡头的标题档走，永远比标题小一档。 */
    public static int detailFontPx(int titleFontPx) {
        return titleFontPx >= LARGE_FONT_PX ? LARGE_DETAIL_FONT_PX : SMALL_DETAIL_FONT_PX;
    }

    /**
     * 卡头真会画出来的明细字号：先按 {@link #detailFontPx} 那档，标题 + 4px + 明细塞不下就逐档降到
     * {@link #MIN_DETAIL_FONT_PX}，返回第一个放得下的档。
     *
     * <p>单测按它量宽、{@link GameSetupScreen} 按它设行内字号，保证「量出来的宽」与「画出来的宽」是同一把尺子。</p>
     */
    public static int effectiveDetailFontPx(String fieldKey, String value, int fontPx, Phrase phrase) {
        String detail = cardDetail(fieldKey, value, phrase);
        double titleWidth = textWidth(cardTitle(fieldKey, phrase), fontPx) + HEAD_GAP;
        double limit = cardHeadWidthLimit(fontPx);
        for (int px = detailFontPx(fontPx); px >= MIN_DETAIL_FONT_PX; px--) {
            if (titleWidth + textWidth(detail, px) <= limit) {
                return px;
            }
        }
        return MIN_DETAIL_FONT_PX;
    }

    /**
     * 任意一段明细文字能用的最大字号：从名义档逐档降到 {@link #MIN_DETAIL_FONT_PX}，都不行就返回下限。
     *
     * <p>量宽用的明细与画出来的明细必须是**同一条**译文，所以「本局时长」「AI 宣战」这两张只读卡的
     * 明细（正文由 {@link GameSetupScreen} 按运行值拼）也要走这里，不能直接用 {@link #detailFontPx}。</p>
     */
    public static int detailFontPxFor(String title, String detail, int fontPx) {
        double titleWidth = textWidth(title, fontPx) + HEAD_GAP;
        double limit = cardHeadWidthLimit(fontPx);
        for (int px = detailFontPx(fontPx); px >= MIN_DETAIL_FONT_PX; px--) {
            if (titleWidth + textWidth(detail, px) <= limit) {
                return px;
            }
        }
        return MIN_DETAIL_FONT_PX;
    }

    /** 两档的分界视口高，与 {@code hud.css} 的 {@code @media (min-height:300px)} 同门槛。 */
    public static final int LARGE_TIER_MIN_HEIGHT = 300;

    /** 标题与明细之间的间隔，等于 {@code .wb-card-head} 的 {@code gap:4px}。 */
    private static final double HEAD_GAP = 4;

    /**
     * 卡头可用宽（GUI 逻辑 px），从 {@code hud.css} 的盒子实算：
     *
     * <p>小档 {@code .wb-setup} 400 宽 − 左右 padding 6×2 − 边框 1×2 = 386 内容宽，
     * 卡 49% = 189.14，再减卡自己 padding 4×2 与边框 1×2 得 179.14；
     * 大档 720 − 12×2 − 2 = 694，卡 340.06，再减 8×2 + 2 得 322.06。
     * 改 CSS 的宽度/padding 就得同步改这两个数，单测按它们卡宽度。</p>
     */
    private static final double SMALL_HEAD_WIDTH = 179.14;

    private static final double LARGE_HEAD_WIDTH = 322.06;

    /** ApricityUI 量字用的基准字号（见 {@code com.sighs.apricityui.resource.Font#getBaseFontSize}）。 */
    private static final int BASE_FONT_PX = 48;

    /**
     * 与 ApricityUI 完全同一条尺子：{@code Text.measureLineUncached} 先按 48px 量，
     * 再乘 {@code fontSize / 48}；度量上下文也是分数宽度 + 抗锯齿。
     */
    private static final FontRenderContext FRC = new FontRenderContext(new AffineTransform(), true, true);

    private static final class BaseFont {
        private static final Font INSTANCE = new Font("Microsoft YaHei", Font.PLAIN, BASE_FONT_PX);
        private static final Font BOLD = INSTANCE.deriveFont(Font.BOLD);
    }

    static double boldWidth(String text, int fontPx) {
        return BaseFont.BOLD.getStringBounds(text, FRC).getWidth() * fontPx / BASE_FONT_PX;
    }

    /** 卡标题文案（与页面里 {@code <translation>} 同键），量宽要用。 */
    public static String cardTitle(String fieldKey) {
        return cardTitle(fieldKey, HudText::tr);
    }

    public static String cardTitle(String fieldKey, Phrase phrase) {
        String langField = LANG_FIELD.get(fieldKey);
        return langField == null ? "" : phrase.tr("worldbox.hud.setup.card." + langField);
    }

    /**
     * 卡头要不要挂括号明细。游戏速度的按钮本身就是 1x / 2x / 4x / 8x，标题后面再贴一遍纯属重复，
     * 这张卡只留标题（主人 2026-12-10 定）；其余五张照旧贴。
     */
    public static boolean showsDetail(String fieldKey) {
        return !"globalSpeed".equals(fieldKey);
    }

    /**
     * 卡标题后面那段括号明细，跟着当前值实时算：{@code （512 × 512）}、{@code （20 人）}。
     *
     * <p>取 {@code detail.<fieldKey>.<value>} 这条键，所以中英双语与「不限时」这类说法都落在语言文件里，
     * Java 里一个中文字都不写。值不在预设里（高级档手填）时用 {@code detail.fallback} 把
     * {@link #valueText} 的原值包起来。不挂明细的卡（{@link #showsDetail}）一律返回空串。</p>
     */
    public static String cardDetail(String fieldKey, String raw) {
        return cardDetail(fieldKey, raw, HudText::tr);
    }

    public static String cardDetail(String fieldKey, String raw, Phrase phrase) {
        if (!showsDetail(fieldKey)) {
            return "";
        }
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        Card card = card(fieldKey);
        if (card != null) {
            for (Preset preset : card.presets()) {
                if (preset.value().equalsIgnoreCase(value)) {
                    String key = "worldbox.hud.setup.detail." + fieldKey + "." + preset.value();
                    String text = phrase.tr(key);
                    if (text != null && !text.isBlank() && !text.equals(key)) {
                        return text;
                    }
                    break;
                }
            }
        }
        String unitText = valueText(fieldKey, value, phrase);
        // valueText 自己也是查键来的（单位那句「%s 人」），缺键时照样会把键名还回来——
        // 一样按「卡头只许出现值」处理，退回原始值。
        if (unitText == null || unitText.isBlank() || unitText.contains("worldbox.")) {
            unitText = value;
        }
        String bracketed = phrase.tr("worldbox.hud.setup.detail.fallback", unitText);
        // 缺键时 phrase.tr 会把键原样还回来（Minecraft 就是这么降级的）。画面上的卡头只许出现值，
        // 不许把一条 worldbox.… 键名糊上去，所以查不到格式串就自己补一对半角括号——括号不是中文，
        // 不违反「Java 里不许写中文字面量」。
        if (bracketed == null || bracketed.isBlank() || bracketed.contains("worldbox.")) {
            return "(" + unitText + ")";
        }
        return bracketed;
    }

    /** 卡头「标题 + 4px 间隔 + 括号明细」的实测宽度；单测按它卡两档。 */
    public static double cardHeadWidth(String fieldKey, String value, int fontPx) {
        return cardHeadWidth(fieldKey, value, fontPx, HudText::tr);
    }

    public static double cardHeadWidth(String fieldKey, String value, int fontPx, Phrase phrase) {
        return textWidth(cardTitle(fieldKey, phrase), fontPx)
                + HEAD_GAP
                + textWidth(cardDetail(fieldKey, value, phrase), effectiveDetailFontPx(fieldKey, value, fontPx, phrase));
    }

    /** 该字号档下的卡头可用宽。 */
    public static double cardHeadWidthLimit(int fontPx) {
        return fontPx >= LARGE_FONT_PX ? LARGE_HEAD_WIDTH : SMALL_HEAD_WIDTH;
    }

    /**
     * 放不下时先给明细降一档字号（{@link #effectiveDetailFontPx}）；还放不下才按工单的顺序退让：
     * 先去掉「×」两侧空格，再把全角括号换半角。
     *
     * <p>两档都还放不下（正常数据不会：最宽的英文卡头 13px 下 173px，余量 149px）就用最紧凑那版，
     * 由 CSS 的省略号收尾，并在报告里点名——不留悄悄溢出的路径。</p>
     */
    public static String cardDetailFitted(String fieldKey, String value, int fontPx, Phrase phrase) {
        int fitPx = effectiveDetailFontPx(fieldKey, value, fontPx, phrase);
        String detail = cardDetail(fieldKey, value, phrase);
        if (textWidth(cardTitle(fieldKey, phrase), fontPx) + HEAD_GAP + textWidth(detail, fitPx)
                <= cardHeadWidthLimit(fontPx)) {
            return detail;
        }
        return cardDetailFitted(fieldKey, value, fontPx, cardHeadWidthLimit(fontPx), phrase);
    }

    public static String cardDetailFitted(String fieldKey, String value, int fontPx, double maxWidth,
                                          Phrase phrase) {
        double titleWidth = textWidth(cardTitle(fieldKey, phrase), fontPx) + HEAD_GAP;
        int detailFontPx = detailFontPx(fontPx);
        String detail = cardDetail(fieldKey, value, phrase);
        if (titleWidth + textWidth(detail, detailFontPx) <= maxWidth) {
            return detail;
        }
        String tight = detail.replace(" × ", "×");
        if (titleWidth + textWidth(tight, detailFontPx) <= maxWidth) {
            return tight;
        }
        return halfWidthParens(tight);
    }

    /** ApricityUI 的度量口径：48px 基准宽 × (字号 / 48)。 */
    public static double textWidth(String text, int fontPx) {
        if (text == null || text.isEmpty() || fontPx <= 0) {
            return 0;
        }
        double base = BaseFont.INSTANCE.getStringBounds(text, FRC).getWidth();
        return base * (fontPx / (double) BASE_FONT_PX);
    }

    private static String halfWidthParens(String text) {
        return text.replace('（', '(').replace('）', ')');
    }

    /** 按元素 id 找预设；不是预设按钮就返回 null。 */
    public static Preset byId(String id) {
        if (id == null) {
            return null;
        }
        for (Preset preset : PRESETS) {
            if (preset.id().equals(id)) {
                return preset;
            }
        }
        return null;
    }

    /** 按字段键找卡；没有这张卡就返回 null。 */
    public static Card card(String fieldKey) {
        for (Card card : CARDS) {
            if (card.fieldKey().equals(fieldKey)) {
                return card;
            }
        }
        return null;
    }

    /** 卡面「当前选中值」：命中预设时用它的语言键，否则回退成带单位的原值。 */
    public static String valueText(String fieldKey, String raw) {
        return valueText(fieldKey, raw, HudText::tr);
    }

    /** 同上，翻译器可换——单测拿语言文件兜底，不碰 {@link HudText} 背后的客户端。 */
    public static String valueText(String fieldKey, String raw, Phrase phrase) {
        String value = raw == null ? "" : raw.trim();
        for (Card card : CARDS) {
            if (!card.fieldKey().equals(fieldKey)) {
                continue;
            }
            for (Preset preset : card.presets()) {
                if (preset.value().equalsIgnoreCase(value)) {
                    return phrase.tr("worldbox.hud.setup.opt." + fieldKey + "." + preset.value());
                }
            }
        }
        return switch (fieldKey) {
            case "startPopulation" -> phrase.tr("worldbox.hud.setup.value.people", value);
            case "maxGameDays" -> phrase.tr("worldbox.hud.setup.value.days", value);
            case "globalSpeed" -> phrase.tr("worldbox.hud.setup.value.speed", value);
            case "wildAiPolities" -> phrase.tr("worldbox.hud.setup.value.polities", value);
            default -> value;
        };
    }

    /** 所有预设按钮 id，测试和页面契约共用。 */
    public static List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (Preset preset : PRESETS) {
            ids.add(preset.id());
        }
        return ids;
    }
}
