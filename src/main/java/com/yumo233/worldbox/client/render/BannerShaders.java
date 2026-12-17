package com.yumo233.worldbox.client.render;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 注册建城旗帜摆动着色器 {@code worldbox:banner}（Item 372 P2）。
 *
 * <p>跟 {@link SpriteShaders} 同一套范式：自己编译 core shader，顶点属性名必须和
 * {@link BannerFormat#FORMAT} 里 add 的名字一模一样；额外两个 uniform：
 * {@code GameTime}（秒）与 {@code SwayAmp}（摆幅倍率，默认 1）。</p>
 *
 * <p>编译失败不抛异常：{@link #shader()} 留 null，旗帜这一层不画（网格/房屋照常）。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class BannerShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "banner");

    private static volatile ShaderInstance shader;

    private BannerShaders() {
    }

    /** 旗帜着色器；null 表示这次没加载成功，旗帜不画。 */
    @Nullable
    public static ShaderInstance shader() {
        return shader;
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        shader = null;
        ResourceProvider provider = event.getResourceProvider();
        try {
            ShaderInstance instance = new ShaderInstance(provider, SHADER, BannerFormat.FORMAT);
            event.registerShader(instance, loaded -> {
                shader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 建城旗帜着色器就绪：{}，顶点 {} 字节", SHADER, BannerFormat.STRIDE);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 建城旗帜着色器编译失败（旗帜不画，其它照常）：" + SHADER, e);
        }
    }
}
