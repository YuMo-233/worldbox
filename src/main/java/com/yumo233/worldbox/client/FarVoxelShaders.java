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
 * 注册远景体素专用着色器 {@code worldbox:far_voxel}。
 *
 * <p>这个着色器拿 {@link FarVoxelFormat#FORMAT} 建，四个顶点属性的名字必须和格式里 add 的名字一模一样，
 * 不然显卡绑不上（原版是照着格式里的名字逐个 {@code glBindAttribLocation}）。</p>
 *
 * <p>编译失败不抛异常：失败就把 {@link #shader()} 留成 null，远景层退回原版 {@code position_color} 直画——
 * 那一路只读前两个属性，多出来的格心/伪随机值白存着，不碍事，只是没有接缝毛边。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class FarVoxelShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "far_voxel");

    private static volatile ShaderInstance shader;

    private FarVoxelShaders() {
    }

    /** 远景着色器；null 表示这次没加载成功，调用方走原版着色器。 */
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
                WorldBoxMod.LOGGER.info("[worldbox] 远景体素着色器就绪：{}，顶点 {} 字节", SHADER, FarVoxelFormat.STRIDE);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 远景体素着色器编译失败（远景退回原版着色器，接缝毛边不生效）：" + SHADER, e);
        }
    }
}
