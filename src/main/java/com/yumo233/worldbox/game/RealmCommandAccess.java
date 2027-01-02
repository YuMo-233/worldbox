package com.yumo233.worldbox.game;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.server.level.ServerPlayer;

/** 玩家从当前沙盘发出新命令的条件。王国和对局权限由各入口另行核对。 */
public final class RealmCommandAccess {
    private RealmCommandAccess() {}

    public static boolean canIssue(ServerPlayer player) {
        return player != null && !player.isSpectator() && SandboxDimension.isSandbox(player.level());
    }
}
