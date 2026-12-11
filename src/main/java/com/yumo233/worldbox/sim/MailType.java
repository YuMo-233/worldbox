package com.yumo233.worldbox.sim;

/**
 * 外交信件的类型。
 *
 * <p>只有 {@link #DECLARE_WAR} 是「发出去就生效」的通牒，其余都是请求 —— 必须收信方
 * {@code respond}（接受 / 拒绝 / 反提）才会改变世界状态。参战通牒之所以不设同意环节，
 * 是因为原版 WorldBox 的战争本来就是单方面 plot 宣的，没有「请求开战」这回事。</p>
 *
 * <p>顺序固定（存档按 {@link #ordinal()} 写一个字节），只能往后加，不能插队。</p>
 */
public enum MailType {
    /** 宣战：不需要对方同意，写信箱只为留档与去重公告。 */
    DECLARE_WAR,
    /** 求和：接受后双方回 PEACE 并进入停战冷却。 */
    PEACE,
    /** 结盟：接受后新建（或并入）一个 {@link Alliance}。 */
    ALLIANCE,
    /** 解盟：接受后把自己从联盟成员里摘掉。 */
    BREAK_ALLIANCE,
    /** 背叛：盟友单方面退出并立即开战（跳过备战期，掉声望）。 */
    BETRAY,
    /** 附庸：接受后成为对方的附庸国，按时上缴粮兵。 */
    VASSAL,
    /** 威胁：纯喊话，不改任何状态，只写进对方信箱。 */
    THREAT,
    /**
     * 解除附庸（item 208）：附庸递「请求解除」，宗主递「解放附庸」，都是正常协商 ——
     * 对方接受就散伙，不改声望、不开战。造反（{@link #BETRAY}）那条路仍然保留。
     */
    RELEASE_VASSAL;

    /** 是否「发出去立刻生效」而不需要对方点同意。 */
    public boolean selfExecuting() {
        return this == DECLARE_WAR || this == BETRAY;
    }

    /** 给指令回执 / 公告用的中文名。 */
    public String label() {
        return switch (this) {
            case DECLARE_WAR -> "宣战";
            case PEACE -> "求和";
            case ALLIANCE -> "结盟";
            case BREAK_ALLIANCE -> "解盟";
            case BETRAY -> "背叛";
            case VASSAL -> "附庸";
            case THREAT -> "威胁";
            case RELEASE_VASSAL -> "解除附庸";
        };
    }

    /** 指令里的大小写不敏感解析，认不出来返回 null（调用方负责报错文案）。 */
    public static MailType parse(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim().toUpperCase(java.util.Locale.ROOT);
        for (MailType type : values()) {
            if (type.name().equals(text)) {
                return type;
            }
        }
        return switch (text) {
            case "WAR", "开战", "宣战" -> DECLARE_WAR;
            case "PEACE", "停战", "求和" -> PEACE;
            case "ALLY", "ALLIANCE", "结盟", "联盟" -> ALLIANCE;
            case "BREAK", "BREAK_ALLIANCE", "解盟", "退盟" -> BREAK_ALLIANCE;
            case "BETRAY", "背叛" -> BETRAY;
            case "VASSAL", "附庸", "附庸国" -> VASSAL;
            case "THREAT", "威胁" -> THREAT;
            case "RELEASE_VASSAL", "RELEASE", "解附", "解放附庸", "请求解除" -> RELEASE_VASSAL;
            default -> null;
        };
    }
}