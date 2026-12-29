package com.yumo233.worldbox.client;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.DiplomacyScreen;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * 外交面板的键位：默认 <b>B</b>。
 *
 * <p>跟 {@link GameSetupKeys} 同一套写法：键位名走语言键（{@code worldbox.key.diplomacy}），
 * 默认键写在这里但玩家可以在键位设置里改；界面关走 Esc。</p>
 *
 * <p>默认键不能取 L：L 那一格被原版进度界面（{@code key.key.advancements}）占着，撞上了开出来的
 * 会是成就界面，外交面板根本不会开。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class DiplomacyKeys {

    /** 语言文件里的分类名（和设置界面共用一条分类）。 */
    public static final String CATEGORY = "worldbox.key.category";
    /** 语言文件里的键位名。 */
    public static final String NAME = "worldbox.key.diplomacy";

    /**
     * 默认键码：B（{@code GLFW.GLFW_KEY_B} = 66）。
     *
     * <p>独立成常量，单测源集看不见 lwjgl，就用数值在这里钉住默认键，防改回 L。</p>
     */
    public static final int DEFAULT_KEY = GLFW.GLFW_KEY_B;

    /** 开外交面板的 KeyMapping。 */
    public static KeyMapping openDiplomacy;

    private DiplomacyKeys() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        openDiplomacy = new KeyMapping(NAME, InputConstants.Type.KEYSYM, DEFAULT_KEY, CATEGORY);
        event.register(openDiplomacy);
    }

    // 语音也默认监听 B 的原始按下事件。沙盘里先处理玩家当前绑定的外交键，
    // 让随后运行的按住说话逻辑能看见已打开的界面。按键释放仍交给原来的监听器。
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS || openDiplomacy == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || mc.level == null || !SandboxDimension.isSandbox(mc.level)) return;
        if (openDiplomacy.isActiveAndMatches(InputConstants.getKey(event.getKey(), event.getScanCode()))) {
            mc.setScreen(new DiplomacyScreen());
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (openDiplomacy == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        while (openDiplomacy.consumeClick()) {
            // 面板开着时按键不会进 KeyMapping，所以这里只负责开（关闭走 Esc）。
            if (minecraft.screen == null) {
                minecraft.setScreen(new DiplomacyScreen());
            }
        }
    }
}
