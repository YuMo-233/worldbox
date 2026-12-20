package com.yumo233.worldbox.sandbox;

import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.command.SandboxHints;
import com.yumo233.worldbox.game.GameSavedData;

/**
 * 进世界引导：玩家首次进沙盘俯瞰位时，给「还没收到过引导」的人主动广播一次操作提示
 * （含 J 开局设置 / G 切城 / B 外交 等按键），广播后记标记，之后不再重复。
 *
 * <p>标记落在 {@link GameSavedData} 的「已广播名单」那一段，<b>随存档保存</b>：玩家退出重进、
 * 重载世界都不会再被念一次。以前它是「每服务器一份」的内存态，服务器停了就清，结果重开一次
 * 存档又被念一遍 —— 那不是玩家要的效果。</p>
 *
 * <p>只有在上帝面板显示设置栏里点了「重看教程」才会把标记清掉（{@link #resetTutorial}），
 * 清掉之后下一次进世界会再念一次。</p>
 */
public final class OnboardHintService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 「重看教程」点完之后回给玩家的一句确认。 */
    public static final String TUTORIAL_RESET_DONE = "已重开开局引导：下次进世界会再念一次操作提示。";

    private OnboardHintService() {}

    /**
     * 给还没收到过引导的玩家广播一次操作提示。
     *
     * @return {@code true} 表示这次真发了一条（该玩家第一次进世界）；
     *         {@code false} 表示玩家为空、没服务器，或已经收过了。
     */
    public static boolean hintOnce(ServerPlayer player) {
        if (player == null || player.getServer() == null) {
            return false;
        }
        UUID id = player.getUUID();
        GameSavedData data = GameSavedData.get(player.getServer());
        if (id == null || data.hasOnboarded(id)) {
            return false;
        }
        data.markOnboarded(id);
        player.sendSystemMessage(Component.literal(SandboxHints.GOD_KEYBINDINGS));
        LOGGER.debug("[worldbox] 已给 {} 广播开局操作引导", player.getGameProfile().getName());
        return true;
    }

    /**
     * 设置里的「重看教程」：把该玩家的已广播标记清掉，让引导能再触发一次。
     *
     * @return {@code true} 表示档上确实有他的标记、这次清掉了；{@code false} 表示本来就没有。
     */
    public static boolean resetTutorial(ServerPlayer player) {
        if (player == null || player.getServer() == null) {
            return false;
        }
        return GameSavedData.get(player.getServer()).clearOnboarded(player.getUUID());
    }
}
