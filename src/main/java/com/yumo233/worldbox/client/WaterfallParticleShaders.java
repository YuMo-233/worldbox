package com.yumo233.worldbox.client;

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
 * 注册瀑布粒子专用着色器 {@code worldbox:waterfall_particles}（Item 426）。
 *
 * <p>和 {@link WaterfallShaders} 同款：拿 {@link FarVoxelFormat#FORMAT} 建，四个顶点属性的名字必须
 * 和格式里 add 的名字一模一样。编译失败不抛异常，{@link #shader()} 留 null，调用方直接不画粒子。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class WaterfallParticleShaders {
    private static final ResourceLocation SHADER =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "waterfall_particles");

    private static volatile ShaderInstance shader;

    private WaterfallParticleShaders() {
    }

    /** 粒子着色器；null 表示这次没加载成功，调用方不画粒子。 */
    @Nullable
    public static ShaderInstance shader() {
        return shader;
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        shader = null;
        ResourceProvider provider = event.getResourceProvider();
        try {
            ShaderInstance instance = new ShaderInstance(provider, SHADER, FarVoxelFormat.FORMAT);
            event.registerShader(instance, loaded -> {
                shader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 瀑布粒子着色器就绪：{}", SHADER);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 瀑布粒子着色器编译失败（粒子不生效）：" + SHADER, e);
        }
    }
}
