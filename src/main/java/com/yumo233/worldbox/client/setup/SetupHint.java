package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.client.ui.HudText;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 选点提示的译文出口（item 175）：键由 {@link SetupSites#hintKey} 给，译文只在这里解析，
 * 所以只在客户端用得上 —— 服务端解析出来的是服务端语言，会把错的字发给玩家。
 */
public final class SetupHint {

    private SetupHint() {}

    /** 「可建立部落」/「不可建立：…」一句。{@code distance} 没量就传 -1。 */
    public static String of(SetupSites.Reason reason, int distance, int settleMinDistance) {
        String key = SetupSites.hintKey(reason);
        if (reason == SetupSites.Reason.TOO_NEAR) {
            return HudText.tr(key, SetupSites.hintDistance(distance, settleMinDistance));
        }
        return HudText.tr(key);
    }

    /** 预览框那句整话：「落点 (x, z)：…」。合法与不合法是两条完整模板，语序随语言走。 */
    public static String drop(int x, int z, SetupSites.Reason reason, int distance, int settleMinDistance) {
        if (reason == SetupSites.Reason.OK) {
            return HudText.tr("worldbox.hud.place.hint_drop", x, z);
        }
        return HudText.tr("worldbox.hud.place.hint_blocked", x, z, of(reason, distance, settleMinDistance));
    }
}
