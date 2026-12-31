package com.yumo233.worldbox.client;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.GameSetupScreen;
import com.yumo233.worldbox.client.ui.TrialHallScreen;
import com.yumo233.worldbox.net.TrialClient;
import com.yumo233.worldbox.net.TrialView;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TrialHallClient {
    private static Long automaticallyOpenedRound;

    private TrialHallClient() {}

    /** Called by the existing J-key handler before it opens the free-mode settings screen. */
    public static boolean openIfActive() {
        Minecraft client = Minecraft.getInstance();
        TrialView view = TrialClient.latest();
        if (!activeFor(client, view) || !inSandbox(client)) return false;
        if (!(client.screen instanceof TrialHallScreen)) open(client, view);
        return true;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        TrialView view = TrialClient.latest();
        if (!activeFor(client, view)) {
            automaticallyOpenedRound = null;
            if (client.screen instanceof TrialHallScreen) client.setScreen(null);
            return;
        }

        // A view can arrive before the client finishes the server-driven dimension transfer.
        if (!inSandbox(client)) {
            if (client.screen instanceof TrialHallScreen) client.setScreen(null);
            return;
        }
        if (client.screen instanceof TrialHallScreen hall) {
            if (hall.roundId() == view.roundId()) hall.update(view);
            else open(client, view);
            return;
        }
        if ((automaticallyOpenedRound == null || automaticallyOpenedRound != view.roundId())
                && (client.screen == null || client.screen instanceof GameSetupScreen)) {
            open(client, view);
        }
    }

    private static boolean activeFor(Minecraft client, TrialView view) {
        if (view == null || client.player == null || !client.player.getUUID().equals(view.viewerId())) return false;
        return switch (view.phase()) {
            case ROLES, CAPITALS, COUNTDOWN, STARTING -> true;
            case STARTED, CLOSED -> false;
        };
    }

    private static boolean inSandbox(Minecraft client) {
        return client.level != null && SandboxDimension.isSandbox(client.level);
    }

    private static void open(Minecraft client, TrialView view) {
        automaticallyOpenedRound = view.roundId();
        client.setScreen(new TrialHallScreen(view));
    }
}
