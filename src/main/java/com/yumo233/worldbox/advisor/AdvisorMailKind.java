package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.MailType;

/**
 * AI 参谋能发的五种信（工单 §3 的 {@code send_mail}）。
 *
 * <p>对外暴露的 {@link #kind()} 是模型写的那串小写英文，对内映射成
 * {@link DiplomacyOffice} 的 {@link MailType}（{@code sim} 包是领域层，不 import
 * 任何 MC 类，所以这里可以直接翻译）。</p>
 */
public enum AdvisorMailKind {

    /** 威胁：一句话吓住对方，不改变世界。 */
    THREAT("threat", "威胁", MailType.THREAT),

    /** 谈判：这里映射成结盟请求（{@code sim} 里没有单独的「谈判」信件类型）。 */
    NEGOTIATE("negotiate", "谈判", MailType.ALLIANCE),

    /** 求和：接受后双方回和平并进入停战冷却。 */
    PEACE("peace", "求和", MailType.PEACE),

    /** 宣战：不需要对方同意，<b>必须过玩家确认</b>。 */
    DECLARE_WAR("declare_war", "宣战", MailType.DECLARE_WAR),

    /** 背叛：撕毁同盟直接开打，<b>必须过玩家确认</b>。 */
    BETRAY("betray", "背叛", MailType.BETRAY);

    private final String kind;
    private final String displayName;
    private final MailType type;

    AdvisorMailKind(String kind, String displayName, MailType type) {
        this.kind = kind;
        this.displayName = displayName;
        this.type = type;
    }

    /** 模型写进工具参数的那个词（小写、下划线）。 */
    public String kind() {
        return kind;
    }

    public String displayName() {
        return displayName;
    }

    public MailType mailType() {
        return type;
    }

    /** 反提时默认沿用收到的那种信；这种信没有对应的可起草类别时返回 {@code null}。 */
    public static AdvisorMailKind fromMailType(MailType mail) {
        if (mail == null) {
            return null;
        }
        for (AdvisorMailKind kind : values()) {
            if (kind.type == mail) {
                return kind;
            }
        }
        return null;
    }

    /** 这种信要不要先弹计划卡片给玩家点头。 */
    public boolean needsPlan() {
        return this == DECLARE_WAR || this == BETRAY;
    }

    /**
     * 解析模型传的 kind。认 {@link #kind()}、中文别名（{@code declare_war} / {@code 宣战} 都行）。
     * 不认识返回 {@code null}，别抛 —— 错误信息要由工具拼成一句中文给模型看。
     */
    public static AdvisorMailKind parse(String raw) {
        if (raw == null) {
            return null;
        }
        String key = raw.trim().toLowerCase(java.util.Locale.ROOT);
        for (AdvisorMailKind k : values()) {
            if (k.kind.equals(key)) {
                return k;
            }
        }
        return switch (key) {
            case "开战", "参战", "war" -> DECLARE_WAR;
            case "结盟", "同盟", "ally" -> NEGOTIATE;
            case "停战", "求和", "peace" -> PEACE;
            case "撕毁", "背叛", "betray" -> BETRAY;
            case "威胁", "吓唬", "threat" -> THREAT;
            default -> null;
        };
    }
}
