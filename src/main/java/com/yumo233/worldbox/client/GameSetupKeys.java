package com.yumo233.worldbox.client;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.GameSetupScreen;
import com.yumo233.worldbox.client.ui.RealmMapScreen;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * 对局设置与王国地图。
 *
 * <p>设置默认 <b>J</b>，地图默认 <b>N</b>（模板模组占用 M）。键位名与分类都进语言文件（{@code worldbox.key.*}），这里不写死中文。</p>
 *
 * <p>不限制「必须在沙盘里才能开」：等待开局时玩家多半还站在主世界，入口要一直能用。
 * 界面里的「开始对局」服务端自己会判沙盘层在不在。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class GameSetupKeys {

    /** 语言文件里的分类名。 */
    public static final String CATEGORY = "worldbox.key.category";
    /** 语言文件里的键位名。 */
    public static final String NAME = "worldbox.key.game_setup";

    /** 本仓的第一个 KeyMapping：开对局设置界面。 */
    public static KeyMapping openSetup;
    public static KeyMapping openMap;

    private GameSetupKeys() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        openSetup = new KeyMapping(NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);
        event.register(openSetup);
        openMap = new KeyMapping("worldbox.key.realm_map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY);
        event.register(openMap);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (openSetup == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        while (openSetup.consumeClick()) {
            // MC 的界面打开时按键不会进 KeyMapping，所以这里只负责开（关闭走 Esc）。
            if (minecraft.screen == null) {
                minecraft.setScreen(new GameSetupScreen());
            }
        }
        while (openMap.consumeClick()) {
            var snapshot = SimClientState.snapshot();
            if (minecraft.screen == null && ViewPhase.inSandbox(minecraft) && snapshot != null
                    && snapshot.phase() != SimSnapshot.PHASE_PLACING) {
                minecraft.setScreen(new RealmMapScreen());
            }
        }
    }
}
