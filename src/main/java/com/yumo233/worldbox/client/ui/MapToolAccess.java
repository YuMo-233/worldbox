package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.god.GodActionKind;

/** 客户端地图工具的显隐与输入口径，实际动作仍由服务器核对。 */
final class MapToolAccess {
    enum GodTools {
        NONE, FULL, ACTIVE_TRIAL, EXIT_OBSERVATION;

        boolean hasWorldTools() {
            return this == FULL || this == ACTIVE_TRIAL;
        }

        boolean allows(GodActionKind kind) {
            if (kind == null) return false;
            return switch (this) {
                case NONE -> false;
                case FULL -> true;
                case ACTIVE_TRIAL -> kind != GodActionKind.VIEW_GOD_OFF;
                case EXIT_OBSERVATION -> kind == GodActionKind.VIEW_GOD_OFF;
            };
        }
    }

    private MapToolAccess() {}

    static GodTools godTools(boolean panelAllowed, boolean trial, boolean spectator) {
        if (!panelAllowed) return GodTools.NONE;
        if (!trial) return GodTools.FULL;
        return spectator ? GodTools.EXIT_OBSERVATION : GodTools.ACTIVE_TRIAL;
    }

    static boolean countryTools(boolean spectator, boolean trial, int polity, int trialPolity, boolean hasCity) {
        return !spectator && polity > 0 && hasCity && (!trial || trialPolity == polity);
    }

    static boolean dockHotkeysAllowed(boolean panelReady, boolean screenOpen, boolean matchEnded) {
        return panelReady && !screenOpen && !matchEnded;
    }
}
