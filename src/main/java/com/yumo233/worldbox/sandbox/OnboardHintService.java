package com.yumo233.worldbox.sandbox;

import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.command.SandboxHints;

/**
 * 进世界引导：玩家首次进沙盘俯瞰位时，给「还没收到过引导」的人主动广播一次操作提示
 * （含 J 开局设置 / G 切城 / B 外交 等按键），广播后记标记，之后不再重复。
 *
 * <p>标记是「每服务器一份」的内存态，服务器停了就清（跟 {@link SetupSession} 同寿命）。
 * 同一玩家重进沙盘不再念；名单里没他的人才会在下一次进世界时被念一次。</p>
 */
public final class OnboardHintService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 每台服务器已经收过引导的玩家 UUID。用 IdentityHashMap：服务器对象是唯一身份。 */
    private static final Map<MinecraftServer, Set<UUID>> HINTED = new IdentityHashMap<>();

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
        MinecraftServer server = player.getServer();
        Set<UUID> hinted = HINTED.computeIfAbsent(server, s -> new LinkedHashSet<>());
        UUID id = player.getUUID();
        if (id == null || !hinted.add(id)) {
            return false;
        }
        player.sendSystemMessage(Component.literal(SandboxHints.GOD_KEYBINDINGS));
        LOGGER.debug("[worldbox] 已给 {} 广播开局操作引导", player.getGameProfile().getName());
        return true;
    }

    /** 服务器停了就把标记清掉（跟 {@link SetupSession} 同寿命）。 */
    public static void clear(MinecraftServer server) {
        HINTED.remove(server);
    }
}
