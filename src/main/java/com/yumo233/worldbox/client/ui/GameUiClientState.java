package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.GameUiStateInbox;
import com.yumo233.worldbox.net.GameUiStatePayload;

/**
 * 客户端留着的「最新一份对局界面状态」。
 *
 * <p>跟 {@code SimClientState} 一个套路：网络线程只往 {@code Inbox} 塞，渲染帧 {@link #frame()} 捞一次。
 * 设置界面和顶部状态条都读这里，保证两边显示的是同一份数。</p>
 */
public final class GameUiClientState {

    private static volatile GameUiStatePayload current;

    private GameUiClientState() {}

    /** 每帧调一次：把新到的一份收进来。返回是否有更新。 */
    public static boolean frame() {
        GameUiStatePayload next = GameUiStateInbox.poll();
        if (next == null) {
            return false;
        }
        if (com.yumo233.yumoai.memory.ChatMemory.switchWorld("worldbox/" + next.memoryId() + "/" + next.round())) {
            com.yumo233.yumoai.YumoAi.resetConversation();
        }
        current = next;
        return true;
    }

    public static GameUiStatePayload snapshot() {
        return current;
    }

    /** 有没有收到过（没收到过时界面显示占位符，不要瞎猜状态）。 */
    public static boolean hasSnapshot() {
        return current != null;
    }

    public static void reset() {
        current = null;
        GameUiStateInbox.clear();
    }
}
