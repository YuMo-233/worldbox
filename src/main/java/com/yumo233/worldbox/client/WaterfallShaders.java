package com.yumo233.worldbox.client;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.FarVoxelFormat;

/**
 * 注册水幕瀑布专用着色器 {@code worldbox:waterfall}。
 *
 * <p>和 {@link FarVoxelShaders} 同款：拿 {@link FarVoxelFormat#FORMAT} 建，四个顶点属性的名字必须
 * 和格式里 add 的名字一模一样。编译失败不抛异常，{@link #shader()} 留 null，调用方直接不画水幕。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class WaterfallShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "waterfall");

    private static volatile ShaderInstance shader;

    private WaterfallShaders() {
    }

    /** 水幕着色器；null 表示这次没加载成功，调用方不画水幕。 */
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
                WorldBoxMod.LOGGER.info("[worldbox] 水幕瀑布着色器就绪：{}", SHADER);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 水幕瀑布着色器编译失败（水幕不生效）：" + SHADER, e);
        }
    }
}
