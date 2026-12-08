package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.advisor.MailLabeler;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

import net.minecraft.network.chat.Component;

/**
 * 界面 / 参谋看到信时用的人话：事项名、状态名。
 *
 * <p>文案统一走语言键（{@code worldbox.diplomacy.*}），中英各一份 —— 面板和
 * AI 简报都从这里拿，谁也不许把「宣战」「附庸」这类词写死在代码里。</p>
 */
public final class DiplomacyText {

    private DiplomacyText() {}

    /** 事项名：{@code worldbox.diplomacy.kind.<mailType 小写>}。 */
    public static String kind(MailType type) {
        return type == null ? "-"
                : Component.translatable("worldbox.diplomacy.kind." + type.name().toLowerCase()).getString();
    }

    /** ordinal 版（视图包里只有序号，反序列化要在这里做，别在纯逻辑层枚举取值）。 */
    public static String kind(int ordinal) {
        MailType[] all = MailType.values();
        return kind(ordinal >= 0 && ordinal < all.length ? all[ordinal] : null);
    }

    /** 状态名：{@code worldbox.diplomacy.status.<status 小写>}。 */
    public static String status(MailStatus status) {
        return status == null ? "-"
                : Component.translatable("worldbox.diplomacy.status." + status.name().toLowerCase()).getString();
    }

    public static String status(int ordinal) {
        MailStatus[] all = MailStatus.values();
        return status(ordinal >= 0 && ordinal < all.length ? all[ordinal] : null);
    }

    /** 语言键 → 人话；{@code args} 照 {@code %s} 顺序填。 */
    public static String phrase(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    /** 给纯逻辑层（MailDigest / MailWatch）用的取词器。 */
    public static MailLabeler labeler() {
        return new MailLabeler() {
            @Override
            public String kind(int typeOrdinal) {
                return DiplomacyText.kind(typeOrdinal);
            }

            @Override
            public String status(int statusOrdinal) {
                return DiplomacyText.status(statusOrdinal);
            }

            @Override
            public String phrase(String key, Object... args) {
                return DiplomacyText.phrase(key, args);
            }
        };
    }
}
