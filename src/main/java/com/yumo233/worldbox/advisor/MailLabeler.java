package com.yumo233.worldbox.advisor;

/**
 * 信上那两个「名字」怎么写：事项（威胁 / 附庸…）和状态（待答复 / 已拒绝…）。
 *
 * <p>纯逻辑层（{@code MailDigest} / {@code MailWatch}）不能碰 {@code net.minecraft}，所以把
 * 「怎么把序号写成人话」抽出来：真机用 {@code DiplomacyText} 走语言键，单测用假的。</p>
 */
public interface MailLabeler {

    /** 信件类型 ordinal → 人话。 */
    String kind(int typeOrdinal);

    /** 信件状态 ordinal → 人话。 */
    String status(int statusOrdinal);

    /**
     * 语言键 → 人话（{@code args} 照 {@code %s} 顺序填）。
     *
     * <p>纯逻辑层拼句子只走这里，真机由 {@code DiplomacyText} 接语言文件，单测给假的实现。</p>
     */
    String phrase(String key, Object... args);
}
