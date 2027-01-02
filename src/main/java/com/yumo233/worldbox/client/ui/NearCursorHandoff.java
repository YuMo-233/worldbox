package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.MouseHandoff.Action;

/** 记住因释放光标或失去焦点而暂缓的一次近景抓取。 */
final class NearCursorHandoff {
    private boolean grabPending;

    Action onFrame(ViewState.Phase previous, ViewState.Phase current, boolean screenOpen,
            boolean grabbed, boolean grabAllowed) {
        Action action = MouseHandoff.onPhaseChange(previous, current, true, screenOpen, grabbed);
        if (current != ViewState.Phase.NEAR || screenOpen || grabbed) {
            clear();
            return action;
        }
        if (action == Action.GRAB_ONCE) grabPending = true;
        if (!grabPending || !grabAllowed) return Action.NONE;

        clear();
        return Action.GRAB_ONCE;
    }

    void clear() {
        grabPending = false;
    }
}
