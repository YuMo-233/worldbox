package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.DiplomacyInbox;
import com.yumo233.worldbox.net.DiplomacyViewPayload;

/**
 * 客户端留着的「最新一份外交视图」。
 *
 * <p>跟 {@link GameUiClientState} 一个套路：网络线程只往 {@code DiplomacyInbox} 塞，
 * 渲染帧 {@link #frame()} 捞一次。外交面板与 AI 参谋读同一份，别各存一份各显示各的。</p>
 */
public final class DiplomacyClientState {

    private static volatile DiplomacyViewPayload current;

    private DiplomacyClientState() {}

    /** 每帧调一次：把新到的一份收进来。返回是否有更新。 */
    public static boolean frame() {
        DiplomacyViewPayload next = DiplomacyInbox.poll();
        if (next == null) {
            return false;
        }
        current = next;
        return true;
    }

    public static DiplomacyViewPayload snapshot() {
        return current;
    }

    public static boolean hasSnapshot() {
        return current != null;
    }

    public static void reset() {
        current = null;
        DiplomacyInbox.clear();
    }
}
