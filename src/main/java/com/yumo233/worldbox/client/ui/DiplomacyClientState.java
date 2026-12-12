package com.yumo233.worldbox.client.ui;

import java.util.LinkedHashMap;
import java.util.Map;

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

    /**
     * 「联盟 id → 服务端定下的联盟色」（ARGB），疆域图层的联盟档直接用这份。
     *
     * <p>颜色就是结盟时服务端写进 {@code Alliance.colorArgb} 的那个，客户端不再自己编色板。
     * 只带自己所在的盟 —— 服务端只推自己的盟（见 {@code DiplomacyService.alliances}），
     * 所以别人的盟查不到，图层那边按王国色画。</p>
     */
    public static Map<Integer, Integer> allianceColors() {
        DiplomacyViewPayload view = current;
        if (view == null || view.alliances() == null || view.alliances().isEmpty()) {
            return Map.of();
        }
        Map<Integer, Integer> colors = new LinkedHashMap<>();
        for (DiplomacyViewPayload.AllianceView alliance : view.alliances()) {
            colors.put(alliance.id(), alliance.colorArgb());
        }
        return colors;
    }

    public static void reset() {
        current = null;
        DiplomacyInbox.clear();
    }
}
