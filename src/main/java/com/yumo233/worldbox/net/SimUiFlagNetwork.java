package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.OnboardHintService;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 玩家个人界面开关的网络登记（客户端按钮 → 服务端设置，服务端改完 → 快照回推）。
 *
 * <p>和 {@link GodActionNetwork} 同一个写法：处理一律 {@code enqueueWork} 回服务端主线程
 * （网络线程不碰世界 / 不读设置），改完直接 {@link SimSyncService#pushNow} 给沙盘里所有
 * 玩家推一份快照，客户端下一 tick 的面板与 HUD 跟着变。</p>
 *
 * <p>包里只看参数不参与权限：客户端点按钮发这个包，服务端按 {@code Settings.setFlag}
 * 落值，改的是发包人自己那一份设置，包里不带许可。</p>
 */
public final class SimUiFlagNetwork {

    private static final String VERSION = "1";

    private SimUiFlagNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                .playToServer(
                        SimUiFlagPayload.TYPE,
                        SimUiFlagPayload.STREAM_CODEC,
                        SimUiFlagNetwork::handleFlag)
                // 「重看教程」跟界面开关同属上帝面板设置栏，搭同一个 registrar；
                // 但它是个动作（清掉档上的已广播标记）不是状态位，所以单开一个包、单开一个处理。
                .playToServer(
                        TutorialResetPayload.TYPE,
                        TutorialResetPayload.STREAM_CODEC,
                        SimUiFlagNetwork::handleTutorialReset);
    }

    /** 「重看教程」包：清掉发包人自己的已广播标记，回一句确认。 */
    private static void handleTutorialReset(TutorialResetPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!OnboardHintService.resetTutorial(player)) {
                return;
            }
            player.sendSystemMessage(Component.literal(OnboardHintService.TUTORIAL_RESET_DONE));
            WorldBoxMod.LOGGER.info("[worldbox] [tutorial-reset] {} 重开了开局引导",
                    player.getName().getString());
        });
    }

    /** 开关包：回服务端主线程改设置，再给所有人推一份快照。 */
    private static void handleFlag(SimUiFlagPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            MinecraftServer server = player.getServer();
            if (server == null) {
                return;
            }
            SimSyncService.Settings settings = SimSyncService.settings(server, player);
            try {
                settings.setFlag(payload.flag(), payload.on());
            } catch (IllegalArgumentException e) {
                WorldBoxMod.LOGGER.warn("[worldbox] 界面开关 {}\n{}", payload.flag(), e.getMessage());
                return;
            }
            SimSyncService.pushNow(server);
            WorldBoxMod.LOGGER.info("[worldbox] [sim-ui-flag] {}={} from={}",
                    payload.flag(), payload.on() ? "on" : "off", player.getName().getString());
        });
    }
}
