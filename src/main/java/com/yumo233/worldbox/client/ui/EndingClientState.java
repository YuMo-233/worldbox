package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.SimSnapshot;

/** 保存快照中的结算数据。预览期间仍接收真实结算。 */
public final class EndingClientState {

    private record Preview(EndingData ending) {}

    private static volatile EndingData live;
    private static volatile Preview preview;

    private EndingClientState() {}

    public static EndingData ending() {
        Preview current = preview;
        return current != null ? current.ending() : live;
    }

    public static boolean isPreview() {
        return preview != null;
    }

    static void accept(SimSnapshot snapshot) {
        live = EndingData.from(snapshot.ending());
    }

    public static void applyPreview(EndingData data) {
        preview = new Preview(data);
    }

    public static void clearPreview() {
        preview = null;
    }

    public static void reset() {
        live = null;
        clearPreview();
    }
}
