package com.yumo233.worldbox.client;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.MapLayerMode;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * 地图图层的键位：默认 <b>X</b>，按一下换一档（王国色 → 联盟 → 战争 → 王国色）。
 *
 * <p>跟 {@link DiplomacyKeys} 同一套写法：键位名走语言键（{@code worldbox.key.maplayer}），
 * 默认键写在这里但玩家可以在键位设置里改。</p>
 *
 * <p><b>这是一个单值枚举，不是多层叠加</b>：当前图层只有一档（{@link MapLayerMode#current()}），
 * 按 X 是 {@link MapLayerMode#cycle()} 换下一档，不是把新图层「叠」在旧图层上 ——
 * 别按原版世界盒那种「勾选多层同时显示」的直觉来读它。</p>
 *
 * <p>X 和原版的「载入工具栏激活器」（创造模式 {@code key.key.loadToolbarActivator}）撞了：
 * 沙盘里玩家是旁观/上帝身份，原版那条在这两种身份下不做事，所以这个冲突在本 mod 的用法里是空转。
 * 玩家真要改，键位设置里改本 mod 的「切换地图图层」即可，不要去动原版那一条。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class MapLayerKeys {

    /** 语言文件里的分类名（和设置界面共用一条分类）。 */
    public static final String CATEGORY = "worldbox.key.category";
    /** 语言文件里的键位名。 */
    public static final String NAME = "worldbox.key.maplayer";

    /**
     * 默认键码：X（{@code GLFW.GLFW_KEY_X} = 88）。
     *
     * <p>独立成常量，单测源集看不见 lwjgl，就用数值在这里钉住默认键。</p>
     */
    public static final int DEFAULT_KEY = GLFW.GLFW_KEY_X;

    /** 换图层的 KeyMapping。 */
    public static KeyMapping cycleLayer;

    private MapLayerKeys() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        cycleLayer = new KeyMapping(NAME, InputConstants.Type.KEYSYM, DEFAULT_KEY, CATEGORY);
        event.register(cycleLayer);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (cycleLayer == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        while (cycleLayer.consumeClick()) {
            // 界面开着时按键不进 KeyMapping 的点击队列（原版把键盘先给 Screen），
            // 这里再挡一道：面板里打字/翻页别顺手把世界图层换了。
            if (minecraft.screen != null) {
                continue;
            }
            MapLayerMode mode = MapLayerMode.cycle();
            // 这行是门禁的读数（判「X 键真在轮、轮的顺序对」）：每按一次打一条，带新的枚举 id。
            WorldBoxMod.LOGGER.info("[map-layer] key=X -> mode={}", mode.id());
        }
    }
}
