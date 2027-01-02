package com.yumo233.worldbox.client.ui;

/** 区分事件被卡片接住与动作可提交。失去交互资格也要吞掉已接住按键的松手。 */
final class RealmQuestionPress<T> {
    private int coveredButtons;
    private T primaryIntent;

    void press(int button, boolean covered, T intent) {
        int mask = 1 << button;
        coveredButtons = covered ? coveredButtons | mask : coveredButtons & ~mask;
        if (button == 0) primaryIntent = covered ? intent : null;
    }

    Release<T> release(int button, T currentIntent) {
        int mask = 1 << button;
        boolean consumed = (coveredButtons & mask) != 0;
        coveredButtons &= ~mask;
        T confirmed = null;
        if (button == 0) {
            if (consumed && primaryIntent != null && primaryIntent.equals(currentIntent)) {
                confirmed = primaryIntent;
            }
            primaryIntent = null;
        }
        return new Release<>(consumed, confirmed);
    }

    void cancelAction() {
        primaryIntent = null;
    }

    void retainOnly(T currentIntent) {
        if (primaryIntent != null && !primaryIntent.equals(currentIntent)) cancelAction();
    }

    record Release<T>(boolean consumed, T intent) {}
}
