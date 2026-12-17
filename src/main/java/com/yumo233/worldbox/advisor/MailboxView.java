package com.yumo233.worldbox.advisor;

import java.util.List;

/**
 * 参谋看的那份信箱快照，只留「读」的接口。
 *
 * <p>为什么单开这一层：真机上的实现是网络包 {@code DiplomacyViewPayload}，它实现
 * {@code CustomPacketPayload}，一旦被单测碰到就会去找 {@code net.minecraft}（单测源集看不到），
 * 测试直接 {@code NoClassDefFoundError}。所以纯逻辑层（{@link MailDigest} / {@link MailWatch}）
 * 只认这个接口，网络包去实现它，单测拿一个假实现喂数据。</p>
 *
 * <p>只声明用得到的读方法：天数、剩余时限都已经在服务端算好，这里不做日期算术。</p>
 */
public interface MailboxView {

    /** 自己的王国 id；0 = 还没王国。 */
    int polityId();

    /** 第几天（服务端算好的）。 */
    long day();

    /** 还没答复的信有几封。 */
    int pendingInbox();

    /** 别人寄给我的信，新的在前。 */
    List<? extends Mail> inbox();

    /** 我寄出去的信，新的在前。 */
    List<? extends Mail> outbox();

    /** 我参加的联盟。 */
    List<? extends Alliance> alliances();

    /** 停战期，每项一句人话。 */
    List<String> truces();

    /** 一封信。 */
    interface Mail {

        long id();

        String fromName();

        String toName();

        long createdDay();

        int typeOrdinal();

        int statusOrdinal();

        int secondsLeft();

        /** 玩家写信时填的附言；没写就是空字串（列表行与摘要都要能读回来）。 */
        String note();
    }

    /** 一个联盟；{@code members} 是「名字（3 号）」这种人话。 */
    interface Alliance {

        String name();

        int level();

        List<String> members();
    }
}
