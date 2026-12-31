package com.yumo233.worldbox.client;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.GameSetupScreen;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * 对局设置键位。
 *
 * <p>设置默认 <b>J</b>。键位名与分类使用语言文件中的 {@code worldbox.key.*}。</p>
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

    private GameSetupKeys() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        openSetup = new KeyMapping(NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);
        event.register(openSetup);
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
            if (minecraft.screen == null && !TrialHallClient.openIfActive()) {
                minecraft.setScreen(new GameSetupScreen());
            }
        }
    }
}
