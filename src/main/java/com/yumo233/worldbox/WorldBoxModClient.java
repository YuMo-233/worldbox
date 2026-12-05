package com.yumo233.worldbox;

import com.yumo233.yumoai.YumoAi;
import com.yumo233.worldbox.client.OverviewCameraLock;
import com.yumo233.worldbox.client.ViewCommands;
import com.yumo233.worldbox.client.ViewStateClient;
import com.yumo233.worldbox.client.ui.SandboxHud;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

// This class will not load on dedicated servers. Accessing client side code from here is safe.
@Mod(value = WorldBoxMod.MODID, dist = Dist.CLIENT)
// You can use EventBusSubscriber to automatically register all static methods in the class annotated with @SubscribeEvent
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public class WorldBoxModClient {
    public WorldBoxModClient(ModContainer container) {
        // Allows NeoForge to create a config screen for this mod's configs.
        // The config screen is accessed by going to the Mods screen > clicking on your mod > clicking on config.
        // Do not forget to add translations for your config options to the en_us.json file.
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        // M4：顶部 HUD + 左上选中面板（RegisterGuiLayersEvent 走 mod 总线，只能在这儿挂）
        SandboxHud.register(container.getEventBus());
        // 沙盘 HUD 的每 tick 处理要挂游戏总线：网络线程收的快照靠它搬进 SimClientState，
        // 世界空间名牌也读 SimClientState（没这一步，快照永远停在「没收过」）
        NeoForge.EVENT_BUS.register(SandboxHud.class);
        // 交付 B：视角状态机每帧在画地形之前推进（AFTER_SKY），mixin 与远景读同一份 progress
        NeoForge.EVENT_BUS.register(ViewStateClient.class);
        // Item 64：纯俯瞰段锁 90° 正俯（RenderFrameEvent.Pre，早于 GameRenderer.render）
        NeoForge.EVENT_BUS.register(OverviewCameraLock.class);
        // Item 64：鼠标释放 + 滚轮升降 + 拖拽平移/转向的相机姿态（同一套 RenderFrameEvent.Pre）
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.client.ui.SandboxCameraController.class);
        NeoForge.EVENT_BUS.register(ViewCommands.class);
        // M6：选点模式的底部提示层（世界里的绿/红网格由 PlacementOverlay 的 RenderLevelStageEvent 画）
        com.yumo233.worldbox.client.setup.PlacementOverlay.register(container.getEventBus());
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        // Some client setup code
        WorldBoxMod.LOGGER.info("HELLO FROM CLIENT SETUP");
        WorldBoxMod.LOGGER.info("MINECRAFT NAME >> {}", Minecraft.getInstance().getUser().getName());
        // 给 yumoai 写世界盒子的人格设定；所有走 YumoAi.chat(...) 的对话都以这个身份回答。
        // v1 只接这一句话，动作层还没接。
        YumoAi.setSystemPrompt("你是世界盒子的战场指挥官，负责统筹战场局势、调度单位与资源，用简洁有力的简体中文回答玩家。");
    }
}
